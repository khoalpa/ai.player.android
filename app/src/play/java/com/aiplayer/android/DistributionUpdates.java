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
    private static final AppUpdateOptions FLEXIBLE = AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE);
    private static final String ERROR = "Không thể kiểm tra cập nhật qua Google Play. Hãy thử lại.";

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
                        if (result.getResultCode() != Activity.RESULT_CANCELED) ui.message(ERROR);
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
                        ui.message("Tải bản cập nhật thất bại. Hãy thử lại.");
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
                ui.checked(null, "Google Play đang xử lý bản cập nhật.");
            } else if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                    && versionCode > BuildConfig.VERSION_CODE
                    && info.isUpdateTypeAllowed(FLEXIBLE)) {
                ui.checked(update(versionCode, false), null);
            } else if (info.updateAvailability() == UpdateAvailability.UPDATE_NOT_AVAILABLE) {
                ui.checked(null, null, "Google Play chưa có bản cập nhật cho thiết bị này.", null, null);
            } else {
                ui.checked(null, ERROR);
            }
        }).addOnFailureListener(error -> ui.checked(null, ERROR));
    }

    private AppUpdates.Update update(int code, boolean ready) {
        return new AppUpdates.Update(code, "Bản dựng " + code, "", this::openReleaseNotes,
                ready ? "Khởi động lại để cập nhật" : "Cập nhật",
                ready ? () -> manager.completeUpdate().addOnFailureListener(
                        error -> ui.message("Không thể cài bản cập nhật. Hãy thử lại."))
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
                ui.message("Không thể mở trang AI Player trên Google Play.");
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
                ui.message("Google Play đã đổi phiên bản khả dụng. Hãy kiểm tra lại.");
                return;
            }
            if (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE
                    && info.isUpdateTypeAllowed(FLEXIBLE) && manager.startUpdateFlowForResult(info, launcher, FLEXIBLE)) {
                versionCode = expectedCode;
                trackDownload(true);
                ui.clear();
                return;
            }
            ui.message(ERROR);
        }).addOnFailureListener(error -> ui.message(ERROR));
    }

    private void trackDownload(boolean started) {
        prefs.edit().putInt("play_download_version", started ? versionCode : 0).apply();
    }

    void close() {
        closed = true;
        manager.unregisterListener(listener);
    }
}
