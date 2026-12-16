package com.aiplayer.android;

import org.junit.Test;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import static org.junit.Assert.*;

public class TranslationFallbackTest {
    @Test public void interruptedTranslationCanResumeWithBackupWhenPrimaryIsMissing() {
        assertTrue(VideoTaskCheckpoint.canResumeTranslation(false, false, true));
        assertFalse(VideoTaskCheckpoint.canResumeTranslation(false, false, false));
        assertTrue(VideoTaskCheckpoint.canResumeTranslation(true, false, false));
        assertFalse(VideoTaskCheckpoint.canResumeTranslation(false, true, true));
    }

    @Test public void retiredDefaultsDoNotIncludeSupportedEngines() {
        assertTrue(LegacyModels.retiredTranslation("translategemma-4b"));
        assertTrue(LegacyModels.retiredTranslation("hy-mt1.5-1.8b"));
        for (String id : java.util.List.of("", "ML Kit", "m2m100", "m2m100-1.2b"))
            assertFalse(LegacyModels.retiredTranslation(id));
        assertFalse(LegacyModels.retiredTranslation(null));
    }

    @Test public void englishDoesNotNeedAPack() {
        assertTrue(TranslationFallback.hasPacks(Set.of("vi"), "en", "vi"));
        assertTrue(TranslationFallback.hasPacks(Set.of("zh"), "zh", "en"));
    }

    @Test public void chineseToVietnameseRequiresBothPacks() {
        assertFalse(TranslationFallback.hasPacks(Set.of("zh"), "zh", "vi"));
        assertFalse(TranslationFallback.hasPacks(Set.of("vi"), "zh", "vi"));
        assertTrue(TranslationFallback.hasPacks(Set.of("zh", "vi"), "zh", "vi"));
    }

    @Test public void blankResultsNeedFallback() {
        assertFalse(TranslationFallback.valid(null));
        assertFalse(TranslationFallback.valid(" \n "));
        assertTrue(TranslationFallback.valid("Xin chào"));
    }

    @Test public void ordinaryFailureDoesNotDisablePrimaryForNextSentence() {
        assertFalse(TranslationFallback.shouldRelease(new IllegalStateException()));
        assertTrue(TranslationFallback.shouldRelease(new TimeoutException()));
        assertTrue(TranslationFallback.shouldRelease(new RuntimeException(new OutOfMemoryError())));
    }

    @Test public void separatePostCache() {
        assertNotEquals(TelegramPostTranslation.key("mlkit", "url", "zh", "vi"),
                TelegramPostTranslation.key("m2m100", "url", "zh", "vi"));
    }
}
