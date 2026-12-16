package com.aiplayer.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.TaskCompletionSource;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

// One language pair per job. All callbacks run on the main looper.
final class TranslationFallback {
    static SharedPreferences prefs(Context app) {
        return app.getSharedPreferences(AppSettings.PREFS, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context app, String source, String target) {
        return app != null && source != null && target != null && !source.equals(target)
                && prefs(app).getBoolean("mlFallback", true)
                && TranslateLanguage.fromLanguageTag(source) != null
                && TranslateLanguage.fromLanguageTag(target) != null;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final String source, target;
    private final boolean download;
    private final SlangDictionaryStore.Snapshot slang;
    private Translator client;
    private Task<Void> preparation;
    private boolean closed;
    private final java.util.Map<Runnable, Runnable> pending = new java.util.HashMap<>();
    boolean skipPrimary, used, lastMl, missing;
    Runnable changed = () -> {};

    TranslationFallback(Context app, String source, String target) {
        this(app, source, target, SlangDictionaryStore.snapshot(app));
    }

    TranslationFallback(Context app, String source, String target, SlangDictionaryStore.Snapshot slang) {
        this.slang = slang;
        this.source = TranslateLanguage.fromLanguageTag(source);
        this.target = TranslateLanguage.fromLanguageTag(target);
        download = prefs(app).getBoolean("mlAutoDownload", false);
    }

    <T> Task<T> limit(Task<T> operation, long millis) {
        TaskCompletionSource<T> result = new TaskCompletionSource<>();
        Runnable deadline = new Runnable() {
            @Override public void run() {
                pending.remove(this);
                result.trySetException(new TimeoutException());
            }
        };
        pending.put(deadline, () -> result.trySetException(new CancellationException()));
        main.postDelayed(deadline, millis);
        operation.addOnCompleteListener(done -> {
            pending.remove(deadline);
            main.removeCallbacks(deadline);
            if (closed || done.isCanceled()) result.trySetException(new CancellationException());
            else if (done.isSuccessful()) result.trySetResult(done.getResult());
            else result.trySetException(done.getException());
        });
        return result.getTask();
    }

    Task<String> translate(String text, Supplier<Task<String>> primary, Runnable release) {
        lastMl = false;
        if (closed) return Tasks.forCanceled();
        if (skipPrimary) return backup(text);
        long started = android.os.SystemClock.elapsedRealtime();
        Task<String> attempt;
        try {
            attempt = primary.get();
        } catch (RuntimeException error) {
            attempt = Tasks.forException(error);
        }
        return limit(attempt, 60_000).continueWithTask(done -> {
            if (closed || done.isCanceled() || done.getException() instanceof CancellationException)
                return Tasks.forCanceled();
            if (done.isSuccessful() && valid(done.getResult())) return done;
            String reason = done.isSuccessful() ? "empty" : done.getException().getClass().getSimpleName();
            long switching = android.os.SystemClock.elapsedRealtime();
            if (shouldRelease(done.getException())) {
                skipPrimary = true;
                release.run();
            }
            Task<String> fallback = backup(text);
            fallback.addOnCompleteListener(result -> {
                if (closed || result.isCanceled()) return;
                android.util.Log.i("TranslationFallback", "M2M100=" + reason
                        + " primaryMs=" + (switching - started)
                        + " mlKitMs=" + (android.os.SystemClock.elapsedRealtime() - switching)
                        + " success=" + result.isSuccessful());
            });
            return fallback;
        });
    }

    static boolean valid(String text) {
        return text != null && !text.trim().isEmpty();
    }

    static boolean shouldRelease(Throwable error) {
        return error instanceof TimeoutException || TelegramTranslationText.memoryError(error);
    }

    static boolean hasPacks(java.util.Set<String> installed, String from, String to) {
        return ("en".equals(from) || installed.contains(from))
                && ("en".equals(to) || installed.contains(to));
    }

    private Task<Void> checkPacks() {
        return RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel.class)
                .onSuccessTask(models -> {
                    java.util.Set<String> installed = new java.util.HashSet<>();
                    for (TranslateRemoteModel model : models) installed.add(model.getLanguage());
                    missing = !hasPacks(installed, source, target);
                    if (missing) return Tasks.forException(new IllegalStateException("Missing ML Kit pack"));
                    return Tasks.forResult(null);
                });
    }

    Task<String> backup(String text) {
        if (closed) return Tasks.forCanceled();
        lastMl = true;
        changed.run();
        if (client == null) {
            client = Translation.getClient(new TranslatorOptions.Builder()
                    .setSourceLanguage(source).setTargetLanguage(target).build());
            preparation = download ? limit(client.downloadModelIfNeeded(), 120_000) : limit(checkPacks(), 10_000);
        }
        return preparation.onSuccessTask(ignored -> closed ? Tasks.<String>forCanceled()
                : limit(client.translate(slang.normalize(source, text)), 30_000)).continueWithTask(done -> {
            if (closed || done.isCanceled()) return Tasks.forCanceled();
            if (!done.isSuccessful()) {
                Exception error = done.getException();
                if (error instanceof com.google.mlkit.common.MlKitException
                        && ((com.google.mlkit.common.MlKitException) error).getErrorCode()
                        == com.google.mlkit.common.MlKitException.NOT_FOUND) missing = true;
                return Tasks.forException(error);
            }
            if (!valid(done.getResult())) return Tasks.forException(new IllegalStateException("ML Kit"));
            used = true;
            return done;
        });
    }

    void close() {
        closed = true;
        for (java.util.Map.Entry<Runnable, Runnable> entry : pending.entrySet()) {
            main.removeCallbacks(entry.getKey());
            entry.getValue().run();
        }
        pending.clear();
        if (client != null) client.close();
    }
}
