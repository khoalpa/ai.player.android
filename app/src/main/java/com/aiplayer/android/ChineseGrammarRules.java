package com.aiplayer.android;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ChineseGrammarRules {
    private static final Pattern PAIRS = Pattern.compile(
            "因为|因為|虽然|雖然|如果|不但|只要|即使|一边|一邊|越|不是|与其|與其|除了|既然");
    static final Pattern CONNECTOR = Pattern.compile("但是|可是|所以|而且|而是|不如|那么|那麼|然后|然後|不过|不過");
    static final String END = "。！？!?";
    static final String PARTICLES = "吗嗎吧呗唄啊呀哇啦呢嘛哦";
    static final String INCOMPLETE = "的得地着著过過和与與把被在很也就还還是有";

    static BitSet paired(String s) {
        BitSet paired = new BitSet();
        Matcher m = PAIRS.matcher(s);
        while (m.find()) {
            String close;
            switch (m.group()) {
                case "因为": case "因為": close = "所以"; break;
                case "虽然": case "雖然": close = "但是"; break;
                case "如果": case "只要": close = "就"; break;
                case "不但": close = "而且"; break;
                case "即使": close = "也"; break;
                case "不是": close = "而是"; break;
                case "与其": case "與其": close = "不如"; break;
                case "除了": close = "以外"; break;
                case "既然": close = "那么"; break;
                default: close = m.group();
            }
            for (int i = m.end(); i < s.length() && i <= m.end() + 36; i++) {
                if (END.indexOf(s.charAt(i)) >= 0) break;
                if (s.startsWith(close, i) || ("那么".equals(close) && s.startsWith("那麼", i))) {
                    paired.set(m.start() + 1, Math.min(s.length(), i + close.length() + 1));
                    break;
                }
            }
        }
        return paired;
    }
}
