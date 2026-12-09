package com.aiplayer.android;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

final class CueSpeech {
    private final TextToSpeech engine;
    private final MainActivity activity;
    private final Consumer<String> status;
    private final Runnable playbackChanged;
    private boolean ready;
    private boolean initializing = true;
    private boolean closed;
    private TranscriptCue lastCue;
    private String lastText;
    private String lastLanguage;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String activeUtterance;
    private Runnable utteranceCompleted;
    private boolean speaking;
    private long utteranceSequence;
    private String synthesisId;
    private Consumer<Boolean> synthesisFinished;

    CueSpeech(MainActivity context, Consumer<String> status) {
        this(context, status, () -> {});
    }

    CueSpeech(MainActivity context, Consumer<String> status, Runnable playbackChanged) {
        this(context, status, playbackChanged, () -> {});
    }

    CueSpeech(MainActivity context, Consumer<String> status, Runnable playbackChanged, Runnable initialized) {
        activity = context;
        this.status = status;
        this.playbackChanged = playbackChanged;
        engine = new TextToSpeech(context, result -> main.post(() -> {
            if (closed) return;
            ready = result == TextToSpeech.SUCCESS;
            initializing = false;
            initialized.run();
        }));
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String id) {
                main.post(() -> {
                    if (id.equals(activeUtterance)) setSpeaking(true);
                });
            }

            @Override
            public void onDone(String id) {
                finish(id, false);
            }

            @Deprecated
            @Override
            public void onError(String id) {
                finish(id, true);
            }

            @Override
            public void onError(String id, int errorCode) {
                finish(id, true);
            }

