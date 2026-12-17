package com.aiplayer.android;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class KoreanPhraseProtector {
    private static final Pattern NEGATIVE = Pattern.compile("(?<![가-힣])(?:안|못)[ \\t]+(?=[가-힣])");
    private static final Pattern PHRASE = Pattern.compile(
            "서울특별시|부산광역시|강남역|[김이박최정강조윤장임][가-힣]{2}(?:선생님|사장님|씨|님)|김민수|박지민|이서연"
            + "|선생님|사장님|오빠|언니|형님|누나|잘부탁드립니다|수고하셨습니다|감사합니다|안녕하세요|죄송합니다"
            + "|스마트폰|컴퓨터|진짜|대박|어쩔|ㅋㅋ+|ㅠㅠ+|[A-Za-z][A-Za-z0-9_+-]*+(?:모델|영상)?"
            + "|(?:오전|오후)?(?:(?:[0-9][0-9,]*|[일이삼사오육칠팔구십백천만억한두세네다섯여섯]+)(?:시간|년|월|일|시|분|초|원|명|개|살|번))++반?");
    private final BitSet blocked = new BitSet();
    private final ProtectedTextRanges common;

    KoreanPhraseProtector(String raw, KoreanSpacingNormalizer view, SlangNormalizer slang) {
        common = new ProtectedTextRanges(raw);
        if (slang != null) slang.protectForms(raw, blocked);
        Matcher negative = NEGATIVE.matcher(raw);
        while (negative.find()) blocked.set(negative.start() + 1, negative.end() + 1);
        protect(view, PHRASE);
        protect(view, KoreanGrammarRules.FIXED);
        protect(view, KoreanGrammarRules.CLAUSE);
        for (int i = 1; i < raw.length(); i++) {
            int cp = raw.codePointAt(i);
            if (Character.isLowSurrogate(raw.charAt(i)) || Character.getType(cp) == Character.NON_SPACING_MARK
                    || ".,!?。！？…’”)]".indexOf(cp) >= 0 || cp == 0x200d || raw.charAt(i - 1) == 0x200d)
                blocked.set(i);
        }
    }

    private void protect(KoreanSpacingNormalizer view, Pattern pattern) {
        Matcher m = pattern.matcher(view.compact);
        while (m.find()) block(view, m.start(), m.end());
    }

    void block(KoreanSpacingNormalizer view, int start, int end) {
        blocked.set(view.original[start] + 1, view.original[end]);
    }

    boolean blocked(int offset) {
        return blocked.get(offset) || common.contains(offset);
    }
}
