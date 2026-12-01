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
        assertError(String.join("\n", lines[1], lines[2], lines[2]), "[A0001] xuất hiện nhiều lần");
        assertError(String.join("\n", lines[1], lines[2]), "Thiếu [A0002]");
        assertError(String.join("\n", lines[1], lines[2], lines[3].replace("A0002", "A0003")), "[A0003]");
        assertError(String.join("\n", lines[1], lines[2], lines[3].replace("Goodbye", "")), "chưa có bản dịch");
        assertError(String.join("\n", lines[1], lines[2], lines[3].replace("04.750", "04.751")), "mốc thời gian");
    }

    @Test
    public void rejectsAHeaderFromAnotherVideoOrAnEditedTranscript() {
        String exported = ManualTranscriptTranslation.export("video", cues);
        assertTrue(ManualTranscriptTranslation.validate(exported, "another video", cues).translations.isEmpty());
        cues.get(0).sourceText = "Hello again";
        assertError(exported, "phiên bản transcript không khớp");
    }

    private String[] exportLines() {
        return ManualTranscriptTranslation.export("video", cues).split("\n");
    }

    private void assertError(String paste, String expected) {
        ManualTranscriptTranslation.Validation result =
                ManualTranscriptTranslation.validate(paste, "video", cues);
        assertTrue(result.errors.toString(), result.errors.stream().anyMatch(error -> error.contains(expected)));
        assertTrue(result.translations.isEmpty());
    }
}
