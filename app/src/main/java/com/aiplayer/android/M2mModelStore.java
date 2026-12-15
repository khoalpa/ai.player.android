package com.aiplayer.android;

import android.content.Context;
import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import javax.net.ssl.HttpsURLConnection;

final class M2mModelStore {
    static final String NAME = "M2M100 418M INT8";
    private static final String BACKUP_NAME = "M2M100-418M-INT8.zip";
    static final String ENCODER = "onnx/encoder_model_int8.onnx";
    static final String DECODER = "onnx/decoder_model_int8.onnx";
    static final String PIECES = "sentencepiece.bpe.model";
    static final String VOCAB = "vocab.json";
    static final String TOKENIZER_CONFIG = "tokenizer_config.json";
    private static final String BASE = "https://huggingface.co/Xenova/m2m100_418M/resolve/9c374f0/";
    private static final String[] FILES = {ENCODER, DECODER, PIECES, VOCAB, TOKENIZER_CONFIG};
    private static final String[] HASHES = {
            "b47e2d5f3fe1123a8916a30ac0cf648870faef00d33fbd06afa9a333d8a3c457",
            "e4cc03767eaac41e4316bc2ea47d127fc2313a33a4e0ab5a07604a6af2e00880",
            "", "", ""
    };
    private static final long[] LIMITS = {300_000_000L, 900_000_000L, 3_000_000L, 5_000_000L, 10_000L};
    // Language tokens supported by the M2M100 checkpoint.
    private static final java.util.Set<String> LANGUAGES = java.util.Set.of((
            "af am ar ast az ba be bg bn br bs ca ceb cs cy da de el en es et fa ff fi fr fy ga gd gl gu "
            + "ha he hi hr ht hu hy id ig ilo is it ja jv ka kk km kn ko lb lg ln lo lt lv mg mk ml mn "
            + "mr ms my ne nl no ns oc or pa pl ps pt ro ru sd si sk sl so sq sr ss su sv sw ta th tl "
            + "tn tr uk ur uz vi wo xh yi yo zh zu").split(" "));
    static final String LARGE_NAME = "M2M100 1.2B INT8";
    private static final String LARGE_BASE = "https://huggingface.co/burakaydinofficial/AudioProcessing/"
            + "resolve/3efcf0e77392fc4e8c44af0add8f5b6762c96607/m2m100-1.2b-int8/";
    private static final String[] LARGE_FILES = {
            "encoder_model_quantized.onnx", "decoder_model_quantized.onnx", PIECES, VOCAB, "added_tokens.json"
    };
    private static final String[] LARGE_HASHES = {
            "3c8df2ea8f35464aaeef8e438ea4241288cc2c6968b7b96a5e2724c5c6562a2e",
            "e034413118c7fcd48b9a42a5e5dd5f629441cb6c7f7538ffcdeb2691c72941c8",
            "d8f7c76ed2a5e0822be39f0a4f95a55eb19c78f4593ce609e2edbc2aea4d380a", "", ""
    };
    private static final long[] LARGE_LIMITS = {642_761_252L, 877_337_095L, 2_423_393L, 5_000_000L, 10_000L};
    final boolean ml;
    final boolean large;
    final TranslationGguf catalog;
    private final String base;
    final String name;
    final String id;
    final String downloadSize;
    private final File directory;
    private final String[] paths;
    private final String[] hashes;
    private final long[] limits;
    volatile String loadError;
    volatile boolean loading, loaded;
    Runnable runtimeChanged = () -> {};

    static java.util.Set<String> languages() {
        return LANGUAGES;
    }

    static boolean supportsPair(String source, String target) {
        return ("auto".equals(source) || LANGUAGES.contains(source)) && LANGUAGES.contains(target);
    }

    Context app;

    M2mModelStore(Context context) {
        this(context, false);
    }

    M2mModelStore(Context context, boolean large) {
        this(new File(context.getNoBackupFilesDir(),
                large ? "m2m100-1.2b-int8-3efcf0e" : "m2m100-int8-9c374f0"), large);
        app = context.getApplicationContext();
    }

    M2mModelStore(File directory, boolean large) {
        ml = false;
        catalog = null;
        base = large ? LARGE_BASE : BASE;
        this.directory = directory;
        this.large = large;
        name = large ? LARGE_NAME : NAME;
        id = large ? "m2m100-1.2b" : "m2m100";
        downloadSize = large ? "1,53 GB" : "1,15 GB";
        paths = large ? LARGE_FILES : FILES;
        hashes = large ? LARGE_HASHES : HASHES;
        limits = large ? LARGE_LIMITS : LIMITS;
    }

