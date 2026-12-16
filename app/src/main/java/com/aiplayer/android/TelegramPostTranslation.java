package com.aiplayer.android;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import com.google.android.gms.tasks.TaskCompletionSource;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** On-device translation of Telegram captions. */
final class TelegramPostTranslation {
    // Keep line breaks, visible URLs, tags, mentions and emoji sequences out of the model.
    private static final Pattern PROTECTED = Pattern.compile(
            SlangNormalizer.PROTECTED.pattern()
            + "|\\R|[0-9#*]\\uFE0F?\\u20E3|[\\p{So}\\uFE0F\\u200D\\x{1F3FB}-\\x{1F3FF}"
            + "\\x{E0020}-\\x{E007F}]+");

    private final SharedPreferences cache;
    // Queue state is confined to the main thread. Native release and prepare share one worker.
    private final java.util.concurrent.ExecutorService worker =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private Task<Void> preparation;
    private Runnable changed = () -> {};
    private M2mModelStore failed;
    private final ArrayDeque<Job> pending = new ArrayDeque<>();
    private Job running;
    private M2mTranslation engine;
    private M2mModelStore loaded;

    static final class Job {
        final TaskCompletionSource<String> result = new TaskCompletionSource<>();
        final String url, text, source, target;
        final M2mModelStore model;
        final SlangDictionaryStore.Snapshot slang;
        boolean cancelled, partial, succeeded, missingPacks, usedPrimary, usedBackup;

        void accepted() {
            succeeded = true;
            if (fallback != null && fallback.lastMl) usedBackup = true;
            else usedPrimary = true;
        }
        boolean batchEnabled = true;
        TranslationFallback fallback;
        int done, total, offset, retries;
        String preview = "";
        Runnable update = () -> {};
        final long created = android.os.SystemClock.elapsedRealtime();

        void log(String stage, long start) {
            android.util.Log.d("TelegramTranslation", stage + " " + done + "/" + total
                    + " ms=" + (android.os.SystemClock.elapsedRealtime() - start) + " retries=" + retries);
        }
        Exception failure;

        Job(String url, String text, String source, String target, M2mModelStore model) {
            this.url = url;
            this.text = text;
            this.source = source;
            this.target = target;
            this.model = model;
            this.slang = SlangDictionaryStore.snapshot(model.app);
        }

        Task<String> task() { return result.getTask(); }
    }

    private LanguageIdentifier identifier;
    private boolean closed;

    private final OfflineModels offline;

    TelegramPostTranslation(Context context, OfflineModels offline) {
        this.offline = offline;
        cache = context.getSharedPreferences("telegram_post_translation_vi", Context.MODE_PRIVATE);
    }

    Task<String> identify(String text) {
        String sample = PROTECTED.matcher(text).replaceAll(" ").trim();
        if (identifier == null) identifier = LanguageIdentification.getClient();
        return identifier.identifyLanguage(sample);
    }

    static boolean hasText(String text) {
        return PROTECTED.matcher(text).replaceAll(" ").codePoints().anyMatch(Character::isLetter);
    }

    static String supportedCode(String language) {
        String code = LanguageUtils.normalizeLanguage(language, null);
        return "auto".equals(code) ? null : code;
    }

    M2mModelStore selected(String source, String target) {
        return offline.defaults.translation(ModelPreferences.Task.TELEGRAM, offline, source, target);
    }

    String selectedSource(String url, String text) {
        return supportedCode(cachedValue("source:" + url, text));
    }

    void selectSource(String url, String text, String source) {
        cache.edit().putString("source:" + url, fingerprint(text) + "\n" + source).apply();
    }

    String selectedSpeechLanguage(String url, String text) {
        return cachedValue("speech:" + url, text);
    }

    void selectSpeechLanguage(String url, String text, String language) {
        cache.edit().putString("speech:" + url, fingerprint(text) + "\n" + language).apply();
    }

    String cached(String url, String text, String source, String target, M2mModelStore model) {
        String signature = SlangDictionaryStore.snapshot(model.app).signature;
        return cachedValue(key(model.id + ":" + signature, url, source, target), text);
    }

