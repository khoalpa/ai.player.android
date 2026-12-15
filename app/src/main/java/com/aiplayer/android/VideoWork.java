package com.aiplayer.android;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Process-owned work; never retains an Activity after detach. Main thread only. */
final class VideoWork {
    private static VideoWork instance;
    final VideoSession session;
    final OfflineModels models;
    private final Context context;
    private final PlaybackSessionStore store;
    private final SharedPreferences homeTasks;
    private static final int TASK_HISTORY_LIMIT = 10;
    private final List<Result> taskHistory = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Consumer<String> observer;
    private Runnable modelObserver;
    private boolean serviceRequested;
    ImprovementReview backgroundReview;
    Runnable pauseReview;

    boolean startReviewService(ImprovementReview review, Runnable pause) {
        backgroundReview = review;
        pauseReview = pause;
        try {
            context.startForegroundService(new Intent(context, VideoWorkService.class));
            return true;
        } catch (RuntimeException unavailable) {
            backgroundReview = null;
            pauseReview = null;
            return false;
        }
    }

    void endReviewService(ImprovementReview review) {
        if (backgroundReview != review) return;
        backgroundReview = null;
        pauseReview = null;
        VideoWorkService.refresh();
    }
    private long savedVersion = -1;
    private String lastStatus;
    private boolean checkpointPending;
    private int pendingTranslationCheckpoints;
    private int pendingTranscriptResults;
    private VideoTaskCheckpoint recovery;
    private int savedRecognitionCount;
    private Uri transcriptMutation;
    long position;
    boolean playbackHistoryCleared;
    // Retained with the current video across Activity recreation. -1 means no pending entry.
    int pendingRecentGrantFlags = -1;
    private final Runnable checkpoint = this::saveCheckpoint;

    static final class Result {
        final Uri video;
        final String name;
        final VideoSession.Task task;
        final String identity;
        final long finishedAt;
        final boolean stopped;
        final boolean failed;
        final Map<String, Long> timing;
        final String diagnostics;
        String failureMessage = "";
        String analysisOutcome = "";
        boolean viewed;
        int completed;
        int total;
        boolean savingTranslation;
        Boolean translationSaved;

        Result(Uri video, String name, VideoSession.Task task, String identity,
               long finishedAt, boolean stopped, boolean failed, int completed, int total, Map<String, Long> timing,
               String diagnostics) {
            this.video = video;
            this.name = name;
            this.task = task;
            this.identity = identity;
            this.finishedAt = finishedAt;
            this.stopped = stopped;
            this.failed = failed;
            this.timing = timing;
            this.diagnostics = diagnostics;
            this.completed = completed;
            this.total = total;
        }

        String countLabel() {
            if (!analysisOutcome.isEmpty()) return UiText.label("task.saved_translations",
                    "completed", Integer.toString(completed), "total", Integer.toString(total));
            if (completed <= 0) return null;
            return stopped ? UiText.label("task.saved_sentences", "completed", Integer.toString(completed), "total", Integer.toString(total))
                    : UiText.label("task.sentence_count", "count", Integer.toString(completed));
        }

        String translationStatus() {
            String count = countLabel();
            String title = UiText.label(stopped ? "task.stopped" : "task.translation_done");
            return UiText.brief(count == null ? title : title + " · " + count);
        }

        String translationSaveStatus() {
            if (savingTranslation) return "● " + UiText.label("task.saving");
            if (Boolean.FALSE.equals(translationSaved)) return "! " + UiText.label("task.save_failed");
            if (stopped) {
                return completed > 0 ? "✓ " + UiText.label("task.saved_sentences",
                        "completed", Integer.toString(completed), "total", Integer.toString(total))
                        : "○ " + UiText.label("task.no_saved_translation");
            }
            if (failed) return "○ " + UiText.label("task.incomplete");
            return Boolean.TRUE.equals(translationSaved) ? "✓ " + UiText.label("task.completed")
                    : "○ " + UiText.label("task.save_unconfirmed");
        }
    }

    static VideoWork obtain(Context context) {
        if (instance == null) instance = new VideoWork(context.getApplicationContext());
        return instance;
    }

