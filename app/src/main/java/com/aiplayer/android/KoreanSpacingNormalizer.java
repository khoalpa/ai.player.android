package com.aiplayer.android;

import java.util.regex.Pattern;

/** Compact view for matching only. Each cut maps back to the original UTF-16 offset. */
final class KoreanSpacingNormalizer {
    final String compact;
    final int[] original;
    private static final Pattern PARTICLE = Pattern.compile(
            "(?<=[가-힣])[ \\t]+(?:(은|는|이|가|을|를|에서|에게|까지|부터|도|만)(?=[ \\t]+[가-힣])|(요)(?=[ \\t]|[.!?,]|$))");
    private static final Pattern ENDING = Pattern.compile("(?<=[가-힣])[ \\t]+(습니다|니다|니까|세요|까요|어요|아요|해요)(?=[ \\t]|[.!?,]|$)");

    KoreanSpacingNormalizer(String text) {
        StringBuilder view = new StringBuilder(text.length());
        original = new int[text.length() + 1];
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ' || c == '\t' || c == '\u00a0') continue;
            view.append(c);
            original[view.length()] = i + 1;
        }
        compact = view.toString();
    }

    static String forReading(String text) {
        String joined = ENDING.matcher(text.trim()).replaceAll("$1");
        return PARTICLE.matcher(joined).replaceAll("$1$2");
    }
}
