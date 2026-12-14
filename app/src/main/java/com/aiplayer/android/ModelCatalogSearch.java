package com.aiplayer.android;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

final class ModelCatalogSearch {
    private static final Pattern LATIN_ACCENTS = Pattern.compile("(?<=[a-z])\\p{M}+");

    private ModelCatalogSearch() {}

    static final class Choice {
        final String key;
        final String searchText;
        private final String label;

        Choice(String key, String label) {
            this.key = key;
            this.label = label;
            searchText = normalize(label + " " + key);
        }

        @Override public String toString() { return label; }
    }

    static String normalize(String text) {
        String decomposed = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return LATIN_ACCENTS.matcher(decomposed).replaceAll("").replace('đ', 'd');
    }
}