    M2mModelStore(Context context, TranslationGguf catalog) {
        ml = false;
        this.catalog = catalog;
        app = context.getApplicationContext();
        directory = new File(context.getNoBackupFilesDir(), catalog.id);
        large = false;
        name = catalog.title;
        id = catalog.id;
        downloadSize = catalog.sizeLabel;
        base = catalog.base;
        paths = new String[]{catalog.filename};
        hashes = new String[]{catalog.sha256};
        limits = new long[]{catalog.bytes};
    }

    M2mModelStore(Context context, String mlKit) {
        app = context.getApplicationContext();
        ml = true; large = false; catalog = null;
        id = ModelPreferences.ML; name = "ML Kit"; downloadSize = "";
        directory = new File(context.getNoBackupFilesDir(), "mlkit-managed");
        base = ""; paths = new String[0]; hashes = new String[0]; limits = new long[0];
    }

    private M2mModelStore(File directory, M2mModelStore original) {
        this.directory = directory;
        app = original.app; ml = original.ml; large = original.large; catalog = original.catalog;
        base = original.base; name = original.name; id = original.id;
        downloadSize = original.downloadSize; paths = original.paths;
        hashes = original.hashes; limits = original.limits;
    }

    String family() { return ml ? "ML Kit" : catalog == null ? "M2M100" : catalog.family; }

    boolean supports(String source, String target) {
        if (ml) return ("auto".equals(source) || com.google.mlkit.nl.translate.TranslateLanguage.fromLanguageTag(source) != null)
                && com.google.mlkit.nl.translate.TranslateLanguage.fromLanguageTag(target) != null;
        return catalog == null ? supportsPair(source, target) : catalog.supports(source, target);
    }

    File ggufFile() { return file(paths[0]); }

    File encoder() { return file(paths[0]); }

    File decoder() { return file(paths[1]); }

    File languageTokens() { return file(paths[4]); }

    File file(String remotePath) {
        File location = !directory.exists() && backup().isDirectory() ? backup() : directory;
        return new File(location, new File(remotePath).getName());
    }

    private File backup() {
        return new File(directory.getParentFile(), directory.getName() + ".backup");
    }

    private void restoreBackup() throws IOException {
        File backup = backup();
        if (!directory.exists() && backup.isDirectory()) move(backup, directory);
    }

    private static void move(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }

    boolean installed() {
        for (String path : paths) if (!file(path).isFile()) return false;
        return true;
    }

    String repairError() {
        if (loadError != null) return loadError;
        for (int i = 0; i < paths.length; i++) {
            File modelFile = file(paths[i]);
            if (!validFileSize(i, modelFile)) {
                return UiText.label("models.m2m_integrity_failed", "name", modelFile.getName());
            }
        }
        return null;
    }

    private boolean validFileSize(int index, File modelFile) {
        long size = modelFile.length();
        return modelFile.isFile() && size > 0 && (catalog == null ? size <= limits[index] : size == limits[index]);
    }

    long installedBytes() {
        long bytes = 0;
        for (String path : paths) bytes += file(path).length();
        return bytes;
    }

    long partialBytes() {
        return (installed() ? 0 : installedBytes()) + partialFileBytes(directory);
    }

    long storedBytes() {
        return folderBytes(directory) + folderBytes(backup())
                + folderBytes(new File(directory.getParentFile(), directory.getName() + ".import"));
    }

    private long folderBytes(File folder) {
        long bytes = partialFileBytes(folder);
        for (String path : paths) bytes += new File(folder, new File(path).getName()).length();
        return bytes;
    }

    private long partialFileBytes(File folder) {
        long bytes = 0;
        for (String path : paths) bytes += new File(folder, new File(path).getName() + ".part").length();
        return bytes;
    }

    synchronized void deletePartial() throws IOException {
        restoreBackup();
        if (!installed()) {
            clearFiles(directory);
            return;
        }
        for (String path : paths) {
            Files.deleteIfExists(new File(directory, new File(path).getName() + ".part").toPath());
        }
    }

    ModelExport exportModel() throws IOException {
        if (!installed()) throw new IOException(UiText.label("models.m2m_missing_files"));
        Map<String, File> files = new java.util.LinkedHashMap<>();
        for (String path : paths) {
            File modelFile = file(path);
            files.put(modelFile.getName(), modelFile);
        }
        return new ModelExport(catalog != null ? catalog.id + ".zip"
                : large ? "M2M100-1.2B-INT8.zip" : BACKUP_NAME, "application/zip", files);
    }

    synchronized void install(BooleanSupplier cancelled, ContextModelStore.Progress progress) throws Exception {
        install(null, cancelled, progress);
    }

