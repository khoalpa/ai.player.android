package com.aiplayer.android;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class CaptionBufferReadinessTest {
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
}
