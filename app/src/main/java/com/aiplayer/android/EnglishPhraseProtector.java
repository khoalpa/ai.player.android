package com.aiplayer.android;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class EnglishPhraseProtector {
    private static final Pattern ENTITY = Pattern.compile(
            "(?i)\\b(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[.]?\\s+\\d{1,2}(?:,?\\s+\\d{4})?\\b"
            + "|(?:[$€£]\\s*)?\\d[\\d,.]*(?::\\d\\d)?\\s*(?:a\\.m\\.|p\\.m\\.|km/h|mph|kg|km|gb|mb|cm|%)(?![a-z])"
            + "|\\b(?:iphone\\s+\\d+(?:\\s+pro(?:\\s+max)?)?|new york(?: city)?|united states|united kingdom)\\b"
            + "|\\b(?:[a-z]\\.\\s+){1,4}[a-z]{2,}\\b");
    private final BitSet blocked = new BitSet();

    EnglishPhraseProtector(String text, SlangNormalizer slang) {
        protect(ENTITY.matcher(text));
        protect(EnglishGrammarRules.FIXED.matcher(text));
        if (slang != null) slang.protectForms(text, blocked);
    }

    private void protect(Matcher m) {
        while (m.find()) blocked.set(m.start() + 1, m.end());
    }

    boolean blocked(int cut) { return blocked.get(cut); }
}
