package com.liskovsoft.smartyoutubetv2.common.captions;

import android.os.Handler;
import android.os.Looper;
import java.util.*;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionSettings.prefs;

final class TranslationSession {
    interface Segments { void done(List<Cue> output, boolean failed); }
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String target = prefs.getString("target","简体中文");
    private final String instructions = prefs.getString("rules",TranslationRules.RULES)+"\n"+prefs.getString("translationPrompt","");
    private final String content = prefs.getString("content",TranslationRules.CONTENT);
    private final String segmentPrompt = prefs.getString("segmentPrompt","");
    private final boolean aware = prefs.getBoolean("context",true);
    final boolean recut = prefs.getBoolean("recut",true);
    final int count = prefs.getInt("batch",4), limit = prefs.getInt("characters",1000);
    final TextService.Scope scope;
    final String identity, language;
    private final List<Cue> track;
    final boolean sameLanguage;
    final Segmentation optimizer;
    private final Glossary glossary;
    private final Map<String,List<TextService.Result>> waiting = new HashMap<>();
    String title = "", description = "", summary = "";

    TranslationSession(TextService.Scope scope, String language, List<Cue> track, Video video) {
        this.scope = scope;
        this.language = language;
        sameLanguage = TranslationRules.same(language,target);
        optimizer = new Segmentation(language);
        this.track=track;
        identity = track instanceof CueStore ? ((CueStore)track).identity :
                TranslationRules.identity(TranslationRules.transcript(track));
        glossary = new Glossary(prefs.getString("terms",""),target,CaptionSession.videoId);
        metadata(video);
    }

    void metadata(Video video) {
        if (video==null) return;
        String fullTitle=video.getTitleFull();
        if (fullTitle!=null) title=fullTitle;
        if (video.description!=null) description=video.description.toString();
    }

    void cancel() {
        scope.cancel();
        waiting.clear();
    }

    void summarize(Runnable done) {
        if (!aware || sameLanguage || !summary.isEmpty()) {
            done.run();
            return;
        }
        String task = "In "+target+", give a short context note for a subtitle translator. Identify the topic, names, speakers and ambiguous terms in 100 words.";
        TextService.transcript(scope,track,false,transcript -> {
            if (transcript==null) { done.run(); return; }
            summarize(task,title+"\n"+description+"\n"+transcript,done);
        });
    }

    private void summarize(String task,String data,Runnable done) {
        String key = TextService.key("summary",task,data);
        TextService.read(scope,key,hit -> {
            if (hit!=null) {
                summary = hit;
                done.run();
                return;
            }
            TextService.request(scope,2,task,data,data.length(),null,(status,value) -> {
                if (value!=null) {
                    summary=value;
                    TextService.store(key,value);
                }
                done.run();
            });
        });
    }

    void segment(List<Cue> chunk, boolean useAI, int priority, Segments callback) {
        if (!useAI) {
            callback.done(optimizer.optimize(chunk),false);
            return;
        }
        String task = "Reconstruct complete sentences from fragments {s,e,t} in their original language. "
                +"Use the supplied absolute millisecond start and end times, without overlap. Preserve every word in order. "
                +"Add punctuation, never translate. Aim for 15 words or 30 CJK characters. Split at pauses over 1000 ms. "
                +"Output ONLY blocks separated by blank lines using two lines each: integer milliseconds then original text. Example:\n"
                +"1230 --> 3870\nThis is a sentence.\n\n3870 --> 5910\nThis is another.\n"+segmentPrompt;
        TextService.cached(scope,"segmentation",priority,task,Segmentation.encode(chunk),value -> {
            List<Cue> output = Segmentation.parse(value);
            return Segmentation.covers(chunk,output) && Segmentation.retainsWords(chunk,output);
        },value -> {
            List<Cue> result = value==null ? optimizer.optimize(chunk) : optimizer.optimizeResponse(chunk,Segmentation.parse(value));
            if (CaptionSettings.debug) android.util.Log.d("CaptionFlow",(value==null ? "Local" : "AI")+" segmentation "+chunk.size()+" -> "+result.size());
            callback.done(result,value==null);
        });
    }

    private static final class Item {
        final String key, text, terms;
        Item(String key, String text, String terms) {
            this.key=key;
            this.text=text;
            this.terms=terms;
        }
    }

    static String fingerprint(String source, String target, String text, String rules, String content,
                              String terms, boolean aware, String identity) {
        return TranslationCache.key(source,target,text,rules,content,terms,String.valueOf(aware),identity);
    }

    void translate(List<Cue> batch, int priority, Runnable done) {
        List<Item> missing = new ArrayList<>();
        int[] pending = {batch.size()}, reads = {0};
        for (Cue line : batch) {
            String text = line.text.trim();
            String terms = glossary.match(text);
            String key = TextService.key("line",fingerprint(language,target,text,instructions,content,terms,aware,identity));
            List<TextService.Result> listeners = waiting.get(key);
            if (listeners==null) {
                listeners = new ArrayList<>();
                waiting.put(key,listeners);
                reads[0]++;
                TextService.read(scope,key,hit -> {
                    if (hit==null) missing.add(new Item(key,text,terms));
                    else deliver(key,hit);
                    if (--reads[0]==0 && !missing.isEmpty()) request(missing,priority,0);
                });
            }
            listeners.add(value -> {
                line.translated=value;
                if (--pending[0]==0) done.run();
            });
        }
    }

    private void deliver(String key, String value) {
        List<TextService.Result> listeners = waiting.remove(key);
        if (listeners!=null) for (TextService.Result listener : listeners) listener.done(value);
    }

    private void request(List<Item> items, int priority, int attempt) {
        StringBuilder numbered = new StringBuilder();
        Set<String> terms = new LinkedHashSet<>();
        int characters = 0;
        for (int index=0; index<items.size(); index++) {
            Item item = items.get(index);
            if (index>0) numbered.append('\n');
            numbered.append('[').append(index+1).append("]\n").append(item.text);
            characters+=item.text.length();
            if (!item.terms.isEmpty()) terms.addAll(Arrays.asList(item.terms.split("\n")));
        }
        String task = TranslationRules.replace(instructions,target,title,description,summary,"")
                +"\nReturn only the translated segments. Preserve every [number] on a separate line before its translation, starting at [1].";
        if (!terms.isEmpty()) task+="\nApply these terms:\n"+android.text.TextUtils.join("\n",terms);
        String data = TranslationRules.replace(content,target,title,description,summary,numbered.toString());
        TextService.request(scope,priority,task,data,characters,null,(code,value) -> {
            List<String> result = TranslationRules.parse(value);
            if (code==200 && result.size()!=items.size() && attempt<3) {
                main.postDelayed(scope.guard(() -> request(items,priority,attempt+1)),1000L<<attempt);
                return;
            }
            if (items.size()>1 && (code==413 || code==200 && result.size()!=items.size())) {
                for (Item item : items) request(Collections.singletonList(item),priority,0);
                return;
            }
            if (CaptionSettings.debug) android.util.Log.d("CaptionFlow","Translation status="+code+" rows="+result.size()+"/"+items.size()+" summary="+!summary.isEmpty());
            for (int index=0; index<items.size(); index++) {
                Item item = items.get(index);
                String text = result.size()==items.size() ? result.get(index) : "";
                if (!text.isEmpty()) TextService.store(item.key,text);
                deliver(item.key,text.isEmpty() ? null : text);
            }
        });
    }
}
