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
        if (!hasTranslation()) return "";
        if (translatedPages == null || !targetText.equals(translatedPages.text)) {
            translatedPages = new SubtitleChunker(targetText);
        }
        return translatedPages.page(positionMs - startMs, endMs - startMs);
    }

    String sourceSubtitle(long positionMs) {
        if (originalPages == null || !sourceText.equals(originalPages.text)) {
            originalPages = new SubtitleChunker(sourceText);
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
