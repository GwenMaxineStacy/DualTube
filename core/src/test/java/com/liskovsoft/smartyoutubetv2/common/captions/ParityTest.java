package com.liskovsoft.smartyoutubetv2.common.captions;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.util.*;
import okhttp3.HttpUrl;
import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle;
import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import static org.junit.Assert.*;

public class ParityTest {
    @Test public void tabletCaptionsClearCenterPlayButton() {
        int reserve=CaptionStyle.controlReserve(959,400);
        for (boolean top : new boolean[]{true,false}) {
            for (int offset : new int[]{0,10,50}) {
                float start=CaptionStyle.position(top,offset,959,180,reserve);
                assertTrue(start>=0 && start+180<=381);
            }
        }
        assertEquals(400,CaptionStyle.controlReserve(1000,1100));
    }

    @Test public void positionFollowsAnchorAndAvoidsControls() {
        assertEquals(100f,CaptionStyle.position(true,10,1000,100,0),0f);
        assertEquals(800f,CaptionStyle.position(false,10,1000,100,0),0f);
        assertEquals(400f,CaptionStyle.position(false,10,1000,100,400),0f);
        assertEquals(500f,CaptionStyle.position(true,100,1000,100,400),0f);
        assertEquals(0f,CaptionStyle.position(false,10,100,140,10),0f);
    }

    @Test public void previewDragKeepsDistanceAcrossAnchors() {
        assertEquals(10,CaptionStyle.dragOffset(150,1000,100));
        assertEquals(10,CaptionStyle.dragOffset(850,1000,100));
        assertEquals(0,CaptionStyle.dragOffset(-10,1000,100));
        assertEquals(0,CaptionStyle.dragOffset(1010,1000,100));
        assertEquals(0,CaptionStyle.dragOffset(0,0,0));
    }

    @Test public void styleEffectsCanBeCombined() {
        assertEquals(3,CaptionStyle.effects("dimOriginal,blurTranslation\ndashedTranslation dimOriginal").size());
        assertTrue(CaptionStyle.effects("").isEmpty());
    }

    @Test(expected=IllegalArgumentException.class) public void rejectUnknownStyleEffects() {
        CaptionStyle.effects("unknown");
    }

    private MediaSubtitle track(String language, String query) {
        return new MediaSubtitle() {
            public String getBaseUrl() { return "https://www.youtube.com/api/timedtext?v=test&lang="+language+query; }
            public String getLanguageCode() { return language; }
            public String getType() { return query.contains("kind=asr") ? "asr" : ""; }
            public String getVssId() { return "."+language; }
            public String getName() { return language; }
            public String getMimeType() { return "text/vtt"; }
            public String getCodecs() { return ""; }
            public boolean isTranslatable() { return true; }
        };
    }

    @Test public void originalBeforeAlphabeticalAndAutomatic() {
        MediaSubtitle english=track("en","");
        MediaSubtitle arabic=track("ar","");
        List<MediaSubtitle> choices=Arrays.asList(arabic,track("en","&tlang=zh"),track("en","&kind=asr"),english);
        assertSame(english,SourceTrack.choose("test",choices,"en-US"));
        assertSame(english,SourceTrack.choose("test",choices,null));
        assertSame(arabic,SourceTrack.choose("test",choices,"ar"));
        assertNull(SourceTrack.choose("test",Collections.singletonList(track("en","&tlang=zh")),"en"));
    }

    @Test public void defaultTrackIndex() throws Exception {
        org.json.JSONObject renderer=new org.json.JSONObject("{\"audioTracks\":[{\"defaultCaptionTrackIndex\":1,\"captionTrackIndices\":[2,4]},{\"defaultCaptionTrackIndex\":2,\"captionTrackIndices\":[2,4]}]}");
        assertEquals(4,com.liskovsoft.sharedutils.okhttp.CaptionIndex.resolve(renderer,5));
        assertEquals(-1,com.liskovsoft.sharedutils.okhttp.CaptionIndex.resolve(renderer,4));
        renderer.put("defaultAudioTrackIndex",1);
        assertEquals(2,com.liskovsoft.sharedutils.okhttp.CaptionIndex.resolve(renderer,5));
    }
    @Rule public TemporaryFolder temp=new TemporaryFolder();

