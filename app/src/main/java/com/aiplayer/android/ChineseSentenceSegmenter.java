package com.aiplayer.android;

import java.util.BitSet;
import java.util.List;
import java.util.function.IntToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ChineseSentenceSegmenter {
    private static final Pattern CLOSING = Pattern.compile("[。！？!?]+[」』”’]*|\\.(?=\\s)|\\R+");
    private static final Pattern COMPLETE = Pattern.compile("怎么了|怎麼了|怎么回事|怎麼回事|好不好|对不对|對不對|行不行|几点下班|幾點下班|几点|幾點|真的吗|真的嗎|去哪儿|去哪裡|多少钱|多少錢");
    private static final Pattern LINK = Pattern.compile("但是|可是|所以|而且|而是|不如|那么|那麼|然后|然後|不过|不過|因为|因為|如果|虽然|雖然");

    private static BitSet matches(String text, Pattern pattern, boolean end) {
        BitSet set = new BitSet();
        Matcher m = pattern.matcher(text);
        while (m.find()) set.set(end ? m.end() : m.start());
        return set;
    }

    static List<Integer> text(String text, int width, IntToLongFunction time, boolean pages, SlangNormalizer slang) {
        long[] times = null;
        if (time != null && !text.isEmpty()) {
            times = new long[text.length() + 1];
            for (int i = 0; i < text.length(); i++) times[i] = time.applyAsLong(i);
            times[text.length()] = times[text.length() - 1];
        }
        return plan(text, width, times, null, false, pages, slang);
    }

    // gaps[i] is the pause before the token at i, normalized to the current speech rate.
    // Negative values mark the interior of a timed word.
    static List<Integer> plan(String s, int width, long[] times, int[] gaps, boolean live,
                              boolean pages, SlangNormalizer slang) {
        ChinesePhraseProtector protectedText = new ChinesePhraseProtector(s, slang);
        BitSet paired = ChineseGrammarRules.paired(s);
        BitSet terminal = matches(s, CLOSING, true);
        BitSet reply = matches(s, ChineseDialogueDetector.REPLY, false);
        BitSet question = matches(s, ChineseDialogueDetector.NEW_QUESTION, false);
        BitSet complete = matches(s, COMPLETE, true);
        BitSet next = matches(s, ChineseDialogueDetector.NEXT, false);
        BitSet connectors = matches(s, LINK, false);
        int[] scores = new int[s.length() + 1];
        for (int i = 1; i < s.length(); i++) {
            if (protectedText.blocked(i) || (gaps != null && gaps[i] < 0)) {
                scores[i] = Integer.MIN_VALUE;
                continue;
            }
            if (terminal.get(i)) {
                scores[i] = 150;
                continue;
            }
            char left = s.charAt(i - 1);
            char right = s.charAt(i);
            int gap = gaps == null ? 0 : gaps[i];
            int score = gap >= 1000 ? 110 : gap >= 650 ? 80 : gap >= 400 ? 45 : gap >= 250 ? 20 : 0;
            if (gap >= 500) score += 55;
            if (connectors.get(i) || "，；、,".indexOf(left) >= 0) score += 35;
            if (ChineseGrammarRules.PARTICLES.indexOf(left) >= 0) score += 40;
            if (next.get(i)) score += 35;
            if (reply.get(i)) {
                score += 65;
                if (i >= 4 && "饭飯了吧啊呀呢啦".indexOf(left) >= 0) score += 45;
            }
            if (complete.get(i)) {
                score += 70;
                if ("我他她".indexOf(right) >= 0) score += 45;
            }
            if ((left == '吗' || left == '嗎') && "呢啊呀".indexOf(right) < 0) score += 90;
            if (question.get(i) && i >= 3 && "问問道说說看".indexOf(left) < 0) score += 110;
            if (left == '了' && (next.get(i) || reply.get(i)) && !complete.get(i)) score += 25;
            if (paired.get(i) && gap < 1000) score -= 80;
            if (ChineseGrammarRules.INCOMPLETE.indexOf(left) >= 0 && gap < 1000) score -= 60;
            if ("的得地着著过過了".indexOf(right) >= 0) score -= 50;
            if (gap >= 1000) score = Math.max(score, 150);
            if (pages) score = Math.min(95, score);
            scores[i] = score;
        }
        return SentenceBoundaryOptimizer.solve(scores, width, times, live ? 8000 : 10000, pages);
    }
}
