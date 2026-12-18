package com.aiplayer.android;

import java.util.regex.Pattern;

final class EnglishQuestionDetector {
    static final Pattern DIRECT = Pattern.compile(
            "(?i)^(?:(?:hey|well|so|sorry|excuse me)[, ]+)?(?:(?:what|why|when|which|where|who|whose|whom|how)\\b"
            + "|(?:am|is|are|was|were|do|does|did|can|could|may|might|must|will|would|shall|should|have|has|had|[a-z]+n't)"
            + "\\s+(?:i|we|you|they|he|she|it|this|that|there|the|your)\\b|really$|seriously$)");
    static final Pattern TAG = Pattern.compile(
            "(?i)\\b(?:am|is|are|was|were|do|does|did|can|could|will|would|should|have|has|had|[a-z]+n't)\\s+(?:i|we|you|they|he|she|it|there)[?!.]*$");
    static final Pattern INDIRECT = Pattern.compile(
            "(?i)\\b(?:know|knew|wonder|wondered|asked(?: me)?|told me|sure|depends on|remember|thought|explain|understand|tell me|see|think|believe|any idea|no idea|reason|place|person|someone)\\s*$");
    private static final Pattern SUBORDINATE = Pattern.compile(
            "^(?:when|where|what|how|why|who|which|whose)\\s+(?:i|we|you|they|she|he|it|my|our|your|their|his|her|the|to)\\b");

    static boolean beginsTurn(String right) {
        return DIRECT.matcher(right).find() && !right.startsWith("well ") && !SUBORDINATE.matcher(right).find();
    }

    static boolean question(String s) {
        return DIRECT.matcher(s).find() || TAG.matcher(s).find();
    }
}
