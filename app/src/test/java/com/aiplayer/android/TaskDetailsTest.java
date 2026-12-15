package com.aiplayer.android;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class TaskDetailsTest {
    @Test public void modelLineSupportsTasksWithoutProgress() {
        assertEquals("M2M100", TaskDetails.withModel(null, "M2M100"));
        assertEquals("3/9\nM2M100", TaskDetails.withModel("3/9", "M2M100"));
        assertEquals("3/9", TaskDetails.withModel("3/9", null));
        assertNull(TaskDetails.withModel(null, null));
    }

    @Test public void resumeRequiresOriginalVoskModelExceptForLegacySpeechTasks() {
        List<String> available = List.of("vi");
        assertTrue(VideoTaskCheckpoint.acceptsSpeechModel("vi", available));
        assertFalse(VideoTaskCheckpoint.acceptsSpeechModel("vi-large", available));
        assertFalse(VideoTaskCheckpoint.acceptsSpeechModel(null, available));
        assertTrue(VideoTaskCheckpoint.acceptsSpeechModel("mlkit-speech:vi", available));
        assertFalse(VideoTaskCheckpoint.acceptsSpeechModel("mlkit-speech:vi", List.of()));
    }

    @Test public void distinguishesUnknownFromZeroAndBoundsPercent() {
        assertEquals(-1, TaskDetails.percent(0, 0));
        assertEquals(0, TaskDetails.percent(-1, 7));
        assertEquals(67, TaskDetails.percent(2, 3));
        assertEquals(100, TaskDetails.percent(12, 10));
    }

    @Test public void showsLastFiveCuesInTimeOrder() {
        List<TranscriptCue> cues = new ArrayList<>();
        for (int i = 0; i < 7; i++) cues.add(new TranscriptCue(i * 1000L, i * 1000L + 500, "cue" + i));
        String preview = TaskDetails.preview(cues, false, "Vosk");
        assertFalse(preview.contains("cue1"));
        assertTrue(preview.indexOf("cue2") >= 0);
        assertTrue(preview.indexOf("cue2") < preview.indexOf("cue6"));
        assertTrue(preview.endsWith("cue6\nVosk"));
    }

    @Test public void omitsPendingTranslationsAndEmptyOutput() {
        TranscriptCue cue = new TranscriptCue(0, 100, "source");
        List<TranscriptCue> cues = java.util.Collections.singletonList(cue);
        assertNull(TaskDetails.preview(cues, true, null));
        cue.targetText = "translated";
        cue.translationPending = true;
        assertEquals("M2M100", TaskDetails.preview(cues, true, "M2M100"));
        cue.translationPending = false;
        assertTrue(TaskDetails.preview(cues, true, null).endsWith("translated"));
    }
}
