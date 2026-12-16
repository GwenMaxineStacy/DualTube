package com.liskovsoft.smartyoutubetv2.common.exoplayer.selector;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.audio.AudioCapabilities;
import com.google.android.exoplayer2.util.MimeTypes;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class DolbyPassthroughTest {
    @Test
    public void directJocAndCompatibleCarrierNeedNoLocalDecoder() {
        AudioCapabilities direct = new AudioCapabilities(new int[]{C.ENCODING_E_AC3_JOC}, 8);
        AudioCapabilities plus = new AudioCapabilities(new int[]{C.ENCODING_E_AC3, C.ENCODING_AC3}, 6);
        assertEquals(3, DolbyPassthrough.rank(direct, MimeTypes.AUDIO_E_AC3_JOC, null, 8));
        assertEquals(3, DolbyPassthrough.rank(plus, MimeTypes.AUDIO_E_AC3_JOC, "ec+3", 6));
        assertEquals(3, DolbyPassthrough.rank(plus, MimeTypes.AUDIO_E_AC3, "ec+3", 6));
        assertEquals(2, DolbyPassthrough.rank(plus, MimeTypes.AUDIO_E_AC3, "ec-3", 6));
        assertEquals(1, DolbyPassthrough.rank(plus, MimeTypes.AUDIO_AC3, "ac-3", 6));
    }

    @Test
    public void unsupportedOutputCannotEarnPriority() {
        AudioCapabilities legacy = new AudioCapabilities(new int[]{C.ENCODING_AC3}, 6);
        assertEquals(0, DolbyPassthrough.rank(legacy, MimeTypes.AUDIO_E_AC3_JOC, "ec+3", 6));
        assertEquals(0, DolbyPassthrough.rank(legacy, MimeTypes.AUDIO_AC3, "ac-3", 8));
        assertEquals(0, DolbyPassthrough.rank(legacy, MimeTypes.AUDIO_OPUS, "opus", 2));
        assertEquals(0, DolbyPassthrough.rank(null, MimeTypes.AUDIO_E_AC3_JOC, "ec+3", 6));
    }
}
