package com.aiplayer.android;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class TelegramProfileLabelTest {
    @Test public void fallsBackToHandleOrDefault() {
        assertEquals("A", TelegramProfileLabel.initial("  ", "alice"));
        assertEquals("T", TelegramProfileLabel.initial("", ""));
    }

    @Test public void keepsSupplementaryCodePoint() {
        assertEquals("🎵", TelegramProfileLabel.initial("  🎵 Music", "music"));
    }
}