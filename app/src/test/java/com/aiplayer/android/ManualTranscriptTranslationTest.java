package com.aiplayer.android;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ManualTranscriptTranslationTest {
    private final List<TranscriptCue> cues = Arrays.asList(
            new TranscriptCue(1200, 2450, "Hello"), new TranscriptCue(3000, 4750, "Goodbye"));

    @Test
    public void reorderedLinesKeepTheOriginalCueOrder() {
        String[] lines = exportLines();
        String paste = String.join("\r\n", lines[1], lines[3].replace("Goodbye", "Tạm biệt"),
                lines[2].replace("Hello", "Xin chào | bạn"));
        ManualTranscriptTranslation.Validation result =
                ManualTranscriptTranslation.validate(paste, "video", cues);
        assertTrue(result.errors.isEmpty());
        assertEquals(2, result.validCount);
        assertEquals(Arrays.asList("Xin chào | bạn", "Tạm biệt"), result.translations);
    }

    @Test
    public void reportsDuplicateMissingUnknownEmptyAndChangedTimestamps() {
        String[] lines = exportLines();
        assertError(String.join("\n", lines[1], lines[2], lines[2]), "manual.duplicate_id");
        assertError(String.join("\n", lines[1], lines[2]), "manual.missing_id");
        assertError(String.join("\n", lines[1], lines[2], lines[3].replace("A0002", "A0003")), "manual.invalid_id");
        assertError(String.join("\n", lines[1], lines[2], lines[3].replace("Goodbye", "")), "manual.empty_translation");
        assertError(String.join("\n", lines[1], lines[2], lines[3].replace("04.750", "04.751")), "manual.invalid_timestamp");
    }

    @Test
    public void rejectsAHeaderFromAnotherVideoOrAnEditedTranscript() {
        String exported = ManualTranscriptTranslation.export("video", cues, "Translate the dialogue");
        assertTrue(ManualTranscriptTranslation.validate(exported, "another video", cues).translations.isEmpty());
        cues.get(0).sourceText = "Hello again";
        assertError(exported, "manual.header_mismatch");
    }

    @Test
    public void legacyAndLocalizedInstructionsKeepTheSameHeaderAndCueRows() {
        String[] lines = exportLines();
        String legacy = "Chỉ dịch nội dung sau dấu |. Giữ nguyên dòng mã AI-PLAYER, mã câu và mốc thời gian. Mỗi câu một dòng.";
        String rows = String.join("\n", lines[1], lines[2], lines[3]);
        assertTrue(ManualTranscriptTranslation.validate(legacy + "\n" + rows, "video", cues).errors.isEmpty());
        assertTrue(ManualTranscriptTranslation.validate(String.join("\n", lines), "video", cues).errors.isEmpty());
        assertError(rows + "\n# stray line", "manual.invalid_id");
    }

    private String[] exportLines() {
        return ManualTranscriptTranslation.export("video", cues, "Translate the dialogue").split("\n");
    }

    private void assertError(String paste, String expected) {
        ManualTranscriptTranslation.Validation result =
                ManualTranscriptTranslation.validate(paste, "video", cues);
        assertTrue(result.errors.toString(), result.errors.stream()
                .anyMatch(error -> UiText.render(error, key -> key).equals(expected)));
        assertTrue(result.translations.isEmpty());
    }
}
