package com.aiplayer.android;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ProtectedTextRanges {
    private static final Pattern TOKEN = Pattern.compile(
            "(?iu)(?:https?://|www\\.)[^\\s<>。！？，]+|(?<![\\w.+-])[\\w.+-]++@[\\w.-]+\\.[a-z]{2,}"
            + "|(?<![a-z0-9-])(?:[a-z0-9-]++\\.)++[a-z]{2,}\\b|(?<!\\d)\\d++(?:[.,:]\\d++)++");
    private static final Pattern TITLE = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:[a-z]|mr|mrs|ms|dr|prof|st|vs|etc|tp|ts|ths|bs|pgs|gs|mme|herr|г|ул|(?:[a-z]\\.)+[a-z])\\.$");
    private final BitSet blocked = new BitSet();

    ProtectedTextRanges(String text) {
        Matcher matcher = TOKEN.matcher(text);
        while (matcher.find()) {
            int end = matcher.end();
            while (end > matcher.start() && ".,!?;:".indexOf(text.charAt(end - 1)) >= 0) end--;
            if (end > matcher.start()) blocked.set(matcher.start() + 1, end);
        }
    }

    boolean contains(int boundary) {
        return blocked.get(boundary);
    }

    static boolean title(String left) {
        return left.endsWith(".") && TITLE.matcher(left).find();
    }
}
