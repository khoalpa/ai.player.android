package com.aiplayer.android;

import java.util.regex.Pattern;

final class EnglishAbbreviations {
    private static final Pattern TITLE = Pattern.compile("(?i)(?:mr|mrs|ms|dr|prof|rev|sr|jr|gen|capt|st|vs|e\\.g|i\\.e|[a-z])\\.");
    private static final Pattern OPTIONAL = Pattern.compile("(?i)(?:etc|inc|corp|co|ltd|ave|rd|ph\\.d|m\\.d|b\\.sc|(?:[a-z]\\.)+[a-z])\\.");
    private static final Pattern START = Pattern.compile("(?i)^(?:i|he|she|it|we|they|you|there|this|that|then|next|but|however|the|what|why|how|when|where|do|can|is|are)\\b");
    static boolean joins(String token, String next) {
        if (!token.endsWith(".")) return false;
        return TITLE.matcher(token).matches()
                || OPTIONAL.matcher(token).matches() && !START.matcher(next).find();
    }
}
