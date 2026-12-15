package com.aiplayer.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import android.util.JsonReader;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class InterfaceLanguages {
    private static final int MAX_BYTES = 512 * 1024;

    static final class LanguageFileTooLarge extends IOException {
        LanguageFileTooLarge() {
            super("Language file is too large");
        }
    }
    private static final Pattern ID = Pattern.compile("[a-z]{2,8}(?:-[a-z0-9]{2,8}){0,4}");
    private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_]*(?:\\.[a-z0-9_]+)*");
    private static final Pattern VARIABLE = Pattern.compile("\\{[a-z][a-z0-9_]*\\}");
    private static final String DEFAULT_ID = "vi";
    private static final String SELECTED = "selected";
    private static final String[] BUILT_IN_IDS = {"ja", "en", "vi", "ko", "zh-hans"};

    static final class Pack {
        final String id;
        final String name;
        final Map<String, String> labels;
        private final boolean builtIn;

        Pack(String id, String name, Map<String, String> labels) {
            this(id, name, labels, false);
        }

        Pack(String id, String name, Map<String, String> labels, boolean builtIn) {
            this.id = id;
            this.name = name;
            this.labels = Collections.unmodifiableMap(new LinkedHashMap<>(labels));
            this.builtIn = builtIn;
        }

        boolean builtIn() { return builtIn; }
    }

    private final SharedPreferences preferences;
    private final File directory;
    private final Map<String, Pack> builtIns = new LinkedHashMap<>();
    private final Map<String, Pack> packs = new LinkedHashMap<>();
    private final Pack english;
    private volatile Pack selected;

    InterfaceLanguages(Context context) {
        preferences = context.getSharedPreferences("interface_language", Context.MODE_PRIVATE);
        directory = new File(context.getFilesDir(), "interface-languages");
        for (String id : BUILT_IN_IDS) builtIns.put(id, builtIn(context, id));
        english = builtIns.get("en");
        packs.putAll(builtIns);
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".json"));
        if (files != null) {
            java.util.Arrays.sort(files);
            for (File file : files) {
                try (FileInputStream input = new AtomicFile(file).openRead()) {
                    Pack pack = read(input);
                    if (!"en".equals(pack.id) && !"vi".equals(pack.id)
                            && file.getName().equals(pack.id + ".json")) packs.put(pack.id, pack);
                } catch (IOException ignored) {
                    // A damaged custom pack must not prevent the app from starting.
                }
            }
        }
        String id = preferences.getString(SELECTED, DEFAULT_ID);
        selected = packs.getOrDefault(id, packs.get(DEFAULT_ID));
    }

    private Pack builtIn(Context context, String id) {
        try (InputStream input = context.getAssets().open("interface-languages/" + id + ".json")) {
            Pack pack = decode(input);
            if (!id.equals(pack.id)) throw new IOException("Invalid built-in language id");
            return new Pack(pack.id, pack.name, pack.labels, true);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot load built-in interface language " + id, e);
        }
    }

    Pack selected() { return selected; }
    Pack get(String id) { return packs.get(id); }
    List<Pack> all() { return new ArrayList<>(packs.values()); }
    Map<String, String> sourceLabels() { return english.labels; }

    String text(String key) {
        Pack current = selected;
        String value = current.labels.get(key);
        if (value != null && !value.trim().isEmpty() && !key.equals(value.trim())) return value;
        Pack builtIn = builtIns.get(current.id);
        if (builtIn != null && builtIn.labels.containsKey(key)) return builtIn.labels.get(key);
        return english.labels.getOrDefault(key, key);
    }

    void select(Pack pack) {
        selected = pack;
        preferences.edit().putString(SELECTED, pack.id).apply();
    }

    void restoreDefault() {
        selected = packs.get(DEFAULT_ID);
        preferences.edit().remove(SELECTED).apply();
    }

    Pack read(InputStream input) throws IOException {
        Pack pack = decode(input);
        validate(pack);
        return pack;
    }

    void save(Pack pack) throws IOException {
        validate(pack);
        File target = customPackFile(pack);
        byte[] data = encode(pack);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Language directory");
        AtomicFile file = new AtomicFile(target);
        FileOutputStream output = file.startWrite();
        try {
            output.write(data);
            file.finishWrite(output);
        } catch (IOException e) {
            file.failWrite(output);
            throw e;
        }
        packs.put(pack.id, pack);
        if (pack.id.equals(selected.id)) selected = pack;
    }

    void delete(Pack pack) throws IOException {
        File file = customPackFile(pack);
        new AtomicFile(file).delete();
        if (file.exists()) throw new IOException("Cannot delete language");
        Pack builtIn = builtIns.get(pack.id);
        if (builtIn == null) packs.remove(pack.id);
        else packs.put(pack.id, builtIn);
        if (pack.id.equals(selected.id)) select(english);
    }

    private File customPackFile(Pack pack) throws IOException {
        if (!validId(pack.id)) throw new IOException("Invalid language code");
        Pack existing = packs.get(pack.id);
        if (pack.builtIn() || (existing != null && existing.builtIn())) {
            throw new IOException("Built-in language");
        }
        File root = directory.getCanonicalFile();
        File file = new File(root, pack.id + ".json");
        if (!file.equals(file.getCanonicalFile())) {
            throw new IOException("Invalid language file path");
        }
        return file;
    }

    private void validate(Pack pack) throws IOException {
        if (!validId(pack.id) || pack.name.trim().isEmpty() || pack.name.length() > 80) {
            throw new IOException("Invalid language code or name");
        }
        for (Map.Entry<String, String> label : pack.labels.entrySet()) {
            if (!validLabel(label.getKey(), label.getValue())) {
                throw new IOException(label.getKey());
            }
        }
    }

    static boolean validId(String id) { return ID.matcher(id).matches(); }

    boolean validLabel(String key, String value) {
        String original = english.labels.get(key);
        return KEY.matcher(key).matches() && !value.trim().isEmpty() && value.length() <= 4000
                && (original == null || variables(original).equals(variables(value)));
    }

    private static Set<String> variables(String text) {
        Set<String> result = new HashSet<>();
        java.util.regex.Matcher matcher = VARIABLE.matcher(text);
        while (matcher.find()) result.add(matcher.group());
        return result;
    }

    static byte[] encode(Pack pack) throws IOException {
        try {
            JSONObject json = new JSONObject().put("version", 1).put("id", pack.id)
                    .put("name", pack.name).put("labels", new JSONObject(pack.labels));
            byte[] bytes = (json.toString(2) + "\n").getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_BYTES) throw new LanguageFileTooLarge();
            return bytes;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private static Pack decode(InputStream input) throws IOException {
        if (input == null) throw new IOException("Missing language file");
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (bytes.size() + count > MAX_BYTES) throw new IOException("Language file is too large");
            bytes.write(buffer, 0, count);
        }
        String json = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
        if (json.startsWith("\uFEFF")) json = json.substring(1);
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            int version = 0;
            String id = null;
            String name = null;
            Map<String, String> labels = null;
            Set<String> fields = new HashSet<>();
            reader.beginObject();
            while (reader.hasNext()) {
                String field = reader.nextName();
                if (!fields.add(field)) throw new IOException("Duplicate field");
                switch (field) {
                    case "version": version = reader.nextInt(); break;
                    case "id": id = readString(reader); break;
                    case "name": name = readString(reader); break;
                    case "labels": labels = readLabels(reader); break;
                    default: reader.skipValue();
                }
            }
            reader.endObject();
            if (version != 1 || id == null || name == null || labels == null
                    || reader.peek() != android.util.JsonToken.END_DOCUMENT) throw new IOException("Invalid language file");
            return new Pack(id, name, labels);
        } catch (IllegalStateException | NumberFormatException e) {
            throw new IOException("Invalid language file", e);
        }
    }

    private static Map<String, String> readLabels(JsonReader reader) throws IOException {
        Map<String, String> labels = new LinkedHashMap<>();
        reader.beginObject();
        while (reader.hasNext()) {
            String key = reader.nextName();
            String value = readString(reader);
            if (!KEY.matcher(key).matches() || value.trim().isEmpty() || value.length() > 4000
                    || labels.putIfAbsent(key, value) != null) throw new IOException("Invalid label");
        }
        reader.endObject();
        return labels;
    }

    private static String readString(JsonReader reader) throws IOException {
        if (reader.peek() != android.util.JsonToken.STRING) throw new IOException("Expected text");
        return reader.nextString();
    }
}
