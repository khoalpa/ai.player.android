package com.aiplayer.android;

import java.util.function.LongFunction;

final class MlKitPackageLabel {
    private MlKitPackageLabel() {}

    static String translationEstimate(LongFunction<String> format) {
        return " · ≈ " + format.apply(30_000_000L);
    }

    static String installed(String ready, long bytes, String unknown, LongFunction<String> format) {
        return ready + " · " + (bytes > 0 ? format.apply(bytes) : unknown);
    }

    static String progress(String downloading, long done, long total, LongFunction<String> format) {
        if (total <= 0 && done <= 0) return downloading;
        String amount = done > 0 ? format.apply(done) : "";
        if (total > 0 && done <= total) {
            if (done > 0) amount += " / ";
            amount += format.apply(total);
        }
        return downloading + " · " + amount;
    }
}