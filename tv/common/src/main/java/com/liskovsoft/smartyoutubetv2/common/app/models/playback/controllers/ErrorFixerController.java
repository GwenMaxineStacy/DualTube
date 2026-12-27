package com.liskovsoft.smartyoutubetv2.common.app.models.playback.controllers;

import android.annotation.SuppressLint;
import android.os.SystemClock;

import com.google.android.exoplayer2.source.sabr.parser.exceptions.PoTokenError;
import com.google.android.exoplayer2.source.sabr.parser.exceptions.SabrBackoffError;
import com.google.android.exoplayer2.source.sabr.parser.exceptions.SabrReloadPlayerError;
import com.google.android.exoplayer2.source.sabr.parser.exceptions.SabrStreamError;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.BasePlayerController;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.listener.PlayerEventListener;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import com.liskovsoft.smartyoutubetv2.common.misc.BufferingDetector;
import com.liskovsoft.smartyoutubetv2.common.misc.BufferingDetector.OnLongBuffering;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.liskovsoft.smartyoutubetv2.common.utils.Utils;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;

import java.util.List;

public class ErrorFixerController extends BasePlayerController implements OnLongBuffering {
    private static final String TAG = ErrorFixerController.class.getSimpleName();
    private static final long STREAM_END_THRESHOLD_MS = 180_000;
    private static final long VIDEO_END_THRESHOLD_MS = 3_000;
    private static final int MAX_SABR_ERROR_FIX_ATTEMPTS = 1;
    private static final int MAX_NETWORK_RETRIES = 3;
    private static final long INITIAL_RETRY_MS = 1_000;
    private static final long SAME_POSITION_WINDOW_MS = 5_000;
    private final BufferingDetector mBufferingDetector = new BufferingDetector(this);
    private VideoLoaderController mVideoLoaderController;
    private int mSabrErrorFixAttempts;
    private int mNetworkRetries;
    // A cached span may briefly reach READY before the same segment fails again.
    private long mRetryPositionMs = -1;
    private int mSamePositionRetries;
    private long mRetryNotBeforeMs;
    private Runnable mPendingRetry;
    private boolean mDispatchingRetry;
    private boolean mWaitForPlay;
    private boolean mPausedByUser;

    @Override
    public void onInit() {
        mVideoLoaderController = getController(VideoLoaderController.class);
    }

    @Override
    public void onEngineError(int type, int rendererIndex, Throwable error) {
        Log.e(TAG, "Player error occurred: %s. Trying to fix…", type);

        mBufferingDetector.reset();
        runEngineErrorAction(type, rendererIndex, error);
    }

    @Override
    public void onTickle() {
        handleTickleErrorsIfNeeded();
    }

    private void handleTickleErrorsIfNeeded() {
        // Handle only those errors that happened without a buffering
        if (getPlayer() == null || !getPlayer().getPlayWhenReady() || getPlayer().isPlaying()
                || mBufferingDetector.isBuffering() || mPendingRetry != null || mWaitForPlay || mPausedByUser) {
            return;
        }

        handleUnthrownErrors();
    }

    @Override
    public void onLongBuffering() {
        if (getPlayer() == null || !getPlayer().getPlayWhenReady()) {
            return;
        }

        if (handleUnthrownErrors()) {
            return;
        }

        if (isStreamEnded() || isVideoNearEnd()) {
            // SABR may never deliver the tail of the last segment, so the engine never reaches STATE_ENDED.
            // Reloading here restarts the video from 0 (position near the end is treated as 'watched').
            getMainController().onPlayEnd();
        } else if (isOfflineVideo() && !mBufferingDetector.isPlayable() && mNetworkRetries > 0
                && !getPlayerTweaksData().isNetworkErrorFixingDisabled()) {
            // A second stalled startup may be specific to the current YouTube client.
            scheduleNetworkRetry(() -> YouTubeServiceManager.instance().switchNextClientNow(), 0);
        } else {
            // A stall alone cannot identify a bad subtitle track, DNS server or data source.
            scheduleNetworkRetry(() -> YouTubeServiceManager.instance().invalidateFormatCache(), 0);
        }
    }

    @Override
    public void onBuffering() {
        mBufferingDetector.onStartBuffering();
    }

