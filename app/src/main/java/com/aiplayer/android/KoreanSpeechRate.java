package com.aiplayer.android;

import java.util.ArrayDeque;

final class KoreanSpeechRate {
    private final ArrayDeque<long[]> samples = new ArrayDeque<>();
    private long duration, syllables;

    int add(String text, long start, long end) {
        while (!samples.isEmpty() && samples.peek()[0] <= start - 30000) {
            long[] old = samples.remove();
            duration -= old[1];
            syllables -= old[2];
        }
        long count = text.codePoints().filter(KoreanHangul::syllable).count();
        if (count > 0 && end > start) {
            samples.add(new long[]{start, end - start, count});
            duration += end - start;
            syllables += count;
        }
        if (duration < 1500) return 550;
        double speed = 1000.0 * syllables / duration;
        return speed < 3 ? 750 : speed <= 5 ? 550 : speed <= 7 ? 400 : 300;
    }
}
