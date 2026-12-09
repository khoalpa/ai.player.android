package com.aiplayer.android;

final class TextChecks {
    private TextChecks() {}

    // String.isBlank() is only available from Android API 33.
    static boolean isBlank(String text) {
        for (int index = 0; index < text.length();) {
            int codePoint = text.codePointAt(index);
            if (!Character.isWhitespace(codePoint)) return false;
            index += Character.charCount(codePoint);
        }
        return true;
    }
}
