package com.aiplayer.android;

import org.junit.Test;

import static org.junit.Assert.*;

public class TelegramTranslationTest {
    @Test public void onlyOnnxCanReuseSessionAfterCancellation() {
        assertTrue(TelegramPostTranslation.releaseOnCancel(true));
        assertFalse(TelegramPostTranslation.releaseOnCancel(false));
    }

    @Test public void fallbackIsCachedUnderExplicitMlKitSelectionOnly() {
        String fallback = TelegramPostTranslation.resultModel("m2m100", true);
        assertEquals(ModelPreferences.ML, fallback);
        assertEquals("m2m100", TelegramPostTranslation.resultModel("m2m100", false));
        assertNotEquals(TelegramPostTranslation.key("m2m100", "post", "zh", "vi"),
                TelegramPostTranslation.key(fallback, "post", "zh", "vi"));
    }

    @Test public void pendingPostCannotMakeLoadingModelReady() {
        assertEquals(TelegramModelState.LOADING, TelegramModelState.resolve(true, false, true, false, true, false, true));
        assertEquals(TelegramModelState.READY, TelegramModelState.resolve(true, false, true, false, true, true, false));
        assertEquals(TelegramModelState.TRANSLATING, TelegramModelState.resolve(true, false, true, false, true, true, true));
    }

    @Test public void distinguishDownloadFailureAndRelease() {
        assertEquals(TelegramModelState.INSTALLING, TelegramModelState.resolve(true, true, false, false, false, false, false));
        assertEquals(TelegramModelState.MISSING, TelegramModelState.resolve(true, false, false, false, false, false, false));
        assertEquals(TelegramModelState.FAILED, TelegramModelState.resolve(true, false, true, true, false, false, false));
        assertEquals(TelegramModelState.UNLOADED, TelegramModelState.resolve(true, false, true, false, false, false, false));
    }

    @Test public void ignoreMetadataButKeepCaptions() {
        assertFalse(TelegramPostTranslation.hasText("https://t.me/news #tag @news 😀 123"));
        assertTrue(TelegramPostTranslation.hasText("今日のニュース https://t.me/news"));
    }

    @Test public void doNotTranslateCodeEmailsOrFileIdentifiers() {
        assertFalse(TelegramPostTranslation.hasText("`idk thx`"));
        assertFalse(TelegramPostTranslation.hasText("```java\nidk thx\n```"));
        assertFalse(TelegramPostTranslation.hasText("idk@example.com src/idk idk.java"));
        assertTrue(TelegramPostTranslation.hasText("idk `thx`"));
    }

    @Test public void dictionaryRevisionParticipatesInTranslationKeys() {
        assertNotEquals(TelegramPostTranslation.key("m2m:slang-v1:en:old", "post", "en", "vi"),
                TelegramPostTranslation.key("m2m:slang-v1:en:new", "post", "en", "vi"));
    }

    @Test public void isolateModelLanguageAndPost() {
        String key = TelegramPostTranslation.key("small", "post", "ja", "vi");
        assertNotEquals(key, TelegramPostTranslation.key("large", "post", "ja", "vi"));
        assertNotEquals(key, TelegramPostTranslation.key("small", "post", "ja", "en"));
        assertNotEquals(key, TelegramPostTranslation.key("small", "post", "en", "vi"));
        assertNotEquals(key, TelegramPostTranslation.key("small", "other", "ja", "vi"));
    }

    @Test public void combineOnlySimpleLinesAndRestoreFormatting() {
        assertTrue(TelegramTranslationText.pair("One.", "\r\n", "Two!"));
        assertEquals("Uno.\r\nDos!", TelegramTranslationText.restorePair("Uno. Dos!", "\r\n"));
        assertEquals("A\u3002\nB\uff01", TelegramTranslationText.restorePair("A\u3002B\uff01", "\n"));
        assertNull(TelegramTranslationText.restorePair("Merged.", "\n"));
        assertNull(TelegramTranslationText.restorePair("A. B. C.", "\n"));
        assertFalse(TelegramTranslationText.pair("One.", "\n\n", "Two!"));
        assertFalse(TelegramTranslationText.pair("One.", " @news ", "Two!"));
        assertFalse(TelegramTranslationText.pair("One", "\n", "Two!"));
    }

    @Test public void preferSentenceBoundary() {
        String sentence = "This is the first sentence.";
        assertEquals(sentence.length(), TelegramTranslationText.boundary(sentence + " This is the second one.", 0));
    }

    @Test public void doNotBreakSurrogatePair() {
        String text = "a".repeat(15) + "😀" + "b".repeat(15);
        assertEquals(15, TelegramTranslationText.boundary(text, 0));
    }

    @Test public void stopRetryingTinyOrRepeatedFailures() {
        assertEquals(-1, TelegramTranslationText.boundary("short", 0));
        assertEquals(-1, TelegramTranslationText.boundary("long ".repeat(20), 2));
    }

    @Test public void preserveExistingModelSpecificCacheKeys() {
        assertEquals("m2m100:translation:vi:ja:https://t.me/news/1",
                TelegramPostTranslation.key("m2m100", "https://t.me/news/1", "ja", "vi"));
    }

    @Test public void completedInstallCanUnsubscribeDuringNotification() {
        OfflineModels.M2mInstall install = new OfflineModels.M2mInstall();
        int[] calls = new int[2];
        install.observers.add(new Runnable() {
            @Override public void run() {
                calls[0]++;
                install.observers.remove(this);
            }
        });
        install.observers.add(() -> calls[1]++);
        install.publish();
        install.publish();
        assertArrayEquals(new int[]{1, 2}, calls);
    }

    @Test public void classifyAllocationErrors() {
        assertTrue(TelegramTranslationText.memoryError(new RuntimeException(new OutOfMemoryError())));
        assertTrue(TelegramTranslationText.memoryError(new Exception("Failed to allocate memory")));
        assertFalse(TelegramTranslationText.memoryError(new Exception("Incomplete translation")));
        assertFalse(TelegramTranslationText.memoryError(null));
    }
}
