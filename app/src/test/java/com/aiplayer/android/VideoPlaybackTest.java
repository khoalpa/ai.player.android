package com.aiplayer.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.media3.common.Player;
import java.lang.reflect.Proxy;
import org.junit.Test;

public class VideoPlaybackTest {
    private static final int NONE = Player.PLAYBACK_SUPPRESSION_REASON_NONE;
    private static final int FOCUS_LOST = Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS;

    private static Player player(boolean playWhenReady, int state, int suppression) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, arguments) -> {
                    switch (method.getName()) {
                        case "getPlayWhenReady": return playWhenReady;
                        case "getPlaybackState": return state;
                        case "getPlaybackSuppressionReason": return suppression;
                        default: throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    @Test public void screenStaysOnWhilePlayingOrRebuffering() {
        assertTrue(VideoPlayback.isActive(player(true, Player.STATE_READY, NONE)));
        assertTrue(VideoPlayback.isActive(player(true, Player.STATE_BUFFERING, NONE)));
    }

    @Test public void screenMaySleepWhenNothingIsPlaying() {
        for (int state : new int[]{Player.STATE_IDLE, Player.STATE_BUFFERING, Player.STATE_READY, Player.STATE_ENDED}) {
            assertFalse(VideoPlayback.isActive(player(false, state, NONE)));
        }
        assertFalse(VideoPlayback.isActive(player(true, Player.STATE_ENDED, NONE)));
        assertFalse(VideoPlayback.isActive(player(true, Player.STATE_IDLE, NONE)));
    }

    @Test public void interruptionCountsAsStoppedUntilFocusReturns() {
        Player interrupted = player(true, Player.STATE_READY, FOCUS_LOST);
        assertFalse(VideoPlayback.isActive(interrupted));
        assertFalse(VideoPlayback.isRequested(interrupted));
        assertEquals(true, interrupted.getPlayWhenReady());
        assertTrue(VideoPlayback.isRequested(player(true, Player.STATE_READY, NONE)));
    }
}
