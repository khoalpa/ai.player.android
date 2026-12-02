package com.aiplayer.android;

import android.content.Context;
import android.text.format.Formatter;

import java.io.File;
import java.io.IOException;

final class StorageSpace {
    // Storage failures also cross callbacks that carry only a string.
    private static final String LOW_SPACE = "[AI_PLAYER_LOW_SPACE]";
    static final long VIDEO_RESERVE = 16L * 1024 * 1024;
    static final long WRITE_RESERVE = 1024 * 1024;

    private StorageSpace() {}

    static void require(File directory, long needed) throws IOException {
        require(needed, directory.getUsableSpace());
    }

    static void require(long needed, long available) throws IOException {
        if (available < needed) {
            throw new IOException(LOW_SPACE + needed + "\t" + available);
        }
    }

    static boolean isLowSpace(String message) {
        return message != null && message.contains(LOW_SPACE);
    }

    static String display(Context context, String message, InterfaceLanguages languages) {
        if (!isLowSpace(message)) return message;
        String sizes = message.substring(message.indexOf(LOW_SPACE) + LOW_SPACE.length());
        int separator = sizes.indexOf('\t');
        if (separator < 0) return languages.text("storage.low");
        String needed = formatSize(context, sizes.substring(0, separator));
        String available = formatSize(context, sizes.substring(separator + 1));
        return languages.text("storage.low_details").replace("{needed}", needed).replace("{available}", available);
    }

    private static String formatSize(Context context, String value) {
        try {
            return Formatter.formatFileSize(context, Long.parseLong(value));
        } catch (NumberFormatException legacyFormattedSize) {
            return value;
        }
    }
}
