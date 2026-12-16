package com.aiplayer.android;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.google.android.gms.tasks.Task;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;


import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.function.Supplier;

final class TranslationClient {
    private static final String TAG = "SentenceTranslation";
    private static final long SLOW_SENTENCE_MS = 10_000;
    private static final long M2M_RECOVERY_MS = 10_000;
    private static final long MODEL_SETUP_MS = 180_000;

    private enum Engine {
        M2M("M2M100", 60_000),
        QWEN("Qwen", 120_000);

        final String label;
        final long sentenceTimeoutMs;

        Engine(String label, long sentenceTimeoutMs) {
            this.label = label;
            this.sentenceTimeoutMs = sentenceTimeoutMs;
        }
    }
    private static final int MAX_TRANSLATION_CACHE_ENTRIES = 2000;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern URL_LIKE = Pattern.compile("(?i)^(https?://|www\\.|[\\w.-]+\\.[a-z]{2,})(\\S*)$");

    interface Callback {
        void onTranslated(int index, String translatedText);

        default void onModelUnavailable() {}

        default void onInferenceProgress(int processed, long remaining, long elapsedMs) {}

        default void onModelPreparing(boolean preparing) {}

        default void onSentence(String engine, int index, int total, long elapsedMs) {}

        default void onProgress(int completed, int total, int cached, int skipped) {
        }

        void onFinished(int translatedCount, String status);
    }

