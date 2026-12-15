package com.aiplayer.android;

// A package can be open in both Telegram and the video player.
final class ModelRuntime {
    private int opening;
    private int active;
    Runnable changed = () -> {};

    synchronized TelegramModelState state() {
        if (active > 0) return TelegramModelState.READY;
        return opening > 0 ? TelegramModelState.LOADING : TelegramModelState.UNLOADED;
    }

    synchronized void begin() {
        opening++;
        changed.run();
    }

    synchronized void finish(boolean success) {
        opening--;
        if (success) active++;
        changed.run();
    }

    synchronized void release() {
        active--;
        changed.run();
    }
}
