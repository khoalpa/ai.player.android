package com.aiplayer.android;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.function.IntToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class KoreanSentenceSegmenter {
    private static final Pattern TERMINAL = Pattern.compile("[.!?。！？…]+[’”\"')\\]]*|\\R+");

    static List<Integer> text(String raw, int width, IntToLongFunction time, boolean pages, SlangNormalizer slang) {
        long[] times = null;
        if (time != null && !raw.isEmpty()) {
            times = new long[raw.length() + 1];
            for (int i = 0; i < raw.length(); i++) {
                if (!Character.isWhitespace(raw.charAt(i))) times[i] = time.applyAsLong(i);
            }
            for (int i = raw.length() - 1; i >= 0; i--) {
                if (Character.isWhitespace(raw.charAt(i))) {
                    times[i] = i + 1 < raw.length() ? times[i + 1] : time.applyAsLong(i);
                }
            }
            times[raw.length()] = times[raw.length() - 1];
        }
        return plan(raw, width, times, null, false, pages, slang);
    }

    private static BitSet matches(String s, Pattern pattern, boolean end) {
        BitSet bits = new BitSet();
        Matcher m = pattern.matcher(s);
        while (m.find()) bits.set(end ? m.end() : m.start());
        return bits;
    }

    static List<Integer> plan(String raw, int width, long[] times, int[] gaps, boolean live,
                              boolean pages, SlangNormalizer slang) {
        KoreanSpacingNormalizer view = new KoreanSpacingNormalizer(raw);
        String s = view.compact;
        KoreanPhraseProtector protectedText = new KoreanPhraseProtector(raw, view, slang);
        BitSet terminal = matches(s, TERMINAL, true);
        BitSet start = matches(s, KoreanDialogueDetector.START, false);
        BitSet clauses = matches(s, KoreanGrammarRules.CLAUSE, true);
        BitSet continues = matches(s, KoreanGrammarRules.CONTINUES, false);
        int[] endings = new int[s.length() + 1];
        Matcher verb = KoreanVerbEndings.END.matcher(s);
        while (verb.find()) {
            int strength = KoreanVerbEndings.strength(verb.group());
            if (strength == 0) continue;
            endings[verb.end()] = strength;
            protectedText.block(view, verb.start(), verb.end());
        }
        int[] scores = new int[raw.length() + 1];
        Arrays.fill(scores, Integer.MIN_VALUE);
        scores[0] = scores[raw.length()] = 0;
        int previousEnding = 0;
        for (int i = 1; i < s.length(); i++) {
            int cut = view.original[i];
            if (protectedText.blocked(cut) || gaps != null && gaps[cut] < 0) continue;
            boolean space = view.original[i + 1] > cut + 1;
            int gap = gaps == null ? 0 : gaps[cut];
            char last = s.charAt(i - 1);
            if (terminal.get(i) && (last != '.' || space || KoreanHangul.syllable(s.charAt(i)))) {
                scores[cut] = 150;
                previousEnding = 0;
                continue;
            }
            int score = gap >= 750 ? 85 : gap >= 500 ? 50 : gap >= 300 ? 25 : 0;
            if (gap >= 550) score += 50;
            int strength = endings[i];
            if (strength > 0) {
                score += strength;
                if (space || strength >= 80) score += 35;
                if (previousEnding > 0 && (strength == 45) != (previousEnding == 45)) score += 30;
                previousEnding = strength;
            } else if (KoreanGrammarRules.PARTICLES.indexOf(last) >= 0) score -= 65;
            if (start.get(i)) score += 65;
            if (continues.get(i)) score -= 120;
            if (clauses.get(i)) score += pages ? 60 : -80;
            if (last == ',') score += 40;
            if (!space && strength == 0 && gap == 0) score -= 55;
            if (i < 3 && strength == 0 && gap < 750) score -= 35;
            if (gap >= 1200) score = Math.max(score, 150);
            scores[cut] = pages ? Math.min(95, score) : score;
        }
        return SentenceBoundaryOptimizer.solve(scores, width, times, live ? 8000 : 12000, pages);
    }
}
