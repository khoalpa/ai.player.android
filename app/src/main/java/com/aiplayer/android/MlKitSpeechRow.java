package com.aiplayer.android;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

final class MlKitSpeechRow {
    private MlKitSpeechRow() {}

    static void observe(MainActivity activity, LinearLayout form, TextView pending, String language,
                        int index, BooleanSupplier current, IntConsumer ready) {
        pending.setVisibility(View.GONE);
        pending.setTag(MlKitSpeech.key(language));
        form.addView(pending, index);
        BooleanSupplier attached = () -> current.getAsBoolean() && pending.getParent() == form;
        Runnable poll = new Runnable() {
            @Override public void run() {
                if (!attached.getAsBoolean()) return;
                MlKitSpeech.status(activity.getApplicationContext(), language, state -> {
                    if (!attached.getAsBoolean()) return;
                    if ("models.mlkit_asr_downloading".equals(state)) {
                        MlKitSpeech.Transfer transfer = MlKitSpeech.transfer(language);
                        String progress = MlKitPackageLabel.progress(activity.ui("models.downloading"),
                                transfer == null ? 0 : transfer.getDownloaded(),
                                transfer == null ? -1 : transfer.getTotal(), activity::storageSize);
                        String text = activity.languageName(language) + "\n" + progress;
                        if (!text.contentEquals(pending.getText())) pending.setText(text);
                        pending.setVisibility(View.VISIBLE);
                        pending.postDelayed(this, 1000L);
                    } else if ("models.mlkit_asr_ready".equals(state)) {
                        int position = form.indexOfChild(pending);
                        form.removeView(pending);
                        ready.accept(position);
                    } else {
                        // Keep the slot so a later download only replaces this language.
                        pending.setVisibility(View.GONE);
                    }
                });
            }
        };
        poll.run();
    }
}