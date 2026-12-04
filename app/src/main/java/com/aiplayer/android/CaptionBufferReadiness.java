package com.aiplayer.android;

import java.util.List;
import java.util.function.Predicate;

final class CaptionBufferReadiness {
    static final List<Integer> PREBUFFER_SECONDS = List.of(0, 5, 10, 20, 30, 60);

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
            if (cue.endMs <= position || cue.sourceText.isBlank()) continue;
            if ((needsTranslation && !cue.hasTranslation()) || !speechReady.test(cue)) {
                return new CaptionBufferReadiness(Math.max(position, cue.startMs), cue);
            }
        }
        return new CaptionBufferReadiness(readyThrough, null);
    }
}
