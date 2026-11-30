package com.aiplayer.android;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

final class ChineseTranslationInput {
    private static final Pattern SPACING = Pattern.compile(
            "(?<=\\p{IsHan})[\\p{Zs}\\t]+(?=\\p{IsHan})|[\\p{Zs}\\t]+(?=[，。！？；、：])");
    private static final Pattern SENTENCE_BOUNDARY = Pattern.compile(
            "(?<=[。！？!?])[\\p{Zs}\\t]*(?=\\p{IsHan})|\\R+(?=[\\p{Zs}\\t]*[—–])");

    static String normalize(String text) {
        return SPACING.matcher(text).replaceAll("").trim();
    }

    static List<String> sentences(String text) {
        return Arrays.asList(SENTENCE_BOUNDARY.split(normalize(text)));
    }

    private ChineseTranslationInput() {}
}
