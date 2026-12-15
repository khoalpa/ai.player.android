package com.aiplayer.android;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static com.aiplayer.android.WhisperModel.*;
import static org.junit.Assert.*;

public class WhisperModelTest {
    @Test public void automaticPrefersBaseWhenAvailable() {
        assertSame(BASE, resolve("", true, true));
        assertSame(TINY, resolve("", false, true));
        assertSame(BASE, resolve("", true, false));
        assertNull(resolve("", false, false));
    }

    @Test public void manualChoiceSurvivesUnlessMissing() {
        assertSame(TINY, resolve(TINY.id, true, true));
        assertSame(BASE, resolve(TINY.id, true, false));
        assertSame(TINY, resolve(BASE.id, false, true));
    }

    @Test public void uncertainTinyRetriesWithBaseInOrder() {
        List<WhisperModel> calls = new ArrayList<>();
        assertEquals("ja", TINY.detect(true, model -> {
            calls.add(model);
            return model == BASE ? "ja" : null;
        }));
        assertEquals(List.of(TINY, BASE), calls);
    }

    @Test public void skipsUnnecessaryOrUnavailableFallback() {
        assertEquals("vi", TINY.detect(true, model -> model == TINY ? "vi" : "en"));
        assertNull(TINY.detect(false, model -> model == TINY ? null : "en"));
        assertNull(BASE.detect(true, model -> model == BASE ? null : "en"));
    }

    @Test public void packagesAreDistinctAndRoutedToRecognition() {
        for (WhisperModel model : values()) {
            assertSame(model, from(model.id));
            assertSame(ModelTab.RECOGNITION, ModelTab.forDownload(model.id));
            assertTrue(model.sha256.matches("[a-f0-9]{64}"));
        }
        assertNotEquals(BASE.sha256, TINY.sha256);
        assertEquals("ggml-base.bin", BASE.filename);
        assertEquals("ggml-tiny.bin", TINY.filename);
        assertNull(from(null));
    }

    @Test public void cacheSeparatesReplacedVideosAtSameUri() {
        String first = SpeechLanguage.key(null, 1, BASE, "video\n100\n200");
        assertEquals(first, SpeechLanguage.key(null, 1, BASE, "video\n100\n200"));
        assertNotEquals(first, SpeechLanguage.key(null, 1, BASE, "video\n101\n200"));
        assertNotEquals(first, SpeechLanguage.key(null, 1, BASE, "video\n100\n201"));
        assertNotEquals(first, SpeechLanguage.key(null, 1, BASE));
    }

    @Test public void cacheSeparatesTracksAndModels() {
        String key = SpeechLanguage.key(null, 1, BASE);
        assertNotEquals(key, SpeechLanguage.key(null, 2, BASE));
        assertNotEquals(key, SpeechLanguage.key(null, 1, TINY));
        assertNotEquals(SpeechLanguage.key(null, 1, TINY), SpeechLanguage.key(null, 1, null));
    }
}
