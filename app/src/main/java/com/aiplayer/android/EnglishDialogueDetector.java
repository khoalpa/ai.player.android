package com.aiplayer.android;

import java.util.regex.Pattern;

final class EnglishDialogueDetector {
    static final Pattern START = Pattern.compile(
            "^(?:oh yeah|yeah that's|sometimes you|hmm+|welcome back|it's (?:great|good) to|let me ask you|"
            + "[a-z]+,? you sound|what's on your mind|what do you think|have you ever|by the way|speaking of|anyway|however|meanwhile)\\b");
    static final Pattern RESPONSE = Pattern.compile("^(?:yes|yeah|no|nope|not really|sure|absolutely|exactly|that's right|of course|no way|seriously|sorry|i'm fine|thanks|thank you|hold on|wait|just a second)\\b");
    static final Pattern LEAD = Pattern.compile("(?i)^(well|hey|actually|anyway|by the way|i mean|you know|yes|yeah|sure|no|nope|um|uh|hmm)\\s+");
    static final Pattern FRAGMENT = Pattern.compile("(?i)^(?:why|what time|what about you|how about you|really|seriously|where|when)$");
}
