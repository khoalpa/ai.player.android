package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class EnglishTranslationInput {
    private static final Pattern LINKED = Pattern.compile("(?i)^(?:as a result|in other words|therefore|for example)\\b.*");

    static List<String> sentences(String text, SlangPack pack) {
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int end : EnglishSentenceSegmenter.text(text,220,null,false,pack == null ? null : pack.normalizer)) {
            String raw = text.substring(start,end);
            start = end;
            String part = EnglishPunctuationRestorer.restore(raw);
            if (part.isEmpty()) continue;
            int last = result.size() - 1;
            if (last >= 0 && !raw.contains("\n") && LINKED.matcher(part).matches()
                    && result.get(last).endsWith(".") && part.endsWith(".")
                    && result.get(last).split("\\s+").length + part.split("\\s+").length <= 45)
                result.set(last, result.get(last) + " " + part);
            else result.add(part);
        }
        return result;
    }
}