    static String key(String modelId, String url, String source, String target) {
        return modelId + ":translation:" + target + ":" + source + ":" + url;
    }

    void delete(String url) {
        SharedPreferences.Editor editor = cache.edit();
        for (String k : cache.getAll().keySet()) {
            if (k.endsWith(":" + url) && !k.startsWith("source:") && !k.startsWith("speech:")) editor.remove(k);
        }
        editor.apply();
    }

    private void save(Job job, String value) {
        String k = key(resultModel(job.model.id, job.usedBackup) + ":" + job.slang.signature,
                job.url, job.source, job.target);
        String entry = fingerprint(job.text) + "\n" + value;
        SharedPreferences.Editor editor = cache.edit();
        java.util.Map<String, ?> entries = cache.getAll();
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (String old : entries.keySet()) {
            if (old.startsWith("time/") || old.startsWith("speech:") || old.startsWith("source:") || old.equals(k)) continue;
            if (old.contains(":translation:")) keys.add(old);
            else editor.remove(old);
        }
        keys.sort(java.util.Comparator.comparingLong(old -> -cache.getLong("time/" + old, 0)));
        final int maxChars = 500_000;
        int chars = k.length() + entry.length();
        for (String old : keys) {
            chars += old.length() + entries.get(old).toString().length();
            if (chars > maxChars) editor.remove(old).remove("time/" + old);
        }
        if (entry.length() + k.length() <= maxChars) editor.putString(k, entry).putLong("time/" + k, System.currentTimeMillis());
        editor.apply();
    }

    private String cachedValue(String key, String text) {
        String stored = cache.getString(key, "");
        String prefix = fingerprint(text) + "\n";
        return stored.startsWith(prefix) ? stored.substring(prefix.length()) : null;
    }

    Job translate(String url, String text, String source, String target, M2mModelStore model) {
        Job job = new Job(url, text, source, target, model);
        if (closed) job.result.setException(new java.util.concurrent.CancellationException());
        else {
            pending.addLast(job);
            pump();
        }
        return job;
    }

    void observe(Runnable observer) { changed = observer; }

    M2mModelStore current() { return loaded != null ? loaded : failed; }

    boolean translating() { return running != null; }

    static String resultModel(String requested, boolean fallback) {
        return fallback ? ModelPreferences.ML : requested;
    }

    boolean ready() {
        return preparation != null && preparation.isSuccessful() && engine.availableAfterPreparation();
    }

    boolean loading() { return preparation != null && !preparation.isComplete(); }

    boolean failed() { return failed != null; }

    void retryModel(M2mModelStore model) {
        if (failed == model) failed = null;
    }

    void preload(M2mModelStore model) {
        if (!closed && running == null && ContextModelStore.supported() && offline.readyForTranslation(model)) {
            prepare(model);
        }
    }

    private Task<Void> prepare(M2mModelStore model) {
        if (loaded != model || (!loading() && !ready())) {
            release();
            loaded = model;
            engine = new M2mTranslation(loaded, worker);
            preparation = engine.prepare();
            preparation.addOnCompleteListener(done -> {
                if (done != preparation) return;
                if (!done.isSuccessful()) {
                    release();
                    failed = model;
                }
                changed.run();
            });
        }
        changed.run();
        return preparation;
    }

