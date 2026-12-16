package com.aiplayer.android;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Handler;
import android.os.Looper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Main-thread state for model management, shared with the playback session. */
final class OfflineModels {
    enum Operation { DOWNLOADING, DELETING, DOWNLOAD_FAILED, DELETE_FAILED }

    final VoskModelStore vosk;
    final ModelDownloadBackground downloads;
    final M2mModelStore ml;
    private final java.util.Map<String, ModelRuntime> recognitionRuntime = new java.util.concurrent.ConcurrentHashMap<>();

    ModelRuntime recognitionRuntime(String key) {
        return recognitionRuntime.computeIfAbsent(key, ignored -> {
            ModelRuntime runtime = new ModelRuntime();
            runtime.changed = () -> main.post(changed);
            return runtime;
        });
    }

    private final M2mInstall mlInstall = new M2mInstall();
    final M2mModelStore m2m;
    final M2mModelStore m2mLarge;
    private final M2mInstall standardInstall = new M2mInstall();
    private final M2mInstall largeInstall = new M2mInstall();

    static final class M2mInstall {
        final java.util.Set<Runnable> observers = new java.util.HashSet<>();

        void publish() {
            for (Runnable observer : new java.util.ArrayList<>(observers)) observer.run();
        }

        boolean active;
        long bytes;
        long total = -1;
        String error;
        volatile boolean cancelled;
        boolean importing;
    }
    String voskImportLanguage;
    String voskImportStage;
    String voskDownloadLanguage;
    final Map<String, String> voskImportErrors = new HashMap<>();
    private volatile boolean recognitionCancelled;
    final Map<String, Operation> recognition = new HashMap<>();
    int recognitionPercent = -1;
    final Map<String, String> recognitionErrors = new HashMap<>();

    private final Context app;
    final WhisperTransfer whisper;
    private final ConnectivityManager connectivity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed;

    final ModelPreferences defaults;

    OfflineModels(Context context, Runnable changed) {
        app = context.getApplicationContext();
        defaults = new ModelPreferences(context);
        vosk = new VoskModelStore(context, this::recognitionRuntime);
        ml = new M2mModelStore(context, "ML Kit");
        m2m = new M2mModelStore(context);
        m2mLarge = new M2mModelStore(context, true);
        connectivity = context.getSystemService(ConnectivityManager.class);
        downloads = new ModelDownloadBackground(context, this);
        this.changed = () -> {
            downloads.stateChanged();
            changed.run();
        };
        Runnable refresh = () -> main.post(this.changed);
        for (M2mModelStore model : new M2mModelStore[]{m2mLarge, m2m})
            model.runtime.changed = refresh;
        whisper = new WhisperTransfer(SpeechLanguage.worker, main::post, this.changed);
    }

    static boolean pending(Map<String, Operation> operations) {
        return operations.containsValue(Operation.DOWNLOADING) || operations.containsValue(Operation.DELETING);
    }

    boolean pending() { return whisper.active() != null || downloads.active() || pending(recognition) || standardInstall.active || largeInstall.active; }

    M2mInstall m2mInstall(M2mModelStore model) {
        return model == ml ? mlInstall : model.large ? largeInstall : standardInstall;
    }

    boolean recognitionCancelling() {
        return recognitionCancelled;
    }

    long translationModelBytes() {
        return m2m.storedBytes() + m2mLarge.storedBytes();
    }

    boolean readyForTranslation(M2mModelStore model) {
        return !m2mInstall(model).active && model.installed();
    }

    void toggleM2mDownload(M2mModelStore model) {
        M2mInstall install = m2mInstall(model);
        if (install.active) {
            if (!install.importing && model.id.equals(downloads.model())) {
                downloads.cancel();
                return;
            }
            install.cancelled = true;
            changed.run();
            return;
        }
        if (model.installed() || !ContextModelStore.supported()) return;
        downloads.enqueue(model.id);
    }

    void importM2mFiles(M2mModelStore model, android.content.ContentResolver resolver, List<android.net.Uri> files) {
        M2mInstall install = m2mInstall(model);
        if (install.active || !ContextModelStore.supported() || files.isEmpty()) return;
        startM2mInstall(model, install, resolver, files, null);
    }

