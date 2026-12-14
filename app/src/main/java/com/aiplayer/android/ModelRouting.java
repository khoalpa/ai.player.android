package com.aiplayer.android;

/** Resolves installed engines without changing the user's preference. */
final class ModelRouting {
    enum Engine { ML, SMALL, LARGE }

    private ModelRouting() {}

    static Engine translation(Engine preferred, boolean mlReady, boolean small, boolean large) {
        if (preferred == Engine.LARGE && large) return Engine.LARGE;
        if (preferred == Engine.SMALL && small) return Engine.SMALL;
        if (mlReady) return Engine.ML;
        if (small) return Engine.SMALL;
        if (large) return Engine.LARGE;
        return Engine.ML;
    }

    static boolean useBackup(String preferred, String failed, boolean installed, long now, long retryAt) {
        return installed && preferred.equals(failed) && now < retryAt;
    }
}
