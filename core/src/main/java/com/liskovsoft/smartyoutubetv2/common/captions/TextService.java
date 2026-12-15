package com.liskovsoft.smartyoutubetv2.common.captions;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.TextView;
import com.liskovsoft.sharedutils.okhttp.CaptionNetwork;
import org.json.JSONObject;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionSettings.prefs;

public final class TextService {
    interface Result { void done(String value); }
    interface Reply { void done(int status, String value); }
    interface Validator { boolean valid(String value); }
    static final class Scope {
        private volatile int revision;
        void cancel() {
            revision++;
            for (Job job : new ArrayList<>(jobs.values())) {
                job.listeners.remove(this);
                if (job.listeners.isEmpty()) {
                    jobs.remove(job.key);
                    if (job.call!=null) job.call.cancel();
                }
            }
            schedule();
        }
        Runnable guard(Runnable task) {
            int version = revision;
            return () -> { if (version==revision) task.run(); };
        }
    }
    static final Scope playback = new Scope(), metadata = new Scope();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final java.util.concurrent.Executor storage = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final Map<String,Job> jobs = new LinkedHashMap<>();
    private static final Runnable pump = TextService::schedule;
    private static TranslationCache cache;
    private static RequestPolicy policy;
    private static OkHttpClient client;
    private static int blocked;
    static int status;

    static boolean blocked() { return blocked!=0; }

    static void resume() {
        if (blocked!=0) blocked=status=0;
    }

    static String message(boolean failed) {
        if (blocked!=0) return CaptionSettings.label("Check AI settings · ","请检查 AI 接口配置 · ")+blocked;
        if (status==429) return CaptionSettings.label("Rate limited","请求限流，正在等待");
        if (failed) return CaptionSettings.label("Translation failed, retrying","翻译失败，稍后重试");
        return CaptionSettings.label("Translating…","翻译中…");
    }

    static void initialize(java.io.File directory, java.io.File legacy) {
        storage.execute(() -> cache = new TranslationCache(directory, legacy));
    }

    static void reconfigure() {
        blocked = status = 0;
        policy = null;
        client = null;
        for (Job job : new ArrayList<>(jobs.values())) {
            if (job.call!=null) job.call.cancel();
        }
        jobs.clear();
        main.removeCallbacks(pump);
    }

    static void clear(String prefix, Result callback) {
        storage.execute(() -> {
            boolean cleared = cache.clear(prefix);
            main.post(() -> callback.done(cleared ? "ok" : null));
        });
    }

    static String key(String type, String... parts) {
        String base = prefs.getString("base","");
        if (AiProtocol.current()!=AiProtocol.CHAT) base=AiProtocol.current().id+"|"+base;
        return type+"-"+TranslationCache.key(base,prefs.getString("model",""),TranslationCache.key(parts));
    }

    static void store(String key, String value) {
        storage.execute(() -> cache.put(key,value));
    }

    static void read(Scope scope, String key, Result result) {
        int version = scope.revision;
        storage.execute(() -> {
            String hit = cache.read(key);
            main.post(() -> {
                if (scope.revision!=version) return;
                if (hit!=null && CaptionSettings.debug) android.util.Log.d("CaptionFlow","Disk hit "+key.substring(0,key.indexOf('-')));
                result.done(hit);
            });
        });
    }

    static void transcript(Scope scope,List<Timeline.Cue> track,boolean sample,Result result) {
        int version=scope.revision;
        storage.execute(() -> {
            if (version!=scope.revision) return;
            try {
                String text=TranslationRules.transcript(track);
                String value=sample ? TranslationRules.sample(text) : text;
                main.post(() -> { if (version==scope.revision) result.done(value); });
            } catch (IllegalStateException missing) {
                main.post(() -> { if (version==scope.revision) result.done(null); });
            }
        });
    }

    static void cached(Scope scope, String type, int priority, String prompt, String data, Validator check, Result result) {
        String id = key(type,prompt,data);
        read(scope,id,hit -> {
            if (hit!=null && check.valid(hit)) {
                result.done(hit);
                return;
            }
            if (hit!=null) storage.execute(() -> cache.remove(id));
            request(scope,priority,prompt,data,data.length(),null,(code,value) -> {
                if (value!=null && check.valid(value)) {
                    store(id,value);
                    result.done(value);
                } else result.done(null);
            });
        });
    }

    static void request(Scope scope, int priority, String prompt, String data, int chars, Result stream, Reply callback) {
        String id = key("request",prompt,data,stream==null ? "" : "stream");
        Job job = jobs.get(id);
        if (job==null) {
            job = new Job(id,priority,prompt,data,chars,stream);
            jobs.put(id,job);
        }
        job.priority = Math.min(job.priority,priority);
        List<Reply> group = job.listeners.get(scope);
        if (group==null) {
            group = new ArrayList<>();
            job.listeners.put(scope,group);
        }
        group.add(callback);
        main.removeCallbacks(pump);
        main.post(pump);
    }

    private static void schedule() {
        main.removeCallbacks(pump);
        if (jobs.isEmpty()) return;
        long now = SystemClock.uptimeMillis();
        double rate = prefs.getFloat("tokenRate",prefs.getInt("rate",8));
        int capacity = prefs.getInt("capacity",20);
        if (policy==null) policy = new RequestPolicy(rate,capacity,now);
        policy.configure(rate,capacity,now);
        int active = 0;
        long wait = Long.MAX_VALUE;
        Job next = null;
        for (Job job : jobs.values()) {
            if (job.call!=null) active++;
            else if (job.after>now) wait = Math.min(wait,job.after-now);
            else if (next==null || job.priority<next.priority) next = job;
        }
        if (next==null) {
            if (wait!=Long.MAX_VALUE) main.postDelayed(pump,wait);
            return;
        }
        if (blocked!=0) {
            next.finish(blocked,null);
            return;
        }
        if (active>=prefs.getInt("parallel",2)) return;
        long delay = policy.take(now);
        if (delay>0) main.postDelayed(pump,delay);
        else {
            next.start();
            main.post(pump);
        }
    }

