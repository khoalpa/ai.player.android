package com.aiplayer.android;

import java.util.Objects;

/** Estimates remaining inference time from recent work in the current stage. */
final class ModelTaskEstimate {
    private String processor;
    private boolean analysis;
    private int samples;
    private double millisPerUnit;
    private long remaining;

    void clear() {
        processor = null;
        samples = 0;
        remaining = 0;
    }

    void update(boolean analysis, String processor, long processed, long remaining, long elapsedMs) {
        if (this.analysis != analysis || !Objects.equals(this.processor, processor)) {
            clear();
            this.analysis = analysis;
            this.processor = processor;
        }
        this.remaining = remaining;
        if (processed <= 0 || elapsedMs <= 0) return;
        double rate = (double) elapsedMs / processed;
        millisPerUnit = samples == 0 ? rate : 0.65 * millisPerUnit + 0.35 * rate;
        samples = Math.min(samples + 1, 2);
    }

    boolean usesProcessor(String currentProcessor) {
        return Objects.equals(processor, currentProcessor);
    }

    String label() {
        if (samples < 2 || remaining <= 0) return null;
        double estimateMs = remaining * millisPerUnit;
        String duration = estimateMs < 60_000 ? UiText.label("task.under_minute")
                : UiText.label("task.approx_minutes", "count", Long.toString(Math.round(estimateMs / 60_000)));
        return UiText.label(analysis ? "task.stage_remaining" : "task.remaining_time", "duration", duration);
    }
}
