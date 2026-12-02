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
        assertEquals("~1 min remaining", render(estimate));
        estimate.update(false, "ML Kit", 0, 0, 0);
        assertNull(estimate.label());
    }

    @Test
    public void labelsAnalysisAndResetsAfterProcessorOrStageChanges() {
        ModelTaskEstimate estimate = new ModelTaskEstimate();
        estimate.update(true, "GPU", 100, 700, 60_000);
        estimate.update(true, "GPU", 200, 500, 120_000);
        assertEquals("~5 min left in this step", render(estimate));

        estimate.update(true, "CPU", 0, 500, 0);
        assertNull(estimate.label());
        estimate.update(true, "CPU", 100, 400, 60_000);
        estimate.update(false, "CPU", 100, 300, 60_000);
        assertNull(estimate.label());
        estimate.update(false, "CPU", 100, 200, 60_000);
        assertEquals("~2 min remaining", render(estimate));
        estimate.clear();
        assertNull(estimate.label());
    }

    private static String render(ModelTaskEstimate estimate) {
        return UiText.render(estimate.label(), key -> {
            switch (key) {
                case "task.stage_remaining": return "{duration} left in this step";
                case "task.remaining_time": return "{duration} remaining";
                case "task.approx_minutes": return "~{count} min";
                default: return key;
            }
        });
    }
}
