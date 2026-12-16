package com.aiplayer.android;

import android.app.AlertDialog;
import android.net.Uri;
import android.view.View;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

final class TranslationOptionsDialog {
    private final MainActivity activity;
    private Runnable translationModelFeedback;

    TranslationOptionsDialog(MainActivity activity) {
        this.activity = activity;
    }

    void refreshModelStatus() {
        if (translationModelFeedback != null) translationModelFeedback.run();
    }

    void show(boolean retry,
              VideoSession session, OfflineModels models, AppSettings settings, Uri video) {
        if (session.busy || session.cues.isEmpty()) return;
        LinearLayout form = activity.form();
        String retryTarget = retry ? session.retryTranslationTarget() : null;
        if (retry && retryTarget == null) return;
        LinearLayout sentenceFields = activity.column();
        form.addView(sentenceFields);
        List<String> codes = activity.targetLanguages();
        if (retry && !codes.contains(retryTarget)) return;
        Spinner target = activity.languages(sentenceFields, activity.ui("transcript.target_language"), codes, settings.targetLanguage);
        boolean m2mSupported = ContextModelStore.supported();
        String source = LanguageUtils.recognitionLanguage(session.sourceLanguage, "auto");
        String initialTarget = retry ? retryTarget : settings.targetLanguage;
        M2mModelStore chosen = models.defaults.translation(ModelPreferences.Task.SENTENCE, models, source, initialTarget);
        List<String> engines = availableEngines(models, m2mSupported, source, initialTarget);
        MainActivity.ModelPicker sentenceEngine = activity.new ModelPicker(sentenceFields,
                activity.ui("transcript.translation_model"), ModelPreferences.Task.SENTENCE, engines,
                Math.max(0, engines.indexOf(chosen.id)));
        TextView sentenceModelStatus = activity.processingLabel(sentenceFields, "");
        if (retry) {
            target.setSelection(codes.indexOf(retryTarget));
            target.setEnabled(false);
        }
        CheckBox remember = activity.defaultCheck(sentenceFields);
        CheckBox replaceSentences = new CheckBox(activity);
        if (!retry && session.targetLanguage != null) {
            replaceSentences.setText(activity.ui("transcript.replace_automatic"));
            sentenceFields.addView(replaceSentences);
        }

        AlertDialog dialog = activity.sheet(retry ? activity.ui("transcript.continue_translation") : activity.ui("transcript.translate_transcript"), form)
                .setNegativeButton(activity.ui("common.close"), null).setPositiveButton(activity.ui("transcript.translate"), null).create();
        sentenceEngine.manageFrom(dialog, () -> show(retry, session, models, settings, video));
        activity.showSheet(dialog);
        Button submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        String[] lastTarget = {initialTarget};
        Runnable refresh = () -> {
            int targetPosition = target.getSelectedItemPosition();
            if (targetPosition == AdapterView.INVALID_POSITION) {
                submit.setEnabled(false);
                return;
            }
            String destination = codes.get(targetPosition);
            List<String> available = availableEngines(models, m2mSupported, source, destination);
            boolean changedTarget = !destination.equals(lastTarget[0]);
            lastTarget[0] = destination;
            if (changedTarget || !engines.equals(available)) {
                Object selected = sentenceEngine.getSelectedItem();
                if (changedTarget) {
                    M2mModelStore preferred = models.defaults.translation(
                            ModelPreferences.Task.SENTENCE, models, source, destination);
                    selected = preferred.id;
                }
                engines.clear();
                engines.addAll(available);
                sentenceEngine.setSelection(Math.max(0, engines.indexOf(selected)));
            }
            M2mModelStore model = selectedModel(sentenceEngine, models);
            String pair = ("auto".equals(source) ? activity.ui("common.auto") : activity.languageName(source))
                    + " → " + activity.languageName(destination);
            boolean sameLanguage = source.equals(destination);
            boolean supportedPair = model.supports(source, destination);
            String route = sameLanguage ? activity.ui("models.same_language")
                    : !m2mSupported ? activity.ui("models.requires_arm64")
                    : !supportedPair ? activity.ui("models.m2m_pair_unsupported") : activity.ui("models.direct");
            boolean selectable = !sameLanguage && !engines.isEmpty();
            sentenceEngine.setEnabled(selectable);
            remember.setVisibility(selectable ? View.VISIBLE : View.GONE);
            boolean needsModel = !TranslationFallback.enabled(activity, source, destination) && !sameLanguage && m2mSupported && supportedPair && !models.readyForTranslation(model);
            sentenceModelStatus.setText(pair + " · " + route
                    + (!sameLanguage && m2mSupported && supportedPair ? "\n" + activity.m2mStatus(models, model) : ""));
            submit.setText(activity.ui(needsModel ? "models.fetch_missing" : "transcript.translate"));
            submit.setEnabled(!session.busy && (sameLanguage || (m2mSupported && supportedPair)));
        };
        AdapterView.OnItemSelectedListener refreshSelection = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                refresh.run();
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {}
        };
        target.setOnItemSelectedListener(refreshSelection);
        sentenceEngine.onSelection(refresh);
        translationModelFeedback = refresh;
        dialog.setOnDismissListener(window -> {
            if (translationModelFeedback == refresh) translationModelFeedback = null;
        });
        refresh.run();
        submit.setOnClickListener(view -> {
            int targetPosition = target.getSelectedItemPosition();
            if (targetPosition == AdapterView.INVALID_POSITION || session.busy || session.cues.isEmpty()
                    || activity.isVideoInactive(video)) return;
            String destination = codes.get(targetPosition);
            M2mModelStore model = selectedModel(sentenceEngine, models);
            if (!source.equals(destination)) {
                if (!m2mSupported || !model.supports(source, destination)) return;
                if (!models.readyForTranslation(model) && !TranslationFallback.enabled(activity, source, destination)) {
                    activity.showAddM2mModel(models, model);
                    return;
                }
            }
            if (remember.isChecked() && !engines.isEmpty() && !source.equals(destination)) {
                models.defaults.set(ModelPreferences.Task.SENTENCE, model.id);
            }
            settings.targetLanguage = destination;
            settings.save(activity);
            dialog.dismiss();
            activity.showCueTranscript();
            if (retry) {
                session.retrySentenceTranslation(retryTarget, model);
            } else {
                session.translateWithM2m(destination, session.sourceLanguage, replaceSentences.isChecked(), model);
            }
        });
    }

    private static List<String> availableEngines(OfflineModels models, boolean supported, String source, String target) {
        List<String> engines = new ArrayList<>();
        if (supported && M2mModelStore.supportsPair(source, target)) {
            for (M2mModelStore model : models.translationModels())
                if (model.supports(source, target) && models.readyForTranslation(model)) engines.add(model.id);
        }
        return engines;
    }

    private static M2mModelStore selectedModel(MainActivity.ModelPicker engine, OfflineModels models) {
        Object selected = engine.getSelectedItem();
        M2mModelStore model = models.translationModel(String.valueOf(selected));
        return model == null ? models.m2mLarge : model;
    }
}
