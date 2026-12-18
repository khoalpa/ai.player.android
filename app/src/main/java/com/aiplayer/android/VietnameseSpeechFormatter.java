package com.aiplayer.android;

final class VietnameseSpeechFormatter {
    static String format(String text, long availableMs) {
        boolean relaxed = availableMs <= 0 || availableMs >= 240L * VietnameseNormalizer.tokens(text).size();
        StringBuilder result = new StringBuilder();
        for (String sentence : VietnameseTranslationInput.sentences(text, null)) {
            if (result.length() > 0) result.append('\n');
            int start = 0;
            for (int end : VietnameseSentenceSegmenter.text(sentence, 100, null, true, null)) {
                String part = sentence.substring(start, end).trim();
                result.append(part);
                if (end < sentence.length()) {
                    if (availableMs > 0 && relaxed && !part.isEmpty() && Character.isLetterOrDigit(part.charAt(part.length()-1))) {
                        result.append(',');
                    }
                    result.append(relaxed ? '\n' : ' ');
                }
                start = end;
            }
        }
        return result.toString();
    }
}
