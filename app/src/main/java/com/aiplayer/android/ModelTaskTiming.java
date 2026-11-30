package com.aiplayer.android;

import android.os.SystemClock;
import android.text.format.DateUtils;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Main-thread timing for one model task, independent of the screen showing it. */
final class ModelTaskTiming {
    private static final String DRAFT_STAGE = "Dịch theo câu · ML Kit";
    private long draftStartedAt = -1;
    private long draftElapsedMs;
    private final Map<String, Long> completed = new LinkedHashMap<>();
    private String activeStage;
    private long stageStartedAt;
    private long lastProgressAt;
    private long lastProgressWallTime;
    private long startedAt;
    private String id;
    private String configuration;

    void identify(String configuration) {
        this.configuration = configuration;
        id = java.util.UUID.randomUUID().toString();
        startedAt = System.currentTimeMillis();
        progress();
    }

    void progress() {
        lastProgressAt = SystemClock.elapsedRealtime();
        lastProgressWallTime = System.currentTimeMillis();
    }

    String id() { return id; }

    String metadata(boolean running) {
        if (id == null) return "";
        String text = configuration + "\nBắt đầu · " + formatTime(startedAt)
                + "\nCập nhật tiến độ lần cuối · " + formatTime(lastProgressWallTime);
        long idle = SystemClock.elapsedRealtime() - lastProgressAt;
        if (running && idle >= 300_000) {
            text += "\nChưa có cập nhật tiến độ trong " + DateUtils.formatElapsedTime(idle / 1_000);
        }
        return text + "\nMã tác vụ · " + id;
    }

    static String formatTime(long time) {
        return java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.SHORT, java.text.DateFormat.MEDIUM).format(new java.util.Date(time));
    }

    void startDraft() {
        draftStartedAt = SystemClock.elapsedRealtime();
    }

    void finishDraft() {
        draftElapsedMs = draftDuration();
        draftStartedAt = -1;
    }

    long draftDuration() {
        return draftStartedAt < 0 ? draftElapsedMs
                : draftElapsedMs + SystemClock.elapsedRealtime() - draftStartedAt;
    }

    void clear() {
        draftStartedAt = -1;
        draftElapsedMs = 0;
        activeStage = null;
        completed.clear();
        id = null;
        configuration = null;
    }

    void start(String stage) {
        clear();
        stage(stage);
    }

    void stage(String nextStage) {
        if (Objects.equals(activeStage, nextStage)) return;
        long now = SystemClock.elapsedRealtime();
        if (activeStage != null) completed.merge(activeStage, now - stageStartedAt, Long::sum);
        activeStage = nextStage;
        if (nextStage != null) progress();
        stageStartedAt = now;
    }

    Map<String, Long> snapshot() {
        Map<String, Long> stages = new LinkedHashMap<>(completed);
        if (activeStage != null) {
            stages.merge(activeStage, SystemClock.elapsedRealtime() - stageStartedAt, Long::sum);
        }
        if (draftStartedAt >= 0 || draftElapsedMs > 0) stages.put(DRAFT_STAGE, draftDuration());
        return stages;
    }

    static String total(Map<String, Long> stages) {
        long millis = 0;
        // The draft runs alongside the contextual model and must not inflate total task time.
        for (Map.Entry<String, Long> stage : stages.entrySet()) {
            if (!DRAFT_STAGE.equals(stage.getKey())) millis += stage.getValue();
        }
        return DateUtils.formatElapsedTime(millis / 1_000);
    }

    String activeStage() { return activeStage; }

    static String details(Map<String, Long> stages, String activeStage) {
        StringBuilder text = new StringBuilder("Tổng xử lý · ").append(total(stages));
        stages.forEach((stage, duration) -> text.append('\n').append(stage)
                .append(" · ").append(DateUtils.formatElapsedTime(duration / 1_000))
                .append(stage.equals(activeStage) ? " · Đang chạy" : ""));
        return text.toString();
    }
}
