package com.aiplayer.android;

enum TelegramModelState {
    UNSUPPORTED("models.requires_arm64", 0xffb43b36),
    MISSING("models.not_downloaded", 0xff888888),
    INSTALLING("telegram.downloading_translation_model", 0xff448aff),
    UNLOADED("telegram.model_unloaded", 0xff888888),
    LOADING("telegram.model_loading", 0xffed9516),
    READY("models.added_ready", 0xff20a664),
    TRANSLATING("task.translating", 0xff448aff),
    FAILED("telegram.model_failed", 0xffd44b44);

    final String label;
    final int color;

    TelegramModelState(String label, int color) {
        this.label = label;
        this.color = color;
    }

    static TelegramModelState resolve(boolean supported, boolean installing, boolean installed,
                                      boolean failed, boolean loaded, boolean ready, boolean busy) {
        if (!supported) return UNSUPPORTED;
        if (installing) return INSTALLING;
        if (!installed) return MISSING;
        if (failed) return FAILED;
        if (!loaded) return UNLOADED;
        if (!ready) return LOADING;
        return busy ? TRANSLATING : READY;
    }
}
