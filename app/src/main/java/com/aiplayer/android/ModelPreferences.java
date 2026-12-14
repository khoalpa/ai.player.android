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

    private String failedSpeech;
    private long retrySpeechAt;
    private final Context context;
    private final SharedPreferences preferences;
    private final java.util.Set<Task> warned = java.util.EnumSet.noneOf(Task.class);

    ModelPreferences(Context context) {
        this.context = context.getApplicationContext();
        preferences = context.getSharedPreferences("task_models", Context.MODE_PRIVATE);
    }

    String get(Task task) { return preferences.getString(task.name(), AUTO); }

    void set(Task task, String id) {
        if (task == Task.SPEECH) failedSpeech = null;
        warned.remove(task);
        preferences.edit().putString(task.name(), id).apply();
    }

    void reset() {
        failedSpeech = null;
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

    String speechBackup(String failed, String source, OfflineModels models) {
        if (source == null || !MlKitSpeech.key(source).equals(failed)) return null;
        List<String> available = models.vosk.availableModelKeys(source);
        if (available.isEmpty()) return null;
        failedSpeech = failed;
        retrySpeechAt = android.os.SystemClock.elapsedRealtime() + 60_000L;
        fallback(Task.SPEECH);
        return available.get(0);
    }

    String playbackSpeech(String source, List<String> installed) {
        if (source == null || "auto".equals(source)) return null;
        String id = get(Task.SPEECH);
        if (id.equals(MlKitSpeech.key(source)) && ModelRouting.useBackup(id, failedSpeech, !installed.isEmpty(),
                android.os.SystemClock.elapsedRealtime(), retrySpeechAt)) {
            return installed.get(0);
        }
        if (id.equals(MlKitSpeech.key(source)) && context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) return id;
        int position = index(Task.SPEECH, installed, 0);
        return installed.isEmpty() ? null : installed.get(position);
    }

    M2mModelStore translation(Task task, OfflineModels models, String source, String target) {
        String id = get(task);
        ModelRouting.Engine preferred = models.m2mLarge.id.equals(id) ? ModelRouting.Engine.LARGE
                : models.m2m.id.equals(id) ? ModelRouting.Engine.SMALL : ModelRouting.Engine.ML;
        boolean pair = source != null && target != null && ContextModelStore.supported()
                && M2mModelStore.supportsPair(source, target);
        boolean mlReady = models.hasTranslationPair(source, target)
                || (!models.translationsLoaded && task != Task.CAPTIONS);
        if (preferred == ModelRouting.Engine.ML && mlReady) return null;
        ModelRouting.Engine chosen = ModelRouting.translation(preferred, mlReady,
                pair && models.readyForTranslation(models.m2m),
                pair && models.readyForTranslation(models.m2mLarge));
        if (!id.isEmpty() && preferred != chosen) fallback(task);
        if (chosen == ModelRouting.Engine.LARGE) return models.m2mLarge;
        return chosen == ModelRouting.Engine.SMALL ? models.m2m : null;
    }
}
