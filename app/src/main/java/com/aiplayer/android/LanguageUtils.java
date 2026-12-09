package com.aiplayer.android;

import com.google.mlkit.nl.translate.TranslateLanguage;

import java.util.Locale;

final class LanguageUtils {
    private LanguageUtils() {
    }

    static String recognitionLanguage(String value, String fallback) {
        String code = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (!code.matches("[a-z]{2,3}") || "und".equals(code)) return fallback;
        String supported = normalizeLanguage(code, null);
        if (supported != null) return supported;
        Locale locale = Locale.forLanguageTag(code);
        return code.equals(locale.getDisplayLanguage(Locale.ENGLISH)) ? fallback : locale.getLanguage();
    }

    static String normalizeLanguage(String value, String fallback) {
        String language = value == null ? "" : value.trim().toLowerCase(Locale.US);
        if (language.isEmpty()) {
            return fallback;
        }
        if ("jp".equals(language)) {
            return "ja";
        }
        if ("cn".equals(language)) {
            return "zh";
        }
        if ("vn".equals(language)) {
            return "vi";
        }
        if ("auto".equals(language)) {
            return "auto";
        }
        String supported = TranslateLanguage.fromLanguageTag(language);
        return supported == null ? fallback : supported;
    }
}
