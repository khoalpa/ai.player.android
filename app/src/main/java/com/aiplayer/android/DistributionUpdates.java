package com.aiplayer.android;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

interface DistributionUpdates {
    static boolean installedFromPlay(Context context) {
        if (BuildConfig.DEBUG) return false;
        PackageManager manager = context.getPackageManager();
        String packageName = context.getPackageName();
        try {
            String installer = Build.VERSION.SDK_INT >= 30
                    ? manager.getInstallSourceInfo(packageName).getInstallingPackageName()
                    : legacyInstaller(manager, packageName);
            return "com.android.vending".equals(installer);
        } catch (PackageManager.NameNotFoundException | IllegalArgumentException error) {
            return false;
        }
    }

    @SuppressWarnings("deprecation") // Installer lookup on Android 8–10.
    private static String legacyInstaller(PackageManager manager, String packageName) {
        return manager.getInstallerPackageName(packageName);
    }

    void resume();
    void check();
    void close();
}
