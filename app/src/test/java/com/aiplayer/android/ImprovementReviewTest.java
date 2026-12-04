package com.aiplayer.android;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ImprovementReviewTest {
    @Test
    public void restoresBackendUsedSeparatelyFromModelName() throws Exception {
        ImprovementReview review = new ImprovementReview("video", "id", "Example", false, "vi", "", 1);
        review.stage = ImprovementReview.Stage.REVIEW;
        review.modelLabel = "Qwen";
        review.backendUsed = "GPU (Vulkan)";

        ImprovementReview restored = ImprovementReview.restore(review.serialize());

        assertEquals("Qwen", restored.modelLabel);
        assertEquals("GPU (Vulkan)", restored.backendUsed);
    }

    @Test
    public void restoresLegacyModelLabelWithoutBackendField() throws Exception {
        ImprovementReview review = new ImprovementReview("video", "id", "Example", true, "vi", "", 1);
        review.modelLabel = "Qwen · CPU";
        JSONObject legacy = new JSONObject(review.serialize());
        legacy.remove("backendUsed");

        ImprovementReview restored = ImprovementReview.restore(legacy.toString());

        assertEquals("Qwen · CPU", restored.modelLabel);
        assertEquals("", restored.backendUsed);
    }
}
