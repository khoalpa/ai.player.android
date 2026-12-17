package com.aiplayer.android;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ChinesePhraseProtector {
    private static final String NUMBER = "[零〇一二两兩三四五六七八九十百千万萬亿億点點0-9]+";
    private static final Pattern PHRASES = Pattern.compile(
            "(?i:YYDS|[a-z0-9]+(?:[._-][a-z0-9]+)*)|破防了|绝绝子|絕絕子|笑死我了|我也是醉了"
            + "|怎么回事|怎麼回事|真的假的|没办法|沒辦法|我的天啊|太好了|真不错|真不錯"
            + "|莫名其妙|不可思议|不可思議|一言难尽|一言難盡|北京大学|北京大學|上海交通大学|上海交通大學"
            + "|为什么|為什麼|什么时候|什麼時候|怎么样|怎麼樣|要不要|是不是|有没有|有沒有|能不能|好不好|对不对|對不對"
            + "|百分之" + NUMBER + "|" + NUMBER + "年(?:" + NUMBER + "月(?:" + NUMBER + "[日号號])?)?"
            + "|\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}|" + NUMBER
            + "(?:分钟|分鐘|小时|小時|公斤|公里|块钱|塊錢|元|歲|岁|秒|点|點|个|個|月|日|%|％)?");
    private final ProtectedTextRanges common;
    private final BitSet blocked = new BitSet();

    ChinesePhraseProtector(String text, SlangNormalizer slang) {
        common = new ProtectedTextRanges(text);
        Matcher m = PHRASES.matcher(text);
        while (m.find()) blocked.set(m.start() + 1, m.end());
        if (slang != null) slang.protectForms(text, blocked);
        for (int i = 1; i < text.length(); i++) {
            int cp = text.codePointAt(i);
            if (Character.isLowSurrogate(text.charAt(i)) || Character.getType(cp) == Character.NON_SPACING_MARK
                    || cp == 0x200d || text.charAt(i - 1) == 0x200d || "，。？！：；、,.?!」』”）".indexOf(cp) >= 0)
                blocked.set(i);
        }
    }

    boolean blocked(int i) {
        return blocked.get(i) || common.contains(i);
    }
}
