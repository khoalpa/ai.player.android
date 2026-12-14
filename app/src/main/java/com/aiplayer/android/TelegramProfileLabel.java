package com.aiplayer.android;

import java.util.Locale;

final class TelegramProfileLabel {
    private TelegramProfileLabel() {}

    static String initial(String name, String username) {
        String value = name.trim();
        if (value.isEmpty()) value = username.trim();
        if (value.isEmpty()) return "T";
        return value.substring(0, value.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
    }
}