            @Override
            public void onStop(String id, boolean interrupted) {
                main.post(() -> {
                    if (id.equals(activeUtterance)) finish(id, utteranceCompleted != null);
                });
            }
        });
    }

    private void finish(String id, boolean failed) {
        main.post(() -> {
            if (id.equals(synthesisId)) {
                Consumer<Boolean> finished = synthesisFinished;
                synthesisId = null;
                synthesisFinished = null;
                finished.accept(!failed);
                return;
            }
            if (!id.equals(activeUtterance)) return;
            Runnable completed = utteranceCompleted;
            utteranceCompleted = null;
            activeUtterance = null;
            setSpeaking(false);
            if (failed) status.accept(activity.ui("voice.read_failed"));
            else if (completed != null) completed.run();
        });
    }

    boolean synthesizeOffline(String text, String language, String voiceName, java.io.File file,
                              Consumer<Boolean> finished) {
        if (!supports(language) || synthesisId != null) return false;
        Voice selected = offlineVoice(language, voiceName);
        if (selected == null || engine.setVoice(selected) != TextToSpeech.SUCCESS) return false;
        String id = "buffer-" + ++utteranceSequence;
        if (engine.synthesizeToFile(text, new Bundle(), file, id) == TextToSpeech.ERROR) return false;
        synthesisId = id;
        synthesisFinished = finished;
        return true;
    }

    boolean supportsOffline(String language) {
        return supports(language) && offlineVoice(language, "") != null;
    }

    boolean isInitializing() { return initializing; }

    private Voice offlineVoice(String language, String voiceName) {
        Voice selected = null;
        for (Voice voice : voices(language)) {
            if (voice.isNetworkConnectionRequired()) continue;
            if (selected == null) selected = voice;
            if (voice.getName().equals(voiceName)) {
                selected = voice;
                break;
            }
        }
        return selected;
    }

    void cancelSynthesis() {
        if (synthesisId == null) return;
        synthesisId = null;
        synthesisFinished = null;
        engine.stop();
    }

    boolean isSpeaking() {
        return speaking;
    }

    boolean hasActiveUtterance() {
        return activeUtterance != null;
    }

    private void setSpeaking(boolean speaking) {
        if (this.speaking == speaking) return;
        this.speaking = speaking;
        playbackChanged.run();
    }

    boolean supports(String language) {
        return ready && language != null && !"auto".equals(language)
                && engine.isLanguageAvailable(Locale.forLanguageTag(language)) >= 0;
    }

    void update(TranscriptCue cue, String text, String language, float volume, String voiceName) {
        update(cue, text, language, volume, voiceName, false);
    }

    boolean updateOffline(TranscriptCue cue, String text, String language, float volume, String voiceName) {
        return update(cue, text, language, volume, voiceName, true);
    }

    private boolean update(TranscriptCue cue, String text, String language, float volume,
                           String voiceName, boolean offline) {
        if (activeUtterance != null && (cue != lastCue || !lastText.equals(text)
                || !lastLanguage.equals(language))) {
            stop();
        }
        if (cue == null || text == null || text.isEmpty() || language == null || "auto".equals(language)) {
            return true;
        }
        if (!ready) return false;
        if (activeUtterance != null || (cue == lastCue && text.equals(lastText)
                && language.equals(lastLanguage))) return true;
        lastCue = cue;
        lastText = text;
        lastLanguage = language;
        if (offline) {
            Voice voice = offlineVoice(language, voiceName);
            if (voice == null || engine.setVoice(voice) != TextToSpeech.SUCCESS) return false;
        } else if (!selectVoice(language, voiceName)) {
            return false;
        }
        speak(text, volume);
        return true;
    }

    void preview(String text, String language, float volume, String voiceName) {
        preview(text, language, volume, voiceName, null);
    }

    void preview(String text, String language, float volume, String voiceName, Runnable completed) {
        stop();
        if (initializing) {
            status.accept(activity.ui("voice.initializing"));
        } else if (!supports(language) || !selectVoice(language, voiceName)) {
            status.accept(activity.ui("voice.unavailable"));
        } else {
            utteranceCompleted = completed;
            speak(text, volume);
        }
    }

    List<Voice> voices(String language) {
        List<Voice> voices = new ArrayList<>();
        if (!ready || language == null) return voices;
        Set<Voice> available = engine.getVoices();
        if (available == null) return voices;
        String code = Locale.forLanguageTag(language).getLanguage();
        for (Voice voice : available) {
            if (code.equals(voice.getLocale().getLanguage())
                    && (voice.getFeatures() == null
                    || !voice.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))) {
                voices.add(voice);
            }
        }
        voices.sort(Comparator.comparing(Voice::isNetworkConnectionRequired).thenComparing(Voice::getName));
        return voices;
    }

    Voice configuredVoice(String language, String name) {
        if (!ready) return null;
        if (!name.isEmpty()) {
            for (Voice voice : voices(language)) {
                if (name.equals(voice.getName())) return voice;
            }
        }
        Voice voice = engine.getDefaultVoice();
        return voice != null && voice.getLocale().getLanguage().equals(language) ? voice : null;
    }

    String voiceDataStatus(String language) {
        if (initializing) return activity.ui("models.checking");
        if (!ready) return activity.ui("voice.unknown");
        List<Voice> available = voices(language);
        for (Voice voice : available) {
            if (!voice.isNetworkConnectionRequired()) return activity.ui("voice.offline");
        }
        int availability = engine.isLanguageAvailable(Locale.forLanguageTag(language));
        if (availability == TextToSpeech.LANG_MISSING_DATA) return activity.ui("voice.missing_data");
        if (!available.isEmpty()) return activity.ui("voice.network");
        if (availability == TextToSpeech.LANG_NOT_SUPPORTED) return activity.ui("voice.unsupported");
        return activity.ui("voice.unknown");
    }

    private boolean selectVoice(String language, String voiceName) {
        Locale locale = Locale.forLanguageTag(language);
        if (!ready || engine.setLanguage(locale) < 0) return false;
        if (voiceName == null || voiceName.isEmpty()) return true;
        for (Voice voice : voices(language)) {
            if (voiceName.equals(voice.getName())) {
                return engine.setVoice(voice) == TextToSpeech.SUCCESS || engine.setLanguage(locale) >= 0;
            }
        }
        return true;
    }

    private void speak(String text, float volume) {
        Bundle parameters = new Bundle();
        parameters.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume);
        activeUtterance = "cue-" + ++utteranceSequence;
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, parameters, activeUtterance)
                == TextToSpeech.ERROR) {
            activeUtterance = null;
            utteranceCompleted = null;
            status.accept(activity.ui("voice.read_failed"));
        }
    }

    void stop() {
        boolean hadUtterance = activeUtterance != null;
        activeUtterance = null;
        utteranceCompleted = null;
        if (hadUtterance) engine.stop();
        setSpeaking(false);
        lastCue = null;
    }

    void close() {
        closed = true;
        ready = false;
        stop();
        cancelSynthesis();
        engine.shutdown();
    }
}
