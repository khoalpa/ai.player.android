package com.aiplayer.android;

import android.app.AlertDialog;
import android.net.Uri;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.Arrays;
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
        String source = LanguageUtils.normalizeLanguage(session.sourceLanguage, "auto");
        String initialTarget = retry ? retryTarget : settings.targetLanguage;
        boolean directToVietnamese = "vi".equals(initialTarget)
                && Arrays.asList("en", "zh", "ja", "ko").contains(source);
        boolean preferM2m = activity.getPreferences(android.content.Context.MODE_PRIVATE)
                .getBoolean("sentence_engine_m2m", directToVietnamese && models.m2m.installed());
        List<String> engines = availableEngines(m2mSupported, source, initialTarget);
        Spinner sentenceEngine = activity.selection(sentenceFields, activity.ui("transcript.translation_model"), engines,
                preferM2m && engines.contains(M2mModelStore.NAME) ? 1 : 0);
        ArrayAdapter<?> engineAdapter = (ArrayAdapter<?>) sentenceEngine.getAdapter();
        TextView sentenceModelStatus = activity.processingLabel(sentenceFields, "");
        if (retry) {
            target.setSelection(codes.indexOf(retryTarget));
            target.setEnabled(false);
        }
        CheckBox replaceSentences = new CheckBox(activity);
        if (!retry && session.targetLanguage != null) {
            replaceSentences.setText(activity.ui("transcript.replace_automatic"));
            sentenceFields.addView(replaceSentences);
        }

        AlertDialog dialog = activity.sheet(retry ? activity.ui("transcript.continue_translation") : activity.ui("transcript.translate_transcript"), form)
                .setNegativeButton(activity.ui("common.close"), null).setPositiveButton(activity.ui("transcript.translate"), null).create();
        activity.showSheet(dialog);
        Button submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        android.widget.ImageButton cancelInstall = PlayerAppearance.taskCancelButton(submit.getContext());
        LinearLayout buttonBar = (LinearLayout) submit.getParent();
        int touchSize = Math.round(PlayerAppearance.MIN_TOUCH_DP
                * submit.getResources().getDisplayMetrics().density);
        buttonBar.addView(cancelInstall, buttonBar.indexOfChild(submit) + 1,
                new LinearLayout.LayoutParams(touchSize, touchSize));
        Runnable refresh = () -> {
            int targetPosition = target.getSelectedItemPosition();
            if (targetPosition == AdapterView.INVALID_POSITION) {
                submit.setEnabled(false);
                return;
            }
            String destination = codes.get(targetPosition);
            List<String> available = availableEngines(m2mSupported, source, destination);
            if (!engines.equals(available)) {
                Object selected = sentenceEngine.getSelectedItem();
                engines.clear();
                engines.addAll(available);
                engineAdapter.notifyDataSetChanged();
                sentenceEngine.setSelection(Math.max(0, engines.indexOf(selected)));
            }
            M2mModelStore model = selectedModel(sentenceEngine, models);
            String pair = ("auto".equals(source) ? activity.ui("common.auto") : activity.languageName(source))
                    + " → " + activity.languageName(destination);
            String route;
            if (source.equals(destination)) {
                route = activity.ui("models.same_language");
            } else if (model != null || (!"auto".equals(source) && !TranslationClient.usesEnglishPivot(source, destination))
                    || "en".equals(destination)) {
                route = activity.ui("models.direct");
            } else {
                route = "auto".equals(source) ? activity.ui("models.maybe_via_english") : activity.ui("models.via_english");
            }
            sentenceModelStatus.setText(pair + " · " + route
                    + (model == null ? "" : "\n" + activity.m2mStatus(models, model)));
            OfflineModels.M2mInstall install = model == null ? null : models.m2mInstall(model);
            boolean installing = install != null && install.active;
            submit.setVisibility(installing ? View.GONE : View.VISIBLE);
            cancelInstall.setVisibility(installing ? View.VISIBLE : View.GONE);
            cancelInstall.setEnabled(!session.busy && installing && !install.cancelled);
            submit.setText(model != null && !model.installed() ? activity.ui("models.download") : activity.ui("transcript.translate"));
            submit.setEnabled(!session.busy);
        };
        AdapterView.OnItemSelectedListener refreshSelection = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                refresh.run();
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {}
        };
        target.setOnItemSelectedListener(refreshSelection);
        sentenceEngine.setOnItemSelectedListener(refreshSelection);
        translationModelFeedback = refresh;
        dialog.setOnDismissListener(window -> {
            if (translationModelFeedback == refresh) translationModelFeedback = null;
        });
        refresh.run();
        cancelInstall.setOnClickListener(view -> {
            M2mModelStore model = selectedModel(sentenceEngine, models);
            if (model != null && models.m2mInstall(model).active) models.toggleM2mDownload(model);
        });
        submit.setOnClickListener(view -> {
            int targetPosition = target.getSelectedItemPosition();
            if (targetPosition == AdapterView.INVALID_POSITION || session.busy || session.cues.isEmpty()
                    || !activity.isCurrentTranslationVideo(video)) return;
            String destination = codes.get(targetPosition);
            M2mModelStore model = selectedModel(sentenceEngine, models);
            List<String> available = availableEngines(m2mSupported, source, destination);
            if (model != null) {
                if (!available.contains(model.name) || models.m2mInstall(model).active) {
                    refresh.run();
                    return;
                }
                if (!model.installed()) {
                    models.toggleM2mDownload(model);
                    return;
                }
            }
            if (!retry && available.contains(M2mModelStore.NAME)) {
                activity.getPreferences(android.content.Context.MODE_PRIVATE).edit()
                        .putBoolean("sentence_engine_m2m", model != null).apply();
            }
            settings.targetLanguage = destination;
            settings.save(activity);
            dialog.dismiss();
            activity.showCueTranscript();
            if (retry) {
                session.retrySentenceTranslation(retryTarget, model);
            } else if (model != null) {
                session.translateWithM2m(destination, session.sourceLanguage, replaceSentences.isChecked(), model);
            } else {
                session.retranslate(settings.targetLanguage, session.sourceLanguage, replaceSentences.isChecked());
            }
        });
    }

    private static List<String> availableEngines(boolean supported, String source, String target) {
        List<String> engines = new ArrayList<>();
        engines.add("ML Kit");
        if (supported && M2mModelStore.supportsPair(source, target)) {
            engines.add(M2mModelStore.NAME);
            engines.add(M2mModelStore.LARGE_NAME);
        }
        return engines;
    }

    private static M2mModelStore selectedModel(Spinner engine, OfflineModels models) {
        Object selected = engine.getSelectedItem();
        if (M2mModelStore.NAME.equals(selected)) return models.m2m;
        if (M2mModelStore.LARGE_NAME.equals(selected)) return models.m2mLarge;
        return null;
    }
}
