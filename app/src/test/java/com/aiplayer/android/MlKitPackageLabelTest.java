package com.aiplayer.android;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class MlKitPackageLabelTest {
    @Test public void externalDownloadWithoutCountersIsVisible() {
        assertEquals("Loading", MlKitPackageLabel.progress("Loading", 0, -1, Long::toString));
    }

    @Test public void partialCountersNeverShowInvalidTotals() {
        assertEquals("Loading · 10", MlKitPackageLabel.progress("Loading", 10, -1, Long::toString));
        assertEquals("Loading · 20", MlKitPackageLabel.progress("Loading", 0, 20, Long::toString));
        assertEquals("Loading · 25", MlKitPackageLabel.progress("Loading", 25, 20, Long::toString));
        assertEquals("Loading · 10 / 20", MlKitPackageLabel.progress("Loading", 10, 20, Long::toString));
    }

    @Test public void oldInstallHasNoInventedSize() {
        assertEquals("Ready · ?", MlKitPackageLabel.installed("Ready", -1, "?", Long::toString));
        assertEquals("Ready · 50", MlKitPackageLabel.installed("Ready", 50, "?", Long::toString));
    }

    @Test public void translationSizeIsAlwaysMarkedAsAnEstimate() {
        assertEquals(" · ≈ 30000000", MlKitPackageLabel.translationEstimate(Long::toString));
    }
}