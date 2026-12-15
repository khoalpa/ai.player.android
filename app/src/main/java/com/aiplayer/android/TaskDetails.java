package com.aiplayer.android;

import java.util.List;

final class TaskDetails {
    private TaskDetails() {}

    static String withModel(String progress, String model) {
        if (model == null || model.isEmpty()) return progress;
        return progress == null || progress.isEmpty() ? model : progress + "\n" + model;
    }

    static int percent(int done, int total) {
        return total <= 0 ? -1 : Math.max(0, Math.min(100, Math.round(100f * done / total)));
    }

    static String preview(List<TranscriptCue> cues, boolean translation, String live) {
        StringBuilder text = new StringBuilder();
        int count = 0;
        for (int i = cues.size() - 1; i >= 0 && count < 5; i--) {
            TranscriptCue cue = cues.get(i);
            String value = translation ? cue.targetText : cue.sourceText;
            if (value == null || value.trim().isEmpty() || (translation && cue.translationPending)) continue;
            text.insert(0, TranscriptParser.formatTime(cue.startMs) + "  " + value + "\n");
            count++;
        }
        if (live != null) text.append(live);
        return text.length() == 0 ? null : text.toString().trim();
    }
}
