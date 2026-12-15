package com.aiplayer.android;

/** Resolves installed engines without changing the user's preference. */
final class ModelRouting {
    enum Engine { SMALL, LARGE }

    private ModelRouting() {}

    static Engine translation(Engine preferred, boolean small, boolean large) {
        if (preferred == Engine.LARGE && large) return Engine.LARGE;
        if (preferred == Engine.SMALL && small) return Engine.SMALL;
        if (small) return Engine.SMALL;
        if (large) return Engine.LARGE;
        return Engine.SMALL;
    }
}
