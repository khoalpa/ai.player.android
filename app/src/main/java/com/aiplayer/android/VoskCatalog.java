package com.aiplayer.android;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.HttpsURLConnection;

final class VoskCatalog {
    private static final String BASE = "https://alphacephei.com/vosk/models/";
    private static final int MAX_BYTES = 512 * 1024;

    static final class Entry {
        final String name;
        final String language;
        final String type;
        final long bytes;
        final boolean obsolete;
        final String key;

        Entry(String name, String language, String type, long bytes, boolean obsolete) {
            this.name = name;
            this.language = language;
            this.type = type;
            this.bytes = bytes;
            this.obsolete = obsolete;
            key = VoskModelStore.keyForPackage(language, name);
        }

        String url() {
            return BASE + name + ".zip";
        }
    }

    static synchronized List<Entry> load(Context context) throws IOException, JSONException {
        try (InputStream cached = cache(context).openRead()) {
            return parse(read(cached));
        } catch (IOException | JSONException ignored) {
            try (InputStream bundled = context.getAssets().open("vosk-catalog.json")) {
                return parse(read(bundled));
            }
        }
    }

    static List<Entry> refresh(Context context) throws IOException, JSONException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(BASE + "model-list.json").openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(5_000);
        connection.setReadTimeout(5_000);
        byte[] bytes;
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Vosk catalog unavailable");
            try (InputStream input = connection.getInputStream()) {
                bytes = read(input);
            }
        } finally {
            connection.disconnect();
        }
        List<Entry> entries = parse(bytes);
        synchronized (VoskCatalog.class) {
            AtomicFile cache = cache(context);
            FileOutputStream output = cache.startWrite();
            try {
                output.write(bytes);
                cache.finishWrite(output);
            } catch (IOException error) {
                cache.failWrite(output);
                throw error;
            }
        }
        return entries;
    }

    private static AtomicFile cache(Context context) {
        return new AtomicFile(new File(context.getFilesDir(), "vosk-catalog.json"));
    }

    private static byte[] read(InputStream input) throws IOException {
        java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > MAX_BYTES) throw new IOException("Vosk catalog too large");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    static List<Entry> parse(byte[] bytes) throws JSONException {
        JSONArray data = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("name");
            String type = item.optString("type");
            if (!name.matches("vosk-model-[a-z0-9._-]{1,109}")
                    || !("small".equals(type) || "big".equals(type) || "big-lgraph".equals(type))) continue;
            String language = Locale.forLanguageTag(item.optString("lang")).getLanguage();
            switch (language) {
                case "cn": language = "zh"; break;
                case "vn": language = "vi"; break;
                case "ua": language = "uk"; break;
                case "kz": language = "kk"; break;
            }
            if (!language.matches("[a-z]{2,3}")) continue;
            Entry entry = new Entry(name, language, type, item.optLong("size", -1),
                    item.optBoolean("obsolete"));
            if (entry.url().equals(item.optString("url", entry.url()))) entries.putIfAbsent(name, entry);
        }
        if (entries.isEmpty()) throw new JSONException("Empty Vosk catalog");
        return new ArrayList<>(entries.values());
    }

    private VoskCatalog() {}
}
