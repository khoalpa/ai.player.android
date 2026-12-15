package com.aiplayer.android;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ImprovementReviewTest {
    @Test
    public void checkpointPreservesUnfinishedIndicesAndDetectsChanges() throws Exception {
        TranscriptCue cue = new TranscriptCue(0, 100, "Hello.");
        ImprovementReview review = new ImprovementReview("v", "id", "test", false, "en", "", 3);
        review.stage = ImprovementReview.Stage.GENERATE;
        review.remaining.add(0);
        review.remaining.add(2);
        review.snapshotId = ModelImprovement.snapshotId(java.util.List.of(cue), "en");
        ImprovementReview saved = ImprovementReview.restore(review.serialize());
        assertEquals(ImprovementReview.Stage.STOPPED, saved.stage);
        assertEquals(java.util.List.of(0, 2), new java.util.ArrayList<>(saved.remaining));
        assertEquals(review.snapshotId, saved.snapshotId);
        cue.sourceEdited = true;
        org.junit.Assert.assertNotEquals(saved.snapshotId, ModelImprovement.snapshotId(java.util.List.of(cue), "en"));
    }

    @Test
    public void unflaggedCuesAreEligibleButManualEditsAreProtected() {
        TranscriptCue clean = new TranscriptCue(0, 100, "Hello.");
        TranscriptCue edited = new TranscriptCue(100, 200, "Goodbye.");
        edited.sourceEdited = true;
        java.util.List<Integer> queue = new java.util.ArrayList<>();
        TranscriptImprovements.scan(java.util.List.of(clean, edited), false, "en", "", "",
                (index, skipped, suggestion) -> {
                    if (!skipped) queue.add(index);
                    org.junit.Assert.assertNull(suggestion);
                });
        assertEquals(java.util.List.of(0), queue);
        clean.setTranslation("Bonjour.", TranscriptCue.TranslationOrigin.MANUAL);
        assertEquals(false, TranscriptImprovements.eligible(clean, true));
    }

    @Test
    public void sourceRetryKeepsCurrentCueAndRules() throws Exception {
        java.util.List<TranscriptCue> cues = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) cues.add(new TranscriptCue(i, i + 1, "Tokyo " + i));
        ImprovementReview review = new ImprovementReview("v", "id", "test", false, "en", "Tokyo", 6);
        ImprovementReview.Entry entry = new ImprovementReview.Entry(3, cues.get(3), false, null);
        JSONObject input = ModelImprovement.input(cues, entry, review, "en", "", "Tokyo");
        assertEquals(2, input.getJSONArray("nearby").length());
        ModelImprovement.simplifyRetry(input);
        assertEquals(false, input.has("nearby"));
        assertEquals(false, input.has("recurring_terms"));
        assertEquals("Tokyo 3", input.getString("source"));
        assertEquals("Tokyo", input.getString("preferred_terms"));
    }

    @Test
    public void contextIncludesNearbyDraftsButExcludesCurrentAndDistantCues() throws Exception {
        java.util.List<TranscriptCue> cues = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            TranscriptCue cue = new TranscriptCue(i, i + 1, "Tokyo " + i);
            cue.setTranslation("Draft " + i, TranscriptCue.TranslationOrigin.AUTOMATIC);
            cues.add(cue);
        }
        ImprovementReview review = new ImprovementReview("v", "id", "test", true, "vi", "", 12);
        ImprovementReview.Entry entry = new ImprovementReview.Entry(6, cues.get(6), true, null);
        JSONObject input = ModelImprovement.input(cues, entry, review, "en", "", ModelImprovement.recurringTerms(cues));
        assertEquals("Tokyo", input.getString("recurring_terms"));
        org.json.JSONArray nearby = input.getJSONArray("nearby");
        assertEquals(8, nearby.length());
        assertEquals("Draft 1", nearby.getJSONObject(0).getString("draft"));
        assertEquals(1, nearby.getJSONObject(5).getInt("offset"));
        assertEquals(3, nearby.getJSONObject(7).getInt("offset"));
    }

    @Test
    public void inconsistentTranslationsAreFlaggedWithoutChangingManualText() {
        TranscriptCue a = new TranscriptCue(0, 100, "Hello.");
        TranscriptCue b = new TranscriptCue(100, 200, "Hello.");
        a.setTranslation("Hi", TranscriptCue.TranslationOrigin.MANUAL);
        b.setTranslation("Hello", TranscriptCue.TranslationOrigin.AUTOMATIC);
        ImprovementReview review = new ImprovementReview("v", "id", "test", true, "en", "", 2);
        ModelImprovement.checkConsistency(java.util.List.of(a, b), review, "Check");
        assertEquals(1, review.entries.size());
        assertEquals("Check", review.entries.get(1).issue);
        assertEquals(false, review.entries.get(1).hasProposal());
        assertEquals("Hi", a.targetText);
    }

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
