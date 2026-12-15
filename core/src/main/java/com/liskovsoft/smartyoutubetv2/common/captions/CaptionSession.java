package com.liskovsoft.smartyoutubetv2.common.captions;

import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.exoplayer.selector.FormatItem;
import java.util.List;
import java.util.Locale;

public final class CaptionSession {
    static volatile String videoId;
    private static volatile boolean enabled;
    static java.lang.ref.WeakReference<PlaybackView> playback = new java.lang.ref.WeakReference<>(null);

    public static void start(Video video) {
        if (video == null || video.videoId == null || video.videoId.equals(videoId)) return;
        videoId = video.videoId;
        enabled = CaptionSettings.prefs.getBoolean("enabled", true);
        CaptionTranslator.reset();
    }

    public static void end() {
        playback.clear();
        videoId = null;
        enabled = false;
        CaptionTranslator.reset();
    }

    public static boolean active() {
        return enabled;
    }

    public static boolean apply(PlaybackView player, boolean toggle) {
        if (player == null || player.getVideo() == null) return false;
        Video video = player.getVideo();
        start(video);
        playback = new java.lang.ref.WeakReference<>(player);
        if (toggle) {
            enabled = !enabled;
            CaptionTranslator.toggle();
        }
        FormatItem selected = FormatItem.SUBTITLE_NONE;
        if (enabled) {
            List<FormatItem> tracks = player.getSubtitleFormats();
            int best = -1;
            if (tracks != null) for (FormatItem track : tracks) {
                if (track == null || track.isDefault() || track.getLanguage() == null) continue;
                String language = track.getLanguage().toLowerCase(Locale.ROOT);
                int score = language.endsWith("*") ? 0 : 1;
                if (video.originalAudio != null && !video.originalAudio.isEmpty()) {
                    String name = new Locale(video.originalAudio).getDisplayLanguage(Locale.ENGLISH).toLowerCase(Locale.ROOT);
                    if (language.startsWith(name) || language.equals(video.originalAudio)) score += 4;
                }
                if (video.captionName != null && language.equals(video.captionName.toLowerCase(Locale.ROOT))) score += 8;
                if (score > best) {
                    best = score;
                    selected = track;
                }
            }
        }
        if (!selected.isSelected() || selected == FormatItem.SUBTITLE_NONE) player.setFormat(selected);
        player.showSubtitles(enabled);
        if (enabled) CaptionTranslator.ensureSource();
        return selected != FormatItem.SUBTITLE_NONE;
    }
}
