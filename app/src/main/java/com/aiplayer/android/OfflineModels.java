package com.aiplayer.android;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;

import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Main-thread state for model management, shared with the playback session. */
final class OfflineModels {
    enum Operation { DOWNLOADING, DELETING, DOWNLOAD_FAILED, DELETE_FAILED }

    final VoskModelStore vosk;
    final ModelDownloadBackground downloads;
    private final ContextModelStore standardModel;
    private final ContextModelStore lightModel;
    private final android.content.SharedPreferences contextPreferences;
    private ContextModelStore contextual;
    final M2mModelStore m2m;
    final M2mModelStore m2mLarge;
    private final M2mInstall standardInstall = new M2mInstall();
    private final M2mInstall largeInstall = new M2mInstall();

    static final class M2mInstall {
        boolean active;
        long bytes;
        long total = -1;
        String error;
        volatile boolean cancelled;
        boolean importing;
    }
    Operation contextOperation;
    ContextModelStore contextOperationModel;
    long contextBytes;
    long contextTotal = -1;
    private volatile boolean contextCancelRequested;
    boolean contextImporting;
    String voskImportLanguage;
    String voskImportStage;
    String voskDownloadLanguage;
    final Map<String, String> voskImportErrors = new HashMap<>();
    private volatile boolean recognitionCancelled;
    String contextError;
    final Map<String, Operation> recognition = new HashMap<>();
    final Map<String, Operation> translation = new HashMap<>();
    final Set<String> downloadedTranslations = new HashSet<>();
    boolean translationsLoaded;
    boolean translationQueryFailed;
    int recognitionPercent = -1;
    final Map<String, String> recognitionErrors = new HashMap<>();

    private final ConnectivityManager connectivity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private int translationQuery;

    final ModelPreferences defaults;

    OfflineModels(Context context, Runnable changed) {
        defaults = new ModelPreferences(context);
        vosk = new VoskModelStore(context);
        standardModel = new ContextModelStore(context, false);
        lightModel = new ContextModelStore(context, true);
        contextPreferences = context.getSharedPreferences("context_translation_models", Context.MODE_PRIVATE);
        contextual = contextPreferences.getBoolean("light", false) ? lightModel : standardModel;
        m2m = new M2mModelStore(context);
        m2mLarge = new M2mModelStore(context, true);
        connectivity = context.getSystemService(ConnectivityManager.class);
        downloads = new ModelDownloadBackground(context, this);
        this.changed = () -> {
            downloads.stateChanged();
            changed.run();
        };
    }

    static boolean pending(Map<String, Operation> operations) {
        return operations.containsValue(Operation.DOWNLOADING) || operations.containsValue(Operation.DELETING);
    }

    boolean pending() { return downloads.active() || pending(recognition) || pending(translation) || contextPending() || standardInstall.active || largeInstall.active; }

    M2mInstall m2mInstall(M2mModelStore model) {
        return model.large ? largeInstall : standardInstall;
    }

    boolean recognitionCancelling() {
        return recognitionCancelled;
    }

