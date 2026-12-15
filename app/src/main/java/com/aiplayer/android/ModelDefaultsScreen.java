package com.aiplayer.android;

import android.widget.LinearLayout;

import com.aiplayer.android.ModelPreferences.Task;

import java.util.ArrayList;
import java.util.List;

final class ModelDefaultsScreen {
    private final MainActivity activity;
    private final OfflineModels models;

    ModelDefaultsScreen(MainActivity activity, OfflineModels models) {
        this.activity = activity;
        this.models = models;
    }

    void render(String source, String target, LinearLayout modelForm) {
        activity.modelText(activity.ui("models.video_tasks"), true);
        List<String> detectors = new ArrayList<>(List.of(ModelPreferences.AUTO));
        for (WhisperModel detector : WhisperModel.values()) {
            if (detector.installed(activity)) detectors.add(detector.id);
        }
        defaultPicker(modelForm, Task.DETECTION, detectors);
        LinearLayout speech = activity.column();
        modelForm.addView(speech);
        List<String> translations = new ArrayList<>(List.of(ModelPreferences.AUTO));
        if (ContextModelStore.supported() && M2mModelStore.supportsPair(source, target)) {
            for (M2mModelStore model : models.translationModels()) {
                if (model.supports(source, target) && models.readyForTranslation(model)) translations.add(model.id);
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
        for (M2mModelStore model : models.translationModels()) {
            if (ContextModelStore.supported() && models.readyForTranslation(model)) posts.add(model.id);
        }
        List<String> telegram = new ArrayList<>(List.of(ModelPreferences.AUTO));
        telegram.addAll(models.vosk.availableModelKeys(source));
        defaultPicker(modelForm, Task.TELEGRAM_ASR, telegram);
        defaultPicker(modelForm, Task.TELEGRAM, posts);
        activity.compactButton(modelForm, activity.ui("settings.restore_defaults"), () -> {
            models.defaults.reset();
            activity.renderModels();
        });
        List<String> keys = new ArrayList<>(List.of(ModelPreferences.AUTO));
        keys.addAll(models.vosk.availableModelKeys(source));
        defaultPicker(speech, Task.TRANSCRIPT, keys);
        defaultPicker(playback, Task.SPEECH, keys);
    }

    private void defaultPicker(LinearLayout parent, Task task, List<String> keys) {
        int initial = keys.indexOf(models.defaults.get(task));
        if (initial < 0) {
            activity.compactButton(parent, activity.ui(task.label) + " · " + activity.ui("models.default_unavailable") + " ↺", () -> {
                activity.saveDefault(task, ModelPreferences.AUTO);
                activity.renderModels();
            });
            initial = 0;
        }
        MainActivity.ModelPicker picker = activity.new ModelPicker(parent, activity.ui(task.label), task, keys, initial);
        picker.onSelection(() -> activity.saveDefault(task, picker.getSelectedItem()));
    }
}
