package com.aiplayer.android;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class TelegramRecognitionTest {
    @Test public void preferCompatibleTelegramThenTranscriptThenInstalledModel() {
        List<String> installed = List.of("zh-large", "zh");
        assertEquals("zh", TelegramRecognition.resolve("zh", "zh", "zh-large", installed));
        assertEquals("zh", TelegramRecognition.resolve("zh", "", "zh", installed));
        assertEquals("zh-large", TelegramRecognition.resolve("zh", "ja", "ko", installed));
    }

    @Test public void whisperPreferencesNeverTranscribe() {
        assertEquals("zh-large", TelegramRecognition.resolve("zh", "whisper-tiny", "whisper-base",
                List.of("zh-large", "zh")));
        assertEquals("ja-large", TelegramRecognition.resolve("ja", "whisper-base", "zh", List.of()));
    }

    @Test public void doNotDownloadWhenCompatibleSmallModelExists() {
        assertEquals("ja", TelegramRecognition.resolve("ja", "ja-large", "", List.of("ja")));
    }

    @Test public void noGuessForUnknownOrUnsupportedLanguage() {
        assertNull(VoskModelStore.downloadKey(null));
        assertNull(VoskModelStore.downloadKey("auto"));
        assertNull(VoskModelStore.downloadKey("fr"));
        assertNull(TelegramRecognition.resolve("auto", "", "", List.of()));
        assertEquals("added~fr~demo", TelegramRecognition.resolve("fr", "", "", List.of("added~fr~demo")));
    }

    @Test public void preferLargeOnlyWhereCatalogHasOne() {
        for (String language : List.of("vi", "zh", "ja", "en"))
            assertEquals(language + "-large", VoskModelStore.downloadKey(language));
        assertEquals("ko", VoskModelStore.downloadKey("ko"));
    }
}