    private void pump() {
        if (closed || running != null) return;
        Job job = pending.pollFirst();
        if (job == null) {
            changed.run();
            return;
        }
        running = job;
        job.log("queue", job.created);
        long preparing = android.os.SystemClock.elapsedRealtime();
        if (!job.model.ml && TranslationFallback.enabled(job.model.app, job.source, job.target)) {
            TranslationFallback route = new TranslationFallback(job.model.app, job.source, job.target, job.slang);
            job.fallback = route;
            route.changed = () -> job.update.run();
            boolean available = offline.readyForTranslation(job.model) && failed != job.model;
            Task<Void> load = available ? route.limit(prepare(job.model), 60_000) : Tasks.forResult(null);
            M2mTranslation primary = engine;
            load.continueWithTask(done -> {
                if (job.cancelled || done.isCanceled()) return Tasks.<String>forCanceled();
                route.skipPrimary = !available || !done.isSuccessful();
                if (available && !done.isSuccessful() && engine == primary) release();
                return translateText(job, part -> route.translate(part,
                        () -> primary.translateWithSlang(job.source, job.target, part, job.slang), this::release), job.text);
            }).addOnCompleteListener(result -> finish(job, result));
            return;
        }
        if (!offline.readyForTranslation(job.model)) {
            finish(job, Tasks.forException(new IllegalStateException("Model unavailable")));
            return;
        }
        Task<Void> ready = prepare(job.model);
        M2mTranslation session = engine;
        ready.addOnCompleteListener(done -> job.log("prepare", preparing));
        ready.onSuccessTask(ignored -> job.cancelled ? Tasks.<String>forCanceled()
                : translateText(job, part -> session.translateWithSlang(job.source, job.target, part, job.slang), job.text))
                .addOnCompleteListener(result -> finish(job, result));
    }

    private void finish(Job job, Task<String> result) {
        if (running != job) return;
        if (job.fallback != null) job.fallback.close();
        job.log("total", job.created);
        running = null;
        if (result.isSuccessful() && job.succeeded) {
            if (!job.partial && !(job.usedPrimary && job.usedBackup)) save(job, result.getResult());
            job.result.setResult(result.getResult());
        } else {
            if (job.model.ml || job.missingPacks) {
                if (loaded == job.model) release();
            } else if (!ready() && offline.readyForTranslation(job.model)) {
                release();
                failed = job.model;
            } else if (TelegramTranslationText.memoryError(result.getException())) release();
            Exception error = result.getException() == null ? job.failure : result.getException();
            job.result.setException(error == null ? new IllegalStateException("Translation failed") : error);
        }
        pump();
    }

    static boolean releaseOnCancel(boolean mlKit) {
        return mlKit;
    }

    void cancel(Job job) {
        if (job == null || job.cancelled || job.task().isComplete()) return;
        job.cancelled = true;
        if (job.fallback != null) job.fallback.close();
        if (running == job) {
            // Only ONNX can reset an active inference and reuse its session.
            if (loaded == job.model && releaseOnCancel(loaded.ml)) release();
            else if (ready() && job.total > 0 && loaded == job.model) engine.recoverAfterTimeout();
            running = null;
        } else pending.remove(job);
        job.result.trySetException(new java.util.concurrent.CancellationException());
        pump();
    }

    private void release() {
        if (engine != null) engine.close();
        engine = null;
        loaded = null;
        preparation = null;
        failed = null;
    }

    void reset(boolean keepModel) {
        while (!pending.isEmpty()) cancel(pending.getLast());
        cancel(running);
        if (!keepModel) release();
        changed.run();
    }

    private interface Engine { Task<String> translate(String text); }

    private static void plan(java.util.List<int[]> spans, String text, int start, int end) {
        while (start < end && text.charAt(start) <= ' ') start++;
        while (end > start && text.charAt(end - 1) <= ' ') end--;
        String part = text.substring(start, end);
        if (part.codePoints().noneMatch(Character::isLetter)) return;
        if (part.length() > 240) {
            int mid = start + TelegramTranslationText.boundary(part, 0);
            plan(spans, text, start, mid);
            plan(spans, text, mid, end);
        } else spans.add(new int[]{start, end});
    }

