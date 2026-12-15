package com.aiplayer.android;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class CaptionBufferReadinessTest {
    @Test public void completedBatchDoesNotScanTheWholeTranscript() {
        TranscriptCue translated = new TranscriptCue(0, 1000, "hello");
        translated.setTranslation("xin chào", TranscriptCue.TranslationOrigin.AUTOMATIC);
        List<TranscriptCue> transcript = new java.util.AbstractList<>() {
            @Override public int size() { return 100_000; }
            @Override public TranscriptCue get(int index) { throw new AssertionError("Unexpected scan"); }
        };
        org.junit.Assert.assertFalse(PlaybackCaptionBuffer.missingTranslation(List.of(translated), transcript));
    }

    @Test public void retryOnlyMissingCuesStillInTheVideo() {
        TranscriptCue missing = new TranscriptCue(0, 1000, "hello");
        TranscriptCue replacement = new TranscriptCue(0, 1000, "changed");
        List<TranscriptCue> batch = List.of(missing);
        org.junit.Assert.assertTrue(PlaybackCaptionBuffer.missingTranslation(batch, batch));
        org.junit.Assert.assertFalse(PlaybackCaptionBuffer.missingTranslation(batch, List.of(replacement)));
    }

    @Test
    public void playbackCanPrepareBeyondTheStartupThreshold() {
        assertEquals(30_000L, CaptionBufferReadiness.timedBufferMs(30));
        assertEquals(120_000L, CaptionBufferReadiness.playbackBufferMs(30));
        assertEquals(180_000L, CaptionBufferReadiness.playbackBufferMs(180));
        assertEquals(PlaybackCaptionBuffer.AHEAD_MS, CaptionBufferReadiness.playbackBufferMs(0));
    }

    @Test
    public void acceptsLongDurationsAndFallsBackForInvalidPreferences() {
        assertEquals(List.of(0, 5, 10, 20, 30, 60, CaptionBufferReadiness.WHOLE_VIDEO), CaptionBufferReadiness.PREBUFFER_SECONDS);
        assertEquals(60, CaptionBufferReadiness.prebufferSeconds(60));
        assertEquals(CaptionBufferReadiness.WHOLE_VIDEO,
                CaptionBufferReadiness.prebufferSeconds(CaptionBufferReadiness.WHOLE_VIDEO));
        assertEquals(60_000L, CaptionBufferReadiness.timedBufferMs(CaptionBufferReadiness.WHOLE_VIDEO));
        assertEquals(0, CaptionBufferReadiness.prebufferSeconds(15));
    }

    @Test
    public void recognizedSilenceCountsTowardTheRequestedInterval() {
        List<TranscriptCue> cues = List.of();
        CaptionBufferReadiness result = CaptionBufferReadiness.evaluate(49_000, 53_000, 55_000,
                cues, new CueTimeline(cues), true, cue -> false);
        assertEquals(53_000, result.readyThrough);
        assertNull(result.blockingCue);
    }

    @Test
    public void readinessStopsAtTheFirstMissingTranslationOrSpeechFile() {
        TranscriptCue current = new TranscriptCue(48_000, 52_000, "current");
        TranscriptCue next = new TranscriptCue(55_000, 56_000, "next");
        TranscriptCue afterEnd = new TranscriptCue(59_000, 60_000, "after");
        List<TranscriptCue> cues = List.of(current, next, afterEnd);
        CueTimeline timeline = new CueTimeline(cues);
        CaptionBufferReadiness result = CaptionBufferReadiness.evaluate(49_000, 59_000, 59_000,
                cues, timeline, true, cue -> cue == current);
        assertEquals(49_000, result.readyThrough);
        assertSame(current, result.blockingCue);

        current.setTranslation("translated", TranscriptCue.TranslationOrigin.AUTOMATIC);
        next.setTranslation("translated", TranscriptCue.TranslationOrigin.AUTOMATIC);
        result = CaptionBufferReadiness.evaluate(49_000, 59_000, 59_000,
                cues, timeline, true, cue -> cue == current);
        assertEquals(55_000, result.readyThrough);
        assertSame(next, result.blockingCue);

        result = CaptionBufferReadiness.evaluate(49_000, 59_000, 59_000,
                cues, timeline, true, cue -> true);
        assertEquals(59_000, result.readyThrough);
    }

    @Test
    public void futureCuesDoNotHideAnEarlierUnrecognizedGap() {
        TranscriptCue next = new TranscriptCue(57_000, 58_000, "next");
        List<TranscriptCue> cues = List.of(next);
        CaptionBufferReadiness result = CaptionBufferReadiness.evaluate(49_000, 59_000, 55_000,
                cues, new CueTimeline(cues), true, cue -> false);
        assertEquals(55_000, result.readyThrough);
        assertNull(result.blockingCue);
    }

    @Test public void missingTranslationTakesPriorityOverVoice() {
        TranscriptCue cue = new TranscriptCue(0, 1000, "hello");
        List<TranscriptCue> cues = List.of(cue);
        CaptionBufferReadiness state = CaptionBufferReadiness.evaluate(0, 1000, 1000,
                cues, new CueTimeline(cues), true, ignored -> false);
        assertEquals("player.buffer_translation_missing", CaptionBufferReadiness.failure(
                state, true, true, false, false, ignored -> "player.buffer_translation_missing",
                ignored -> "player.buffer_voice_missing", ignored -> null));
        cue.setTranslation("hola", TranscriptCue.TranslationOrigin.AUTOMATIC);
        assertEquals("player.buffer_voice_missing", CaptionBufferReadiness.failure(
                state, true, true, false, false, ignored -> null,
                ignored -> "player.buffer_voice_missing", ignored -> null));
    }

    @Test public void waitsForRecognitionUnlessStalledOrAudioFailed() {
        assertNull(CaptionBufferReadiness.failure(null, false, false, false, false,
                ignored -> null, ignored -> null, ignored -> null));
        assertEquals("player.buffer_asr_failed", CaptionBufferReadiness.failure(null, false, false,
                true, false, ignored -> null, ignored -> null, ignored -> null));
        assertEquals("player.buffer_audio_unavailable", CaptionBufferReadiness.failure(null, false,
                false, true, true, ignored -> null, ignored -> null, ignored -> null));
    }
}
