package com.aiplayer.android;

import java.util.ArrayDeque;

/** Approximate mora count without a reading dictionary. Han readings are unknown. */
final class JapaneseSpeechRate {
    private final ArrayDeque<long[]> window = new ArrayDeque<>();
    private long duration, units;

    int add(String word, long start, long end) {
        while (!window.isEmpty() && window.peek()[0] <= start - 30000) {
            long[] old = window.remove();
            duration -= old[1];
            units -= old[2];
        }
        int count = 0;
        for (int i = 0; i < word.length();) {
            int cp = word.codePointAt(i);
            i += Character.charCount(cp);
            if ("ゃゅょぁぃぅぇぉャュョァィゥェォ".indexOf(cp) >= 0) continue;
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) count += 2;
            else if (Character.isLetterOrDigit(cp) || cp == 'ー') count++;
        }
        if (count > 0 && end > start) {
            window.add(new long[]{start, end - start, count});
            duration += end - start;
            units += count;
        }
        if (duration < 1500) return 550;
        double speed = units * 1000.0 / duration;
        return speed < 4 ? 750 : speed <= 7 ? 550 : speed <= 10 ? 400 : 300;
    }
}
