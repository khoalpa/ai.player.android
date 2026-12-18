package com.aiplayer.android;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaCodec;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class OriginalAudioCaptionGenerator {

    interface Callback {
        boolean isCancelled();

        void onStatus(String status);
        default void onModelStage(String stage) {}

        default void onAudioProgress(long positionMs, long durationMs, long processedMs, long elapsedMs) {}

        void onCues(List<TranscriptCue> cues);

        void onFinished(List<TranscriptCue> cues, String status);
        default void onFailed(String status) { onFinished(new ArrayList<>(), status); }
    }

    private final Context context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final VoskModelStore modelStore;

    // Owned by the recognition executor.
    private Model cachedModel;
    private String cachedKey;
    private long cachedDeletionVersion;

    private static final class Timing {
        final long start = SystemClock.elapsedRealtimeNanos();
        long codec;
        long pcm;
        long vosk;
        long firstCue = -1;
        long audioMs;
    }

    OriginalAudioCaptionGenerator(Context context, VoskModelStore modelStore) {
        this.context = context.getApplicationContext();
        this.modelStore = modelStore;
    }

    void generate(Uri videoUri, int audioTrack, String sourceLanguage, Callback callback) {
        generate(videoUri, audioTrack, sourceLanguage, 0, Long.MAX_VALUE, callback);
    }

    void generate(Uri videoUri, int audioTrack, String sourceLanguage, long startMs, long stopMs,
                  Callback callback) {
        if (videoUri == null) {
            callback.onFinished(new ArrayList<>(), UiText.label("task.asr_local_video_required"));
            return;
        }
        Timing timing = new Timing();
        withModel(sourceLanguage, callback, (model, source) ->
                recognize(videoUri, audioTrack, model, callback, timing, source, sourceLanguage, startMs, stopMs));
    }

    void preload(String key, Callback callback) {
        withModel(key, callback, (model, source) -> callback.onFinished(List.of(), ""));
    }

    private SpokenSentences sentencesFor(List<TranscriptCue> cues, String model, boolean live) {
        String language = VoskModelStore.speechLanguage(model);
        SlangPack pack = ("vi".equals(language) || "en".equals(language) || "zh".equals(language) || "ja".equals(language) || "ko".equals(language)) && SlangDictionaryStore.enabled(context)
                && SlangDictionaryStore.active(context, language) ? SlangDictionaryStore.pack(context, language) : null;
        return new SpokenSentences(cues, language, live, pack == null ? null : pack.normalizer);
    }

    void generatePcm(byte[] mono, int sampleRate, long startMs, String sourceLanguage, Callback callback) {
        if (sampleRate <= 0 || (mono.length & 1) != 0) {
            callback.onFailed(UiText.label("player.buffer_asr_failed"));
            return;
        }
        withModel(sourceLanguage, callback, (model, source) -> {
            List<TranscriptCue> cues = new ArrayList<>();
            SpokenSentences sentences = sentencesFor(cues, sourceLanguage, true);
            AudioTimestampMap timestamps = new AudioTimestampMap();
            long endMs = startMs + (mono.length / 2L) * 1000 / sampleRate;
            int rate = Math.max(16_000, sampleRate);
            byte[] pcm = rate == sampleRate ? mono : upsamplePcm(mono, sampleRate, rate);
            try (Recognizer recognizer = new Recognizer(model, rate)) {
                recognizer.setWords(true);
                int blockBytes = rate / 5 * 2;
                byte[] block = new byte[blockBytes];
                for (int offset = 0; offset < pcm.length && !callback.isCancelled(); offset += blockBytes) {
                    int count = Math.min(block.length, pcm.length - offset);
                    System.arraycopy(pcm, offset, block, 0, count);
                    long timeUs = startMs * 1000 + (offset / 2L) * 1_000_000 / rate;
                    timestamps.append(timeUs, count / 2, rate);
                    if (recognizer.acceptWaveForm(block, count)) {
                        addResult(sentences, recognizer.getResult(), endMs, timestamps);
                    }
                }
                if (callback.isCancelled()) return;
                addResult(sentences, recognizer.getFinalResult(), endMs, timestamps);
                sentences.finish();
                callback.onFinished(cues, "");
            } catch (java.io.IOException | RuntimeException | LinkageError error) {
                Log.w("CaptionRecognition", "Streaming PCM recognition failed", error);
                if (!callback.isCancelled()) callback.onFailed(UiText.label("player.buffer_asr_failed"));
            }
        });
    }

    // Vosk's standard models expect at least 16 kHz. Preserve the source duration.
    static byte[] upsamplePcm(byte[] mono, int sourceRate, int targetRate) {
        int sourceFrames = mono.length / 2;
        int targetFrames = (int) ((long) sourceFrames * targetRate / sourceRate);
        ByteBuffer source = ByteBuffer.wrap(mono).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        ByteBuffer target = ByteBuffer.allocate(targetFrames * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int frame = 0; frame < targetFrames; frame++) {
            long position = (long) frame * sourceRate;
            int index = (int) (position / targetRate);
            int left = source.getShort(index * 2);
            int right = source.getShort(Math.min(index + 1, sourceFrames - 1) * 2);
            int sample = left + (int) ((right - left) * (position % targetRate) / targetRate);
            target.putShort((short) sample);
        }
        return target.array();
    }

    private synchronized void withModel(String sourceLanguage, Callback callback,
                           java.util.function.BiConsumer<Model, String> recognize) {
        if (executor.isShutdown()) {
            if (!callback.isCancelled()) callback.onFailed(UiText.label("player.buffer_asr_failed"));
            return;
        }
        String key = modelStore.modelKey(sourceLanguage);
        executor.execute(() -> {
            if (callback.isCancelled()) return;
            long deletionVersion = modelStore.deletionVersion();
            if (key.equals(cachedKey) && cachedDeletionVersion == deletionVersion) {
                callback.onModelStage("Nhận dạng");
                recognize.accept(cachedModel, "memory");
                return;
            }
            releaseModel();
            modelStore.prepare(sourceLanguage, false, new VoskModelStore.Callback() {
                @Override
                public boolean isCancelled() {
                    return callback.isCancelled();
                }

                @Override
                public void onReady(Model model, String source) {
                    try {
                        executor.execute(() -> {
                            if (callback.isCancelled()) {
                                model.close();
                                return;
                            }
                            releaseModel();
                            cachedModel = model;
                            cachedKey = key;
                            cachedDeletionVersion = deletionVersion;
                            callback.onModelStage("Nhận dạng");
                            recognize.accept(model, source);
                        });
                    } catch (RejectedExecutionException ex) {
                        model.close();
                    }
                }

                @Override
                public void onError(String message) {
                    callback.onFailed(message);
                }

                @Override
                public void onModelStage(String stage) {
                    callback.onModelStage(stage);
                }

                @Override
                public void onStatus(String message) {
                    callback.onStatus(message);
                }
            });
        });
    }

    synchronized void close() {
        if (executor.isShutdown()) return;
        modelStore.cancel();
        executor.execute(() -> {
            modelStore.close();
            releaseModel();
        });
        executor.shutdown();
    }

    void cancel() {
        modelStore.cancel();
    }

    synchronized void releaseCachedModel(Runnable finished) {
        if (executor.isShutdown()) {
            finished.run();
            return;
        }
        executor.execute(() -> {
            try {
                releaseModel();
            } finally {
                finished.run();
            }
        });
    }

    private void releaseModel() {
        if (cachedModel != null) {
            cachedModel.close();
            cachedModel = null;
            cachedKey = null;
        }
    }

    private void recognize(Uri videoUri, int audioTrack, Model model, Callback callback,
                           Timing timing, String modelSource, String sourceLanguage, long startMs, long stopMs) {
        long started = SystemClock.elapsedRealtimeNanos();
        long modelTime = started - timing.start;
        String outcome = "error";
        List<TranscriptCue> cues = new ArrayList<>();
        SpokenSentences sentences = sentencesFor(cues, sourceLanguage, stopMs != Long.MAX_VALUE);
        PcmRecognition recognition = new PcmRecognition(model);
        try {
            long endMs = decode(videoUri, audioTrack, recognition, sentences, cues, callback,
                    timing, startMs, stopMs);
            if (callback.isCancelled() || Thread.currentThread().isInterrupted()) {
                outcome = "cancelled";
                return;
            }
            started = SystemClock.elapsedRealtimeNanos();
            if (!recognition.hasPcm && startMs == 0 && stopMs == Long.MAX_VALUE) {
                callback.onFailed(UiText.label("task.asr_audio_unreadable"));
                return;
            }
            if (recognition.recognizer != null) {
                addResult(sentences, recognition.recognizer.getFinalResult(), endMs, recognition.timestamps);
            }
            timing.vosk += SystemClock.elapsedRealtimeNanos() - started;
            sentences.finish();
            recordFirstCue(cues, timing);
            outcome = cues.isEmpty() ? "empty" : "complete";
            callback.onFinished(cues, cues.isEmpty()
                    ? UiText.label("task.asr_no_speech")
                    : UiText.label("task.asr_complete", "count", String.valueOf(cues.size())));
        } catch (Exception ex) {
            callback.onFailed(UiText.label("task.asr_failed", "detail", ex.getMessage()));
        } finally {
            recognition.close();
            Log.i("TranscriptTiming", "outcome=" + outcome + " model=" + modelSource
                    + " modelMs=" + modelTime / 1_000_000L
                    + " codecMs=" + timing.codec / 1_000_000L
                    + " pcmMs=" + timing.pcm / 1_000_000L
                    + " voskMs=" + timing.vosk / 1_000_000L
                    + " firstCueMs=" + timing.firstCue
                    + " totalMs=" + (SystemClock.elapsedRealtimeNanos() - timing.start) / 1_000_000L
                    + " audioPositionMs=" + timing.audioMs);
        }
    }

    String detectLanguage(Uri uri, int track, WhisperModel detector, String hint, java.util.function.BooleanSupplier cancelled)
            throws java.io.IOException {
        Callback probe = new Callback() {
            @Override public boolean isCancelled() { return cancelled.getAsBoolean(); }
            @Override public void onStatus(String status) {}
            @Override public void onCues(List<TranscriptCue> cues) {}
            @Override public void onFinished(List<TranscriptCue> cues, String status) {}
        };
        for (long start = 0; start < 90_000 && !probe.isCancelled(); start += 30_000) {
            PcmRecognition probePcm = new PcmRecognition(null);
            probePcm.sample = new LanguageSample();
            long end = decode(uri, track, probePcm, null, null, probe, new Timing(), start, start + 30_000);
            if (probe.isCancelled()) return null;
            String result = SpeechLanguage.detect(context, detector, probePcm.sample, hint);
            if (result != null || end <= start) return result;
        }
        return null;
    }

    private long decode(Uri videoUri, int audioTrack, PcmRecognition recognition,
                        SpokenSentences sentences, List<TranscriptCue> cues, Callback callback,
                        Timing timing, long startMs, long stopMs) throws java.io.IOException {
        long started = SystemClock.elapsedRealtimeNanos();
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        try {
            extractor.setDataSource(context, videoUri, null);
            MediaFormat audioFormat = extractor.getTrackFormat(audioTrack);
            String mime = audioFormat.getString(MediaFormat.KEY_MIME);
            if (mime == null || !mime.startsWith("audio/")) {
                throw new java.io.IOException(UiText.label("task.asr_no_audio"));
            }
            int channelCount = audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? Math.max(1, audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                    : 1;
            extractor.selectTrack(audioTrack);
            if (startMs > 0) extractor.seekTo(startMs * 1_000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            decoder = MediaCodec.createDecoderByType(mime);
            decoder.configure(audioFormat, null, null, 0);
            decoder.start();

            timing.codec += SystemClock.elapsedRealtimeNanos() - started;
            long durationMs = audioFormat.containsKey(MediaFormat.KEY_DURATION)
                    ? audioFormat.getLong(MediaFormat.KEY_DURATION) / 1_000L : 0;
            return decodeAndRecognize(extractor, decoder, recognition, sentences, cues, callback,
                    channelCount, durationMs, timing, startMs, stopMs);
        } finally {
            if (decoder != null) {
                try {
                    decoder.stop();
                } catch (Exception ignored) {
                }
                decoder.release();
            }
            extractor.release();
        }
    }

    static boolean reachedAudioLimit(long sampleTimeUs, long stopMs) {
        // AAC priming samples can precede time zero. Only readSampleData signals EOF.
        return sampleTimeUs >= 0 && sampleTimeUs / 1_000L >= stopMs;
    }

    private long decodeAndRecognize(
            MediaExtractor extractor,
            MediaCodec decoder,
            PcmRecognition recognition,
            SpokenSentences sentences,
            List<TranscriptCue> cues,
            Callback callback,
            int channelCount, long durationMs, Timing timing, long startMs, long stopMs
    ) throws java.io.IOException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputDone = false;
        boolean outputDone = false;
        long lastTimeMs = startMs;
        long lastStatusMs = startMs;
        long lastReportAt = SystemClock.elapsedRealtime();
        long lastPublishMs = 0;
        int published = 0;

        byte[] pcm = new byte[0];
        boolean waitForOutput = false;
        while (!outputDone && !Thread.currentThread().isInterrupted() && !callback.isCancelled()) {
            long started = SystemClock.elapsedRealtimeNanos();
            int inputIndex;
            while (!inputDone && !callback.isCancelled() && !Thread.currentThread().isInterrupted()
                    && (inputIndex = decoder.dequeueInputBuffer(0)) >= 0) {
                ByteBuffer inputBuffer = decoder.getInputBuffer(inputIndex);
                if (inputBuffer == null) throw new IllegalStateException("Missing audio input buffer");
                long sampleTimeUs = extractor.getSampleTime();
                int sampleSize = reachedAudioLimit(sampleTimeUs, stopMs)
                        ? -1 : extractor.readSampleData(inputBuffer, 0);
                if (sampleSize < 0) {
                    decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    inputDone = true;
                } else {
                    decoder.queueInputBuffer(inputIndex, 0, sampleSize, sampleTimeUs, 0);
                    extractor.advance();
                }
                waitForOutput = false;
            }

            int outputIndex = decoder.dequeueOutputBuffer(info, waitForOutput ? 10_000L : 0);
            waitForOutput = outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER;
            timing.codec += SystemClock.elapsedRealtimeNanos() - started;
            if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat outputFormat = decoder.getOutputFormat();
                recognition.configure(outputFormat);
                channelCount = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            }
            if (outputIndex >= 0) {
                ByteBuffer outputBuffer = decoder.getOutputBuffer(outputIndex);
                if (outputBuffer != null && info.size > 0
                        && (startMs == 0 || info.presentationTimeUs / 1_000L >= startMs)) {
                    if (recognition.sampleRate == 0) {
                        MediaFormat outputFormat = decoder.getOutputFormat();
                        recognition.configure(outputFormat);
                        channelCount = outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                    started = SystemClock.elapsedRealtimeNanos();
                    outputBuffer.position(info.offset);
                    outputBuffer.limit(info.offset + info.size);
                    boolean mix = channelCount > 1 && info.size >= channelCount * 2;
                    int pcmSize = mix ? (info.size / (channelCount * 2)) * 2 : info.size;
                    if (pcm.length < pcmSize) pcm = new byte[pcmSize];
                    if (mix) {
                        downmixToMono16Bit(outputBuffer, pcm, pcmSize, channelCount);
                    } else {
                        outputBuffer.get(pcm, 0, pcmSize);
                    }
                    timing.pcm += SystemClock.elapsedRealtimeNanos() - started;

                    lastTimeMs = Math.max(lastTimeMs, info.presentationTimeUs / 1000L
                            + (pcmSize / 2) * 1000L / recognition.sampleRate);
                    if (recognition.sample != null) {
                        boolean complete = recognition.sample.append(pcm, pcmSize, recognition.sampleRate);
                        decoder.releaseOutputBuffer(outputIndex, false);
                        if (complete || (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                        continue;
                    }
                    if (lastTimeMs - lastStatusMs >= 5000L) {
                        long now = SystemClock.elapsedRealtime();
                        callback.onAudioProgress(lastTimeMs, durationMs, lastTimeMs - lastStatusMs,
                                now - lastReportAt);
                        lastReportAt = now;
                        lastStatusMs = lastTimeMs;
                        callback.onStatus(UiText.label("task.asr_recognizing", "time", formatTime(lastTimeMs)));
                    }
                    timing.audioMs = lastTimeMs;
                    started = SystemClock.elapsedRealtimeNanos();
                    recognition.hasPcm |= pcmSize >= 2;
                    recognition.timestamps.append(info.presentationTimeUs, pcmSize / 2, recognition.sampleRate);
                    byte[] speech = recognition.sampleRate < 16_000
                            ? upsamplePcm(java.util.Arrays.copyOf(pcm, pcmSize), recognition.sampleRate, 16_000)
                            : pcm;
                    if (recognition.recognizer.acceptWaveForm(speech, speech == pcm ? pcmSize : speech.length)) {
                        addResult(sentences, recognition.recognizer.getResult(), lastTimeMs, recognition.timestamps);
                        recordFirstCue(cues, timing);
                    }
                    timing.vosk += SystemClock.elapsedRealtimeNanos() - started;
                    // Only emit sentences whose boundaries have been finalized.
                    int stable = cues.size();
                    long now = SystemClock.elapsedRealtime();
                    if (stable > published && (published == 0 || now - lastPublishMs >= 750)) {
                        List<TranscriptCue> batch = new ArrayList<>(stable - published);
                        for (int i = published; i < stable; i++) {
                            TranscriptCue cue = cues.get(i);
                            batch.add(cue.copy());
                        }
                        published = stable;
                        lastPublishMs = now;
                        callback.onCues(batch);
                    }
                }
                decoder.releaseOutputBuffer(outputIndex, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputDone = true;
                }
            }
        }
        return lastTimeMs;
    }

    private static final class PcmRecognition {
        private final Model model;
        private Recognizer recognizer;
        private int sampleRate;
        private boolean hasPcm;
        private LanguageSample sample;
        private final AudioTimestampMap timestamps = new AudioTimestampMap();

        PcmRecognition(Model model) {
            this.model = model;
        }

        void configure(MediaFormat format) throws java.io.IOException {
            int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            if (rate <= 0 || channels <= 0) throw new java.io.IOException("Invalid PCM format");
            if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)
                    && format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    != android.media.AudioFormat.ENCODING_PCM_16BIT) {
                throw new java.io.IOException("Unsupported PCM encoding");
            }
            if (sampleRate != 0 && rate != sampleRate) {
                throw new java.io.IOException("PCM sample rate changed during recognition");
            }
            sampleRate = rate;
            if (sample == null && recognizer == null) {
                recognizer = new Recognizer(model, Math.max(rate, 16_000));
                recognizer.setWords(true);
            }
        }

        void close() {
            if (recognizer != null) recognizer.close();
        }
    }

    private void addResult(SpokenSentences sentences, String resultJson, long endMs,
                           AudioTimestampMap timestamps) throws java.io.IOException {
        try {
            JSONObject result = new JSONObject(resultJson);
            JSONArray words = result.optJSONArray("result");
            if (words != null && words.length() > 0) {
                for (int i = 0; i < words.length(); i++) {
                    JSONObject word = words.optJSONObject(i);
                    if (word == null || word.optString("word").trim().isEmpty()
                            || !Double.isFinite(word.optDouble("start"))
                            || !Double.isFinite(word.optDouble("end"))) {
                        sentences.addUntimed(result.optString("text").trim(), endMs);
                        return;
                    }
                }
                for (int i = 0; i < words.length(); i++) {
                    JSONObject word = words.getJSONObject(i);
                    long start = Math.max(0, Math.round(word.getDouble("start") * 1000));
                    long end = Math.max(start + 1, Math.round(word.getDouble("end") * 1000));
                    sentences.add(word.getString("word").trim(),
                            timestamps.mediaMs(start), timestamps.mediaEndMs(end));
                }
            } else {
                sentences.addUntimed(result.optString("text").trim(), endMs);
            }
        } catch (org.json.JSONException ex) {
            throw new java.io.IOException("Invalid recognition result", ex);
        }
    }

    static void downmixToMono16Bit(ByteBuffer input, byte[] mono, int size, int channelCount) {
        int start = input.position();
        long leftEnergy = 0, mixedEnergy = 0;
        for (int out = 0; out < size; out += 2) {
            int sum = 0;
            for (int channel = 0; channel < channelCount; channel++) {
                int low = input.get() & 0xFF;
                int high = input.get() << 8;
                int sample = (short) (low | high);
                if (channelCount == 2 && channel == 0) leftEnergy += (long) sample * sample;
                sum += sample;
            }
            int mixed = sum / channelCount;
            if (channelCount == 2) mixedEnergy += (long) mixed * mixed;
            mono[out] = (byte) mixed;
            mono[out + 1] = (byte) (mixed >> 8);
        }
        // Opposite stereo polarity can cancel the voice almost completely.
        if (channelCount == 2 && mixedEnergy * 100 < leftEnergy) {
            for (int out = 0; out < size; out += 2) {
                mono[out] = input.get(start + out * 2);
                mono[out + 1] = input.get(start + out * 2 + 1);
            }
        }
    }

    private void recordFirstCue(List<TranscriptCue> cues, Timing timing) {
        if (timing.firstCue < 0 && !cues.isEmpty()) {
            timing.firstCue = (SystemClock.elapsedRealtimeNanos() - timing.start) / 1_000_000L;
        }
    }

    private String formatTime(long ms) {
        long totalSeconds = Math.max(0, ms / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds);
    }

}
