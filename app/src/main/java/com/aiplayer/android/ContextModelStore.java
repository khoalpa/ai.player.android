package com.aiplayer.android;

import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ContextModelStore {
    final ModelRuntime runtime = new ModelRuntime();
    private static final long MAX_BYTES = 2_600_000_000L;
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");

    interface Progress {
        void update(long written, long total);
    }

    final String id;
    final String name;
    final String sha256;

    final File file;
    final File checkpoints;

    ContextModelStore(String id, String name, String sha256, File file, File checkpoints) {
        this.id = id;
        this.name = name;
        this.sha256 = sha256;
        this.file = file;
        this.checkpoints = checkpoints;
    }

    static boolean supported() {
        return android.os.Process.is64Bit() && Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a");
    }

    static void hashPartial(File partial, MessageDigest digest, byte[] buffer,
                                    BooleanSupplier cancelled) throws IOException {
        try (InputStream existing = new FileInputStream(partial)) {
            int count;
            while ((count = existing.read(buffer)) != -1) {
                checkCancelled(cancelled);
                digest.update(buffer, 0, count);
            }
        }
    }

    static long resumedSize(String header, long offset) {
        return resumedSize(header, offset, MAX_BYTES);
    }

    static long resumedSize(String header, long offset, long maxBytes) {
        if (header == null) return -1;
        Matcher range = CONTENT_RANGE.matcher(header);
        if (!range.matches()) return -1;
        try {
            long start = Long.parseLong(range.group(1));
            long end = Long.parseLong(range.group(2));
            long total = Long.parseLong(range.group(3));
            return start == offset && end >= start && end == total - 1 && total <= maxBytes ? total : -1;
        } catch (NumberFormatException malformed) {
            return -1;
        }
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedIOException {
        if (cancelled.getAsBoolean()) throw new InterruptedIOException();
    }

    static String hex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            hex.append(Character.forDigit((value & 0xff) >>> 4, 16));
            hex.append(Character.forDigit(value & 0xf, 16));
        }
        return hex.toString();
    }
}
