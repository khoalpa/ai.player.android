package com.aiplayer.android;

import org.junit.Test;
import static org.junit.Assert.*;

public class TelegramPreviewWindowTest {
    private final TelegramPreviewWindow window = new TelegramPreviewWindow();

    @Test public void smallScrollsAccumulateAndFastJumpsScanImmediately() {
        assertFalse(window.shouldScan(0, 0, true));
        assertTrue(window.shouldScan(0, 800, false));
        assertFalse(window.shouldScan(100, 800, false));
        assertFalse(window.shouldScan(199, 800, false));
        assertTrue(window.shouldScan(200, 800, false));
        assertTrue(window.shouldScan(5000, 800, false));
        assertTrue(window.shouldScan(0, 800, false));
    }

    @Test public void layoutAndRotationRefreshWithoutScrolling() {
        assertTrue(window.shouldScan(50, 800, true));
        assertTrue(window.shouldScan(50, 800, true));
        assertTrue(window.shouldScan(50, 400, false));
    }

    @Test public void reversingNearBoundaryDoesNotReloadImmediately() {
        window.shouldScan(3000, 1000, true);
        assertTrue(window.shouldLoad(1900, 2000));
        assertTrue(window.shouldLoad(5000, 5200));
        assertFalse(window.shouldLoad(5001, 5200));
        assertFalse(window.shouldEvict(5001, 5200));
        assertTrue(window.shouldEvict(6001, 6200));
        assertTrue(window.shouldEvict(800, 999));
        window.shouldScan(500, 1000, false);
        assertTrue(window.shouldLoad(800, 999));
    }
}