    private static final class Job implements Callback {
        final AiProtocol protocol = AiProtocol.current();
        final String key, prompt, data;
        final Map<Scope,List<Reply>> listeners = new LinkedHashMap<>();
        final Result stream;
        final int characters;
        int priority, attempts, limits;
        long after;
        Call call;

        Job(String key, int priority, String prompt, String data, int characters, Result stream) {
            this.key=key;
            this.priority=priority;
            this.prompt=prompt;
            this.data=data;
            this.characters=characters;
            this.stream=stream;
        }

        void start() {
            try {
                if (client==null) client = CaptionNetwork.configure(new OkHttpClient.Builder()).followRedirects(false).build();
                Request request = protocol.request(prefs.getString("base",""),prefs.getString("model",""),
                        prefs.getString("key",""),prefs.getString("aiHeaders","{}"),prompt,data,stream!=null);
                int timeout = RequestPolicy.timeout(prefs.getInt("timeout",20),characters);
                if (CaptionSettings.debug) android.util.Log.d("CaptionFlow","Request timeoutMs="+timeout+" attempt="+(attempts+1));
                call = client.newBuilder().readTimeout(timeout,TimeUnit.MILLISECONDS).callTimeout(timeout,TimeUnit.MILLISECONDS)
                        .build().newCall(request);
                call.enqueue(this);
            } catch (Exception invalid) {
                report(400,null,0);
            }
        }

        public void onFailure(Call request, java.io.IOException error) {
            report(error instanceof java.io.InterruptedIOException ? 408 : -1,null,0);
        }

        public void onResponse(Call request, Response response) {
            try (Response reply = response) {
                if (!reply.isSuccessful()) {
                    int code = reply.code();
                    if (code==429 && reply.peekBody(4096).string().contains("\"insufficient_quota\"")) code=402;
                    report(code,null,RequestPolicy.retryAfter(reply.header("Retry-After"),System.currentTimeMillis()));
                    return;
                }
                String value;
                if (stream!=null && reply.header("Content-Type","").contains("text/event-stream")) {
                    StringBuilder output = new StringBuilder();
                    String row;
                    AiProtocol.Stream decoder = new AiProtocol.Stream(protocol);
                    while (!decoder.done && (row=reply.body().source().readUtf8Line())!=null) {
                        if (!row.startsWith("data:")) continue;
                        String chunk = row.substring(5).trim();
                        String delta = decoder.accept(chunk);
                        if (delta.isEmpty()) continue;
                        output.append(delta);
                        if (output.length()>512*1024) { report(413,null,0); return; }
                        String partial = output.toString();
                        main.post(() -> { if (jobs.get(key)==this) stream.done(partial); });
                    }
                    if (!decoder.done) { report(422,null,0); return; }
                    value = output.toString();
                } else {
                    value = protocol.read(new JSONObject(reply.peekBody(512*1024).string()),false);
                }
                value = Segmentation.clean(value);
                report(value.isEmpty() ? 422 : 200,value.isEmpty() ? null : value,0);
            } catch (AiProtocol.Truncated truncated) { report(413,null,0); }
            catch (java.io.InterruptedIOException timeout) { report(408,null,0); }
            catch (java.io.IOException network) { report(-1,null,0); }
            catch (Exception malformed) { report(422,null,0); }
        }

        void report(int code, String value, long retryAfter) {
            main.post(() -> {
                if (jobs.get(key)!=this) return;
                call = null;
                status = code;
                if (CaptionSettings.debug) android.util.Log.d("CaptionFlow","Response status="+code);
                long now = SystemClock.uptimeMillis();
                if (RequestPolicy.permanent(code)) blocked = code;
                if (code==429 && limits++<8 && policy.limit(now,retryAfter)) {
                    schedule();
                    return;
                }
                if ((code<0 || code==408 || code==409 || code>=500) && attempts<3) {
                    long delay = 1000L<<attempts++;
                    after = now+Math.max(retryAfter,(long)(delay*(1+Math.random()*0.1)));
                    schedule();
                    return;
                }
                if (code==200) policy.recovered();
                finish(code,value);
            });
        }

        void finish(int code, String value) {
            if (jobs.get(key)!=this) return;
            jobs.remove(key);
            main.post(pump);
            for (List<Reply> callbacks : listeners.values()) for (Reply callback : callbacks) callback.done(code,value);
        }
    }

    public static void bind(TextView view) {
        if (prefs==null || !prefs.getBoolean("metadata",false) || !CaptionSettings.configured()) return;
        String original = view.getText().toString();
        if (original.trim().isEmpty()) return;
        view.postDelayed(() -> {
            if (!view.isShown() || !original.contentEquals(view.getText())) return;
            String task = "Translate into "+prefs.getString("target","简体中文")+". Return just the translation. Preserve names, links and numbers.";
            cached(metadata,"metadata",4,task,original,value -> !value.isEmpty(),value -> {
                if (value!=null && original.contentEquals(view.getText()) && !value.equals(original)) {
                    view.setText(android.text.TextUtils.concat(value,"\n",view.getText()));
                    if (CaptionSettings.debug) android.util.Log.d("CaptionFlow","Metadata translated");
                }
            });
        },500);
    }
}
