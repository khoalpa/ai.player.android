package com.aiplayer.android;

import android.content.Context;
import android.content.res.AssetManager;

import org.vosk.Model;
import org.vosk.android.StorageService;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class VoskModelStore {
    interface Callback {
        boolean isCancelled();

        default void onDownloadProgress(int percent) {}

        void onReady(Model model, String source);

        void onError(String message);

        void onStatus(String message);
        default void onModelStage(String stage) {}
    }

    private final Context context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile HttpURLConnection activeConnection;
    private volatile Callback activeDownload;
    private volatile long deletionVersion;
    private final java.util.Map<String, String> loadErrors = new java.util.concurrent.ConcurrentHashMap<>();

    String loadError(String language) {
        return loadErrors.get(specFor(language).assetName);
    }

    void cancel() {
        HttpURLConnection connection = activeConnection;
        Callback download = activeDownload;
        if (connection != null && download != null && download.isCancelled()) connection.disconnect();
    }

    private static void checkCancelled(Callback callback) throws InterruptedIOException {
        if (callback.isCancelled() || Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Model preparation cancelled");
        }
    }

    VoskModelStore(Context context) {
        this.context = context.getApplicationContext();
    }

    private static final java.util.Map<String, String> LARGE_MODELS = largeModels();

    private static java.util.Map<String, String> largeModels() {
        java.util.Map<String, String> models = new java.util.LinkedHashMap<>();
        models.put("vi-large", "vosk-model-vn-0.4");
        models.put("ja-large", "vosk-model-ja-0.22");
        models.put("en-large", "vosk-model-en-us-0.22");
        models.put("zh-large", "vosk-model-cn-0.22");
        return java.util.Collections.unmodifiableMap(models);
    }

    static java.util.Set<String> largeModelKeys() {
        return LARGE_MODELS.keySet();
    }

    static String largeModelKey(String language) {
        String key = language + "-large";
        return LARGE_MODELS.containsKey(key) ? key : null;
    }

    List<String> availableModelKeys(String language) {
        List<String> models = new ArrayList<>(2);
        String large = largeModelKey(language);
        if (large != null && (isDownloaded(large) || isBundled(large))) {
            models.add(large);
        }
        if (isDownloaded(language) || isBundled(language)) {
            models.add(language);
        }
        return models;
    }

    static String modelVersion(String sourceLanguage) {
        return specFor(sourceLanguage).url;
    }

    String modelKey(String sourceLanguage) {
        return specFor(sourceLanguage).assetName;
    }

    boolean isDownloaded(String language) {
        return isModelReady(readableModelDir(modelKey(language)));
    }

    boolean isBundled(String language) {
        String model = modelKey(language);
        try (InputStream config = context.getAssets().open(model + "/conf/model.conf")) {
            return config.read() != -1;
        } catch (IOException ex) {
            return false;
        }
    }

    long deletionVersion() { return deletionVersion; }

    void deleteDownloaded(String language, Consumer<Boolean> finished) {
        File directory = modelDir(modelKey(language));
        executor.execute(() -> {
            deletionVersion++;
            File backup = modelBackup(directory);
            deleteRecursive(backup);
            deleteRecursive(directory);
            boolean deleted = !directory.exists() && !backup.exists();
            if (deleted) loadErrors.remove(directory.getName());
            finished.accept(deleted);
        });
    }

    void prepare(String sourceLanguage, Callback callback) {
        prepare(sourceLanguage, true, callback);
    }

    void prepare(String sourceLanguage, boolean allowDownload, Callback callback) {
        if (callback.isCancelled()) return;
        ModelSpec spec = specFor(sourceLanguage);
        File modelDir = modelDir(spec.assetName);
        if (isModelReady(readableModelDir(spec.assetName))) {
            executor.execute(() -> openModel(readableModelDir(spec.assetName), spec.assetName, callback, "disk"));
            return;
        }
        if (assetExists(spec.assetName)) {
            callback.onStatus(UiText.label("models.vosk_bundled_loading", "model", spec.assetName));
            StorageService.unpack(
                    context,
                    spec.assetName,
                    "vosk-" + spec.assetName,
                    model -> {
                        if (callback.isCancelled()) model.close();
                        else callback.onReady(model, "assets");
                    },
                    exception -> {
                        if (!callback.isCancelled()) executor.execute(() -> {
                            if (!allowDownload) {
                                callback.onError(UiText.label("models.recognition_missing"));
                                return;
                            }
                            callback.onStatus(UiText.label("models.vosk_bundled_retry"));
                            downloadAndOpen(spec, modelDir, callback);
                        });
                    }
            );
            return;
        }
        if (!allowDownload) {
            callback.onError(UiText.label("models.recognition_missing"));
            return;
        }
        callback.onStatus(UiText.label("models.vosk_first_download", "model", spec.assetName));
        executor.execute(() -> downloadAndOpen(spec, modelDir, callback));
    }

    void download(String language, android.net.Network network, Callback callback, Runnable finished) {
        ModelSpec spec = specFor(language);
        executor.execute(() -> {
            try {
                File directory = readableModelDir(spec.assetName);
                if (isModelReady(directory) && loadError(language) == null) openModel(directory, spec.assetName, callback, "disk");
                else downloadAndOpen(spec, modelDir(spec.assetName), callback, network);
            } finally {
                finished.run();
            }
        });
    }

    void close() {
        HttpURLConnection connection = activeConnection;
        if (connection != null) connection.disconnect();
        executor.shutdownNow();
    }

    private void downloadAndOpen(ModelSpec spec, File modelDir, Callback callback) {
        downloadAndOpen(spec, modelDir, callback, null);
    }

    private void downloadAndOpen(ModelSpec spec, File modelDir, Callback callback, android.net.Network network) {
        if (callback.isCancelled()) return;
        callback.onModelStage(null);
        File tempDir = new File(modelDir.getParentFile(), modelDir.getName() + ".tmp");
        File backup = modelBackup(modelDir);
        HttpURLConnection conn = null;
        try {
            checkCancelled(callback);
            recoverModelBackup(modelDir, backup);
            deleteRecursive(tempDir);
            java.nio.file.Files.createDirectories(tempDir.toPath());
            URL url = new URL(spec.url);
            conn = (HttpURLConnection) (network == null ? url.openConnection() : network.openConnection(url));
            activeDownload = callback;
            activeConnection = conn;
            checkCancelled(callback);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(120000);
            conn.setRequestProperty("User-Agent", "AIPlayerAndroid/0.1");
            long total = conn.getContentLengthLong();
            requireArchiveSize(total, spec);
            try (InputStream raw = new ModelDownloadStream(conn.getInputStream(), total,
                    spec.maxExpandedBytes, callback::isCancelled,
                    percent -> {
                        callback.onDownloadProgress(percent);
                        callback.onStatus(UiText.label("models.vosk_unpacking",
                                "model", spec.assetName, "percent", String.valueOf(percent)));
                    });
                 ZipInputStream zip = new ZipInputStream(raw)) {
                extractArchive(zip, tempDir, null, spec, callback);
            }
            if (!isModelReady(tempDir)) throw new IOException(UiText.label("models.vosk_zip_incomplete"));
            checkCancelled(callback);
            callback.onModelStage("models.vosk_validating");
            callback.onStatus(UiText.label("models.vosk_loading", "model", spec.assetName));
            try {
                Model validated = new Model(tempDir.getAbsolutePath());
                validated.close();
            } catch (IOException | RuntimeException | LinkageError error) {
                throw new IOException(UiText.label("models.vosk_open_failed", "detail", error.toString()), error);
            }
            promoteModel(tempDir, modelDir, backup, callback);
            openModel(modelDir, spec.assetName, callback, "download");
        } catch (Exception ex) {
            if (!callback.isCancelled()) {
                String detail = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                callback.onError(StorageSpace.isLowSpace(detail) ? detail
                        : UiText.label("models.vosk_download_failed", "detail", detail));
            }
        } finally {
            deleteRecursive(tempDir);
            activeConnection = null;
            activeDownload = null;
            if (conn != null) conn.disconnect();
        }
    }

    void importModel(String language, android.content.ContentResolver resolver, android.net.Uri uri,
                     Callback callback, Consumer<String> finished) {
        ModelSpec spec = specFor(language);
        File destination = modelDir(spec.assetName);
        executor.execute(() -> {
            File staging = new File(destination.getParentFile(), destination.getName() + ".tmp");
            File backup = modelBackup(destination);
            String failure = null;
            try {
                checkCancelled(callback);
                recoverModelBackup(destination, backup);
                deleteRecursive(staging);
                java.nio.file.Files.createDirectories(staging.toPath());
                String packageName = downloadPackage(language);
                String root = packageName.substring(0, packageName.length() - 4);
                try (android.content.res.AssetFileDescriptor descriptor = resolver.openAssetFileDescriptor(uri, "r")) {
                    if (descriptor == null) throw new IOException(UiText.label("models.vosk_zip_unreadable"));
                    requireArchiveSize(descriptor.getLength(), spec);
                    try (InputStream raw = new ModelDownloadStream(descriptor.createInputStream(),
                            descriptor.getLength(), spec.maxExpandedBytes,
                            callback::isCancelled, callback::onDownloadProgress);
                         ZipInputStream zip = new ZipInputStream(raw)) {
                        extractArchive(zip, staging, root, spec, callback);
                    }
                }
                if (!isModelReady(staging)) throw new IOException(UiText.label("models.vosk_zip_incomplete"));
                checkCancelled(callback);
                callback.onModelStage("models.vosk_validating");
                android.util.Log.i("VoskModelStore", "Validating imported model " + spec.assetName);
                try {
                    Model validated = new Model(staging.getAbsolutePath());
                    validated.close();
                } catch (IOException | RuntimeException | LinkageError error) {
                    android.util.Log.w("VoskModelStore", "Could not validate " + spec.assetName, error);
                    throw new IOException(UiText.label("models.vosk_import_load_failed", "file", packageName), error);
                }
                android.util.Log.i("VoskModelStore", "Validated imported model " + spec.assetName);
                promoteModel(staging, destination, backup, callback);
            } catch (java.util.zip.ZipException | java.io.EOFException error) {
                failure = UiText.label("models.vosk_zip_corrupt", "file", downloadPackage(language));
            } catch (Exception error) {
                failure = error.getMessage() == null ? UiText.label("models.vosk_import_failed") : error.getMessage();
            } finally {
                deleteRecursive(staging);
                finished.accept(failure);
            }
        });
    }

    private File readableModelDir(String assetName) {
        File directory = modelDir(assetName);
        File backup = modelBackup(directory);
        return !directory.exists() && backup.isDirectory() ? backup : directory;
    }

    private static File modelBackup(File destination) {
        return new File(destination.getParentFile(), destination.getName() + ".backup");
    }

    private void recoverModelBackup(File destination, File backup) throws IOException {
        if (!backup.exists()) return;
        if (!destination.exists()) moveModel(backup, destination);
        else deleteRecursive(backup);
    }

    private void promoteModel(File staging, File destination, File backup, Callback callback) throws IOException {
        checkCancelled(callback);
        if (destination.exists()) moveModel(destination, backup);
        try {
            moveModel(staging, destination);
        } catch (IOException error) {
            if (backup.exists()) {
                try {
                    moveModel(backup, destination);
                } catch (IOException restoreError) {
                    error.addSuppressed(restoreError);
                }
            }
            throw error;
        }
        deleteRecursive(backup);
        loadErrors.remove(destination.getName());
        deletionVersion++;
    }

    private static void moveModel(File from, File to) throws IOException {
        java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    private static void requireArchiveSize(long total, ModelSpec spec) throws IOException {
        if (total > spec.maxExpandedBytes) throw new IOException(UiText.label("models.vosk_archive_limit"));
    }

    private void extractArchive(ZipInputStream zip, File tempDir, String expectedRoot,
                                ModelSpec spec, Callback callback) throws IOException {
        long remaining = spec.maxExpandedBytes;
        int entries = 0;
        ZipEntry entry;
        byte[] buffer = new byte[64 * 1024];
        while ((entry = zip.getNextEntry()) != null) {
            checkCancelled(callback);
            if (++entries > 4096 || entry.getSize() > remaining || entry.getName().length() > 512) {
                throw new IOException(UiText.label("models.vosk_archive_limit"));
            }
            String strippedName = stripTopFolder(entry.getName());
            if (expectedRoot != null && !entry.getName().startsWith(expectedRoot + "/")) {
                throw new IOException(UiText.label("models.vosk_wrong_package", "file", expectedRoot + ".zip"));
            }
            if (strippedName.isEmpty()) {
                if (!entry.isDirectory() || zip.read() != -1) {
                    throw new IOException(UiText.label("models.vosk_archive_limit"));
                }
                continue;
            }
            StorageSpace.require(tempDir, StorageSpace.VIDEO_RESERVE);
            File outFile = ModelArchive.destination(tempDir, strippedName);
            if (entry.isDirectory()) {
                if (zip.read() != -1) throw new IOException(UiText.label("models.vosk_archive_limit"));
                outFile.mkdirs();
                continue;
            }
            File parent = outFile.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            if (entry.getSize() > 0) {
                StorageSpace.require(tempDir, entry.getSize() + StorageSpace.VIDEO_RESERVE);
            }
            try (FileOutputStream out = new FileOutputStream(outFile)) {
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    checkCancelled(callback);
                    if (read > remaining) throw new IOException(UiText.label("models.vosk_archive_limit"));
                    remaining -= read;
                    StorageSpace.require(tempDir, read + StorageSpace.VIDEO_RESERVE);
                    out.write(buffer, 0, read);
                }
            }
        }
    }

    private void openModel(File modelDir, String assetName, Callback callback, String source) {
        try {
            checkCancelled(callback);
            Model model = new Model(modelDir.getAbsolutePath());
            loadErrors.remove(assetName);
            if (callback.isCancelled()) model.close();
            else callback.onReady(model, source);
        } catch (Exception | LinkageError ex) {
            if (callback.isCancelled()) return;
            String failure = UiText.label("models.vosk_open_failed", "detail", ex.toString());
            loadErrors.put(assetName, failure);
            callback.onError(failure);
        }
    }

    private File modelDir(String assetName) {
        return new File(new File(context.getFilesDir(), "vosk_models"), assetName);
    }

    static String downloadPackage(String language) {
        String url = specFor(language).url;
        return url.substring(url.lastIndexOf('/') + 1);
    }

    ModelExport exportModel(String language) throws IOException {
        return ModelExport.vosk(downloadPackage(language), readableModelDir(modelKey(language)));
    }

    long installedBytes(String language) {
        File directory = modelDir(modelKey(language));
        if (!isModelReady(directory)) return -1;
        long bytes = directoryBytes(directory);
        return bytes > 0 && isModelReady(directory) ? bytes : -1;
    }

    long downloadedBytes() {
        File[] models = new File(context.getFilesDir(), "vosk_models").listFiles(
                file -> file.isDirectory() && !file.getName().endsWith(".tmp") && isModelReady(file));
        long bytes = 0;
        if (models != null) for (File model : models) bytes += directoryBytes(model);
        return bytes;
    }

    private static long directoryBytes(File path) {
        if (path.isFile()) return path.length();
        File[] children = path.listFiles();
        long bytes = 0;
        if (children != null) for (File child : children) bytes += directoryBytes(child);
        return bytes;
    }

    private boolean isModelReady(File dir) {
        File configuration = new File(dir, "conf/model.conf");
        return configuration.isFile() && configuration.length() > 0;
    }

    private boolean assetExists(String name) {
        try {
            AssetManager assets = context.getAssets();
            String[] root = assets.list("");
            if (root == null) {
                return false;
            }
            for (String item : root) {
                if (name.equals(item)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private String stripTopFolder(String name) {
        String normalized = name.replace('\\', '/');
        int slash = normalized.indexOf('/');
        return slash >= 0 ? normalized.substring(slash + 1) : normalized;
    }

    private void deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursive(child);
                }
            }
        }
        file.delete();
    }

    static String modelName(String language) {
        String url = specFor(language).url;
        return url.substring(url.lastIndexOf('/') + 1, url.length() - ".zip".length());
    }

    private static ModelSpec specFor(String sourceLanguage) {
        String language = sourceLanguage == null ? "" : sourceLanguage.trim().toLowerCase(Locale.US);
        if ("ja".equals(language) || "jp".equals(language)) {
            return new ModelSpec("model-ja", "https://alphacephei.com/vosk/models/vosk-model-small-ja-0.22.zip");
        }
        String largeModel = LARGE_MODELS.get(language);
        if (largeModel != null) {
            return new ModelSpec("model-" + language, "https://alphacephei.com/vosk/models/" + largeModel + ".zip");
        }
        if ("vi".equals(language) || "vn".equals(language)) {
            return new ModelSpec("model-vi", "https://alphacephei.com/vosk/models/vosk-model-small-vn-0.4.zip");
        }
        if ("ko".equals(language)) {
            return new ModelSpec("model-ko", "https://alphacephei.com/vosk/models/vosk-model-small-ko-0.22.zip");
        }
        if ("zh".equals(language) || "cn".equals(language)) {
            return new ModelSpec("model-cn", "https://alphacephei.com/vosk/models/vosk-model-small-cn-0.22.zip");
        }
        return new ModelSpec("model-en-us", "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip");
    }

    private static final class ModelSpec {
        final String assetName;
        final String url;
        final long maxExpandedBytes;

        ModelSpec(String assetName, String url) {
            this.assetName = assetName;
            this.url = url;
            this.maxExpandedBytes = (assetName.endsWith("-large") ? 6L : 1L) * 1024 * 1024 * 1024;
        }
    }
}
