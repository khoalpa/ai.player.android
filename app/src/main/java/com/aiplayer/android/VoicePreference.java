package com.aiplayer.android;

import android.speech.tts.Voice;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

enum VoicePreference {
    AUTO("common.auto"),
    MALE("voice.male"),
    FEMALE("voice.female");

    private static final Pattern SEPARATORS = Pattern.compile("[^a-z]+");
    final String label;

    VoicePreference(String label) {
        this.label = label;
    }

    static VoicePreference fromSetting(String value) {
        for (VoicePreference preference : values()) {
            if (preference.name().equals(value)) return preference;
        }
        return AUTO;
    }

    boolean matches(Voice voice) {
        if (this == AUTO) return false;
        Set<String> features = voice.getFeatures();
        if (features != null) {
            for (String feature : features) {
                if (hasLabel(feature)) return true;
            }
        }
        return hasLabel(voice.getName());
    }

    private boolean hasLabel(String value) {
        String label = name().toLowerCase(Locale.ROOT);
        for (String part : SEPARATORS.split(value.toLowerCase(Locale.ROOT))) {
            if (part.equals(label)) return true;
        }
        return false;
    }
}