    private void startM2mInstall(M2mModelStore model, M2mInstall install,
                                 android.content.ContentResolver resolver, List<android.net.Uri> files, Network network) {
        install.importing = files != null;
        install.active = true;
        install.cancelled = false;
        install.error = null;
        install.bytes = 0;
        install.total = -1;
        install.publish();
        changed.run();
        new Thread(() -> {
            String failure = null;
            try {
                ContextModelStore.Progress progress = (bytes, total) -> main.post(() -> {
                    install.bytes = bytes;
                    install.total = total;
                    install.publish();
                    changed.run();
                });
                if (files == null) model.install(network, () -> install.cancelled, progress);
                else model.importFiles(resolver, files, () -> install.cancelled, progress);
            } catch (java.net.UnknownHostException error) {
                failure = UiText.label("models.download_host_unreachable");
            } catch (Exception error) {
                failure = error.getMessage() == null
                        ? UiText.label("models.named_download_failed", "name", model.name) : error.getMessage();
            }
            String result = failure;
            main.post(() -> {
                install.error = install.cancelled ? null : result;
                install.active = false;
                install.publish();
                changed.run();
            });
        }, model.id + "-download").start();
    }

    void deleteM2mModel(M2mModelStore model, boolean partial) {
        M2mInstall install = m2mInstall(model);
        if (install.active) return;
        try {
            if (partial) model.deletePartial();
            else {
                model.delete();
                defaults.deleted(model.id);
            }
            install.error = null;
        } catch (java.io.IOException error) {
            install.error = UiText.label("models.delete_failed");
        }
        changed.run();
    }

    void restoreDefaultSelection() {
        defaults.reset();
        downloads.setWifiOnly(false);
    }

    void cancelRecognitionInstall() {
        if (voskDownloadLanguage == null && voskImportLanguage == null) return;
        if (voskDownloadLanguage != null && ("vosk:" + voskDownloadLanguage).equals(downloads.model())) {
            downloads.cancel();
            return;
        }
        recognitionCancelled = true;
        vosk.cancel();
        changed.run();
    }

    void importVoskModel(String language, android.content.ContentResolver resolver, android.net.Uri uri,
                         java.util.function.Consumer<String> completed) {
        if (pending(recognition)) return;
        voskImportLanguage = language;
        voskImportStage = null;
        voskImportErrors.remove(language);
        recognitionCancelled = false;
        recognitionErrors.remove(language);
        recognitionPercent = -1;
        recognition.put(language, Operation.DOWNLOADING);
        changed.run();
        vosk.importModel(language, resolver, uri, new VoskModelStore.Callback() {
            @Override public boolean isCancelled() { return recognitionCancelled; }
            @Override public void onReady(org.vosk.Model model, String source) { model.close(); }
            @Override public void onStatus(String message) {}
            @Override public void onError(String message) {}
            @Override public void onModelStage(String stage) {
                main.post(() -> {
                    voskImportStage = stage;
                    changed.run();
                });
            }
            @Override public void onDownloadProgress(int percent) {
                if (percent % 5 == 0) main.post(() -> {
                    recognitionPercent = percent;
                    changed.run();
                });
            }
        }, error -> main.post(() -> {
            boolean cancelled = recognitionCancelled;
            String failure = error;
            if (failure == null && !vosk.isDownloaded(language)) {
                failure = UiText.label("models.vosk_import_failed");
            }
            if (!cancelled && failure != null) voskImportErrors.put(language, failure);
            voskImportLanguage = null;
            voskImportStage = null;
            recognition.remove(language);
            changed.run();
            if (!cancelled) completed.accept(failure);
        }));
    }

    void downloadRecognition(String language) {
        if (!pending(recognition)) downloads.enqueue("vosk:" + language);
    }

    private void startRecognitionDownload(String language, Network network) {
        if (pending(recognition)) return;
        voskImportErrors.remove(language);
        recognitionErrors.remove(language);

        voskDownloadLanguage = language;
        voskImportStage = null;
        recognitionCancelled = false;
        recognitionPercent = -1;
        recognition.put(language, Operation.DOWNLOADING);
        changed.run();
        vosk.download(language, network, new VoskModelStore.Callback() {
            @Override public boolean isCancelled() { return recognitionCancelled; }
            @Override public void onModelStage(String stage) {
                main.post(() -> {
                    voskImportStage = stage;
                    changed.run();
                });
            }
            @Override public void onDownloadProgress(int percent) {
                if (percent % 5 == 0) main.post(() -> {
                    recognitionPercent = percent;
                    changed.run();
                });
            }
            @Override public void onReady(org.vosk.Model model, String source) {
                model.close();
            }
            @Override public void onError(String message) {
                main.post(() -> recognitionErrors.put(language, message));
            }
            @Override public void onStatus(String message) {}
        }, () -> main.post(() -> {
            voskDownloadLanguage = null;
            voskImportStage = null;
            if (recognitionCancelled) recognitionErrors.remove(language);
            finish(recognition, language, recognitionErrors.containsKey(language) ? Operation.DOWNLOAD_FAILED : null);
        }));
    }

