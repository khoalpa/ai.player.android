package com.aiplayer.android;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TranscriptImprovementsTest {
    @Test
    public void modelProposalFlagsChangedUnitsAndPreservesReviewFingerprint() throws Exception {
        TranscriptCue cue = new TranscriptCue(100, 200, "Khoảng cách là 12 km.");
        ImprovementReview.Entry entry = new ImprovementReview.Entry(0, cue, false, null);
        JSONObject result = new JSONObject().put("text", "Khoảng cách là 12 m.")
                .put("reason", "Kiểm tra đơn vị.");

        TranscriptImprovements.Suggestion suggestion = ModelImprovement.proposal(entry, result);
        ImprovementReview.Entry updated = new ImprovementReview.Entry(0, cue, false, suggestion);

        assertTrue(suggestion.contentChanged);
        assertTrue(suggestion.issue.contains(TranscriptImprovements.NUMBER_ISSUE));
        assertTrue(updated.matches(Collections.singletonList(cue)));
        assertEquals(100L, updated.time);
        cue.sourceEdited = true;
        assertFalse(updated.matches(Collections.singletonList(cue)));
    }

    @Test
    public void emptyModelEditKeepsRuleProposal() throws Exception {
        TranscriptCue cue = new TranscriptCue(100, 200, "xin chào");
        TranscriptImprovements.Suggestion rule = new TranscriptImprovements.Suggestion(
                0, cue.sourceText, "Xin chào", "", false);
        ImprovementReview.Entry entry = new ImprovementReview.Entry(0, cue, false, rule);

        TranscriptImprovements.Suggestion suggestion = ModelImprovement.proposal(
                entry, new JSONObject().put("text", "").put("reason", "Nghe lại tên riêng."));

        assertEquals("Xin chào", suggestion.after);
        assertFalse(suggestion.contentChanged);
        assertEquals("Nghe lại tên riêng.", suggestion.issue);
    }

    @Test
    public void interruptedBatchRetainsResultsAndInvalidatesEditedRowsOnRestore() throws Exception {
        TranscriptCue first = new TranscriptCue(100, 200, "你 放心");
        TranscriptCue second = new TranscriptCue(200, 300, "我们走。");
        List<TranscriptCue> cues = Arrays.asList(first, second);
        ImprovementReview review = new ImprovementReview("video", "identity", "clip", true, "vi", "", 2);
        review.stage = ImprovementReview.Stage.GENERATE;
        review.modelSource = "zh";
        review.batchSize = 2;
        review.completed = 1;
        ImprovementReview.Entry done = new ImprovementReview.Entry(0, first, true, null);
        done.after = "Bạn yên tâm.";
        done.generatedTranslation = true;
        review.entries.put(0, done);
        ImprovementReview.Entry queued = new ImprovementReview.Entry(1, second, true, null);
        queued.pending = true;
        review.entries.put(1, queued);

        ImprovementReview restored = ImprovementReview.restore(review.serialize());

        assertEquals(ImprovementReview.Stage.STOPPED, restored.stage);
        assertEquals("Bạn yên tâm.", restored.entries.get(0).suggestion().after);
        assertTrue(restored.entries.get(0).suggestion().generatedTranslation);
        assertTrue(restored.entries.get(1).pending);
        assertTrue(restored.entries.get(0).matches(cues));
        second.setTranslation("Đi thôi.", TranscriptCue.TranslationOrigin.MANUAL);
        assertFalse(restored.entries.get(1).matches(cues));
        assertTrue(restored.entries.get(0).matches(cues));
    }

    @Test
    public void scanReportsSkippedAndCleanRowsInProgress() {
        TranscriptCue flagged = new TranscriptCue(0, 100, "Nghe ⁇");
        TranscriptCue clean = new TranscriptCue(100, 200, "Xin chào.");
        TranscriptCue manual = new TranscriptCue(200, 300, "Sửa tay.");
        manual.sourceEdited = true;
        List<String> progress = new java.util.ArrayList<>();

        TranscriptImprovements.scan(Arrays.asList(flagged, clean, manual), false, "vi", "", "",
                new TranscriptImprovements.ScanProgress() {
                    @Override public void checking(int index) {
                        progress.add("start:" + index);
                    }

                    @Override public void checked(int index, boolean skipped,
                                                  TranscriptImprovements.Suggestion proposal) {
                        progress.add(index + ":" + skipped + ":" + (proposal != null));
                    }
                });

        assertEquals(Arrays.asList("start:0", "0:false:true", "start:1", "1:false:false",
                "start:2", "2:true:false"), progress);
    }

    @Test
    public void chineseAsrSpacingKeepsNumbersAndWordTimes() throws Exception {
        String before = "吃 饺 子 ！ Open AI 2.5 公 里";
        TranscriptCue cue = new TranscriptCue(100, 900, before);
        TranscriptImprovements.Suggestion change = TranscriptImprovements.scan(
                Collections.singletonList(cue), false, "zh", "", "").get(0);

        assertEquals("吃饺子！ Open AI 2.5 公里", change.after);
        assertFalse(change.contentChanged);
        assertEquals("[[0,100],[1,450]]", TranscriptImprovements.remapWordStarts(
                new JSONArray("[[0,100],[2,450]]"), before, change.after, false).toString());
        assertEquals(Arrays.asList("吃饺子！", "我们走。", "— 等一下"),
                ChineseTranslationInput.sentences("吃 饺 子 ！ 我 们 走 。\n— 等 一 下"));
    }

    @Test
    public void vietnameseReviewAllowsGlossaryNamesButFlagsUnknownTokens() {
        assertTrue(VietnameseTranslationQuality.accepts("小李来了", "小李 tới rồi", "Tiểu Lý=小李"));
        assertFalse(VietnameseTranslationQuality.accepts("小李来了", "小李 ⁇ tới rồi", "Tiểu Lý=小李"));
    }

    @Test
    public void sourceRulesPreserveManualCorrectionsAndWholeWords() {
        TranscriptCue automatic = new TranscriptCue(100, 200, "  an  gặp anh !");
        TranscriptCue manual = new TranscriptCue(200, 300, "an gặp anh");
        manual.sourceEdited = true;

        List<TranscriptImprovements.Suggestion> changes = TranscriptImprovements.scan(
                Arrays.asList(automatic, manual), false, "vi", "an=An Nguyễn", "");

        assertEquals(1, changes.size());
        assertEquals("An Nguyễn gặp anh!", changes.get(0).after);
        assertTrue(changes.get(0).contentChanged);
        assertEquals("  an  gặp anh !", automatic.sourceText);
    }

    @Test
    public void translationRulesFlagReviewWithoutReplacingManualText() {
        TranscriptCue automatic = new TranscriptCue(100, 200, "It measures 10 cm.");
        automatic.setTranslation("dài  20 mm 字", TranscriptCue.TranslationOrigin.AUTOMATIC);
        TranscriptCue manual = automatic.copy();
        manual.translationOrigin = TranscriptCue.TranslationOrigin.MANUAL;

        List<TranscriptImprovements.Suggestion> changes = TranscriptImprovements.scan(
                Arrays.asList(automatic, manual), true, "vi", "", "");

        assertEquals(1, changes.size());
        assertEquals("Dài 20 mm 字", changes.get(0).after);
        assertTrue(changes.get(0).issue.contains("số liệu"));
        assertTrue(changes.get(0).issue.contains("đơn vị"));
        assertTrue(changes.get(0).issue.contains("chữ nguồn"));
        assertFalse(automatic.translationNeedsReview);
    }

    @Test
    public void repeatedSourceWordIsFlaggedForListeningWithoutRemovingIt() {
        TranscriptCue cue = new TranscriptCue(100, 900, "Chúng tôi tôi đã đến.");
        TranscriptImprovements.Suggestion change = TranscriptImprovements.scan(
                Collections.singletonList(cue), false, "vi", "", "").get(0);

        assertEquals(cue.sourceText, change.after);
        assertEquals("Nghe lại từ lặp", change.issue);
    }

    @Test
    public void formattingKeepsWordTimesAndUpdatesTextOffsets() throws Exception {
        TranscriptCue cue = new TranscriptCue(100, 900, "  hello   world !");
        JSONArray words = new JSONArray("[[2,100],[10,450]]");
        TranscriptImprovements.Suggestion change = TranscriptImprovements.scan(
                Collections.singletonList(cue), false, "en", "", "").get(0);

        JSONArray remapped = TranscriptImprovements.remapWordStarts(words, cue.sourceText,
                change.after, change.contentChanged);

        assertEquals("Hello world!", change.after);
        assertEquals("[[0,100],[6,450]]", remapped.toString());
    }
}
