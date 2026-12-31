package com.aiplayer.android;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.ui.PlayerView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

@UnstableApi
final class StreamingCaptions implements Player.Listener, StreamingPcmRenderers.Listener {
    private static final long CAPTION_GRACE_MS = 3_000;
    private static final int MAX_PENDING_AUDIO = 5;
    private static final int MAX_TRANSLATION_BATCH = 12;

    private final MainActivity activity;
    private final AppSettings settings;
    private final OriginalAudioCaptionGenerator recognition;
    private TelegramRecognition telegram;

    void useTelegramRecognition(TelegramRecognition session) {
        telegram = session;
        sourceOverride = session.configured;
        if (!sourceOverride.equals(session.source)) session.prepareSource(sourceOverride);
        source = sourceOverride;
        languages.setLanguages(source, settings.targetLanguage);
    }
    private final OfflineModels models;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayList<TranscriptCue> cues = new ArrayList<>();
    private final CueTimeline timeline = new CueTimeline(cues);
    private final ArrayDeque<Audio> pending = new ArrayDeque<>();
    private final java.util.NavigableMap<Long, Long> recognizedAudio = new java.util.TreeMap<>();
    private final LinearLayout controls;
    private final Button subtitleButton;
    private final PlaybackLanguageLabel languages;
    private final Button voiceButton;
    private final TextView status;
    private final Button chooseLanguage;
    private View preloadControls;
    private final ArrayList<TextView> overlays = new ArrayList<>();
    private final Runnable tick = this::tick;

    private volatile int capture;
    private volatile boolean closed;
    private int generation;
    private ExoPlayer player;
    private ExoPlayer preview;
    private ExoPlayer playbackPreview;
    private volatile boolean previewCaptures;
    private boolean secureTranscript;
    private Runnable startVideo;
    private Runnable stopWatchingHeadphones;
    private boolean headphonesRemoved;
    private long preloadStart;
    private long preloadEnd;
    private long preloadDeadline;
    private long preloadProgress;
    private long preloadProgressAt;
    private long outputTarget = Long.MIN_VALUE;
    private long outputStart;
    private long outputSpeechRevision;
    private boolean outputIncludesVoice;
    private boolean outputTranslationPending;
    private long outputBlockingAt;
    private BufferedCueSpeech.Line outputMissingVoice;
    private boolean wholeVideoPreload;
    private boolean wholeRecognitionComplete;
    private boolean releasingRecognition;
    private boolean translationWaitingForMemory;
    private boolean usingM2m;
    private long nextMemoryCheck;
    private boolean memoryAllowsTranslation = true;
    private boolean allowConcurrentReads;
    private boolean recognitionBehind;
    private boolean liveFallbackAnchored;
    private final BufferedCueSpeech bufferedVoice;
    private long recognitionThrough;
    private long queuedThrough;
    private long periodBaseMs;
    private boolean started;
    private boolean recognitionFailed;
    private boolean recognitionBusy;
    private long translationRetry;
    private TranslationClient translator;
    private boolean translationBusy;
    private boolean translationModelPreparing;
    private int untranslatedCount;
    private CueSpeech speech;
    private String source;
    private String sourceOverride;
    private String offeredLanguage;
    private boolean probing;
    private boolean probeBusy;
    private int probeAttempts;
    private String probeHint;
    private String trackId;
    private LanguageSample sample;
    private android.app.AlertDialog sourceDialog;
    private String model;
    private String modelIssue;
    private String translationIssue;
    private String voiceIssue;
    private TranscriptCue voiceIssueCue;
    private android.widget.BaseAdapter transcriptRows;
    private List<TranscriptCue> transcriptSnapshot = List.of();
    private boolean transcriptRefreshPending;
    private boolean transcriptStructureChanged;
    private final Runnable refreshTranscriptRows = () -> {
        transcriptRefreshPending = false;
        if (transcriptRows != null) {
            if (transcriptStructureChanged) transcriptSnapshot = new ArrayList<>(cues);
            transcriptStructureChanged = false;
            transcriptRows.notifyDataSetChanged();
        }
    };
    private android.app.AlertDialog transcriptDialog;
    private CueTimeline.Mode subtitles;
    private CueTimeline.Mode voice = CueTimeline.Mode.OFF;
    private boolean skippedSubtitleMode;
    private boolean skippedVoiceMode;

    private static final class Audio {
        final int generation;
        final byte[] pcm;
        final int rate;
        final long startMs;

        Audio(int generation, byte[] pcm, int rate, long startMs) {
            this.generation = generation;
            this.pcm = pcm;
            this.rate = rate;
            this.startMs = startMs;
        }

        long endMs() { return startMs + pcm.length / 2L * 1000 / rate; }
    }

    StreamingCaptions(MainActivity activity, AppSettings settings, OriginalAudioCaptionGenerator recognition,
                      OfflineModels models) {
        this.activity = activity;
        this.settings = settings;
        this.recognition = recognition;
        this.models = models;
        bufferedVoice = new BufferedCueSpeech(activity, this::updateVolume,
                cue -> player != null && player.isPlaying() && timeline.at(player.getCurrentPosition()) == cue,
                () -> player.getCurrentPosition());
        subtitles = settings.automaticCaptionBuffer ? CueTimeline.Mode.SOURCE : CueTimeline.Mode.OFF;
        source = settings.sourceLanguage;
        languages = new PlaybackLanguageLabel(activity, settings);
        languages.setLanguages(source, settings.targetLanguage);

        controls = WebVideoDialogLayout.column(activity);
        subtitleButton = modeButton(R.drawable.ic_control_captions, () -> cycleMode(false));
        voiceButton = modeButton(R.drawable.ic_control_voice, () -> cycleMode(true));
        status = new TextView(activity);
        WebVideoDialogLayout.add(controls, status, 4);
        chooseLanguage = WebVideoDialogLayout.button(activity, settings,
                activity.ui("transcript.source_language"), false, this::showSourceLanguage);
        WebVideoDialogLayout.add(controls, chooseLanguage, 4);
        modeLabels();
        updateStatus(null);
    }