    private Task<String> translateText(Job job, Engine translator, String text) {
        Matcher matcher = PROTECTED.matcher(text);
        java.util.List<int[]> spans = new java.util.ArrayList<>();
        int start = 0;
        while (matcher.find()) {
            plan(spans, text, start, matcher.start());
            start = matcher.end();
        }
        plan(spans, text, start, text.length());
        job.total = spans.size();
        job.update.run();
        StringBuilder output = new StringBuilder();
        Task<Void> chain = Tasks.forResult(null);
        int cursor = 0;
        for (int i = 0; i < spans.size(); i++) {
            int[] span = spans.get(i);
            String prefix = text.substring(cursor, span[0]);
            String first = text.substring(span[0], span[1]);
            int[] next = i + 1 < spans.size() ? spans.get(i + 1) : null;
            String gap = next == null ? "" : text.substring(span[1], next[0]);
            String second = next == null ? "" : text.substring(next[0], next[1]);
            boolean pair = TelegramTranslationText.pair(first, gap, second);
            if (pair) i++;
            cursor = pair ? next[1] : span[1];
            int end = cursor;
            chain = chain.onSuccessTask(ignored -> {
                if (job.cancelled) return Tasks.forCanceled();
                long began = android.os.SystemClock.elapsedRealtime();
                Task<String> task = pair && job.batchEnabled
                        ? translatePair(job, translator, first, gap, second)
                        : translateSeparate(job, translator, first, gap, pair ? second : "");
                return task.onSuccessTask(value -> {
                    if (job.cancelled) return Tasks.forCanceled();
                    output.append(prefix).append(value);
                    job.done += pair ? 2 : 1;
                    job.preview = output.toString();
                    job.offset = end;
                    job.log("segment", began);
                    job.update.run();
                    return Tasks.<Void>forResult(null);
                });
            });
        }
        String tail = text.substring(cursor);
        return chain.onSuccessTask(ignored -> Tasks.forResult(output.append(tail).toString()));
    }

    private boolean missingPacks(Job job) {
        job.missingPacks = job.model.ml
                ? loaded == job.model && engine != null && engine.missingMlPacks()
                : job.fallback != null && job.fallback.skipPrimary && job.fallback.missing;
        return job.missingPacks;
    }

    private Task<String> translatePair(Job job, Engine translator, String first, String gap, String second) {
        return translator.translate(first + " " + second).continueWithTask(result -> {
            if (job.cancelled) return Tasks.forCanceled();
            if (missingPacks(job) || TelegramTranslationText.memoryError(result.getException())) return result;
            String value = result.isSuccessful() ? TelegramTranslationText.restorePair(result.getResult(), gap) : null;
            if (value != null) {
                job.accepted();
                return Tasks.forResult(value);
            }
            job.batchEnabled = false;
            return translateSeparate(job, translator, first, gap, second);
        });
    }

    private Task<String> translateSeparate(Job job, Engine translator, String first, String gap, String second) {
        Task<String> left = fragment(job, translator, first, 0);
        if (second.isEmpty()) return left;
        return left.onSuccessTask(a -> fragment(job, translator, second, 0)
                .onSuccessTask(b -> Tasks.forResult(a + gap + b)));
    }

    private Task<String> fragment(Job job, Engine translator, String text, int depth) {
        if (job.cancelled) return Tasks.forCanceled();
        int boundary = TelegramTranslationText.boundary(text, depth);
        if (text.length() > 240 && boundary > 0) return split(job, translator, text, boundary, depth);
        return translator.translate(text).continueWithTask(result -> {
            if (job.cancelled) return Tasks.forCanceled();
            if (result.isSuccessful() && !result.getResult().trim().isEmpty()) {
                job.accepted();
                return Tasks.forResult(result.getResult());
            }
            job.failure = result.getException();
            if (missingPacks(job)) return result;
            if (TelegramTranslationText.memoryError(job.failure)) return Tasks.forException(job.failure);
            if (boundary > 0 && depth == 0 && job.retries < 1) {
                job.retries++;
                return split(job, translator, text, boundary, depth);
            }
            job.partial = true;
            return Tasks.forResult(text);
        });
    }

    private Task<String> split(Job job, Engine translator, String text, int at, int depth) {
        String left = text.substring(0, at).trim();
        String right = text.substring(at).trim();
        return fragment(job, translator, left, depth + 1).onSuccessTask(first ->
                fragment(job, translator, right, depth + 1).onSuccessTask(second ->
                        Tasks.forResult(first + " " + second)));
    }

    static String fingerprint(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    void close() {
        closed = true;
        if (identifier != null) identifier.close();
        reset(false);
        worker.shutdown();
    }
}
