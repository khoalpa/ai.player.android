package com.aiplayer.android;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Main-thread scheduling for automatic captions near the playhead. */
final class PlaybackCaptionBuffer {
    static final long AHEAD_MS = 20_000;
    private static final long WINDOW_MS = 5_000;
    private static final long CONTEXT_MS = 2_000;
    private static final long RETRY_MS = 10_000;

    private final VideoSession session;
    private final OriginalAudioCaptionGenerator generator;
    private final OfflineModels models;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Long> recognized = new HashSet<>();
    private Recognition activeRecognition;
    private TranslationClient activeTranslation;
    private long nextPoll;
    private long recognitionRetry;
    private long translationRetry;
    private String source;
    private String target;
    private int audioTrack = -1;
    private String recognitionIssue;
    private long recognitionIssueWindow;
    private String translationIssue;
    private List<TranscriptCue> translating = List.of();
    private List<TranscriptCue> failedTranslations = List.of();

    PlaybackCaptionBuffer(VideoSession session, OriginalAudioCaptionGenerator generator,
                          OfflineModels models) {
        this.session = session;
        this.generator = generator;
        this.models = models;
    }

    String recognitionIssueAt(long position) {
        return recognitionIssueWindow == windowStart(position) ? recognitionIssue : null;
    }

    String translationIssueFor(TranscriptCue cue) {
        return failedTranslations.contains(cue) ? translationIssue : null;
    }

    boolean recognizesAt(long position) {
        return activeRecognition != null && activeRecognition.start == windowStart(position);
    }

    boolean recognizedAt(long position) {
        return hasCompleteTranscript() || recognized.contains(windowStart(position));
    }

    private boolean hasCompleteTranscript() {
        return session.transcriptOrigin() != null && !session.cues.isEmpty() && !session.hasTranscriptPreview();
    }

    long recognizedThrough(long position, long end) {
        if (hasCompleteTranscript()
                || (session.audioTracksScanned && !session.audioTrackScanFailed && session.tracks.isEmpty())) return end;
        for (long start = windowStart(position); start < end; start += WINDOW_MS) {
            long next = Math.min(start + WINDOW_MS, end);
            if (!recognized.contains(start) && !covered(Math.max(position, start), next)) {
                return Math.max(position, start);
            }
        }
        return end;
    }

    void rememberCompleteTranscript() {
        if (session.transcriptOrigin() == null && !session.cues.isEmpty() && recognitionModel != null) {
            session.markBufferedTranscriptComplete(recognitionModel);
        }
    }

    boolean translates(TranscriptCue cue) { return translating.contains(cue); }

    void retry() {
        recognitionRetry = 0;
        translationRetry = 0;
        recognitionIssue = null;
        translationIssue = null;
        failedTranslations = List.of();
        nextPoll = 0;
    }

    private static long windowStart(long position) { return position / WINDOW_MS * WINDOW_MS; }

    void prioritize() {
        if (activeRecognition != null) activeRecognition.cancelled = true;
        activeRecognition = null;
        stopTranslation();
        nextPoll = 0;
    }

    void releaseIdleRecognition() {
        if (!voskInUse || activeRecognition != null || session.busy) return;
        voskInUse = false;
        generator.releaseCachedModel(() -> {});
    }

    void modelChanged(ModelPreferences.Task task) {
        if (task == ModelPreferences.Task.SPEECH) {
            if (activeRecognition != null) activeRecognition.cancelled = true;
            activeRecognition = null;
            recognitionRetry = 0;
            recognitionIssue = null;
            releaseIdleRecognition();
        } else if (task == ModelPreferences.Task.CAPTIONS) {
            stopTranslation();
            translationRetry = 0;
            translationIssue = null;
            failedTranslations = List.of();
        }
        nextPoll = 0;
    }

    private void stopTranslation() {
        TranslationClient previous = activeTranslation;
        activeTranslation = null;
        translating = List.of();
        if (previous != null) previous.close();
    }

    private String recognitionModel;
    private boolean voskInUse;

