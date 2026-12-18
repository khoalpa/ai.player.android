package com.aiplayer.android;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.IntToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** All boundaries are UTF-16 offsets into the unchanged input. */
final class MultilingualSentenceSegmenter {
    private static final Pattern TERMINAL = Pattern.compile(
            "(?:[。！？؟।…]+|[.!?]+(?=[\\p{Pe}\\p{Pf}\"']*+(?:\\s|$)))[\\p{Pe}\\p{Pf}\"']*");
    private static final Pattern CLAUSE = Pattern.compile("[,;:，；：、؛،]");

    static boolean joinDirectly(String left, String right) {
        if (left.isEmpty() || right.isEmpty()) return false;
        if ("。，！？、；：,.!?؟،".indexOf(right.charAt(0)) >= 0) return true;
        return compact(left.codePointBefore(left.length())) && compact(right.codePointAt(0));
    }

    private static boolean compact(int cp) {
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        return cp == 'ー' || script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.THAI;
    }

    static List<Integer> boundaries(String text, LanguageSegmentationProfile profile,
                                    int limit, IntToLongFunction time, boolean sentenceMode) {
        if ("vi".equals(profile.locale.getLanguage())) {
            return VietnameseSentenceSegmenter.text(text, limit, time, !sentenceMode, null);
        }
        if ("en".equals(profile.locale.getLanguage())) {
            return EnglishSentenceSegmenter.text(text, limit, time, !sentenceMode, null);
        }
        if ("ko".equals(profile.locale.getLanguage())) {
            return KoreanSentenceSegmenter.text(text, limit, time, !sentenceMode, null);
        }
        if ("ja".equals(profile.locale.getLanguage())) {
            return JapaneseSentenceSegmenter.text(text, limit, time, !sentenceMode, null);
        }
        if ("zh".equals(profile.locale.getLanguage())) {
            return ChineseSentenceSegmenter.text(text, limit, time, !sentenceMode, null);
        }
        List<Integer> ends = new ArrayList<>();
        if (text.isEmpty()) return ends;
        ProtectedTextRanges protectedText = new ProtectedTextRanges(text);
        BitSet candidates = new BitSet();
        BitSet terminal = new BitSet();
        BreakIterator words = BreakIterator.getLineInstance(profile.locale);
        words.setText(text);
        for (int n = words.next(); n != BreakIterator.DONE; n = words.next()) candidates.set(n);
        Matcher clauses = CLAUSE.matcher(text);
        while (clauses.find()) candidates.set(clauses.end());
        if (sentenceMode) {
            BreakIterator sentences = BreakIterator.getSentenceInstance(profile.locale);
            sentences.setText(text);
            for (int n = sentences.next(); n != BreakIterator.DONE; n = sentences.next()) terminal.set(n);
            Matcher punctuation = TERMINAL.matcher(text);
            while (punctuation.find()) terminal.set(punctuation.end());
            candidates.or(terminal);
        }
        candidates.set(text.length());
        int start = 0;
        int best = -1;
        int bestScore = Integer.MIN_VALUE;
        for (int n = candidates.nextSetBit(1); n >= 0; n = candidates.nextSetBit(n + 1)) {
            if (protectedText.contains(n)) continue;
            String left = text.substring(Math.max(start, n - 48), n).trim();
            if (left.isEmpty() || ProtectedTextRanges.title(left)) continue;
            boolean overTime = time != null && time.applyAsLong(n - 1) - time.applyAsLong(start) > profile.durationMs;
            if ((n - start > limit || overTime) && best > start) {
                ends.add(best);
                start = best;
                best = -1;
                bestScore = Integer.MIN_VALUE;
                n = start;
                continue;
            }
            String right = text.substring(n, Math.min(n + 48, text.length())).trim();
            int score = SentenceBoundaryScorer.score(profile, left, right, 0, profile.pauseMs, n - start);
            if (sentenceMode && (terminal.get(n) || score >= 80)) {
                ends.add(n);
                start = n;
                best = -1;
                bestScore = Integer.MIN_VALUE;
            } else {
                int rank = score + Math.min(20, (n - start) * 20 / limit);
                if (n - start < limit / 2) rank -= 40;
                if (rank >= bestScore) {
                    best = n;
                    bestScore = rank;
                }
            }
        }
        if (start < text.length()) ends.add(text.length());
        return ends;
    }
}