    void deleteRecognition(String language) {
        if (pending(recognition)) return;
        voskImportErrors.remove(language);
        recognitionErrors.remove(language);
        recognition.put(language, Operation.DELETING);
        changed.run();
        vosk.deleteDownloaded(language, success -> main.post(() -> {
            if (success && !vosk.isBundled(language)) defaults.deleted(language);
            finish(recognition, language, success ? null : Operation.DELETE_FAILED);
        }));
    }

    void downloadChanged() {
        standardInstall.publish();
        largeInstall.publish();
        changed.run();
    }

    List<M2mModelStore> translationModels() { return List.of(m2mLarge, m2m, ml); }

    M2mModelStore translationModel(String id) {
        for (M2mModelStore model : translationModels()) if (model.id.equals(id)) return model;
        return null;
    }

    private M2mModelStore m2mDownload(String key) {
        M2mModelStore model = translationModel(key);
        if (model == null) throw new IllegalArgumentException("Unknown translation model: " + key);
        return model;
    }

    boolean transferring(String key) {
        if (WhisperModel.from(key) != null) return whisper.active() != null;
        if (key.startsWith("vosk:")) return pending(recognition);
        return m2mInstall(m2mDownload(key)).active;
    }

    boolean downloaded(String key) {
        if (WhisperModel.from(key) != null) return WhisperModel.from(key).installed(app);
        if (key.startsWith("vosk:")) {
            String language = key.substring(5);
            return vosk.isDownloaded(language) && vosk.loadError(language) == null;
        }
        return m2mDownload(key).installed();
    }

    String downloadName(String key) {
        if (WhisperModel.from(key) != null) return WhisperModel.from(key).title;
        if (key.startsWith("vosk:")) return VoskModelStore.modelName(key.substring(5));
        return m2mDownload(key).name;
    }

    int downloadPercent(String key) {
        if (WhisperModel.from(key) != null) return whisper.percent();
        if (key.startsWith("vosk:")) return voskImportStage == null ? recognitionPercent : -1;
        M2mInstall install = m2mInstall(m2mDownload(key));
        if (install.total > 0) return (int) Math.min(99, 100 * install.bytes / install.total);
        return -1;
    }

    String downloadStatus(String key) {
        if (key.startsWith("vosk:") && voskImportStage != null) return UiText.label(voskImportStage);
        return UiText.label("models.downloading");
    }

    void importWhisper(WhisperModel model, android.net.Uri uri) {
        if (!downloads.active() && uri != null) startWhisper(model, uri, null);
    }

    private void startWhisper(WhisperModel model, android.net.Uri uri, Network network) {
        whisper.start(model, uri != null, (cancelled, progress) -> {
            try {
                SpeechLanguage.install(app, model, uri, network, cancelled, progress);
                return true;
            } catch (Exception failure) {
                if (!cancelled.getAsBoolean()) android.util.Log.w("SpeechLanguage", "Installation failed", failure);
                return false;
            }
        });
    }

    void startBackgroundDownload(String key, Network network) {
        WhisperModel detector = WhisperModel.from(key);
        if (detector != null) {
            startWhisper(detector, null, network);
            return;
        }
        if (key.startsWith("vosk:")) startRecognitionDownload(key.substring(5), network);
        else {
            M2mModelStore model = m2mDownload(key);
            startM2mInstall(model, m2mInstall(model), null, null, network);
        }
    }

    void cancelBackgroundDownload(String key) {
        if (WhisperModel.from(key) != null) {
            whisper.cancel(WhisperModel.from(key));
            return;
        }
        if (key.startsWith("vosk:")) {
            recognitionCancelled = true;
            vosk.cancel();
        } else {
            m2mInstall(m2mDownload(key)).cancelled = true;
        }
        changed.run();
    }

    private void finish(Map<String, Operation> operations, String language, Operation failure) {
        if (failure == null) operations.remove(language);
        else operations.put(language, failure);
        changed.run();
    }
}
