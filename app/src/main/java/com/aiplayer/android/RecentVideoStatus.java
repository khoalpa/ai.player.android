package com.aiplayer.android;

import java.util.List;
import java.util.Objects;

import static com.aiplayer.android.PlayerAppearance.StatusIcon.*;

final class RecentVideoStatus {
    final String key;
    final PlayerAppearance.StatusIcon icon;
    final int total;
    final int translated;

    RecentVideoStatus(String key, PlayerAppearance.StatusIcon icon) {
        this(key, icon, 0, 0);
    }

    private RecentVideoStatus(String key, PlayerAppearance.StatusIcon icon, int total, int translated) {
        this.key = key;
        this.icon = icon;
        this.total = total;
        this.translated = translated;
    }

    String label(MainActivity activity) {
        return activity.ui(key).replace("{translated}", Integer.toString(translated))
                .replace("{total}", Integer.toString(total));
    }

    static final class Summary {
        private final String target;
        private final int total;
        private final int translated;

        Summary(List<TranscriptCue> cues, String target) {
            this.target = target;
            total = cues.size();
            translated = translatedCount(cues, target, target);
        }

        RecentVideoStatus statusFor(String selectedTarget, VideoSession.Task failure, String failedTarget) {
            if (failure == VideoSession.Task.TRANSLATION && !Objects.equals(selectedTarget, failedTarget)) {
                failure = null;
            }
            return from(failure, total, Objects.equals(selectedTarget, target) ? translated : 0);
        }
    }

    static int translatedCount(List<TranscriptCue> cues, String actualTarget, String selectedTarget) {
        if (!Objects.equals(actualTarget, selectedTarget) || actualTarget == null) return 0;
        int translated = 0;
        for (TranscriptCue cue : cues) {
            if (cue.hasTranslation()) translated++;
        }
        return translated;
    }

    static RecentVideoStatus from(VideoSession.Task failed, int total, int translated) {
        if (total == 0) {
            return failed == VideoSession.Task.TRANSCRIPT
                    ? new RecentVideoStatus("recent.transcript_failed", ERROR)
                    : new RecentVideoStatus("recent.no_transcript", NEUTRAL);
        }
        if (failed == VideoSession.Task.TRANSCRIPT) {
            return new RecentVideoStatus("recent.regenerate_failed", ERROR);
        }
        if (translated == total && failed != VideoSession.Task.TRANSLATION) {
            return new RecentVideoStatus("recent.translated", SUCCESS);
        }
        if (translated > 0) {
            boolean translationFailed = failed == VideoSession.Task.TRANSLATION;
            return new RecentVideoStatus(translationFailed ? "recent.partial_failed" : "recent.partial",
                    translationFailed ? ERROR : WARNING, total, translated);
        }
        if (failed == VideoSession.Task.TRANSLATION) {
            return new RecentVideoStatus("recent.translation_failed", ERROR);
        }
        return new RecentVideoStatus("recent.untranslated", SUCCESS);
    }
}
