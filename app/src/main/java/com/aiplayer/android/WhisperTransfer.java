package com.aiplayer.android;

import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** One writer for whisper.part. State belongs to the UI thread except the cancellation flag. */
final class WhisperTransfer {
    enum Result { INSTALLED, FAILED }

    interface Install {
        boolean run(BooleanSupplier cancelled, IntConsumer progress);
    }

    private final Executor worker;
    private final Executor ui;
    private final Runnable changed;
    private WhisperModel active;
    private int percent = -1;
    private volatile boolean cancelling;
    private Result importResult;

    WhisperTransfer(Executor worker, Executor ui, Runnable changed) {
        this.worker = worker;
        this.ui = ui;
        this.changed = changed;
    }

    WhisperModel active() { return active; }
    int percent() { return percent; }
    boolean cancelling() { return cancelling; }

    Result takeImportResult() {
        Result result = importResult;
        importResult = null;
        return result;
    }

    void cancel(WhisperModel model) {
        if (active == null || active != model || cancelling) return;
        cancelling = true;
        changed.run();
    }

    void start(WhisperModel model, boolean importing, Install install) {
        if (active != null) return;
        active = model;
        cancelling = false;
        percent = importing ? -1 : 0;
        changed.run();
        worker.execute(() -> {
            boolean installed = !cancelling && install.run(() -> cancelling, value -> ui.execute(() -> {
                if (cancelling || value <= percent || (percent >= 0 && value < percent + 5 && value != 99)) return;
                percent = value;
                changed.run();
            }));
            // Installation and progress are synchronous on the worker. The UI queue
            // consumes all progress before making the slot available for reuse.
            ui.execute(() -> {
                if (importing && (installed || !cancelling)) {
                    importResult = installed ? Result.INSTALLED : Result.FAILED;
                }
                active = null;
                percent = -1;
                cancelling = false;
                changed.run();
            });
        });
    }
}