    @Override
    public void onSeekEnd() {
        mBufferingDetector.reset();
        // Needed to detect additional buffering (e.g. hanged clients).
        // Don't worry this event will be canceled by subsequent onPlay() or onPause() if everything is ok.
        mBufferingDetector.onStartBuffering();
    }

    @Override
    public void onPlay() {
        mBufferingDetector.onStopBuffering();
        clearConsecutiveRetries();
    }

    @Override
    public void onPause() {
        mBufferingDetector.onStopBuffering();
        suspendPendingRetry();
    }

    @Override
    public void onPauseClicked() {
        mPausedByUser = true;
        suspendPendingRetry();
        mBufferingDetector.reset();
    }

    private void suspendPendingRetry() {
        // The adapter can deliver the engine callback before the button callback.
        if (mPendingRetry != null) {
            mWaitForPlay = true;
            cancelPendingRetry();
        }
    }

    @Override
    public void onPlayClicked() {
        mPausedByUser = false;
        if (mWaitForPlay) {
            mWaitForPlay = false;
            mNetworkRetries = 0;
            mSamePositionRetries = 0;
            mRetryPositionMs = -1;
            // Keep any outstanding server deadline across a pause or manual retry.
            scheduleNetworkRetry(null, 0);
        }
    }

    @Override
    public void onNewVideo(Video item) {
        mBufferingDetector.start();
        if (!mDispatchingRetry) {
            resetRecovery();
        }
    }

    @Override
    public void onPlayEnd() {
        mBufferingDetector.reset();
        resetRecovery();
    }

    @Override
    public void onFinish() {
        mBufferingDetector.reset();
        resetRecovery();
    }

    @Override
    public void onEngineReleased() {
        mBufferingDetector.reset();
        resetRecovery();
    }

    private void cancelPendingRetry() {
        Utils.removeCallbacks(mPendingRetry);
        mPendingRetry = null;
    }

    private void resetRecovery() {
        clearConsecutiveRetries();
        mSamePositionRetries = 0;
        mRetryPositionMs = -1;
    }

    private void clearConsecutiveRetries() {
        cancelPendingRetry();
        mNetworkRetries = 0;
        mRetryNotBeforeMs = 0;
        mSabrErrorFixAttempts = 0;
        mWaitForPlay = false;
        mPausedByUser = false;
    }

    // Keep the network timer separate from VideoLoaderController's scheduled live-stream polls.
    // Check identity again before touching the client or opening a source after a delayed callback.
    private void scheduleNetworkRetry(Runnable prepare, long backoffMs) {
        Video video = getVideo();
        if (video == null || getPlayer() == null || !getPlayer().isEngineInitialized()) {
            return;
        }

        long now = SystemClock.uptimeMillis();
        long previousDeadline = mRetryNotBeforeMs;
        mRetryNotBeforeMs = Math.max(previousDeadline, now + Math.max(0L, backoffMs));
        if (mPausedByUser || mWaitForPlay) {
            mWaitForPlay = true;
            return;
        }
        if (mPendingRetry != null) {
            // Duplicate errors share one attempt. Only a longer server deadline may postpone it.
            if (backoffMs <= 0 || mRetryNotBeforeMs <= previousDeadline) {
                return;
            }
            cancelPendingRetry();
        }
        long positionMs = getPlayer().getPositionMs();
        // Count actual reloads only. For live streams or an unknown position the consecutive
        // limit still applies, without treating the moving live window as one broken segment.
        boolean trackPosition = isOfflineVideo() && positionMs > 0;
        if (trackPosition && (mRetryPositionMs < 0 || Math.abs(positionMs - mRetryPositionMs) >= SAME_POSITION_WINDOW_MS)) {
            mRetryPositionMs = positionMs;
            mSamePositionRetries = 0;
        }
        if (mNetworkRetries >= MAX_NETWORK_RETRIES || (trackPosition && mSamePositionRetries >= MAX_NETWORK_RETRIES)) {
            mWaitForPlay = true;
            getPlayer().setPlayWhenReady(false);
            getPlayer().showProgressBar(false);
            getPlayer().setTitle(getContext().getString(R.string.msg_player_retry_play));
            getPlayer().showOverlay(true);
            return;
        }

        boolean wasPlaying = getPlayer().getPlayWhenReady();
        long delayMs = Math.max(INITIAL_RETRY_MS << mNetworkRetries, mRetryNotBeforeMs - now);
        mPendingRetry = () -> {
            mPendingRetry = null;
            if (video != getVideo() || getPlayer() == null || !getPlayer().isEngineInitialized()) {
                return;
            }
            if (wasPlaying && !getPlayer().getPlayWhenReady()) {
                mWaitForPlay = true;
                return;
            }
            if (prepare != null) {
                prepare.run();
            }
            mNetworkRetries++;
            if (trackPosition) {
                mSamePositionRetries++;
            }
            mDispatchingRetry = true;
            try {
                // The presenter notifies all controllers synchronously, including onNewVideo above.
                getMainController().onNewVideo(video);
            } finally {
                mDispatchingRetry = false;
            }
        };
        Utils.postDelayed(mPendingRetry, delayMs);
    }

