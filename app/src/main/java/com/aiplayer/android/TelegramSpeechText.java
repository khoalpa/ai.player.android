package com.aiplayer.android;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class TelegramSpeechText {
    private TelegramSpeechText() {}

    static List<String> sentences(String text, Locale locale, int limit) {
        List<String> result = new ArrayList<>();
        for (String paragraph : text.split("\\R")) {
            BreakIterator iterator = BreakIterator.getSentenceInstance(locale);
            iterator.setText(paragraph);
            int start = iterator.first();
            for (int end = iterator.next(); end != BreakIterator.DONE; end = iterator.next()) {
                while (end - start > limit) {
                    int cut = start + limit;
                    while (cut > start && !Character.isWhitespace(paragraph.charAt(cut))) cut--;
                    if (cut == start) {
                        cut = start + limit;
                        if (Character.isLowSurrogate(paragraph.charAt(cut))) cut--;
                    }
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
