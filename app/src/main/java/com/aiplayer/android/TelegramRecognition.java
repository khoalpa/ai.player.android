package com.aiplayer.android;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.aiplayer.android.OriginalAudioCaptionGenerator.Callback;

/** Main-thread session shared by the Telegram header and inline audio streams. */
final class TelegramRecognition {
    private final MainActivity activity;
    private final OfflineModels models;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final OriginalAudioCaptionGenerator vosk;
    private final List<Runnable> waiting = new ArrayList<>();
    private final Runnable changed;
    private volatile int generation;
    private ModelRuntime whisperRuntime;
    private long handle; // Access only on SpeechLanguage.worker.
    private int jobs;
    private volatile int audioVersion;
    String configured;
    String source;
    String key;
    TelegramModelState state = TelegramModelState.UNLOADED;
    boolean lowMemory;

    TelegramRecognition(MainActivity activity, Runnable changed) {
        this.activity = activity;
        this.changed = changed;
        models = activity.offlineModels();
        vosk = new OriginalAudioCaptionGenerator(activity, new VoskModelStore(activity, models::recognitionRuntime));
    }

    static String resolve(String language, String preferred, String transcript, List<String> installed) {
        if ("auto".equals(language)) return null;
        if (installed.contains(preferred)) return preferred;
        if (installed.contains(transcript)) return transcript;
        return installed.isEmpty() ? VoskModelStore.downloadKey(language) : installed.get(0);
    }

    List<String> choices() {
        return "auto".equals(source) ? List.of() : models.vosk.availableModelKeys(source);
    }

    void selectLanguage(String language) {
        configured = language;
        prepareSource(language);
    }

    void prepareSource(String language) {
        source = language;
        if ("auto".equals(language)) {
            WhisperModel detector = WhisperModel.selected(activity, models.defaults);
            load(detector == null ? WhisperModel.BASE.id : detector.id);
            return;
        }
        String selected = resolve(language, models.defaults.get(ModelPreferences.Task.TELEGRAM_ASR),
                models.defaults.get(ModelPreferences.Task.TRANSCRIPT), choices());
        load(selected == null ? language : selected);
    }

    void transferChanged() { changed.run(); }

    String transferKey() { return WhisperModel.from(key) == null ? "vosk:" + key : key; }

    boolean available() {
        WhisperModel w = WhisperModel.from(key);
        return w != null ? w.installed(activity) : models.vosk.availableModelKeys(source).contains(key);
    }

    void load(String selected) {
        release();
        key = selected;
        int token = generation;
        if (!available()) {
            state = TelegramModelState.MISSING;
            changed.run();
            return;
        }
        if (activity.isSystemMemoryLow()) {
            complete(token, false, true);
            return;
        }
        state = TelegramModelState.LOADING;
        changed.run();
        WhisperModel w = WhisperModel.from(key);
        if (w == null) {
            vosk.preload(key, new Callback() {
                public boolean isCancelled() { return token != generation; }
                public void onStatus(String message) {}
                public void onCues(List<TranscriptCue> cues) {}
                public void onFinished(List<TranscriptCue> cues, String message) {
                    main.post(() -> complete(token, true, false));
                }
                public void onFailed(String message) {
                    main.post(() -> complete(token, false, TelegramTranslationText.memoryError(new Exception(message))));
                }
            });
            return;
        }
        SpeechLanguage.worker.execute(() -> {
            if (token != generation) return;
            try {
                System.loadLibrary("aiplayer_whisper");
                whisperRuntime = models.recognitionRuntime(w.id);
                whisperRuntime.begin();
                try {
                    handle = openWhisper(w.file(activity).getAbsolutePath());
                } finally {
                    whisperRuntime.finish(handle != 0);
                }
                boolean ok = handle != 0;
                main.post(() -> complete(token, ok, false));
            } catch (RuntimeException | LinkageError | OutOfMemoryError error) {
                main.post(() -> complete(token, false, TelegramTranslationText.memoryError(error)));
            }
        });
    }

    private void complete(int token, boolean success, boolean memory) {
        if (token != generation) return;
        lowMemory = memory;
        state = success ? TelegramModelState.READY : TelegramModelState.FAILED;
        changed.run();
        drain();
    }

    private void drain() {
        List<Runnable> list = new ArrayList<>(waiting);
        waiting.clear();
        for (Runnable action : list) action.run();
    }

    private void whenLoaded(Runnable action) {
        if (state == TelegramModelState.UNLOADED) load(key);
        if (state == TelegramModelState.LOADING) waiting.add(action);
        else action.run();
    }

    void detect(LanguageSample sample, String hint, Consumer<String> result) {
        whenLoaded(() -> {
            int token = generation;
            if (state != TelegramModelState.READY || WhisperModel.from(key) == null) {
                result.accept(null);
                return;
            }
            SpeechLanguage.worker.execute(() -> {
                float[] pcm = sample.samples();
                float[] score = new float[1];
                String code = token == generation && pcm != null && handle != 0
                        ? detectWhisper(handle, pcm, score) : null;
                main.post(() -> result.accept(token == generation && code != null
                        && LanguageSample.confident(score[0], code.equals(hint)) ? code : null));
            });
        });
    }

    void generate(byte[] pcm, int rate, long start, String language, Callback callback) {
        whenLoaded(() -> {
            if (callback.isCancelled()) return;
            if (state != TelegramModelState.READY || WhisperModel.from(key) != null || !language.equals(source)) {
                callback.onFailed(activity.ui("player.buffer_asr_failed"));
                return;
            }
            int token = generation;
            int version = audioVersion;
            jobs++;
            changed.run();
            Callback tracked = new Callback() {
                public boolean isCancelled() { return token != generation || version != audioVersion || callback.isCancelled(); }
                public void onStatus(String status) {}
                public void onCues(List<TranscriptCue> cues) {}
                public void onFinished(List<TranscriptCue> cues, String status) {
                    main.post(() -> {
                        if (token != generation || version != audioVersion) return;
                        jobs--;
                        changed.run();
                        if (!isCancelled()) callback.onFinished(cues, status);
                    });
                }
                public void onFailed(String message) {
                    main.post(() -> {
                        if (token != generation || version != audioVersion) return;
                        jobs--;
                        changed.run();
                        if (!isCancelled()) callback.onFailed(message);
                    });
                }
            };
            vosk.generatePcm(pcm, rate, start, key, tracked);
        });
    }

    void cancelAudio() {
        audioVersion++;
        waiting.clear();
        jobs = 0;
        changed.run();
    }

    boolean busy() { return jobs > 0; }

    void release() {
        generation++;
        jobs = 0;
        lowMemory = false;
        state = TelegramModelState.UNLOADED;
        waiting.clear();
        vosk.releaseCachedModel(() -> {});
        SpeechLanguage.worker.execute(() -> {
            if (handle != 0) {
                freeWhisper(handle);
                whisperRuntime.release();
            }
            handle = 0;
        });
    }

    void close() {
        release();
        vosk.close();
    }

    private static native long openWhisper(String file);
    private static native void freeWhisper(long handle);
    private static native String detectWhisper(long handle, float[] pcm, float[] score);
}
