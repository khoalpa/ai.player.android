package com.aiplayer.android;

import java.util.ArrayDeque;

final class EnglishSpeechRate {
    private final ArrayDeque<Long> starts = new ArrayDeque<>();

    int add(long start) {
        while (!starts.isEmpty() && starts.peek() <= start - 30000) starts.remove();
        starts.add(start);
        if (starts.size() < 8 || start == starts.peek()) return 550;
        long wpm = 60000L * (starts.size() - 1) / (start - starts.peek());
        return wpm < 100 ? 850 : wpm < 130 ? 700 : wpm < 170 ? 550 : wpm < 210 ? 400 : 300;
    }
}
