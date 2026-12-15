package com.liskovsoft.smartyoutubetv2.common.app.views;

import com.liskovsoft.smartyoutubetv2.common.app.models.playback.manager.PlayerManager;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.listener.PlayerEventListener;

public interface PlaybackView extends PlayerManager {
    default boolean captionsUnobstructed() { return false; }
    void showProgressBar(boolean show);
    default boolean isPlayingAd() { return false; }
}
