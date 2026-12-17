package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class TelegramSpeechText {
    private TelegramSpeechText() {}

    static List<String> sentences(String text, Locale locale, int limit) {
        List<String> result = new ArrayList<>();
        if (limit < 1) throw new IllegalArgumentException("Positive speech limit required");
        LanguageSegmentationProfile profile = LanguageSegmentationProfile.of(locale.toLanguageTag());
        for (String paragraph : text.split("\\R")) {
            int start = 0;
            for (int end : MultilingualSentenceSegmenter.boundaries(paragraph, profile,
                    Math.min(profile.chars, limit), null, true)) {
                while (end - start > limit) {
                    int cut = start + limit;
                    if (Character.isLowSurrogate(paragraph.charAt(cut))) cut--;
                    if (cut == start) cut += 2;
                    add(result, paragraph.substring(start, cut));
                    start = cut;
                }
                add(result, paragraph.substring(start, end));
                start = end;
            }
        }
        return result;
    }

    private static void add(List<String> result, String text) {
        String trimmed = text.trim();
        if (!trimmed.isEmpty()) result.add(trimmed);
    }
}