    long translationModelBytes() {
        return m2m.storedBytes() + m2mLarge.storedBytes() + standardModel.storedBytes() + lightModel.storedBytes();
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
        changed.run();
        new Thread(() -> {
            String failure = null;
            try {
                ContextModelStore.Progress progress = (bytes, total) -> main.post(() -> {
                    install.bytes = bytes;
                    install.total = total;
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

    ContextModelStore contextual() { return contextual; }

    ContextModelStore contextModel(boolean light) { return light ? lightModel : standardModel; }

    void selectContextModel(boolean light) {
        ContextModelStore selected = contextModel(light);
        if (contextPending() || selected == contextual) return;
        contextual = selected;
        contextPreferences.edit().putBoolean("light", light).apply();
    }

    void restoreDefaultSelection() {
        defaults.reset();
        downloads.setWifiOnly(false);
        contextual = standardModel;
        contextPreferences.edit().remove("light").apply();
    }

    boolean contextPending() { return contextOperation == Operation.DOWNLOADING; }

    boolean contextCancelling() { return contextCancelRequested; }

    void cancelContextDownload() {
        if (!contextPending() || contextCancelling()) return;
        if (!contextImporting && downloads.model() != null && downloads.model().startsWith("context:")) {
            downloads.cancel();
            return;
        }
        contextCancelRequested = true;
        changed.run();
    }

    void downloadContextModel(ContextModelStore model) {
        if (contextPending() || model.installed() || !ContextModelStore.supported()) return;
        downloads.enqueue(model == lightModel ? "context:light" : "context:standard");
    }

    void importContextModel(ContextModelStore model, android.content.ContentResolver resolver, android.net.Uri uri) {
        if (contextPending() || !ContextModelStore.supported()) return;
        startContextInstall(model, resolver, uri, null);
    }

    private void startContextInstall(ContextModelStore installing, android.content.ContentResolver resolver, android.net.Uri uri, Network network) {
        contextOperationModel = installing;
        contextImporting = uri != null;
        contextOperation = Operation.DOWNLOADING;
        contextBytes = contextImporting ? 0 : installing.partialBytes();
        contextTotal = -1;
        contextCancelRequested = false;
        contextError = null;
        changed.run();
        new Thread(() -> {
            String failure = null;
            try {
                ContextModelStore.Progress progress = (bytes, total) -> main.post(() -> {
                    if (contextCancelling()) return;
                    contextBytes = bytes;
                    contextTotal = total;
                    changed.run();
                });
                if (uri == null) installing.download(network, () -> contextCancelRequested, progress);
                else installing.importModel(resolver, uri, () -> contextCancelRequested, progress);
            } catch (Exception error) {
                failure = error.getMessage();
                if (failure == null) failure = UiText.label("models.context_download_failed");
            }
            String result = failure;
            main.post(() -> {
                contextError = contextCancelling() ? null : result;
                contextOperation = contextError == null ? null : Operation.DOWNLOAD_FAILED;
                contextCancelRequested = false;
                changed.run();
            });
        }, "context-model-download").start();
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

    void deleteContextModel(ContextModelStore model, boolean partial) {
        if (contextPending() || (!partial && !model.installed())) return;
        contextOperationModel = model;
        try {
            if (partial) model.deletePartial();
            else {
                java.nio.file.Files.deleteIfExists(model.file.toPath());
                defaults.deleted(model == lightModel ? ModelPreferences.LIGHT : ModelPreferences.STANDARD);
            }
            contextOperation = null;
            contextError = null;
        } catch (java.io.IOException error) {
            contextOperation = Operation.DELETE_FAILED;
            contextError = UiText.label("models.delete_failed");
        }
        changed.run();
    }

    boolean hasTranslationPair(String source, String target) {
        return source != null && target != null && !source.equals(target)
                && ("auto".equals(source) || "en".equals(source) || downloadedTranslations.contains(source))
                && ("en".equals(target) || downloadedTranslations.contains(target));
    }

    void refreshTranslations() {
        if (pending(translation)) return;
        int query = ++translationQuery;
        translationQueryFailed = false;
        RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel.class)
                .addOnSuccessListener(models -> {
                    if (query != translationQuery) return;
                    downloadedTranslations.clear();
                    for (TranslateRemoteModel model : models) {
                        String language = model.getLanguage();
                        downloadedTranslations.add(language);
                        Operation previous = translation.get(language);
                        if (previous == Operation.DOWNLOAD_FAILED) {
                            translation.remove(language);
                        }
                    }
                    translationsLoaded = true;
                    changed.run();
                })
                .addOnFailureListener(error -> {
                    if (query != translationQuery) return;
                    translationQueryFailed = true;
                    changed.run();
                });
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

    void downloadTranslations(List<String> languages) {
        if (languages.isEmpty() || pending(translation)) return;
        if (!downloads.wifiOnly() && !hasInternetConnection()) {
            for (String language : languages) translation.put(language, Operation.DOWNLOAD_FAILED);
            changed.run();
            return;
        }
        translationQuery++;
        for (String language : languages) translation.put(language, Operation.DOWNLOADING);
        changed.run();
        DownloadConditions.Builder conditions = new DownloadConditions.Builder();
        if (downloads.wifiOnly()) conditions.requireWifi();
        RemoteModelManager manager = RemoteModelManager.getInstance();
        for (String language : languages) {
            manager.download(new TranslateRemoteModel.Builder(language).build(), conditions.build())
                    .addOnSuccessListener(result -> {
                        downloadedTranslations.add(language);
                        finish(translation, language, null);
                    })
                    .addOnFailureListener(error -> finish(translation, language, Operation.DOWNLOAD_FAILED));
        }
    }

    void deleteTranslation(String language) {
        if (pending(translation)) return;
        translationQuery++;
        translation.put(language, Operation.DELETING);
        changed.run();
        RemoteModelManager.getInstance().deleteDownloadedModel(new TranslateRemoteModel.Builder(language).build())
                .addOnSuccessListener(result -> {
                    downloadedTranslations.remove(language);
                    if (downloadedTranslations.isEmpty()) defaults.deleted(ModelPreferences.ML);
                    finish(translation, language, null);
                })
                .addOnFailureListener(error -> finish(translation, language, Operation.DELETE_FAILED));
    }

    static boolean needsTranslationModel(String language) {
        // ML Kit uses English as its pivot and ships no standalone English download.
        return TranslateLanguage.fromLanguageTag(language) != null && !TranslateLanguage.ENGLISH.equals(language);
    }

    boolean hasInternetConnection() {
        Network network = connectivity.getActiveNetwork();
        if (network == null) return false;
        NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(network);
        return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    void downloadChanged() { changed.run(); }

    private M2mModelStore m2mDownload(String key) {
        return m2mLarge.id.equals(key) ? m2mLarge : m2m;
    }

    private ContextModelStore contextDownload(String key) {
        return contextModel("context:light".equals(key));
    }

    boolean transferring(String key) {
        if (key.startsWith("vosk:")) return pending(recognition);
        if (key.startsWith("context:")) return contextPending();
        return m2mInstall(m2mDownload(key)).active;
    }

    boolean downloaded(String key) {
        if (key.startsWith("vosk:")) {
            String language = key.substring(5);
            return vosk.isDownloaded(language) && vosk.loadError(language) == null;
        }
        if (key.startsWith("context:")) return contextDownload(key).installed();
        return m2mDownload(key).installed();
    }

    String downloadName(String key) {
        if (key.startsWith("vosk:")) return VoskModelStore.modelName(key.substring(5));
        if (key.startsWith("context:")) return contextDownload(key).name;
        return m2mDownload(key).name;
    }

    int downloadPercent(String key) {
        if (key.startsWith("vosk:")) return voskImportStage == null ? recognitionPercent : -1;
        if (key.startsWith("context:") && contextTotal > 0 && contextBytes < contextTotal) {
            return (int) (100 * contextBytes / contextTotal);
        }
        if (!key.startsWith("context:")) {
            M2mInstall install = m2mInstall(m2mDownload(key));
            if (install.total > 0) return (int) Math.min(99, 100 * install.bytes / install.total);
        }
        return -1;
    }

    String downloadStatus(String key) {
        if (key.startsWith("vosk:") && voskImportStage != null) return UiText.label(voskImportStage);
        if (key.startsWith("context:") && contextTotal > 0 && contextBytes >= contextTotal) {
            return UiText.label("models.vosk_validating");
        }
        return UiText.label("models.downloading");
    }

    void startBackgroundDownload(String key, Network network) {
        if (key.startsWith("vosk:")) startRecognitionDownload(key.substring(5), network);
        else if (key.startsWith("context:")) startContextInstall(contextDownload(key), null, null, network);
        else {
            M2mModelStore model = m2mDownload(key);
            startM2mInstall(model, m2mInstall(model), null, null, network);
        }
    }

    void cancelBackgroundDownload(String key) {
        if (key.startsWith("vosk:")) {
            recognitionCancelled = true;
            vosk.cancel();
        } else if (key.startsWith("context:")) {
            contextCancelRequested = true;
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