    @Test public void coldCacheAndSelectiveClear() throws Exception {
        File root=temp.newFolder();
        TranslationCache first=new TranslationCache(root);
        first.put("line-test","译文");
        first.put("segmentation-test","line");
        TranslationCache fresh=new TranslationCache(root);
        assertEquals("译文",fresh.read("line-test"));
        assertTrue(fresh.clear("segmentation-"));
        assertNull(first.read("segmentation-test"));
        assertEquals("译文",first.read("line-test"));
    }

    @Test public void corruptAndExpiredCache() throws Exception {
        File root=temp.newFolder();
        TranslationCache cache=new TranslationCache(root);
        cache.put("line-test","text");
        File file=new File(root,"caption-responses-v2/line-test");
        try (RandomAccessFile data=new RandomAccessFile(file,"rw")) { data.seek(5); data.writeByte(12); }
        assertNull(cache.read("line-test"));
        assertFalse(file.exists());
        cache.put("line-test","text");
        assertTrue(file.setLastModified(System.currentTimeMillis()-604800001L));
        assertNull(cache.read("line-test"));
    }

    @Test public void sourceErrorHidesAfterFiveSecondsButRemainsInTranscript() {
        SourceTrack.reset();
        try {
            SourceTrack.state="Missing";
            assertEquals("Missing",SourceTrack.message(100));
            assertEquals("Missing",SourceTrack.message(5099));
            assertEquals("",SourceTrack.message(5100));
            assertEquals("Missing",SourceTrack.state);
        } finally {
            SourceTrack.reset();
        }
    }

    @Test public void sentenceKeyAcrossBatches() {
        String hash=TranslationRules.identity("One\n two  three");
        String first=TranslationSession.fingerprint("en","zh","One","rules","prompt","",true,hash);
        assertEquals(first,TranslationSession.fingerprint("en","zh","One","rules","prompt","",true,TranslationRules.identity("One two three")));
        assertNotEquals(first,TranslationSession.fingerprint("en","zh","One","rules","prompt","One=1",true,hash));
        assertNotEquals(first,TranslationSession.fingerprint("en","zh","One","rules","prompt","",false,hash));
        assertNotEquals(first,TranslationSession.fingerprint("en","zh","One","rules","prompt","",true,"another"));
    }

    @Test public void languageAndScript() {
        assertTrue(TranslationRules.same("en-US","en_GB"));
        assertTrue(TranslationRules.same("pt-PT","pt-BR"));
        assertFalse(TranslationRules.same("zh-TW","简体中文"));
        assertTrue(TranslationRules.same("zh-Hans","简体中文"));
        assertFalse(TranslationRules.same("yue","zh-Hant"));
        assertFalse(TranslationRules.same("",""));
    }

    @Test public void noDoubleInterpolation() {
        assertEquals("en {{input}} $1",TranslationRules.replace("{{targetLanguage}} {{webTitle}} {{input}}","en","{{input}}","","","$1"));
    }

    @Test public void numberedBatches() {
        assertEquals(Arrays.asList("一","二"),TranslationRules.parse("[1]\r\n一\r\n%%\r\n[2]\r\n二"));
        assertEquals(Arrays.asList("一","二"),TranslationRules.parse("[1] 一\n[2] 二"));
        assertEquals(Arrays.asList("一",""),TranslationRules.parse("[1]\n一\n[2]"));
        assertTrue(TranslationRules.parse("explanation\n[1] one").isEmpty());
        assertTrue(TranslationRules.parse("[1]\none\n[3]\nthree").isEmpty());
    }

