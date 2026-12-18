package com.aiplayer.android;

import org.json.JSONArray;

final class TranscriptCue {
    enum TranslationOrigin { AUTOMATIC, ORIGINAL, MANUAL }

    final long startMs;
    final long endMs;
    String sourceText;
    String targetText;
    TranslationOrigin translationOrigin = TranslationOrigin.AUTOMATIC;
    boolean translationNeedsReview;
    boolean translationPending;
    boolean translatedDirectly;
    JSONArray wordStarts;
    boolean sentence;
    boolean sourceEdited;

    private SubtitleChunker originalPages;
    private SubtitleChunker translatedPages;

    String translatedSubtitle(long positionMs) {
        return translatedSubtitle(positionMs, null);
    }

    String translatedSubtitle(long positionMs, String language) {
        boolean vietnamese = "vi".equals(language) || language != null && language.startsWith("vi-");
        boolean english = "en".equals(language) || language != null && language.startsWith("en-");
        if (!hasTranslation()) return "";
        if (translatedPages == null || translatedPages.english != english || translatedPages.vietnamese != vietnamese || !targetText.equals(translatedPages.text)) {
            translatedPages = new SubtitleChunker(targetText, english, vietnamese);
        }
        return translatedPages.page(positionMs - startMs, endMs - startMs);
    }

    String sourceSubtitle(long positionMs) {
        return sourceSubtitle(positionMs, null);
    }

    String sourceSubtitle(long positionMs, String language) {
        boolean vietnamese = "vi".equals(language) || language != null && language.startsWith("vi-");
        boolean english = "en".equals(language) || language != null && language.startsWith("en-");
        if (originalPages == null || originalPages.english != english || originalPages.vietnamese != vietnamese || !sourceText.equals(originalPages.text)) {
            originalPages = new SubtitleChunker(sourceText, english, vietnamese);
        }
        return originalPages.page(positionMs - startMs, endMs - startMs, wordStarts, startMs);
    }

    boolean hasTranslation() {
        return targetText != null && !targetText.trim().isEmpty();
    }

    boolean canEditTranslation() {
        return !hasTranslation() || translationOrigin != TranslationOrigin.AUTOMATIC;
    }

    void setTranslation(String text, TranslationOrigin origin) {
        targetText = text;
        translationOrigin = origin;
        translationNeedsReview = false;
        translationPending = false;
        translatedDirectly = false;
    }

    void syncTranslationAfterSourceEdit() {
        if (translationOrigin == TranslationOrigin.ORIGINAL) {
            setTranslation(sourceText, TranslationOrigin.ORIGINAL);
        } else if (hasTranslation()) {
            translationNeedsReview = true;
        }
    }

    TranscriptCue copy() {
        TranscriptCue copy = new TranscriptCue(startMs, endMs, sourceText);
        copy.setTranslation(targetText, translationOrigin);
        copy.translationNeedsReview = translationNeedsReview;
        copy.translationPending = translationPending;
        copy.translatedDirectly = translatedDirectly;
        copy.wordStarts = wordStarts;
        copy.sentence = sentence;
        copy.sourceEdited = sourceEdited;
        return copy;
    }

    TranscriptCue(long startMs, long endMs, String sourceText) {
        this.startMs = startMs;
        this.endMs = endMs;
        this.sourceText = sourceText;
        this.targetText = "";
    }
}
