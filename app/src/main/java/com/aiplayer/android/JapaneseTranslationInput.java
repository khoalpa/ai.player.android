package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class JapaneseTranslationInput {
    private static final Pattern SPACING = Pattern.compile(
            "(?<=[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}ー])[\\p{Zs}\\t]+(?=[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}ー、。！？])");

    static List<String> sentences(String raw, SlangPack pack) {
        String text = SPACING.matcher(raw).replaceAll("").trim();
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int end : JapaneseSentenceSegmenter.text(text, 60, null, false, pack == null ? null : pack.normalizer)) {
            String part = text.substring(start, end).trim();
            boolean paragraph = start > 0 && (text.charAt(start - 1) == '\n' || text.charAt(start - 1) == '\r');
            start = end;
            if (part.isEmpty()) continue;
            String value = JapanesePunctuationRestorer.restore(part);
            // Only group linked statements in the same translation request. Cue IDs stay independent.
            int last = result.size() - 1;
            if (!paragraph && last >= 0 && result.get(last).endsWith("。") && value.endsWith("。")
                    && result.get(last).length() + value.length() <= 90
                    && JapaneseDialogueDetector.FOLLOW_UP.matcher(part).matches()) {
                result.set(last, result.get(last) + value);
            } else result.add(value);
        }
        return result;
    }
}
