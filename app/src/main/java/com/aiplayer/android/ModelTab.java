package com.aiplayer.android;

enum ModelTab {
    DEFAULTS, RECOGNITION, TRANSLATION, IMPROVEMENT, VOICE;

    static ModelTab forDownload(String model) {
        if (model == null) return null;
        if (WhisperModel.from(model) != null || model.startsWith("vosk:")) return RECOGNITION;
        if (model.startsWith("context:")) return IMPROVEMENT;
        if ("m2m100".equals(model) || "m2m100-1.2b".equals(model)) return TRANSLATION;
        return null;
    }
}
