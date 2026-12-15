package com.aiplayer.android;

final class TelegramTranslationText {
    private TelegramTranslationText() {}

    // Prefer complete sentences near the midpoint, then words, then Unicode code points.
    static int boundary(String text, int depth) {
        int n = text.length();
        if (n < 24 || depth >= 8 || (depth >= 2 && n <= 240)) return -1;
        int mid = n / 2;
        for (int pass = 0; pass < 2; pass++) {
            for (int delta = 0; delta <= n / 4; delta++) {
                for (int i : new int[]{mid - delta, mid + delta}) {
                    char c = text.charAt(i - 1);
                    boolean match = pass == 0 ? "。！？".indexOf(c) >= 0 ||
                            (".!?".indexOf(c) >= 0 && Character.isWhitespace(text.charAt(i)))
                            : Character.isWhitespace(c);
                    if (match && !text.substring(0, i).trim().isEmpty()
                            && !text.substring(i).trim().isEmpty()) return i;
                }
            }
        }
        return Character.isLowSurrogate(text.charAt(mid)) ? mid - 1 : mid;
    }


    // Batch only two complete sentences separated by a single line break.
    private static final java.util.regex.Pattern SENTENCE = java.util.regex.Pattern.compile(
            "[^.!?\u3002\uff01\uff1f\\r\\n]+[.!?\u3002\uff01\uff1f]");

    static boolean pair(String first, String gap, String second) {
        return first.length() + second.length() < 160 && gap.matches("\\R")
                && SENTENCE.matcher(first).matches() && SENTENCE.matcher(second).matches();
    }

    static String restorePair(String output, String gap) {
        java.util.regex.Matcher m = SENTENCE.matcher(output.trim());
        if (!m.lookingAt()) return null;
        String first = m.group();
        String second = output.trim().substring(m.end()).trim();
        if (!SENTENCE.matcher(second).matches() || first.codePoints().noneMatch(Character::isLetter)
                || second.codePoints().noneMatch(Character::isLetter)) return null;
        return first + gap + second;
    }

    static boolean memoryError(Throwable error) {
        for (Throwable e = error; e != null; e = e.getCause()) {
            String message = String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT);
            if (e instanceof OutOfMemoryError || message.contains("out of memory")
                    || message.contains("failed to allocate") || message.contains("bad_alloc")) return true;
        }
        return false;
    }
}
