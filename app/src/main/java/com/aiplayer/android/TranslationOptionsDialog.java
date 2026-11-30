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

import java.util.Arrays;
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
        TextView sentenceModelStatus = activity.processingLabel(sentenceFields, "");
        activity.processingLabel(sentenceFields, "Dịch từng câu sang ngôn ngữ bạn chọn.");
        Spinner sentenceEngine = activity.selection(sentenceFields, "Model dịch",
                Arrays.asList("ML Kit", M2mModelStore.NAME),
                activity.getPreferences(android.content.Context.MODE_PRIVATE).getBoolean("sentence_engine_m2m", false) ? 1 : 0);
        Spinner target = activity.languages(sentenceFields, "Ngôn ngữ đích", codes, settings.targetLanguage);
        if (retry) {
            target.setSelection(codes.indexOf(retryTarget));
            target.setEnabled(false);
        }
        CheckBox replaceSentences = new CheckBox(activity);
        if (!retry && session.targetLanguage != null) {
            replaceSentences.setText("Dịch lại các câu tự động");
            sentenceFields.addView(replaceSentences);
        }

        boolean supported = ContextModelStore.supported();
        AlertDialog dialog = activity.sheet(retry ? "Dịch tiếp" : "Dịch transcript", form)
                .setNegativeButton("Đóng", null).setPositiveButton("Dịch", null).create();
        activity.showSheet(dialog);
        Button submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        android.widget.ImageButton cancelInstall = PlayerAppearance.taskCancelButton(submit.getContext());
        LinearLayout buttonBar = (LinearLayout) submit.getParent();
        int touchSize = Math.round(PlayerAppearance.MIN_TOUCH_DP
                * submit.getResources().getDisplayMetrics().density);
        buttonBar.addView(cancelInstall, buttonBar.indexOfChild(submit) + 1,
                new LinearLayout.LayoutParams(touchSize, touchSize));
        Runnable refresh = () -> {
            boolean useM2m = sentenceEngine.getSelectedItemPosition() == 1;
            sentenceModelStatus.setText(useM2m
                    ? (supported ? models.m2mStatus() : "M2M100 cần Android ARM64.")
                    : "ML Kit · Hai ngôn ngữ khác tiếng Anh được dịch qua tiếng Anh.");
            boolean installing = useM2m && models.m2mDownloading;
            submit.setVisibility(installing ? View.GONE : View.VISIBLE);
            cancelInstall.setVisibility(installing ? View.VISIBLE : View.GONE);
            cancelInstall.setEnabled(!session.busy && !models.m2mCancelling());
            submit.setText(useM2m && !models.m2m.installed() ? "Tải M2M100" : "Dịch");
            submit.setEnabled(!session.busy && (!useM2m || supported));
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
        cancelInstall.setOnClickListener(view -> models.toggleM2mDownload());
        submit.setOnClickListener(view -> {
            boolean useM2m = sentenceEngine.getSelectedItemPosition() == 1;
            if (session.busy || session.cues.isEmpty() || !activity.isCurrentTranslationVideo(video)) return;
            if (useM2m && !models.m2m.installed()) {
                models.toggleM2mDownload();
                return;
            }
            if (!retry) {
                activity.getPreferences(android.content.Context.MODE_PRIVATE).edit()
                        .putBoolean("sentence_engine_m2m", useM2m).apply();
            }
            settings.targetLanguage = retry ? retryTarget : codes.get(target.getSelectedItemPosition());
            settings.save(activity);
            dialog.dismiss();
            activity.showCueTranscript();
            if (retry) {
                session.retrySentenceTranslation(retryTarget, useM2m);
            } else if (useM2m) {
                session.translateWithM2m(settings.targetLanguage, session.sourceLanguage, replaceSentences.isChecked());
            } else {
                session.retranslate(settings.targetLanguage, session.sourceLanguage, replaceSentences.isChecked());
            }
        });
    }
}
