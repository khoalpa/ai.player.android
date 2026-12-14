package com.aiplayer.android;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

final class VideoSession {
    private static final int MAX_SUBTITLE_BYTES = 4 * 1024 * 1024;
    static final class AudioTrack {
        final int index;
        final String label;
        final String mime;
        final String language;

        AudioTrack(int index, String label, String mime, String language) {
            this.index = index;
            this.label = label;
            this.mime = mime;
            this.language = language;
        }
    }

    private final Context context;
    private final Consumer<String> changed;
    final OriginalAudioCaptionGenerator generator;
    private final OfflineModels models;
    private final TranscriptCache cache;
    final PlaybackCaptionBuffer captionBuffer;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService files = Executors.newSingleThreadExecutor();
    private TranslationClient translator;
    private TranslationClient draftTranslator;
    private volatile int revision;
    private Uri video;
    private String videoIdentity;
    String videoName = "Video";
    private Future<?> pendingFile;
    private ReadCancellation fileCancellation;
    private int videoRevision;
    private long transcriptVersion;
    private boolean transcriptPreview;
    VideoTaskCheckpoint taskCheckpoint;
    TranscriptReview transcriptReview;

    static final class TranscriptReview {
        final List<TranscriptCue> generated;
        final List<TranscriptCue> conflicts;
        final String language;
        final String origin;
        final boolean sameLanguage;

        TranscriptReview(List<TranscriptCue> generated, List<TranscriptCue> conflicts,
                         String language, String origin, boolean sameLanguage) {
            this.generated = generated;
            this.conflicts = conflicts;
            this.language = language;
            this.origin = origin;
            this.sameLanguage = sameLanguage;
        }
    }
    private long recentSummaryVersion = -1;
    private RecentVideoStatus.Summary recentSummary;
    private String failedTarget;
    private boolean contextualTranslation;
    private String translationGlossary = "";
    boolean translationModelUnavailable;
    enum Task {
        TRANSCRIPT(UiText.label("task.creating_transcript")),
        TRANSLATION(UiText.label("task.translating"));

        final String runningLabel;

        Task(String runningLabel) {
            this.runningLabel = runningLabel;
        }
    }

    Task runningTask;
    Task finishedTask;
    Task unsuccessfulTask;
    private Task failedTask;
    String translationInterruption = UiText.label("task.translation_interrupted");
    private String translationTaskTarget;

    String runningTranslationTarget() {
        return runningTask == Task.TRANSLATION ? translationTaskTarget : null;
    }

    final java.util.Map<String, String> voices = new java.util.HashMap<>();
    final List<AudioTrack> tracks = new ArrayList<>();
    boolean audioTracksScanned;
    boolean audioTrackScanFailed;
    final List<TranscriptCue> cues = new ArrayList<>();
    final CueTimeline timeline = new CueTimeline(cues);
    static final String IMPORTED_SUBTITLES = "imported";
    private String transcriptOrigin;
    String sourceLanguage;
    String targetLanguage;
    boolean busy;
    int progressTotal;
    String contextStep;
    final ModelTaskTiming taskTiming = new ModelTaskTiming();
    private final ModelTaskEstimate taskEstimate = new ModelTaskEstimate();
    private String finishedTranslationDiagnostics = "";
    String analysisOutcome = "";
    int analysisSavedTranslations;
    int analysisTranslationTotal;
    private String finishedQwenResponse;
    private String taskError = "";
    private ContextTranslationDraft contextDraft;
    private ContextTranslationDraft contextToResume;
    private java.util.function.BooleanSupplier contextUndo;

    private String activeModel;
    private long modelStartedAt;
    private long recognizedAudioMs;
    private long recognitionDurationMs;
    private TaskProgress draftProgress;

    String liveModelResponse() {
        String stage = taskTiming.activeStage();
        if (stage == null && translationProgress != null) stage = translationProgress.stage;
        StringBuilder output = new StringBuilder();
        if (runningTask != null && activeModel != null && stage != null) {
            output.append(activeModel).append(" · ").append(ModelTaskTiming.stageLabel(stage)).append(" · ")
                    .append(elapsed(SystemClock.elapsedRealtime() - modelStartedAt));
            if (runningTask == Task.TRANSCRIPT && recognizedAudioMs > 0) {
                output.append('\n').append(UiText.label("task.audio_processed"))
                        .append(" · ").append(elapsed(recognizedAudioMs));
                if (recognitionDurationMs > 0) {
                    output.append(" / ").append(elapsed(recognitionDurationMs));
                }
            } else if (translationProgress != null && translationProgress.total > 0) {
                String key = translationProgress.unit.isEmpty() ? "task.groups_processed" : "task.sentences_processed";
                output.append('\n').append(UiText.label(key, "progress",
                        translationProgress.completed + "/" + translationProgress.total));
            }
        }
        if (runningTask != null && draftProgress != null) {
            if (output.length() > 0) output.append("\n\n");
            output.append("ML Kit · ").append(draftProgress.label()).append(" · ")
                    .append(elapsed(taskTiming.draftDuration()));
        }
        if (activeModel != null && translator != null && output.length() > 0) {
            String response = translator.liveQwenResponse();
            if (response != null) output.append("\n\n").append(activeModel).append(" · ").append(response);
        }
        return output.length() > 0 ? output.toString() : null;
    }

    String finishedModelResponse() {
        return finishedQwenResponse;
    }

    private void startModel(String model) {
        activeModel = model;
        modelStartedAt = SystemClock.elapsedRealtime();
    }

    private static String elapsed(long durationMs) {
        return android.text.format.DateUtils.formatElapsedTime(durationMs / 1_000);
    }

    String taskDiagnostics(boolean running) {
        return taskTiming.metadata(running) + translationDiagnostics(running) + taskError;
    }

    private String translationDiagnostics(boolean running) {
        if (translator == null) return finishedTranslationDiagnostics;
        String processor = translator.processorLabel();
        StringBuilder details = new StringBuilder();
        if (!processor.isEmpty()) details.append('\n').append(UiText.label("task.backend_actual")).append(" · ").append(processor);
        if (translationProgress != null) {
            details.append("\n").append(translationProgress.label());
            if (translationProgress.total > 0 && translationProgress.unit.isEmpty()) {
                details.append('\n').append(UiText.label("task.groups_tried")).append(" · ").append(translationProgress.completed)
                        .append("/").append(translationProgress.total)
                        .append('\n').append(UiText.label("task.groups_complete")).append(" · ").append(translator.completeAnalysisGroups())
                        .append("/").append(translationProgress.total);
            }
        }
        ContextTranslationClient.AnalysisGroup group = translator.analysisGroup();
        if (running && group != null) {
            long seconds = (SystemClock.elapsedRealtime() - group.startedAt()) / 1_000;
            details.append('\n').append(UiText.label("task.group_current")).append(" · ")
                    .append(group.number()).append("/").append(group.total())
                    .append(group.partLabel())
                    .append(" · ").append(android.text.format.DateUtils.formatElapsedTime(seconds));
            details.append(" · ").append(group.phase());
            if (group.retrying()) details.append(" · ").append(UiText.label("task.group_retry_hint"));
        }
        String history = translator.analysisHistory();
        if (!history.isEmpty()) details.append("\n\n").append(UiText.label("task.group_history")).append('\n').append(history);
        return details.toString();
    }

    String runningAnalysisSummary(String totalElapsed, InterfaceLanguages languages) {
        if (runningTask != Task.TRANSLATION || translator == null) return null;
        ContextTranslationClient.AnalysisGroup group = translator.analysisGroup();
        if (group == null) return null;
        String groupElapsed = android.text.format.DateUtils.formatElapsedTime(
                (SystemClock.elapsedRealtime() - group.startedAt()) / 1_000);
        String action = languages.text(group.retrying() ? "task.retry_group" : "task.analyzing_group");
        return action + " " + group.number() + "/" + group.total() + group.partLabel() + " · " + groupElapsed
                + "\n" + languages.text("task.total_elapsed").replace("{time}", totalElapsed)
                + " · " + translator.processorLabel();
    }

    String remainingTaskTime() {
        if (translator != null && translator.usesContext()
                && !taskEstimate.usesProcessor(translator.processorLabel())) return null;
        return taskEstimate.label();
    }

    int taskDetailCompleted() {
        if (draftProgress != null && draftProgress.total > 0) return draftProgress.completed;
        if (translationProgress != null && translationProgress.total > 0) return translationProgress.completed;
        return progressCompleted;
    }

    int taskDetailTotal() {
        if (draftProgress != null && draftProgress.total > 0) return draftProgress.total;
        if (translationProgress != null && translationProgress.total > 0) return translationProgress.total;
        return progressTotal;
    }

