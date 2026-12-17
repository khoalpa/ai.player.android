package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class ChineseTranslationInput {
    private static final Pattern SPACING = Pattern.compile(
            "(?<=\\p{IsHan})[\\p{Zs}\\t]+(?=\\p{IsHan})|[\\p{Zs}\\t]+(?=[，。！？；、：])");
    static String normalize(String text) {
        return SPACING.matcher(text).replaceAll("").trim();
    }

    static List<String> sentences(String text) {
        return sentences(text, null);
    }

    static List<String> sentences(String text, SlangPack pack) {
        String source = normalize(text);
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int end : ChineseSentenceSegmenter.text(source, 48, null, false,
                pack == null ? null : pack.normalizer)) {
            String part = source.substring(start, end).trim();
            if (!part.isEmpty()) parts.add(ChinesePunctuationRestorer.restore(part));
            start = end;
        }
        return parts;
    }

    private ChineseTranslationInput() {}
}
