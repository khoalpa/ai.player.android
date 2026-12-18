package com.aiplayer.android;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class EnglishPunctuationRestorer {
    private static final Pattern WORD = Pattern.compile("(?i)\\b(?:i|youtube|iphone|android|telegram|google|english|vietnamese|japanese|korean|chinese|monday|tuesday|wednesday|thursday|friday|saturday|sunday|(?:january|february|march|april|may|june|july|august|september|october|november|december)(?=\\s+\\d))\\b");
    private static final Pattern EXISTING = Pattern.compile("[.!?:;,…][\"'”’)]*$");
    private static final Pattern EXCLAIM = Pattern.compile("(?i)^(?:wow|amazing|incredible|watch out|no way|stop|oh my god)$");
    private static final Pattern FILLER = Pattern.compile("(?i)\\s+(um+|uh+|erm+)\\s+");
    private static final Pattern LIST = Pattern.compile("(?i)^(here (?:are|is) (?:the following|the list|(?:two|three|four|five) (?:things|steps|reasons)))\\s+(?=first\\b)");
    private static final Pattern EXCEPTION = Pattern.compile("(?i)^(?:no way|no one|no problem|no more|sure enough|well known)\\b");

    static String restore(String raw) {
        String s = raw.trim();
        if (s.isEmpty()) return s;
        String analysis = s.replace('’', '\'');
        boolean question = EnglishQuestionDetector.question(analysis);
        ProtectedTextRanges ranges = new ProtectedTextRanges(s);
        Matcher match = WORD.matcher(s);
        StringBuilder out = new StringBuilder();
        int start = 0;
        while (match.find()) {
            if (ranges.contains(match.start()) || ranges.contains(match.end())) continue;
            String word = match.group();
            out.append(s,start,match.start());
            switch (word.toLowerCase(Locale.ROOT)) {
                case "youtube": out.append("YouTube"); break;
                case "iphone": out.append("iPhone"); break;
                default: out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
            start = match.end();
        }
        s = out.append(s,start,s.length()).toString();
        if (!s.startsWith("iPhone") && !ranges.contains(1))
            s = Character.toUpperCase(s.charAt(0)) + s.substring(1);
        if (!EXCEPTION.matcher(s).find())
            s = EnglishDialogueDetector.LEAD.matcher(s).replaceFirst("$1, ");
        s = LIST.matcher(s).replaceFirst("$1: ");
        s = FILLER.matcher(s).replaceAll(", $1, ");
        if (s.endsWith(" thanks")) s = s.substring(0, s.length() - 7) + ", thanks";
        Matcher tag = EnglishQuestionDetector.TAG.matcher(s.replace('’','\''));
        if (!EnglishQuestionDetector.DIRECT.matcher(analysis).find() && tag.find() && tag.start() > 0 && s.charAt(tag.start()-1) == ' '
                && tag.start() >= 2 && s.charAt(tag.start()-2) != ',')
            s = s.substring(0,tag.start()-1) + ", " + s.substring(tag.start());
        if (EXISTING.matcher(s).find() || !Character.isLetterOrDigit(s.charAt(s.length()-1))
                || ranges.contains(s.length()-1)) return s;
        return s + (question ? "?" : EXCLAIM.matcher(s).matches() ? "!" : ".");
    }
}