    String taskPipelineSummary(boolean running) {
        if (runningTask != Task.TRANSLATION) {
            String stage = taskTiming.activeStage();
            return (running ? "● " : "✓ ")
                    + (stage == null ? UiText.label("timing.transcript") : ModelTaskTiming.stageLabel(stage));
        }
        StringBuilder text = new StringBuilder(UiText.label("timing.sentence_translation")).append('\n');
        if (draftProgress != null) {
            text.append("● ").append(draftProgress.label());
        } else if (analysisTranslationTotal > 0) {
            text.append("✓ ").append(UiText.label("task.saved_sentences",
                    "completed", Integer.toString(analysisSavedTranslations), "total", Integer.toString(analysisTranslationTotal)));
        } else {
            text.append(running ? "● " : "✓ ").append(UiText.label(running ? "task.processing" : "task.ended"));
        }
        if (isContextTranslationRunning()) {
            text.append("\n\n").append(UiText.label("timing.context_review")).append('\n');
            ContextTranslationClient.AnalysisGroup group = translator.analysisGroup();
            if (!analysisOutcome.isEmpty()) {
                text.append("! ").append(analysisOutcome);
            } else if (group != null) {
                text.append("● ").append(UiText.label("task.checking_group", "progress", group.number() + "/" + group.total()));
            } else if (draftProgress != null) {
                text.append("○ ").append(UiText.label("task.waiting_sentence_translation"));
            } else {
                text.append("● ").append(UiText.label("task.checking_context_sentences"));
            }
        }
        text.append("\n\n").append(UiText.label("task.save_results"))
                .append("\n○ ").append(UiText.label("task.incomplete"));
        return text.toString();
    }
    private String timedTranslationTarget;
    int progressCompleted;
    static final class TaskProgress {
        private final String stage;
        final int completed;
        final int total;
        private final String unit;

        TaskProgress(String stage, int completed, int total, String unit) {
            this.stage = stage;
            this.completed = completed;
            this.total = total;
            this.unit = unit;
        }

        String label() {
            return total > 0 && unit != null && !unit.isEmpty()
                    ? stage + " · " + UiText.label("task.sentences_progress", "progress", completed + "/" + total) : stage;
        }
    }

    TaskProgress translationProgress;
    TranscriptCue activeTranslationCue;
    private QwenRun lastQwenRun;

    static final class QwenRun {
        final String processor;
        final long elapsedMs;
        final int cues;

        QwenRun(String processor, long elapsedMs, int cues) {
            this.processor = processor;
            this.elapsedMs = elapsedMs;
            this.cues = cues;
        }
    }

    QwenRun lastQwenRun() {
        return lastQwenRun;
    }

    private void recordQwenRun(long startedAt, int count) {
        String processor = translator.processorLabel();
        if (!processor.isEmpty() && count > 0) {
            lastQwenRun = new QwenRun(processor, SystemClock.elapsedRealtime() - startedAt, count);
        }
    }

    VideoSession(Context context, Consumer<String> changed, OfflineModels models) {
        this.context = context.getApplicationContext();
        this.changed = changed;
        this.models = models;
        generator = new OriginalAudioCaptionGenerator(context, models.vosk);
        captionBuffer = new PlaybackCaptionBuffer(this, generator, models);
        cache = new TranscriptCache(context);
    }

    long transcriptCacheBytes(boolean clear) {
        return cache.cacheBytes(clear);
    }

    void removeCachedTranscript(String identity, String source, Runnable completed) {
        files.execute(() -> {
            cache.removeFor(identity, source);
            main.post(completed);
        });
    }

    void open(Uri uri, String language, PlaybackSessionStore.Snapshot restored) {
        taskTiming.clear();
        timedTranslationTarget = null;
        voices.clear();
        failedTarget = null;
        translationModelUnavailable = false;
        cancel();
        failedTask = null;
        translationInterruption = UiText.label("task.translation_interrupted");
        translationTaskTarget = null;
        video = uri;
        videoIdentity = restored == null ? null : restored.identity;
        contextDraft = null;
        contextUndo = null;
        improvementUndo.clear();
        improvementUndoVersion = -1;
        videoName = restored == null ? "Video" : restored.name;
        transcriptVersion++;
        tracks.clear();
        audioTracksScanned = false;
        audioTrackScanFailed = false;
        cues.clear();
        transcriptOrigin = null;
        sourceLanguage = null;
        targetLanguage = null;
        contextualTranslation = false;
        translationGlossary = "";
        int request = revision;
        int opened = ++videoRevision;
        if (restored != null) {
            cues.addAll(restored.cues);
            transcriptOrigin = restored.transcriptOrigin;
            sourceLanguage = restored.source;
            targetLanguage = restored.target;
            failedTask = restored.failedTask;
            failedTarget = restored.failedTarget;
            contextualTranslation = restored.contextualTranslation;
            translationGlossary = restored.translationGlossary;
        }
        timeline.rebuild();
        boolean loadCache = cues.isEmpty() && (restored == null || !restored.suppressCache);
        String identity = videoIdentity;
        pendingFile = files.submit(() -> scanTracks(uri, opened, request, language, loadCache, identity));
        changed.accept(UiText.label("task.check_audio"));
    }