    private static Map<String, Long> readTiming(JSONObject item) {
        Map<String, Long> timing = new LinkedHashMap<>();
        JSONArray stages = item.optJSONArray("timing");
        if (stages == null) return timing;
        for (int i = 0; i < stages.length(); i++) {
            JSONArray stage = stages.optJSONArray(i);
            if (stage != null && stage.length() == 2) {
                timing.put(stage.optString(0), Math.max(0, stage.optLong(1)));
            }
        }
        return timing;
    }

    static VideoWork existing() { return instance; }

    private VideoWork(Context context) {
        this.context = context;
        store = new PlaybackSessionStore(context);
        homeTasks = context.getSharedPreferences("home_tasks", Context.MODE_PRIVATE);
        recovery = VideoTaskCheckpoint.read(homeTasks.getString("active_task", null));
        try {
            JSONArray saved = new JSONArray(homeTasks.getString("unread", "[]"));
            for (int i = 0; i < saved.length() && taskHistory.size() < TASK_HISTORY_LIMIT; i++) {
                JSONObject item = saved.getJSONObject(i);
                Result result = new Result(Uri.parse(item.getString("video")), item.optString("name", null),
                        VideoSession.Task.valueOf(item.getString("task")), item.optString("identity", null),
                        item.optLong("finishedAt"), item.optBoolean("stopped"), item.optBoolean("failed"),
                        item.optInt("completed"), item.optInt("total"), readTiming(item),
                        item.optString("diagnostics"));
                result.failureMessage = item.optString("failure_message");
                result.viewed = item.optBoolean("viewed");
                result.analysisOutcome = item.optString("analysis_outcome");
                if (item.has("translation_saved")) {
                    result.translationSaved = item.optBoolean("translation_saved");
                }
                taskHistory.add(result);
            }
        } catch (JSONException | IllegalArgumentException ignored) {
            // Keep any results that could be read before the invalid entry.
        }
        models = new OfflineModels(context, this::modelsChanged);
        session = new VideoSession(context, this::changed, models);
    }

    void attach(Consumer<String> observer) { this.observer = observer; }

    void attachModels(Runnable observer) { modelObserver = observer; }

    void detachModels(Runnable observer) {
        if (modelObserver == observer) modelObserver = null;
    }

    private void modelsChanged() {
        if (modelObserver != null) modelObserver.run();
        releaseIfIdle();
    }

    void detach(Consumer<String> owner) {
        if (observer != owner) return;
        observer = null;
        saveCheckpoint();
        releaseIfIdle();
    }

    String status() { return lastStatus; }

    VideoTaskCheckpoint interruptedTask() {
        return session.busy || session.transcriptReview != null || savingResult() ? null : recovery;
    }

    boolean savingResult() {
        return pendingTranscriptResults > 0 || pendingTranslationCheckpoints > 0;
    }

    void dismissInterruptedTask(VideoTaskCheckpoint task) {
        if (interruptedTask() == task) clearRecovery(task);
    }

    private void saveRecovery() {
        homeTasks.edit().putString("active_task", recovery == null ? null : recovery.encode()).apply();
    }

    private void clearRecovery(VideoTaskCheckpoint expected) {
        if (expected == null || recovery != expected) return;
        recovery = null;
        savedRecognitionCount = 0;
        saveRecovery();
    }

    List<Result> taskHistory() { return new ArrayList<>(taskHistory); }

    List<Result> unreadResults() {
        List<Result> results = new ArrayList<>();
        for (Result result : taskHistory) {
            if (!result.viewed && !result.savingTranslation
                    && (result.stopped || result.failed || !Boolean.FALSE.equals(result.translationSaved))) {
                results.add(result);
            }
        }
        return results;
    }

    boolean isResultUnread(Result result) { return !result.viewed && taskHistory.contains(result); }

    void markResultViewed(Result result) {
        if (!isResultUnread(result)) return;
        result.viewed = true;
        saveResults();
    }

    void removeHistory(List<Result> results) {
        if (taskHistory.removeAll(results)) saveResults();
    }