    @Test public void matchingAndOverride() {
        Glossary glossary=new Glossary("cat=猫\ncat=小猫\nNew York=纽约\nAI,人工智能,zh,https://www.youtube.com/*,true,true\nbird,鸟,,,false","zh-Hans","abc");
        assertEquals("cat = 小猫\nNew York = 纽约\nAI = 人工智能\n",glossary.match("cat cat New   York AI"));
        assertEquals("",glossary.match("category ai bird"));
    }

    @Test public void csvQuotes() {
        List<Glossary.Entry> entries=Glossary.parse("\"Hello, \"\"there\"\"\",\"你好\"");
        assertEquals("Hello, \"there\"",Glossary.parse(Glossary.csv(entries)).get(0).source);
    }

    @Test public void fractionalRate() {
        RequestPolicy policy=new RequestPolicy(0.25,2,0);
        assertEquals(0,policy.take(0));
        assertEquals(0,policy.take(0));
        assertEquals(4000,policy.take(0));
        assertEquals(1,policy.take(3999));
        assertEquals(0,policy.take(4000));
        assertTrue(policy.limit(4100,2000));
        assertEquals(2000,policy.take(4100));
        assertEquals(0,policy.take(6100));
    }

    @Test public void retryClasses() {
        assertTrue(RequestPolicy.permanent(401));
        assertTrue(RequestPolicy.permanent(404));
        assertFalse(RequestPolicy.permanent(429));
        assertFalse(RequestPolicy.permanent(500));
        assertEquals(3500,RequestPolicy.retryAfter("3.5",0));
        assertEquals(35000,RequestPolicy.timeout(20,1000));
        assertEquals(280000,RequestPolicy.timeout(240,100000));
    }

    @Test public void timestampsAndThinking() {
        List<Cue> input=Arrays.asList(new Cue(0,300,"Good"),new Cue(300,3100,"morning"));
        List<Cue> result=Segmentation.parse("<think>why?</think>\n```vtt\nWEBVTT\n0 --> 3100\nGood morning.\n```");
        assertTrue(Segmentation.covers(input,result));
        assertTrue(Segmentation.retainsWords(input,result));
        assertEquals("[{\"s\":0,\"e\":300,\"t\":\"Good\"},{\"s\":300,\"e\":3100,\"t\":\"morning\"}]",Segmentation.encode(input));
        assertFalse(Segmentation.retainsWords(input,Segmentation.parse("0 --> 3100\nMorning")));
    }

    @Test public void coverageAndOverlap() {
        List<Cue> source=Collections.singletonList(new Cue(0,10000,"source"));
        assertFalse(Segmentation.covers(source,Segmentation.parse("0 --> 2000\nA\n6000 --> 10000\nB")));
        assertFalse(Segmentation.covers(source,Segmentation.parse("0 --> 4000\nA\n3000 --> 10000\nB")));
        assertFalse(Segmentation.covers(source,Segmentation.parse("0 --> 1\nA\n1 --> 10000\nB")));
        List<Cue> track=new ArrayList<>(Arrays.asList(new Cue(0,2000,"a"),new Cue(2000,6000,"b"),new Cue(6000,7000,"c")));
        Segmentation.replace(track,Collections.singletonList(new Cue(3000,6000,"b")),Collections.singletonList(new Cue(3000,6000,"new")));
        assertEquals("new",track.get(1).text);
        assertEquals("c",track.get(2).text);
    }

    @Test public void restoreTimedFragmentsForOversizedAiCue() {
        List<Cue> source=new ArrayList<>();
        String fragment="one two three four five six seven eight nine ten eleven";
        for (int index=0;index<7;index++) source.add(new Cue(index*4000,index*4000+4000,fragment));
        source.add(new Cue(28976,32000,fragment));
        List<Cue> response=Arrays.asList(new Cue(0,28000,String.join(" ",Collections.nCopies(7,fragment))),
                new Cue(28976,32000,fragment+"!"));
        List<Cue> output=new Segmentation("en").optimizeResponse(source,response);
        assertEquals(8,output.size());
        assertEquals(24000,output.get(6).start);
        assertTrue(output.get(7).text.endsWith("!"));
        assertTrue(Segmentation.retainsWords(source,output));
        assertTrue(Segmentation.covers(source,output));
    }

