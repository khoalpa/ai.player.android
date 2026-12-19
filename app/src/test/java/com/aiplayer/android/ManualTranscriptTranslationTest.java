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

    @Test
    public void acceptsBomAndMixedUnicodeBreaks() throws Exception {
        String[] lines = exportLines();
        String text = "\uFEFF" + lines[1] + "\u2028" + lines[2] + "\r\n" + lines[3] + "\u0085";
        assertEquals(2, ManualTranscriptTranslation.validate(new java.io.StringReader(text),
                "video", cues).translations.size());
    }

    @Test
    public void rejectsLongUnterminatedLineBeforeReadingRest() throws Exception {
        java.io.StringReader input = new java.io.StringReader("x".repeat(100_000));
        org.junit.Assert.assertThrows(ManualTranscriptTranslation.TooLarge.class,
                () -> ManualTranscriptTranslation.validate(input, "video", cues));
        assertEquals('x', input.read());
    }

    @Test
    public void enforcesTotalEvenForIgnoredComments() {
        String row = "# " + "a".repeat(997) + "\n";
        String limit = row.repeat(ManualTranscriptTranslation.MAX_CHARS / row.length());
        assertError(limit, "manual.missing_header");
        assertError(limit + "x", "manual.too_large");
    }

    @Test
    public void capsErrorsWithoutApplyingPartialResults() {
        String text = String.join("\n", exportLines()) + "\nbad".repeat(500);
        ManualTranscriptTranslation.Validation result = ManualTranscriptTranslation.validate(text, "video", cues);
        assertEquals(2, result.validCount);
        assertEquals(51, result.errors.size());
        assertTrue(result.translations.isEmpty());
        assertError(text, "manual.more_errors");
    }

    @Test
    public void cancellationStopsValidationDuringRead() {
        java.io.Reader input = new java.io.StringReader("x".repeat(100_000)) {
            @Override public int read(char[] buffer, int offset, int length) throws java.io.IOException {
                Thread.currentThread().interrupt();
                return super.read(buffer, offset, length);
            }
        };
        try {
            org.junit.Assert.assertThrows(java.util.concurrent.CancellationException.class,
                    () -> ManualTranscriptTranslation.validate(input, "video", cues));
        } finally {
            Thread.interrupted();
        }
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
