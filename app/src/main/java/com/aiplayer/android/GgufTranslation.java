package com.aiplayer.android;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Serialized native ownership: only one translation GGUF is resident across video and Telegram. */
final class GgufTranslation {
    private static final Object GATE = new Object();
    private static GgufTranslation resident;
    private final M2mModelStore store;
    private long handle;
    private volatile boolean closed;

    GgufTranslation(M2mModelStore store) { this.store = store; }

    void prepare() throws IOException {
        synchronized (GATE) {
            store.loading = true;
            store.runtimeChanged.run();
            try { load(); }
            finally { store.loading = false; store.runtimeChanged.run(); }
        }
    }

    private void load() throws IOException {
        if (closed) throw new java.io.InterruptedIOException();
        if (handle != 0) return;
        if (!ContextTranslationClient.isBackendAvailable()) throw new IOException("Translation runtime unavailable");
        if (!store.installed()) throw new IOException("Model unavailable: " + store.name);
        if (resident != null) resident.free();
        synchronized (this) {
            if (closed) throw new java.io.InterruptedIOException();
            handle = ContextTranslationClient.openModel(store.ggufFile().getAbsolutePath(), false);
            if (handle == 0) throw new IOException("Cannot load " + store.name);
        }
        resident = this;
        store.loadError = null;
        store.loaded = true;
        store.runtimeChanged.run();
    }

    String translate(String source, String target, String text) throws IOException {
        if (!store.supports(source, target)) throw new IOException("Unsupported language pair");
        synchronized (GATE) {
            load();
            StringBuilder result = new StringBuilder();
            for (String part : ContextTranslationClient.splitCue(text)) {
                if (closed) throw new java.io.InterruptedIOException();
                byte[] bytes = ContextTranslationClient.generateStreaming(handle,
                        store.catalog.prompt(source, target, part).getBytes(StandardCharsets.UTF_8),
                        "", Math.min(4, Runtime.getRuntime().availableProcessors()), 1024, 55_000,
                        (output, tokens) -> {});
                if (closed) throw new java.io.InterruptedIOException();
                if (bytes == null) throw new IOException("Translation input too long");
                String translated = new String(bytes, StandardCharsets.UTF_8).trim();
                if (translated.isEmpty()) throw new IOException("Empty translation");
                if (result.length() > 0) result.append(' ');
                result.append(translated);
            }
            return result.toString();
        }
    }

    synchronized void cancel() {
        closed = true;
        if (handle != 0) ContextTranslationClient.cancelModel(handle);
    }

    void close() {
        cancel();
        synchronized (GATE) {
            free();
            if (resident == this) resident = null;
        }
    }

    private synchronized void free() {
        if (handle != 0) {
            ContextTranslationClient.freeModel(handle);
            store.loaded = false;
            store.runtimeChanged.run();
        }
        handle = 0;
    }
}
