package com.aiplayer.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import java.util.List;

final class ModelPreferences {
    static final String AUTO = "", ML = "ML Kit", LIGHT = "qwen-light", STANDARD = "qwen", GEMMA_IT = "gemma-3-it";
    enum Task {
        DETECTION("lid.task"), TRANSCRIPT("transcript.create"), SENTENCE("transcript.translate_transcript"),
        ORIGINAL("transcript.improve_original"), TRANSLATED("transcript.improve_translation"),
        SPEECH("models.play_speech"), CAPTIONS("models.play_translation"), TELEGRAM_ASR("telegram.asr_task"),
        TELEGRAM("models.post_translation");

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

    String get(Task task) {
        String id = preferences.getString(task.name(), AUTO);
        if ((task == Task.TELEGRAM_ASR && WhisperModel.from(id) != null) || (ML.equals(id) && task != Task.SENTENCE && task != Task.CAPTIONS && task != Task.TELEGRAM) || ((task == Task.TRANSCRIPT || task == Task.SPEECH) && isLegacySpeech(id))) {
            preferences.edit().putString(task.name(), AUTO).apply();
            return AUTO;
        }
        return id;
    }

    static boolean isLegacySpeech(String model) {
        return model != null && model.startsWith("mlkit-speech:");
    }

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
        int position = index(Task.SPEECH, installed, 0);
        return installed.isEmpty() ? null : installed.get(position);
    }

    M2mModelStore translation(Task task, OfflineModels models, String source, String target) {
        String id = get(task);
        M2mModelStore selected = models.translationModel(id);
        if (selected != null && (selected.catalog != null || selected.ml)) {
            // Keep an explicit selection so missing packs open setup rather than silently switching engines.
            return selected;
        }
        ModelRouting.Engine preferred = models.m2mLarge.id.equals(id) ? ModelRouting.Engine.LARGE
                : ModelRouting.Engine.SMALL;
        boolean supported = ContextModelStore.supported() && M2mModelStore.supportsPair(source, target);
        ModelRouting.Engine chosen = ModelRouting.translation(preferred,
                supported && models.readyForTranslation(models.m2m),
                supported && models.readyForTranslation(models.m2mLarge));
        if (supported && !id.isEmpty() && preferred != chosen) fallback(task);
        return chosen == ModelRouting.Engine.LARGE ? models.m2mLarge : models.m2m;
    }
}
