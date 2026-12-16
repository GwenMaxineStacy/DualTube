package com.liskovsoft.smartyoutubetv2.common.exoplayer.selector;

import android.content.Context;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.audio.AudioCapabilities;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil;
import com.google.android.exoplayer2.util.MimeTypes;

final class DolbyPassthrough {
    static AudioCapabilities output(Context context) {
        try {
            return MediaCodecUtil.getPassthroughDecoderInfo() == null
                    ? null : AudioCapabilities.getCapabilities(context);
        } catch (MediaCodecUtil.DecoderQueryException | RuntimeException unavailable) {
            return null;
        }
    }

    static int rank(AudioCapabilities output, String mime, String codec, int channels) {
        if (output == null || (channels != Format.NO_VALUE && channels > output.getMaxChannelCount())) {
            return 0;
        }
        boolean joc = MimeTypes.AUDIO_E_AC3_JOC.equals(mime);
        if (joc && output.supportsEncoding(C.ENCODING_E_AC3_JOC)) return 3;
        if ((joc || MimeTypes.AUDIO_E_AC3.equals(mime)) && output.supportsEncoding(C.ENCODING_E_AC3)) {
            return joc || "ec+3".equals(codec) ? 3 : 2;
        }
        return MimeTypes.AUDIO_AC3.equals(mime) && output.supportsEncoding(C.ENCODING_AC3) ? 1 : 0;
    }
}
