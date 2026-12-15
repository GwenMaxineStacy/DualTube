package com.liskovsoft.smartyoutubetv2.common.exoplayer.versions.renderer;

import android.content.Context;
import com.google.android.exoplayer2.audio.AudioProcessor;
import com.google.android.exoplayer2.audio.BaseAudioProcessor;
import com.liskovsoft.smartyoutubetv2.common.captions.AudioPolicy;
import java.nio.ByteBuffer;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.Renderer;
import com.google.android.exoplayer2.audio.MediaCodecAudioRenderer;
import com.google.android.exoplayer2.video.MediaCodecVideoRenderer;

import java.util.ArrayList;

public abstract class CustomRenderersFactoryBase extends DefaultRenderersFactory {
    private volatile float boost=1f;

    private final com.liskovsoft.smartyoutubetv2.common.captions.DolbyGain dolby=new com.liskovsoft.smartyoutubetv2.common.captions.DolbyGain();
    public void setBoost(float value,float gain) { boost=value; dolby.setGain(gain); }
    public float getBoost() { return dolby.pcmGain() * boost; }
    @Override protected AudioProcessor[] buildAudioProcessors() {
        class Level extends BaseAudioProcessor implements com.google.android.exoplayer2.audio.DefaultAudioSink.EncodedProcessor {
            @Override public ByteBuffer prepareEncoded(ByteBuffer input,boolean enhanced) {
                return dolby.prepare(input,enhanced);
            }

            @Override public boolean configure(int rate, int channels, int pcm) {
                return setInputFormat(rate,channels,pcm);
            }

            @Override public boolean isActive() {
                return channelCount>0 && sampleRateHz>0 && encoding==com.google.android.exoplayer2.C.ENCODING_PCM_16BIT;
            }

            @Override public void queueInput(ByteBuffer input) {
                if (!input.hasRemaining()) return;
                ByteBuffer output=replaceOutputBuffer(input.remaining());
                float factor = getBoost();
                if (factor == 1f) output.put(input);
                else AudioPolicy.amplify(input,output,factor);
                output.flip();
            }

        }
        return new AudioProcessor[]{new Level()};
    }

    public CustomRenderersFactoryBase(Context context) {
        super(context);
    }

    protected void replaceVideoRenderer(ArrayList<Renderer> renderers, MediaCodecVideoRenderer videoRenderer) {
        if (renderers != null && videoRenderer != null) {
            Renderer originMediaCodecVideoRenderer = null;
            int index = 0;

            for (Renderer renderer : renderers) {
                if (renderer instanceof MediaCodecVideoRenderer) {
                    originMediaCodecVideoRenderer = renderer;
                    break;
                }
                index++;
            }

            if (originMediaCodecVideoRenderer != null) {
                // replace origin with custom
                renderers.remove(originMediaCodecVideoRenderer);
                renderers.add(index, videoRenderer);
            }
        }
    }

    protected void replaceAudioRenderer(ArrayList<Renderer> renderers, MediaCodecAudioRenderer audioRenderer) {
        if (renderers != null && audioRenderer != null) {
            Renderer originMediaCodecAudioRenderer = null;
            int index = 0;

            for (Renderer renderer : renderers) {
                if (renderer instanceof MediaCodecAudioRenderer) {
                    originMediaCodecAudioRenderer = renderer;
                    break;
                }
                index++;
            }

            if (originMediaCodecAudioRenderer != null) {
                // replace origin with custom
                renderers.remove(originMediaCodecAudioRenderer);
                renderers.add(index, audioRenderer);
            }
        }
    }
}
