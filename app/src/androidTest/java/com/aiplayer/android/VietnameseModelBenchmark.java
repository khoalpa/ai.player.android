package com.aiplayer.android;

import android.app.Instrumentation;
import android.os.Bundle;
import android.os.Debug;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

public final class VietnameseModelBenchmark extends Instrumentation {
    private static final int SAMPLE_RATE = 16000;
    private static final String SMALL = "vosk-model-small-vn-0.4";
    private static final String LARGE = "vosk-model-vn-0.4";
    private String modelName;
    private boolean timingOnly;
    private boolean chineseTranslation;
    private boolean improvementReview;
    private boolean speechPlayback;
    private boolean modelDefaults;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        modelName = arguments.getString("model", "");
        timingOnly = "true".equals(arguments.getString("timingOnly"));
        chineseTranslation = "zh-vi".equals(arguments.getString("translation"));
        improvementReview = "true".equals(arguments.getString("improvementReview"));
        modelDefaults = "true".equals(arguments.getString("modelDefaults"));
        speechPlayback = "true".equals(arguments.getString("speechPlayback"));
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            JSONObject report = modelDefaults ? ModelDefaultsCheck.run(this)
                    : speechPlayback ? checkSpeechPlayback()
                    : improvementReview ? checkImprovementReview()
                    : chineseTranslation ? benchmarkChineseTranslation() : benchmark();
            result.putString("benchmark", report.toString());
            finish(android.app.Activity.RESULT_OK, result);
        } catch (Exception | LinkageError error) {
            result.putString("error", error.toString());
            finish(android.app.Activity.RESULT_CANCELED, result);
        }
    }

    private JSONObject checkSpeechPlayback() throws Exception {
        TranscriptCue cue = new TranscriptCue(1_000, 3_000, "Speech regression");
        BufferedCueSpeech.StartWindow window = new BufferedCueSpeech.StartWindow();
        File invalidWave = File.createTempFile("invalid-wave-", ".wav", getTargetContext().getCacheDir());
        try {
            android.media.MediaPlayer player = new android.media.MediaPlayer();
            boolean rejected = false;
            try {
                player.setDataSource(invalidWave.getAbsolutePath());
                player.prepare();
            } catch (IOException | RuntimeException expected) {
                rejected = true;
            } finally {
                player.release();
            }
            if (!rejected) throw new IOException("Empty WAV was unexpectedly playable");
            window.waveUnavailable(cue);
            if (window.canUseWave(cue) || !window.canStart(cue, 1_350, true)) {
                throw new IOException("Failed WAV did not allow direct speech");
            }
            window.markAttempted(cue);
            if (!window.alreadyAttempted(cue)) throw new IOException("Direct speech could be replayed");
            window.seek(cue);
            if (window.alreadyAttempted(cue) || !window.canStart(cue, 2_500, false)
                    || window.canStart(cue, 2_501, true)) {
                throw new IOException("Unexpected start window after seeking");
            }
            return new JSONObject().put("speechPlayback", "passed");
        } finally {
            Files.deleteIfExists(invalidWave.toPath());
        }
    }

    private JSONObject checkImprovementReview() throws Exception {
        List<TranscriptCue> cues = new java.util.ArrayList<>();
        for (int index = 0; index < 74; index++) {
            TranscriptCue cue = new TranscriptCue(index * 1000L, (index + 1L) * 1000, "你 放心");
            cue.setTranslation("bạn  yên tâm", TranscriptCue.TranslationOrigin.AUTOMATIC);
            cues.add(cue);
        }
        JSONArray runs = new JSONArray();
        for (boolean translation : new boolean[]{false, true}) {
            for (boolean customRules : new boolean[]{false, true}) {
                String rules = customRules ? (translation ? "yên tâm = an tâm" : "放心 = 安心") : "";
                String expected = translation ? (customRules ? "Bạn an tâm" : "Bạn yên tâm")
                        : customRules ? "你安心" : "你放心";
                List<TranscriptImprovements.Suggestion> proposals = TranscriptImprovements.scan(
                        cues, translation, translation ? "vi" : "zh", rules, "");
                if (proposals.size() != cues.size() || proposals.stream().anyMatch(row -> !expected.equals(row.after))) {
                    throw new IOException("Unexpected review results for " + (translation ? "translation" : "source"));
                }
                runs.put(new JSONObject().put("translation", translation).put("customRules", customRules)
                        .put("checked", proposals.size()));
            }
        }
        return new JSONObject().put("improvementReview", runs);
    }

    private JSONObject benchmarkChineseTranslation() throws Exception {
        String[][] corpus = {
                {"你 放心", "Bạn yên tâm."},
                {"不过 看 在 你 买 演唱会 门票 哄 我 开心 的 份儿 上 今天 犒劳 你 一 次",
                        "Nể công anh mua vé buổi hòa nhạc để em vui, hôm nay em thưởng anh một lần."},
                {"他 把 饺子 都 吃 了。 你 再 下 一 盘 吧。", "Cậu ấy ăn hết sủi cảo rồi. Anh luộc thêm một đĩa nhé."},
                {"老公 演唱会 结束 了 但是 天 很 晚 了 打 不 到 车 我 回 不 去",
                        "Anh ơi, buổi hòa nhạc kết thúc rồi, nhưng muộn quá, em không gọi được xe về."},
                {"让 你 嫂子 接 电话", "Để chị dâu cậu nghe máy."},
                {"大 过年 的 人家 给 你 来 拜年 你 不 招待 人家 吃 顿 饭 就 把 人 送走",
                        "Ngày Tết người ta đến chúc Tết anh, anh chẳng mời người ta ăn một bữa đã tiễn về."}
        };
        M2mModelStore model = new M2mModelStore(getTargetContext());
        if (!model.installed()) throw new IOException("Install M2M100 INT8 before running this benchmark.");
        long initialPssKiB = Debug.getPss();
        JSONArray results = new JSONArray();
        M2mTranslation engine = new M2mTranslation(model);
        ScheduledExecutorService memorySampler = Executors.newSingleThreadScheduledExecutor();
        try {
            com.google.android.gms.tasks.Tasks.await(engine.prepare(), 120, TimeUnit.SECONDS);
            for (String[] row : corpus) {
                for (int mode = 0; mode < 3; mode++) {
                    JSONObject sample = new JSONObject().put("source", row[0]).put("reference", row[1])
                            .put("normalized", mode != 0).put("beamWidth", mode == 2 ? 2 : 1);
                    AtomicLong peakPss = new AtomicLong(Debug.getPss());
                    ScheduledFuture<?> sampling = memorySampler.scheduleWithFixedDelay(
                            () -> peakPss.accumulateAndGet(Debug.getPss(), Math::max),
                            250, 250, TimeUnit.MILLISECONDS);
                    long start = SystemClock.elapsedRealtime();
                    try {
                        String text = com.google.android.gms.tasks.Tasks.await(
                                engine.translate("zh", "vi", row[0], mode != 0, mode == 2 ? 2 : 1),
                                120, TimeUnit.SECONDS);
                        sample.put("output", text);
                    } catch (java.util.concurrent.ExecutionException error) {
                        sample.put("error", String.valueOf(error.getCause()));
                    } finally {
                        sampling.cancel(false);
                    }
                    long elapsedMs = SystemClock.elapsedRealtime() - start;
                    results.put(sample.put("elapsedMs", elapsedMs)
                            .put("sampledPeakPssKiB", peakPss.accumulateAndGet(Debug.getPss(), Math::max)));
                }
            }
            com.google.android.gms.tasks.Task<String> pending =
                    engine.translate("zh", "vi", corpus[5][0], true, 2);
            SystemClock.sleep(100);
            long cancelStart = SystemClock.elapsedRealtime();
            engine.close();
            boolean cancelled = false;
            try {
                com.google.android.gms.tasks.Tasks.await(pending, 30, TimeUnit.SECONDS);
            } catch (java.util.concurrent.ExecutionException error) {
                cancelled = true;
            }
            return new JSONObject().put("initialPssKiB", initialPssKiB).put("samples", results)
                    .put("cancelled", cancelled).put("cancelElapsedMs", SystemClock.elapsedRealtime() - cancelStart);
        } finally {
            memorySampler.shutdownNow();
            engine.close();
        }
    }

    private JSONObject benchmark() throws Exception {
        if (!SMALL.equals(modelName) && !LARGE.equals(modelName)) {
            throw new IllegalArgumentException("Specify -e model " + SMALL + " or " + LARGE);
        }
        File input = new File(getTargetContext().getFilesDir(), "vosk-benchmark");
        File modelPath = new File(input, modelName);
        File corpus = new File(input, "corpus");
        List<String> rows = corpusRows(corpus);
        long baselinePss = Debug.getPss();
        long loadStart = SystemClock.elapsedRealtimeNanos();
        int edits = 0;
        int referenceWords = 0;
        double audioMs = 0;
        double decodeMs = 0;
        JSONArray clips = new JSONArray();
        reportProgress("Loading " + modelName);
        try (Model model = new Model(modelPath.getAbsolutePath())) {
            double loadMs = elapsedMillis(loadStart);
            long peakPss = Debug.getPss();
            for (String row : rows) {
                if (row.trim().isEmpty()) continue;
                String[] columns = row.split("\t", 2);
                if (columns.length != 2 || !columns[0].matches("[A-Za-z0-9_-]+\\.pcm")) {
                    throw new IOException("Expected a PCM filename and reference separated by a tab");
                }
                File clip = new File(corpus, columns[0]);
                String[] reference = timingOnly ? new String[0] : words(columns[1]);
                if ((!timingOnly && reference.length == 0) || clip.length() == 0 || clip.length() % 2 != 0) {
                    throw new IOException("Invalid reference or PCM data for " + columns[0]);
                }

                StringBuilder transcript = new StringBuilder();
                long start = SystemClock.elapsedRealtimeNanos();
                double clipDecodeMs;
                try (Recognizer recognizer = new Recognizer(model, SAMPLE_RATE);
                     BufferedInputStream audio = new BufferedInputStream(new FileInputStream(clip))) {
                    byte[] buffer = new byte[8000];
                    long processedBytes = 0;
                    long nextUpdate = 30L * SAMPLE_RATE * 2;
                    reportProgress("Decoding " + columns[0]);
                    int size;
                    while ((size = audio.read(buffer)) != -1) {
                        if ((size & 1) != 0) {
                            int lastByte = audio.read();
                            if (lastByte < 0) throw new IOException("Incomplete PCM sample");
                            buffer[size++] = (byte) lastByte;
                        }
                        if (recognizer.acceptWaveForm(buffer, size)) {
                            append(transcript, recognizer.getResult());
                        }
                        processedBytes += size;
                        if (processedBytes >= nextUpdate) {
                            reportProgress("Decoded " + processedBytes / (2 * SAMPLE_RATE) + " s of audio");
                            nextUpdate += 30L * SAMPLE_RATE * 2;
                        }
                    }
                    append(transcript, recognizer.getFinalResult());
                    clipDecodeMs = elapsedMillis(start);
                    peakPss = Math.max(peakPss, Debug.getPss());
                }

                double clipAudioMs = clip.length() * 1000.0 / (2 * SAMPLE_RATE);
                JSONObject clipResult = new JSONObject().put("file", columns[0])
                        .put("text", transcript.toString().trim()).put("decodeMs", clipDecodeMs)
                        .put("audioMs", clipAudioMs);
                if (!timingOnly) {
                    int clipEdits = editDistance(reference, words(transcript.toString()));
                    clipResult.put("edits", clipEdits).put("referenceWords", reference.length);
                    edits += clipEdits;
                    referenceWords += reference.length;
                }
                clips.put(clipResult);
                audioMs += clipAudioMs;
                decodeMs += clipDecodeMs;
            }
            if (clips.length() == 0) throw new IOException("No benchmark clips");
            JSONObject result = new JSONObject().put("model", modelName).put("loadMs", loadMs)
                    .put("baselinePssKiB", baselinePss).put("sampledPeakPssKiB", peakPss)
                    .put("realTimeFactor", decodeMs / audioMs).put("clips", clips);
            if (!timingOnly) result.put("wordErrorRate", (double) edits / referenceWords);
            return result;
        }
    }

    private void reportProgress(String message) {
        Bundle status = new Bundle();
        status.putString("progress", message);
        sendStatus(1, status);
    }

    private List<String> corpusRows(File corpus) throws IOException {
        if (!timingOnly) {
            return Files.readAllLines(new File(corpus, "references.tsv").toPath(), StandardCharsets.UTF_8);
        }
        String[] files = corpus.list((directory, name) -> name.endsWith(".pcm"));
        if (files == null) throw new IOException("Cannot read PCM corpus directory");
        return Arrays.stream(files).sorted().map(name -> name + "\t").collect(Collectors.toList());
    }

    private static double elapsedMillis(long start) {
        return (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0;
    }

    private static void append(StringBuilder transcript, String result) throws Exception {
        transcript.append(new JSONObject(result).optString("text")).append(' ');
    }

    private static String[] words(String text) {
        String normalized = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFC)
                .replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
        return normalized.isEmpty() ? new String[0] : normalized.split(" +");
    }

    private static int editDistance(String[] reference, String[] hypothesis) {
        int[] distances = new int[hypothesis.length + 1];
        for (int j = 0; j <= hypothesis.length; j++) distances[j] = j;
        for (int i = 1; i <= reference.length; i++) {
            int diagonal = distances[0];
            distances[0] = i;
            for (int j = 1; j <= hypothesis.length; j++) {
                int above = distances[j];
                int substitution = reference[i - 1].equals(hypothesis[j - 1]) ? 0 : 1;
                distances[j] = Math.min(diagonal + substitution, 1 + Math.min(above, distances[j - 1]));
                diagonal = above;
            }
        }
        return distances[hypothesis.length];
    }
}
