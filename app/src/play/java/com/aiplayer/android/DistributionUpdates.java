package com.aiplayer.android;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;

import com.google.android.play.core.appupdate.AppUpdateManager;
import com.google.android.play.core.appupdate.AppUpdateManagerFactory;
import com.google.android.play.core.appupdate.AppUpdateOptions;
import com.google.android.play.core.install.InstallStateUpdatedListener;
import com.google.android.play.core.install.model.AppUpdateType;
import com.google.android.play.core.install.model.InstallStatus;
import com.google.android.play.core.install.model.UpdateAvailability;

final class DistributionUpdates {
    static String channel() { return "Google Play"; }

    static boolean supportsAuthorSupport() { return false; }

    private static final AppUpdateOptions FLEXIBLE = AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE);
    private static final String ERROR = "updates.play_check_failed";

    private final MainActivity activity;
    private final AppUpdateManager manager;
    private final AppUpdates ui;
    private final ActivityResultLauncher<IntentSenderRequest> launcher;
    private final InstallStateUpdatedListener listener;
    private final SharedPreferences prefs;
    private int versionCode;
    private boolean closed;

    DistributionUpdates(MainActivity activity, AppUpdates ui) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("app_updates", 0);
        this.ui = ui;
        versionCode = prefs.getInt("play_download_version", 0);
        manager = AppUpdateManagerFactory.create(activity);
        launcher = activity.registerForActivityResult(
                new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                    if (result.getResultCode() != Activity.RESULT_OK) {
                        trackDownload(false);
                        if (result.getResultCode() != Activity.RESULT_CANCELED) ui.message(activity.ui(ERROR));
                    }
                });
        listener = state -> {
            switch (state.installStatus()) {
                case InstallStatus.DOWNLOADED:
                    if (versionCode > BuildConfig.VERSION_CODE) ui.ready(update(versionCode, true));
                    break;
                case InstallStatus.FAILED:
                case InstallStatus.CANCELED:
                    trackDownload(false);
                    ui.clear();
                    if (state.installStatus() == InstallStatus.FAILED) {
                        ui.message(activity.ui("updates.play_download_failed"));
                    }
                    break;
                default:
                    break;
            }
        };
        manager.registerListener(listener);
    }

    void resume() {
        if (prefs.getInt("play_download_version", 0) <= BuildConfig.VERSION_CODE) return;
        manager.getAppUpdateInfo().addOnSuccessListener(info -> {
            if (!closed && info.installStatus() == InstallStatus.DOWNLOADED) {
                versionCode = info.availableVersionCode();
                ui.ready(update(versionCode, true));
            } else if (!closed && (info.installStatus() == InstallStatus.UNKNOWN
                    || info.installStatus() == InstallStatus.FAILED
                    || info.installStatus() == InstallStatus.CANCELED)) {
                trackDownload(false);
            }
        });
    }

    void check() {
        manager.getAppUpdateInfo().addOnSuccessListener(info -> {
            if (closed) return;
            versionCode = info.availableVersionCode();
            if (info.installStatus() == InstallStatus.DOWNLOADED) {
                ui.checked(update(versionCode, true), null);
            } else if (info.installStatus() == InstallStatus.DOWNLOADING
                    || info.installStatus() == InstallStatus.PENDING
                    || info.installStatus() == InstallStatus.INSTALLING) {
                ui.checked(null, activity.ui("updates.play_processing"));
            } else if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                    && versionCode > BuildConfig.VERSION_CODE
                    && info.isUpdateTypeAllowed(FLEXIBLE)) {
                ui.checked(update(versionCode, false), null);
            } else if (info.updateAvailability() == UpdateAvailability.UPDATE_NOT_AVAILABLE) {
                ui.checked(null, null, activity.ui("updates.play_unavailable"), null, null);
            } else {
                ui.checked(null, activity.ui(ERROR));
            }
        }).addOnFailureListener(error -> ui.checked(null, activity.ui(ERROR)));
    }

    private AppUpdates.Update update(int code, boolean ready) {
        return new AppUpdates.Update(code, activity.ui("updates.build") + " " + code, "", this::openReleaseNotes,
                ready ? activity.ui("updates.restart") : activity.ui("updates.update"),
                ready ? () -> manager.completeUpdate().addOnFailureListener(
                        error -> ui.message(activity.ui("updates.install_failed")))
                        : () -> startUpdate(code), ready);
    }

    private void openReleaseNotes() {
        String id = activity.getPackageName();
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + id))
                    .setPackage("com.android.vending"));
        } catch (ActivityNotFoundException error) {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=" + id)));
            } catch (ActivityNotFoundException unavailable) {
                ui.message(activity.ui("updates.open_play_failed"));
            }
        }
    }

    private void startUpdate(int expectedCode) {
        manager.getAppUpdateInfo().addOnSuccessListener(info -> {
            if (closed || !ui.isResumed()) return;
            if (info.installStatus() == InstallStatus.DOWNLOADED) {
                ui.ready(update(info.availableVersionCode(), true));
                return;
            }
            if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                    && info.isUpdateTypeAllowed(FLEXIBLE) && info.availableVersionCode() != expectedCode) {
                ui.ready(update(info.availableVersionCode(), false));
                ui.message(activity.ui("updates.play_changed"));
                return;
            }
            if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                    && info.isUpdateTypeAllowed(FLEXIBLE) && manager.startUpdateFlowForResult(info, launcher, FLEXIBLE)) {
                versionCode = expectedCode;
                trackDownload(true);
                ui.clear();
                return;
            }
            ui.message(activity.ui(ERROR));
        }).addOnFailureListener(error -> ui.message(activity.ui(ERROR)));
    }

    private void trackDownload(boolean started) {
        prefs.edit().putInt("play_download_version", started ? versionCode : 0).apply();
    }

    void close() {
        closed = true;
        manager.unregisterListener(listener);
    }
}