    void clear() {
        recognitionModel = null;
        prioritize();
        recognized.clear();
        retry();
    }

    void update(long position, long duration, long aheadMs, int audioTrack, String configuredSource, String configuredTarget,
                boolean needsSource, boolean needsTranslation) {
        if (session.busy || session.hasTranscriptPreview() || session.transcriptReview != null
                || session.videoUri() == null || position < 0 || position >= duration
                || (!needsSource && !needsTranslation)) {
            prioritize();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now < nextPoll) return;
        nextPoll = now + 250;
        String language = session.sourceLanguage == null ? configuredSource : session.sourceLanguage;
        if ("auto".equals(language)) language = null;
        if (this.audioTrack != audioTrack || !java.util.Objects.equals(source, language)) clear();
        this.audioTrack = audioTrack;
        source = language;
        String requestedTarget = session.targetLanguage == null ? configuredTarget : session.targetLanguage;
        if (!java.util.Objects.equals(target, requestedTarget)) {
            stopTranslation();
            translationRetry = 0;
            translationIssue = null;
            failedTranslations = List.of();
        }
        target = requestedTarget;
        long horizon = Math.min(duration, position + aheadMs);
        if (needsTranslation && activeTranslation == null && now >= translationRetry
                && !OfflineModels.pending(models.translation)) {
            translate(position, horizon, target);
        } else if (!needsTranslation) {
            stopTranslation();
        }
        if (!hasCompleteTranscript() && activeRecognition == null && now >= recognitionRetry && audioTrack >= 0
                && !OfflineModels.pending(models.recognition)) {
            for (long start = windowStart(position); start < horizon; start += WINDOW_MS) {
                long end = Math.min(start + WINDOW_MS, duration);
                if (!recognized.contains(start) && !covered(Math.max(position, start), Math.min(end, horizon))) {
                    recognize(start, end, duration);
                    break;
                }
            }
        }
    }

    private boolean covered(long start, long end) {
        for (int i = session.timeline.firstEndingAfter(start); i < session.cues.size(); i++) {
            TranscriptCue cue = session.cues.get(i);
            if (cue.endMs <= start) continue;
            if (cue.startMs > start) return false;
            start = cue.endMs;
            if (start >= end) return true;
        }
        return false;
    }

    private void recognize(long start, long end, long duration) {
        List<String> installed = source == null ? List.of() : models.vosk.availableModelKeys(source);
        String selected = models.defaults.playbackSpeech(source, installed);
        if (selected == null) {
            recognitionRetry = SystemClock.elapsedRealtime() + RETRY_MS;
            recognitionIssueWindow = start;
            recognitionIssue = source == null ? "player.buffer_source_required" : "player.buffer_asr_missing";
            return;
        }
        if (recognitionIssueWindow == start) recognitionIssue = null;
        if (voskInUse && MlKitSpeech.isKey(selected)) generator.releaseCachedModel(() -> {});
        voskInUse = !MlKitSpeech.isKey(selected);
        Recognition request = new Recognition(start, end, source, selected, duration);
        activeRecognition = request;
        generator.generate(session.videoUri(), audioTrack, selected,
                Math.max(0, start - CONTEXT_MS), Math.min(duration, end + CONTEXT_MS), request);
    }

    private final class Recognition implements OriginalAudioCaptionGenerator.Callback {
        private final long start;
        private final long end;
        private final String language;
        private String modelKey;
        private final long duration;
        private volatile boolean cancelled;

        Recognition(long start, long end, String language, String modelKey, long duration) {
            this.duration = duration;
            this.start = start;
            this.end = end;
            this.language = language;
            this.modelKey = modelKey;
        }

        @Override public boolean isCancelled() { return cancelled; }
        @Override public void onStatus(String message) {}

        @Override public void onCues(List<TranscriptCue> cues) {
            main.post(() -> merge(cues));
        }

        @Override public void onFinished(List<TranscriptCue> cues, String message) {
            main.post(() -> {
                if (activeRecognition != this) return;
                merge(cues);
                if (activeRecognition != this) return;
                recognitionModel = modelKey;
                recognized.add(start);
                activeRecognition = null;
            });
        }

