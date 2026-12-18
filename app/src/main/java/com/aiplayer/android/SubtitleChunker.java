package com.aiplayer.android;

import java.util.List;

/** Presentation only. Translation and editing always use the entire cue. */
final class SubtitleChunker {
    private static final LanguageSegmentationProfile DEFAULT = LanguageSegmentationProfile.of("");
    final String text;
    private final List<Integer> ends;

    final boolean english, vietnamese;

    SubtitleChunker(String text) {
        this(text, false);
    }

    SubtitleChunker(String text, boolean english) {
        this(text, english, false);
    }

    SubtitleChunker(String text, boolean english, boolean vietnamese) {
        this.text = text;
        this.english = english;
        this.vietnamese = vietnamese;
        if (vietnamese) {
            ends = VietnameseSentenceSegmenter.text(text, 64, null, true, null);
            return;
        }
        if (english) {
            ends = EnglishSentenceSegmenter.text(text,64,null,true,null);
            return;
        }
        if (text.codePoints().anyMatch(KoreanHangul::syllable)) {
            ends = KoreanSentenceSegmenter.text(text, 30, null, true, null);
            return;
        }
        boolean han = text.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp)
                == Character.UnicodeScript.HAN);
        boolean japanese = text.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp)
                == Character.UnicodeScript.HIRAGANA || Character.UnicodeScript.of(cp) == Character.UnicodeScript.KATAKANA);
        if (japanese) {
            ends = JapaneseSentenceSegmenter.text(text, 24, null, true, null);
            return;
        }
        if (han) {
            ends = ChineseSentenceSegmenter.text(text, 20, null, true, null);
            return;
        }
        ends = MultilingualSentenceSegmenter.boundaries(text, DEFAULT, 64, null, false);
    }

    String page(long elapsed, long duration) {
        return page(elapsed, duration, null, 0);
    }

    String page(long elapsed, long duration, org.json.JSONArray words, long startMs) {
        int start = 0;
        for (int end : ends) {
            long change = duration * end / text.length();
            if (words != null && end < text.length()) {
                int offset = end;
                while (vietnamese && offset < text.length() && Character.isWhitespace(text.charAt(offset))) offset++;
                for (int i = 1; i < words.length(); i++) {
                    org.json.JSONArray word = words.optJSONArray(i);
                    if (word == null || word.optInt(0, -1) < end) continue;
                    if (word.optInt(0, -1) == offset) change = word.optLong(1, startMs + change) - startMs;
                    break;
                }
            }
            if (end == text.length() || elapsed < change) {
                return text.substring(start, end).trim();
            }
            start = end;
        }
        return text;
    }

    static String speech(String text, String language) {
        return speech(text, language, 0);
    }

    static String speech(String text, String language, long availableMs) {
        LanguageSegmentationProfile profile = LanguageSegmentationProfile.of(language);
        if ("vi".equals(profile.locale.getLanguage())) return VietnameseSpeechFormatter.format(text, availableMs);
        boolean chinese = "zh".equals(profile.locale.getLanguage());
        boolean japanese = "ja".equals(profile.locale.getLanguage());
        boolean korean = "ko".equals(profile.locale.getLanguage());
        boolean english = "en".equals(profile.locale.getLanguage());
        if (!english && !korean && !japanese && !chinese && text.length() <= profile.chars) return text;
        StringBuilder result = new StringBuilder();
        int start = 0;
        for (int end : MultilingualSentenceSegmenter.boundaries(text, profile, profile.chars, null, true)) {
            if (start > 0) result.append('\n');
            String part = text.substring(start, end).trim();
            result.append(english ? EnglishPunctuationRestorer.restore(part)
                    : korean ? KoreanPunctuationRestorer.restore(part, KoreanDialogueDetector.answerAt(text, end))
                    : japanese ? JapanesePunctuationRestorer.restore(part)
                    : chinese ? ChinesePunctuationRestorer.restore(part) : part);
            start = end;
        }
        return result.toString();
    }
}
