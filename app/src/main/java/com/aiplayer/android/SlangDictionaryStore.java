package com.aiplayer.android;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class SlangDictionaryStore {
    static final List<String> LANGUAGES = java.util.Collections.unmodifiableList(Arrays.asList("zh", "en", "ja", "ko", "vi"));
    private static final Map<String, SlangPack> PACKS = new LinkedHashMap<>();
    // Keep mutations and subsequent reads in submission order across screen recreation.
    private static final Map<String, java.util.concurrent.Executor> WORKERS = new LinkedHashMap<>();
    static java.util.concurrent.Executor worker(String language) {
        if (!LANGUAGES.contains(language)) throw new IllegalArgumentException("Unsupported language");
        synchronized (WORKERS) {
            return WORKERS.computeIfAbsent(language, key -> new java.util.concurrent.ThreadPoolExecutor(
                    0, 1, 30, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>()));
        }
    }
    private static final String PREFIX = "slang.";
    private static SharedPreferences prefs(Context app) {
        return app.getSharedPreferences(AppSettings.PREFS, Context.MODE_PRIVATE);
    }
    static boolean enabled(Context app) { return prefs(app).getBoolean(PREFIX + "enabled", true); }
    static void enable(Context app, boolean value) { prefs(app).edit().putBoolean(PREFIX + "enabled", value).apply(); }
    static boolean active(Context app, String language) {
        return prefs(app).getBoolean(PREFIX + language + ".active", "zh".equals(language) || "en".equals(language));
    }
    static void activate(Context app, String language, boolean value) {
        prefs(app).edit().putBoolean(PREFIX + language + ".active", value).apply();
    }
    static synchronized SlangPack pack(Context app, String language) {
        if (!LANGUAGES.contains(language)) return null;
        String json = prefs(app).getString(PREFIX + language + ".json", null);
        String cacheKey = language + "\n" + (json == null ? "builtin" : json);
        SlangPack cached = PACKS.get(cacheKey);
        if (cached != null) return cached;
        try {
            if (json == null) {
                try (InputStream input = app.getAssets().open("slang/" + language + ".json")) { json = read(input); }
            }
            SlangPack result = new SlangPack(json, language);
            // Bound the in-process cache across downloaded versions and resets.
            if (PACKS.size() >= 10) PACKS.clear();
            PACKS.put(cacheKey, result);
            return result;
        } catch (Exception error) {
            android.util.Log.w("SlangDictionary", "Dictionary unavailable: " + language);
            return null;
        }
    }
    static final class Snapshot {
        final Map<String, SlangPack> packs;
        final String signature;
        Snapshot(Map<String, SlangPack> packs, String signature) {
            this.packs = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(packs));
            this.signature = signature;
        }
        String normalize(String language, String text) {
            String code = language == null ? "" : language.toLowerCase(java.util.Locale.ROOT).split("[-_]")[0];
            SlangPack pack = packs.get(code);
            return pack == null ? text : pack.normalizer.normalize(text);
        }
    }
    static synchronized Snapshot snapshot(Context app) {
        Map<String, SlangPack> selected = new LinkedHashMap<>();
        StringBuilder signature = new StringBuilder("slang-v1");
        if (enabled(app)) for (String language : LANGUAGES) {
            if (!active(app, language)) continue;
            SlangPack pack = pack(app, language);
            if (pack != null) {
                selected.put(language, pack);
                signature.append(':').append(language).append(':').append(pack.digest);
            }
        }
        return new Snapshot(selected, signature.toString());
    }
    static void remove(Context app, String language) {
        // Removal disables the pack and drops its downloaded data. A bundled seed can be re-enabled offline.
        prefs(app).edit().remove(PREFIX + language + ".json")
                .putBoolean(PREFIX + language + ".active", false).apply();
    }
    static String read(InputStream input) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int length;
        while ((length = input.read(buffer)) != -1) {
            if (bytes.size() + length > SlangPack.MAX_BYTES) throw new java.io.IOException("Pack too large");
            bytes.write(buffer, 0, length);
        }
        return bytes.toString(StandardCharsets.UTF_8.name());
    }
    static void update(Context app, String language) throws Exception {
        if (!LANGUAGES.contains(language)) throw new IllegalArgumentException("Unsupported language");
        URL url = new URL("https://raw.githubusercontent.com/khoalpa/ai.player.android/main/app/src/main/assets/slang/" + language + ".json");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(15_000);
        connection.setInstanceFollowRedirects(false);
        try {
            if (connection.getResponseCode() != 200 || connection.getContentLengthLong() > SlangPack.MAX_BYTES)
                throw new java.io.IOException("Dictionary download failed");
            String json;
            try (InputStream input = connection.getInputStream()) { json = read(input); }
            new SlangPack(json, language); // Validate before atomically replacing the stored version.
            if (!prefs(app).edit().putString(PREFIX + language + ".json", json).commit())
                throw new java.io.IOException("Could not save dictionary");
        } finally { connection.disconnect(); }
    }
    private SlangDictionaryStore() {}
}
