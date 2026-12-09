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
import java.util.Comparator;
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
    private final OfflineModels models;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayList<TranscriptCue> cues = new ArrayList<>();
    private final CueTimeline timeline = new CueTimeline(cues);
    private final ArrayDeque<Audio> pending = new ArrayDeque<>();
    private final java.util.NavigableMap<Long, Long> recognizedAudio = new java.util.TreeMap<>();
    private final LinearLayout controls;
    private final Button subtitleButton;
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
    private boolean secureTranscript;
    private Runnable startVideo;
    private long preloadStart;
    private long preloadEnd;
    private long preloadDeadline;
    private long recognitionThrough;
    private long queuedThrough;
    private long periodBaseMs;
    private boolean started;
    private boolean recognitionFailed;
    private boolean recognitionBusy;
    private long translationRetry;
    private TranslationClient translator;
    private boolean translationBusy;
    private int untranslatedCount;
    private CueSpeech speech;
    private TranscriptCue spoken;
    private String source;
    private String sourceOverride;
    private android.app.AlertDialog sourceDialog;
    private String model;
    private String modelIssue;
    private String voiceIssue;
    private TextView transcriptText;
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
        subtitles = settings.automaticCaptionBuffer ? CueTimeline.Mode.SOURCE : CueTimeline.Mode.OFF;
        source = settings.sourceLanguage;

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
    View voiceControl() { return voiceButton; }

    void setPreloadControls(View controls) {
        preloadControls = controls;
        preloadControls.setVisibility(View.GONE);
    }

    void playWithoutPreload() {
        finishPreload(true);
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
        refreshModel();
        main.post(tick);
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
        } else {
            if (preview != null) {
                preloadDeadline += SystemClock.elapsedRealtime() - backgroundSince;
                preview.play();
            }
            main.post(tick);
        }
    }

    void start(Supplier<MediaSource> source, long position, Runnable play) {
        refreshModel();
        if (started) {
            invalidateWork();
            clearCues();
            modelIssue = null;
            refreshModel();
        }
        boolean preload = !started && settings.automaticCaptionBuffer
                && settings.captionPrebufferSeconds > 0 && wantsRecognition()
                && (model != null || "auto".equals(this.source));
        started = true;
        startVideo = () -> {
            player.setMediaSource(source.get(), position > 0 ? position : C.TIME_UNSET);
            player.prepare();
            if (foreground) play.run();
        };
        if (!preload) {
            finishPreload(true);
            return;
        }

        preloadStart = position;
        preloadEnd = position + settings.captionPrebufferSeconds * 1000L;
        preloadDeadline = SystemClock.elapsedRealtime() + settings.captionPrebufferSeconds * 1000L + 10_000;
        recognitionThrough = position;
        queuedThrough = position;
        periodBaseMs = 0;
        updateCapture();
        if (preloadControls != null) preloadControls.setVisibility(View.VISIBLE);
        var loadControl = new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(1_500, 3_500, 400, 800).build();
        preview = new ExoPlayer.Builder(activity, new StreamingPcmRenderers(activity, this))
                .setLoadControl(loadControl).build();
        preview.setTrackSelectionParameters(preview.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
        preview.setVolume(0);
        preview.setPlaybackSpeed(3f);
        preview.addListener(new Player.Listener() {
            @Override public void onTracksChanged(Tracks tracks) { detectLanguage(tracks); }
            @Override public void onPlayerError(androidx.media3.common.PlaybackException error) {
                finishPreload(true);
            }
        });
        preview.setMediaSource(source.get(), position);
        preview.prepare();
        preview.play();
    }

    private void finishPreload(boolean play) {
        if (preview != null) {
            preview.release();
            preview = null;
        }
        if (preloadControls != null) preloadControls.setVisibility(View.GONE);
        Runnable start = startVideo;
        startVideo = null;
        if (play && start != null && !closed) start.run();
    }

    private void tick() {
        if (closed || !foreground) return;
        if (preview != null) updatePreload();
        if (preview == null) showAt(player.getCurrentPosition());
        if (needsTranslation()) translate(preview == null ? player.getCurrentPosition() : preloadStart);
        if (preview == null) {
            String message = modelIssue != null ? modelIssue : voiceIssue;
            if (message == null && player.isPlaying() && wantsRecognition()) {
                TranscriptCue cue = timeline.at(player.getCurrentPosition());
                if (cue == null && recognitionBusy) {
                    message = activity.ui("player.buffer_recognizing");
                } else if (cue != null && !cue.hasTranslation() && needsTranslation() && translationBusy) {
                    message = activity.ui("player.buffer_translating");
                }
            }
            updateStatus(message);
        }
        main.postDelayed(tick, 100);
    }

    private void updatePreload() {
        updatePeriodBase(preview);
        long duration = preview.getDuration();
        long target = duration > 0 ? Math.min(preloadEnd, duration) : preloadEnd;
        long progress = Math.min(target, recognitionThrough);
        boolean waitingForTranslation = needsTranslation() && cues.stream()
                .anyMatch(cue -> cue.startMs < target && cue.endMs > preloadStart && !cue.hasTranslation());
        boolean noAudio = !preview.getCurrentTracks().isEmpty()
                && !preview.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_AUDIO);
        boolean ended = preview.getPlaybackState() == Player.STATE_ENDED
                && !recognitionBusy && pending.isEmpty();
        if (preview.isCurrentMediaItemLive() || noAudio || recognitionFailed || !wantsRecognition()
                || (model == null && !preview.getCurrentTracks().isEmpty())
                || (progress >= target && !waitingForTranslation)
                || (ended && !waitingForTranslation)
                || SystemClock.elapsedRealtime() >= preloadDeadline) {
            finishPreload(true);
            return;
        }
        if (pending.size() >= MAX_PENDING_AUDIO - 2 || queuedThrough >= target) preview.pause();
        else if (preview.getPlaybackState() != Player.STATE_ENDED) preview.play();
        status.setText(activity.ui("player.stream_preparing_captions", "seconds",
                Long.toString(Math.max(0, progress - preloadStart) / 1000)));
        status.setVisibility(View.VISIBLE);
    }

    private void showAt(long position) {
        updatePeriodBase(player);
        TranscriptCue current = timeline.at(position);
        TranscriptCue display = current;
        if (display == null) {
            TranscriptCue previous = null;
            int index = timeline.firstEndingAfter(Math.max(0, position - CAPTION_GRACE_MS));
            while (index < cues.size() && cues.get(index).startMs <= position) previous = cues.get(index++);
            display = previous;
        }
        String subtitle = subtitles.text(display);
        if (subtitles == CueTimeline.Mode.SOURCE && display != null && current == display) {
            subtitle = display.sourceSubtitle(position);
        }
        for (TextView overlay : overlays) {
            if (!TextUtils.equals(overlay.getText(), subtitle)) overlay.setText(subtitle);
            overlay.setVisibility(subtitle.isEmpty() ? View.GONE : View.VISIBLE);
        }

        String line = voice.text(current);
        if (speech != null && speech.isSpeaking() && (current != spoken || !player.isPlaying())) {
            speech.stop();
        }
        if (!player.isPlaying() || current == null || line.isEmpty() || spoken == current
                || position - current.startMs > BufferedCueSpeech.START_TOLERANCE_MS
                || settings.dubbingVolume <= 0) return;
        if (speech == null) createSpeech();
        if (speech.isInitializing()) return;
        String language = voice.speechLanguage(current, source, settings.targetLanguage);
        spoken = current;
        if (!speech.updateOffline(current, line, language, settings.dubbingVolume / 100f,
                AppSettings.voice(activity, language))) {
            voiceIssue = activity.ui("voice.unavailable");
        }
    }

    private void createSpeech() {
        speech = new CueSpeech(activity, message -> voiceIssue = message, this::updateVolume);
    }

    private void updatePeriodBase(ExoPlayer active) {
        var timeline = active.getCurrentTimeline();
        if (!timeline.isEmpty()) {
            periodBaseMs = timeline.getPeriod(active.getCurrentPeriodIndex(), new androidx.media3.common.Timeline.Period())
                    .getPositionInWindowMs();
        }
    }

    private void updateVolume() {
        if (player != null) player.setVolume(speech != null && speech.isSpeaking() && player.isPlaying()
                ? 0f : settings.sourceVolume / 100f);
    }

    @Override public int captureGeneration() { return capture; }

    @Override public void pcm(int generation, byte[] mono, int rate, long startUs) {
        main.post(() -> {
            if (closed || capture != generation || model == null) return;
            long startMs = Math.max(0, startUs / 1000 + periodBaseMs);
            Audio audio = new Audio(generation, mono, rate, startMs);
            var covered = recognizedAudio.floorEntry(startMs);
            if (preview == null && covered != null && covered.getValue() >= audio.endMs()) return;
            if (pending.size() >= MAX_PENDING_AUDIO) {
                if (preview != null) return;
                pending.removeFirst();
            }
            queuedThrough = Math.max(queuedThrough, audio.endMs());
            if (preview != null && pending.size() >= MAX_PENDING_AUDIO - 2) preview.pause();
            pending.addLast(audio);
            recognize();
        });
    }

    private void recognize() {
        if (recognitionBusy || pending.isEmpty() || model == null) return;
        Audio audio = pending.removeFirst();
        if (audio.generation != capture) return;
        recognitionBusy = true;
        recognition.generatePcm(audio.pcm, audio.rate, audio.startMs, model, new OriginalAudioCaptionGenerator.Callback() {
            @Override public boolean isCancelled() { return closed || audio.generation != capture; }
            @Override public void onStatus(String status) {}
            @Override public void onCues(List<TranscriptCue> cues) {}
            @Override public void onFinished(List<TranscriptCue> result, String status) {
                main.post(() -> {
                    if (isCancelled()) return;
                    recognitionBusy = false;
                    recognitionThrough = Math.max(recognitionThrough, audio.endMs());
                    markRecognized(audio.startMs, audio.endMs());
                    int previousSize = cues.size();
                    for (TranscriptCue cue : result) {
                        if (cue.sourceText.isBlank()) continue;
                        if (cues.stream().noneMatch(existing ->
                                existing.startMs < cue.endMs && cue.startMs < existing.endMs)) cues.add(cue);
                    }
                    if (cues.size() > previousSize) {
                        untranslatedCount += cues.size() - previousSize;
                        cues.sort(Comparator.comparingLong(cue -> cue.startMs));
                        timeline.rebuild();
                        refreshTranscript();
                    }
                    recognize();
                });
            }

            @Override public void onFailed(String message) {
                main.post(() -> {
                    if (isCancelled()) return;
                    recognitionFailed = true;
                    recognitionBusy = false;
                    modelIssue = message;
                    pending.clear();
                    updateCapture();
                });
            }
        });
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
        if (untranslatedCount == 0 || translationBusy || model == null
                || SystemClock.elapsedRealtime() < translationRetry) return;
        String target = settings.targetLanguage;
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
            refreshTranscript();
            return;
        }
        if (translator == null) translator = PlaybackCaptionBuffer.offlineTranslator(models, source, target);
        TranslationClient active = translator;
        List<TranscriptCue> input = new ArrayList<>();
        for (TranscriptCue cue : batch) input.add(cue.copy());
        AppSettings config = new AppSettings();
        config.sourceLanguage = source;
        config.targetLanguage = target;
        translationBusy = true;
        active.translateCues(config, input, input, new TranslationClient.Callback() {
            @Override public void onTranslated(int index, String text) {
                if (translator != active || text == null || text.isBlank()) return;
                TranscriptCue cue = batch.get(index);
                if (!cue.hasTranslation()) untranslatedCount--;
                cue.setTranslation(text, TranscriptCue.TranslationOrigin.AUTOMATIC);
                refreshTranscript();
            }

            @Override public void onModelUnavailable() {
                if (translator != active) return;
                modelIssue = activity.ui("player.buffer_translation_missing");
                if (preview != null) main.post(() -> finishPreload(true));
            }

            @Override public void onFinished(int count, String status) {
                if (translator != active) return;
                translationBusy = false;
                if (batch.stream().anyMatch(cue -> !cue.hasTranslation())) {
                    translationRetry = SystemClock.elapsedRealtime() + 10_000;
                }
            }
        });
    }

    @Override public void onTracksChanged(Tracks tracks) { detectLanguage(tracks); }

    private void detectLanguage(Tracks tracks) {
        String detected = sourceOverride == null ? settings.sourceLanguage : sourceOverride;
        if ("auto".equals(detected)) {
            for (Tracks.Group group : tracks.getGroups()) {
                if (group.getType() != C.TRACK_TYPE_AUDIO || !group.isSelected()) continue;
                for (int i = 0; i < group.length; i++) {
                    Format format = group.getTrackFormat(i);
                    if (group.isTrackSelected(i) && format.language != null) {
                        detected = activity.captionSourceLanguage(format.language);
                        break;
                    }
                }
            }
        }
        if (!detected.equals(source)) {
            invalidateWork();
            clearCues();
            source = detected;
            refreshModel();
        }
    }

    private void refreshModel() {
        model = null;
        if (wantsRecognition()) {
            List<String> installed = "auto".equals(source) ? List.of() : models.vosk.availableModelKeys(source);
            if (!installed.isEmpty()) model = installed.get(0);
            modelIssue = model != null ? null : activity.ui("auto".equals(source)
                    ? "player.buffer_source_required" : "player.buffer_asr_missing");
        } else {
            modelIssue = null;
        }
        updateCapture();
    }

    @Override public void onPositionDiscontinuity(Player.PositionInfo old, Player.PositionInfo position, int reason) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
            invalidateWork();
            updateCapture();
        }
    }

    @Override public void onIsPlayingChanged(boolean playing) {
        if (!playing && speech != null) speech.stop();
        updateVolume();
    }

    private boolean wantsRecognition() {
        return subtitles != CueTimeline.Mode.OFF || voice != CueTimeline.Mode.OFF;
    }

    private boolean needsTranslation() {
        return subtitles == CueTimeline.Mode.TRANSLATION || voice == CueTimeline.Mode.TRANSLATION;
    }

    private void updateCapture() {
        boolean enabled = !closed && model != null && wantsRecognition() && !recognitionFailed;
        if (enabled && capture == 0) capture = ++generation;
        if (!enabled) capture = 0;
    }

    private void modesChanged() {
        recognitionFailed = false;
        if (!wantsRecognition()) invalidateWork();
        refreshModel();
        modeLabels();
    }

    private void invalidateWork() {
        capture = 0;
        pending.clear();
        recognitionBusy = false;
        recognitionFailed = false;
        translationBusy = false;
        translationRetry = 0;
        TranslationClient previous = translator;
        translator = null;
        if (previous != null) previous.close();
        stopSpeech();
    }

    private void stopSpeech() {
        spoken = null;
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
            if (voice != CueTimeline.Mode.OFF && speech == null) createSpeech();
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
        chooseLanguage.setVisibility(wantsRecognition() && "auto".equals(source) ? View.VISIBLE : View.GONE);
    }

    private void showSourceLanguage() {
        if (closed || sourceDialog != null) return;
        List<String> codes = MainActivity.SOURCE_LANGUAGES;
        String[] labels = codes.stream().map(activity::languageName).toArray(String[]::new);
        sourceDialog = new PlayerAppearance.DialogBuilder(activity, settings)
                .setTitle(activity.ui("transcript.source_language"))
                .setItems(labels, (dialog, index) -> {
                    sourceOverride = codes.get(index);
                    detectLanguage(player.getCurrentTracks());
                    updateStatus(modelIssue);
                })
                .setNegativeButton(activity.ui("common.cancel"), null).create();
        sourceDialog.setOnDismissListener(ignored -> sourceDialog = null);
        PlayerAppearance.showDialog(sourceDialog, settings);
    }

    void showTranscript() {
        TextView text = new TextView(activity);
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        int padding = WebVideoDialogLayout.dp(activity, 16);
        scroll.setPadding(padding, padding, padding, padding);
        scroll.addView(text);
        transcriptText = text;
        refreshTranscript();
        var dialog = new PlayerAppearance.DialogBuilder(activity, settings)
                .setTitle(activity.ui("transcript.title")).setView(scroll)
                .setPositiveButton(activity.ui("common.close"), null).create();
        if (secureTranscript && dialog.getWindow() != null) {
            dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        }
        transcriptDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (transcriptDialog == dialog) {
                transcriptText = null;
                transcriptDialog = null;
            }
        });
        PlayerAppearance.showDialog(dialog, settings);
    }

    private void clearCues() {
        recognizedAudio.clear();
        cues.clear();
        untranslatedCount = 0;
        timeline.rebuild();
        refreshTranscript();
    }

    private void refreshTranscript() {
        if (transcriptText == null) return;
        StringBuilder lines = new StringBuilder();
        for (TranscriptCue cue : cues) {
            long seconds = cue.startMs / 1000;
            lines.append(String.format(java.util.Locale.ROOT, "%d:%02d  ", seconds / 60, seconds % 60))
                    .append(cue.sourceText).append('\n');
            if (cue.hasTranslation() && !cue.sourceText.equals(cue.targetText)) lines.append(cue.targetText).append('\n');
            lines.append('\n');
        }
        transcriptText.setText(lines.length() == 0 ? activity.ui("player.stream_transcript_empty") : lines.toString());
    }

    void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacks(tick);
        finishPreload(false);
        invalidateWork();
        if (player != null) player.removeListener(this);
        if (speech != null) speech.close();
        if (transcriptDialog != null) transcriptDialog.dismiss();
        if (sourceDialog != null) sourceDialog.dismiss();
        overlays.clear();
    }
}
