package com.liskovsoft.smartyoutubetv2.tv.ui.playback.other;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.view.KeyEvent;

import androidx.leanback.media.PlayerAdapter;
import androidx.leanback.widget.PlaybackControlsRow;

import com.liskovsoft.sharedutils.prefs.GlobalPreferences;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import org.robolectric.annotation.LooperMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Check the control path that resumes playback after network recovery has stopped. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@LooperMode(LooperMode.Mode.PAUSED)
public class VideoPlayerGlueTest {
    private final List<String> events = new ArrayList<>();
    private final PlayerAdapter adapter = new PlayerAdapter() {
        @Override public void play() { events.add("play"); }
        @Override public void pause() { events.add("pause"); }
    };
    private final VideoPlayerGlue.OnActionClickedListener listener = new VideoPlayerGlue.OnActionClickedListener() {
        @Override public void onPlay() { events.add("playClicked"); }
        @Override public void onPause() { events.add("pauseClicked"); }
        @Override public void onNext() { throw new AssertionError(); }
        @Override public void onPrevious() { throw new AssertionError(); }
        @Override public void onAction(int id, int index) { throw new AssertionError(); }
        @Override public void onLongAction(int id, int index) { throw new AssertionError(); }
        @Override public void onTopEdgeFocused() { throw new AssertionError(); }
        @Override public boolean onKeyDown(int keyCode) { return false; }
    };
    private VideoPlayerGlue glue;
    private PlaybackControlsRow.PlayPauseAction playPause;

    @Before public void setUp() {
        Context context = RuntimeEnvironment.getApplication();
        GlobalPreferences.instance(context);
        glue = new VideoPlayerGlue(context, adapter, listener);
        PlaybackControlsRow row = new PlaybackControlsRow(glue);
        glue.setControlsRow(row);
        playPause = (PlaybackControlsRow.PlayPauseAction) row.getActionForKeyCode(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
    }

    @Test public void controlRowForwardsPlayAndPauseAfterUpdatingPlayer() {
        glue.onActionClicked(playPause);
        glue.onActionClicked(playPause);
        assertEquals(Arrays.asList("play", "playClicked", "pause", "pauseClicked"), events);
    }

    @Test public void remoteKeyPressForwardsOnlyOnePlayAction() {
        int key = KeyEvent.KEYCODE_MEDIA_PLAY;
        assertTrue(glue.onKey(null, key, new KeyEvent(KeyEvent.ACTION_DOWN, key)));
        glue.onKey(null, key, new KeyEvent(KeyEvent.ACTION_UP, key));
        assertEquals(Arrays.asList("play", "playClicked"), events);
    }

    @Test public void internalPauseAndPlayDoNotSendButtonPresses() {
        glue.pause();
        glue.play();
        assertEquals(Arrays.asList("pause", "play"), events);
    }
}
