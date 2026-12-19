package com.aiplayer.android;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class ManualTranscriptTranslation {
    static final int MAX_CHARS = 2_000_000;
    static final int MAX_LINE = 16_384;
    static final int MAX_ERRORS = 50;

    static final class TooLarge extends IOException {}

    // Bound a single unterminated line before allocating its full contents.
    private static final class Lines {
        private final BufferedReader reader;
        private int total;
        private boolean afterCR;

        Lines(Reader input) { reader = new BufferedReader(input); }

        String next() throws IOException {
            checkCancelled();
            StringBuilder line = new StringBuilder();
            while (true) {
                if ((total & 1023) == 0) checkCancelled();
                int c = reader.read();
                if (c < 0) return line.length() == 0 ? null : line.toString();
                if (++total > MAX_CHARS) throw new TooLarge();
                boolean skip = afterCR && c == '\n';
                afterCR = c == '\r';
                if (skip) continue;
                if ((c >= '\n' && c <= '\r') || c == 0x85 || c == 0x2028 || c == 0x2029)
                    return line.toString();
                if (line.length() >= MAX_LINE) throw new TooLarge();
                line.append((char) c);
            }
        }
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
    }
    private static final String HEADER = "AI-PLAYER-TRANSCRIPT-V1 ";
    private static final String LEGACY_INSTRUCTION = "Chỉ dịch nội dung sau dấu |. Giữ nguyên dòng mã AI-PLAYER, mã câu và mốc thời gian. Mỗi câu một dòng.";

    static final class Validation {
        final List<String> translations;
        final List<String> errors;
        final int validCount;

        Validation(List<String> translations, List<String> errors, int validCount) {
            this.translations = translations;
            this.errors = errors;
            this.validCount = validCount;
        }
    }

    private ManualTranscriptTranslation() {}

    static String export(String video, List<TranscriptCue> cues, String instruction) {
        StringBuilder output = new StringBuilder("# ").append(instruction.replaceAll("\\R", " ")).append('\n')
                .append(header(video, cues)).append('\n');
        for (int index = 0; index < cues.size(); index++) {
            TranscriptCue cue = cues.get(index);
            output.append(id(index)).append(' ').append(range(cue)).append(" | ")
                    .append(cue.sourceText.replaceAll("\\R", " ")).append('\n');
        }
        return output.toString();
    }

    static Validation validate(String input, String video, List<TranscriptCue> cues) {
        try {
            return validate(new StringReader(input), video, cues);
        } catch (IOException error) {
            return new Validation(List.of(), List.of(UiText.label("manual.too_large")), 0);
        }
    }

    static Validation validate(Reader input, String video, List<TranscriptCue> cues) throws IOException {
        checkCancelled();
        String expectedHeader = header(video, cues);
        Map<String, Integer> indices = new HashMap<>();
        for (int index = 0; index < cues.size(); index++) {
            checkCancelled();
            indices.put(id(index), index);
        }
        String[] translations = new String[cues.size()];
        boolean[] seen = new boolean[cues.size()];
        List<String> errors = new ArrayList<>();
        boolean headerFound = false;
        int lineNumber = 0;
        Lines lines = new Lines(input);
        for (String raw; (raw = lines.next()) != null;) {
            lineNumber++;
            String line = raw.trim();
            if (line.startsWith("\uFEFF")) line = line.substring(1).trim();
            if (line.isEmpty() || line.equals(LEGACY_INSTRUCTION) || (!headerFound && line.startsWith("# "))
                    || line.equals("```") || line.equals("```text")) continue;
            if (line.startsWith(HEADER)) {
                if (headerFound || !line.equals(expectedHeader)) {
                    if (errors.size() <= MAX_ERRORS)
                        errors.add(UiText.label("manual.header_mismatch", "line", Integer.toString(lineNumber)));
                }
                headerFound = true;
                continue;
            }
            int endId = line.indexOf(']');
            String id = endId >= 0 ? line.substring(0, endId + 1) : "";
            Integer index = indices.get(id);
            if (index == null) {
                if (errors.size() <= MAX_ERRORS)
                    errors.add(UiText.label("manual.invalid_id", "line", Integer.toString(lineNumber),
                            "id", id.substring(0, Math.min(64, id.length()))));
                continue;
            }
            if (seen[index]) {
                translations[index] = null;
                if (errors.size() <= MAX_ERRORS) errors.add(UiText.label("manual.duplicate_id", "id", id));
                continue;
            }
            seen[index] = true;
            int separator = line.indexOf('|', endId);
            if (separator < 0 || !line.substring(endId + 1, separator).trim().equals(range(cues.get(index)))) {
                if (errors.size() <= MAX_ERRORS) errors.add(UiText.label("manual.invalid_timestamp", "id", id));
                continue;
            }
            String translation = line.substring(separator + 1).trim();
            if (translation.isEmpty()) {
                if (errors.size() <= MAX_ERRORS) errors.add(UiText.label("manual.empty_translation", "id", id));
                continue;
            }
            translations[index] = translation;
        }
        if (!headerFound) errors.add(0, UiText.label("manual.missing_header"));
        int validCount = 0;
        for (int index = 0; index < cues.size(); index++) {
            checkCancelled();
            if (!seen[index] && errors.size() <= MAX_ERRORS)
                errors.add(UiText.label("manual.missing_id", "id", id(index)));
            if (translations[index] != null) validCount++;
        }
        if (errors.size() > MAX_ERRORS) {
            errors.subList(MAX_ERRORS, errors.size()).clear();
            errors.add(UiText.label("manual.more_errors"));
        }
        return new Validation(errors.isEmpty() ? Arrays.asList(translations) : java.util.Collections.emptyList(),
                errors, validCount);
    }

    static String range(TranscriptCue cue) {
        return timestamp(cue.startMs) + " → " + timestamp(cue.endMs);
    }

    private static String id(int index) {
        return String.format(Locale.ROOT, "[A%04d]", index + 1);
    }

    private static String timestamp(long ms) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d",
                ms / 3_600_000, ms / 60_000 % 60, ms / 1_000 % 60, ms % 1_000);
    }

    private static String header(String video, List<TranscriptCue> cues) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            ByteBuffer fields = ByteBuffer.allocate(20);
            byte[] videoBytes = video.getBytes(StandardCharsets.UTF_8);
            fields.putInt(videoBytes.length);
            digest.update(fields.array(), 0, fields.position());
            digest.update(videoBytes);
            for (TranscriptCue cue : cues) {
                checkCancelled();
                byte[] source = cue.sourceText.getBytes(StandardCharsets.UTF_8);
                fields.clear();
                fields.putLong(cue.startMs).putLong(cue.endMs).putInt(source.length);
                digest.update(fields.array());
                digest.update(source);
            }
            StringBuilder result = new StringBuilder(HEADER);
            for (byte value : digest.digest()) result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            return result.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
