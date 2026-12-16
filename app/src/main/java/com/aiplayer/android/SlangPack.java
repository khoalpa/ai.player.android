package com.aiplayer.android;

import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Versioned data only: imported packs cannot execute regexes or code. */
final class SlangPack {
    static final int MAX_BYTES = 512 * 1024;
    final String language, version, digest;
    final SlangNormalizer normalizer;
    final int count;

    SlangPack(String json, String expectedLanguage) throws Exception {
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw new IllegalArgumentException("Pack too large");
        JSONObject pack = new JSONObject(json);
        if (pack.getInt("schema") != 1 || !expectedLanguage.equals(pack.getString("language")))
            throw new IllegalArgumentException("Invalid dictionary language or schema");
        language = expectedLanguage;
        version = pack.getString("version");
        if (!version.matches("[A-Za-z0-9._-]{1,40}")) throw new IllegalArgumentException("Invalid version");
        if (pack.getString("license").isEmpty() || pack.getString("source").isEmpty())
            throw new IllegalArgumentException("Missing provenance");
        JSONArray data = pack.getJSONArray("entries");
        if (data.length() == 0 || data.length() > 2000) throw new IllegalArgumentException("Invalid entry count");
        List<SlangNormalizer.Entry> entries = new ArrayList<>();
        Set<String> forms = new HashSet<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject entry = data.getJSONObject(i);
            if (!"conservative".equals(entry.getString("review"))) throw new IllegalArgumentException("Unreviewed entry");
            String replacement = text(entry.getString("standard"), 256);
            text(entry.getString("example"), 512);
            List<String> variants = strings(entry.getJSONArray("forms"), 64);
            if (variants.isEmpty()) throw new IllegalArgumentException("Missing forms");
            for (String form : variants) {
                if (form.trim().isEmpty() || !forms.add(form.toLowerCase(java.util.Locale.ROOT)))
                    throw new IllegalArgumentException("Duplicate or empty form");
                entries.add(new SlangNormalizer.Entry(form, replacement,
                        entry.optBoolean("standalone", true), entry.optBoolean("ignoreCase", false),
                        strings(entry.optJSONArray("context"), 128), strings(entry.optJSONArray("exclude"), 128)));
            }
        }
        count = data.length();
        normalizer = new SlangNormalizer(entries);
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : hash) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        digest = hex.toString();
    }
    private static String text(String value, int max) {
        if (value.isEmpty() || value.length() > max || value.indexOf('\0') >= 0)
            throw new IllegalArgumentException("Invalid dictionary text");
        return value;
    }
    private static List<String> strings(JSONArray values, int max) throws Exception {
        List<String> result = new ArrayList<>();
        if (values != null) {
            if (values.length() > 16) throw new IllegalArgumentException("Too many variants or conditions");
            for (int i = 0; i < values.length(); i++) result.add(text(values.getString(i), max));
        }
        return result;
    }
}
