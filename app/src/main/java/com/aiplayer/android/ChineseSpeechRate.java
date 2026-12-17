package com.aiplayer.android;

import java.util.ArrayDeque;

final class ChineseSpeechRate {
    private final ArrayDeque<long[]> samples = new ArrayDeque<>();
    private long duration, count;

    int add(String word, long start, long end) {
        while (!samples.isEmpty() && samples.peek()[0] <= start - 30000) {
            long[] old = samples.remove();
            duration -= old[1];
            count -= old[2];
        }
        long han = word.codePoints().filter(cp -> Character.UnicodeScript.of(cp)
                == Character.UnicodeScript.HAN).count();
        if (han > 0 && end > start) {
            samples.add(new long[]{start, end - start, han});
            duration += end - start;
            count += han;
        }
        if (duration < 1500) return 500;
        double speed = 1000.0 * count / duration;
        return speed < 3 ? 650 : speed <= 5 ? 500 : speed <= 7 ? 380 : 300;
    }
}
