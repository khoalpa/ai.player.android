package com.aiplayer.android;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BufferedCueSpeechTest {
    private final TranscriptCue cue = new TranscriptCue(1_000, 3_000, "A sentence");
    private final BufferedCueSpeech.StartWindow window = new BufferedCueSpeech.StartWindow();

    @Test
    public void failedWaveAllowsDirectSpeechAfterNormalDeadline() {
        assertFalse(window.canStart(cue, 1_300, true));
        window.waveUnavailable(cue);
        assertFalse(window.canUseWave(cue));
        assertTrue(window.canStart(cue, 1_300, true));
        assertFalse(window.canStart(cue, 2_501, true));
    }

    @Test
    public void delayedWaveCannotReplayCueAfterDirectSpeechStarts() {
        assertTrue(window.canStart(cue, 1_250, false));
        assertFalse(window.canStart(cue, 1_251, false));
        window.waveUnavailable(cue);
        assertTrue(window.canStart(cue, 1_251, true));
        window.markAttempted(cue);
        assertTrue(window.alreadyAttempted(cue));
    }

    @Test
    public void seekAllowsCurrentCueOnceWhileEnoughTimeRemains() {
        window.markAttempted(cue);
        window.seek(cue);
        assertFalse(window.alreadyAttempted(cue));
        assertTrue(window.canStart(cue, 2_500, false));
        assertTrue(window.canStart(cue, 2_500, true));
        assertFalse(window.canStart(cue, 2_501, true));
        window.update(null, 3_000);
        assertFalse(window.canStart(cue, 2_500, true));
    }
}
