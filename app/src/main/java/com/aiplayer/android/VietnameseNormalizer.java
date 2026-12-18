package com.aiplayer.android;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Analysis uses NFC. All returned positions still index the recognizer's UTF-16 input. */
final class VietnameseNormalizer {
    private static final Pattern TOKEN = Pattern.compile("[^\\s\\p{Z}]+");
    private static final Pattern EDGE = Pattern.compile("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+");

    static String normalize(String text) {
        return SPACE.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).replaceAll(" ").trim();
    }

    static String fold(String text) {
        return MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("").replace('đ','d');
    }

    static final class Token {
        final int start, end;
        final String word;
        final boolean punctuated;
        Token(Matcher matcher) {
            start = matcher.start();
            end = matcher.end();
            String lower = Normalizer.normalize(matcher.group(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
            word = EDGE.matcher(lower).replaceAll("");
            punctuated = !word.equals(lower);
        }
    }

    static List<Token> tokens(String raw) {
        List<Token> result = new ArrayList<>();
        Matcher m = TOKEN.matcher(raw);
        while (m.find()) result.add(new Token(m));
        return result;
    }
}
