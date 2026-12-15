package com.aiplayer.android;

import org.junit.Test;

import static org.junit.Assert.*;

public class AppSettingsDefaultsTest {
    @Test public void freshSettingsUseChineseSpeechAndVietnameseCaptions() {
        AppSettings settings = new AppSettings();
        assertEquals(2, settings.colorMode);
        assertEquals(0, settings.fontSize);
        assertEquals("zh", settings.sourceLanguage);
        assertEquals("vi", settings.targetLanguage);
        assertEquals(12, settings.subtitleSize);
        assertEquals(AppSettings.SubtitleColor.YELLOW, settings.subtitleColor);
        assertTrue(settings.automaticCaptionBuffer);
        assertEquals(20, CaptionBufferReadiness.prebufferSeconds(settings.captionPrebufferSeconds));
        assertFalse(settings.conserveStreamingMemory);
    }
}
