package com.liskovsoft.smartyoutubetv2.common.captions;

import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class PlaybackPolicyTest {
    @Test public void shellConfigRequiresCompleteService() throws Exception {
        String input = "{\"base\":\"https://example.org/v1\",\"model\":\"test\",\"key\":\"\"}";
        assertEquals("test", AiConfigProvider.parse(input).getString("model"));
        for (String invalid : new String[]{input.replace("https:", "http:"), input.replace("test", " "),
                input.replace("\"key\"", "\"other\""), input.replace("\"\"", "\"abc\\nxyz\"")}) {
            try {
                AiConfigProvider.parse(invalid);
                fail("Accepted invalid service settings");
            } catch (Exception expected) {
                assertNotNull(expected);
            }
        }
    }

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void cacheSurvivesExitAndReopen() throws Exception {
        File old = folder.newFolder(), root = folder.newFolder();
        String key = TranslationCache.key("segment", "text");
        new TranslationCache(old).put(key, "断句");
        assertEquals("断句", new TranslationCache(root, old).read(key));
        assertTrue(old.delete());
        assertEquals("断句", new TranslationCache(root).read(key));
    }

    @Test public void seekAndSpeedUseSameChunk() {
        List<Cue> cues = Arrays.asList(new Cue(300,30000,"one"), new Cue(30000,60300,"two"),
                new Cue(60300,90000,"three"));
        assertEquals(cues.subList(0,2), Timeline.nextChunk(cues, Collections.emptySet(), 50000, 2f));
        assertEquals(cues.subList(0,2), Timeline.nextChunk(cues, Collections.emptySet(), 0, .5f));
        assertEquals(cues.subList(2,3), Timeline.nextChunk(cues, Collections.emptySet(), 60300, 1f));
    }

    @Test public void audioPreferences() {
        assertFalse(AudioPolicy.prefer(0,"251-vb","opus",150000,"140","mp4a",120000));
        assertTrue(AudioPolicy.prefer(0,"140","mp4a",130000,"250","opus",64000));
        assertTrue(AudioPolicy.prefer(0,"251","opus",130000,"140","mp4a",130000));
        assertFalse(AudioPolicy.prefer(0,"251","opus",130000,"380","ac-3",120000));
        assertTrue(AudioPolicy.prefer(2,"251","opus",128000,"140","mp4a",130000));
        assertTrue(AudioPolicy.prefer(3,"140","mp4a",128000,"251","opus",130000));
        assertFalse(AudioPolicy.prefer(4,"140","mp4a",130000,"250","opus",64000));
    }

    @Test public void dialnormRoundTripAndCorruptFrameFallback() {
        for (boolean enhanced : new boolean[]{false,true}) {
            ByteBuffer input=ByteBuffer.allocate(1792);
            input.putLong(enhanced ? 0x0b77037f3f86c000L : 0x0b77b4331e40ebd8L);
            input.putShort((short)(enhanced ? 0x2080 : 0x403e));
            input.putShort(enhanced ? 1790 : 1118,(short)(enhanced ? 34758 : 23031));
            input.rewind();
            DolbyGain processor=new DolbyGain();
            assertSame(input,processor.prepare(input,enhanced));
            processor.setGain(.5f);
            ByteBuffer adjusted=processor.prepare(input.asReadOnlyBuffer(),enhanced);
            assertEquals(21,enhanced ? (adjusted.getShort(5)&0x7c0)>>6 : (adjusted.get(7)&255)>>3);
            ByteBuffer saved=ByteBuffer.allocate(1792);
            saved.put(adjusted).flip();
            processor.setGain(2f);
            assertEquals(input,processor.prepare(saved,enhanced));
            input.put(100,(byte)1);
            assertSame(input,processor.prepare(input,enhanced));
            input.limit(6);
            assertSame(input,processor.prepare(input,enhanced));
        }
    }

    @Test public void waitingNoticeDoesNotRepeatAfterSeekOrRetry() {
        CaptionTranslator.WaitingNotice notice = new CaptionTranslator.WaitingNotice();
        Timeline.Cue first = new Timeline.Cue(0, 3000, "First");
        Timeline.Cue next = new Timeline.Cue(3000, 5000, "Next");
        assertFalse(notice.show(null, 0));
        assertTrue(notice.show(first, 200));
        assertTrue(notice.show(first, 350));
        assertFalse(notice.show(next, 500));
        assertFalse(notice.show(first, 650));
        assertFalse(notice.show(null, 800));
        assertFalse(notice.show(next, 900));
        notice = new CaptionTranslator.WaitingNotice();
        assertTrue(notice.show(first, 1000));
        assertFalse(notice.show(first, 2500));
        assertFalse(notice.show(next, 3000));
    }

    @Test public void gainAndLinkedChannels() {
        DolbyGain processor = new DolbyGain();
        processor.setGain(AudioPolicy.gain(-9f));
        for (float manual : new float[]{0f, .05f, .19f, .2f, .21f, .5f, 1f, 3f}) {
            assertEquals(Math.min(1f,manual), AudioPolicy.outputVolume(manual),0);
            assertEquals(1.995f,processor.pcmGain(),.001f);
        }
        assertEquals(1,AudioPolicy.gain(Float.NaN),0);
        assertEquals(1.995f,AudioPolicy.gain(-10f),.001f);
        assertEquals(.501f,AudioPolicy.gain(6f),.001f);
        ByteBuffer input = ByteBuffer.allocate(48000), output = ByteBuffer.allocate(48000);
        while (input.hasRemaining()) input.putShort((short)1000);
        input.flip();
        AudioPolicy.amplify(input,output,1.5f);
        assertEquals(1500,output.getShort(47998));
        input.clear();
        output.clear();
        for (int channel=0; channel<6; channel++) input.putShort((short)(channel%2==0 ? 32000 : -16000));
        input.flip();
        AudioPolicy.amplify(input,output,.5f);
        assertEquals(16000,output.getShort(0));
        assertEquals(output.getShort(0),-2*output.getShort(2),1);
        assertEquals(output.getShort(0),output.getShort(8));
    }
}
