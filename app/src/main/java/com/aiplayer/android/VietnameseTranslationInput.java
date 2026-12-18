package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;

final class VietnameseTranslationInput {
    static List<String> sentences(String text, SlangPack pack) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        for (int end : VietnameseSentenceSegmenter.text(text,220,null,false,pack == null ? null : pack.normalizer)) {
            String part = VietnamesePunctuationRestorer.restore(text.substring(start,end));
            if (!part.isEmpty()) parts.add(part);
            start = end;
        }
        return parts;
    }
}
