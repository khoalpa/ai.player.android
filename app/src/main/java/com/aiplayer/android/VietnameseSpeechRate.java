package com.aiplayer.android;

import java.util.ArrayDeque;

final class VietnameseSpeechRate {
    private final ArrayDeque<long[]> samples = new ArrayDeque<>();
    private long duration, syllables;

    int add(String word, long start, long end) {
        while (!samples.isEmpty() && samples.peek()[0] <= start-30000) {
            long[] old = samples.remove();
            duration -= old[1];
            syllables -= old[2];
        }
        int count = 0;
        for (VietnameseNormalizer.Token token : VietnameseNormalizer.tokens(word))
            if (!token.word.isEmpty()) count++;
        if (count > 0 && end > start) {
            samples.add(new long[]{start,end-start,count});
            duration += end-start;
            syllables += count;
        }
        if (duration < 1500) return 550;
        double rate = 1000.0 * syllables / duration;
        return rate < 2.5 ? 850 : rate < 3.5 ? 700 : rate <= 5 ? 550 : rate <= 6.5 ? 400 : 300;
    }
}
