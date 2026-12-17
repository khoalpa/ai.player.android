package com.aiplayer.android;

import java.text.BreakIterator;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.function.IntToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class JapaneseSentenceSegmenter {
    private static BitSet matches(String text, Pattern pattern, boolean end) {
        BitSet set = new BitSet();
        Matcher m = pattern.matcher(text);
        while (m.find()) set.set(end ? m.end() : m.start());
        return set;
    }

    static List<Integer> text(String s, int width, IntToLongFunction time, boolean pages, SlangNormalizer slang) {
        long[] times = null;
        if (time != null && !s.isEmpty()) {
            times = new long[s.length() + 1];
            for (int i = 0; i < s.length(); i++) times[i] = time.applyAsLong(i);
            times[s.length()] = times[s.length() - 1];
        }
        return plan(s, width, times, null, false, pages, slang);
    }

    static List<Integer> plan(String s, int width, long[] times, int[] gaps, boolean live,
                              boolean pages, SlangNormalizer slang) {
        JapanesePhraseProtector protectedText = new JapanesePhraseProtector(s, slang);
        BitSet terminal = matches(s, JapaneseGrammarRules.TERMINAL, true);
        BitSet clauses = matches(s, JapaneseGrammarRules.CLAUSE, true);
        BitSet starts = matches(s, JapaneseDialogueDetector.START, false);
        BitSet continuation = matches(s, JapaneseGrammarRules.CONTINUATION, false);
        BitSet endings = new BitSet();
        BitSet questions = new BitSet();
        BitSet formal = new BitSet();
        Matcher verbs = JapaneseVerbEndings.ENDINGS.matcher(s);
        while (verbs.find()) {
            endings.set(verbs.end());
            if (JapaneseVerbEndings.QUESTION.matcher(verbs.group()).find()) questions.set(verbs.end());
            else if (JapaneseVerbEndings.FORMAL.matcher(verbs.group()).find()) formal.set(verbs.end());
        }
        BreakIterator words = BreakIterator.getWordInstance(Locale.JAPANESE);
        words.setText(s);
        BitSet wordEnds = new BitSet();
        for (int n = words.next(); n != BreakIterator.DONE; n = words.next()) wordEnds.set(n);
        int[] scores = new int[s.length() + 1];
        for (int i = 1; i < s.length(); i++) {
            if (protectedText.blocked(i) || gaps != null && gaps[i] < 0) {
                scores[i] = Integer.MIN_VALUE;
                continue;
            }
            int gap = gaps == null ? 0 : gaps[i];
            char last = s.charAt(i - 1);
            if (terminal.get(i) && !continuation.get(i)) {
                scores[i] = 150;
                continue;
            }
            int value = gap >= 1200 ? 150 : gap >= 750 ? 85 : gap >= 500 ? 50 : gap >= 300 ? 25 : 0;
            if (gap >= 550) value += 50;
            if (continuation.get(i)) value -= 120;
            if (endings.get(i)) {
                value += questions.get(i) ? 90 : formal.get(i) ? 75 : 45;
                if (questions.get(i) || formal.get(i)) value += 35;
                if ("よね".indexOf(last) >= 0) value += 15;
            } else if (JapaneseGrammarRules.PARTICLES.indexOf(last) >= 0) value -= 65;
            else if (!wordEnds.get(i) && gap == 0) value -= 15;
            if (starts.get(i)) value += 65;
            if (clauses.get(i) || "、，,".indexOf(last) >= 0) value += pages ? 80 : -35;
            if (gap >= 1200) value = Math.max(150, value);
            scores[i] = pages ? Math.min(95, value) : value;
        }
        return SentenceBoundaryOptimizer.solve(scores, width, times, live ? 8000 : 12000, pages);
    }
}