    private void runEngineErrorAction(int type, int rendererIndex, Throwable error) {
        // Hide begin errors in embed mode (e.g. wrong date/time: unable to connect to...)
        if (isEmbedPlayer() && getPlayer() != null && getPlayer().getPositionMs() == 0) {
            getPlayer().finish();
            return;
        }

        // Url no longer works (e.g. live stream ended) or error on the last segment of a regular video.
        if (isStreamEnded() || isVideoNearEnd()) {
            getMainController().onPlayEnd();
            return;
        }

        // Look through load wrappers before unwrapping the ordinary renderer error.
        Throwable cause = error;
        for (int depth = 0; cause != null && depth < 12; depth++, cause = cause.getCause()) {
            if (cause instanceof SabrStreamError && applySabrErrorAction(cause)) {
                return;
            }
        }
        applyEngineErrorAction(type, rendererIndex, error != null && error.getCause() != null ? error.getCause() : error);
    }
    
    private boolean applySabrErrorAction(Throwable error) {
        Video video = getVideo();

        if (video == null) {
            return false;
        }
        if (error instanceof SabrBackoffError) {
            // Backoff applies even on repeated responses, independently of token recovery.
            scheduleNetworkRetry(() -> YouTubeServiceManager.instance().invalidateFormatCache(),
                    ((SabrBackoffError) error).backoffMs);
            return true;
        }
        if (mSabrErrorFixAttempts >= MAX_SABR_ERROR_FIX_ATTEMPTS) {
            return false;
        }
        if (error instanceof SabrReloadPlayerError) {
            String token = ((SabrReloadPlayerError) error).reloadPlaybackToken;
            scheduleNetworkRetry(() -> YouTubeServiceManager.instance().reloadPlayerResponse(video.videoId, token), 0);
        } else if (error instanceof PoTokenError) {
            scheduleNetworkRetry(() -> YouTubeServiceManager.instance().switchNextClient(), 0);
        } else {
            return false;
        }
        mSabrErrorFixAttempts++;
        return true;
    }

