package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;

final class KoreanTranslationInput {

    static List<String> sentences(String text, SlangPack pack) {
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int end : KoreanSentenceSegmenter.text(text, 75, null, false, pack == null ? null : pack.normalizer)) {
            String part = text.substring(start, end).trim();
            boolean paragraph = start > 0 && (text.charAt(start - 1) == '\n' || text.charAt(start - 1) == '\r');
            start = end;
            if (part.isEmpty()) continue;
            String value = KoreanPunctuationRestorer.restore(part, KoreanDialogueDetector.answerAt(text, end));
            int last = result.size() - 1;
            if (!paragraph && last >= 0 && result.get(last).endsWith(".") && value.endsWith(".")
                    && result.get(last).length() + 1 + value.length() <= 100
                    && KoreanDialogueDetector.FOLLOW.matcher(part).matches()
                    && !KoreanDialogueDetector.SHORT.matcher(result.get(last).substring(0, result.get(last).length()-1)).matches()) {
                result.set(last, result.get(last) + " " + value);
            } else result.add(value);
        }
        return result;
    }

    private KoreanTranslationInput() {}
}
