package com.aiplayer.android;

import java.util.Locale;
import java.util.Set;

/** Pinned text-only GGUF packs. The TranslateGemma quantization is community supplied. */
enum TranslationGguf {
    GEMMA("translategemma-4b", "TranslateGemma", "TranslateGemma 4B Q4_K_M", "2,49 GB",
            "mradermacher/translategemma-4b-it-GGUF", "d37868f759d2f817a43d28dd80cf9f982ffa62fd",
            "translategemma-4b-it.Q4_K_M.gguf", 2489909760L,
            "81200d03e843d2ec1ece6eeafe7d13cb6e5211e1fcd336ade55790b683a08330"),
    HY("hy-mt1.5-1.8b", "HY‑MT", "HY‑MT1.5‑1.8B Q4_K_M", "1,13 GB",
            "tencent/HY-MT1.5-1.8B-GGUF", "265b2e615a7dc9b06c435dc878829ad99a512ba2",
            "HY-MT1.5-1.8B-Q4_K_M.gguf", 1133080512L,
            "4383ac0c3c8e476de98ff979c2a3f069f8c4fb385e7860cf2d28da896cc477c7");

    final String id, family, title, sizeLabel, base, filename, sha256;
    final long bytes;
    TranslationGguf(String id, String family, String title, String sizeLabel, String repo,
                    String revision, String filename, long bytes, String sha256) {
        this.id = id; this.family = family; this.title = title; this.sizeLabel = sizeLabel;
        this.base = "https://huggingface.co/" + repo + "/resolve/" + revision + "/";
        this.filename = filename; this.bytes = bytes; this.sha256 = sha256;
    }

    private static final Set<String> HY_LANGUAGES = Set.of((
            "zh en fr pt es ja tr ru ar ko th it de vi ms id tl pl cs nl km my fa gu hi "
            + "he te mr bn ta ur uk bo kk mn ug yue zh-Hant").split(" "));

    boolean supports(String source, String target) {
        Set<String> languages = this == HY ? HY_LANGUAGES : GEMMA_LANGUAGES;
        return ("auto".equals(source) || languages.contains(code(source))) && languages.contains(code(target));
    }

    private static final Set<String> GEMMA_LANGUAGES = Set.of((
            "ar bg bn ca cs da de el en es et fa fi fil fr gu he hi hr hu id is it ja kn ko lt lv "
            + "mk ml mr ms nl no pa pl pt ro ru sk sl sr sv sw ta te th tr uk ur vi zh").split(" "));

    String prompt(String source, String target, String text) {
        // Do not allow source text to inject chat control tokens into the native tokenizer.
        text = text.replace("<|", "＜|").replace("<｜", "＜｜")
                .replace("<start_of_turn>", "＜start_of_turn>").replace("<end_of_turn>", "＜end_of_turn>")
                .replace("<bos>", "＜bos>").replace("<eos>", "＜eos>");
        source = code(source);
        target = code(target);
        String from = language(source), to = language(target);
        if (this == GEMMA) {
            return "<bos><start_of_turn>user\nYou are a professional " + from + " (" + source
                    + ") to " + to + " (" + target + ") translator. Your goal is to accurately convey the meaning and nuances of the original "
                    + from + " text while adhering to " + to + " grammar, vocabulary, and cultural sensitivities.\n"
                    + "Produce only the " + to + " translation, without any additional explanations or commentary. Please translate the following "
                    + from + " text into " + to + ":\n\n\n" + text
                    + "<end_of_turn>\n<start_of_turn>model\n";
        }
        String instruction = "zh".equals(source) || "zh".equals(target) || source.startsWith("zh-") || target.startsWith("zh-")
                ? "将以下文本翻译为" + to + "，注意只需要输出翻译后的结果，不要额外解释："
                : "Translate the following segment into " + to + ", without additional explanation.";
        // HY-MT's published template uses add_generation_prompt=false, ending in holder no 8.
        return "<｜hy_begin▁of▁sentence｜><｜hy_User｜>" + instruction + "\n\n" + text
                + "<｜hy_place▁holder▁no▁8｜>";
    }

    private String code(String code) {
        if (this == GEMMA && "tl".equals(code)) return "fil";
        if (this == HY && "fil".equals(code)) return "tl";
        return code;
    }

    private static String language(String code) {
        return Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH);
    }
}