    private void applyEngineErrorAction(int type, int rendererIndex, Throwable error) {
        boolean restartEngine = true;
        String errorContent = error != null ? error.getMessage() : null;
        String errorTitle = getErrorTitle(type, rendererIndex);
        String errorMessage = errorTitle + "\n" + errorContent;

        if (error instanceof OutOfMemoryError) {
            if (getPlayerTweaksData().getPlayerDataSource() == PlayerTweaksData.PLAYER_DATA_SOURCE_OKHTTP) {
                // OkHttp has memory leak problems
                enableFasterDataSource();
            } else if (getPlayerData().getVideoBufferType() == PlayerData.BUFFER_HIGH || getPlayerData().getVideoBufferType() == PlayerData.BUFFER_HIGHEST) {
                getPlayerData().setVideoBufferType(PlayerData.BUFFER_MEDIUM);
            } else {
                lowerVideoQuality(); // NOTE: restart engine required
            }
        } else if (type == PlayerEventListener.ERROR_TYPE_SOURCE
                && rendererIndex == PlayerEventListener.RENDERER_INDEX_SUBTITLE
                && Helpers.startsWithAny(errorContent, "Response code: 429", "Response code: 500")) {
            disableSubtitles();
            scheduleNetworkRetry(null, 0);
            return;
        } else if (type == PlayerEventListener.ERROR_TYPE_SOURCE
                || Helpers.startsWithAny(errorContent, "Unable to connect to")
                || Helpers.containsAny(errorContent, "Exception in CronetUrlRequest")) {
            // Refresh rejected routes, but avoid changing persistent playback preferences on
            // transport failures, rate limits and server errors.
            if (Helpers.startsWithAny(errorContent, "Response code: 403", "Response code: 400", "Response code: 404")) {
                if (mBufferingDetector.isPlayable()) {
                    scheduleNetworkRetry(() -> YouTubeServiceManager.instance().switchNextClient(), 0);
                } else {
                    scheduleNetworkRetry(() -> YouTubeServiceManager.instance().switchNextClientNow(), 0);
                }
            } else {
                scheduleNetworkRetry(() -> YouTubeServiceManager.instance().invalidateFormatCache(), 0);
            }
            return;
        } else if (type == PlayerEventListener.ERROR_TYPE_RENDERER && rendererIndex == PlayerEventListener.RENDERER_INDEX_SUBTITLE) {
            // "Response code: 429" (subtitle error)
            // "Response code: 500" (subtitle error)
            disableSubtitles();
            restartEngine = false;
        } else if (type == PlayerEventListener.ERROR_TYPE_RENDERER && rendererIndex == PlayerEventListener.RENDERER_INDEX_VIDEO) {
            getPlayerData().setTempVideoFormat(FormatItem.VIDEO_FHD_AVC_30);
            if (getPlayerTweaksData().isSWDecoderForced()) {
                getPlayerTweaksData().setSWDecoderForced(false);
            } else {
                restartEngine = false;
            }
        } else if (type == PlayerEventListener.ERROR_TYPE_RENDERER && rendererIndex == PlayerEventListener.RENDERER_INDEX_AUDIO) {
            getPlayerData().setFormat(FormatItem.AUDIO_HQ_MP4A);
            restartEngine = false;
        } else if (type == PlayerEventListener.ERROR_TYPE_UNEXPECTED) {
            if (error instanceof PoTokenError) {
                YouTubeServiceManager.instance().switchNextClient();
            } else if (Helpers.startsWithAny(errorContent,
                    "Buffer too small", "Invalid to call at Released state; only valid in executing state")) {
                // IllegalStateException: Buffer too small (5242880 < 7208383)
                // NOTE: The bug. Avoid calling reloadVideo() after lowering the quality.
                // This will change current format to 'Disabled'. Do restartEngine() instead.
                lowerVideoQuality(); // NOTE: restart engine required
            }
        }

        MessageHelpers.showLongMessage(getContext(), errorMessage);
        if (getPlayer() != null) {
            getPlayer().setTitle(errorContent);
        }

        if (restartEngine) {
            mVideoLoaderController.restartEngine();
        } else {
            // Need at least to reload the video because the player becomes idle after error
            mVideoLoaderController.reloadVideo();
        }
    }

    @SuppressLint("StringFormatMatches")
    private String getErrorTitle(int type, int rendererIndex) {
        String errorTitle;
        int msgResId;

        switch (type) {
            // Some ciphered data could be outdated.
            // Might happen when the app wasn't used quite a long time.
            case PlayerEventListener.ERROR_TYPE_SOURCE:
                switch (rendererIndex) {
                    case PlayerEventListener.RENDERER_INDEX_VIDEO:
                        msgResId = R.string.msg_player_error_video_source;
                        break;
                    case PlayerEventListener.RENDERER_INDEX_AUDIO:
                        msgResId = R.string.msg_player_error_audio_source;
                        break;
                    case PlayerEventListener.RENDERER_INDEX_SUBTITLE:
                        msgResId = R.string.msg_player_error_subtitle_source;
                        break;
                    default:
                        msgResId = R.string.unknown_source_error;
                }
                errorTitle = getContext().getString(msgResId);
                break;
            case PlayerEventListener.ERROR_TYPE_RENDERER:
                switch (rendererIndex) {
                    case PlayerEventListener.RENDERER_INDEX_VIDEO:
                        msgResId = R.string.msg_player_error_video_renderer;
                        break;
                    case PlayerEventListener.RENDERER_INDEX_AUDIO:
                        msgResId = R.string.msg_player_error_audio_renderer;
                        break;
                    case PlayerEventListener.RENDERER_INDEX_SUBTITLE:
                        msgResId = R.string.msg_player_error_subtitle_renderer;
                        break;
                    default:
                        msgResId = R.string.unknown_renderer_error;
                }
                errorTitle = getContext().getString(msgResId);
                break;
            case PlayerEventListener.ERROR_TYPE_UNEXPECTED:
                errorTitle = getContext().getString(R.string.player_unexpected_error);
                break;
            default:
                errorTitle = getContext().getString(R.string.msg_player_error, type);
                break;
        }

        return errorTitle;
    }

