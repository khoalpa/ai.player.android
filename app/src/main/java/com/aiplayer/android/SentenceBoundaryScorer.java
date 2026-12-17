package com.aiplayer.android;

import java.util.regex.Pattern;

final class SentenceBoundaryScorer {
    private static final Pattern END = Pattern.compile("[.!?。！？؟।…][\\p{Pe}\\p{Pf}\"']*$");
    private static final Pattern SOFT = Pattern.compile("[,;:，；：、؛،]$");
    private static final Pattern ZH_QUESTION = Pattern.compile("^(?:你们?|您|他|她)(?:要不要|想不想|是不是|能不能|会不会|有没有)");

    static int score(LanguageSegmentationProfile profile, String left, String right,
                     long gap, int threshold, int length) {
        if (ProtectedTextRanges.title(left)) return Integer.MIN_VALUE;
        if (END.matcher(left).find() || gap >= 1200) return 100;
        int points = gap >= threshold ? 80 : gap >= 400 ? 35 : gap >= 250 ? 15 : 0;
        if (SOFT.matcher(left).find()) points += 25;
        boolean ending = profile.ending.matcher(left).find();
        boolean starter = profile.starter.matcher(right).find();
        if (ending) points += 40;
        if (starter) points += 25;
        if (ending && starter) points += 15;
        if ("zh".equals(profile.locale.getLanguage()) && length >= 8 && ZH_QUESTION.matcher(right).find()) {
            points = Math.max(points, 80);
        }
        if (length < 3 && gap < threshold) points -= 40;
        if (profile.incomplete.matcher(left).find()) points -= 60;
        return points;
    }
}
