package com.aiplayer.android;

import org.junit.Test;

import static com.aiplayer.android.OriginalAudioCaptionGenerator.reachedAudioLimit;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class OriginalAudioCaptionGeneratorTest {
    @Test public void negativeTimestampDoesNotEndDecoding() {
        assertFalse(reachedAudioLimit(-21_333L, Long.MAX_VALUE));
        assertFalse(reachedAudioLimit(-1L, 30_000L));
        assertFalse(reachedAudioLimit(0L, Long.MAX_VALUE));
    }

    @Test public void bufferedRecognitionStopsAtExclusiveLimit() {
        assertFalse(reachedAudioLimit(29_999_999L, 30_000L));
        assertTrue(reachedAudioLimit(30_000_000L, 30_000L));
    }
}
