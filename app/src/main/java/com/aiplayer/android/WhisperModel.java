package com.aiplayer.android;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.util.Collections;

enum WhisperModel {
    BASE("base", "Whisper Base", "148 MB", 150_000_000L,
            "60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe"),
    TINY("tiny", "Whisper Tiny", "77.7 MB", 80_000_000L,
            "be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21");

    final String id;
    final String title;
    final String size;
    final String filename;
    final long limit;
    final String sha256;

    WhisperModel(String variant, String title, String size, long limit, String sha256) {
        this.id = "whisper-" + variant;
        this.title = title;
        this.size = size;
        this.filename = "ggml-" + variant + ".bin";
        this.limit = limit;
        this.sha256 = sha256;
    }

    static WhisperModel from(String id) {
        for (WhisperModel model : values()) if (model.id.equals(id)) return model;
        return null;
    }

    static WhisperModel resolve(String preferred, boolean base, boolean tiny) {
        if (tiny && TINY.id.equals(preferred)) return TINY;
        if (base) return BASE;
        return tiny ? TINY : null;
    }

    static WhisperModel selected(Context context, ModelPreferences defaults) {
        return resolve(defaults.get(ModelPreferences.Task.DETECTION), BASE.installed(context), TINY.installed(context));
    }

    String detect(boolean baseAvailable, java.util.function.Function<WhisperModel, String> identify) {
        String result = identify.apply(this);
        // Each native call releases its context before the next model is loaded.
        return result == null && this == TINY && baseAvailable ? identify.apply(BASE) : result;
    }

    File file(Context context) {
        return new File(context.getNoBackupFilesDir(), filename);
    }

    boolean installed(Context context) {
        return file(context).isFile();
    }

    ModelExport export(Context context) throws IOException {
        File source = file(context);
        if (!source.isFile()) throw new IOException(filename);
        return new ModelExport(filename, "application/octet-stream", Collections.singletonMap(filename, source));
    }
}
