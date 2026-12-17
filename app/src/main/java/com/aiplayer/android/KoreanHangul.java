package com.aiplayer.android;

final class KoreanHangul {
    static boolean syllable(int cp) {
        return cp >= 0xAC00 && cp <= 0xD7A3;
    }

    // Unicode Hangul syllables have 28 possible final consonant slots, including none.
    static int finalIndex(int cp) {
        return syllable(cp) ? (cp - 0xAC00) % 28 : -1;
    }

    static boolean formalStem(int cp) {
        return finalIndex(cp) == 17; // ㅂ, as in 갑니다, 합니다, 먹습니다
    }

    private KoreanHangul() {}
}
