package com.aiplayer.android;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class JapanesePhraseProtector {
    private static final Pattern PHRASES = Pattern.compile(
            "お疲れ様です|よろしくお願いします|ありがとうございます|申し訳ありません|一石二鳥|仕方がない|マジで|やばい|ウケる"
            + "|東京都|新宿駅|大阪府|[\\p{IsHan}]{1,4}(?:さん|様|先生|先輩|ちゃん|くん|君)"
            + "|[A-Za-z][A-Za-z0-9_+-]*(?:モデル|動画)?|[\\p{IsKatakana}ー]+"
            + "|(?:午前|午後)?(?:[0-9０-９〇零一二三四五六七八九十百千万億,]+(?:年間?|月|日|時間?|分|秒|円|人|つ|本|歳|個|%|％))++半?");
    private final ProtectedTextRanges common;
    private final BitSet blocked = new BitSet();

    JapanesePhraseProtector(String text, SlangNormalizer slang) {
        common = new ProtectedTextRanges(text);
        // A finalized Vosk batch can stop mid-suffix, before the final た arrives.
        if (text.endsWith("ませんでし") || text.endsWith("ませんで")) {
            blocked.set(text.lastIndexOf("ません") + 3, text.length());
        }
        protect(text, PHRASES);
        protect(text, JapaneseGrammarRules.FIXED);
        protect(text, JapaneseVerbEndings.ENDINGS);
        if (slang != null) slang.protectForms(text, blocked);
        for (int i = 1; i < text.length(); i++) {
            int cp = text.codePointAt(i);
            if (Character.isLowSurrogate(text.charAt(i)) || Character.getType(cp) == Character.NON_SPACING_MARK
                    || "、。！？!?.,」』”）ゃゅょぁぃぅぇぉっー".indexOf(cp) >= 0
                    || "「『（".indexOf(text.charAt(i - 1)) >= 0 || cp == 0x200d || text.charAt(i - 1) == 0x200d)
                blocked.set(i);
        }
    }

    private void protect(String text, Pattern pattern) {
        Matcher m = pattern.matcher(text);
        while (m.find()) blocked.set(m.start() + 1, m.end());
    }

    boolean blocked(int i) {
        return blocked.get(i) || common.contains(i);
    }
}