    private Button modeButton(int icon, Runnable run) {
        Button button = WebVideoDialogLayout.button(activity, settings, "", false, run);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setTextColor(android.graphics.Color.WHITE);
        var image = activity.getDrawable(icon).mutate();
        image.setTint(android.graphics.Color.WHITE);
        int size = WebVideoDialogLayout.dp(activity, 20);
        image.setBounds(0, 0, size, size);
        button.setCompoundDrawablesRelative(image, null, null, null);
        button.setCompoundDrawablePadding(WebVideoDialogLayout.dp(activity, 6));
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x44FFFFFF), modeBackground(),
                new android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)));
        return button;
    }

    private android.graphics.drawable.Drawable modeBackground() {
        var background = new android.graphics.drawable.StateListDrawable();
        background.addState(new int[]{android.R.attr.state_selected},
                new android.graphics.drawable.ColorDrawable(
                        PlayerAppearance.color(activity, androidx.appcompat.R.attr.colorPrimary)));
        return background;
    }

    View subtitleControl() { return subtitleButton; }
    PlaybackLanguageLabel languageLabel() { return languages; }

    void updateLanguageVisibility() {
        languages.updateVisibility(player, player != null && player.getCurrentMediaItem() != null
                && player.getPlayerError() == null, startVideo != null);
    }
    View voiceControl() { return voiceButton; }

    void setPreloadControls(View controls) {
        preloadControls = controls;
        preloadControls.setVisibility(View.GONE);
    }

    void playWithoutPreload() {
        headphonesRemoved = false;
        if (preview != null && needsTranslation() && translationBusy) {
            playAfterPreloadIssue(activity.ui("player.buffer_translation_pending_playback"));
        } else {
            finishPreload(true);
        }
    }

    void setOverlayClearance(int pixels) {
        for (TextView caption : overlays) {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) caption.getLayoutParams();
            if (params.bottomMargin == pixels) continue;
            params.bottomMargin = pixels;
            caption.setLayoutParams(params);
        }
    }

    View controls() { return controls; }

    List<TranscriptCue> snapshotCues() {
        List<TranscriptCue> snapshot = new ArrayList<>(cues.size());
        for (TranscriptCue cue : cues) snapshot.add(cue.copy());
        return snapshot;
    }
    void secureTranscript() { secureTranscript = true; }

    void attach(ExoPlayer player, PlayerView view) {
        this.player = player;
        player.setVolume(settings.sourceVolume / 100f);
        player.addListener(this);
        attachOverlay(view);
        stopWatchingHeadphones = VideoPlayback.onHeadphonesRemoved(activity, this::headphonesRemoved);
        refreshModel();
        main.post(tick);
    }

    // The video still loads, but waits for the user instead of starting on the loudspeaker.
    void headphonesRemoved() {
        headphonesRemoved = true;
    }

    void attachOverlay(PlayerView view) {
        FrameLayout frame = view.getOverlayFrameLayout();
        if (frame == null) return;
        TextView caption = activity.createSubtitleView();
        caption.setVisibility(View.GONE);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        params.setMargins(8, 0, 8, WebVideoDialogLayout.dp(activity, 46));
        frame.addView(caption, params);
        overlays.add(caption);
    }

    void detachOverlay(PlayerView view) {
        FrameLayout frame = view.getOverlayFrameLayout();
        overlays.removeIf(caption -> {
            if (caption.getParent() != frame || frame == null) return false;
            frame.removeView(caption);
            return true;
        });
    }

    private boolean foreground = true;
    private long backgroundSince;

    void setForeground(boolean visible) {
        if (foreground == visible || closed) return;
        foreground = visible;
        if (!visible) {
            backgroundSince = SystemClock.elapsedRealtime();
            main.removeCallbacks(tick);
            player.pause();
            if (preview != null) preview.pause();
            if (playbackPreview != null) playbackPreview.pause();
        } else {
            if (preview != null) {
                long backgroundTime = SystemClock.elapsedRealtime() - backgroundSince;
                preloadDeadline += backgroundTime;
                preloadProgressAt += backgroundTime;
                preview.play();
            }
            main.post(tick);
        }
    }

    void start(Supplier<MediaSource> source, long position, boolean allowConcurrentReads, Runnable play) {
        if (closed) return;
        this.allowConcurrentReads = allowConcurrentReads;
        warmSpeechFallback();
        if (started) {
            // Each instance owns one video. A retry can replace its transport or open the cached file.
            finishPreload(false);
            releasePlaybackPreview();
            invalidateWork();
            player.pause();
            player.stop();
        }
        refreshModel();
        wholeVideoPreload = settings.captionPrebufferSeconds == CaptionBufferReadiness.WHOLE_VIDEO;
        boolean preload = settings.automaticCaptionBuffer
                && settings.captionPrebufferSeconds != 0 && wantsRecognition()
                && (model != null || "auto".equals(this.source));
        started = true;
        startVideo = () -> {
            player.setMediaSource(source.get(), position > 0 ? position : C.TIME_UNSET);
            player.prepare();
            if (foreground && !headphonesRemoved) play.run();
        };
        if (!preload) {
            finishPreload(true);
            return;
        }

        preloadStart = wholeVideoPreload ? 0 : position;
        long timedBuffer = CaptionBufferReadiness.timedBufferMs(settings.captionPrebufferSeconds);
        preloadEnd = preloadStart + timedBuffer;
        resetPreloadProgress();
        periodBaseMs = 0;
        updateCapture();
        if (preloadControls != null) preloadControls.setVisibility(View.VISIBLE);
        updateLanguageVisibility();
        var loadControl = new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(1_500, 3_500, 400, 800).build();
        StreamingPcmRenderers.Listener previewCapture = new StreamingPcmRenderers.Listener() {
            @Override public int captureGeneration() { return previewCaptures ? capture : 0; }
            @Override public void pcm(int generation, byte[] mono, int rate, long startUs) {
                StreamingCaptions.this.pcm(generation, mono, rate, startUs);
            }
        };
        previewCaptures = true;
        preview = new ExoPlayer.Builder(activity, new StreamingPcmRenderers(activity, previewCapture))
                .setLoadControl(loadControl).build();
        preview.setTrackSelectionParameters(preview.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
        preview.setVolume(0);
        preview.setPlaybackSpeed(3f);
        ExoPlayer preparing = preview;
        preview.addListener(new Player.Listener() {
            @Override public void onTracksChanged(Tracks tracks) {
                if (preview == preparing) detectLanguage(tracks);
            }
            @Override public void onPlayerError(androidx.media3.common.PlaybackException error) {
                // Release outside the player's listener dispatch and ignore a superseded preview.
                main.post(() -> {
                    if (preview == preparing) finishPreload(true);
                    if (playbackPreview == preparing) releasePlaybackPreview();
                });
            }
        });
        preview.setMediaSource(source.get(), preloadStart > 0 ? preloadStart : C.TIME_UNSET);
        preview.prepare();
        preview.play();
    }

    private void resetPreloadProgress() {
        recognitionThrough = preloadStart;
        queuedThrough = preloadStart;
        preloadProgress = preloadStart;
        preloadProgressAt = SystemClock.elapsedRealtime();
        preloadDeadline = preloadProgressAt
                + CaptionBufferReadiness.timedBufferMs(settings.captionPrebufferSeconds) + 10_000;
    }

    private void restartPreloadForLanguageChange() {
        if (preview.getCurrentPosition() > preloadStart) {
            if (preview.isCurrentMediaItemSeekable()) {
                preview.seekTo(preloadStart);
            } else {
                preloadStart = preview.getCurrentPosition();
                preloadEnd = preloadStart
                        + CaptionBufferReadiness.timedBufferMs(settings.captionPrebufferSeconds);
            }
        }
        resetPreloadProgress();
    }

    private void finishPreload(boolean play) {
        if (preview != null) {
            ExoPlayer preparing = preview;
            preview = null;
            if (play && !closed && allowConcurrentReads && !wholeVideoPreload && preparing.getDuration() > 0
                    && !preparing.isCurrentMediaItemLive() && preparing.getPlayerError() == null
                    && preparing.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_AUDIO)) {
                playbackPreview = preparing;
                preparing.pause();
            } else {
                previewCaptures = false;
                preparing.release();
            }
            bufferedVoice.stopPreparing();
        }
        if (preloadControls != null) preloadControls.setVisibility(View.GONE);
        Runnable start = startVideo;
        startVideo = null;
        if (play && start != null && !closed) {
            warmSpeechFallback();
            start.run();
        }
        updateLanguageVisibility();
    }

    private void releasePlaybackPreview() {
        if (playbackPreview == null) return;
        ExoPlayer preparing = playbackPreview;
        playbackPreview = null;
        previewCaptures = false;
        preparing.release();
    }

    private void updatePlaybackPreview(long position) {
        if (playbackPreview == null) return;
        updatePeriodBase(playbackPreview);
        long horizon = Math.min(playbackPreview.getDuration(), position
                + CaptionBufferReadiness.playbackBufferMs(settings.captionPrebufferSeconds));
        boolean prepare = player.isPlaying() && wantsRecognition() && capture != 0
                && queuedThrough < horizon && pending.size() < MAX_PENDING_AUDIO - 2
                && playbackPreview.getPlaybackState() != Player.STATE_ENDED;
        playbackPreview.setPlayWhenReady(prepare);
    }

    private void seekPlaybackPreview(long position) {
        if (playbackPreview == null) return;
        playbackPreview.pause();
        queuedThrough = position;
        playbackPreview.seekTo(position);
    }

    private void tick() {
        if (closed || !foreground) return;
        if (preview != null) updatePreload();
        if (preview == null) {
            long position = player.getCurrentPosition();
            updatePlaybackPreview(position);
            showAt(position);
        }
        if (needsTranslation()) {
            translate(preview == null ? player.getCurrentPosition() : preloadStart);
        }
        if (preview == null) {
            String message = playbackStatus();
            String progress = playbackProgress();
            updateStatus(progress == null ? message : message == null ? progress : progress + "\n" + message);
        }
        main.postDelayed(tick, 100);
    }

    private String playbackProgress() {
        long duration = player.getDuration();
        long position = player.getCurrentPosition();
        if (!settings.automaticCaptionBuffer || settings.captionPrebufferSeconds == 0
                || !player.getPlayWhenReady() || !wantsRecognition() || duration <= position) return null;
        boolean whole = wholeVideoPreload && !player.isCurrentMediaItemLive();
        long start = whole ? 0 : position;
        long horizon = whole ? duration : Math.min(duration,
                position + CaptionBufferReadiness.playbackBufferMs(settings.captionPrebufferSeconds));
        var coverage = recognizedAudio.floorEntry(start + 2);
        long recognizedEnd = coverage == null ? start : Math.max(start, coverage.getValue());
        boolean voiceEnabled = voice != CueTimeline.Mode.OFF && settings.dubbingVolume > 0;
        CaptionBufferReadiness readiness = CaptionBufferReadiness.evaluate(start, horizon, recognizedEnd,
                cues, timeline, needsTranslation(), cue -> !voiceEnabled
                        || cue.startMs < position - BufferedCueSpeech.START_TOLERANCE_MS
                        || bufferedVoice.hasPrepared(bufferedLine(cue)));
        if (!whole) return activity.ui("player.buffer_playback", "seconds",
                Long.toString((readiness.readyThrough - start) / 1000));
        if (readiness.readyThrough >= horizon) return activity.ui("player.buffer_whole_video_complete");
        return activity.ui("player.buffer_whole_video_buffered", "ready",
                SavedVideosDialog.formatPosition(readiness.readyThrough), "total",
                SavedVideosDialog.formatPosition(horizon));
    }

    private String playbackStatus() {
        if (!wantsRecognition()) return null;
        if (translationWaitingForMemory && needsTranslation()) {
            return activity.ui("player.streaming_translation_waiting_memory");
        }
        if (recognitionBehind && player.isPlaying()) {
            return activity.ui("player.buffer_recognition_behind");
        }
        TranscriptCue cue = timeline.at(player.getCurrentPosition());
        if (cue == null) {
            if (modelIssue != null) return modelIssue;
            return player.isPlaying() && recognitionBusy ? activity.ui("player.buffer_recognizing") : null;
        }
        if (needsTranslation() && !cue.hasTranslation()) {
            if (translationIssue != null) return translationIssue;
            if (player.isPlaying() && translationBusy) return activity.ui(translationModelPreparing
                    ? "player.buffer_translation_model_preparing" : "player.buffer_translating");
        }
        return voice != CueTimeline.Mode.OFF && settings.dubbingVolume > 0 && cue == voiceIssueCue
                ? voiceIssue : null;
    }

    private void playAfterPreloadIssue(String message) {
        android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_LONG).show();
        finishPreload(true);
    }

    private void updatePreload() {
        updatePeriodBase(preview);
        long duration = preview.getDuration();
        boolean live = preview.isCurrentMediaItemLive();
        boolean whole = wholeVideoPreload && duration > 0 && !live;
        if (wholeVideoPreload && live && !liveFallbackAnchored
                && preview.getPlaybackState() == Player.STATE_READY) {
            liveFallbackAnchored = true;
            preloadStart = preview.getCurrentPosition();
            preloadEnd = preloadStart + CaptionBufferReadiness.timedBufferMs(settings.captionPrebufferSeconds);
        }
        long target = whole ? duration : duration > 0 && !live ? Math.min(preloadEnd, duration) : preloadEnd;
        boolean ended = preview.getPlaybackState() == Player.STATE_ENDED
                && !recognitionBusy && pending.isEmpty();
        if (conserveMemory() && whole && !wholeRecognitionComplete && !recognitionFailed
                && model != null && !recognitionBusy && pending.isEmpty()
                && (ended || recognitionThrough >= target)) {
            wholeRecognitionComplete = true;
            updateCapture();
            if (telegram == null) {
                releasingRecognition = true;
                recognition.releaseCachedModel(() -> main.post(() -> releasingRecognition = false));
            }
            preloadProgress = preloadStart;
            preloadProgressAt = SystemClock.elapsedRealtime();
        }
        boolean prepareVoice = !conserveMemory() || !whole;
        scanPreloadOutput(target, prepareVoice);
        long progress = conserveMemory() && whole && !wholeRecognitionComplete
                ? recognitionThrough : Math.min(recognitionThrough, outputBlockingAt);
        boolean waitingForTranslation = outputTranslationPending;
        BufferedCueSpeech.Line missingVoice = outputMissingVoice;
        if (prepareVoice && missingVoice != null && bufferedVoice.canPrepare(preloadStart, target, whole)) {
            bufferedVoice.prepare(missingVoice);
        }
        String speechFailure = missingVoice == null ? null : bufferedVoice.issueFor(missingVoice);
        if (speechFailure != null || (missingVoice != null && bufferedVoice.limitReached())) {
            playAfterPreloadIssue(activity.ui(speechFailure == null
                    ? "player.buffer_speech_cache_limit" : speechFailure));
            return;
        }
        boolean waitingForOutput = waitingForTranslation || missingVoice != null;
        boolean noAudio = !preview.getCurrentTracks().isEmpty()
                && !preview.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_AUDIO);
        if (waitingForTranslation && translationWaitingForMemory && (ended || recognitionThrough >= target)) {
            playAfterPreloadIssue(activity.ui("player.streaming_translation_waiting_memory"));
            return;
        }
        if ((!wholeVideoPreload && preview.isCurrentMediaItemLive()) || noAudio || recognitionFailed || !wantsRecognition()
                || (model == null && !probing && !preview.getCurrentTracks().isEmpty())
                || (progress >= target && !waitingForOutput)
                || (ended && !waitingForOutput)
                || (!whole && SystemClock.elapsedRealtime() >= preloadDeadline)) {
            if (modelIssue != null && (recognitionFailed || model == null)) playAfterPreloadIssue(modelIssue);
            else if (waitingForTranslation) playAfterPreloadIssue(translationIssue == null
                    ? activity.ui("player.buffer_translation_pending_playback") : translationIssue);
            else finishPreload(true);
            return;
        }
        if (whole) {
            long now = SystemClock.elapsedRealtime();
            if (progress > preloadProgress) {
                preloadProgress = progress;
                preloadProgressAt = now;
            }
            if (now - preloadProgressAt >= CaptionBufferReadiness.STALL_TIMEOUT_MS) {
                String issue = waitingForTranslation
                        ? (translationModelPreparing ? "player.buffer_translation_pending_playback"
                                : "player.buffer_translation_failed")
                        : missingVoice != null ? "player.buffer_speech_failed" : "player.buffer_asr_failed";
                playAfterPreloadIssue(activity.ui(issue));
                return;
            }
        }
        if (pending.size() >= MAX_PENDING_AUDIO - 2 || queuedThrough >= target) preview.pause();
        else if (preview.getPlaybackState() != Player.STATE_ENDED) preview.play();
        String message = whole
                ? activity.ui("player.buffer_whole_video_progress", "ready",
                        SavedVideosDialog.formatPosition(progress), "total",
                        SavedVideosDialog.formatPosition(target))
                : activity.ui("player.stream_preparing_captions", "seconds",
                        Long.toString(Math.max(0, progress - preloadStart) / 1000));
        if (waitingForTranslation && translationBusy) {
            message += "\n" + activity.ui(translationModelPreparing
                    ? "player.buffer_translation_model_preparing" : "player.buffer_translating");
        }
        if (wholeVideoPreload && !whole && (preview.isCurrentMediaItemLive()
                || preview.getPlaybackState() == Player.STATE_READY)) {
            message += "\n" + activity.ui("player.buffer_whole_video_fallback");
        }
        status.setText(message);
        status.setVisibility(View.VISIBLE);
    }

    private void scanPreloadOutput(long target, boolean includeVoice) {
        long speechRevision = bufferedVoice.revision();
        if (outputTarget == target && outputStart == preloadStart
                && outputSpeechRevision == speechRevision && outputIncludesVoice == includeVoice) return;
        outputTarget = target;
        outputStart = preloadStart;
        outputSpeechRevision = speechRevision;
        outputIncludesVoice = includeVoice;
        outputBlockingAt = target;
        outputTranslationPending = false;
        outputMissingVoice = null;
        boolean translate = needsTranslation();
        boolean prepareVoice = includeVoice && voice != CueTimeline.Mode.OFF && settings.dubbingVolume > 0;
        for (int i = timeline.firstEndingAfter(preloadStart); i < cues.size(); i++) {
            TranscriptCue cue = cues.get(i);
            if (cue.startMs >= target) break;
            if (cue.endMs <= preloadStart || TextChecks.isBlank(cue.sourceText)) continue;
            if (translate && !cue.hasTranslation()) {
                outputTranslationPending = true;
                outputBlockingAt = Math.min(outputBlockingAt, Math.max(preloadStart, cue.startMs));
            }
            if (prepareVoice && outputMissingVoice == null
                    && cue.startMs >= preloadStart - BufferedCueSpeech.START_TOLERANCE_MS) {
                BufferedCueSpeech.Line line = bufferedLine(cue);
                if (line != null && !bufferedVoice.hasPrepared(line)) {
                    outputMissingVoice = line;
                    outputBlockingAt = Math.min(outputBlockingAt, Math.max(preloadStart, cue.startMs));
                }
            }
            if (outputTranslationPending && (!prepareVoice || outputMissingVoice != null)) break;
        }
    }

    private BufferedCueSpeech.Line bufferedLine(TranscriptCue cue) {
        String text = voice.text(cue);
        if (TextChecks.isBlank(text)) return null;
        String language = voice.speechLanguage(cue, source, settings.targetLanguage);
        return language == null ? null : new BufferedCueSpeech.Line(
                cue, text, language, AppSettings.voice(activity, java.util.Locale.forLanguageTag(language).getLanguage()),
                AppSettings.voicePreference(activity));
    }

    private void showAt(long position) {
        if (playbackPreview == null) updatePeriodBase(player);
        TranscriptCue current = timeline.at(position);
        TranscriptCue display = current;
        if (display == null) {
            TranscriptCue previous = null;
            int index = timeline.firstEndingAfter(Math.max(0, position - CAPTION_GRACE_MS));
            while (index < cues.size() && cues.get(index).startMs <= position) previous = cues.get(index++);
            display = previous;
        }
        boolean showOriginal = display != null && (subtitles == CueTimeline.Mode.SOURCE
                || (subtitles == CueTimeline.Mode.TRANSLATION && !display.hasTranslation()));
        String subtitle = showOriginal
                ? display.sourceSubtitle(position, source)
                : subtitles == CueTimeline.Mode.TRANSLATION && display != null
                    ? display.translatedSubtitle(position, subtitles.speechLanguage(display, source, settings.targetLanguage)) : subtitles.text(display);
        for (TextView overlay : overlays) {
            if (!TextUtils.equals(overlay.getText(), subtitle)) overlay.setText(subtitle);
            overlay.setVisibility(subtitle.isEmpty() ? View.GONE : View.VISIBLE);
        }

        boolean speakingEnabled = player.isPlaying() && settings.dubbingVolume > 0
                && voice != CueTimeline.Mode.OFF;
        BufferedCueSpeech.Line line = speakingEnabled ? bufferedLine(current) : null;
        if (speakingEnabled) {
            prepareUpcomingVoice(position);
        }
        if (speakingEnabled) warmSpeechFallback();
        if (!bufferedVoice.playWithFallback(line, position, settings.dubbingVolume / 100f, speech)) {
            showVoiceIssue(activity.ui("voice.unavailable"));
        }
    }

    private void prepareUpcomingVoice(long position) {
        long horizon = position + CaptionBufferReadiness.playbackBufferMs(settings.captionPrebufferSeconds);
        if (!bufferedVoice.canPrepare(position, horizon, wholeVideoPreload && !conserveMemory())) return;
        for (int i = timeline.firstEndingAfter(position); i < cues.size(); i++) {
            TranscriptCue cue = cues.get(i);
            if (cue.startMs >= horizon) break;
            if (cue.startMs < position - BufferedCueSpeech.START_TOLERANCE_MS) continue;
            BufferedCueSpeech.Line line = bufferedLine(cue);
            if (line != null && bufferedVoice.prepare(line)) break;
        }
    }

    private void warmSpeechFallback() {
        if (voice != CueTimeline.Mode.OFF && speech == null) {
            speech = new CueSpeech(activity, this::showVoiceIssue, this::updateVolume);
        }
    }

    private void showVoiceIssue(String message) {
        voiceIssue = message;
        voiceIssueCue = timeline.at(player.getCurrentPosition());
    }

    private void updatePeriodBase(ExoPlayer active) {
        var timeline = active.getCurrentTimeline();
        if (!timeline.isEmpty()) {
            periodBaseMs = timeline.getPeriod(active.getCurrentPeriodIndex(), new androidx.media3.common.Timeline.Period())
                    .getPositionInWindowMs();
        }
    }

    private void updateVolume() {
        if (player != null) player.setVolume((bufferedVoice.isSpeaking() || (speech != null && speech.isSpeaking()))
                && player.isPlaying() ? 0f : settings.sourceVolume / 100f);
    }

    @Override public int captureGeneration() { return previewCaptures ? 0 : capture; }

    @Override public void pcm(int generation, byte[] mono, int rate, long startUs) {
        if (generation == 0 || closed || generation != capture) return;
        main.post(() -> {
            if (closed || capture != generation || (model == null && !probing)) return;
            long startMs = Math.max(0, startUs / 1000 + periodBaseMs);
            Audio audio = new Audio(generation, mono, rate, startMs);
            queuedThrough = Math.max(queuedThrough, audio.endMs());
            var covered = recognizedAudio.floorEntry(startMs);
            if (covered != null && covered.getValue() >= audio.endMs()) {
                if (preview != null) recognitionThrough = Math.max(recognitionThrough, audio.endMs());
                return;
            }
            if (!previewCaptures && pending.size() >= MAX_PENDING_AUDIO) {
                // Keep playback moving and prioritize audio closest to the current position.
                pending.removeFirst();
                recognitionBehind = true;
            }
            if (preview != null && pending.size() >= MAX_PENDING_AUDIO - 2) preview.pause();
            if (playbackPreview != null && pending.size() >= MAX_PENDING_AUDIO - 2) playbackPreview.pause();
            pending.addLast(audio);
            if (probing) probeAudio(audio);
            else recognize();
        });
    }

    private void probeAudio(Audio audio) {
        if (probeBusy) return;
        if (sample == null) sample = new LanguageSample();
        sample.append(audio.pcm, audio.pcm.length, audio.rate);
        if (pending.size() < 2 && audio.endMs() - audio.startMs >= 1900) return;
        LanguageSample batch = sample;
        sample = null;
        probeBusy = true;
        String hint = probeHint;
        java.util.function.Consumer<String> detected = code -> {
            if (closed || capture != audio.generation || !probing) return;
            probeBusy = false;
            if (code == null && ++probeAttempts < 3) {
                pending.clear();
                return;
            }
            probing = false;
            if (code == null) {
                recognitionFailed = true;
                modelIssue = activity.ui("player.buffer_source_required");
                updateCapture();
                return;
            }
            source = code;
            languages.setLanguages(source, settings.targetLanguage);
            refreshModel();
            recognize();
        };
        if (telegram != null) telegram.detect(batch, hint, detected);
        else SpeechLanguage.worker.execute(() -> {
            String code = SpeechLanguage.detect(activity, WhisperModel.selected(activity, models.defaults), batch, hint);
            main.post(() -> detected.accept(code));
        });
    }

    private void recognize() {
        if (recognitionBusy || model == null) return;
        if (pending.isEmpty()) {
            recognitionBehind = false;
            return;
        }
        Audio audio = pending.removeFirst();
        if (audio.generation != capture) return;
        recognitionBusy = true;
        String requestedModel = model;
        OriginalAudioCaptionGenerator.Callback callback = new OriginalAudioCaptionGenerator.Callback() {
            @Override public boolean isCancelled() { return closed || audio.generation != capture; }
            @Override public void onStatus(String status) {}
            @Override public void onCues(List<TranscriptCue> cues) {}
            @Override public void onFinished(List<TranscriptCue> result, String status) {
                main.post(() -> {
                    if (isCancelled()) return;
                    recognitionBusy = false;
                    modelIssue = null;
                    recognitionThrough = Math.max(recognitionThrough, audio.endMs());
                    markRecognized(audio.startMs, audio.endMs());
                    int previousSize = cues.size();
                    for (TranscriptCue cue : result) {
                        if (TextChecks.isBlank(cue.sourceText)) continue;
                        int index = timeline.firstEndingAfter(cue.startMs);
                        if (index < cues.size() && cues.get(index).startMs < cue.endMs) continue;
                        cues.add(index, cue);
                        timeline.extendFrom(index);
                    }
                    if (cues.size() > previousSize) {
                        untranslatedCount += cues.size() - previousSize;
                        refreshTranscript(true);
                    }
                    recognize();
                });
            }

            @Override public void onFailed(String message) {
                main.post(() -> {
                    if (isCancelled()) return;
                    recognitionBusy = false;
                    recognitionFailed = true;
                    modelIssue = activity.displayFailure(message);
                    pending.clear();
                    recognitionBehind = false;
                    updateCapture();
                });
            }
        };
        if (telegram != null) telegram.generate(audio.pcm, audio.rate, audio.startMs, source, callback);
        else recognition.generatePcm(audio.pcm, audio.rate, audio.startMs, requestedModel, callback);
    }

    private void markRecognized(long start, long end) {
        var previous = recognizedAudio.floorEntry(start);
        if (previous != null && previous.getValue() >= start - 2) {
            start = previous.getKey();
            end = Math.max(end, previous.getValue());
        }
        var next = recognizedAudio.higherEntry(start);
        while (next != null && next.getKey() <= end + 2) {
            end = Math.max(end, next.getValue());
            recognizedAudio.remove(next.getKey());
            next = recognizedAudio.higherEntry(start);
        }
        recognizedAudio.put(start, end);
    }

    private void translate(long position) {
        if (untranslatedCount == 0) {
            translationWaitingForMemory = false;
            return;
        }
        if (translationBusy || model == null
                || SystemClock.elapsedRealtime() < translationRetry) return;
        String target = settings.targetLanguage;
        if (!source.equals(target) && !canTranslate(target)) return;
        List<TranscriptCue> batch = new ArrayList<>(MAX_TRANSLATION_BATCH);
        for (int i = timeline.firstEndingAfter(position); i < cues.size() && batch.size() < MAX_TRANSLATION_BATCH; i++) {
            TranscriptCue cue = cues.get(i);
            if (cue.endMs > position && !cue.hasTranslation()) batch.add(cue);
        }
        for (int i = cues.size() - 1; i >= 0 && batch.size() < MAX_TRANSLATION_BATCH; i--) {
            TranscriptCue cue = cues.get(i);
            if (cue.endMs <= position && !cue.hasTranslation()) batch.add(cue);
        }
        if (batch.isEmpty()) return;
        if (source.equals(target)) {
            for (TranscriptCue cue : batch) cue.setTranslation(cue.sourceText, TranscriptCue.TranslationOrigin.ORIGINAL);
            untranslatedCount -= batch.size();
            refreshTranscript(false);
            return;
        }
        if (translator == null) translator = PlaybackCaptionBuffer.offlineTranslator(models, source, target);
        translator.lowMemory = !memoryAllowsTranslation;
        TranslationClient active = translator;
        List<TranscriptCue> input = new ArrayList<>();
        for (TranscriptCue cue : batch) input.add(cue.copy());
        AppSettings config = new AppSettings();
        config.sourceLanguage = source;
        config.targetLanguage = target;
        translationBusy = true;
        active.translateCues(config, input, input, new TranslationClient.Callback() {
            @Override public void onTranslated(int index, String text) {
                if (translator != active || text == null || TextChecks.isBlank(text)) return;
                TranscriptCue cue = batch.get(index);
                translationIssue = null;
                if (!cue.hasTranslation()) untranslatedCount--;
                cue.setTranslation(text, TranscriptCue.TranslationOrigin.AUTOMATIC);
                refreshTranscript(false);
            }

            @Override public void onModelPreparing(boolean preparing) {
                if (translator == active) translationModelPreparing = preparing;
            }

            @Override public void onModelUnavailable() {
                if (translator != active) return;
                String issue = activity.ui("player.buffer_translation_missing");
                translationIssue = issue;
                ExoPlayer preparing = preview;
                if (preparing != null) main.post(() -> {
                    if (preview == preparing && translator == active) {
                        playAfterPreloadIssue(issue);
                    }
                });
            }

            @Override public void onFinished(int count, String status) {
                if (translator != active) return;
                translationBusy = false;
                translationModelPreparing = false;
                if (batch.stream().anyMatch(cue -> !cue.hasTranslation())) {
                    translationRetry = SystemClock.elapsedRealtime() + 10_000;
                    if (translationIssue == null) {
                        translationIssue = TextChecks.isBlank(status)
                                ? activity.ui("player.buffer_translation_failed") : status;
                    }
                }
            }
        });
    }

    private boolean conserveMemory() {
        return settings.conserveStreamingMemory;
    }

    private boolean canTranslate(String target) {
        if (!conserveMemory()) return true;
        long now = SystemClock.elapsedRealtime();
        if (now >= nextMemoryCheck) {
            nextMemoryCheck = now + 1_000;
            if (translator == null) {
                usingM2m = PlaybackCaptionBuffer.playbackM2mModel(models, source, target) != null;
            }
            memoryAllowsTranslation = !usingM2m || hasTranslationMemory(translator != null);
        }
        if (usingM2m && preview != null && wholeVideoPreload && !preview.isCurrentMediaItemLive()
                && (preview.getDuration() > 0 || preview.getPlaybackState() != Player.STATE_READY)
                && !wholeRecognitionComplete) return false;
        if (releasingRecognition && usingM2m) return false;
        translationWaitingForMemory = !memoryAllowsTranslation
                && !TranslationFallback.enabled(activity, source, target);
        if (translationWaitingForMemory) closeTranslator();
        return !translationWaitingForMemory;
    }

    private boolean hasTranslationMemory(boolean alreadyLoaded) {
        android.app.ActivityManager manager = activity.getSystemService(android.app.ActivityManager.class);
        if (manager == null) return true;
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        manager.getMemoryInfo(memory);
        // Leave additional room for a cold ONNX load and video decoding.
        long reserve = (alreadyLoaded ? 512L : 3_072L) * 1024 * 1024;
        return !memory.lowMemory && memory.availMem >= Math.max(memory.threshold, reserve);
    }

    @Override public void onTracksChanged(Tracks tracks) {
        if (!tracks.isEmpty()) detectLanguage(tracks);
    }

    private void detectLanguage(Tracks tracks) {
        String detected = sourceOverride == null ? settings.sourceLanguage : sourceOverride;
        if ("auto".equals(detected)) {
            for (Tracks.Group group : tracks.getGroups()) {
                if (group.getType() != C.TRACK_TYPE_AUDIO || !group.isSelected()) continue;
                for (int i = 0; i < group.length; i++) {
                    Format format = group.getTrackFormat(i);
                    if (group.isTrackSelected(i)) {
                        String id = format.id + "/" + i + "/" + format.language;
                        if (!id.equals(trackId)) {
                            trackId = id;
                            probeAttempts = 0;
                            if (WhisperModel.selected(activity, models.defaults) != null) {
                                invalidateWork();
                                clearCues();
                                source = "auto";
                                languages.setLanguages(source, settings.targetLanguage);
                                refreshModel();
                            }
                        }
                        detected = activity.captionSourceLanguage(format.language);
                        probeHint = detected;
                        break;
                    }
                }
            }
            if (WhisperModel.selected(activity, models.defaults) != null) return;
            // A replacement source may omit track metadata for the same audio.
            if ("auto".equals(detected) && sourceOverride == null) return;
        }
        if (!detected.equals(source)) {
            wholeRecognitionComplete = false;
            invalidateWork();
            clearCues();
            source = detected;
            languages.setLanguages(source, settings.targetLanguage);
            if (preview != null) restartPreloadForLanguageChange();
            else seekPlaybackPreview(player.getCurrentPosition());
            refreshModel();
        }
    }

    private void refreshModel() {
        model = null;
        probing = wantsRecognition() && "auto".equals(source) && probeAttempts < 3
                && WhisperModel.selected(activity, models.defaults) != null;
        if (wantsRecognition()) {
            List<String> installed = "auto".equals(source) ? List.of() : models.vosk.availableModelKeys(source);
            if (telegram == null) model = models.defaults.playbackSpeech(source, installed);
            else {
                if (!source.equals(telegram.source) || (!installed.isEmpty() && !installed.contains(telegram.key))
                        || (installed.contains(telegram.key) && telegram.state == TelegramModelState.MISSING)) {
                    telegram.prepareSource(source);
                }
                if (!probing && installed.contains(telegram.key)) model = telegram.key;
            }
            if (model == null && !probing && VoskModelStore.downloadKey(source) != null
                    && !source.equals(offeredLanguage)) {
                String language = source;
                offeredLanguage = language;
                main.post(() -> activity.requestVosk(language,
                        () -> !closed && wantsRecognition() && language.equals(source) && model == null,
                        installedKey -> {
                            recognitionFailed = false;
                            refreshModel();
                            if (preview != null) restartPreloadForLanguageChange();
                            else if (player != null) seekPlaybackPreview(player.getCurrentPosition());
                            updateStatus(modelIssue);
                        }, () -> {
                            if (telegram != null) telegram.transferChanged();
                            String key = "vosk:" + VoskModelStore.downloadKey(language);
                            modelIssue = key.equals(models.downloads.model()) && models.downloads.active()
                                    ? activity.ui("models.download_progress", "progress", activity.languageName(language))
                                    : activity.ui("player.buffer_asr_missing");
                            updateStatus(modelIssue);
                        }));
            }
            modelIssue = probing ? activity.ui("lid.running") : model != null ? null : activity.ui("auto".equals(source)
                    ? "player.buffer_source_required" : "player.buffer_asr_missing");
        } else {
            modelIssue = null;
        }
        updateCapture();
    }

    @Override public void onPositionDiscontinuity(Player.PositionInfo old, Player.PositionInfo position, int reason) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
            invalidateWork();
            seekPlaybackPreview(position.positionMs);
            bufferedVoice.prioritizeAfterSeek(position.positionMs, timeline.at(position.positionMs));
            updateCapture();
        }
    }

    @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
        if (playWhenReady) headphonesRemoved = false;
    }

    @Override public void onIsPlayingChanged(boolean playing) {
        if (!playing) {
            if (speech != null) speech.stop();
            bufferedVoice.stopPlayback();
        }
        updateVolume();
    }

    private boolean wantsRecognition() {
        return subtitles != CueTimeline.Mode.OFF || voice != CueTimeline.Mode.OFF;
    }

    private boolean needsTranslation() {
        return subtitles == CueTimeline.Mode.TRANSLATION || voice == CueTimeline.Mode.TRANSLATION;
    }

    private void updateCapture() {
        boolean enabled = !closed && !wholeRecognitionComplete
                && (model != null || probing) && wantsRecognition() && !recognitionFailed;
        if (enabled && capture == 0) capture = ++generation;
        if (!enabled && capture != 0) {
            sample = null;
            probeBusy = false;
            if (telegram != null) telegram.cancelAudio();
            // Cancelled callbacks return before clearing the busy flag.
            capture = 0;
            pending.clear();
            recognitionBusy = false;
            recognitionBehind = false;
        }
    }

    private void modesChanged() {
        outputTarget = Long.MIN_VALUE;
        recognitionFailed = false;
        if (!wantsRecognition()) {
            offeredLanguage = null;
            invalidateWork();
            if (telegram == null) recognition.releaseCachedModel(() -> {});
        } else if (!needsTranslation()) {
            closeTranslator();
            translationWaitingForMemory = false;
        }
        else if (capture == 0) seekPlaybackPreview(player.getCurrentPosition());
        refreshModel();
        modeLabels();
    }

    private void invalidateWork() {
        if (telegram != null) telegram.cancelAudio();
        sample = null;
        probeBusy = false;
        capture = 0;
        pending.clear();
        recognitionBusy = false;
        recognitionFailed = false;
        recognitionBehind = false;
        translationRetry = 0;
        translationIssue = null;
        translationWaitingForMemory = false;
        nextMemoryCheck = 0;
        closeTranslator();
        stopSpeech();
    }

    private void closeTranslator() {
        translationBusy = false;
        translationModelPreparing = false;
        TranslationClient previous = translator;
        translator = null;
        if (previous != null) previous.close();
    }

    private void stopSpeech() {
        voiceIssue = null;
        voiceIssueCue = null;
        bufferedVoice.seek();
        if (speech != null) speech.stop();
    }

    private CueTimeline.Mode nextMode(boolean reading) {
        if (reading ? skippedVoiceMode : skippedSubtitleMode) return CueTimeline.Mode.OFF;
        return (reading ? voice : subtitles).next();
    }

    private void cycleMode(boolean reading) {
        CueTimeline.Mode next = nextMode(reading);
        String unavailable = null;
        if (!settings.automaticCaptionBuffer && next != CueTimeline.Mode.OFF) {
            if (cues.isEmpty()) {
                unavailable = activity.ui("recent.no_transcript");
            } else if (next == CueTimeline.Mode.TRANSLATION
                    && cues.stream().noneMatch(TranscriptCue::hasTranslation)) {
                unavailable = activity.ui("player.translation_required");
            }
        }
        if (reading) {
            skippedVoiceMode = unavailable != null;
        } else {
            skippedSubtitleMode = unavailable != null;
        }
        if (unavailable != null) {
            if (next == CueTimeline.Mode.TRANSLATION && !cues.isEmpty()) {
                var dialog = new PlayerAppearance.DialogBuilder(activity, settings)
                        .setMessage(unavailable)
                        .setNegativeButton(activity.ui("common.cancel"), null)
                        .setPositiveButton(activity.ui("transcript.translate"),
                                (window, which) -> selectMode(reading, next)).create();
                PlayerAppearance.showDialog(dialog, settings);
            } else {
                android.widget.Toast.makeText(activity, unavailable, android.widget.Toast.LENGTH_SHORT).show();
            }
            modeLabels();
            return;
        }
        selectMode(reading, next);
    }

    void showProcessing() {
        String[] labels = {activity.ui("transcript.create"), activity.ui("transcript.translate"),
                activity.ui("transcript.source_language")};
        var dialog = new PlayerAppearance.DialogBuilder(activity, settings)
                .setTitle(activity.ui("player.processing"))
                .setItems(labels, (window, which) -> {
                    switch (which) {
                        case 0:
                            selectMode(false, CueTimeline.Mode.SOURCE);
                            break;
                        case 1:
                            selectMode(false, CueTimeline.Mode.TRANSLATION);
                            break;
                        case 2:
                            showSourceLanguage();
                            break;
                    }
                })
                .setNegativeButton(activity.ui("common.close"), null).create();
        PlayerAppearance.showDialog(dialog, settings);
    }

    private void selectMode(boolean reading, CueTimeline.Mode next) {
        if (reading) {
            skippedVoiceMode = false;
            voice = next;
            voiceIssue = null;
            stopSpeech();
            warmSpeechFallback();
        } else {
            skippedSubtitleMode = false;
            subtitles = next;
        }
        modesChanged();
    }

    private void modeLabels() {
        updateModeButton(subtitleButton, "player.subtitles", subtitles, nextMode(false));
        updateModeButton(voiceButton, "player.stream_voice", voice, nextMode(true));
    }

    private void updateModeButton(Button button, String label, CueTimeline.Mode mode, CueTimeline.Mode next) {
        String text = modeLabel(mode);
        button.setText(text);
        button.setSelected(mode != CueTimeline.Mode.OFF);
        button.setContentDescription(activity.ui("player.mode_description", "label", activity.ui(label), "mode", text));
        activity.labelModeAction(button, modeLabel(next));
    }

    private String modeLabel(CueTimeline.Mode mode) {
        switch (mode) {
            case SOURCE: return activity.ui("player.stream_original");
            case TRANSLATION: return activity.ui("player.stream_translation");
            default: return activity.ui("common.off");
        }
    }

    private void updateStatus(String message) {
        if (!TextUtils.equals(status.getText(), message)) status.setText(message);
        status.setVisibility(message == null ? View.GONE : View.VISIBLE);
        chooseLanguage.setVisibility(wantsRecognition() && model == null ? View.VISIBLE : View.GONE);
    }

    private void showSourceLanguage() {
        if (closed || sourceDialog != null) return;
        List<String> codes = activity.recognitionLanguages();
        codes.add(0, "auto");
        String[] labels = codes.stream().map(activity::languageName).toArray(String[]::new);
        sourceDialog = new PlayerAppearance.DialogBuilder(activity, settings)
                .setTitle(activity.ui("transcript.source_language"))
                .setItems(labels, (dialog, index) -> {
                    offeredLanguage = null;
                    sourceOverride = codes.get(index);
                    if (telegram != null) {
                        invalidateWork();
                        clearCues();
                        telegram.selectLanguage(sourceOverride);
                        source = sourceOverride;
                        languages.setLanguages(source, settings.targetLanguage);
                        probeAttempts = 0;
                        trackId = null;
                        refreshModel();
                    } else if (index == 0) {
                        probeAttempts = 0;
                        trackId = null;
                        invalidateWork();
                        clearCues();
                        source = "auto";
                        languages.setLanguages(source, settings.targetLanguage);
                        refreshModel();
                    }
                    detectLanguage((preview != null ? preview : player).getCurrentTracks());
                    refreshModel();
                    updateStatus(modelIssue);
                })
                .setNegativeButton(activity.ui("common.cancel"), null).create();
        sourceDialog.setOnDismissListener(ignored -> sourceDialog = null);
        PlayerAppearance.showDialog(sourceDialog, settings);
    }

    void showTranscript() {
        if (transcriptDialog != null) return;
        int padding = WebVideoDialogLayout.dp(activity, 16);
        android.widget.FrameLayout content = new android.widget.FrameLayout(activity);
        content.setPadding(padding, padding, padding, padding);
        android.widget.ListView list = new android.widget.ListView(activity);
        list.setDivider(null);
        content.addView(list);
        TextView empty = new TextView(activity);
        empty.setText(activity.ui("player.stream_transcript_empty"));
        content.addView(empty);
        list.setEmptyView(empty);
        transcriptSnapshot = new ArrayList<>(cues);
        transcriptRows = new android.widget.BaseAdapter() {
            @Override public int getCount() { return transcriptSnapshot.size(); }
            @Override public TranscriptCue getItem(int position) { return transcriptSnapshot.get(position); }
            @Override public long getItemId(int position) { return getItem(position).startMs; }
            @Override public boolean hasStableIds() { return true; }
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int position) { return false; }

            @Override public View getView(int position, View reusable, android.view.ViewGroup parent) {
                TextView line = reusable == null ? new TextView(activity) : (TextView) reusable;
                line.setPadding(0, 0, 0, padding);
                TranscriptCue cue = getItem(position);
                long seconds = cue.startMs / 1000;
                String body = String.format(java.util.Locale.ROOT, "%d:%02d  %s",
                        seconds / 60, seconds % 60, cue.sourceText);
                if (cue.hasTranslation() && !cue.sourceText.equals(cue.targetText)) {
                    body += "\n" + cue.targetText;
                }
                line.setText(body);
                return line;
            }
        };
        list.setAdapter(transcriptRows);
        var dialog = new PlayerAppearance.DialogBuilder(activity, settings)
                .setTitle(activity.ui("transcript.title")).setView(content)
                .setPositiveButton(activity.ui("common.close"), null).create();
        if (secureTranscript && dialog.getWindow() != null) {
            dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        }
        transcriptDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (transcriptDialog == dialog) {
                main.removeCallbacks(refreshTranscriptRows);
                transcriptRefreshPending = false;
                transcriptStructureChanged = false;
                transcriptRows = null;
                transcriptSnapshot = List.of();
                transcriptDialog = null;
            }
        });
        PlayerAppearance.showDialog(dialog, settings);
    }

    private void clearCues() {
        bufferedVoice.reset();
        recognizedAudio.clear();
        cues.clear();
        untranslatedCount = 0;
        timeline.rebuild();
        refreshTranscript(true);
    }

    private void refreshTranscript(boolean structureChanged) {
        outputTarget = Long.MIN_VALUE;
        if (transcriptRows == null) return;
        transcriptStructureChanged |= structureChanged;
        if (transcriptRefreshPending) return;
        transcriptRefreshPending = true;
        main.post(refreshTranscriptRows);
    }

    void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacks(tick);
        finishPreload(false);
        releasePlaybackPreview();
        invalidateWork();
        if (telegram == null) recognition.releaseCachedModel(() -> {});
        if (player != null) {
            player.removeListener(this);
            stopWatchingHeadphones.run();
        }
        bufferedVoice.close();
        if (speech != null) speech.close();
        if (transcriptDialog != null) transcriptDialog.dismiss();
        if (sourceDialog != null) sourceDialog.dismiss();
        overlays.clear();
    }
}
