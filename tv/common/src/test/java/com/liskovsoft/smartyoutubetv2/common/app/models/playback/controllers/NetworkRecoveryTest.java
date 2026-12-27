package com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers;

import static com.liskovsoft.smartyoutubetv2.common.app.models.playback.listener.PlayerEventListener.*;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.Context;
import android.os.Looper;

import com.google.android.exoplayer2.source.sabr.parser.exceptions.SabrBackoffError;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.listener.PlayerEventListener;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.ExoFormatItem;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.LooperMode;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.time.Duration;

/** The real buffering timer, preferences and delayed reloads with a recording player. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
public class NetworkRecoveryTest {
    private Video current = Video.from("first");
    private FormatItem captions = ExoFormatItem.fromSubtitleParams("en");
    private PlayerData settings;
    private PlayerTweaksData tweaks;
    private boolean play = true;
    private long position;
    private int reloads;
    private int ended;
    private boolean overlay;
    private String title;
    private ErrorFixerController controller;

    private final PlaybackView player = (PlaybackView) Proxy.newProxyInstance(
            PlaybackView.class.getClassLoader(), new Class<?>[] {PlaybackView.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getVideo": return current;
                    case "getPositionMs": return position;
                    case "getDurationMs": return 600_000L;
                    case "getSubtitleFormat": return captions;
                    case "getUnthrownError": return null;
                    case "isPlaying":
                    case "isEmbed": return false;
                    case "getPlayWhenReady": return play;
                    case "setPlayWhenReady": play = (boolean) args[0]; return null;
                    case "isEngineInitialized": return true;
                    case "showProgressBar": return null;
                    case "showOverlay": overlay = (boolean) args[0]; return null;
                    case "setTitle": title = (String) args[0]; return null;
                    default: throw new AssertionError(method.getName());
                }
            });
    private final PlayerEventListener presenter = (PlayerEventListener) Proxy.newProxyInstance(
            PlayerEventListener.class.getClassLoader(), new Class<?>[] {PlayerEventListener.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "onNewVideo":
                        assertSame(current, args[0]);
                        reloads++;
                        controller.onNewVideo(current);
                        return null;
                    case "onPlayEnd": ended++; return null;
                    default: throw new AssertionError(method.getName());
                }
            });
    private final VideoLoaderController loader = new VideoLoaderController() {
        @Override public Video getVideo() { return current; }
        @Override public PlaybackView getPlayer() { return player; }
        @Override protected PlayerEventListener getMainController() { return presenter; }
    };

    @Before public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        GlobalPreferences.instance(context);
        settings = PlayerData.instance(context);
        settings.setFormat(captions);
        settings.setSubtitlesPerChannelEnabled(true);
        tweaks = PlayerTweaksData.instance(context);
        tweaks.setNetworkErrorFixingDisabled(false);
        controller = new ErrorFixerController() {
            @Override public Context getContext() { return context; }
            @Override public Video getVideo() { return current; }
            @Override public PlaybackView getPlayer() { return player; }
            @Override protected PlayerEventListener getMainController() { return presenter; }
            @Override protected <T extends PlayerEventListener> T getController(Class<T> type) {
                return type.cast(loader);
            }
        };
        controller.onInit();
        controller.onNewVideo(current);
    }

    @After public void tearDown() {
        if (controller != null) controller.onFinish();
    }

    @Test public void repeatedBufferingCallbacksCannotPostponeRecoveryOrDisableCaptions() {
        controller.onBuffering();
        advance(12_000);
        controller.onBuffering();
        advance(8_999);
        assertEquals(0, reloads);
        advance(1);
        assertEquals(1, reloads);
        assertCaptions();
    }

    @Test public void stallWithCaptionsDoesNotChangePersistentPreferences() {
        controller.onLongBuffering();
        advance(1_000);
        assertEquals(1, reloads);
        assertCaptions();
    }

    @Test public void firstFrameStallDoesNotSwitchDnsOrEngine() {
        captions = FormatItem.SUBTITLE_NONE;
        tweaks.setPreferredDnsType(PlayerTweaksData.DNS_TYPE_SYSTEM);
        tweaks.setPlayerDataSource(PlayerTweaksData.PLAYER_DATA_SOURCE_DEFAULT);
        controller.onLongBuffering();
        assertEquals(PlayerTweaksData.DNS_TYPE_SYSTEM, tweaks.getPreferredDnsType());
        assertEquals(PlayerTweaksData.PLAYER_DATA_SOURCE_DEFAULT, tweaks.getPlayerDataSource());
        advance(1_000);
        assertEquals(1, reloads);
    }

    @Test public void unclassifiedHttpFailureCannotBeAttributedToSubtitles() {
        sourceError(new IOException("Response code: 429"));
        advance(1_000);
        assertEquals(1, reloads);
        assertCaptions();
        sourceError(new IOException("Response code: 500"));
        advance(2_000);
        assertEquals(2, reloads);
        assertCaptions();
    }

    @Test public void actualSubtitleRendererFailureStillRecovers() {
        controller.onEngineError(ERROR_TYPE_RENDERER, RENDERER_INDEX_SUBTITLE, new IOException("bad subtitle"));
        assertFalse(settings.isSubtitlesPerChannelEnabled());
        assertEquals(FormatItem.SUBTITLE_NONE, settings.getFormat(FormatItem.TYPE_SUBTITLE));
    }

    @Test public void respectServerBackoffEvenWhenRepeatedAndWrapped() {
        for (int attempt = 1; attempt <= 2; attempt++) {
            sourceError(new IOException(new SabrBackoffError(7_500)));
            advance(7_499);
            assertEquals(attempt - 1, reloads);
            advance(1);
            assertEquals(attempt, reloads);
        }
    }

    @Test public void formatFailureRetriesAreSpacedBoundedAndManuallyResumable() {
        for (int attempt = 0; attempt < 3; attempt++) {
            controller.runFormatErrorAction(new UnknownHostException("offline"));
            advance((1_000L << attempt) - 1L);
            assertEquals(attempt, reloads);
            advance(1);
            assertEquals(attempt + 1, reloads);
        }
        controller.runFormatErrorAction(new UnknownHostException("offline"));
        advance(60_000);
        assertEquals(3, reloads);
        assertTrue(overlay);
        assertTrue(title != null && !title.contains("UnknownHostException"));
        controller.onPlayClicked();
        advance(1_000);
        assertEquals(4, reloads);
    }

    @Test public void dnsFailureDuringFormatFetchDoesNotOverwriteUserDns() {
        tweaks.setPreferredDnsType(PlayerTweaksData.DNS_TYPE_SYSTEM);
        controller.runFormatErrorAction(new UnknownHostException("No address associated with hostname"));
        assertEquals(PlayerTweaksData.DNS_TYPE_SYSTEM, tweaks.getPreferredDnsType());
        advance(1_000);
        assertEquals(1, reloads);
    }

    @Test public void pausedAndNearEndVideosAreNotRestarted() {
        play = false;
        controller.onLongBuffering();
        play = true;
        position = 599_500;
        controller.onLongBuffering();
        advance(30_000);
        assertEquals(1, ended);
        assertEquals(0, reloads);
    }

    @Test public void successfulPlaybackCancelsStaleReloadAndResetsDelay() {
        controller.onLongBuffering();
        advance(500);
        controller.onPlay();
        advance(1_000);
        assertEquals(0, reloads);
        controller.onLongBuffering();
        advance(1_000);
        assertEquals(1, reloads);
    }

    @Test public void pauseReleaseAndVideoSwitchDiscardPendingNetworkWork() {
        sourceError(new SocketTimeoutException("timeout"));
        controller.onPauseClicked();
        advance(5_000);
        assertEquals(0, reloads);
        controller.onNewVideo(current);
        sourceError(new IOException(new SabrBackoffError(6_000)));
        controller.onEngineReleased();
        advance(7_000);
        assertEquals(0, reloads);
        controller.onNewVideo(current);
        controller.onLongBuffering();
        current = Video.from("second");
        controller.onNewVideo(current);
        advance(7_000);
        assertEquals(0, reloads);
    }

    @Test public void duplicateCallbacksShareOneAttemptAndCannotShortenBackoff() {
        sourceError(new SocketTimeoutException("timeout"));
        advance(200);
        sourceError(new IOException("outer", new IOException(new SabrBackoffError(4_500))));
        advance(500);
        sourceError(new IOException("Response code: 500"));
        advance(3_999);
        assertEquals(0, reloads);
        advance(1);
        assertEquals(1, reloads);
        advance(10_000);
        assertEquals(1, reloads);
        assertCaptions();
    }

    @Test public void explicitReopenGetsAFreshBudgetEvenForTheSameVideo() {
        controller.runFormatErrorAction(new UnknownHostException("offline"));
        advance(1_000);
        controller.onNewVideo(current);
        controller.runFormatErrorAction(new UnknownHostException("offline"));
        advance(1_000);
        assertEquals(2, reloads);
    }

    @Test public void pauseWithoutUiCallbackAlsoBlocksReload() {
        sourceError(new SocketTimeoutException("timeout"));
        play = false;
        advance(3_000);
        assertEquals(0, reloads);
        play = true;
        controller.onPlayClicked();
        advance(1_000);
        assertEquals(1, reloads);
    }

    @Test public void ordinaryTransportErrorsLeaveUserSelectedDataSourceAlone() {
        tweaks.setPlayerDataSource(PlayerTweaksData.PLAYER_DATA_SOURCE_OKHTTP);
        sourceError(new IOException("Unable to connect to host"));
        advance(1_000);
        sourceError(new IOException("Exception in CronetUrlRequest"));
        advance(2_000);
        assertEquals(2, reloads);
        assertEquals(PlayerTweaksData.PLAYER_DATA_SOURCE_OKHTTP, tweaks.getPlayerDataSource());
        assertCaptions();
    }

    @Test public void finishAndPlayEndCancelDelayedRetry() {
        sourceError(new SocketTimeoutException("timeout"));
        controller.onPlayEnd();
        advance(5_000);
        assertEquals(0, reloads);
        controller.onNewVideo(current);
        controller.runFormatErrorAction(new IOException("offline"));
        controller.onFinish();
        advance(5_000);
        assertEquals(0, reloads);
    }

    @Test public void replayingTheCachedSpanCannotLoopAtOneBrokenSegment() {
        position = 42_000;
        for (int attempt = 1; attempt <= 3; attempt++) {
            sourceError(new SocketTimeoutException("same segment"));
            advance(4_000);
            assertEquals(attempt, reloads);
            // The cache can play a few seconds before hitting the very same segment again.
            position = 38_000;
            controller.onPlay();
            position = 42_000 + 60L * attempt;
        }
        sourceError(new SocketTimeoutException("same segment"));
        advance(60_000);
        assertEquals(3, reloads);
        assertTrue(overlay);
        assertFalse(play);
        play = true;
        controller.onPlayClicked();
        advance(1_000);
        assertEquals(4, reloads);
        assertCaptions();
    }

    @Test public void actualPlaybackProgressRestoresTheInitialRetryDelay() {
        for (int attempt = 1; attempt <= 5; attempt++) {
            position = 30_000L * attempt;
            sourceError(new SocketTimeoutException("different segment"));
            advance(1_000);
            assertEquals(attempt, reloads);
            controller.onPlay();
        }
        assertFalse(overlay);
    }

    @Test public void pauseAndResumeRespectTheRemainingServerDelay() {
        sourceError(new IOException(new SabrBackoffError(7_500)));
        advance(200);
        play = false;
        controller.onPauseClicked();
        controller.onPause();
        advance(3_000);
        play = true;
        controller.onPlayClicked();
        advance(4_299);
        assertEquals(0, reloads);
        advance(1);
        assertEquals(1, reloads);
        assertCaptions();
    }

    @Test public void enginePauseBeforeRemotePauseStillAllowsManualRecovery() {
        sourceError(new SocketTimeoutException("timeout"));
        play = false;
        controller.onPause();
        controller.onPauseClicked();
        advance(3_000);
        assertEquals(0, reloads);
        play = true;
        controller.onPlayClicked();
        advance(1_000);
        assertEquals(1, reloads);
    }

    private void assertCaptions() {
        assertTrue(settings.isSubtitlesPerChannelEnabled());
        assertSame(captions, settings.getFormat(FormatItem.TYPE_SUBTITLE));
    }

    private void sourceError(Throwable error) {
        controller.onEngineError(ERROR_TYPE_SOURCE, RENDERER_INDEX_UNKNOWN, error);
    }

    private static void advance(long ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
