package com.aiplayer.android;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import com.aiplayer.android.ModelPreferences.Task;

import org.json.JSONObject;

import java.util.List;
import java.util.UUID;

/** Run with instrumentation argument -e modelDefaults true. */
final class ModelDefaultsCheck {
    private ModelDefaultsCheck() {}

    static JSONObject run(Instrumentation runner) throws Exception {
        Context target = runner.getTargetContext();
        String file = "model_defaults_test_" + UUID.randomUUID();
        Context isolated = new ContextWrapper(target) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return target.getSharedPreferences(file, MODE_PRIVATE);
            }
        };
        try {
            ModelPreferences first = new ModelPreferences(isolated);
            for (String retired : List.of("translategemma-4b", "hy-mt1.5-1.8b")) {
                for (Task task : List.of(Task.SENTENCE, Task.CAPTIONS, Task.TELEGRAM)) {
                    first.set(task, retired);
                    if (!new ModelPreferences(isolated).get(task).isEmpty()
                            || !isolated.getSharedPreferences("task_models", 0).getString(task.name(), retired).isEmpty())
                        throw new IllegalStateException("Obsolete model persisted for " + task);
                }
            }
            first.set(Task.SPEECH, "vosk-ja");
            first.set(Task.SENTENCE, ModelPreferences.ML);
            ModelPreferences reopened = new ModelPreferences(isolated);
            if (!"vosk-ja".equals(reopened.get(Task.SPEECH))
                    || !reopened.get(Task.TELEGRAM).isEmpty()
                    || !"vosk-ja".equals(reopened.playbackSpeech("ja", List.of("other", "vosk-ja")))) {
                throw new IllegalStateException("Task defaults did not survive recreation");
            }
            runner.runOnMainSync(() -> reopened.deleted("vosk-ja"));
            if (!first.get(Task.SPEECH).isEmpty() || !ModelPreferences.ML.equals(first.get(Task.SENTENCE))) {
                throw new IllegalStateException("Deleting a model changed unrelated defaults");
            }
            reopened.reset();
            for (Task task : Task.values()) {
                if (!first.get(task).isEmpty()) throw new IllegalStateException("Reset failed for " + task);
            }
            return new JSONObject().put("modelDefaults", "passed");
        } finally {
            target.deleteSharedPreferences(file);
        }
    }
}
