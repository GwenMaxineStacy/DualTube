package com.liskovsoft.smartyoutubetv2.common.captions;

import com.liskovsoft.sharedutils.okhttp.CaptionNetwork;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.TrackSelectorUtil;
import org.junit.Test;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static org.junit.Assert.assertEquals;

public class CaptionPolicyTest {
    @Test public void rollingCaptionEcho() {
        List<Timeline.Cue> lines = Timeline.read("WEBVTT\n\n00:00.000 --> 00:02.000\nHello\n\n00:02.000 --> 00:02.010\nHello\n\n00:04.000 --> 00:05.000\nHello");
        assertEquals(2,lines.size());
        assertEquals(2010,lines.get(0).end);
    }
    @Test public void timelineBoundaries() {
        List<Timeline.Cue> lines = Timeline.read("WEBVTT\r\n\r\n00:00.000 --> 00:01.000 align:start\r\nHi\r\n\r\n00:01.000 --> 00:02.000\r\nthere.");
        assertEquals(2, lines.size());
        assertEquals(1, Timeline.at(lines,1000));
        assertEquals(-1, Timeline.at(lines,2000));
        assertEquals(0, Timeline.at(lines,500));
        assertEquals("Hi there.",Timeline.group(lines).get(0).text);
        assertEquals(2000,Timeline.align(lines,Collections.singletonList("Hi, there!")).get(0).end);
    }

    @Test public void keepSilence() {
        List<Timeline.Cue> lines = Timeline.read("<tt><p begin='1s' dur='500ms'>Hello</p><p begin='3s' end='4s'>world</p></tt>");
        assertEquals(2,Timeline.group(lines).size());
        assertEquals(-1,Timeline.at(lines,1600));
        assertEquals("00:00:01,500",Timeline.clock(lines.get(0).end));
    }

    @Test(expected = IllegalArgumentException.class) public void rejectLongGap() {
        Timeline.align(Arrays.asList(new Timeline.Cue(0,500,"Hello"),new Timeline.Cue(2000,3000,"there")),
                Collections.singletonList("Hello there."));
    }

    @Test(expected = IllegalArgumentException.class) public void rejectRewriting() {
        Timeline.align(Collections.singletonList(new Timeline.Cue(0,500,"Hello")),Collections.singletonList("Goodbye"));
    }

    @Test(expected = IllegalArgumentException.class) public void rejectTruncation() {
        Timeline.align(Collections.singletonList(new Timeline.Cue(0,500,"Hello there")),Collections.singletonList("Hello"));
    }

    @Test public void splitAcrossFragments() {
        List<Timeline.Cue> result = Timeline.align(Arrays.asList(new Timeline.Cue(0,1000,"I agree"),
                new Timeline.Cue(1000,2000,"now you say")),Arrays.asList("I agree now.","You say?"));
        assertEquals(1333,result.get(0).end);
        assertEquals(result.get(0).end,result.get(1).start);
        assertEquals(2000,result.get(1).end);
    }
    @Test public void punctuationCannotTranslate() {
        assertEquals(true, CaptionLines.sameWords("hello world", "Hello,\nworld!"));
        assertEquals(false, CaptionLines.sameWords("hello world", "你好世界"));
        assertEquals(false, CaptionLines.sameWords("123", "124"));
    }

    @Test public void captionTimestamps() {
        assertEquals(Collections.singletonList("00:00.000"), CaptionLines.times("WEBVTT\n\n00:00.000 --> 00:01.000\nHello"));
        assertEquals(Collections.singletonList("1s"), CaptionLines.times("<tt><p begin=\"1s\">Hi</p></tt>"));
    }

    @Test public void preserveSoundAndCjk() {
        List<Timeline.Cue> grouped = Timeline.group(Arrays.asList(new Timeline.Cue(0,600,"今天"),
                new Timeline.Cue(600,1600,"很好"),new Timeline.Cue(1600,2200,"[music]")));
        assertEquals(2,grouped.size());
        assertEquals("今天很好",grouped.get(0).text);
    }
    @Test public void dolbyTracks() {
        assertEquals(true, TrackSelectorUtil.isHdrFormat("901", "dvh1.08.07"));
        assertEquals(true, TrackSelectorUtil.dolbyVision("video/dolby-vision", null));
        assertEquals(false, TrackSelectorUtil.dolbyVision("video/hevc", "hvc1"));
        assertEquals(true, TrackSelectorUtil.atmos("audio/eac3-joc", "ec-3"));
        assertEquals(true, TrackSelectorUtil.atmos(null, "ec+3"));
        assertEquals(false, TrackSelectorUtil.atmos("audio/eac3", "ec-3"));
    }

    @Test public void translationEndpoints() {
        for (String host : Arrays.asList("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.2")) {
            String base = "http://" + host + ":3425/v1/";
            assertEquals(base + "chat/completions", CaptionSettings.endpoint(base).toString());
        }
        for (String host : Arrays.asList("172.15.1.1", "172.32.1.1", "10.1.2.3.example", "10.1.2.300",
                "192.168.01.1", "example.com", "127.0.0.1", "10.0.0.1@example.com")) {
            assertEquals(null, CaptionSettings.endpoint("http://" + host));
        }
        String full = "https://example.com/v1/chat/completions";
        assertEquals(full, CaptionSettings.endpoint(full).toString());
        assertEquals(null, CaptionSettings.endpoint(full + "?key=test"));
    }

    @Test public void originalAudioOnly() {
        assertEquals("en", AudioPolicy.original("en-US.4", null));
        assertEquals("ja", AudioPolicy.original(null, "ja (original)"));
        assertEquals("", AudioPolicy.original("de.2", "de (descriptive)"));
        assertEquals("", AudioPolicy.original("es.4", "es (dubbed-auto)"));
        assertEquals("", AudioPolicy.original(null, "en"));
        assertEquals("", AudioPolicy.original(null, null));
    }

    @Test public void blockingOverridesPreference() {
        Set<String> selected = new HashSet<>(Arrays.asList("en", "ja"));
        Set<String> blocked = Collections.singleton("ja");
        assertEquals(0, AudioPolicy.rank("en", selected, blocked, true));
        assertEquals(-1, AudioPolicy.rank("ja", selected, blocked, false));
        assertEquals(1, AudioPolicy.rank("", selected, blocked, false));
        assertEquals(-1, AudioPolicy.rank("", selected, blocked, true));
        assertEquals(-1, AudioPolicy.rank("de", selected, blocked, true));
    }

    @Test public void subtitlesAndSeek() {
        List<String> lines = CaptionLines.parse("WEBVTT\r\n\r\n00:00.000 --> 00:01.000\r\n<b>A</b>\r\n\r\n00:01.000 --> 00:02.000\r\nB");
        assertEquals(Arrays.asList("A", "B"), lines);
        assertEquals(0, CaptionLines.find(lines, "A", 2));
        assertEquals(Collections.singletonList("A & B\nC"), CaptionLines.parse("<tt><p begin=\"0\">A &amp; B<br/>C</p></tt>"));
    }

    @Test public void ipv4Filter() throws Exception {
        InetAddress four = InetAddress.getByName("127.0.0.1");
        assertEquals(Collections.singletonList(four), CaptionNetwork.filter("test", Arrays.asList(InetAddress.getByName("::1"), four)));
    }

    @Test(expected = UnknownHostException.class) public void noFallback() throws Exception {
        CaptionNetwork.filter("test", Collections.singletonList(InetAddress.getByName("::1")));
    }
}
