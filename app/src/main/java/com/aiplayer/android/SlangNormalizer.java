package com.aiplayer.android;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Literal, single-pass normalization. Replacement output is never matched again. */
final class SlangNormalizer {
    static final Pattern PROTECTED = Pattern.compile(
            "```[\\s\\S]*?(?:```|$)|`[^`\\r\\n]*(?:`|$)|(?i:(?:https?://|tg://|www\\.|t\\.me/)\\S+)"
            + "|[\\p{L}\\p{N}_.+-]+@[\\p{L}\\p{N}.-]+\\.[\\p{L}]{2,}"
            + "|[#@][\\p{L}\\p{M}\\p{N}_]+"
            + "|[\\p{L}\\p{N}_-]+(?:[./\\\\][\\p{L}\\p{N}_-]+)+");

    static final class Entry {
        final String form, replacement;
        final boolean standalone, ignoreCase;
        final List<String> context, exclude;
        Entry(String form, String replacement, boolean standalone, boolean ignoreCase,
                List<String> context, List<String> exclude) {
            this.form = form;
            this.replacement = replacement;
            this.standalone = standalone;
            this.ignoreCase = ignoreCase;
            this.context = Collections.unmodifiableList(new ArrayList<>(context));
            this.exclude = Collections.unmodifiableList(new ArrayList<>(exclude));
        }
    }

    private final List<Entry> entries;
    SlangNormalizer(List<Entry> entries) {
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort(Comparator.comparingInt((Entry e) -> e.form.length()).reversed());
        this.entries = Collections.unmodifiableList(sorted);
    }

    void protectForms(String text, java.util.BitSet blocked) {
        for (int i = 0; i < text.length(); i++) {
            for (Entry entry : entries) {
                int end = i + entry.form.length();
                if (end > text.length() || !text.regionMatches(entry.ignoreCase, i, entry.form, 0, entry.form.length())
                        || !boundary(text, i, end, entry.standalone)) continue;
                blocked.set(i + 1, end);
                i = end - 1;
                break;
            }
        }
    }

    String normalize(String text) {
        if (text == null || text.isEmpty() || entries.isEmpty()) return text;
        Matcher protectedText = PROTECTED.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        int start = 0;
        while (protectedText.find()) {
            out.append(plain(text.substring(start, protectedText.start())));
            out.append(protectedText.group());
            start = protectedText.end();
        }
        return out.append(plain(text.substring(start))).toString();
    }

    private String plain(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length();) {
            Entry matched = null;
            for (Entry entry : entries) {
                int end = i + entry.form.length();
                if (end > text.length() || !text.regionMatches(entry.ignoreCase, i, entry.form, 0, entry.form.length())) continue;
                if (!boundary(text, i, end, entry.standalone)) continue;
                String sentence = sentence(text, i, end).toLowerCase(Locale.ROOT);
                if (!entry.context.isEmpty() && !containsAny(sentence, entry.context)) continue;
                if (containsAny(sentence, entry.exclude)) continue;
                matched = entry;
                break;
            }
            if (matched != null) {
                out.append(matched.replacement);
                i += matched.form.length();
            } else {
                int cp = text.codePointAt(i);
                out.appendCodePoint(cp);
                i += Character.charCount(cp);
            }
        }
        return out.toString();
    }

    private static boolean containsAny(String text, List<String> needles) {
        for (String needle : needles) if (text.contains(needle.toLowerCase(Locale.ROOT))) return true;
        return false;
    }

    private static String sentence(String text, int start, int end) {
        while (start > 0 && !separator(text.charAt(start - 1))) start--;
        while (end < text.length() && !separator(text.charAt(end))) end++;
        return text.substring(start, end);
    }

    private static boolean separator(char c) { return ".!?。！？\n\r".indexOf(c) >= 0; }
    private static boolean word(int cp) {
        int type = Character.getType(cp);
        return Character.isLetterOrDigit(cp) || cp == '_' || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK;
    }
    private static boolean boundary(String text, int start, int end, boolean standalone) {
        // CJK expressions may touch Han/Hiragana/Hangul, but never Latin identifiers.
        return (start == 0 || !blocks(text.codePointBefore(start), standalone))
                && (end == text.length() || !blocks(text.codePointAt(end), standalone));
    }
    private static boolean blocks(int cp, boolean standalone) {
        if (!word(cp)) return false;
        if (standalone) return true;
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        return script != Character.UnicodeScript.HAN && script != Character.UnicodeScript.HIRAGANA
                && script != Character.UnicodeScript.KATAKANA && script != Character.UnicodeScript.HANGUL;
    }
}