    private void scanTracks(Uri uri, int opened, int request, String language, boolean loadCache, String identity) {
        List<AudioTrack> result = new ArrayList<>();
        boolean failed = false;
        MediaExtractor extractor = new MediaExtractor();
        String status;
        try {
            extractor.setDataSource(context, uri, null);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    String trackLanguage = format.getString(MediaFormat.KEY_LANGUAGE);
                    String label = UiText.label("player.numbered_audio_track", "number", Integer.toString(result.size() + 1)) + " · " + mime;
                    if (trackLanguage != null && !trackLanguage.isEmpty()) {
                        label += " · " + trackLanguage;
                    }
                    result.add(new AudioTrack(i, label, mime, trackLanguage));
                }
            }
            status = result.isEmpty() ? UiText.label("player.no_audio_track") : UiText.brief(UiText.label("player.opened"));
        } catch (Exception ex) {
            failed = true;
            status = UiText.label("player.read_audio_failed", "detail", ex.getMessage());
        } finally {
            extractor.release();
        }
        if (Thread.currentThread().isInterrupted()) return;
        TranscriptCache.Entry saved = loadCache
                ? cache.readLatest(identity, language, result, models.vosk.availableModelKeys(language)) : null;
        String message = status;
        boolean scanFailed = failed;
        main.post(() -> {
            if (opened != videoRevision || video == null) return;
            tracks.clear();
            tracks.addAll(result);
            audioTracksScanned = true;
            audioTrackScanFailed = scanFailed;
            if (request == revision && saved != null) {
                finishTranscript(request, saved.cues, language, UiText.brief(UiText.label("transcript.opened_saved")), saved.origin);
            } else {
                changed.accept(request == revision ? message : null);
            }
        });
    }

    void generate(AudioTrack track, String language, String model) {
        generate(track.index, language, model, null);
    }

    void resumeTask(VideoTaskCheckpoint saved) {
        if (saved.target == null) {
            generate(saved.audioTrack, saved.source, saved.model, saved);
            return;
        }
        M2mModelStore model = models.m2mLarge.id.equals(saved.model) ? models.m2mLarge
                : models.m2m.id.equals(saved.model) ? models.m2m : null;
        boolean checkpointed = saved.target.equals(failedTarget) && failedTask == Task.TRANSLATION;
        translate(saved.target, saved.source, null, null, saved.replace && !checkpointed,
                null, null, null, 0, model, saved.retry, checkpointed);
    }

    int backgroundProgress() {
        if (runningTask == Task.TRANSCRIPT) {
            return recognitionDurationMs > 0
                    ? (int) Math.min(100, 100.0 * recognizedAudioMs / recognitionDurationMs) : -1;
        }
        return progressTotal > 0 ? (int) (100L * progressCompleted / progressTotal) : -1;
    }

    private void generate(int track, String language, String model, VideoTaskCheckpoint saved) {
        if (!MlKitSpeech.isKey(model) && OfflineModels.pending(models.recognition)) {
            changed.accept(UiText.label("task.asr_model_busy"));
            return;
        }
        cancel();
        int request = revision;
        busy = true;
        runningTask = Task.TRANSCRIPT;
        String modelName = MlKitSpeech.isKey(model)
                ? UiText.label("models.mlkit_asr") : VoskModelStore.modelName(model);
        taskTiming.start(UiText.label("task.asr_preparing"));
        startModel(modelName);
        taskCheckpoint = saved != null ? saved : new VideoTaskCheckpoint(video, videoIdentity,
                videoName, language, null, model, track, false, false);
        recognizedAudioMs = taskCheckpoint.audioPosition();
        recognitionDurationMs = 0;
        finishedTranslationDiagnostics = "";
        analysisOutcome = "";
        analysisSavedTranslations = 0;
        analysisTranslationTotal = 0;
        finishedQwenResponse = null;
        taskError = "";
        taskTiming.identify(UiText.label("transcript.create") + " · " + modelName
                + " · CPU\n" + UiText.label("settings.language") + " · " + language);
        timedTranslationTarget = null;
        changed.accept(UiText.label("task.asr_preparing"));
        if (request != revision) return;
        Uri input = video;
        String key = TranscriptCache.keyForIdentity(videoIdentity, model);
        recognize(input, track, language, model, request, key, taskCheckpoint);
    }

    private void recognize(Uri input, int track, String language, String model, int request, String key,
                           VideoTaskCheckpoint recovery) {
        long start = recovery.audioPosition();
        List<TranscriptCue> prefix = new ArrayList<>(recovery.recognized);
        boolean mlKit = MlKitSpeech.isKey(model);
        OriginalAudioCaptionGenerator.Callback callback = new OriginalAudioCaptionGenerator.Callback() {
            @Override
            public boolean isCancelled() {
                return request != revision;
            }

            @Override
            public void onStatus(String status) {
                main.post(() -> {
                    if (!isCancelled()) changed.accept(status);
                });
            }

            @Override
            public void onModelStage(String stage) {
                main.post(() -> {
                    if (!isCancelled()) taskTiming.stage(stage);
                });
            }

            @Override
            public void onAudioProgress(long positionMs, long durationMs, long processedMs, long elapsedMs) {
                main.post(() -> {
                    if (isCancelled()) return;
                    taskTiming.progress();
                    recognizedAudioMs = positionMs;
                    recognitionDurationMs = durationMs;
                    taskEstimate.update(false, model, processedMs, durationMs - positionMs, elapsedMs);
                });
            }

            @Override
            public void onCues(List<TranscriptCue> batch) {
                main.post(() -> {
                    if (isCancelled()) return;
                    recovery.recognized.addAll(batch);
                    if (!transcriptPreview && !cues.isEmpty()) return;
                    transcriptPreview = true;
                    int first = cues.size();
                    if (first == 0) cues.addAll(prefix);
                    cues.addAll(batch);
                    timeline.extendFrom(first);
                    changed.accept(null);
                });
            }

            @Override
            public void onFinished(List<TranscriptCue> result, String status) {
                if (mlKit && result.isEmpty()) {
                    onFailed(status);
                    return;
                }
                finish(result, status, true);
            }

            @Override
            public void onFailed(String status) {
                if (!mlKit) {
                    finish(java.util.Collections.emptyList(), status, false);
                    return;
                }
                main.post(() -> {
                    if (isCancelled()) return;
                    List<String> installed = models.vosk.availableModelKeys(language);
                    if (installed.isEmpty() || OfflineModels.pending(models.recognition)) {
                        finish(java.util.Collections.emptyList(), status, false);
                        return;
                    }
                    String fallback = installed.get(0);
                    generate(track, language, fallback, null);
                    if (busy && runningTask == Task.TRANSCRIPT) {
                        changed.accept(UiText.label("models.mlkit_asr_fallback"));
                    }
                });
            }

            private void finish(List<TranscriptCue> tail, String status, boolean success) {
                main.post(() -> {
                    if (isCancelled()) return;
                    activeModel = null;
                    List<TranscriptCue> result = new ArrayList<>();
                    if (success) result.addAll(prefix);
                    result.addAll(tail);
                    if (!result.isEmpty()) finishedTask = Task.TRANSCRIPT;
                    String origin = mlKit ? "ML Kit" : VoskModelStore.modelName(model);
                    List<TranscriptCue> recognized = new ArrayList<>(result.size());
                    if (key != null) {
                        for (TranscriptCue cue : result) recognized.add(cue.copy());
                    }
                    if (finishTranscript(request, result, language, status, origin) && !recognized.isEmpty()) {
                        files.execute(() -> cache.write(key, track, recognized, origin));
                    }
                });
            }
        };
        if (mlKit) {
            MlKitSpeech.start(context, generator, input, track, language, models.downloads.wifiOnly(), callback);
        } else {
            generator.generate(input, track, model, start, Long.MAX_VALUE, callback);
        }
    }

    void load(Uri uri, String language) {
        cancel();
        int request = revision;
        busy = true;
        changed.accept(UiText.label("task.reading_subtitles"));
        if (request != revision) return;
        ReadCancellation cancellation = new ReadCancellation();
        fileCancellation = cancellation;
        pendingFile = files.submit(() -> {
            List<TranscriptCue> result = new ArrayList<>();
            String status;
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IllegalStateException(UiText.label("player.subtitle_open_failed"));
                cancellation.register(input);
                ByteArrayOutputStream content = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (request != revision) return;
                    if (count > MAX_SUBTITLE_BYTES - content.size()) {
                        main.post(() -> finishTranscript(request, new ArrayList<>(), language,
                                UiText.label("player.subtitle_file_too_large"), null));
                        return;
                    }
                    content.write(buffer, 0, count);
                }
                result = TranscriptParser.parse(new String(content.toByteArray(), StandardCharsets.UTF_8));
                status = result.isEmpty() ? UiText.label("player.invalid_subtitles")
                        : UiText.brief(UiText.label("player.imported_subtitles"));
            } catch (Exception ex) {
                status = UiText.label("player.read_subtitles_failed", "detail", ex.getMessage());
            } finally {
                cancellation.clear();
            }
            List<TranscriptCue> parsed = result;
            String message = status;
            main.post(() -> finishTranscript(request, parsed, language, message, IMPORTED_SUBTITLES));
        });
    }

    private boolean finishTranscript(int request, List<TranscriptCue> result, String language, String status, String origin) {
        if (request != revision) return false;
        boolean attempted = runningTask == Task.TRANSCRIPT;
        if (attempted) taskTiming.stage("Xử lý transcript");
        clearTranscriptPreview();
        busy = false;
        runningTask = null;
        if (attempted) {
            failedTask = result.isEmpty() ? Task.TRANSCRIPT : null;
            unsuccessfulTask = failedTask;
            if (failedTask != null) taskError = "\n" + UiText.label("task.asr_latest_error");
            failedTarget = null;
            transcriptVersion++;
        }
        if (!result.isEmpty()) {
            boolean sameLanguage = attempted && java.util.Objects.equals(language, sourceLanguage);
            List<TranscriptCue> sorted = new ArrayList<>(result);
            sorted.sort(Comparator.comparingLong(cue -> cue.startMs));
            if (sorted.stream().anyMatch(cue -> !cue.sentence)) {
                sorted = TranscriptSentences.cues(TranscriptSentences.rows(sorted, language), sorted);
            }
            List<TranscriptCue> conflicts = attempted ? transcriptConflicts(cues, sorted, sameLanguage)
                    : java.util.Collections.emptyList();
            if (!conflicts.isEmpty()) {
                taskTiming.stage(null);
                finishedTask = null;
                transcriptReview = new TranscriptReview(sorted, conflicts, language, origin, sameLanguage);
                changed.accept(UiText.label("task.review_conflicts", "count", String.valueOf(conflicts.size())));
                return false;
            }
            applyTranscript(sorted, language, origin, sameLanguage);
            if (!attempted && failedTask == Task.TRANSLATION) {
                failedTask = null;
                failedTarget = null;
            }
        }
        String message = !result.isEmpty() && attempted
                ? UiText.brief(UiText.label("transcript.created", "count", Integer.toString(cues.size()))) : status;
        if (attempted) taskTiming.stage(null);
        changed.accept(message);
        return !result.isEmpty();
    }

    static boolean retainTranscriptEdits(List<TranscriptCue> current, List<TranscriptCue> generated,
                                         boolean sameLanguage) {
        return transcriptConflicts(current, generated, sameLanguage).isEmpty();
    }

    private static List<TranscriptCue> transcriptConflicts(List<TranscriptCue> current, List<TranscriptCue> generated,
                                                            boolean sameLanguage) {
        List<TranscriptCue> conflicts = new ArrayList<>();
        int next = 0;
        for (TranscriptCue old : current) {
            boolean protectedEdit = old.sourceEdited
                    || (old.hasTranslation() && old.translationOrigin == TranscriptCue.TranslationOrigin.MANUAL);
            if (!sameLanguage) {
                if (protectedEdit) conflicts.add(old.copy());
                continue;
            }
            while (next < generated.size() && generated.get(next).endMs <= old.startMs) next++;
            boolean matched = false;
            for (int i = next; i < generated.size(); i++) {
                TranscriptCue fresh = generated.get(i);
                if (fresh.startMs >= old.endMs) break;
                if (Math.abs(fresh.startMs - old.startMs) > 500
                        || Math.abs(fresh.endMs - old.endMs) > 500
                        || !TranscriptSentences.sameText(fresh.sourceText, old.sourceText)) continue;
                if (old.sourceEdited) {
                    fresh.sourceText = old.sourceText;
                    fresh.sourceEdited = true;
                    fresh.wordStarts = null;
                }
                if (old.hasTranslation()) {
                    fresh.setTranslation(old.targetText, old.translationOrigin);
                    fresh.translationNeedsReview = old.translationNeedsReview;
                    fresh.translatedDirectly = old.translatedDirectly;
                    fresh.translationPending = old.translationPending;
                }
                matched = true;
                next = i + 1;
                break;
            }
            if (!matched && protectedEdit) conflicts.add(old.copy());
        }
        return conflicts;
    }

    void resolveTranscriptReview(TranscriptReview review, List<TranscriptCue> kept) {
        if (review != transcriptReview) return;
        transcriptReview = null;
        if (kept == null) {
            changed.accept(UiText.label("task.transcript_kept"));
            return;
        }
        List<TranscriptCue> merged = review.sameLanguage
                ? mergeReviewedTranscript(review.generated, kept) : review.generated;
        taskTiming.stage("Xử lý transcript");
        applyTranscript(merged, review.language, review.origin, review.sameLanguage);
        taskTiming.stage(null);
        finishedTask = Task.TRANSCRIPT;
        changed.accept(UiText.label("task.transcript_updated", "count", String.valueOf(cues.size())));
    }

    static List<TranscriptCue> mergeReviewedTranscript(List<TranscriptCue> generated, List<TranscriptCue> kept) {
        List<TranscriptCue> merged = new ArrayList<>(generated.size() + kept.size());
        for (TranscriptCue fresh : generated) {
            if (kept.stream().noneMatch(old -> overlaps(old, fresh))) merged.add(fresh);
        }
        merged.addAll(kept);
        merged.sort(Comparator.comparingLong(cue -> cue.startMs));
        return merged;
    }

    static boolean overlaps(TranscriptCue first, TranscriptCue second) {
        return first.startMs < second.endMs && second.startMs < first.endMs;
    }

    private void applyTranscript(List<TranscriptCue> updated, String language, String origin, boolean sameLanguage) {
        transcriptOrigin = origin;
        transcriptVersion++;
        cues.clear();
        cues.addAll(updated);
        timeline.rebuild();
        sourceLanguage = language;
        if (!sameLanguage) targetLanguage = null;
    }

    boolean hasTranscriptPreview() {
        return transcriptPreview;
    }

    private void clearTranscriptPreview() {
        if (!transcriptPreview) return;
        transcriptPreview = false;
        cues.clear();
        timeline.rebuild();
    }

    String transcriptOrigin() {
        return transcriptOrigin;
    }

    long transcriptVersion() {
        return transcriptVersion;
    }

    void markBufferedTranscriptComplete(String modelKey) {
        transcriptOrigin = modelKey;
        transcriptVersion++;
    }

    void bufferedCuesChanged(boolean sourceChanged) {
        transcriptVersion++;
        if (sourceChanged) {
            cues.sort(Comparator.comparingLong(cue -> cue.startMs));
            timeline.rebuild();
        }
        changed.accept(null);
    }

    Uri videoUri() { return video; }
    String identity() { return videoIdentity; }
    boolean isContextTranslationRunning() {
        return translator != null && translator.usesContext();
    }

    Task failedTask() { return failedTask; }
    String failedTarget() { return failedTarget; }
    boolean contextualTranslation() { return contextualTranslation; }
    String translationGlossary() { return translationGlossary; }

    String retryTranslationTarget() {
        return failedTask == Task.TRANSLATION ? failedTarget : targetLanguage;
    }

    boolean hasTranslationToRetry() {
        return failedTask == Task.TRANSLATION || missingTranslations() > 0;
    }

    List<TranscriptCue> completedCues() {
        return transcriptPreview ? java.util.Collections.emptyList() : cues;
    }

    String completedSource() {
        return sourceLanguage;
    }

    String completedTarget() {
        return targetLanguage;
    }

    RecentVideoStatus recentStatus(String target) {
        if (runningTask == Task.TRANSCRIPT) {
            return new RecentVideoStatus("task.creating_transcript", PlayerAppearance.StatusIcon.WORKING);
        }
        boolean sameTarget = target.equals(translationTaskTarget);
        if (runningTask == Task.TRANSLATION && sameTarget) {
            return new RecentVideoStatus("recent.translating", PlayerAppearance.StatusIcon.WORKING);
        }
        if (recentSummaryVersion != transcriptVersion) {
            recentSummary = new RecentVideoStatus.Summary(completedCues(), completedTarget());
            recentSummaryVersion = transcriptVersion;
        }
        return recentSummary.statusFor(target, failedTask, failedTarget);
    }

    int missingTranslations() {
        if (targetLanguage == null) return 0;
        int missing = 0;
        for (TranscriptCue cue : cues) {
            if (needsTranslation(cue)) missing++;
        }
        return missing;
    }

    String translationWorkSummary() {
        if (targetLanguage == null) return "";
        int untranslated = 0;
        int review = 0;
        for (TranscriptCue cue : cues) {
            if (!cue.hasTranslation()) untranslated++;
            else if (needsTranslation(cue)) review++;
        }
        List<String> labels = new ArrayList<>(2);
        if (untranslated > 0) labels.add(UiText.label("task.untranslated_count", "count", Integer.toString(untranslated)));
        if (review > 0) labels.add(UiText.label("task.review_count", "count", Integer.toString(review)));
        return String.join(" · ", labels);
    }


    boolean needsTranslation(TranscriptCue cue) {
        return !cue.hasTranslation() || cue.translationPending || cue.translationNeedsReview;
    }
    void translate(String target, String configuredSource) {
        translate(target, configuredSource, null, null);
    }

    void retranslate(String target, String configuredSource, boolean replace) {
        translate(target, configuredSource, null, null, replace, null, null, null, 0);
    }

    void retrySentenceTranslation(String target, M2mModelStore model) {
        translate(target, sourceLanguage, null, null, false, null, null, null, 0, model, true);
    }

    void translateWithM2m(String target, String configuredSource, boolean replace, M2mModelStore model) {
        translate(target, configuredSource, null, null, replace, null, null, null, 0, model, false);
    }

    ContextTranslationDraft contextDraft() { return contextDraft; }

    private android.content.SharedPreferences contextDraftStore() {
        return context.getSharedPreferences("context_translation_drafts", Context.MODE_PRIVATE);
    }

    private String contextDraftKey() {
        return videoIdentity == null ? video.toString() : videoIdentity;
    }

    private void saveContextDraft() {
        if (video == null || contextDraft == null) return;
        try {
            contextDraftStore().edit().putString(contextDraftKey(), contextDraft.encode()).apply();
        } catch (org.json.JSONException error) {
            android.util.Log.w("ContextTranslation", "Cannot save draft", error);
        }
    }

    private boolean needsContextReview(TranscriptCue cue, String glossary) {
        return !cue.hasTranslation() || cue.translationPending || cue.translationNeedsReview
                || !cue.translatedDirectly
                || !VietnameseTranslationQuality.accepts(cue.sourceText, cue.targetText, glossary);
    }

    private boolean eligibleForContext(TranscriptCue cue, boolean replace, String glossary) {
        return cue.translationOrigin != TranscriptCue.TranslationOrigin.MANUAL
                && (!"vi".equals(targetLanguage) || (cue.translationOrigin != TranscriptCue.TranslationOrigin.ORIGINAL
                && (replace || needsContextReview(cue, glossary))));
    }

    int contextScopeCount(boolean replace, String glossary) {
        return (int) cues.stream().filter(cue -> eligibleForContext(cue, replace, glossary)).count();
    }

    boolean canUndoContext() { return contextUndo != null; }

    void discardContextDraft(ContextTranslationDraft draft) {
        if (busy || draft != contextDraft || video == null) return;
        contextDraft = null;
        contextDraftStore().edit().remove(contextDraftKey()).apply();
        changed.accept(UiText.label("task.draft_discarded"));
    }

    private static void restoreCue(TranscriptCue cue, TranscriptCue snapshot) {
        cue.sourceText = snapshot.sourceText;
        cue.sourceEdited = snapshot.sourceEdited;
        cue.wordStarts = snapshot.wordStarts;
        cue.setTranslation(snapshot.targetText, snapshot.translationOrigin);
        cue.translationNeedsReview = snapshot.translationNeedsReview;
        cue.translationPending = snapshot.translationPending;
        cue.translatedDirectly = snapshot.translatedDirectly;
    }

    boolean applyContextDraft(ContextTranslationDraft draft,
                              java.util.Map<ContextTranslationDraft.Row, String> choices) {
        if (busy || draft != contextDraft || !java.util.Objects.equals(targetLanguage, draft.previousTarget)) {
            return false;
        }
        boolean switchesLanguage = !"vi".equals(targetLanguage);
        if (targetLanguage != null && switchesLanguage && cues.stream().anyMatch(cue ->
                cue.translationOrigin == TranscriptCue.TranslationOrigin.MANUAL)) return false;
        List<ContextTranslationDraft.Row> applicable = new ArrayList<>();
        for (ContextTranslationDraft.Row row : draft.rows) {
            String choice = choices.get(row);
            if (choice != null && !TextChecks.isBlank(choice) && row.matches(cues)) applicable.add(row);
        }
        if (applicable.isEmpty()) return false;
        java.util.Set<Integer> affectedIndices = new java.util.HashSet<>();
        for (ContextTranslationDraft.Row row : applicable) affectedIndices.add(row.index);
        java.util.Set<ContextTranslationDraft.Row> validBeforeSwitch = new java.util.HashSet<>();
        if (switchesLanguage) {
            for (ContextTranslationDraft.Row row : draft.rows) {
                if (row.matches(cues)) validBeforeSwitch.add(row);
            }
        }
        List<TranscriptCue> before = new ArrayList<>();
        List<TranscriptCue> affected = new ArrayList<>();
        for (int i = 0; i < cues.size(); i++) {
            TranscriptCue cue = cues.get(i);
            if (switchesLanguage || affectedIndices.contains(i)) {
                affected.add(cue);
                before.add(cue.copy());
            }
            if (switchesLanguage) cue.setTranslation(null, TranscriptCue.TranslationOrigin.AUTOMATIC);
        }
        String undoTarget = targetLanguage;
        boolean undoContextual = contextualTranslation;
        String undoGlossary = translationGlossary;
        for (ContextTranslationDraft.Row row : applicable) {
            TranscriptCue cue = cues.get(row.index);
            if (!cue.sourceText.equals(row.proposedSource)) {
                cue.sourceText = row.proposedSource;
                cue.sourceEdited = true;
                cue.wordStarts = null;
            }
            String choice = choices.get(row).trim();
            cue.setTranslation(choice, row.protectedEdit() || !choice.equals(row.text)
                    ? TranscriptCue.TranslationOrigin.MANUAL : TranscriptCue.TranslationOrigin.AUTOMATIC);
            cue.translatedDirectly = row.contextual;
        }
        List<org.json.JSONArray> after = new ArrayList<>();
        for (TranscriptCue cue : affected) after.add(ContextTranslationDraft.snapshot(cue));
        List<ContextTranslationDraft.Row> priorRows = new ArrayList<>(draft.rows);
        ContextTranslationDraft[] draftAfterApply = {draft};
        contextUndo = () -> {
            if (!"vi".equals(targetLanguage)) return false;
            if (switchesLanguage && (cues.size() != affected.size() || !cues.equals(affected))) return false;
            if (switchesLanguage || undoTarget == null) {
                for (int i = 0; i < affected.size(); i++) {
                    if (!after.get(i).toString().equals(ContextTranslationDraft.snapshot(affected.get(i)).toString())) {
                        return false;
                    }
                }
            }
            boolean restored = false;
            for (int i = 0; i < affected.size(); i++) {
                TranscriptCue cue = affected.get(i);
                if (cues.contains(cue) && after.get(i).toString()
                        .equals(ContextTranslationDraft.snapshot(cue).toString())) {
                    restoreCue(cue, before.get(i));
                    restored = true;
                }
            }
            if (!restored) return false;
            targetLanguage = undoTarget;
            contextualTranslation = undoContextual;
            translationGlossary = undoGlossary;
            if (contextDraft == draftAfterApply[0]) {
                draft.rows.clear();
                draft.rows.addAll(priorRows);
                contextDraft = draft;
                saveContextDraft();
            }
            return true;
        };
        targetLanguage = "vi";
        contextualTranslation = true;
        translationGlossary = draft.glossary;
        if (missingTranslations() == 0 && "vi".equals(failedTarget)) {
            failedTask = null;
            failedTarget = null;
        }
        if (switchesLanguage) {
            ContextTranslationDraft remaining = new ContextTranslationDraft("vi", draft.glossary,
                    draft.model, draft.replace, draft.direct);
            remaining.unfinished = draft.unfinished;
            for (ContextTranslationDraft.Row row : draft.rows) {
                if (!affectedIndices.contains(row.index) && validBeforeSwitch.contains(row)) {
                    ContextTranslationDraft.Row updated = new ContextTranslationDraft.Row(row.index,
                            ContextTranslationDraft.snapshot(cues.get(row.index)), row.proposedSource);
                    updated.text = row.text;
                    updated.contextual = row.contextual;
                    remaining.rows.add(updated);
                }
            }
            contextDraft = remaining;
            draftAfterApply[0] = remaining;
        } else {
            draft.rows.removeAll(applicable);
        }
        saveContextDraft();
        transcriptVersion++;
        changed.accept(UiText.label("task.sentences_applied", "count", String.valueOf(applicable.size())));
        return true;
    }

    boolean undoContextDraft() {
        if (busy || contextUndo == null || !contextUndo.getAsBoolean()) return false;
        contextUndo = null;
        transcriptVersion++;
        changed.accept(UiText.label("task.draft_apply_undone"));
        return true;
    }

    boolean canEditTranslation(TranscriptCue cue) {
        return !busy && targetLanguage != null && cues.contains(cue);
    }

    private long improvementUndoVersion = -1;
    private boolean improvementUndoTranslation;
    private final java.util.Map<Integer, TranscriptCue> improvementUndo = new java.util.LinkedHashMap<>();

    boolean canUndoImprovements() {
        return !busy && improvementUndoVersion == transcriptVersion;
    }

    boolean canUndoImprovements(boolean translation) {
        return canUndoImprovements() && improvementUndoTranslation == translation;
    }

    void applyImprovements(long version, boolean translation,
                           List<TranscriptImprovements.Suggestion> selected) {
        if (busy || version != transcriptVersion || selected.isEmpty()) return;
        improvementUndo.clear();
        for (TranscriptImprovements.Suggestion suggestion : selected) {
            TranscriptCue cue = cues.get(suggestion.index);
            improvementUndo.put(suggestion.index, cue.copy());
            if (translation) {
                if (suggestion.generatedTranslation) {
                    cue.setTranslation(suggestion.after, TranscriptCue.TranslationOrigin.AUTOMATIC);
                    cue.translatedDirectly = true;
                } else {
                    cue.targetText = suggestion.after;
                }
                if (!suggestion.issue.isEmpty()) cue.translationNeedsReview = true;
            } else {
                cue.sourceText = suggestion.after;
                if (cue.wordStarts != null && !suggestion.before.equals(suggestion.after)) {
                    cue.wordStarts = TranscriptImprovements.remapWordStarts(cue.wordStarts,
                            suggestion.before, suggestion.after, suggestion.contentChanged);
                }
                if (suggestion.contentChanged || cue.translationOrigin == TranscriptCue.TranslationOrigin.ORIGINAL) {
                    cue.syncTranslationAfterSourceEdit();
                }
            }
        }
        improvementUndoTranslation = translation;
        improvementUndoVersion = ++transcriptVersion;
        timeline.rebuild();
        changed.accept(UiText.label("task.sentences_applied", "count", String.valueOf(selected.size())));
    }

    void undoImprovements() {
        if (!canUndoImprovements()) return;
        improvementUndo.forEach((index, snapshot) -> restoreCue(cues.get(index), snapshot));
        improvementUndo.clear();
        improvementUndoVersion = -1;
        transcriptVersion++;
        timeline.rebuild();
        changed.accept(UiText.label("task.transcript_improvement_undone"));
    }

    void replaceSentences(List<TranscriptCue> edited) {
        if (busy) return;
        for (TranscriptCue cue : edited) {
            if (!cues.contains(cue)) cue.sourceEdited = true;
        }
        cues.clear();
        cues.addAll(edited);
        transcriptVersion++;
        timeline.rebuild();
        changed.accept(UiText.label("transcript.saved"));
    }

    void applyEditedTranscript(PlaybackSessionStore.Snapshot updated) {
        cues.clear();
        for (TranscriptCue cue : updated.cues) cues.add(cue.copy());
        transcriptOrigin = updated.transcriptOrigin;
        sourceLanguage = updated.source;
        targetLanguage = updated.target;
        failedTask = updated.failedTask;
        failedTarget = updated.failedTarget;
        contextualTranslation = updated.contextualTranslation;
        translationGlossary = updated.translationGlossary;
        transcriptVersion++;
        timeline.rebuild();
        changed.accept(UiText.label("player.subtitles_saved"));
    }

    boolean applyManualTranslation(long version, String target, List<String> translations) {
        if (busy || transcriptPreview || transcriptReview != null || version != transcriptVersion
                || cues.isEmpty() || translations.size() != cues.size()
                || target == null || target.isEmpty()
                || translations.stream().anyMatch(text -> text == null || text.trim().isEmpty())) return false;
        for (int index = 0; index < cues.size(); index++) {
            cues.get(index).setTranslation(translations.get(index), TranscriptCue.TranslationOrigin.MANUAL);
        }
        targetLanguage = target;
        contextualTranslation = false;
        translationGlossary = null;
        translationModelUnavailable = false;
        if (failedTask == Task.TRANSLATION) {
            failedTask = null;
            failedTarget = null;
        }
        contextUndo = null;
        improvementUndoVersion = -1;
        transcriptVersion++;
        timeline.rebuild();
        changed.accept(UiText.label("manual.applied", "count", Integer.toString(cues.size())));
        return true;
    }


    boolean saveTranslation(TranscriptCue cue, String source, String text, TranscriptCue.TranslationOrigin origin) {
        if (!canEditTranslation(cue) || text.trim().isEmpty()) return false;
        if (!source.trim().isEmpty() && !source.trim().equals(cue.sourceText)) {
            cue.sourceText = source.trim();
            cue.wordStarts = null;
            cue.sourceEdited = true;
        }
        cue.setTranslation(text.trim(), origin);
        transcriptVersion++;
        if (missingTranslations() == 0) {
            if (failedTask == Task.TRANSLATION && targetLanguage.equals(failedTarget)
                    && cues.stream().noneMatch(row -> row.translationPending)) {
                failedTask = null;
                failedTarget = null;
            }
            changed.accept(UiText.label("task.translation_done"));
        } else {
            changed.accept(UiText.label("transcript.translation_saved"));
        }
        return true;
    }

    void repairTranslation(TranscriptCue cue, String text, String source, M2mModelStore model) {
        if (!canEditTranslation(cue) || text.trim().isEmpty()) return;
        if (!text.equals(cue.sourceText)) {
            cue.sourceText = text;
            cue.wordStarts = null;
            cue.sourceEdited = true;
            cue.syncTranslationAfterSourceEdit();
            transcriptVersion++;
        }
        translate(targetLanguage, source, cue, null, false, null, null, null, 0, model, false);
    }

    private void translate(String target, String configuredSource, TranscriptCue selected, Runnable onFinished) {
        translate(target, configuredSource, selected, onFinished, false, null, null, null, 0);
    }

    private void translate(String target, String configuredSource, TranscriptCue selected,
                           Runnable onFinished, boolean retranslate, ContextModelStore contextModel,
                           String glossary,
                           String editedSource, long playbackPositionMs) {
        translate(target, configuredSource, selected, onFinished, retranslate, contextModel, glossary,
                editedSource, playbackPositionMs, false);
    }

    private void translate(String target, String configuredSource, TranscriptCue selected,
                           Runnable onFinished, boolean retranslate, ContextModelStore contextModel,
                           String glossary,
                           String editedSource, long playbackPositionMs, boolean useM2m) {
        translate(target, configuredSource, selected, onFinished, retranslate, contextModel, glossary,
                editedSource, playbackPositionMs, useM2m ? models.m2m : null, false);
    }

    private void translate(String target, String configuredSource, TranscriptCue selected,
                           Runnable onFinished, boolean retranslate, ContextModelStore contextModel,
                           String glossary,
                           String editedSource, long playbackPositionMs, M2mModelStore sentenceModel, boolean retrySentences) {
        translate(target, configuredSource, selected, onFinished, retranslate, contextModel,
                glossary, editedSource, playbackPositionMs, sentenceModel, retrySentences, false);
    }

    private void translate(String target, String configuredSource, TranscriptCue selected,
                           Runnable onFinished, boolean retranslate, ContextModelStore contextModel,
                           String glossary, String editedSource, long playbackPositionMs,
                           M2mModelStore sentenceModel, boolean retrySentences, boolean resumePending) {
        boolean useM2m = sentenceModel != null;
        if (useM2m && models.m2mInstall(sentenceModel).active) {
            changed.accept(UiText.label("task.named_translation_model_busy", "model", sentenceModel.name));
            return;
        }
        if (!useM2m && contextModel == null && OfflineModels.pending(models.translation)) {
            changed.accept(UiText.label("task.translation_model_busy"));
            return;
        }
        cancel();
        int request = revision;
        busy = true;
        AppSettings settings = new AppSettings();
        settings.sourceLanguage = LanguageUtils.recognitionLanguage(configuredSource, "auto");
        if ("auto".equals(settings.sourceLanguage)) settings.sourceLanguage = sourceLanguage;
        settings.targetLanguage = target;

        translationModelUnavailable = false;
        boolean inContext = contextModel != null;
        TranslationBatch batch = new TranslationBatch(cues, targetLanguage, target, selected, retranslate,
                cue -> target.equals(targetLanguage)
                        && cue.translationOrigin == TranscriptCue.TranslationOrigin.AUTOMATIC
                        && ((retrySentences && cue.translationNeedsReview) || (!cue.translatedDirectly
                                && ((useM2m && !retrySentences) || inContext))
                                || (inContext && !VietnameseTranslationQuality.accepts(cue.sourceText, cue.targetText, glossary))));
        List<TranscriptCue> input = batch.input;
        if (resumePending) input.removeIf(cue -> !cue.translationPending);
        ContextTranslationDraft draft = !inContext ? null : contextToResume != null ? contextToResume
                : new ContextTranslationDraft(targetLanguage, glossary, contextModel.sha256, retranslate, useM2m);
        List<ContextTranslationDraft.Row> runRows = new ArrayList<>();
        if (inContext) {
            input.clear();
            if (contextToResume != null) {
                for (ContextTranslationDraft.Row row : draft.rows) {
                    if (!row.contextual && row.matches(cues)) {
                        runRows.add(row);
                        input.add(cues.get(row.index));
                    }
                }
            } else {
                for (int i = 0; i < cues.size(); i++) {
                    TranscriptCue cue = cues.get(i);
                    if (selected == null ? eligibleForContext(cue, retranslate, glossary) : cue == selected) {
                        String source = selected != null && editedSource != null ? editedSource : cue.sourceText;
                        ContextTranslationDraft.Row row = new ContextTranslationDraft.Row(
                                i, ContextTranslationDraft.snapshot(cue), source);
                        runRows.add(row);
                        draft.rows.add(row);
                        input.add(cue);
                    }
                }
            }
            if (!input.isEmpty()) {
                contextDraft = draft;
                draft.unfinished = true;
                saveContextDraft();
            }
        }
        if (!inContext && selected == null && target.equals(targetLanguage)) {
            input.removeIf(cue -> cue.translationOrigin == TranscriptCue.TranslationOrigin.MANUAL
                    || cue.translationOrigin == TranscriptCue.TranslationOrigin.ORIGINAL);
        }
        if (input.isEmpty()) {
            busy = false;
            changed.accept(UiText.label("task.translation_done"));
            return;
        }
        if (!inContext && selected == null) {
            if (!target.equals(retryTranslationTarget())) {
                for (TranscriptCue cue : cues) cue.translationPending = false;
            }
            for (TranscriptCue cue : input) cue.translationPending = true;
            contextualTranslation = false;
            failedTask = Task.TRANSLATION;
            failedTarget = target;
            transcriptVersion++;
        }
        ContextTranslationClient contextual = contextModel == null ? null
                : new ContextTranslationClient(contextModel, glossary, settings.qwenProcessor);
        if (contextual != null && contextToResume != null) contextual.retryPendingRows();
        translator = new TranslationClient(contextual);
        if (!inContext && useM2m) translator.useM2m(sentenceModel);
        else if (retrySentences) translator.useInstalledMlKit();
        long startedAt = SystemClock.elapsedRealtime();
        runningTask = Task.TRANSLATION;
        if (!inContext && selected == null) {
            taskCheckpoint = new VideoTaskCheckpoint(video, videoIdentity, videoName, settings.sourceLanguage,
                    target, useM2m ? sentenceModel.id : null, -1, retranslate, retrySentences);
        }
        translationInterruption = UiText.label("task.translation_interrupted");
        if (!inContext && retrySentences && target.equals(timedTranslationTarget)) {
            taskTiming.stage("Chuẩn bị model dịch");
        } else {
            taskTiming.start("Chuẩn bị model dịch");
        }
        finishedTranslationDiagnostics = "";
        analysisOutcome = "";
        finishedQwenResponse = null;
        taskError = "";
        String model = inContext ? contextModel.name : useM2m ? sentenceModel.name : "ML Kit";
        startModel(model);
        taskTiming.identify(UiText.label(inContext ? "task.context_translation" : "timing.sentence_translation")
                + " · " + model + "\n" + UiText.label("settings.language") + " · "
                + (settings.sourceLanguage == null ? UiText.label("common.auto") : settings.sourceLanguage) + " → " + target
                + (inContext ? "\n" + UiText.label("task.processor_preference") + " · " + settings.qwenProcessor.name() : ""));
        timedTranslationTarget = selected == null ? target : null;
        translationTaskTarget = target;
        activeTranslationCue = null;
        String preparingModel = UiText.label("task.preparing_translation_model");
        translationProgress = new TaskProgress(preparingModel, 0, 0, "câu");
        changed.accept(preparingModel);
        if (request != revision) return;
        TranslationClient.Callback callback = new TranslationClient.Callback() {
            @Override
            public void onModelUnavailable() {
                if (request != revision) return;
                translationModelUnavailable = true;
                taskError = "\n" + UiText.label("task.translation_model_unavailable");
            }

            @Override
            public void onTranslated(int index, String text) {
                if (request != revision || text == null || text.trim().isEmpty()) return;
                batch.accept(index, text);
                input.get(index).translatedDirectly = !translator.usesEnglishPivot();
                targetLanguage = target;
                transcriptVersion++;
            }

            @Override
            public void onModelDownload(boolean downloading) {
                if (request != revision) return;
                taskTiming.stage(downloading ? null : "Chuẩn bị model dịch");
                translationProgress = new TaskProgress(downloading ? UiText.label("models.downloading")
                        : preparingModel, 0, 0, "câu");
            }

            @Override
            public void onInferenceProgress(int processed, long remaining, long elapsedMs) {
                if (request != revision) return;
                if (remaining <= 0) taskEstimate.clear();
                else taskEstimate.update(false, model, processed, remaining, elapsedMs);
            }

            @Override
            public void onSentence(String engine, int index, int total, long elapsedMs) {
                if (request != revision) return;
                taskTiming.stage("Dịch theo câu");
                String stage = UiText.label("timing.sentence_translation") + " · " + engine + " · "
                        + UiText.label("review.sentence", "number", Integer.toString(index));
                if (elapsedMs > 0) stage += " (" + UiText.label("task.waited", "seconds", Long.toString(elapsedMs / 1000)) + ")";
                activeTranslationCue = input.get(index - 1);
                translationProgress = new TaskProgress(stage, index - 1, total, "câu");
                changed.accept(stage);
            }

            @Override
            public void onProgress(int completed, int total, int cached, int skipped) {
                if (request != revision) return;
                if (!inContext) activeTranslationCue = null;
                taskTiming.progress();
                progressCompleted = completed;
                progressTotal = total;
                translationProgress = new TaskProgress(UiText.label(inContext ? "timing.context_review"
                        : "timing.sentence_translation"), completed, total, "câu");
                String label = UiText.label(inContext ? "task.review_progress" : "task.translation_progress",
                        "progress", completed + "/" + total);
                changed.accept(label + translator.processorStatus());
            }

            @Override
            public void onFinished(int count, String status) {
                if (request != revision) return;
                contextStep = null;
                activeTranslationCue = null;
                recordQwenRun(startedAt, count);
                finishedTranslationDiagnostics = translationDiagnostics(false);
                finishedQwenResponse = translator.liveQwenResponse();
                activeModel = null;
                closeDraftTranslator();
                translator.close();
                translator = null;
                busy = false;
                runningTask = null;
                if (inContext) {
                    analysisSavedTranslations = (int) draft.rows.stream().filter(row -> row.text != null).count();
                    analysisTranslationTotal = draft.rows.size();
                    draft.unfinished = draft.rows.stream().anyMatch(row -> !row.contextual && row.matches(cues));
                    saveContextDraft();
                    timedTranslationTarget = null;
                    if (draft.unfinished) unsuccessfulTask = Task.TRANSLATION;
                    else finishedTask = Task.TRANSLATION;
                    taskTiming.stage(null);
                    changed.accept(contextDraftSummary());
                    return;
                }
                boolean complete = target.equals(targetLanguage) && missingTranslations() == 0;
                boolean pending = cues.stream().anyMatch(cue -> cue.translationPending);
                if (selected == null && count < input.size()) {
                    String prefix = useM2m && progressCompleted == input.size()
                            ? ""
                            : UiText.label("task.translation_interrupted") + " · ";
                    status = prefix + UiText.label("task.translated_this_run", "progress", count + "/" + input.size())
                            + " · " + UiText.withoutBrief(status);
                } else if (complete && !pending && target.equals(failedTarget)) {
                    failedTask = null;
                    failedTarget = null;
                }
                transcriptVersion++;
                if (count == input.size() && complete && !pending) {
                    timedTranslationTarget = null;
                    finishedTask = Task.TRANSLATION;
                } else if (selected == null && count < input.size()) {
                    unsuccessfulTask = Task.TRANSLATION;
                }
                taskTiming.stage(null);
                String remaining = selected == null ? translationWorkSummary() : "";
                changed.accept(remaining.isEmpty() ? status : status + " · " + remaining);
                if (onFinished != null) onFinished.run();
            }
        };
        if (contextual == null) {
            translator.translateCues(settings, input, cues, callback);
            return;
        }
        java.util.Map<Integer, String> drafts = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.concurrent.CountDownLatch draftReady = new java.util.concurrent.CountDownLatch(1);
        if (!draft.direct) {
            if (target.equals(targetLanguage)) {
                for (int i = 0; i < input.size(); i++) {
                    TranscriptCue cue = input.get(i);
                    if (runRows.get(i).proposedSource.equals(cue.sourceText)
                            && !cue.translationNeedsReview && VietnameseTranslationQuality.accepts(
                            cue.sourceText, cue.targetText, glossary)) drafts.put(i, cue.targetText);
                }
            }
            if (contextToResume != null) {
                for (int i = 0; i < runRows.size(); i++) {
                    ContextTranslationDraft.Row row = runRows.get(i);
                    if (VietnameseTranslationQuality.accepts(row.proposedSource, row.text, glossary)) {
                        drafts.put(i, row.text);
                    }
                }
            }
            if (runRows.stream().allMatch(row -> row.proposedSource.equals(row.baseline.optString(2)))) {
                startDraftTranslation(settings, batch, request, playbackPositionMs, drafts, draftReady, 0,
                        draft, runRows);
            } else draftReady.countDown();
        } else draftReady.countDown();
        List<TranscriptCue> contextCues = new ArrayList<>(cues);
        List<TranscriptCue> contextInput = new ArrayList<>(input.size());
        for (ContextTranslationDraft.Row row : runRows) {
            TranscriptCue cue = cues.get(row.index);
            if (!row.proposedSource.equals(cue.sourceText)) {
                TranscriptCue copy = cue.copy();
                copy.sourceText = row.proposedSource;
                contextCues.set(row.index, copy);
                cue = copy;
            }
            contextInput.add(cue);
        }
        long refinementStartedAt = SystemClock.elapsedRealtime();
        int[] refined = {0};
        boolean[] refining = {false};
        List<TranscriptCue> displayedCues = new ArrayList<>(cues);
        contextual.prioritize(playbackPositionMs);
        contextual.translate(contextCues, contextInput, contextToResume == null, () -> main.post(() -> {
            if (request != revision) return;
            taskTiming.stage("Nạp model");
            String label = UiText.label("task.loading_model");
            translationProgress = new TaskProgress(label, 0, 0, "câu");
            showContextStep(label);
        }), (completed, total) -> main.post(() -> {
            if (request != revision) return;
            taskTiming.stage("Phân tích ngữ cảnh");
            taskTiming.progress();
            String label = UiText.label("task.analysis_progress", "progress", completed + "/" + total);
            translationProgress = new TaskProgress(label, completed, total, "");
            showContextStep(label + contextual.processorStatus());
        }), () -> main.post(() -> {
            if (request != revision) return;
            taskTiming.stage("Hiệu đính theo ngữ cảnh");
            taskEstimate.clear();
            refining[0] = true;
            contextStep = null;
            callback.onProgress(refined[0], input.size(), 0, 0);
        }), (analysis, processor, processed, remaining, elapsedMs) -> main.post(() -> {
            if (request == revision) taskEstimate.update(analysis, processor, processed, remaining, elapsedMs);
        }), row -> main.post(() -> {
            if (request != revision) return;
            activeTranslationCue = row < 0 ? null : displayedCues.get(row);
            changed.accept(null);
        }), drafts, draftReady, results -> main.post(() -> {
            if (request != revision) return;
            int count = storeContextResults(draft, runRows, results, refining[0] || contextual.analysisOutcome() == null);
            if (count == refined[0]) return;
            if (refined[0] == 0) {
                android.util.Log.i("ContextTranslation", "first_refined elapsed_ms="
                        + (SystemClock.elapsedRealtime() - refinementStartedAt));
            }
            refined[0] = count;
            if (refining[0]) callback.onProgress(count, input.size(), 0, 0);
        }))
                .addOnSuccessListener(results -> {
                    if (request != revision) return;
                    String outcome = contextual.analysisOutcome();
                    int count = storeContextResults(draft, runRows, results, refining[0] || outcome == null);
                    if (outcome != null) analysisOutcome = outcome;
                    callback.onFinished(count, outcome == null ? UiText.label("task.draft_ready") : outcome);
                })
                .addOnFailureListener(error -> {
                    if (request != revision) return;
                    if (error instanceof java.net.SocketTimeoutException) {
                        if (selected == null) {
                            translationInterruption = UiText.label("task.qwen_slow");
                        }
                        taskError = "\n" + UiText.label("task.last_error") + " · " + error.getMessage();
                        String status = UiText.label("task.qwen_slow");
                        callback.onFinished(refined[0], status);
                        return;
                    }
                    if (selected == null) translationInterruption = UiText.label("task.context_processing_failed");
                    taskError = "\n" + UiText.label("task.last_error") + " · "
                            + UiText.label(error instanceof java.io.IOException ? "task.context_io_error" : "task.context_failed");
                    callback.onFinished(refined[0], error instanceof java.io.IOException
                            ? error.getMessage() : UiText.label("task.context_failed"));
                });
    }

    int contextRetryCount() {
        if (contextDraft == null || !java.util.Objects.equals(targetLanguage, contextDraft.previousTarget)) return 0;
        return (int) contextDraft.rows.stream().filter(row -> !row.contextual && row.matches(cues)).count();
    }

    boolean canReviewContextRow(ContextTranslationDraft.Row row) {
        return row.matches(cues) && (row.changed() || (row.text != null
                && targetLanguage != null && !"vi".equals(targetLanguage)));
    }

    String contextDraftSummary() {
        if (contextDraft == null) return "";
        long ready = contextDraft.rows.stream().filter(this::canReviewContextRow).count();
        int retry = contextRetryCount();
        if (ready > 0) return UiText.label("task.new_suggestions", "count", Long.toString(ready))
                + (retry > 0 ? " · " + UiText.label("task.retry_sentences", "count", Integer.toString(retry)) : "");
        if (retry > 0) return ("vi".equals(targetLanguage) && cues.stream().anyMatch(TranscriptCue::hasTranslation)
                ? UiText.label(contextualTranslation ? "task.keep_current_translation" : "task.use_sentence_translation") + " · "
                : "") + UiText.label("task.qwen_unreviewed", "count", Integer.toString(retry));
        return UiText.label("task.no_new_suggestions");
    }

    private int storeContextResults(ContextTranslationDraft draft, List<ContextTranslationDraft.Row> rows,
                                    List<String> results, boolean contextual) {
        if (results.size() != rows.size()) return 0;
        int completed = 0;
        boolean updated = false;
        for (int i = 0; i < rows.size(); i++) {
            ContextTranslationDraft.Row row = rows.get(i);
            String text = results.get(i);
            if (text == null || TextChecks.isBlank(text)) continue;
            if (contextual) completed++;
            if ((!row.contextual || contextual)
                    && (!text.equals(row.text) || contextual != row.contextual)) {
                row.text = text;
                row.contextual = contextual;
                updated = true;
            }
        }
        if (updated) saveContextDraft();
        return completed;
    }

    static boolean completeTranslationResults(List<String> results, int expected) {
        return results != null && results.size() == expected && !results.contains(null)
                && results.stream().noneMatch(String::isBlank);
    }

    private void startDraftTranslation(AppSettings settings, TranslationBatch batch, int request,
                                       long playbackPositionMs, java.util.Map<Integer, String> drafts,
                                       java.util.concurrent.CountDownLatch draftReady, int attempt,
                                       ContextTranslationDraft draft, List<ContextTranslationDraft.Row> runRows) {
        List<Integer> order = new ArrayList<>();
        int first = 0;
        while (first < batch.input.size() && batch.input.get(first).endMs <= playbackPositionMs) first++;
        for (int offset = 0; offset < batch.input.size(); offset++) {
            int index = (first + offset) % batch.input.size();
            if (!drafts.containsKey(index)) {
                order.add(index);
            }
        }
        // A sentence timeout stops ML Kit's current pass. Rotate the retry so one
        // persistently slow sentence cannot prevent every later sentence from being
        // translated as a fallback.
        if (attempt > 0 && order.size() > 1) {
            java.util.Collections.rotate(order, -(attempt % order.size()));
        }
        if (order.isEmpty()) {
            draftReady.countDown();
            return;
        }
        List<TranscriptCue> draftInput = new ArrayList<>(order.size());
        for (int index : order) draftInput.add(batch.input.get(index));
        long started = SystemClock.elapsedRealtime();
        draftTranslator = new TranslationClient(null);
        if (models.m2m.installed()) draftTranslator.useM2m(models.m2m);
        else draftTranslator.useInstalledMlKit();
        taskTiming.startDraft();
        String preparingDraft = UiText.label("task.preparing_sentence_model");
        draftProgress = new TaskProgress(preparingDraft, 0, 0, "câu");
        draftTranslator.translateCues(settings, draftInput, cues, new TranslationClient.Callback() {
            private boolean published;

            @Override public void onModelDownload(boolean downloading) {
                if (request != revision || !busy) return;
                draftProgress = new TaskProgress(downloading ? UiText.label("models.downloading")
                        : preparingDraft, 0, 0, "câu");
            }

            @Override public void onSentence(String engine, int index, int total, long elapsedMs) {
                if (request != revision || !busy) return;
                draftProgress = new TaskProgress(UiText.label("timing.sentence_translation"), index - 1, total, "câu");
            }

            @Override public void onTranslated(int index, String text) {
                if (request != revision || !busy) return;
                int targetIndex = order.get(index);
                if (!VietnameseTranslationQuality.accepts(
                        batch.input.get(targetIndex).sourceText, text, draft.glossary)) return;
                drafts.put(targetIndex, text);
                ContextTranslationDraft.Row row = runRows.get(targetIndex);
                if (!row.contextual) row.text = text;
                saveContextDraft();
                if (!published) {
                    published = true;
                    android.util.Log.i("ContextTranslation", "first_draft elapsed_ms="
                            + (SystemClock.elapsedRealtime() - started));
                    publishDraftProgress(drafts.size(), batch.input.size());
                }
            }

            @Override public void onProgress(int completed, int total, int cached, int skipped) {
                if (request != revision || !busy) return;
                draftProgress = new TaskProgress(UiText.label("timing.sentence_translation"), completed, total, "câu");
                if (published) publishDraftProgress(drafts.size(), batch.input.size());
            }

            @Override public void onFinished(int count, String status) {
                if (request == revision) {
                    closeDraftTranslator();
                    if (busy && drafts.size() < batch.input.size() && attempt < 2) {
                        taskError = "\n" + UiText.label("task.retrying_missing_sentences");
                        startDraftTranslation(settings, batch, request, playbackPositionMs,
                                drafts, draftReady, attempt + 1, draft, runRows);
                        return;
                    }
                    if (count == 0) taskError = "\n" + UiText.label("task.fallback_translation", "status", status);
                }
                draftReady.countDown();
            }
        });
    }

    private void closeDraftTranslator() {
        if (draftTranslator == null) return;
        draftTranslator.close();
        draftTranslator = null;
        draftProgress = null;
        taskTiming.finishDraft();
    }

    private void publishDraftProgress(int drafted, int total) {
        String label = UiText.label("task.draft_progress", "progress", drafted + "/" + total);
        changed.accept(contextStep != null ? contextStep + " · " + label
                : UiText.label("task.review_progress", "progress", progressCompleted + "/" + total) + " · " + label);
    }

    private void showContextStep(String label) {
        contextStep = label;
        changed.accept(label);
    }

    void cancel() {
        taskCheckpoint = null;
        captionBuffer.clear();
        if (translator != null) {
            finishedTranslationDiagnostics = translationDiagnostics(false);
            String live = translator.liveQwenResponse();
            finishedQwenResponse = live == null ? null : UiText.label("task.live_stopped") + "\n\n" + live;
        }
        taskEstimate.clear();
        if (runningTask == Task.TRANSLATION && failedTask == Task.TRANSLATION) {
            translationInterruption = UiText.label("task.translation_stopped");
        }
        activeTranslationCue = null;
        taskTiming.stage(null);
        revision++;
        activeModel = null;
        transcriptReview = null;
        clearTranscriptPreview();
        closeDraftTranslator();
        contextStep = null;
        if (fileCancellation != null) fileCancellation.cancel();
        if (pendingFile != null) pendingFile.cancel(true);
        generator.cancel();
        progressTotal = 0;
        progressCompleted = 0;
        translationProgress = null;
        busy = false;
        runningTask = null;
        if (translator != null) {
            translator.close();
            translator = null;
        }
    }

    void close() {
        cancel();
        video = null;
        generator.close();
        files.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }
}
