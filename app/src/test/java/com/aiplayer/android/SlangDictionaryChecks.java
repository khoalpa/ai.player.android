package com.aiplayer.android;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Also runnable directly on a JVM when the Android build toolchain is unavailable. */
public final class SlangDictionaryChecks {
    private static int assertions;
    private static void equal(Object expected, Object actual) {
        assertions++;
        if (!expected.equals(actual)) throw new AssertionError("Expected <" + expected + "> but was <" + actual + ">");
    }
    private static void rejects(String json, String language) throws Exception {
        assertions++;
        try { new SlangPack(json, language); }
        catch (Exception expected) { return; }
        throw new AssertionError("Invalid pack accepted");
    }
    static void verify(Path directory) throws Exception {
        Map<String, SlangPack> packs = new LinkedHashMap<>();
        int entries = 0;
        for (String language : Arrays.asList("zh", "en", "ja", "ko", "vi")) {
            String json = new String(Files.readAllBytes(directory.resolve(language + ".json")),
                    java.nio.charset.StandardCharsets.UTF_8);
            SlangPack pack = new SlangPack(json, language);
            packs.put(language, pack);
            entries += pack.count;
            JSONArray data = new JSONObject(json).getJSONArray("entries");
            for (int i = 0; i < data.length(); i++) {
                JSONObject entry = data.getJSONObject(i);
                JSONArray forms = entry.getJSONArray("forms");
                for (int j = 0; j < forms.length(); j++) {
                    equal(entry.getString("standard"), pack.normalizer.normalize(forms.getString(j)));
                }
            }
            equal(64, pack.digest.length());
            equal(pack.digest, new SlangPack(json, language).digest);
            equal(false, pack.digest.equals(new SlangPack(json + " ", language).digest));
            rejects(json, "other");
            JSONObject invalid = new JSONObject(json).put("schema", 99);
            rejects(invalid.toString(), language);
            invalid = new JSONObject(json).put("version", "../bad");
            rejects(invalid.toString(), language);
            invalid = new JSONObject(json).put("entries", new JSONArray());
            rejects(invalid.toString(), language);
            invalid = new JSONObject(json);
            invalid.getJSONArray("entries").put(invalid.getJSONArray("entries").getJSONObject(0));
            rejects(invalid.toString(), language);
            invalid = new JSONObject(json);
            invalid.getJSONArray("entries").getJSONObject(0).put("review", "unreviewed");
            rejects(invalid.toString(), language);
        }
        SlangNormalizer en = packs.get("en").normalizer;
        equal("I do not know, to be honest!", en.normalize("IDK, tbh!"));
        equal("sidkick idk2 _idk idk_ a\u0301idk", en.normalize("sidkick idk2 _idk idk_ a\u0301idk"));
        equal("https://site.com/idk @idk #idk idk@example.com idk.java src/idk", en.normalize(
                "https://site.com/idk @idk #idk idk@example.com idk.java src/idk"));
        equal("`idk thx` I do not know", en.normalize("`idk thx` idk"));
        equal("```java\nidk thx\n``` I do not know", en.normalize("```java\nidk thx\n``` idk"));
        equal("```idk thx", en.normalize("```idk thx"));
        equal("`idk thx", en.normalize("`idk thx"));
        equal("😀 I do not know\nthanks!", en.normalize("😀 idk\nthx!"));
        equal("send me a private message", en.normalize("DM ME"));
        equal("", en.normalize(""));
        equal("你非常出色！", packs.get("zh").normalizer.normalize("你yyds！"));
        equal("xyyds yyds2", packs.get("zh").normalizer.normalize("xyyds yyds2"));
        equal("草 666 520", packs.get("zh").normalizer.normalize("草 666 520"));
        equal("草を刈る。今日は草。", packs.get("ja").normalizer.normalize("草を刈る。今日は草。"));
        equal("không biết được không?", packs.get("vi").normalizer.normalize("khum biết đc khum?"));
        equal("가나다 하하하!", packs.get("ko").normalizer.normalize("가나다 ㅋㅋㅋ!"));
        equal("Sentence without slang.", en.normalize("Sentence without slang."));
        SlangNormalizer rules = new SlangNormalizer(Arrays.asList(
                new SlangNormalizer.Entry("a b", "c", true, false, Collections.emptyList(), Collections.emptyList()),
                new SlangNormalizer.Entry("a", "b", true, false, Collections.emptyList(), Collections.emptyList()),
                new SlangNormalizer.Entry("b", "c", true, false, Collections.emptyList(), Collections.emptyList()),
                new SlangNormalizer.Entry("lit", "exciting", true, true, Arrays.asList("party"), Arrays.asList("candle"))));
        equal("c b", rules.normalize("a b a")); // Longest phrase first; no cascading a -> b -> c.
        equal("party exciting!", rules.normalize("party lit!"));
        equal("party candle lit!", rules.normalize("party candle lit!"));
        equal("party! lit", rules.normalize("party! lit")); // Context cannot leak across sentences.
        equal("lit", rules.normalize("lit"));
        rejects(" ".repeat(SlangPack.MAX_BYTES + 1), "en");
        equal(true, entries >= 140);
    }
    public static void main(String[] args) throws Exception {
        verify(Path.of(args[0]));
        System.out.println("Passed " + assertions + " dictionary assertions");
    }
}