    synchronized void install(android.net.Network network, BooleanSupplier cancelled, ContextModelStore.Progress progress) throws Exception {
        restoreBackup();
        Files.createDirectories(directory.toPath());
        long total = 0;
        for (int i = 0; i < paths.length; i++) {
            checkCancelled(cancelled);
            File destination = file(paths[i]);
            if (!validFileSize(i, destination)) transfer(network, i, destination, total, cancelled, progress);
            total += destination.length();
        }
        progress.update(total, total);
        loadError = null;
    }

    private void transfer(android.net.Network network, int index, File destination, long completed, BooleanSupplier cancelled,
                          ContextModelStore.Progress progress) throws Exception {
        File partial = new File(directory, destination.getName() + ".part");
        long offset = hashes[index].isEmpty() ? 0 : partial.length();
        if (offset > 0 && offset < limits[index]
                && transfer(network, index, destination, completed, offset, cancelled, progress)) return;
        transfer(network, index, destination, completed, 0, cancelled, progress);
    }

    private boolean transfer(android.net.Network network, int index, File destination, long completed, long offset,
                             BooleanSupplier cancelled, ContextModelStore.Progress progress) throws Exception {
        URL url = new URL(base + paths[index]);
        HttpsURLConnection connection = (HttpsURLConnection) (network == null ? url.openConnection() : network.openConnection(url));
        try {
            connection.setConnectTimeout(20_000);
            connection.setReadTimeout(15_000);
            connection.setRequestProperty("Accept-Encoding", "identity");
            if (offset > 0) connection.setRequestProperty("Range", "bytes=" + offset + "-");
            int status = connection.getResponseCode();
            long size;
            if (status == 206 && offset > 0) {
                size = ContextModelStore.resumedSize(connection.getHeaderField("Content-Range"), offset, limits[index]);
                if (size < 0) return false;
            } else if (status == 200) {
                offset = 0;
                size = connection.getContentLengthLong();
            } else if (status == 416 && offset > 0) {
                return false;
            } else {
                throw new IOException(UiText.label("models.server_no_model"));
            }
            try (InputStream input = connection.getInputStream()) {
                copy(index, destination, input, size, completed, offset, !hashes[index].isEmpty(), cancelled, progress);
            }
            return true;
        } finally {
            connection.disconnect();
        }
    }

    synchronized void importFiles(ContentResolver resolver, List<Uri> documents,
                                  BooleanSupplier cancelled, ContextModelStore.Progress progress) throws Exception {
        restoreBackup();
        String name = documents.size() == 1 ? documentName(resolver, documents.get(0)) : null;
        boolean archive = name != null && name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip");
        if (installed() || archive) {
            reinstall(resolver, documents, archive, cancelled, progress);
            return;
        }
        importNewFiles(resolver, documents, cancelled, progress);
    }

    private void importNewFiles(ContentResolver resolver, List<Uri> documents,
                                BooleanSupplier cancelled, ContextModelStore.Progress progress) throws Exception {
        Files.createDirectories(directory.toPath());
        Map<String, Uri> selected = new HashMap<>();
        for (Uri document : documents) {
            selected.put(catalog != null && documents.size() == 1 ? paths[0] : documentName(resolver, document), document);
        }
        long total = 0;
        for (int i = 0; i < paths.length; i++) {
            checkCancelled(cancelled);
            File destination = file(paths[i]);
            Uri document = selected.get(destination.getName());
            if (!validFileSize(i, destination) && document != null) {
                try (InputStream input = resolver.openInputStream(document)) {
                    if (input == null) throw new IOException(UiText.label("models.read_named_file", "name", destination.getName()));
                    copy(i, destination, input, -1, total, cancelled, progress);
                }
            }
            total += destination.length();
        }
        if (!installed()) {
            java.util.ArrayList<String> missing = new java.util.ArrayList<>();
            for (String path : paths) if (!file(path).isFile()) missing.add(file(path).getName());
            throw new IOException(UiText.label("models.files_missing", "names", String.join(", ", missing)));
        }
        String invalid = repairError();
        if (invalid != null) throw new IOException(invalid);
        progress.update(total, total);
    }

