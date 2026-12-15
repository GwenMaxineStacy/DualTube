package com.liskovsoft.smartyoutubetv2.common.captions;

import android.content.SharedPreferences;
import android.util.LruCache;
import com.liskovsoft.mediaserviceinterfaces.data.MediaFormat;
import com.liskovsoft.mediaserviceinterfaces.data.MediaGroup;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.mediaserviceinterfaces.data.MediaItemFormatInfo;
import com.liskovsoft.mediaserviceinterfaces.data.MediaSubtitle;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class AudioFilter {
    static void applyPreference() {
        SharedPreferences prefs = CaptionSettings.prefs;
        Set<String> selected = new java.util.TreeSet<>(prefs.getStringSet("prefer", Collections.singleton("en")));
        selected.removeAll(prefs.getStringSet("block", Collections.emptySet()));
        String language = selected.isEmpty() ? java.util.Locale.getDefault().getLanguage()
                : selected.contains("en") ? "en" : selected.iterator().next();
        com.liskovsoft.googlecommon.common.locale.LocaleManager manager =
                com.liskovsoft.googlecommon.common.locale.LocaleManager.instance();
        manager.setLanguage(language);
        String country = com.liskovsoft.sharedutils.prefs.GlobalPreferences.sInstance.getPreferredCountry();
        if (country != null && !country.isEmpty()) manager.setCountry(country.substring(country.lastIndexOf('_') + 1));
        rows.clear();
    }

    private static final LruCache<String, String> languages = new LruCache<>(1200);
    private static final Map<MediaGroup, List<MediaItem>> rows = Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64));

    private static String lookup(String id) {
        try {
            return original(YouTubeServiceManager.instance().getMediaItemService().getFormatInfo(id));
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static String original(MediaItemFormatInfo info) {
        if (info == null || info.getAdaptiveFormats() == null) return "";
        for (MediaFormat format : info.getAdaptiveFormats()) {
            if (format == null) continue;
            String code = AudioPolicy.original(format.getAudioTrackId(), format.getLanguage());
            if (!code.isEmpty()) return code;
        }
        return "";
    }

    public static MediaGroup prepare(MediaGroup group) {
        prepareRows(Collections.singletonList(group));
        return group;
    }

    public static List<MediaGroup> prepareRows(List<MediaGroup> groups) {
        SharedPreferences prefs = CaptionSettings.prefs;
        if (prefs == null || groups == null) return groups;
        Set<String> preferred = prefs.getStringSet("prefer", Collections.singleton("en"));
        Set<String> blocked = prefs.getStringSet("block", Collections.emptySet());
        boolean strict = prefs.getBoolean("strict", false) && !preferred.isEmpty();
        if (preferred.isEmpty() && blocked.isEmpty()) return groups;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(strict || !blocked.isEmpty() ? 6500 : 1800);
        List<Future<?>> jobs = new ArrayList<>();
        List<MediaGroup> targets = new ArrayList<>();
        for (MediaGroup group : groups) {
            if (group == null || group.getMediaItems() == null || group.getType() == MediaGroup.TYPE_HISTORY
                    || group.getType() == MediaGroup.TYPE_SUBSCRIPTIONS || group.getType() == MediaGroup.TYPE_USER_PLAYLISTS
                    || group.getType() == MediaGroup.TYPE_PLAYBACK_QUEUE) continue;
            targets.add(group);
        }
        for (int index = 0; index < 60 && jobs.size() < 60; index++) {
            boolean more = false;
            for (MediaGroup group : targets) {
                if (index >= group.getMediaItems().size()) continue;
                more = true;
                MediaItem item = group.getMediaItems().get(index);
                if (item == null || item.getType() == MediaItem.TYPE_PLAYLIST || item.getType() == MediaItem.TYPE_CHANNEL) continue;
                String id = item.getVideoId();
                if (id == null || languages.get(id) != null || jobs.size() >= 60) continue;
                try {
                    jobs.add(pool.submit(() -> {
                        if (System.nanoTime() >= deadline || languages.get(id) != null) return;
                        String code = lookup(id);
                        if (!code.isEmpty()) languages.put(id, code);
                    }));
                } catch (java.util.concurrent.RejectedExecutionException full) {
                    break;
                }
            }
            if (!more) break;
        }
        for (Future<?> job : jobs) {
            try {
                job.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception unavailable) {
                job.cancel(false);
            }
        }
        for (Future<?> job : jobs) if (!job.isDone()) job.cancel(false);
        pool.purge();
        for (MediaGroup group : targets) {
            List<MediaItem> first = new ArrayList<>();
            List<MediaItem> rest = new ArrayList<>();
            for (MediaItem item : group.getMediaItems()) {
                if (item == null) continue;
                if (item.getType() == MediaItem.TYPE_PLAYLIST || item.getType() == MediaItem.TYPE_CHANNEL) {
                    rest.add(item);
                    continue;
                }
                String id = item.getVideoId();
                String code = id == null ? null : languages.get(id);
                int rank = id == null ? 1 : AudioPolicy.rank(code == null ? "" : code, preferred, blocked, strict);
                if (rank == 0) first.add(item);
                if (rank == 1) rest.add(item);
            }
            first.addAll(rest);
            rows.put(group, first);
        }
        return groups;
    }

    public static List<MediaItem> items(MediaGroup group) {
        List<MediaItem> selected = rows.get(group);
        return selected == null ? group.getMediaItems() : selected;
    }

    public static void identify(Video video, MediaItemFormatInfo info) {
        String code = original(info);
        if (code.isEmpty() && video.videoId != null) code = languages.get(video.videoId);
        video.originalAudio = code;
        video.captionName = null;
        if (info.getSubtitles() == null) return;
        MediaSubtitle track = SourceTrack.choose(video.videoId,info.getSubtitles(),code);
        if (track!=null) video.captionName = track.getName()==null ? track.getLanguageCode() : track.getName();
    }

    public static String detail(Video video, String description) {
        String code = video == null ? null : video.originalAudio;
        String language = code == null || code.isEmpty() ? CaptionSettings.label("Unknown", "未知")
                : new java.util.Locale(code).getDisplayLanguage();
        return CaptionSettings.label("Original audio · ", "原声语言 · ") + language
                + (description == null || description.isEmpty() ? "" : "\n\n" + description);
    }
}
