package com.aiplayer.android;

import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;

/** Audio and screen behavior shared by the players a user hears or watches. */
@OptIn(markerClass = UnstableApi.class)
final class VideoPlayback {
    private VideoPlayback() {}

    /**
     * Yields to calls and other media apps, and pauses when headphones disconnect.
     * Silent players that only read audio for captions or export must not use this.
     */
    static ExoPlayer build(ExoPlayer.Builder builder) {
        AudioAttributes movie = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build();
        return builder.setAudioAttributes(movie, true).setHandleAudioBecomingNoisy(true).build();
    }

    /** True while playing or rebuffering, but not while paused, ended or interrupted by another app. */
    static boolean isActive(Player player) {
        int state = player.getPlaybackState();
        return isRequested(player) && (state == Player.STATE_READY || state == Player.STATE_BUFFERING);
    }

    /** A temporary interruption keeps playWhenReady set, although the user sees a stopped video. */
    static boolean isRequested(Player player) {
        return player.getPlayWhenReady()
                && player.getPlaybackSuppressionReason() == Player.PLAYBACK_SUPPRESSION_REASON_NONE;
    }
}