        @Override public void onFailed(String message) {
            main.post(() -> {
                if (activeRecognition != this) return;
                String backup = models.defaults.speechBackup(modelKey, language, models);
                if (backup != null) {
                    voskInUse = true;
                    modelKey = backup;
                    generator.generate(session.videoUri(), audioTrack, backup,
                            Math.max(0, start - CONTEXT_MS), Math.min(duration, end + CONTEXT_MS), this);
                    return;
                }
                activeRecognition = null;
                recognitionRetry = SystemClock.elapsedRealtime() + RETRY_MS;
                recognitionIssueWindow = start;
                recognitionIssue = "player.buffer_asr_failed";
            });
        }

        private void merge(List<TranscriptCue> cues) {
            if (activeRecognition != this || session.busy
                    || (session.sourceLanguage != null && !language.equals(session.sourceLanguage))) return;
            boolean added = false;
            for (TranscriptCue cue : cues) {
                if (cue.endMs <= start || cue.startMs >= end) continue;
                if (session.cues.stream().anyMatch(old ->
                        old.startMs < cue.endMs && cue.startMs < old.endMs)) continue;
                session.cues.add(cue);
                added = true;
            }
            if (added) {
                session.sourceLanguage = language;
                session.bufferedCuesChanged(true);
            }
        }
    }

    private void translate(long position, long horizon, String language) {
        if (language == null) return;
        List<TranscriptCue> original = new ArrayList<>();
        List<TranscriptCue> input = new ArrayList<>();
        for (int i = session.timeline.firstEndingAfter(position); i < session.cues.size(); i++) {
            TranscriptCue cue = session.cues.get(i);
            if (cue.startMs >= horizon) break;
            if (cue.endMs <= position || cue.hasTranslation() || TextChecks.isBlank(cue.sourceText)) continue;
            original.add(cue);
            input.add(cue.copy());
        }
        if (input.isEmpty()) return;

        AppSettings config = new AppSettings();
        config.sourceLanguage = source;
        config.targetLanguage = language;
        TranslationClient client = offlineTranslator(models, source, language);
        activeTranslation = client;
        translating = original;
        failedTranslations = List.of();
        translationIssue = null;
        client.translateCues(config, input, input, new TranslationClient.Callback() {
            @Override public void onTranslated(int index, String text) {
                if (activeTranslation != client || session.busy || text == null || TextChecks.isBlank(text)
                        || (session.targetLanguage != null && !language.equals(session.targetLanguage))) return;
                if (index < 0 || index >= original.size()) return;
                TranscriptCue cue = original.get(index);
                if (!session.cues.contains(cue) || cue.hasTranslation()
                        || !cue.sourceText.equals(input.get(index).sourceText)) return;
                cue.setTranslation(text, TranscriptCue.TranslationOrigin.AUTOMATIC);
                session.targetLanguage = language;
                session.bufferedCuesChanged(false);
            }

            @Override public void onModelUnavailable() {
                if (activeTranslation == client) {
                    failedTranslations = original;
                    translationIssue = "player.buffer_translation_missing";
                }
            }

            @Override public void onFinished(int count, String message) {
                if (activeTranslation != client) return;
                stopTranslation();
                if (original.stream().anyMatch(cue -> session.cues.contains(cue) && !cue.hasTranslation())) {
                    translationRetry = SystemClock.elapsedRealtime() + RETRY_MS;
                    failedTranslations = original;
                    if (translationIssue == null) translationIssue = "player.buffer_translation_failed";
                }
            }
        });
    }

    static TranslationClient offlineTranslator(OfflineModels models, String source, String language) {
        TranslationClient client = new TranslationClient(null);
        client.useInstalledMlKit();
        M2mModelStore model = playbackM2mModel(models, source, language);
        if (model != null) client.useM2m(model);
        return client;
    }

    static M2mModelStore playbackM2mModel(OfflineModels models, String source, String language) {
        return models.defaults.translation(ModelPreferences.Task.CAPTIONS, models, source, language);
    }
}
