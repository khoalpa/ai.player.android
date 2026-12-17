package com.aiplayer.android;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class KoreanPunctuationRestorer {
    private static final Pattern LEAD = Pattern.compile("^(네|예|응|아니요|그런데|근데|그러면|그래)[ \\t]+(?=[가-힣])");
    private static final Pattern CLAUSE = Pattern.compile("(지만|기 때문에|기때문에|자마자|더라도|으면서)[ \\t]+(?=[가-힣])");
    private static final Pattern EXCLAMATION = Pattern.compile("(?:대박|헐|구나|군요|정말이야)$");

    static String restore(String raw, boolean answerFollows) {
        String text = KoreanSpacingNormalizer.forReading(raw);
        if (text.isEmpty() || text.codePoints().noneMatch(KoreanHangul::syllable)) return raw;
        text = LEAD.matcher(text).replaceFirst("$1, ");
        text = CLAUSE.matcher(text).replaceAll("$1, ");
        String s = new KoreanSpacingNormalizer(text).compact;
        if (s.isEmpty() || !KoreanHangul.syllable(s.charAt(s.length() - 1))) return text;
        if (KoreanDialogueDetector.question(s, answerFollows)) return text + "?";
        if (EXCLAMATION.matcher(s).find()) return text + "!";
        Matcher m = KoreanVerbEndings.END.matcher(s);
        while (m.find()) {
            if (m.end() == s.length() && KoreanVerbEndings.strength(m.group()) > 0) return text + ".";
        }
        return KoreanDialogueDetector.SHORT.matcher(s).matches() ? text + "." : text;
    }

    private KoreanPunctuationRestorer() {}
}
