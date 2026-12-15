package com.liskovsoft.smartyoutubetv2.common.captions;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import java.util.*;
import okhttp3.*;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionSettings.prefs;

public final class CaptionTranslator {
    private final View centerControl;

    public CaptionTranslator() {
        this(null);
    }

    public CaptionTranslator(View centerControl) {
        this.centerControl=centerControl;
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Runnable refresh = CaptionTranslator::tick;
    private static final Set<Cue> processed = new HashSet<>();
    private static final Set<Cue> localFallbacks = new HashSet<>();
    private static final Set<Cue> ready = new HashSet<>();
    private static final Map<Cue,Long> retry = new HashMap<>();
    private static volatile int revision;
    static String language = "";
    static List<Cue> raw = Collections.emptyList();
    static List<Cue> cues = Collections.emptyList();
    private static List<Cue> window = Collections.emptyList();
    private static int page = -1, offset;
    private static final java.util.concurrent.Executor pages = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static boolean loading;

    private static void clearWindow() {
        page=-1;
        offset=0;
        window=cues=Collections.emptyList();
    }

    static List<Cue> transcript() {
        if (!CaptionSession.active() || window.isEmpty()) return raw;
        List<Cue> active=new ArrayList<>(cues);
        if (!(raw instanceof CueStore)) return active;
        return ((CueStore)raw).transcript(offset,offset+window.size(),active);
    }

    static int transcriptIndex(long time) {
        if (!CaptionSession.active() || window.isEmpty()) return Timeline.at(raw,time);
        int index=Timeline.at(cues,time);
        return index<0 ? -1 : offset+index;
    }

    private static void follow(long time) {
        if (loading || raw.isEmpty()) return;
        if (!(raw instanceof CueStore)) {
            if (page<0) install(0,0,raw);
            return;
        }
        CueStore store=(CueStore)raw;
        int target=store.page(time);
        if (target==page) return;
        int first=store.first(target-1), end=store.first(target+CueStore.WINDOW-1);
        List<Cue> previousWindow=window;
        int oldOffset=offset;
        loading=true;
        pages.execute(() -> {
            List<Cue> loaded;
            try {
                loaded=store.window(first,end,previousWindow,oldOffset);
            } catch (IllegalStateException failure) {
                loaded=Collections.emptyList();
            }
            List<Cue> result=loaded;
            main.post(() -> {
                loading=false;
                if (raw!=store || previousWindow!=window || !CaptionSession.active()) return;
                if (result.isEmpty()) {
                    cancel();
                    CaptionExport.cancel();
                    CueStore.release(raw);
                    raw=Collections.emptyList();
                    session=null;
                    trackKey=null;
                    processed.clear();
                    localFallbacks.clear();
                    ready.clear();
                    clearWindow();
                    SourceTrack.retry();
                    return;
                }
                PlaybackView player=CaptionSession.playback.get();
                if (player!=null && store.page(player.getPositionMs())==target) install(target,first,result);
                tick();
            });
        });
    }

    private static void install(int target,int first,List<Cue> lines) {
        List<Cue> next=new ArrayList<>();
        if (session.sameLanguage && !original() || !CaptionSettings.configured() || original() && !prefs.getBoolean("punctuate",false)) {
            next=preSegmented ? new ArrayList<>(lines) : session.optimizer.optimize(lines);
            if (session.sameLanguage && !original()) for (Cue item:next) item.translated=item.text;
        } else {
            Set<Cue> keep=new HashSet<>(lines);
            processed.retainAll(keep);
            localFallbacks.retainAll(keep);
            int left=Math.max(first,offset),right=Math.min(first+lines.size(),offset+window.size());
            if (left<right) {
                next.addAll(lines.subList(0,left-first));
                long start=lines.get(left-first).start,end=lines.get(right-first-1).end;
                for (Cue cue:cues) if (cue.start>=start && cue.start<end) next.add(cue);
                next.addAll(lines.subList(right-first,lines.size()));
                for (Map.Entry<Cue,Long> entry:retry.entrySet()) {
                    if (entry.getValue()==Long.MAX_VALUE && (entry.getKey().start<start || entry.getKey().start>=end)) {
                        cancel();
                        break;
                    }
                }
            } else {
                if (!window.isEmpty()) cancel();
                next.addAll(lines);
            }
            Set<Cue> active=new HashSet<>(next);
            ready.retainAll(active);
            retry.keySet().retainAll(active);
            if (preSegmented) ready.addAll(next);
        }
        window=lines;
        cues=next;
        offset=first;
        page=target;
    }
    static String summary = "";
    private static boolean summarizing, splitting, wasPlaying;
    static boolean preSegmented;
    private static long summaryRetry, resumed;
    private static TranslationSession session;
    private static WaitingNotice waiting = new WaitingNotice();

    static final class WaitingNotice {
        private long until = -1;
        private Cue first;

        boolean show(Cue pending, long now) {
            if (until < 0 && pending != null) {
                first = pending;
                until = now + 1500;
            }
            if (first != pending || now >= until) first = null;
            return first != null;
        }
    }
    private static String trackKey;
    private static final java.util.concurrent.atomic.AtomicLong requestId = new java.util.concurrent.atomic.AtomicLong();
    private static long previous = -1;
    private static String fallback = "";
    private static boolean attached;
    private static boolean hovered, held;
    private static long settled;
    private static final Runnable pause = () -> {
        PlaybackView player = CaptionSession.playback.get();
        if (hovered && player != null && player.isPlaying() && prefs.getBoolean("hover",false)) {
            held = true;
            player.setPlayWhenReady(false);
        }
    };

    static void reload() {
        CaptionExport.cancel();
        cancel();
        TextService.reconfigure();
        session = null;
        summaryRetry = 0;
        processed.clear();
        localFallbacks.clear();
        ready.clear();
        clearWindow();
        summary = "";
        CaptionOverlay.restyle();
        tick();
    }

    static void reset() {
        waiting = new WaitingNotice();
        CaptionExport.cancel();
        cancel();
        session = null;
        summaryRetry = 0;
        trackKey = null;
        language = "";
        preSegmented = false;
        SourceTrack.reset();
        CueStore.release(raw);
        raw = Collections.emptyList();
        clearWindow();
        summary = "";
        processed.clear();
        localFallbacks.clear();
        ready.clear();
        toggle();
    }

    private static void cancel() {
        main.removeCallbacks(refresh);
        retry.clear();
        splitting = summarizing = false;
        if (session!=null) session.cancel();
    }

    static void toggle() {
        waiting.show(null, 0);
        revision++;
        if (!CaptionSession.active()) CaptionExport.cancelTranslation();
        processed.removeAll(localFallbacks);
        localFallbacks.clear();
        main.removeCallbacks(pause);
        if (held && CaptionSession.playback.get()!=null) CaptionSession.playback.get().setPlayWhenReady(true);
        hovered = held = wasPlaying = false;
        resumed = 0;
        settled = 0;
        cancel();
        attached=false;
        CaptionOverlay.detach();
        previous = -1;
        fallback = "";
    }

    public static void seek() {
        if (!CaptionSession.active()) return;
        if (session!=null) cancel();
        previous=-1;
        settled=SystemClock.uptimeMillis()+200;
        main.removeCallbacks(refresh);
        main.post(refresh);
    }

    static void ensureSource() {
        int version=revision;
        main.postDelayed(() -> {
            if (version==revision && CaptionSession.active() && raw.isEmpty()) SourceTrack.retry();
        },1500);
    }

    private static void retryFailures() {
        Iterator<Long> iterator=retry.values().iterator();
        while (iterator.hasNext()) if (iterator.next()!=Long.MAX_VALUE) iterator.remove();
    }

    private static boolean hasFailures() {
        for (long value : retry.values()) if (value!=Long.MAX_VALUE) return true;
        return TextService.blocked();
    }

    public static void foreground() {
        if (!CaptionSession.active() || !TextService.blocked()) return;
        TextService.resume();
        retryFailures();
        main.post(refresh);
    }

    public static boolean enabled() {
        return prefs != null;
    }

    public static OkHttpClient.Builder observe(OkHttpClient.Builder builder) {
        return builder.addInterceptor(chain -> {
            Request request = chain.request();
            if (!request.url().encodedPath().endsWith("/timedtext")) return chain.proceed(request);
            if (request.url().queryParameter("tlang") != null)
                request = request.newBuilder().url(request.url().newBuilder().removeAllQueryParameters("tlang").build()).build();
            int version = revision;
            HttpUrl url = request.url();
            String video = url.queryParameter("v");
            if (video!=null && !video.equals(CaptionSession.videoId)) return chain.proceed(request);
            if (!SourceTrack.matches(url)) return chain.proceed(request);
            long serial = requestId.incrementAndGet();
            Response response = chain.proceed(request);
            if (!CaptionSession.active() || version != revision) return response;
            if (!response.isSuccessful()) {
                main.post(() -> {
                    if (version==revision && serial==requestId.get() && raw.isEmpty()) SourceTrack.failure(response.code());
                });
                return response;
            }
            try {
                ResponseBody snapshot=response.peekBody(16777217);
                if (snapshot.contentLength()>=16777217) {
                    main.post(() -> { if (version==revision && serial==requestId.get()) SourceTrack.failure(413); });
                    return response;
                }
                String body = snapshot.string();
                SourceTrack source = SourceTrack.parse(url,body);
                main.post(() -> {
                    if (version==revision && serial==requestId.get() && CaptionSession.active() && raw.isEmpty()) SourceTrack.observe(source);
                    else CueStore.release(source.lines);
                });
            } catch (java.io.IOException | RuntimeException ignored) {
                main.post(() -> { if (version==revision && serial==requestId.get() && raw.isEmpty()) SourceTrack.retry(); });
                return response;
            }
            return response;
        });
    }

    static void accept(SourceTrack source) {
        if (!source.current() || source.lines.isEmpty() || source.key.equals(trackKey)) {
            if (source.lines!=raw) CueStore.release(source.lines);
            return;
        }
        CaptionExport.cancel();
        cancel();
        trackKey=source.key;
        language=source.language;
        CueStore.release(raw);
        raw=source.lines;
        preSegmented=source.animated;
        session=null;
        summaryRetry=0;
        clearWindow();
        processed.clear();
        localFallbacks.clear();
        ready.clear();
        summary="";
        tick();
    }

    static void hover(boolean inside) {
        if (inside==hovered) return;
        hovered=inside;
        main.removeCallbacks(pause);
        if (inside) main.postDelayed(pause,500);
        else if (held) {
            held=false;
            PlaybackView player=CaptionSession.playback.get();
            if (player!=null) player.setPlayWhenReady(true);
        }
    }

    public void update(View view, String text) {
        if (!CaptionSession.active()) return;
        fallback = text;
        attach(view);
    }

    public void attach(View view) {
        if (!CaptionSession.active()) return;
        CaptionOverlay.attach(view,centerControl);
        attached=true;
        tick();
    }

    private static boolean original() { return prefs.getInt("mode",1) == 0; }

    private static void tick() {
        main.removeCallbacks(refresh);
        PlaybackView player = CaptionSession.playback.get();
        if (player == null || !CaptionSession.active()) return;
        if (player.isPlayingAd()) {
            previous=-1;
            CaptionOverlay.show("","",false,false);
            main.postDelayed(refresh,150);
            return;
        }
        long time = player.getPositionMs();
        long now = SystemClock.uptimeMillis();
        boolean playing = player.isPlaying();
        if (!wasPlaying && playing && hasFailures()) resumed=now+500;
        wasPlaying=playing;
        if (playing && resumed>0 && now>=resumed) {
            TextService.resume();
            retryFailures();
            resumed=0;
        }
        if (previous >= 0 && (time<previous-150 || time-previous>Math.max(800,player.getSpeed()*500))) {
            settled = now+200;
        }
        previous = time;
        if (session==null && !raw.isEmpty()) {
            session=new TranslationSession(TextService.playback,language,raw,player.getVideo());
        }
        follow(time);
        int index = Timeline.at(cues,time);
        Cue current = index < 0 ? new Cue(time,time+1,raw.isEmpty() ? fallback : "") : cues.get(index);
        if (attached) {
            boolean pending=index>=0 && current.translated==null && !original() && CaptionSettings.configured();
            String message=raw.isEmpty() && fallback.isEmpty() ? SourceTrack.message(now) : "";
            boolean obscured = !player.captionsUnobstructed();
            boolean notice = waiting.show(pending && !obscured && CaptionOverlay.hostVisible() ? current : null, now);
            if (notice) message = TextService.message(retry.containsKey(current) && retry.get(current) != Long.MAX_VALUE);
            CaptionOverlay.show(pending ? current.text : source(current), message.isEmpty() ? translation(current) : message,
                    pending || !message.isEmpty(), obscured);
        }
        if (now>=settled && session!=null && !loading && !window.isEmpty() && CaptionSettings.configured() && !TextService.blocked()
                && (original() ? prefs.getBoolean("punctuate",false) : !session.sameLanguage)) {
            float speed = Math.min(4,Math.max(1,player.getSpeed()));
            Video video = player.getVideo();
            session.metadata(video);
            if (!original() && prefs.getBoolean("context",true) && !summarizing && summary.isEmpty() && now>=summaryRetry) {
                summarizing=true;
                session.summarize(() -> {
                    summary=session.summary;
                    summarizing=false;
                    summaryRetry=SystemClock.uptimeMillis()+10000;
                });
            }
            if (!preSegmented && !splitting) segment(time,speed);
            if (!original()) translate(time,speed);
        }
        if (!raw.isEmpty() || attached) main.postDelayed(refresh,150);
    }

    private static void segment(long time, float speed) {
        List<Cue> chunk = Timeline.nextChunk(window,processed,time,speed);
        if (chunk.isEmpty()) return;
        splitting = true;
        session.segment(chunk,original() || session.recut,chunk.get(0).start<=time+1000 ? 0 : 2,(output,failed) -> {
            splitting = false;
            if (!window.contains(chunk.get(0))) return;
            processed.addAll(chunk);
            if (failed) localFallbacks.addAll(chunk);
            long start=chunk.get(0).start, end=chunk.get(chunk.size()-1).end;
            for (Cue line : cues) if (line.end>start && line.start<end) {
                ready.remove(line);
                retry.remove(line);
            }
            ready.addAll(output);
            Segmentation.replace(cues,chunk,output);
            main.post(refresh);
        });
    }

    private static void translate(long time, float speed) {
        long now = SystemClock.uptimeMillis();
        int cursor = 0;
        while (cursor < cues.size()) {
            List<Cue> batch = new ArrayList<>();
            int length = 0;
            while (cursor < cues.size() && batch.size() < prefs.getInt("batch",4)) {
                Cue line = cues.get(cursor);
                if (batch.isEmpty() && line.start > time+30000*speed) break;
                if (!ready.contains(line) || line.translated != null || line.start < time-5000 && line.end<=time
                        || (retry.containsKey(line) && retry.get(line)>now)) {
                    cursor++;
                    continue;
                }
                if (!batch.isEmpty() && length+line.text.length()>prefs.getInt("characters",1000)) break;
                batch.add(line);
                length += line.text.length();
                retry.put(line,Long.MAX_VALUE);
                cursor++;
            }
            if (batch.isEmpty()) return;
            resumed=0;
            session.translate(batch,batch.get(0).start<=time+1000 ? 0 : 1,() -> {
                for (Cue line : batch) if (ready.contains(line) && line.translated!=null) {
                    retryFailures();
                    break;
                }
                for (Cue line : batch) {
                    if (!ready.contains(line)) continue;
                    if (line.translated==null) retry.put(line,SystemClock.uptimeMillis()+10000);
                    else retry.remove(line);
                }
                main.post(refresh);
            });
        }
    }

    private static String source(Cue line) {
        return prefs.getInt("mode",1)==2 && CaptionSettings.configured() ? "" : line.text;
    }

    private static String translation(Cue line) {
        return original() || line.translated==null || prefs.getInt("mode",1)==1 && line.translated.equals(line.text) ? "" : line.translated;
    }

    static CharSequence styled(Cue line) {
        String main=source(line), target=translation(line);
        if (main.isEmpty()) return target;
        if (target.isEmpty()) return main;
        return prefs.getBoolean("below",false) ? main+"\n"+target : target+"\n"+main;
    }
}
