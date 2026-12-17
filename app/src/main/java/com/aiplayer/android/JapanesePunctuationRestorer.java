package com.aiplayer.android;

import java.util.regex.Matcher;

final class JapanesePunctuationRestorer {
    static String restore(String raw) {
        String text = raw.trim();
        if (text.isEmpty()) return raw;
        JapanesePhraseProtector protectedText = new JapanesePhraseProtector(text, null);
        StringBuilder out = new StringBuilder();
        Matcher lead = JapaneseDialogueDetector.LEAD.matcher(text);
        int start = 0;
        if (lead.find() && !protectedText.blocked(lead.end())) {
            start = lead.end();
            out.append(text, 0, start).append('、');
        }
        Matcher clause = JapaneseGrammarRules.CLAUSE.matcher(text);
        while (clause.find()) {
            int end = clause.end();
            if (end - start < 4 || text.length() - end < 3 || protectedText.blocked(end)
                    || JapaneseGrammarRules.PUNCTUATION.indexOf(text.charAt(end)) >= 0) continue;
            out.append(text, start, end).append('、');
            start = end;
        }
        out.append(text, start, text.length());
        if (JapaneseVerbEndings.QUESTION.matcher(text).find()) out.append('？');
        else if (JapaneseDialogueDetector.EXCLAMATION.matcher(text).find()) out.append('！');
        else if (JapaneseVerbEndings.FINISHED.matcher(text).find()) out.append('。');
        return out.toString();
    }
}
