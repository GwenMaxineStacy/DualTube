package com.liskovsoft.smartyoutubetv2.common.misc;

import android.os.SystemClock;

import androidx.annotation.NonNull;

import com.liskovsoft.smartyoutubetv2.common.utils.Utils;

public class BufferingDetector {
    private static final long BUFFERING_WINDOW_MS = 60_000;
    private static final long BUFFERING_DURATION_MS = 20_000;
    
    private long mBeginTimeMs = -1;
    private long mStartTimeMs = -1;
    private long mTotalDurationMs;
    private final Runnable mOnLongBuffering = this::onLongBuffering;
    private final OnLongBuffering mCallback;
    private boolean mIsPlayable;

    public interface OnLongBuffering {
        void onLongBuffering();
    }

    public BufferingDetector(@NonNull OnLongBuffering callback) {
        mCallback = callback;
    }

    public void onStartBuffering() {
        // ExoPlayer may deliver BUFFERING repeatedly for the same stall.
        if (isBuffering()) {
            return;
        }
        long currentTimeMs = SystemClock.uptimeMillis();
        if (mBeginTimeMs < 0 || currentTimeMs - mBeginTimeMs > BUFFERING_WINDOW_MS) {
            mBeginTimeMs = currentTimeMs;
            mTotalDurationMs = 0;
        }
        mStartTimeMs = currentTimeMs;
        Utils.postDelayed(mOnLongBuffering, Math.max(0, BUFFERING_DURATION_MS - mTotalDurationMs));
    }

    public void onStopBuffering() {
        Utils.removeCallbacks(mOnLongBuffering);
        if (isBuffering()) {
            mTotalDurationMs += SystemClock.uptimeMillis() - mStartTimeMs;
            mStartTimeMs = -1;
        }
        mIsPlayable = true;
    }

    public void start() {
        mIsPlayable = false;
        reset();
    }

    /**
     * Reset buffering stats
     */
    public void reset() {
        mBeginTimeMs = mStartTimeMs = -1;
        mTotalDurationMs = 0;
        Utils.removeCallbacks(mOnLongBuffering);
    }

    public boolean isPlayable() {
        return mIsPlayable;
    }

    public boolean isBuffering() {
        return mStartTimeMs >= 0;
    }

    private void onLongBuffering() {
        reset();
        mCallback.onLongBuffering();
    }
}
