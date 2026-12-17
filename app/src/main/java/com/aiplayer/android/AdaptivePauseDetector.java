package com.aiplayer.android;

import java.util.ArrayDeque;

/** Rolling speech cadence. Exclude silence between turns and long seeks. */
final class AdaptivePauseDetector {
    private final ArrayDeque<long[]> samples = new ArrayDeque<>();
    private long total;

    int threshold(int base, long start, long previousStart, long previousEnd) {
        while (!samples.isEmpty() && samples.peekFirst()[0] <= start - 30_000) {
            total -= samples.removeFirst()[1];
        }
        long interval = start - previousStart;
        if (interval > 0 && interval < 1500 && start - previousEnd < base) {
            samples.addLast(new long[]{start, interval});
            total += interval;
        }
        if (samples.size() < 8) return base;
        long cadence = total / samples.size();
        return base + (int) Math.max(-120, Math.min(120, (cadence - 350) / 2));
    }
}
