package com.aiplayer.android;

import org.junit.Test;

import java.util.List;
import java.util.HashSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ModelPreferencesTest {
    @Test public void automaticPreservesExistingPriority() {
        assertEquals(1, ModelPreferences.resolve("", List.of("ml", "large"), 1));
    }

    @Test public void modelIdentitySurvivesReordering() {
        assertEquals(1, ModelPreferences.resolve("large", List.of("ml", "large"), 0));
        assertEquals(0, ModelPreferences.resolve("large", List.of("large", "ml"), 1));
    }

    @Test public void missingOrIncompatibleModelUsesFallback() {
        assertEquals(0, ModelPreferences.resolve("ja", List.of("vi"), 0));
        assertEquals(-1, ModelPreferences.resolve("ja", List.of(), -1));
    }

    @Test public void detectionAndExistingTasksHaveDistinctLabels() {
        HashSet<String> labels = new HashSet<>();
        for (ModelPreferences.Task task : ModelPreferences.Task.values()) assertTrue(labels.add(task.label));
        assertTrue(labels.contains("lid.task"));
        assertTrue(labels.contains("telegram.asr_task"));
        assertEquals(9, labels.size());
    }
}
