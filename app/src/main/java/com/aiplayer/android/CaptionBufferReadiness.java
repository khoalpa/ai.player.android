package com.aiplayer.android;

import java.util.List;
import java.util.function.Predicate;

final class CaptionBufferReadiness {
    static final int WHOLE_VIDEO = -1;
    static final long STALL_TIMEOUT_MS = 30_000;
    static final int FALLBACK_SECONDS = 60;
    private static final long PLAYBACK_AHEAD_MS = 120_000;
    static final List<Integer> PREBUFFER_SECONDS = List.of(0, 5, 10, 20, 30, FALLBACK_SECONDS, WHOLE_VIDEO);

    static long timedBufferMs(int selection) {
        return (selection == WHOLE_VIDEO ? FALLBACK_SECONDS : selection) * 1_000L;
    }

    static long playbackBufferMs(int selection) {
        return selection == 0 ? PlaybackCaptionBuffer.AHEAD_MS
                : Math.max(PLAYBACK_AHEAD_MS, timedBufferMs(selection));
    }

    final long readyThrough;
    final TranscriptCue blockingCue;

    private CaptionBufferReadiness(long readyThrough, TranscriptCue blockingCue) {
        this.readyThrough = readyThrough;
        this.blockingCue = blockingCue;
    }

    static int prebufferSeconds(int seconds) {
        return PREBUFFER_SECONDS.contains(seconds) ? seconds : 0;
    }

    static CaptionBufferReadiness evaluate(long position, long end, long recognizedThrough,
                                           List<TranscriptCue> cues, CueTimeline timeline,
                                           boolean needsTranslation, Predicate<TranscriptCue> speechReady) {
        long readyThrough = Math.min(end, recognizedThrough);
        for (int i = timeline.firstEndingAfter(position); i < cues.size(); i++) {
            TranscriptCue cue = cues.get(i);
            if (cue.startMs >= end || cue.startMs > readyThrough) break;
            if (cue.endMs <= position || TextChecks.isBlank(cue.sourceText)) continue;
            if ((needsTranslation && !cue.hasTranslation()) || !speechReady.test(cue)) {
                return new CaptionBufferReadiness(Math.max(position, cue.startMs), cue);
            }
        }
        return new CaptionBufferReadiness(readyThrough, null);
    }
}