    public void runFormatErrorAction(Throwable error) {
        if (getPlayer() == null) {
            return;
        }

        if (isEmbedPlayer()) {
            getPlayer().finish();
            return;
        }

        String message = error.getMessage();
        String className = error.getClass().getSimpleName();
        Log.e(TAG, "loadFormatInfo failed: %s", className);

        // A temporary lookup failure must never rewrite the user's DNS or restart the app.
        if (Helpers.containsAny(message, "Unexpected token", "Syntax error", "invalid argument") ||
                Helpers.equalsAny(className, "PoTokenException", "BadWebViewException")) {
            scheduleNetworkRetry(() -> YouTubeServiceManager.instance().switchNextClient(), 0);
        } else if (Helpers.containsAny(message, "is not defined")) {
            scheduleNetworkRetry(() -> YouTubeServiceManager.instance().invalidateCache(), 0);
        } else {
            scheduleNetworkRetry(null, 0);
        }
    }

    /**
     * Bad idea. Faster source is different among devices
     */
    private void enableFasterDataSource() {
        if (isFasterDataSourceEnabled()) {
            return;
        }

        getPlayerTweaksData().setPlayerDataSource(Utils.getFasterDataSource());
    }

    /**
     * Bad idea. Faster source is different among devices
     */
    private boolean isFasterDataSourceEnabled() {
        int fasterDataSource = Utils.getFasterDataSource();
        return getPlayerTweaksData().getPlayerDataSource() == fasterDataSource;
    }

    private void disableSubtitles() {
        getPlayerData().setSubtitlesPerChannelEnabled(false); // Important!
        getPlayerData().setFormat(FormatItem.SUBTITLE_NONE);
    }

    private boolean isStreamEnded() {
        if (getPlayer() == null || getVideo() == null || !getVideo().isLiveEnd) {
            return false;
        }

        long durationMs = getPlayer().getDurationMs();
        return durationMs > 0 && durationMs - getPlayer().getPositionMs() < STREAM_END_THRESHOLD_MS;
    }

    private boolean isVideoNearEnd() {
        if (getPlayer() == null || !isOfflineVideo()) {
            return false;
        }

        long durationMs = getPlayer().getDurationMs();
        return durationMs > 0 && durationMs - getPlayer().getPositionMs() < VIDEO_END_THRESHOLD_MS;
    }

    private boolean isOfflineVideo() {
        if (getPlayer() == null || getVideo() == null) {
            return false;
        }

        return !getVideo().isLive && !getVideo().isLiveEnd;
    }

    /**
     * NOTE: The bug. Avoid calling reloadVideo() after lowering the quality.<br/>
     * This will change current format to 'Disabled'. Do reloadEngine() instead.
     */
    private void lowerVideoQuality() {
        if (getPlayer() == null) {
            return;
        }

        List<FormatItem> videoFormats = getPlayer().getVideoFormats();

        if (videoFormats == null) {
            return;
        }

        FormatItem videoFormat = getPlayer().getVideoFormat();

        // Limit by 720p
        if (Math.max(videoFormat.getWidth(), videoFormat.getHeight()) <= 1280) {
            return;
        }

        int idx = videoFormats.indexOf(videoFormat);
        int nextIdx = idx + 1;

        if (videoFormats.size() > nextIdx) {
            FormatItem formatItem = videoFormats.get(nextIdx);
            // This helps to persist the format between engine restart
            getPlayerData().setTempVideoFormat(formatItem);
        }
    }

    private boolean handleUnthrownErrors() {
        if (getPlayer() == null) {
            return false;
        }

        Throwable error = getPlayer().getUnthrownError();

        if (error != null) {
            if (error instanceof PoTokenError && getPlayer().getPositionMs() < 58_000) {
                return true;
            }
            runEngineErrorAction(PlayerEventListener.ERROR_TYPE_UNEXPECTED, PlayerEventListener.RENDERER_INDEX_UNKNOWN, error);
            return true;
        }

        return false;
    }
}
