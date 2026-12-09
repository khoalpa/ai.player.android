package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class VideoExportRange {
    private VideoExportRange() {}

    static long parse(String value) {
        String[] fields = value.trim().split(":", -1);
        if (fields.length > 3) throw new IllegalArgumentException("Invalid timestamp");
        long seconds = 0;
        for (int i = 0; i < fields.length; i++) {
            String field = fields[i];
            if (!field.matches("[0-9]{1,6}")) throw new IllegalArgumentException("Invalid timestamp");
            int part = Integer.parseInt(field);
            if (i > 0 && part >= 60) throw new IllegalArgumentException("Invalid timestamp");
            seconds = seconds * 60 + part;
        }
        return seconds * 1000;
    }

    static String format(long timeMs) {
        long seconds = Math.max(0, timeMs / 1000);
        return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }

    static List<TranscriptCue> subtitles(List<TranscriptCue> cues, long fromMs, long toMs) {
        List<TranscriptCue> result = new ArrayList<>();
        for (TranscriptCue cue : cues) {
            long start = Math.max(cue.startMs, fromMs);
            long end = Math.min(cue.endMs, toMs);
            if (end <= start) continue;
            TranscriptCue shifted = new TranscriptCue(start - fromMs, end - fromMs, cue.sourceText);
            shifted.setTranslation(cue.targetText, cue.translationOrigin);
            result.add(shifted);
        }
        return result;
    }
}
