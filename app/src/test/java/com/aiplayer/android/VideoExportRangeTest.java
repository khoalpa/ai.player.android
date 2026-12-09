package com.aiplayer.android;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class VideoExportRangeTest {
    @Test public void parsesTimesAndRejectsInvalidComponents() {
        assertEquals(3_723_000, VideoExportRange.parse("01:02:03"));
        assertEquals(62_000, VideoExportRange.parse("1:02"));
        assertThrows(IllegalArgumentException.class, () -> VideoExportRange.parse("1:60"));
        assertThrows(IllegalArgumentException.class, () -> VideoExportRange.parse("-1"));
        assertEquals("01:02:03", VideoExportRange.format(3_723_500));
    }

    @Test public void clipsSubtitlesToTheActualKeyframeStartAndEnd() {
        TranscriptCue first = new TranscriptCue(4_000, 6_000, "Original");
        first.setTranslation("Translation", TranscriptCue.TranslationOrigin.MANUAL);
        TranscriptCue second = new TranscriptCue(7_000, 9_000, "Last");
        TranscriptCue outside = new TranscriptCue(8_500, 10_000, "Outside");

        List<TranscriptCue> result = VideoExportRange.subtitles(List.of(first, second, outside), 5_000, 8_500);

        assertEquals(2, result.size());
        assertEquals(0, result.get(0).startMs);
        assertEquals(1_000, result.get(0).endMs);
        assertEquals("Translation", result.get(0).targetText);
        assertEquals(2_000, result.get(1).startMs);
        assertEquals(3_500, result.get(1).endMs);
        assertEquals(4_000, first.startMs);
    }
}
