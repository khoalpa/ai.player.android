package com.aiplayer.android;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Shortest path over permitted UTF-16 boundaries. An indivisible span may exceed the budget. */
final class SentenceBoundaryOptimizer {
    static List<Integer> solve(int[] scores, int width, long[] times, int duration, boolean pages) {
        return solve(scores, width, times, duration, pages, null, Integer.MAX_VALUE);
    }

    static List<Integer> solve(int[] scores, int width, long[] times, int duration, boolean pages,
                               int[] words, int maxWords) {
        int n = scores.length - 1;
        long[] cost = new long[n + 1];
        int[] previous = new int[n + 1];
        int floor = 0;
        for (int end = 1; end <= n; end++) {
            if (scores[end] == Integer.MIN_VALUE) continue;
            cost[end] = Long.MAX_VALUE;
            for (int start = end - 1; start >= floor; start--) {
                if (scores[start] == Integer.MIN_VALUE) continue;
                int size = end - start;
                boolean over = size > width || (words != null && words[end] - words[start] > maxWords)
                        || (times != null && times[end] - times[start] > duration);
                if (over && cost[end] != Long.MAX_VALUE) break;
                int excess = Math.max(0, size - width * 3 / 4);
                long penalty = pages ? (long) (width - size) * (width - size) / 3
                        : excess * excess + (size < 3 ? 18 : 0);
                long candidate = cost[start] + penalty + (end == n ? 0 : 99 - scores[end]);
                if (candidate < cost[end]) {
                    cost[end] = candidate;
                    previous[end] = start;
                }
                if (over) break;
            }
            if (!pages && scores[end] >= 150) floor = end;
        }
        List<Integer> result = new ArrayList<>();
        for (int end = n; end > 0; end = previous[end]) result.add(end);
        Collections.reverse(result);
        return result;
    }
}
