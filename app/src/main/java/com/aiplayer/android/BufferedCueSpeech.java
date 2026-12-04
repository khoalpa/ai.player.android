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
    private static final long SYNTHESIS_TIMEOUT_MS = 8_000;

    private final MainActivity activity;
    private final Runnable volumeChanged;
    private final Map<Line, File> ready = new LinkedHashMap<>();
    private CueSpeech synthesizer;
    private Line pending;
    private File pendingFile;
    private long pendingSince;
    private long retryAfter;
    private Line failedLine;
    private String issue;
    private Line attempted;
    private Line playingLine;
    private MediaPlayer player;
    private boolean playing;

    BufferedCueSpeech(MainActivity activity, Runnable volumeChanged) {
        this.activity = activity;
        this.volumeChanged = volumeChanged;
    }

    static final class Line {
        final TranscriptCue cue;
        final String text;
        final String language;
        final String voice;

        Line(TranscriptCue cue, String text, String language, String voice) {
            this.cue = cue;
            this.text = text;
            this.language = language;
            this.voice = voice;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Line)) return false;
            Line line = (Line) other;
            return Objects.equals(cue, line.cue) && Objects.equals(text, line.text)
                    && Objects.equals(language, line.language) && Objects.equals(voice, line.voice);
        }

        @Override
        public int hashCode() {
            return Objects.hash(cue, text, language, voice);
        }
    }

    boolean isSpeaking() { return playing; }

    boolean hasPrepared(Line line) { return ready.containsKey(line); }

    String issueFor(Line line) { return Objects.equals(failedLine, line) ? issue : null; }

    void retry() {
        retryAfter = 0;
        failedLine = null;
        issue = null;
    }

    void update(Line line, long position, float volume) {
        if (player != null && (!Objects.equals(line, playingLine)
                || (!playing && position - playingLine.cue.startMs > START_TOLERANCE_MS))) {
            stopPlayback();
        }
        if (line == null || line.equals(attempted)
                || position - line.cue.startMs > START_TOLERANCE_MS) return;
        File file = ready.get(line);
        if (file == null) return;
        attempted = line;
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
                if (!activity.canStartBufferedSpeech(line.cue)) {
                    stopPlayback();
                    return;
                }
                try {
                    prepared.start();
                    playing = true;
                    volumeChanged.run();
                } catch (IllegalStateException ignored) {
                    stopPlayback();
                }
            });
            output.setOnCompletionListener(completed -> {
                if (player == completed) stopPlayback();
            });
            output.setOnErrorListener((failed, what, extra) -> {
                if (player == failed) stopPlayback();
                return true;
            });
            output.prepareAsync();
        } catch (IOException | RuntimeException ignored) {
            stopPlayback();
        }
    }

    boolean canPrepare(long position, long horizon) {
        long now = SystemClock.elapsedRealtime();
        if (pending != null && now - pendingSince >= SYNTHESIS_TIMEOUT_MS) {
            fail(pending, "player.buffer_speech_failed");
            stopPreparing();
        }
        ready.entrySet().removeIf(entry -> {
            TranscriptCue cue = entry.getKey().cue;
            if ((cue.endMs > position && cue.startMs < horizon) || entry.getKey().equals(playingLine)) return false;
            deleteSpeechFile(entry.getValue());
            return true;
        });
        return pending == null && now >= retryAfter;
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
        if (!synthesizer.synthesizeOffline(line.text, line.language, line.voice, file, success -> {
            pending = null;
            pendingFile = null;
            if (success && file.length() > 0) {
                ready.entrySet().removeIf(entry -> {
                    if (entry.getKey().cue != line.cue || entry.getKey().equals(playingLine)) return false;
                    deleteSpeechFile(entry.getValue());
                    return true;
                });
                ready.put(line, file);
                if (line.equals(failedLine)) retry();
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
        attempted = null;
        stopPreparing();
        retry();
    }

    void reset() {
        seek();
        ready.values().forEach(BufferedCueSpeech::deleteSpeechFile);
        ready.clear();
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
