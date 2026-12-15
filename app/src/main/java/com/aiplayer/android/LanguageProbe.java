package com.aiplayer.android;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/** One detection request per player. Only the worker reads active off the UI thread. */
final class LanguageProbe {
    private static final long TIMEOUT_MS = 60_000L;
    private final Executor worker;
    private final Executor ui;
    private final Consumer<Runnable> schedule;
    private final Consumer<Runnable> unschedule;
    private final Map<String, String> transientResults = new HashMap<>();
    private volatile Request active;
    private String failedTrack;

    LanguageProbe(android.os.Handler main) {
        this(SpeechLanguage.worker, main::post, task -> main.postDelayed(task, TIMEOUT_MS), main::removeCallbacks);
    }

    LanguageProbe(Executor worker, Executor ui, Consumer<Runnable> schedule, Consumer<Runnable> unschedule) {
        this.worker = worker;
        this.ui = ui;
        this.schedule = schedule;
        this.unschedule = unschedule;
    }

    boolean running() { return active != null; }
    boolean failed(String key) { return key.equals(failedTrack); }
    void clearFailure() { failedTrack = null; }
    String cached(String key) { return transientResults.get(key); }

    void reset() {
        cancel();
        clearFailure();
        transientResults.clear();
    }

    private void cancel() {
        Request previous = active;
        active = null;
        if (previous != null) unschedule.accept(previous);
    }

    void start(String key, boolean transientOnly, Function<BooleanSupplier, String> detect, Consumer<String> done) {
        cancel();
        clearFailure();
        Request request = new Request(key, transientOnly, done);
        active = request;
        schedule.accept(request);
        worker.execute(() -> {
            if (active != request) return;
            String result = detect.apply(() -> active != request);
            if (active == request) ui.execute(() -> request.complete(result));
        });
    }

    private final class Request implements Runnable {
        final String key;
        final boolean transientOnly;
        final Consumer<String> done;

        Request(String key, boolean transientOnly, Consumer<String> done) {
            this.key = key;
            this.transientOnly = transientOnly;
            this.done = done;
        }

        @Override public void run() { complete(null); }

        void complete(String result) {
            // A timeout or video change may win after the worker posts its result.
            if (active != this) return;
            cancel();
            if (result == null) {
                failedTrack = key;
                transientResults.remove(key);
            } else if (transientOnly) transientResults.put(key, result);
            done.accept(result);
        }
    }
}
