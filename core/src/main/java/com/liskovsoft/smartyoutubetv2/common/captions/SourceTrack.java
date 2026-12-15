package com.liskovsoft.smartyoutubetv2.common.captions;

import android.os.Handler;
import android.os.Looper;
import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle;
import com.liskovsoft.sharedutils.okhttp.CaptionNetwork;
import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import okhttp3.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class SourceTrack {
    private static volatile HttpUrl selected;
    private static SourceTrack backup;
    private static int generation, attempts;
    private static Call pending;
    static String state = "";
    private static long hideErrorAt;

    static String message(long now) {
        if (state.isEmpty() || pending!=null) {
            hideErrorAt=0;
            return state;
        }
        if (hideErrorAt==0) hideErrorAt=now+5000;
        return now<hideErrorAt ? state : "";
    }
    final String video, language, key;
    List<Cue> lines = new ArrayList<>();
    boolean animated, json;

    private static String parameter(HttpUrl url, String name) {
        String value=url.queryParameter(name);
        return value==null ? "" : value;
    }

    private static String id(HttpUrl url) {
        return TranslationCache.key(parameter(url,"v"),parameter(url,"lang"),parameter(url,"kind"),
                parameter(url,"name"),parameter(url,"vssId"),parameter(url,"track"),parameter(url,"variant"));
    }

    static boolean matches(HttpUrl url) {
        HttpUrl current=selected;
        return current==null || id(current).equals(id(url));
    }

    SourceTrack(HttpUrl url) {
        video=parameter(url,"v");
        language=parameter(url,"lang");
        key=id(url);
    }

    boolean current() {
        return (video.isEmpty() || video.equals(CaptionSession.videoId)) && (selected==null || id(selected).equals(key));
    }

    static void reset() {
        generation++;
        attempts=0;
        hideErrorAt=0;
        selected=null;
        if (backup!=null) CueStore.release(backup.lines);
        backup=null;
        state="";
        if (pending!=null) pending.cancel();
        pending=null;
    }

    static MediaSubtitle choose(String video, List<MediaSubtitle> choices, String original) {
        int best=-1;
        MediaSubtitle selection=null;
        String preferred=com.liskovsoft.sharedutils.okhttp.CaptionIndex.get(video);
        if (original==null || original.isEmpty()) {
            for (MediaSubtitle item : choices) {
                if (item==null || item.getBaseUrl()==null || item.getLanguageCode()==null) continue;
                HttpUrl url=HttpUrl.parse(item.getBaseUrl());
                if (url==null || url.queryParameter("tlang")!=null || "timing-optimized".equals(parameter(url,"variant"))) continue;
                if ("asr".equals(item.getType()) || "asr".equals(parameter(url,"kind"))) {
                    original=item.getLanguageCode();
                    break;
                }
            }
        }
        if ((original==null || original.isEmpty()) && CaptionSettings.prefs!=null) {
            Set<String> languages=new TreeSet<>(CaptionSettings.prefs.getStringSet("prefer",Collections.singleton("en")));
            languages.removeAll(CaptionSettings.prefs.getStringSet("block",Collections.emptySet()));
            if (!languages.isEmpty()) original=languages.contains("en") ? "en" : languages.iterator().next();
        }
        for (MediaSubtitle item : choices) {
            if (item==null || item.getBaseUrl()==null || item.getLanguageCode()==null) continue;
            HttpUrl url=HttpUrl.parse(item.getBaseUrl());
            if (url==null || url.queryParameter("tlang")!=null) continue;
            boolean auto="asr".equals(item.getType()) || "asr".equals(parameter(url,"kind"));
            int score=auto ? 0 : item.getName()==null || item.getName().isEmpty() ? 2 : 1;
            if (original!=null && TranslationRules.same(item.getLanguageCode(),original)) score+=4;
            if (preferred!=null && preferred.equals(item.getVssId())) score+=8;
            if (selected!=null && id(selected).equals(id(url))) score+=16;
            if (score>best) {
                best=score;
                selection=item;
            }
        }
        if (video!=null && video.equals(CaptionSession.videoId) && selection!=null) {
            HttpUrl url=HttpUrl.parse(selection.getBaseUrl());
            if (selected!=null && !id(selected).equals(id(url))) CaptionTranslator.reset();
            selected=url;
            if (CaptionSettings.debug) android.util.Log.d("CaptionFlow","Source "+selection.getLanguageCode()+" default="+(preferred!=null)+" original="+original);
        }
        return selection;
    }

    static void observe(SourceTrack track) {
        if (!track.current()) { CueStore.release(track.lines); return; }
        if (track.lines.isEmpty()) { retry(); return; }
        if (!track.json && selected!=null && selected.isHttps() && supported(selected)) {
            if (backup!=null) CueStore.release(backup.lines);
            backup=track;
            retry();
        } else CaptionTranslator.accept(track);
    }

    static void failure(int status) {
        hideErrorAt=0;
        if (status>=500 || status==0) { retry(); return; }
        state=status==413 ? CaptionSettings.label("Source track too large","字幕文件过大")
                : CaptionSettings.label("Could not load captions","字幕加载失败")+" · "+status;
    }

    private static boolean supported(HttpUrl url) {
        String host=url.host();
        return host.equals("youtube.com") || host.endsWith(".youtube.com") || host.endsWith(".googlevideo.com");
    }

    static void retry() {
        if (pending!=null) return;
        hideErrorAt=0;
        if (selected==null || !selected.isHttps() || !supported(selected)) {
            state=CaptionSettings.label("No caption track available","暂无可用字幕轨道");
            return;
        }
        int version=generation;
        attempts++;
        state=CaptionSettings.label("Loading source track…","正在获取原文字幕…");
        HttpUrl url=attempts==1 ? selected.newBuilder().setQueryParameter("fmt","json3").build() : selected;
        pending=CaptionNetwork.configure(new OkHttpClient.Builder()).followRedirects(false).callTimeout(15,TimeUnit.SECONDS)
                .build().newCall(new Request.Builder().url(url).build());
        pending.enqueue(new Callback() {
            public void onFailure(Call call, java.io.IOException failure) { finish(null,0); }
            public void onResponse(Call call, Response response) {
                try (Response reply=response) {
                    finish(reply.isSuccessful() ? parse(url,reply.peekBody(16777217).string()) : null,reply.code());
                } catch (Exception error) { finish(null,0); }
            }
            void finish(SourceTrack result, int status) {
                Handler main=new Handler(Looper.getMainLooper());
                main.post(() -> {
                    if (version!=generation) {
                        if (result!=null) CueStore.release(result.lines);
                        return;
                    }
                    pending=null;
                    if ((result==null || result.lines.isEmpty()) && backup!=null) {
                        SourceTrack fallback=backup;
                        backup=null;
                        attempts=0;
                        state="";
                        CaptionTranslator.accept(fallback);
                        return;
                    }
                    if (result!=null && !result.lines.isEmpty()) {
                        attempts=0;
                        if (backup!=null) CueStore.release(backup.lines);
                        backup=null;
                        state="";
                        CaptionTranslator.accept(result);
                    } else if (attempts<3 && (status==0 || status==200 || status>=500)) {
                        main.postDelayed(() -> { if (generation==version) retry(); },500);
                    } else {
                        state=CaptionSettings.label("No captions or source unavailable","暂无字幕或获取失败")+" "+status;
                        attempts=0;
                    }
                });
            }
        });
    }

    static String clean(String text) {
        String words=text.replaceAll("\\[.*?\\]|\\(.*?\\)","");
        return words.replace("♪","").replace("🎵","").replace("🎶","").trim().isEmpty() ? "" : words;
    }

    static SourceTrack parse(HttpUrl url, String text) {
        SourceTrack result=new SourceTrack(url);
        if (text.length()>=16777217) return result;
        if (text.trim().startsWith("{")) {
            result.json=true;
            try {
                result.decode(new JSONObject(text).getJSONArray("events"));
            } catch (JSONException invalid) { result.lines.clear(); }
        } else {
            for (Cue line : Timeline.read(text)) {
                String words=clean(line.text).trim();
                if (!words.isEmpty()) add(result.lines,new Cue(line.start,line.end,words));
            }
        }
        result.lines=CueStore.store(result.lines);
        return result;
    }

    static void add(List<Cue> output, Cue next) {
        if (!output.isEmpty()) {
            int index=output.size()-1;
            Cue previous=output.get(index);
            if (previous.start>next.start) return;
            if (previous.end>next.start) {
                if (previous.start==next.start) output.remove(index);
                else output.set(index,new Cue(previous.start,next.start,previous.text));
            }
        }
        if (next.end>next.start) output.add(next);
    }

    private static final class Event {
        final int position;
        final long start,end;
        final boolean separator, marked;
        final List<String> words=new ArrayList<>();
        final List<Long> offsets=new ArrayList<>();
        final String text, normalized;
        Event(JSONObject data) {
            position=data.optInt("wpWinPosId",-1);
            start=data.optLong("tStartMs");
            end=start+data.optLong("dDurationMs");
            separator=data.optInt("aAppend")==1;
            StringBuilder body=new StringBuilder();
            JSONArray parts=data.optJSONArray("segs");
            if (parts!=null) for (int index=0; index<parts.length(); index++) {
                JSONObject segment=parts.optJSONObject(index);
                if (segment==null) continue;
                String word=clean(segment.optString("utf8",""));
                if (word.isEmpty()) continue;
                words.add(word);
                offsets.add(start+segment.optLong("tOffsetMs"));
                body.append(word);
            }
            marked=body.indexOf("/")>=0 || body.indexOf("\u200b")>=0;
            text=body.toString().replace("\u200b","").replaceAll("\\s+"," ").trim();
            normalized=text.replace("/","").replaceAll("\\s+"," ").trim();
        }
    }

    private static boolean family(String left, String right, int minimum) {
        int length=Math.min(left.length(),right.length());
        return left.equalsIgnoreCase(right) || length>=minimum && left.regionMatches(true,0,right,0,length);
    }

    private void decode(JSONArray data) throws JSONException {
        List<Event> events=new ArrayList<>();
        Map<Long,Integer> positions=new HashMap<>();
        Map<Integer,Event> previous=new HashMap<>();
        Map<Integer,int[]> stats=new HashMap<>();
        int shortCount=0, highest=-1;
        boolean karaoke=false, stylized=false, scrolling=false;
        for (int index=0; index<data.length(); index++) {
            JSONObject row=data.getJSONObject(index);
            Event event=new Event(row);
            events.add(event);
            scrolling|=event.separator && row.has("wWinId");
            if (event.position<0) continue;
            if (event.end-event.start<=100) shortCount++;
            highest=Math.max(highest,event.position);
            Integer old=positions.put(event.start,event.position);
            karaoke|=old!=null && old!=event.position;
            if (event.normalized.isEmpty()) continue;
            Event last=previous.put(event.position,event);
            int[] counts=stats.get(event.position);
            if (counts==null) stats.put(event.position,counts=new int[4]);
            counts[0]++;
            counts[2]+=event.normalized.length();
            if (event.marked) {
                counts[1]++;
                if (last!=null && event.start-last.start<=400 && family(last.normalized,event.normalized,0)) stylized|=++counts[3]>=3;
            }
        }
        animated=events.size()>=50 && shortCount*2>=events.size();
        if (!animated && stylized) {
            int primary=Collections.max(stats.keySet(),(left,right) -> {
                for (int index=0; index<3; index++) {
                    int diff=stats.get(left)[index]-stats.get(right)[index];
                    if (diff!=0) return diff;
                }
                return Integer.compare(left,right);
            });
            List<Event> front=new ArrayList<>(), rest=new ArrayList<>();
            for (Event event : events) if (event.position==primary) front.add(event);
            List<Cue> combined=merge(front);
            for (Event event : events) {
                if (event.position==primary) continue;
                boolean overlap=false;
                for (Cue line : combined) {
                    if (line.start>=event.end) break;
                    if (line.end>event.start) { overlap=true; break; }
                }
                if (!overlap) rest.add(event);
            }
            combined.addAll(merge(rest));
            Collections.sort(combined,(left,right) -> Long.compare(left.start,right.start));
            for (Cue line : combined) add(lines,line);
        } else if (animated || karaoke) {
            int primary=highest;
            for (Event event : events) if (event.position==3) { primary=3; break; }
            for (Event event : events) {
                if ((!animated && event.position!=primary) || event.text.isEmpty()) continue;
                Cue last=lines.isEmpty() ? null : lines.get(lines.size()-1);
                if (last!=null && last.text.equals(event.text)) lines.set(lines.size()-1,new Cue(last.start,event.end,last.text));
                else add(lines,new Cue(event.start,event.end,event.text));
            }
        } else {
            boolean recut=CaptionSettings.prefs==null || (CaptionSettings.prefs.getInt("mode",1)==0
                    ? CaptionSettings.prefs.getBoolean("punctuate",false) : CaptionSettings.prefs.getBoolean("recut",true));
            standard(events,scrolling && !recut);
        }
    }

    private static List<Cue> merge(List<Event> events) {
        List<Cue> result=new ArrayList<>();
        long previous=0;
        for (Event event : events) {
            String value=event.normalized;
            if (value.isEmpty()) continue;
            Cue last=result.isEmpty() ? null : result.get(result.size()-1);
            if (last!=null && event.start-previous<=1200 && family(last.text,value,10)) {
                result.set(result.size()-1,new Cue(last.start,event.end,last.text.length()>=value.length() ? last.text : value));
            } else add(result,new Cue(event.start,event.end,value));
            previous=event.start;
        }
        return result;
    }

    private void standard(List<Event> events, boolean rolling) {
        StringBuilder buffer=new StringBuilder();
        long start=0, end=0;
        boolean split=false;
        boolean compact=language.matches("(zh|ja|yue|th|lo|km|my).*");
        for (Event event : events) {
            if (rolling && event.separator) {
                end=event.end;
                continue;
            }
            for (int index=0; index<event.words.size(); index++) {
                String word=event.words.get(index);
                long offset=event.offsets.get(index);
                if (split) {
                    add(lines,new Cue(start,end,buffer.toString().trim()));
                    buffer.setLength(0);
                }
                if (buffer.length()==0) start=offset;
                else if (index==0 && !compact && !word.startsWith(" ") && buffer.charAt(buffer.length()-1)!=' ') buffer.append(' ');
                buffer.append(rolling ? word : word.trim().replaceAll("\\s+"," "));
                end=index+1<event.words.size() ? event.offsets.get(index+1) : event.end;
                if (rolling) end=Math.max(offset+200,end);
                split=!rolling || word.trim().matches(".*[,.。?？！!；;…؟۔]$") ||
                        (compact || language.startsWith("ko") ? buffer.length()>=30 : buffer.toString().trim().split("\\s+").length>=15);
            }
        }
        if (buffer.length()>0) add(lines,new Cue(start,end,buffer.toString().trim()));
    }
}
