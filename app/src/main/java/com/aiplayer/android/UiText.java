package com.aiplayer.android;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Carries a label and its arguments through existing string-only task callbacks. */
final class UiText {
    private static final String BRIEF = "[[AI_PLAYER_BRIEF]]";
    private static final Pattern LABEL = Pattern.compile(
            "\\[\\[AI_UI:([a-z0-9_.]+)((?:#[a-z][a-z0-9_]*=[A-Za-z0-9_-]*)*)]]");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private UiText() {}

    static String label(String key, String... arguments) {
        StringBuilder result = new StringBuilder("[[AI_UI:").append(key);
        for (int i = 0; i < arguments.length; i += 2) {
            result.append('#').append(arguments[i]).append('=')
                    .append(ENCODER.encodeToString(String.valueOf(arguments[i + 1]).getBytes(StandardCharsets.UTF_8)));
        }
        return result.append("]]").toString();
    }

    static String brief(String message) { return BRIEF + message; }

    static boolean isBrief(String message) { return message != null && message.startsWith(BRIEF); }

    static String withoutBrief(String message) {
        return isBrief(message) ? message.substring(BRIEF.length()) : message;
    }

    static String render(String message, Function<String, String> labels) {
        if (message == null) return null;
        String text = withoutBrief(message);
        Matcher matcher = LABEL.matcher(text);
        StringBuffer output = new StringBuffer();
        while (matcher.find()) {
            String value = labels.apply(matcher.group(1));
            for (String field : matcher.group(2).split("#")) {
                int separator = field.indexOf('=');
                if (separator < 0) continue;
                String argument;
                try {
                    argument = new String(DECODER.decode(field.substring(separator + 1)), StandardCharsets.UTF_8);
                } catch (IllegalArgumentException malformed) {
                    continue;
                }
                value = value.replace("{" + field.substring(0, separator) + "}", render(argument, labels));
            }
            matcher.appendReplacement(output, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(output);
        return output.toString();
    }
}
