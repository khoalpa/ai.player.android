package com.aiplayer.android;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class SpeechLanguage {
    static final ExecutorService worker = Executors.newSingleThreadExecutor();
    static String key(Uri uri, int index, WhisperModel detector) {
        return key(uri, index, detector, null);
    }

    static String key(Uri uri, int index, WhisperModel detector, String identity) {
        String id = uri + "#" + index + (detector == null ? "#none" : detector == WhisperModel.BASE ? "#base" : "")
                + (identity == null ? "" : "\n" + identity);
        return java.util.UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    static android.content.SharedPreferences cache(Context context) {
        return context.getSharedPreferences("whisper_tiny_languages", Context.MODE_PRIVATE);
    }

    static void install(Context context, WhisperModel detector, Uri uri, android.net.Network network,
                        java.util.function.BooleanSupplier cancelled,
                        java.util.function.IntConsumer progress) throws Exception {
        File target = detector.file(context);
        File temp = new File(target.getParentFile(), "whisper.part");
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        java.net.URLConnection connection = null;
        if (uri == null) {
            connection = network.openConnection(new URL("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/" + detector.filename));
            connection.setConnectTimeout(20000);
            connection.setReadTimeout(45000);
        }
        try {
            long size = uri == null ? -1 : importSize(context, uri);
            InputStream source = uri == null ? connection.getInputStream()
                    : context.getContentResolver().openInputStream(uri);
            if (source == null) throw new IOException();
            try (InputStream input = new ModelDownloadStream(source, connection == null ? size
                    : connection.getContentLengthLong(), detector.limit, cancelled, progress);
                 FileOutputStream output = new FileOutputStream(temp)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = input.read(buffer)) != -1;) {
                    hash.update(buffer, 0, n);
                    output.write(buffer, 0, n);
                }
            }
            if (cancelled.getAsBoolean() || !detector.sha256.equals(new java.math.BigInteger(1, hash.digest()).toString(16))
                    || !temp.renameTo(target)) throw new IOException();
        } finally {
            if (temp.exists()) temp.delete();
        }
    }

    private static long importSize(Context context, Uri uri) {
        String size = android.provider.OpenableColumns.SIZE;
        try (android.database.Cursor row = context.getContentResolver().query(uri, new String[]{size}, null, null, null)) {
            int column = row == null ? -1 : row.getColumnIndex(size);
            if (column >= 0 && row.moveToFirst() && !row.isNull(column)) return row.getLong(column);
        } catch (RuntimeException ignored) {
            // Some providers only support streaming.
        }
        return -1;
    }

    private static native String identify(String path, float[] samples, float[] confidence);

    static String detect(Context context, WhisperModel detector, LanguageSample sample, String hint) {
        float[] pcm = sample.samples();
        if (pcm == null || detector == null) return null;
        return detector.detect(WhisperModel.BASE.installed(context),
                model -> identifySample(context, model, pcm, hint));
    }

    private static String identifySample(Context context, WhisperModel detector, float[] pcm, String hint) {
        if (!detector.installed(context)) return null;
        try {
            System.loadLibrary("aiplayer_whisper");
            float[] score = new float[1];
            String code = identify(detector.file(context).getAbsolutePath(), pcm, score);
            return code != null && LanguageSample.confident(score[0], code.equals(hint)) ? code : null;
        } catch (LinkageError | RuntimeException failure) {
            android.util.Log.w("SpeechLanguage", "Whisper unavailable", failure);
            return null;
        }
    }
}
