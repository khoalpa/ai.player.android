package com.aiplayer.android;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.IntToLongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class EnglishSentenceSegmenter {
    private static final Pattern TOKEN = Pattern.compile("\\S+");
    private static final Pattern EDGE = Pattern.compile("^[^\\p{L}\\p{N}]+|[^\\p{L}\\p{N}]+$");
    private static final Pattern END = Pattern.compile("[.!?][\"'”’)]*$");
    private static final Pattern CONTRACTION = Pattern.compile("(?:i|we|you|he|she|they|it)'(?:m|ve|ll|d|re|s)");
    private static final Pattern DEPENDENT = Pattern.compile("^(?:if|unless|although|even though|because|while|as soon as|as long as|whether|the more)\\b");
    private static final Pattern SHORT_NEGATIVE = Pattern.compile("(?:^|\\s)(?:no|nope|not really)\\s+why$");
    private static final Pattern NOT_VERB = Pattern.compile("yes|thanks|that|no|really|then");

    static List<Integer> text(String raw, int width, IntToLongFunction clock, boolean pages, SlangNormalizer slang) {
        return plan(raw, width, null, null, false, pages, slang, clock);
    }

    static List<Integer> plan(String raw, int width, long[] times, int[] gaps, boolean live,
                              boolean pages, SlangNormalizer slang, IntToLongFunction clock) {
        List<Integer> starts = new ArrayList<>(), ends = new ArrayList<>();
        List<String> tokens = new ArrayList<>();
        String text = raw.replace('’', '\'');
        Matcher m = TOKEN.matcher(text);
        while (m.find()) {
            starts.add(m.start());
            ends.add(m.end());
            tokens.add(EDGE.matcher(m.group()).replaceAll("").toLowerCase(Locale.ROOT));
        }
        int n = tokens.size();
        if (n == 0) return raw.isEmpty() ? List.of() : List.of(raw.length());
        String[] words = tokens.toArray(new String[0]);
        EnglishPhraseProtector protectedText = new EnglishPhraseProtector(text, slang);
        int[] scores = new int[raw.length() + 1];
        int[] counts = new int[scores.length];
        Arrays.fill(scores, Integer.MIN_VALUE);
        scores[0] = scores[raw.length()] = 0;
        counts[raw.length()] = n;
        if (clock != null) {
            times = new long[scores.length];
            times[0] = clock.applyAsLong(starts.get(0));
            times[raw.length()] = clock.applyAsLong(raw.length()-1);
        }
        int section = 0, bound = 0;
        for (int i = 0; i + 1 < n; i++) {
            int cut = ends.get(i), next = starts.get(i + 1);
            if (gaps != null && gaps[cut] < 0) continue;
            counts[cut] = i + 1;
            if (clock != null) times[cut] = clock.applyAsLong(next);
            String token = text.substring(starts.get(i), cut);
            String right = text.substring(next, Math.min(next + 80, text.length())).toLowerCase(Locale.ROOT);
            String left = text.substring(Math.max(starts.get(section), cut - 120), cut).toLowerCase(Locale.ROOT);
            boolean paragraph = text.substring(cut, next).contains("\n");
            if (paragraph || END.matcher(token).find() && !EnglishAbbreviations.joins(token, right)
                    && !protectedText.blocked(cut)) {
                scores[cut] = 150;
                section = i + 1;
                bound = i;
                continue;
            }
            bound = Math.max(bound, EnglishPhrasalVerbs.last(words, i));
            if (i < bound || protectedText.blocked(cut) || EnglishAbbreviations.joins(token, right)) continue;
            String prev = words[i], following = words[i + 1];
            int gap = gaps == null ? 0 : gaps[cut];
            int value = gap >= 750 ? 85 : gap >= 500 ? 50 : gap >= 300 ? 25 : 0;
            if (gap >= 550) value += 50;
            boolean starter = EnglishDialogueDetector.START.matcher(right).find();
            boolean question = EnglishQuestionDetector.beginsTurn(right);
            boolean reply = EnglishDialogueDetector.RESPONSE.matcher(right).find();
            boolean answering = (reply || starter) && EnglishQuestionDetector.DIRECT.matcher(left).find()
                    && i - section >= 2;
            boolean shortAnswer = left.endsWith("not really") || left.equals("no") || left.equals("yes");
            boolean subject = CONTRACTION.matcher(following).matches()
                    || EnglishGrammarRules.SUBJECT.matcher(following).matches() && i + 2 < n
                    && !NOT_VERB.matcher(words[i+2]).matches()
                    && EnglishGrammarRules.predicate(words[i + 2]);
            boolean indirect = !answering && EnglishQuestionDetector.INDIRECT.matcher(left).find();
            boolean linked = EnglishGrammarRules.LINK.matcher(prev).matches()
                    || EnglishGrammarRules.LINK.matcher(following).matches() && !question;
            boolean tag = EnglishQuestionDetector.TAG.matcher(right).matches() && !EnglishQuestionDetector.DIRECT.matcher(left).find();
            if (tag || EnglishGrammarRules.NEGATIVE.matcher(prev).matches()) continue;
            if (token.endsWith(",") || token.endsWith(";") || token.endsWith(":")) value += pages ? 75 : 25;
            if (question && left.equals("why") && section > 0
                    && SHORT_NEGATIVE.matcher(text.substring(Math.max(0, cut-20),cut).toLowerCase(Locale.ROOT)).find())
                value += 140;
            else if (answering) value += 145;
            else if (starter && !indirect) value += 135;
            else if (!indirect && !linked && !DEPENDENT.matcher(left).find()) {
                if (question && i-section >= 2) value += 125;
                else if (subject && i-section >= 2 && !shortAnswer
                        && !EnglishQuestionDetector.TAG.matcher(right.substring(following.length()).trim()).matches()
                        && !EnglishQuestionDetector.DIRECT.matcher(left).find()) value += 110;
                else if (reply && i-section >= 2) value += 55;
            }
            if (!starter && !answering && !shortAnswer && !EnglishDialogueDetector.FRAGMENT.matcher(left).matches()) {
                if (EnglishGrammarRules.INCOMPLETE.matcher(prev).matches()) value -= 70;
                if (EnglishGrammarRules.AUX.matcher(prev).matches()) value -= 80;
                if (linked || indirect) value -= 80;
            }
            if (gap >= 1200 && !linked && !indirect) value = Math.max(value,150);
            scores[cut] = pages ? Math.min(value,95) : value;
            if (!pages && value >= 100) section = i+1;
        }
        return SentenceBoundaryOptimizer.solve(scores,width,times,live ? 8000 : 15000,pages,counts,live ? 25 : 35);
    }
}
