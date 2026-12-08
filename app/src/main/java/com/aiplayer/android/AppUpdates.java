package com.aiplayer.android;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.widget.Toast;

import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

final class AppUpdates {
    static final class Update {
        final long code;
        final String version;
        final String notes;
        final String action;
        final Runnable openNotes;
        final Runnable run;
        final boolean ready;

        Update(long code, String version, String notes, Runnable openNotes, String action,
               Runnable run, boolean ready) {
            this.code = code;
            this.version = version;
            this.notes = notes;
            this.openNotes = openNotes;
            this.action = action;
            this.run = run;
            this.ready = ready;
        }
    }


    private final MainActivity activity;
    private final BooleanSupplier canNotify;
    private final SharedPreferences prefs;
    private final DistributionUpdates source;
    private final boolean fromPlay;
    private Update update;
    private boolean checking;
    interface CheckStatus {
        void render(String message, String releaseUrl, Update available);
    }

    private CheckStatus manualStatus;
    private boolean resumed;
    private boolean closed;
    private boolean awaitingInstall;
    private AlertDialog dialog;
    private long notifiedCode;
    private boolean notifiedReady;

    AppUpdates(MainActivity activity, BooleanSupplier canNotify) {
        this.activity = activity;
        this.canNotify = canNotify;
        prefs = activity.getSharedPreferences("app_updates", 0);
        fromPlay = DistributionUpdates.installedFromPlay(activity);
        source = fromPlay ? new PlayUpdates(activity, this) : new GitHubUpdates(activity, this);
    }

    boolean fromPlay() {
        return fromPlay;
    }

    String channel() {
        return activity.ui(fromPlay ? "updates.channel_play" : "updates.channel_apk");
    }

    boolean automatic() {
        return prefs.getBoolean("automatic", true);
    }

    void setAutomatic(boolean enabled) {
        prefs.edit().putBoolean("automatic", enabled).apply();
        if (enabled) resume();
    }

    void resume() {
        resumed = true;
        long now = System.currentTimeMillis();
        long last = prefs.getLong("last_check", 0);
        if (automatic() && (now < last || now - last >= TimeUnit.DAYS.toMillis(1))) {
            check(false);
        } else {
            source.resume();
        }
    }

    void pause() {
        resumed = false;
    }

    void checkManually(CheckStatus status) {
        manualStatus = status;
        status.render(activity.ui("updates.checking"), null, null);
        check(true);
    }

    private void check(boolean manual) {
        if (checking) return;
        checking = true;
        if (!manual) prefs.edit().putLong("last_check", System.currentTimeMillis()).apply();
        source.check();
    }

    void checked(Update result, String error) {
        checked(result, error, null, null, null);
    }

    void checked(Update result, String error, String summary, String published, String url) {
        if (closed) return;
        checking = false;
        CheckStatus status = manualStatus;
        manualStatus = null;
        if (error == null) {
            long now = System.currentTimeMillis();
            prefs.edit().putLong("last_check", now).putLong("last_successful_check", now).apply();
            update = result;
        }
        if (status == null) return;
        StringBuilder details = new StringBuilder();
        if (error != null) details.append(error);
        else if (result == null) details.append(summary);
        else details.append(result.ready ? activity.ui("updates.ready_install") : activity.ui("updates.available"));
        if (result != null) {
            details.append('\n').append(activity.ui("updates.installed")).append(" · ").append(BuildConfig.VERSION_NAME)
                    .append(" · ").append(activity.ui("updates.build")).append(' ').append(BuildConfig.VERSION_CODE);
        }
        if (published != null) details.append("\nGitHub · ").append(published);
        else if (result != null) details.append("\n").append(result.version);
        if (result != null && result.run == null) details.append('\n').append(activity.ui("updates.debug_hint"));
        long lastSuccess = prefs.getLong("last_successful_check", 0);
        if (lastSuccess > 0) {
            String time = new java.text.SimpleDateFormat("HH:mm · dd/MM/yyyy", java.util.Locale.getDefault())
                    .format(new java.util.Date(lastSuccess));
            details.append('\n').append(activity.ui(error == null ? "updates.checked_at" : "updates.last_success"))
                    .append(" · ").append(time);
        }
        status.render(details.toString(), url, result);
    }

    void ready(Update result) {
        if (!closed) update = result;
    }

    void clear() {
        update = null;
        notifiedCode = 0;
    }

    void message(String text) {
        if (!closed && resumed) Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    void maybeNotify() {
        if (!resumed || update == null || dialog != null) return;
        if (awaitingInstall && update.ready && activity.hasWindowFocus() && activity.canInstallAppUpdate()) {
            awaitingInstall = false;
            show(update);
            return;
        }
        if (!automatic()) return;
        if (notifiedCode == update.code && notifiedReady == update.ready) return;
        long remaining = prefs.getLong("snooze_until", 0) - System.currentTimeMillis();
        if (prefs.getLong("snooze_code", 0) == update.code
                && remaining > 0 && remaining <= TimeUnit.DAYS.toMillis(7)) return;
        if (canNotify.getAsBoolean()) show(update);
    }

    void showAvailable(Update item) {
        if (resumed && update != null && update.code == item.code) show(update);
    }

    private void show(Update item) {
        if (dialog != null) return;
        notifiedCode = item.code;
        notifiedReady = item.ready;
        dialog = new AlertDialog.Builder(activity)
                .setTitle(item.ready ? activity.ui("updates.ready") : activity.ui("updates.available"))
                .setMessage(item.run == null ? item.version + "\n\n" + activity.ui("updates.debug_hint") : item.version)
                .setPositiveButton(item.action, (d, w) -> {
                    if (item.run == null) return;
                    if (item.ready && !activity.canInstallAppUpdate()) {
                        message(activity.ui("updates.finish_work"));
                        return;
                    }
                    if (fromPlay && !item.ready) awaitingInstall = true;
                    item.run.run();
                })
                .setNegativeButton(activity.ui("common.later"), (d, w) -> snooze(item))
                .setNeutralButton(activity.ui("updates.changes"), null)
                .create();
        dialog.setOnCancelListener(d -> snooze(item));
        dialog.setOnDismissListener(d -> dialog = null);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            if (item.openNotes != null) item.openNotes.run();
            else dialog.setMessage(item.notes.trim().isEmpty()
                    ? activity.ui("updates.no_notes") : item.notes);
        });
    }

    private void snooze(Update item) {
        notifiedCode = 0;
        prefs.edit().putLong("snooze_code", item.code)
                .putLong("snooze_until", System.currentTimeMillis() + TimeUnit.DAYS.toMillis(7))
                .apply();
    }

    boolean isResumed() {
        return resumed && !closed;
    }

    void close() {
        closed = true;
        if (dialog != null) dialog.dismiss();
        source.close();
    }
}
