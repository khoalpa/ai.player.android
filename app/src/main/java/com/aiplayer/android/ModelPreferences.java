package com.aiplayer.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import java.util.List;

final class ModelPreferences {
    static final String AUTO = "", ML = "ML Kit", LIGHT = "qwen-light", STANDARD = "qwen";
    enum Task {
        TRANSCRIPT("transcript.create"), SENTENCE("transcript.translate_transcript"),
        ORIGINAL("transcript.improve_original"), TRANSLATED("transcript.improve_translation"),
        SPEECH("models.play_speech"), CAPTIONS("models.play_translation"), TELEGRAM("models.post_translation");

        final String label;
        Task(String label) { this.label = label; }
    }

    private final Context context;
    private final SharedPreferences preferences;
    private final java.util.Set<Task> warned = java.util.EnumSet.noneOf(Task.class);

    ModelPreferences(Context context) {
        this.context = context.getApplicationContext();
        preferences = context.getSharedPreferences("task_models", Context.MODE_PRIVATE);
    }

    String get(Task task) { return preferences.getString(task.name(), AUTO); }

    void set(Task task, String id) {
        warned.remove(task);
        preferences.edit().putString(task.name(), id).apply();
    }

    void reset() {
        warned.clear();
        preferences.edit().clear().apply();
    }

    void deleted(String id) {
        boolean changed = false;
        for (Task task : Task.values()) {
            if (id.equals(get(task))) {
                set(task, AUTO);
                changed = true;
            }
        }
        if (changed) Toast.makeText(context, UiText.label("models.default_removed"), Toast.LENGTH_LONG).show();
    }

    void fallback(Task task) {
        if (warned.add(task)) Toast.makeText(context, UiText.label(task.label) + " · "
                + UiText.label("models.default_unavailable"), Toast.LENGTH_LONG).show();
    }

    static int resolve(String id, List<String> keys, int automatic) {
        if (id.isEmpty()) return automatic;
        int position = keys.indexOf(id);
        return position < 0 ? automatic : position;
    }

    int index(Task task, List<String> keys, int automatic) {
        String id = get(task);
        if (!id.isEmpty() && !keys.contains(id)) fallback(task);
        return resolve(id, keys, automatic);
    }

    String playbackSpeech(String source, List<String> installed) {
        if (source == null || "auto".equals(source)) return null;
        String id = get(Task.SPEECH);
        if (id.equals(MlKitSpeech.key(source)) && context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) return id;
        int position = index(Task.SPEECH, installed, 0);
        return installed.isEmpty() ? null : installed.get(position);
    }

    M2mModelStore translation(Task task, OfflineModels models, String source, String target) {
        String id = get(task);
        if (id.isEmpty() || ML.equals(id)) return null;
        M2mModelStore model = models.m2mLarge.id.equals(id) ? models.m2mLarge : models.m2m;
        if (model.id.equals(id) && source != null && target != null && ContextModelStore.supported() && M2mModelStore.supportsPair(source, target)
                && models.readyForTranslation(model)) return model;
        fallback(task);
        return null;
    }
}
