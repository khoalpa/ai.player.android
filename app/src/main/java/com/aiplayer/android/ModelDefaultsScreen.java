package com.aiplayer.android;

import android.view.View;
import android.widget.AdapterView;
import android.widget.LinearLayout;
import android.widget.Spinner;

import com.aiplayer.android.ModelPreferences.Task;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

final class ModelDefaultsScreen {
    private final MainActivity activity;
    private final OfflineModels models;

    ModelDefaultsScreen(MainActivity activity, OfflineModels models) {
        this.activity = activity;
        this.models = models;
    }

    void render(String source, String target, LinearLayout modelForm, BooleanSupplier current) {
        activity.modelText(activity.ui("models.video_tasks"), true);
        LinearLayout speech = activity.column();
        modelForm.addView(speech);
        List<String> translations = new ArrayList<>(List.of(ModelPreferences.AUTO));
        if (models.hasTranslationPair(source, target)) translations.add(ModelPreferences.ML);
        if (ContextModelStore.supported() && M2mModelStore.supportsPair(source, target)) {
            for (M2mModelStore model : List.of(models.m2m, models.m2mLarge)) {
                if (models.readyForTranslation(model)) translations.add(model.id);
            }
        }
        defaultPicker(modelForm, Task.SENTENCE, translations);
        List<String> qwen = activity.enhancementKeys();
        defaultPicker(modelForm, Task.ORIGINAL, qwen);
        defaultPicker(modelForm, Task.TRANSLATED, qwen);
        activity.modelText(activity.ui("models.during_playback"), true);
        LinearLayout playback = activity.column();
        modelForm.addView(playback);
        defaultPicker(modelForm, Task.CAPTIONS, translations);
        activity.modelText("Telegram", true);
        List<String> posts = new ArrayList<>(List.of(ModelPreferences.AUTO));
        if (!models.downloadedTranslations.isEmpty()) posts.add(ModelPreferences.ML);
        for (M2mModelStore model : List.of(models.m2m, models.m2mLarge)) {
            if (ContextModelStore.supported() && models.readyForTranslation(model)) posts.add(model.id);
        }
        defaultPicker(modelForm, Task.TELEGRAM, posts);
        activity.compactButton(modelForm, activity.ui("settings.restore_defaults"), () -> {
            models.defaults.reset();
            activity.renderModels();
        });
        MlKitSpeech.status(activity, source, status -> {
            if (!current.getAsBoolean()) return;
            List<String> keys = new ArrayList<>(List.of(""));
            if ("models.mlkit_asr_ready".equals(status)) keys.add(MlKitSpeech.key(source));
            keys.addAll(models.vosk.availableModelKeys(source));
            defaultPicker(speech, Task.TRANSCRIPT, keys);
            defaultPicker(playback, Task.SPEECH, keys);
        });
    }

    private void defaultPicker(LinearLayout parent, Task task, List<String> keys) {
        List<String> labels = new ArrayList<>();
        for (String key : keys) labels.add(activity.defaultLabel(key));
        int initial = keys.indexOf(models.defaults.get(task));
        if (initial < 0) {
            activity.compactButton(parent, activity.ui(task.label) + " · " + activity.ui("models.default_unavailable") + " ↺", () -> {
                activity.saveDefault(task, ModelPreferences.AUTO);
                activity.renderModels();
            });
            initial = 0;
        }
        final int selected = initial;
        Spinner picker = activity.selection(parent, activity.ui(task.label), labels, initial);
        picker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            private int last = selected;
            @Override public void onItemSelected(AdapterView<?> view, View row, int position, long id) {
                if (position == last || position < 0) return;
                last = position;
                activity.saveDefault(task, keys.get(position));
            }
            @Override public void onNothingSelected(AdapterView<?> view) {}
        });
    }
}
