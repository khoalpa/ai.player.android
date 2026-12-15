package com.aiplayer.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LanguageUtilsTest {
    @Test
    public void supportsDirectTranslationPairs() {
        assertTrue(M2mModelStore.supportsPair("zh", "vi"));
        assertTrue(M2mModelStore.supportsPair("ja", "vi"));
        assertTrue(M2mModelStore.supportsPair("ko", "vi"));
        assertTrue(M2mModelStore.supportsPair("en", "vi"));
        assertTrue(M2mModelStore.supportsPair("auto", "vi"));
        assertFalse(M2mModelStore.supportsPair("yue", "vi"));
    }
    @Test
    public void normalizeLanguageMapsAliasesAndAuto() {
        assertEquals("auto", LanguageUtils.normalizeLanguage("auto", "en"));
        assertEquals("ja", LanguageUtils.normalizeLanguage("jp", "en"));
        assertEquals("zh", LanguageUtils.normalizeLanguage("cn", "en"));
        assertEquals("vi", LanguageUtils.normalizeLanguage("vn", "en"));
    }

    @Test
    public void normalizeLanguageUsesFallbackForBlankOrUnsupported() {
        assertEquals("vi", LanguageUtils.normalizeLanguage("", "vi"));
        assertEquals("vi", LanguageUtils.normalizeLanguage("not-a-language", "vi"));
    }

    @Test
    public void normalizeLanguageKeepsSupportedTags() {
        assertEquals("en", LanguageUtils.normalizeLanguage("EN", "vi"));
        assertEquals("ja", LanguageUtils.normalizeLanguage("ja", "vi"));
    }

    @Test
    public void recognitionLanguageSupportsLanguagesOutsideTranslationCatalog() {
        assertEquals("yue", LanguageUtils.recognitionLanguage("YUE", "auto"));
        assertEquals("ja", LanguageUtils.recognitionLanguage("jp", "auto"));
        assertEquals("auto", LanguageUtils.recognitionLanguage("und", "auto"));
    }
}