    void restoreHistory(Result result) {
        if (taskHistory.contains(result)) return;
        int index = 0;
        while (index < taskHistory.size() && taskHistory.get(index).finishedAt > result.finishedAt) index++;
        if (index < TASK_HISTORY_LIMIT) {
            taskHistory.add(index, result);
            if (taskHistory.size() > TASK_HISTORY_LIMIT) taskHistory.remove(TASK_HISTORY_LIMIT);
            saveResults();
        }
    }

    void discardResults(Uri video, boolean translationOnly) {
        if (recovery != null && video.equals(recovery.video) && (!translationOnly || recovery.target != null)) {
            clearRecovery(recovery);
        }
        if (taskHistory.removeIf(result -> result.video.equals(video)
                && (!translationOnly || result.task == VideoSession.Task.TRANSLATION))) {
            saveResults();
        }
    }

    Uri transcriptMutation() { return transcriptMutation; }

    void editTranscriptCue(PlaybackSessionStore.Snapshot snapshot, int index, TranscriptCue edited,
                           String target, Consumer<PlaybackSessionStore.Snapshot> completed) {
        transcriptMutation = snapshot.uri;
        store.editTranscriptCue(snapshot, index, edited, target, updated -> {
            if (updated != null && updated.uri.equals(session.videoUri())
                    && updated.identity.equals(session.identity())) {
                session.applyEditedTranscript(updated);
            }
            transcriptMutation = null;
            completed.accept(updated);
            releaseIfIdle();
        });
    }

    void removeTranscript(PlaybackSessionStore.StoredTranscript entry, boolean translationOnly,
                          String sourceLanguage, Consumer<PlaybackSessionStore.Snapshot> completed) {
        Uri uri = entry.snapshot.uri;
        transcriptMutation = uri;
        if (uri.equals(session.videoUri())) session.captionBuffer.prioritize();
        store.removeTranscript(entry, translationOnly, updated -> {
            Runnable finish = () -> {
                if (updated != null) {
                    discardResults(uri, translationOnly);
                    if (uri.equals(session.videoUri()) && updated.identity.equals(session.identity())) {
                        session.open(uri, sourceLanguage, updated);
                    }
                }
                transcriptMutation = null;
                completed.accept(updated);
                releaseIfIdle();
            };
            if (updated != null && !translationOnly) {
                session.removeCachedTranscript(updated.identity, entry.snapshot.source, finish);
            } else {
                finish.run();
            }
        });
    }

    private void saveResults() {
        JSONArray saved = new JSONArray();
        try {
            for (Result result : taskHistory) {
                JSONArray timing = new JSONArray();
                for (Map.Entry<String, Long> stage : result.timing.entrySet()) {
                    timing.put(new JSONArray().put(stage.getKey()).put(stage.getValue()));
                }
                saved.put(new JSONObject().put("timing", timing).put("diagnostics", result.diagnostics)
                        .put("translation_saved", result.translationSaved)
                        .put("failure_message", result.failureMessage)
                        .put("analysis_outcome", result.analysisOutcome)
                        .put("video", result.video.toString())
                        .put("name", result.name).put("task", result.task.name()).put("identity", result.identity)
                        .put("finishedAt", result.finishedAt).put("stopped", result.stopped).put("failed", result.failed)
                        .put("viewed", result.viewed).put("completed", result.completed).put("total", result.total));
            }
        } catch (JSONException ignored) {
            return;
        }
        homeTasks.edit().putString("unread", saved.toString()).apply();
    }

    private void addResult(Result result) {
        for (Result previous : taskHistory) {
            if (previous.video.equals(result.video)
                    && (previous.task == result.task || (!result.failed && result.task == VideoSession.Task.TRANSCRIPT))) {
                previous.viewed = true;
            }
        }
        taskHistory.add(0, result);
        if (taskHistory.size() > TASK_HISTORY_LIMIT) taskHistory.remove(TASK_HISTORY_LIMIT);
        saveResults();
    }