    private final LanguageIdentifier languageIdentifier;
    private final Map<String, String> translationCache = new LinkedHashMap<String, String>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_TRANSLATION_CACHE_ENTRIES;
        }
    };
    private boolean closed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Runnable timeout;
    private Runnable slowNotice;
    private final ContextTranslationClient contextual;
    private M2mTranslation m2mEngine;
    private M2mModelStore m2mModel;
    private TranslationFallback fallback;
    boolean lowMemory;
    boolean missingBackup() { return (fallback != null && fallback.missing)
            || (m2mEngine != null && m2mEngine.missingMlPacks()); }
    boolean usedBackup() { return fallback != null && fallback.lastMl; }
    TranslationClient(ContextTranslationClient contextual) {
        this.contextual = contextual;
        languageIdentifier = contextual == null ? LanguageIdentification.getClient() : null;
    }

    void prioritizeContext(long positionMs) {
        if (contextual != null) contextual.prioritize(positionMs);
    }

    boolean usesContext() {
        return contextual != null;
    }

    String processorStatus() {
        String label = processorLabel();
        return label.isEmpty() ? "" : " · " + label;
    }

    ContextTranslationClient.AnalysisGroup analysisGroup() {
        return contextual == null ? null : contextual.analysisGroup();
    }

    int completeAnalysisGroups() {
        return contextual == null ? 0 : contextual.completeAnalysisGroups();
    }

    String liveQwenResponse() {
        return contextual == null ? null : contextual.liveResponseText();
    }

    String analysisHistory() {
        return contextual == null ? "" : contextual.analysisHistory();
    }

    String processorLabel() {
        return contextual == null ? "" : contextual.processorLabel();
    }

    void useM2m(M2mModelStore model) {
        if (m2mModel != model) translationCache.clear();
        if (m2mModel != model && m2mEngine != null) {
            m2mEngine.close();
            m2mEngine = null;
        }
        m2mModel = model;
    }

    void translateCues(AppSettings settings, List<TranscriptCue> cues,
            List<TranscriptCue> languageSample, Callback callback) {
        if (cues.isEmpty()) {
            callback.onFinished(0, UiText.label("task.translation_no_transcript"));
            return;
        }

        if (fallback != null) fallback.close();
        fallback = null;
        bounded(() -> resolveSourceLanguage(settings, languageSample), 30_000)
                .addOnSuccessListener(sourceLanguage -> {
                    if (closed) {
                        return;
                    }
                    String targetLanguage = LanguageUtils.normalizeLanguage(
                            settings.targetLanguage, AppSettings.DEFAULT_TARGET_LANGUAGE);
                    if (sourceLanguage == null || "und".equals(sourceLanguage)) {
                        callback.onFinished(0, UiText.label("task.translation_source_unknown"));
                        return;
                    }
                    if (sourceLanguage.equals(targetLanguage)) {
                        int accepted = 0;
                        for (int i = 0; i < cues.size(); i++) {
                            String source = cues.get(i).sourceText;
                            if (!normalizeCueText(source).isEmpty()) {
                                callback.onTranslated(i, source);
                                accepted++;
                            }
                        }
                        callback.onProgress(cues.size(), cues.size(), 0, accepted);
                        callback.onFinished(accepted, UiText.label("task.translation_same_language"));
                        return;
                    }
                    SlangDictionaryStore.Snapshot slang = SlangDictionaryStore.snapshot(m2mModel.app);
                    String languagePair = sourceLanguage + ">" + targetLanguage + ":" + slang.signature;
                    if (!m2mModel.supports(sourceLanguage, targetLanguage)) {
                        callback.onFinished(0, UiText.label("models.m2m_pair_unsupported"));
                        return;
                    }
                    if (!ContextModelStore.supported()) {
                        callback.onFinished(0, UiText.label("models.requires_arm64"));
                        return;
                    }
                    if (!m2mModel.ml && TranslationFallback.enabled(m2mModel.app, sourceLanguage, targetLanguage)) {
                        TranslationFallback route = new TranslationFallback(m2mModel.app, sourceLanguage, targetLanguage, slang);
                        fallback = route;
                        if (lowMemory && m2mEngine != null) {
                            m2mEngine.close();
                            m2mEngine = null;
                        }
                        route.skipPrimary = lowMemory || !m2mModel.installed();
                        if (!route.skipPrimary && m2mEngine == null) m2mEngine = new M2mTranslation(m2mModel);
                        M2mTranslation primary = m2mEngine;
                        Runnable release = () -> {
                            if (primary != null) primary.close();
                            if (m2mEngine == primary) m2mEngine = null;
                        };
                        TranslationState state = new TranslationState(cues.size(), Engine.M2M);
                        route.changed = () -> callback.onSentence("ML Kit", state.index, state.total, 0);
                        Runnable start = () -> {
                            if (closed) return;
                            callback.onModelPreparing(false);
                            translateNext(text -> route.translate(text,
                                    () -> primary.translateWithSlang(sourceLanguage, targetLanguage, text, slang), release),
                                    languagePair, cues, callback, state);
                        };
                        if (route.skipPrimary) start.run();
                        else {
                            callback.onModelPreparing(true);
                            bounded(primary::prepare, 60_000).addOnCompleteListener(done -> {
                                if (closed || done.isCanceled()) return;
                                if (!done.isSuccessful()) {
                                    release.run();
                                    route.skipPrimary = true;
                                }
                                start.run();
                            });
                        }
                        return;
                    }
                    if (!m2mModel.installed()) {
                        callback.onModelUnavailable();
                        callback.onFinished(0, UiText.label("task.translation_m2m_setup", "model", m2mModel.name));
                        return;
                    }
                    if (m2mEngine == null) m2mEngine = new M2mTranslation(m2mModel);
                    M2mTranslation engine = m2mEngine;
                    callback.onModelPreparing(true);
                    bounded(engine::prepare, MODEL_SETUP_MS).addOnSuccessListener(ignored -> {
                        if (closed) return;
                        callback.onModelPreparing(false);
                        translateNext(text -> engine.translateWithSlang(sourceLanguage, targetLanguage, text, slang),
                                languagePair, cues, callback, new TranslationState(cues.size(), Engine.M2M));
                    }).addOnFailureListener(error -> {
                        if (!closed) callback.onFinished(0, UiText.label("models.open_named_failed",
                                "name", m2mModel.name, "detail", error.getMessage()));
                    });
                })
                .addOnFailureListener(ex -> {
                    if (!closed) callback.onFinished(0, UiText.label("models.source_detection_failed", "detail", ex.getMessage()));
                });
    }

    // All listeners and timers run on the main looper, with one pending operation per client.
    private <T> Task<T> bounded(Supplier<Task<T>> operation, long timeoutMs) {
        com.google.android.gms.tasks.TaskCompletionSource<T> result =
                new com.google.android.gms.tasks.TaskCompletionSource<>();
        Runnable deadline = () -> {
            clearTimers();
            result.trySetException(new java.util.concurrent.TimeoutException("Đã quá thời gian chờ."));
        };
        timeout = deadline;
        main.postDelayed(deadline, timeoutMs);
        try {
            operation.get().addOnCompleteListener(task -> {
                if (closed || timeout != deadline) return;
                clearTimers();
                if (task.isSuccessful()) {
                    result.trySetResult(task.getResult());
                } else {
                    Exception error = task.getException();
                    result.trySetException(error == null
                            ? new java.util.concurrent.CancellationException("Bộ dịch đã hủy xử lý.") : error);
                }
            });
        } catch (RuntimeException error) {
            clearTimers();
            result.trySetException(error);
        }
        return result.getTask();
    }

    private void clearTimers() {
        if (timeout != null) main.removeCallbacks(timeout);
        if (slowNotice != null) main.removeCallbacks(slowNotice);
        timeout = null;
        slowNotice = null;
    }

    void close() {
        closed = true;
        if (fallback != null) fallback.close();
        clearTimers();
        if (contextual != null) contextual.close();
        if (m2mEngine != null) m2mEngine.close();
        if (languageIdentifier != null) languageIdentifier.close();
        translationCache.clear();
    }

    private Task<String> resolveSourceLanguage(AppSettings settings, List<TranscriptCue> cues) {
        String configured = LanguageUtils.recognitionLanguage(settings.sourceLanguage, "auto");
        if (!"auto".equals(configured)) {
            return com.google.android.gms.tasks.Tasks.forResult(configured);
        }
        StringBuilder sample = new StringBuilder();
        for (TranscriptCue cue : cues) {
            if (sample.length() > 1200) {
                break;
            }
            sample.append(cue.sourceText).append('\n');
        }
        return languageIdentifier.identifyLanguage(sample.toString())
                .onSuccessTask(language -> com.google.android.gms.tasks.Tasks.forResult(
                        LanguageUtils.normalizeLanguage(language, language)));
    }

    private void translateNext(
            java.util.function.Function<String, Task<String>> translator,
            String languagePair,
            List<TranscriptCue> cues,
            Callback callback,
            TranslationState state
    ) {
        if (closed) {
            return;
        }
        boolean chineseM2m = state.engine == Engine.M2M && !m2mModel.ml && languagePair.startsWith("zh>");
        if (state.remainingCharacters < 0) {
            state.remainingCharacters = cues.stream().map(cue -> chineseM2m
                            ? ChineseTranslationInput.normalize(cue.sourceText) : normalizeCueText(cue.sourceText))
                    .filter(this::shouldTranslateText).mapToLong(String::length).sum();
        }
        while (!closed && state.index < cues.size()) {
            if (fallback != null) fallback.lastMl = false;
            int index = state.index;
            String sourceText = cues.get(index).sourceText;
            String normalizedText = chineseM2m
                    ? ChineseTranslationInput.normalize(sourceText) : normalizeCueText(sourceText);
            state.index++;

            if (normalizedText.isEmpty()) {
                state.failed++;
                reportProgress(callback, state);
                continue;
            }
            if (!shouldTranslateText(normalizedText)) {
                state.skipped++;
                callback.onTranslated(index, sourceText);
                reportProgress(callback, state);
                continue;
            }

            state.remainingCharacters -= normalizedText.length();
            String cacheKey = cacheKey(languagePair, normalizedText);
            String cachedTranslation = translationCache.get(cacheKey);
            if (cachedTranslation != null) {
                state.cached++;
                callback.onInferenceProgress(0, state.remainingCharacters, 0);
                callback.onTranslated(index, cachedTranslation);
                reportProgress(callback, state);
                continue;
            }

            long started = SystemClock.elapsedRealtime();
            callback.onSentence(engineLabel(state.engine), index + 1, state.total, 0);
            if (closed) return;
            slowNotice = new Runnable() {
                @Override public void run() {
                    callback.onSentence(usedBackup() ? "ML Kit" : engineLabel(state.engine), index + 1, state.total,
                            SystemClock.elapsedRealtime() - started);
                    if (slowNotice == this) main.postDelayed(this, SLOW_SENTENCE_MS);
                }
            };
            main.postDelayed(slowNotice, SLOW_SENTENCE_MS);
            bounded(() -> translator.apply(normalizedText), fallback == null ? state.engine.sentenceTimeoutMs : 220_000)
                    .addOnSuccessListener(text -> {
                        if (closed) return;
                        boolean empty = text == null || text.trim().isEmpty();
                        logSentence(state, index, started, empty ? "empty" : "success");
                        if (empty) {
                            state.failed++;
                            callback.onInferenceProgress(0, state.remainingCharacters, 0);
                        } else {
                            if (!usedBackup()) translationCache.put(cacheKey, text);
                            state.translated++;
                            callback.onInferenceProgress(normalizedText.length(), state.remainingCharacters,
                                    SystemClock.elapsedRealtime() - started);
                            callback.onTranslated(index, text);
                        }
                        reportProgress(callback, state);
                        translateNext(translator, languagePair, cues, callback, state);
                    })
                    .addOnFailureListener(ex -> {
                        if (closed) return;
                        if (missingBackup() && (m2mModel.ml || (fallback != null && fallback.skipPrimary))) {
                            callback.onFinished(state.translated + state.cached, UiText.label("ml.missing"));
                            return;
                        }
                        if (fallback == null && ex instanceof java.util.concurrent.TimeoutException) {
                            if (state.engine == Engine.M2M && !m2mModel.ml) {
                                state.failed++;
                                state.timedOut++;
                                callback.onInferenceProgress(0, 0, 0);
                                Log.w(TAG, "engine=M2M100 sentence=" + (index + 1) + "/" + state.total
                                        + " input_chars=" + normalizedText.length()
                                        + " elapsed_ms=" + (SystemClock.elapsedRealtime() - started)
                                        + " result=timeout");
                                reportProgress(callback, state);
                                if (closed) return;
                                bounded(m2mEngine::recoverAfterTimeout, M2M_RECOVERY_MS)
                                        .addOnSuccessListener(ignored -> {
                                            if (closed) return;
                                            Log.d(TAG, "engine=M2M100 recovery=success");
                                            translateNext(translator, languagePair, cues, callback, state);
                                        })
                                        .addOnFailureListener(error -> {
                                            if (closed) return;
                                            Log.w(TAG, "engine=M2M100 recovery=failed", error);
                                            callback.onFinished(state.completed() - state.failed,
                                                    UiText.label("task.translation_m2m_recovery_failed",
                                                            "count", Integer.toString(state.timedOut)));
                                        });
                                return;
                            }
                            logSentence(state, index, started, "timeout");
                            callback.onFinished(state.completed() - state.failed,
                                    UiText.label("task.translation_sentence_timeout", "engine", state.engine.label,
                                            "number", Integer.toString(index + 1)));
                            return;
                        }
                        logSentence(state, index, started, ex.getClass().getSimpleName());
                        state.failed++;
                        callback.onInferenceProgress(0, state.remainingCharacters, 0);
                        reportProgress(callback, state);
                        translateNext(translator, languagePair, cues, callback, state);
                    });
            return;
        }
        if (closed) return;
        int completed = state.completed();
        if (state.timedOut > 0) {
            int otherFailures = state.failed - state.timedOut;
            String summary = UiText.label("task.translation_timeout_count", "count", Integer.toString(state.timedOut));
            if (otherFailures > 0) {
                summary += " · " + UiText.label("task.translation_other_failures", "count", Integer.toString(otherFailures));
            }
            callback.onFinished(completed - state.failed, summary);
            return;
        }
        String summary = UiText.label("task.offline_result",
                "translated", Integer.toString(state.translated), "total", Integer.toString(state.total),
                "cached", Integer.toString(state.cached), "skipped", Integer.toString(state.skipped));
        if (state.failed > 0) {
            summary += " · " + UiText.label("task.offline_failures", "count", Integer.toString(state.failed));
        }
        if (fallback != null && fallback.missing) summary += " · " + UiText.label("ml.missing");
        else if (fallback != null && fallback.used) summary += " · ML Kit";
        callback.onFinished(completed - state.failed, state.failed == 0 ? UiText.brief(summary) : summary);
    }

    private String engineLabel(Engine engine) {
        return engine == Engine.M2M && m2mModel != null ? m2mModel.family() : engine.label;
    }

    private void reportProgress(Callback callback, TranslationState state) {
        callback.onProgress(state.completed(), state.total, state.cached, state.skipped);
    }

    private void logSentence(TranslationState state, int index, long started, String result) {
        Log.d(TAG, "engine=" + state.engine.label + " sentence=" + (index + 1) + "/" + state.total
                + " elapsed_ms=" + (SystemClock.elapsedRealtime() - started) + " result=" + result);
    }

    private String normalizeCueText(String text) {
        if (text == null) {
            return "";
        }
        return WHITESPACE.matcher(text.trim()).replaceAll(" ");
    }

    private boolean shouldTranslateText(String text) {
        if (URL_LIKE.matcher(text).matches()) {
            return false;
        }
        boolean hasLetter = false;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) {
                hasLetter = true;
                break;
            }
        }
        return hasLetter;
    }

    private String cacheKey(String languagePair, String normalizedText) {
        return languagePair + '\u001f' + normalizedText;
    }

    private static final class TranslationState {
        long remainingCharacters = -1;
        final int total;
        final Engine engine;
        int index;
        int translated;
        int cached;
        int skipped;
        int failed;
        int timedOut;

        TranslationState(int total, Engine engine) {
            this.total = total;
            this.engine = engine;
        }

        int completed() {
            return translated + cached + skipped + failed;
        }
    }
}
