package com.aiplayer.android;

import java.util.regex.Matcher;

final class ChinesePunctuationRestorer {
    static String restore(String raw) {
        String s = raw.trim();
        if (s.isEmpty() || s.codePoints().noneMatch(cp -> Character.UnicodeScript.of(cp)
                == Character.UnicodeScript.HAN)) return raw;
        StringBuilder out = new StringBuilder();
        ChinesePhraseProtector protectedText = new ChinesePhraseProtector(s, null);
        Matcher m = ChineseGrammarRules.CONNECTOR.matcher(s);
        int start = 0;
        while (m.find()) {
            if (!protectedText.blocked(m.start()) && m.start() - start >= 3 && s.length() - m.end() >= 2
                    && Character.UnicodeScript.of(s.codePointBefore(m.start())) == Character.UnicodeScript.HAN) {
                out.append(s, start, m.start()).append('，');
                start = m.start();
            }
        }
        out.append(s, start, s.length());
        if ("。！？!?.,，；：…」』”".indexOf(s.charAt(s.length() - 1)) >= 0) return out.toString();
        if (ChineseDialogueDetector.question(s)) {
            if (s.length() > 2 && (s.startsWith("有啊") || s.startsWith("好啊") || s.startsWith("对啊"))
                    && "，, ".indexOf(s.charAt(2)) < 0) out.insert(2, '，');
            out.append('？');
        }
        else if (s.endsWith("太好了") || s.endsWith("我的天啊") || s.endsWith("哇")) out.append('！');
        else if (s.length() >= 3 && ChineseGrammarRules.INCOMPLETE.indexOf(s.charAt(s.length() - 1)) < 0
                && Character.UnicodeScript.of(s.codePointBefore(s.length())) == Character.UnicodeScript.HAN)
            out.append('。');
        return out.toString();
    }
}
