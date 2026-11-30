package com.aiplayer.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ModelTaskEstimateTest {
    @Test
    public void usesOnlyInferenceSamplesAndUpdatesRemainingWork() {
        ModelTaskEstimate estimate = new ModelTaskEstimate();
        estimate.update(false, "ML Kit", 100, 400, 30_000);
        estimate.update(false, "ML Kit", 0, 300, 0);
        assertNull(estimate.label());

        estimate.update(false, "ML Kit", 100, 200, 30_000);
        assertEquals("Còn ~1 phút", estimate.label());
        estimate.update(false, "ML Kit", 0, 0, 0);
        assertNull(estimate.label());
    }

    @Test
    public void labelsAnalysisAndResetsAfterProcessorOrStageChanges() {
        ModelTaskEstimate estimate = new ModelTaskEstimate();
        estimate.update(true, "GPU", 100, 700, 60_000);
        estimate.update(true, "GPU", 200, 500, 120_000);
        assertEquals("Bước này còn ~5 phút", estimate.label());

        estimate.update(true, "CPU", 0, 500, 0);
        assertNull(estimate.label());
        estimate.update(true, "CPU", 100, 400, 60_000);
        estimate.update(false, "CPU", 100, 300, 60_000);
        assertNull(estimate.label());
        estimate.update(false, "CPU", 100, 200, 60_000);
        assertEquals("Còn ~2 phút", estimate.label());
        estimate.clear();
        assertNull(estimate.label());
    }
}
