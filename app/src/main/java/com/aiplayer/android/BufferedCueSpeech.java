package com.aiplayer.android;

import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Prepares offline speech files independently of the video and its regular TTS engine. */
final class BufferedCueSpeech {
    static final long START_TOLERANCE_MS = 250;
    private static final long MIN_REMAINING_MS = 500;
    private static final long SYNTHESIS_TIMEOUT_MS = 8_000;
    private static final long MAX_READY_BYTES = 32L * 1024 * 1024;

    private final MainActivity activity;
    private final Runnable volumeChanged;
    private final java.util.function.Predicate<TranscriptCue> canStart;
    private final java.util.function.LongSupplier playbackPosition;
    private final Map<Line, File> ready = new LinkedHashMap<>();
    private long readyBytes;
    private boolean limitReached;
    private long revision;
    private CueSpeech synthesizer;
    private Line pending;
    private File pendingFile;
    private long pendingSince;
    private long retryAfter;
    private Line failedLine;
    private String issue;
    private final StartWindow startWindow = new StartWindow();
    private Line playingLine;
    private MediaPlayer player;
    private boolean playing;

    BufferedCueSpeech(MainActivity activity, Runnable volumeChanged,
                      java.util.function.Predicate<TranscriptCue> canStart,
                      java.util.function.LongSupplier playbackPosition) {
        this.activity = activity;
        this.volumeChanged = volumeChanged;
        this.canStart = canStart;
        this.playbackPosition = playbackPosition;
    }

    static final class Line {
        final TranscriptCue cue;
        final String text;
        final String language;
        final String voice;
        final VoicePreference preference;

        Line(TranscriptCue cue, String text, String language, String voice, VoicePreference preference) {
            this.cue = cue;
            this.text = text;
            this.language = language;
            this.voice = voice;
            this.preference = preference;
        }

