package com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers;

import static com.liskovsoft.smartyoutubetv2.common.app.models.playback.listener.PlayerEventListener.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.listener.PlayerEventListener;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.ExoFormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.io.IOException;
import java.lang.reflect.Proxy;

/** Feed the controller Media3's source errors, including the inferred renderer for explicit tracks. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class MediaSourceRecoveryTest {
    private final Video video = new Video();
    private final FormatItem captions = ExoFormatItem.fromSubtitleParams("en");
    private int reloads;
    private PlayerData settings;
    private final VideoLoaderController loader = new VideoLoaderController() {
        @Override public void reloadVideo() { reloads++; }
    };
    private final PlaybackView player = (PlaybackView) Proxy.newProxyInstance(
            PlaybackView.class.getClassLoader(), new Class<?>[] { PlaybackView.class },
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getVideo": return video;
                    case "getPositionMs": return 42_000L;
                    case "getDurationMs": return 600_000L;
                    case "getSubtitleFormat": return captions;
                    case "allowsAutomaticSourceRecovery": return true;
                    case "isEmbed": return false;
                    default: throw new AssertionError(method.getName());
                }
            });
    private final ErrorFixerController controller = new ErrorFixerController() {
        @Override public Context getContext() { return RuntimeEnvironment.getApplication(); }
        @Override public Video getVideo() { return video; }
        @Override public PlaybackView getPlayer() { return player; }
        @Override protected <T extends PlayerEventListener> T getController(Class<T> type) {
            return type.cast(loader);
        }
    };

    @Before public void setUp() {
        video.videoId = "test";
        settings = PlayerData.instance(controller.getContext());
        settings.setFormat(captions);
        settings.setSubtitlesPerChannelEnabled(true);
        controller.onInit();
    }

    @Test public void rateLimitOnUnknownSourcePreservesCaptions() {
        controller.onEngineError(ERROR_TYPE_SOURCE, RENDERER_INDEX_UNKNOWN,
                new IOException("Response code: 429"));
        assertPreserved();
    }

    @Test public void videoServerErrorPreservesCaptions() {
        controller.onEngineError(ERROR_TYPE_SOURCE, RENDERER_INDEX_VIDEO,
                new IOException("Response code: 500"));
        assertPreserved();
    }

    @Test public void wrappedAudioServerErrorPreservesCaptions() {
        controller.onEngineError(ERROR_TYPE_SOURCE, RENDERER_INDEX_AUDIO,
                new IOException("open", new IOException("Response code: 500")));
        assertPreserved();
    }

    @Test public void confirmedSubtitleSourceStillHasItsOwnFallback() {
        controller.onEngineError(ERROR_TYPE_SOURCE, RENDERER_INDEX_SUBTITLE,
                new IOException("Response code: 429"));
        assertEquals(FormatItem.SUBTITLE_NONE, settings.getFormat(FormatItem.TYPE_SUBTITLE));
        assertEquals(1, reloads);
    }

    private void assertPreserved() {
        assertTrue(settings.isSubtitlesPerChannelEnabled());
        assertSame(captions, settings.getFormat(FormatItem.TYPE_SUBTITLE));
        assertEquals(1, reloads);
    }
}