    private void changed(String message) {
        VideoTaskCheckpoint task = session.taskCheckpoint;
        boolean startingCheckpoint = session.busy && task != null && task.identity != null && recovery != task;
        if (startingCheckpoint) {
            recovery = task;
            savedRecognitionCount = task.recognized.size();
            saveRecovery();
        }
        if (session.busy && !serviceRequested) {
            serviceRequested = true;
            try {
                context.startForegroundService(new Intent(context, VideoWorkService.class));
            } catch (RuntimeException ex) {
                serviceRequested = false;
                stopBackgroundWork("task.background_failed");
                return;
            }
        }
        if (session.busy) {
            if (startingCheckpoint) {
                saveCheckpoint();
            } else if (!checkpointPending) {
                checkpointPending = true;
                main.postDelayed(checkpoint, 2_000);
            }
        } else if (session.finishedTask == null) {
            saveCheckpoint();
        }
        if (session.finishedTask != null) {
            int count = session.completedCues().size();
            Result result = new Result(session.videoUri(), session.videoName, session.finishedTask,
                    session.identity(), System.currentTimeMillis(), false, false, count, count,
                    session.taskTiming.snapshot(), session.taskDiagnostics(false));
            session.finishedTask = null;
            if (result.task == VideoSession.Task.TRANSLATION) {
                saveTranslationResult(result, session.completedTarget(), task);
                addResult(result);
            } else {
                saveTranscriptResult(result, task);
            }
            message = UiText.label("task.saving");
        }
        if (session.unsuccessfulTask != null) {
            boolean incompleteAnalysis = !session.analysisOutcome.isEmpty()
                    && session.unsuccessfulTask == VideoSession.Task.TRANSLATION;
            Result result = new Result(session.videoUri(), session.videoName, session.unsuccessfulTask,
                    session.identity(), System.currentTimeMillis(), false, true,
                    incompleteAnalysis ? session.analysisSavedTranslations : 0,
                    incompleteAnalysis ? session.analysisTranslationTotal : 0,
                    session.taskTiming.snapshot(), session.taskDiagnostics(false));
            result.failureMessage = session.failureMessage();
            if (incompleteAnalysis) result.analysisOutcome = session.analysisOutcome;
            addResult(result);
            session.unsuccessfulTask = null;
        }
        if (!session.busy && session.transcriptReview == null) {
            if (UiText.label("task.transcript_kept").equals(message)) clearRecovery(task);
            session.taskCheckpoint = null;
        }
        if (message != null) lastStatus = message;
        VideoWorkService.refresh();
        if (observer != null) observer.accept(message);
    }

    private void saveCheckpoint() {
        main.removeCallbacks(checkpoint);
        checkpointPending = false;
        if (recovery != null && recovery == session.taskCheckpoint
                && savedRecognitionCount != recovery.recognized.size()) {
            savedRecognitionCount = recovery.recognized.size();
            saveRecovery();
        }
        if (!session.hasTranscriptPreview() && session.videoUri() != null && !session.videoUri().equals(transcriptMutation)
                && savedVersion != session.transcriptVersion()) {
            savedVersion = session.transcriptVersion();
            store.checkpoint(session);
        }
        // Translation progress may be reported only every N cues. Keep checking
        // independently so successful cues are saved even between those reports.
        if (session.busy) {
            checkpointPending = true;
            main.postDelayed(checkpoint, 2_000);
        }
    }

    void serviceStopped() {
        serviceRequested = false;
        if (pauseReview != null) pauseReview.run();
        if (session.busy) {
            stopBackgroundWork("task.background_stopped");
        }
        releaseIfIdle();
    }

    void cancelWork(String message) {
        cancelWork(message, true);
    }

    void stopBackgroundWork(String reasonKey) {
        if (pauseReview != null) {
            pauseReview.run();
            if (!session.busy) return;
        }
        cancelWork(UiText.label(reasonKey), false);
    }