    @Test public void misalignedLongCueFallsBackWithoutDuplicatingWords() {
        String fragment="这里是第一行原文字幕用来检查中文长度";
        List<Cue> source=Arrays.asList(new Cue(0,3000,fragment),new Cue(3000,6000,fragment));
        List<Cue> output=new Segmentation("zh").optimizeResponse(source,
                Arrays.asList(new Cue(0,5000,fragment+fragment.substring(0,16)),new Cue(5000,6000,fragment.substring(16))));
        assertEquals(2,output.size());
        assertEquals(3000,output.get(1).start);
        assertTrue(Segmentation.retainsWords(source,output));
    }

    @Test public void localBreaks() {
        Segmentation segment=new Segmentation("zh");
        List<Cue> output=segment.optimize(Arrays.asList(new Cue(0,500,"我"),new Cue(500,1000,"来了"),new Cue(2001,3000,"好")));
        assertEquals(2,output.size());
        assertEquals("我来了",output.get(0).text);
    }

    private SourceTrack track(String events) {
        return SourceTrack.parse(HttpUrl.parse("https://www.youtube.com/api/timedtext?lang=en"),"{\"events\":["+events+"]}");
    }

    @Test public void noiseAndTiming() {
        SourceTrack result=track("{\"tStartMs\":1,\"dDurationMs\":1800,\"segs\":[{\"utf8\":\"[music] Hi\"},{\"tOffsetMs\":300,\"utf8\":\"♪ lyrics ♪\"},{\"utf8\":\"♪\"}]}");
        assertEquals(2,result.lines.size());
        assertEquals("Hi",result.lines.get(0).text);
        assertEquals(301,result.lines.get(0).end);
        assertEquals("♪ lyrics ♪",result.lines.get(1).text);
    }

    private String event(int position,int start,String text) {
        return "{\"tStartMs\":"+start+",\"dDurationMs\":100,\"wpWinPosId\":"+position+",\"segs\":[{\"utf8\":\""+text+"\"}]}";
    }

    @Test public void karaokeAndAnimated() {
        assertEquals("main",track(event(5,0,"side")+","+event(3,0,"main")).lines.get(0).text);
        StringBuilder data=new StringBuilder();
        for (int index=0; index<50; index++) {
            if (index>0) data.append(',');
            data.append(event(1,index*100,"redraw"));
        }
        SourceTrack animated=track(data.toString());
        assertTrue(animated.animated);
        assertEquals(1,animated.lines.size());
        assertEquals(5000,animated.lines.get(0).end);
    }

    @Test public void stylizedFamilies() {
        SourceTrack result=track(event(1,0,"wo/rd")+","+event(1,100,"wor/d")+","+event(1,200,"w/ord")+","+event(1,300,"/word")+","+event(2,400,"tail"));
        assertEquals("word",result.lines.get(0).text);
        assertEquals(2,result.lines.size());
    }

    @Test public void longSummary() {
        StringBuilder transcript=new StringBuilder();
        for (int index=0; index<8000; index++) transcript.append("line ").append(index).append('\n');
        String sample=TranslationRules.sample(transcript.toString());
        assertTrue(sample.length()<=24000);
        assertTrue(sample.contains("line 7007"));
        assertEquals("Body",TranslationRules.noHeading("\n# Heading\n\nBody"));
    }

    @Test public void exportNormalization() {
        Cue item=new Cue(-2,0," Hello\n\nworld ");
        assertEquals("1\n00:00:00,000 --> 00:00:00,001\nHello\nworld",CaptionExport.srt(Collections.singletonList(item),0,false));
        assertEquals("",CaptionExport.srt(Collections.singletonList(item),2,false));
        item.translated="你好";
        assertTrue(CaptionExport.srt(Collections.singletonList(item),2,true).endsWith("world\n你好"));
        assertEquals("title here-id-original.srt",CaptionExport.filename("title:here...","id","original"));
    }
}
