package com.newtube.mobile.player;

import android.content.Context;
import com.liskovsoft.smartyoutubetv2.common.captions.VideoQuality;
import android.util.Pair;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.source.TrackGroupArray;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection.Definition;
import com.liskovsoft.smartyoutubetv2.common.captions.RangePolicy;

final class RangeTrackSelector extends DefaultTrackSelector {
    private final Context context;

    RangeTrackSelector(Context context, ExoTrackSelection.Factory factory) {
        super(context, factory);
        this.context = context;
    }

    private static int rank(Format format, int mask) {
        return RangePolicy.rank(RangePolicy.detect(format.sampleMimeType, format.codecs, format.id,
                format.colorInfo == null ? -1 : format.colorInfo.colorTransfer), mask);
    }

    @Override
    protected Pair<Definition, Integer> selectVideoTrack(MappedTrackInfo info, int[][][] supports,
            int[] mixed, Parameters params, String language) throws ExoPlaybackException {
        int mask = RangePolicy.display(context);
        int ceiling = Math.min(VideoQuality.side(VideoQuality.limit(context)), params.maxVideoWidth);
        long highest = -1;
        Pair<Definition, Integer> best = null;
        int[][][] filtered = supports.clone();
        for (int renderer = 0; renderer < info.getRendererCount(); renderer++) {
            if (info.getRendererType(renderer) != C.TRACK_TYPE_VIDEO) continue;
            TrackGroupArray groups = info.getTrackGroups(renderer);
            filtered[renderer] = supports[renderer].clone();
            for (int group = 0; group < groups.length; group++) {
                int[] flags = filtered[renderer][group] = supports[renderer][group].clone();
                for (int index = 0; index < flags.length; index++) {
                    Format format = groups.get(group).getFormat(index);
                    int range = rank(format, mask);
                    if (range < 0 || Math.max(format.width, format.height) > ceiling) {
                        flags[index] = C.FORMAT_UNSUPPORTED_SUBTYPE;
                        continue;
                    }
                    if (RendererCapabilities.getFormatSupport(flags[index]) != C.FORMAT_HANDLED ||
                            format.frameRate > params.maxVideoFrameRate || format.bitrate > params.maxVideoBitrate ||
                            (format.roleFlags & C.ROLE_FLAG_TRICK_PLAY) != 0) continue;
                    long score = VideoQuality.score(format.width, format.height, ceiling, range,
                            format.frameRate, format.bitrate);
                    if (score > highest) {
                        highest = score;
                        best = Pair.create(new Definition(groups.get(group), index), renderer);
                    }
                }
            }
        }
        if (best != null && !params.forceLowestBitrate) {
            Definition winner = best.first;
            int groupIndex = info.getTrackGroups(best.second).indexOf(winner.group);
            int target = minimumRank(winner, mask);
            for (int renderer = 0; renderer < info.getRendererCount(); renderer++) {
                if (info.getRendererType(renderer) != C.TRACK_TYPE_VIDEO) continue;
                for (int group = 0; group < filtered[renderer].length; group++) {
                    int[] flags = filtered[renderer][group];
                    for (int index = 0; index < flags.length; index++) {
                        if (renderer != best.second || group != groupIndex ||
                                rank(winner.group.getFormat(index), mask) != target) {
                            flags[index] = C.FORMAT_UNSUPPORTED_SUBTYPE;
                        }
                    }
                }
            }
            Pair<Definition, Integer> adaptive = super.selectVideoTrack(info, filtered, mixed, params, language);
            if (adaptive != null && adaptive.first.tracks.length > 1) {
                for (int track : adaptive.first.tracks) {
                    if (track == winner.tracks[0]) return adaptive;
                }
            }
            return best;
        }
        return super.selectVideoTrack(info, filtered, mixed, params, language);
    }

    static int minimumRank(Definition definition, int mask) {
        int minimum = Integer.MAX_VALUE;
        for (int track : definition.tracks) {
            minimum = Math.min(minimum, rank(definition.group.getFormat(track), mask));
        }
        return minimum;
    }

}
