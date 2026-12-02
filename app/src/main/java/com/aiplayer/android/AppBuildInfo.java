package com.aiplayer.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

final class AppBuildInfo {
    final String summary;
    final String versionSummary;
    final String packageName;
    final String variant;
    final String shortCommit;
    final String sourceState;
    private final String clipboardText;

    AppBuildInfo(MainActivity activity) {
        packageName = activity.getPackageName();
        String version = BuildConfig.VERSION_NAME;
        long build = BuildConfig.VERSION_CODE;
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(packageName, 0);
            version = info.versionName;
            build = packageVersionCode(info);
        } catch (PackageManager.NameNotFoundException ignored) {
            // Use the build metadata if package inspection is unavailable.
        }
        variant = BuildConfig.DISTRIBUTION_FLAVOR.isEmpty() ? BuildConfig.BUILD_TYPE
                : BuildConfig.DISTRIBUTION_FLAVOR + " / " + BuildConfig.BUILD_TYPE;
        String commit = BuildConfig.GIT_COMMIT;
        String fullCommit = commit.isEmpty() ? activity.ui("build.unknown") : commit;
        shortCommit = commit.isEmpty() ? fullCommit : commit.substring(0, Math.min(12, commit.length()));
        switch (BuildConfig.GIT_WORKTREE) {
            case "dirty": sourceState = activity.ui("build.dirty"); break;
            case "clean": sourceState = activity.ui("build.clean"); break;
            default: sourceState = activity.ui("build.unknown"); break;
        }
        String info = activity.ui("updates.version") + ": " + version
                + "\n" + activity.ui("updates.build") + ": " + build
                + "\n" + activity.ui("build.package") + ": " + packageName
                + "\n" + activity.ui("build.variant") + ": " + variant;
        String state = "\n" + activity.ui("build.source") + ": " + sourceState;
        summary = version + (commit.isEmpty() ? "" : " · " + shortCommit);
        versionSummary = activity.ui("updates.version") + " " + version + " · " + activity.ui("updates.build") + " " + build;
        clipboardText = "AI Player\n" + info + "\nCommit: " + fullCommit + state;
    }

    @SuppressWarnings("deprecation") // Android 8 still requires PackageInfo.versionCode.
    private static long packageVersionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    boolean copy(Activity activity) {
        ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
        if (clipboard == null) return false;
        clipboard.setPrimaryClip(ClipData.newPlainText("AI Player", clipboardText));
        return true;
    }
}