    private static String documentName(ContentResolver resolver, Uri document) {
        try (Cursor row = resolver.query(document, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            return row != null && row.moveToFirst() ? row.getString(0) : null;
        }
    }

    private void importArchive(ContentResolver resolver, Uri document, BooleanSupplier cancelled,
                               ContextModelStore.Progress progress) throws Exception {
        Files.createDirectories(directory.toPath());
        try (InputStream input = resolver.openInputStream(document)) {
            if (input == null) throw new IOException(UiText.label("models.m2m_zip_read_failed"));
            try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(input)) {
                java.util.zip.ZipEntry entry;
                long total = 0;
                while ((entry = zip.getNextEntry()) != null) {
                    checkCancelled(cancelled);
                    int index = 0;
                    while (index < paths.length && !file(paths[index]).getName().equals(entry.getName())) index++;
                    if (index == paths.length || entry.isDirectory() || file(paths[index]).exists()) {
                        throw new IOException(UiText.label("models.m2m_zip_invalid"));
                    }
                    File destination = file(paths[index]);
                    copy(index, destination, zip, entry.getSize(), total, cancelled, progress);
                    total += destination.length();
                    zip.closeEntry();
                }
                if (!installed()) throw new IOException(UiText.label("models.m2m_zip_incomplete"));
                progress.update(total, total);
            }
        }
    }

    private void reinstall(ContentResolver resolver, List<Uri> documents, boolean archive, BooleanSupplier cancelled,
                           ContextModelStore.Progress progress) throws Exception {
        File backup = backup();
        File staging = new File(directory.getParentFile(), directory.getName() + ".import");
        M2mModelStore replacement = new M2mModelStore(staging, this);
        replacement.delete();
        try {
            if (archive) replacement.importArchive(resolver, documents.get(0), cancelled, progress);
            else replacement.importNewFiles(resolver, documents, cancelled, progress);
            checkCancelled(cancelled);
            clearFiles(backup);
            if (directory.exists()) move(directory, backup);
            try {
                move(staging, directory);
            } catch (IOException error) {
                try {
                    restoreBackup();
                } catch (IOException restoreError) {
                    error.addSuppressed(restoreError);
                }
                throw error;
            }
            clearFiles(backup);
            loadError = null;
        } finally {
            replacement.delete();
        }
    }

    private void copy(int index, File destination, InputStream input, long size, long completed,
                      BooleanSupplier cancelled, ContextModelStore.Progress progress) throws Exception {
        copy(index, destination, input, size, completed, 0, false, cancelled, progress);
    }

    private void copy(int index, File destination, InputStream input, long size, long completed,
                      long offset, boolean keepPartial, BooleanSupplier cancelled,
                      ContextModelStore.Progress progress) throws Exception {
        File partial = new File(directory, destination.getName() + ".part");
        try {
            long limit = limits[index];
            if (size > limit || size == 0) throw new IOException(UiText.label("models.file_size_invalid"));
            StorageSpace.require((size < 0 ? limit : size) - offset,
                    directory.getUsableSpace() + (offset == 0 ? partial.length() : 0));
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = new byte[128 * 1024];
            if (offset > 0) ContextModelStore.hashPartial(partial, digest, bytes, cancelled);
            long written = offset;
            long reported = written;
            long total = catalog != null ? catalog.bytes : large && keepPartial ? limits[0] + limits[1] + limits[2] : -1;
            try (FileOutputStream output = new FileOutputStream(partial, offset > 0)) {
                int count;
                while ((count = input.read(bytes)) != -1) {
                    checkCancelled(cancelled);
                    written += count;
                    if (written > (size < 0 ? limit : size)) {
                        keepPartial = false;
                        throw new IOException(UiText.label("models.file_too_large"));
                    }
                    output.write(bytes, 0, count);
                    digest.update(bytes, 0, count);
                    if (written - reported >= 4_000_000) {
                        progress.update(completed + written, total);
                        reported = written;
                    }
                }
            }
            if (written == 0 || (size >= 0 && written != size)) {
                throw new IOException(UiText.label("models.download_interrupted"));
            }
            if (!hashes[index].isEmpty() && !hashes[index].equals(ContextModelStore.hex(digest.digest()))) {
                keepPartial = false;
                throw new IOException(UiText.label("models.m2m_integrity_failed", "name", destination.getName()));
            }
            checkCancelled(cancelled);
            Files.move(partial.toPath(), destination.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (!keepPartial) Files.deleteIfExists(partial.toPath());
        }
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws IOException {
        if (cancelled.getAsBoolean()) throw new InterruptedIOException(UiText.label("models.m2m_download_cancelled"));
    }

    synchronized void delete() throws IOException {
        clearFiles(backup());
        clearFiles(directory);
        loadError = null;
    }

    private void clearFiles(File folder) throws IOException {
        for (String path : paths) {
            String name = new File(path).getName();
            Files.deleteIfExists(new File(folder, name).toPath());
            Files.deleteIfExists(new File(folder, name + ".part").toPath());
        }
        Files.deleteIfExists(folder.toPath());
    }
}