        boolean sameSpeech(Line line) {
            return line != null && Objects.equals(cue, line.cue) && Objects.equals(text, line.text)
                    && Objects.equals(language, line.language) && Objects.equals(voice, line.voice);
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Line)) return false;
            Line line = (Line) other;
            return sameSpeech(line) && preference == line.preference;
        }

        @Override
        public int hashCode() {
            return Objects.hash(cue, text, language, voice, preference);
        }
    }

    boolean isSpeaking() { return playing; }

    boolean hasPrepared(Line line) { return ready.containsKey(line); }

    boolean limitReached() { return limitReached; }

    long revision() { return revision; }

    String issueFor(Line line) { return Objects.equals(failedLine, line) ? issue : null; }

    void retry() {
        retryAfter = 0;
        failedLine = null;
        issue = null;
    }

    boolean playWithFallback(Line line, long position, float volume, CueSpeech direct) {
        TranscriptCue cue = line == null ? null : line.cue;
        startWindow.update(cue, position);
        if (player != null && !playing && line != null && line.equals(playingLine)
                && !startWindow.canStart(cue, position, false)) {
            startWindow.waveUnavailable(cue);
            stopPlayback();
        }
        boolean alreadyAttempted = startWindow.alreadyAttempted(cue);
        if (!alreadyAttempted && direct != null) direct.stop();
        if (line == null || alreadyAttempted || (startWindow.canUseWave(cue) && hasPrepared(line))) {
            update(line, position, volume);
            return true;
        }
        stopPlayback();
        if (!startWindow.canStart(cue, position, true)
                || direct == null || direct.isInitializing()) return true;
        startWindow.markAttempted(cue);
        return direct.updateOffline(line.cue, line.text, line.language, volume, line.voice);
    }

    private void update(Line line, long position, float volume) {
        if (player != null && (!(playing ? playingLine.sameSpeech(line) : Objects.equals(line, playingLine))
                || (!playing && !startWindow.canStart(playingLine.cue, position, false)))) {
            stopPlayback();
        }
        if (line == null || player != null || startWindow.alreadyAttempted(line.cue)
                || !startWindow.canStart(line.cue, position, false)) return;
        File file = ready.get(line);
        if (file == null) return;
        MediaPlayer output = new MediaPlayer();
        player = output;
        playingLine = line;
        try {
            output.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            output.setDataSource(file.getAbsolutePath());
            output.setVolume(volume, volume);
            output.setOnPreparedListener(prepared -> {
                if (player != prepared) return;
                if (!canStart.test(line.cue)) {
                    stopPlayback();
                    return;
                }
                if (!startWindow.canStart(line.cue, playbackPosition.getAsLong(), false)) {
                    startWindow.waveUnavailable(line.cue);
                    stopPlayback();
                    return;
                }
                try {
                    prepared.start();
                    startWindow.markAttempted(line.cue);
                    playing = true;
                    volumeChanged.run();
                } catch (IllegalStateException ignored) {
                    playbackFailed(line);
                }
            });
            output.setOnCompletionListener(completed -> {
                if (player == completed) stopPlayback();
            });
            output.setOnErrorListener((failed, what, extra) -> {
                if (player == failed) playbackFailed(line);
                return true;
            });
            output.prepareAsync();
        } catch (IOException | RuntimeException ignored) {
            playbackFailed(line);
        }
    }

    private void playbackFailed(Line line) {
        if (!playing) startWindow.waveUnavailable(line.cue);
        stopPlayback();
        File file = ready.remove(line);
        if (file != null) discard(file);
    }

    static final class StartWindow {
        private TranscriptCue attempted;
        private TranscriptCue seekCue;
        private TranscriptCue unavailableWave;

        void update(TranscriptCue cue, long position) {
            if (seekCue != null && position >= seekCue.endMs) seekCue = null;
            if (cue != unavailableWave) unavailableWave = null;
        }

        boolean canStart(TranscriptCue cue, long position, boolean direct) {
            if (position < cue.startMs || position >= cue.endMs) return false;
            return position - cue.startMs <= START_TOLERANCE_MS
                    || (cue.endMs - position >= MIN_REMAINING_MS
                    && (cue == seekCue || (direct && cue == unavailableWave)));
        }

        boolean canUseWave(TranscriptCue cue) { return cue != unavailableWave; }

        boolean alreadyAttempted(TranscriptCue cue) { return cue != null && cue == attempted; }

        void markAttempted(TranscriptCue cue) { attempted = cue; }

        void waveUnavailable(TranscriptCue cue) { unavailableWave = cue; }

        void seek(TranscriptCue cue) {
            attempted = null;
            seekCue = cue;
            unavailableWave = null;
        }
    }

    boolean canPrepare(long position, long horizon) {
        return canPrepare(position, horizon, false);
    }

    boolean canPrepare(long position, long horizon, boolean keepFuture) {
        long now = SystemClock.elapsedRealtime();
        if (pending != null && now - pendingSince >= SYNTHESIS_TIMEOUT_MS) {
            fail(pending, "player.buffer_speech_failed");
            stopPreparing();
        }
        prune(position, keepFuture && !limitReached ? Long.MAX_VALUE : horizon);
        return !limitReached && pending == null && now >= retryAfter;
    }

    private void prune(long position, long horizon) {
        ready.entrySet().removeIf(entry -> {
            TranscriptCue cue = entry.getKey().cue;
            if ((cue.endMs > position && cue.startMs < horizon) || entry.getKey().equals(playingLine)) return false;
            discard(entry.getValue());
            return true;
        });
    }

    boolean prepare(Line line) {
        if (ready.containsKey(line)) return false;
        if (synthesizer == null) synthesizer = new CueSpeech(activity, message -> {});
        if (synthesizer.isInitializing()) return true;
        if (!synthesizer.supportsOffline(line.language)) {
            fail(line, "player.buffer_voice_missing");
            return true;
        }
        File file;
        try {
            file = File.createTempFile("subtitle-speech-", ".wav", activity.getCacheDir());
        } catch (IOException ignored) {
            fail(line, "player.buffer_speech_failed");
            return true;
        }
        if (!synthesizer.synthesizeOffline(line.text, line.cue.endMs - line.cue.startMs, line.language, line.voice, line.preference, file, success -> {
            pending = null;
            pendingFile = null;
            long bytes = file.length();
            if (success && bytes > 0) {
                ready.entrySet().removeIf(entry -> {
                    if (entry.getKey().cue != line.cue || entry.getKey().equals(playingLine)) return false;
                    discard(entry.getValue());
                    return true;
                });
                if (bytes > MAX_READY_BYTES) {
                    deleteSpeechFile(file);
                    fail(line, "player.buffer_speech_failed");
                } else if (bytes > MAX_READY_BYTES - readyBytes) {
                    deleteSpeechFile(file);
                    limitReached = true;
                } else {
                    ready.put(line, file);
                    readyBytes += bytes;
                    revision++;
                    if (line.equals(failedLine)) retry();
                }
            } else {
                deleteSpeechFile(file);
                fail(line, "player.buffer_speech_failed");
            }
        })) {
            deleteSpeechFile(file);
            fail(line, "player.buffer_speech_failed");
            return true;
        }
        pending = line;
        pendingFile = file;
        pendingSince = SystemClock.elapsedRealtime();
        return true;
    }

    void stopPlayback() {
        if (player != null) player.release();
        player = null;
        playingLine = null;
        if (playing) {
            playing = false;
            volumeChanged.run();
        }
    }

    void stopPreparing() {
        if (pending == null) return;
        synthesizer.cancelSynthesis();
        deleteSpeechFile(pendingFile);
        pending = null;
        pendingFile = null;
    }

    private void fail(Line line, String key) {
        failedLine = line;
        issue = key;
        retryAfter = SystemClock.elapsedRealtime() + 1_000;
    }

    void seek() {
        stopPlayback();
        startWindow.seek(null);
        stopPreparing();
        retry();
    }

    void prioritizeAfterSeek(long position, TranscriptCue cue) {
        startWindow.seek(cue);
        if (limitReached) prune(position, position + PlaybackCaptionBuffer.AHEAD_MS);
    }

    void reset() {
        seek();
        ready.values().forEach(BufferedCueSpeech::deleteSpeechFile);
        ready.clear();
        readyBytes = 0;
        limitReached = false;
        revision++;
    }

    private void discard(File file) {
        readyBytes -= file.length();
        deleteSpeechFile(file);
        limitReached = false;
        revision++;
    }

    private static void deleteSpeechFile(File file) {
        try {
            Files.deleteIfExists(file.toPath());
        } catch (IOException | SecurityException error) {
            Log.w("BufferedCueSpeech", "Could not remove cached speech file", error);
        }
    }

    void close() {
        reset();
        if (synthesizer != null) synthesizer.close();
    }

}