    private void cancelWork(String message, boolean showTranslationSummary) {
        VideoSession.Task task = session.runningTask;
        Uri video = session.videoUri();
        String target = session.runningTranslationTarget();
        VideoTaskCheckpoint current = session.taskCheckpoint;
        if (showTranslationSummary) clearRecovery(current);
        else saveCheckpoint();
        session.cancel();
        if (task != null && video != null) {
            Result result = new Result(video, session.videoName, task, session.identity(),
                    System.currentTimeMillis(), true, false, 0, 0, session.taskTiming.snapshot(), session.taskDiagnostics(false));
            if (task == VideoSession.Task.TRANSLATION && target != null) saveTranslationResult(result, target, null);
            addResult(result);
            if (showTranslationSummary && task == VideoSession.Task.TRANSLATION) message = result.translationStatus();
        }
        changed(message);
    }

    private void saveTranscriptResult(Result result, VideoTaskCheckpoint task) {
        if (result.identity == null) {
            addResult(result);
            return;
        }
        savedVersion = session.transcriptVersion();
        pendingTranscriptResults++;
        store.save(result.video, result.identity, 0, session, false, snapshot -> {
            pendingTranscriptResults--;
            if (snapshot != null) addResult(result);
            else if (result.video.equals(session.videoUri())) savedVersion = -1;
            finishSavingResult(result, task, snapshot);
        });
    }

    private void finishSavingResult(Result result, VideoTaskCheckpoint task, PlaybackSessionStore.Snapshot snapshot) {
        if (snapshot != null) clearRecovery(task);
        if (!result.stopped) {
            String message = UiText.label(snapshot == null ? "task.save_failed"
                    : result.task == VideoSession.Task.TRANSCRIPT ? "task.asr_ready" : "task.translation_done");
            if (!session.busy && result.video.equals(session.videoUri())
                    && (snapshot == null || (!taskHistory.isEmpty() && taskHistory.get(0) == result))) {
                lastStatus = message;
                if (observer != null) observer.accept(message);
            } else if (observer != null) {
                observer.accept(null);
            }
            if (snapshot != null && taskHistory.contains(result)) VideoWorkService.showResult(context, result);
        }
        VideoWorkService.refresh();
        releaseIfIdle();
    }

    private void saveTranslationResult(Result result, String target, VideoTaskCheckpoint task) {
        main.removeCallbacks(checkpoint);
        checkpointPending = false;
        if (result.identity == null) {
            result.translationSaved = false;
            return;
        }
        long version = session.transcriptVersion();
        savedVersion = version;
        result.savingTranslation = true;
        pendingTranslationCheckpoints++;
        store.save(result.video, result.identity, 0, session, false, snapshot -> {
            pendingTranslationCheckpoints--;
            result.savingTranslation = false;
            result.translationSaved = snapshot != null;
            if (snapshot == null && result.video.equals(session.videoUri()) && savedVersion == version) {
                savedVersion = -1;
            }
            if (taskHistory.contains(result)) {
                if (result.stopped && snapshot != null && target.equals(snapshot.target)) {
                    result.total = snapshot.cues.size();
                    result.completed = (int) snapshot.cues.stream().filter(TranscriptCue::hasTranslation).count();
                }
                saveResults();
                boolean latestStop = result.stopped && result.completed > 0 && !session.busy
                        && UiText.brief(UiText.label("task.stopped")).equals(lastStatus) && taskHistory.get(0) == result
                        && result.video.equals(session.videoUri());
                if (latestStop) lastStatus = result.translationStatus();
                if (observer != null) observer.accept(latestStop ? lastStatus : null);
            }
            finishSavingResult(result, task, snapshot);
        });
    }

    private void releaseIfIdle() {
        if (instance != this || observer != null || session.busy || serviceRequested
                || models.pending() || transcriptMutation != null || savingResult()) return;
        // The last observer can detach between the file commit and the UI callback.
        WhisperTransfer.Result result = models.whisper.takeImportResult();
        if (result != null) {
            String key = result == WhisperTransfer.Result.INSTALLED ? "models.added_ready" : "lid.failed";
            android.widget.Toast.makeText(context, new InterfaceLanguages(context).text(key),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
        main.removeCallbacksAndMessages(null);
        session.close();
        store.close();
        if (instance == this) instance = null;
    }
}
