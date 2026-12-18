package com.aiplayer.android;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

import com.google.android.gms.tasks.Task;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class M2mTranslation {
    private static final int EOS = 2;
    private static final int UNKNOWN = 3;
    private static final int MAX_OUTPUT_TOKENS = 256;
    private final M2mModelStore store;
    private TranslationFallback mlClient;
    private String mlPair;
    private final ExecutorService worker;
    private final boolean ownsWorker;
    private final boolean cacheEnabled;
    private final Map<String, Integer> vocabulary = new HashMap<>();
    private final Map<Integer, String> outputPieces = new HashMap<>();
    private final Map<String, Integer> languages = new HashMap<>();
    // Accessed only on the inference worker. A session owns exactly one model.
    private final Map<String, String> fragmentCache = new java.util.LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> entry) {
            return size() > 128;
        }
    };
    private OrtEnvironment environment;
    private OrtSession encoder;
    private OrtSession decoder;
    private long tokenizer;
    private OrtSession.RunOptions options;
    private volatile boolean cancelled;
    private volatile boolean sentenceCancelled;

    M2mTranslation(M2mModelStore store) {
        this(store, null);
    }

    M2mTranslation(M2mModelStore store, ExecutorService sharedWorker) {
        this(store, sharedWorker, true);
    }

    M2mTranslation(M2mModelStore store, ExecutorService sharedWorker, boolean cacheEnabled) {
        this.cacheEnabled = cacheEnabled;
        this.store = store;
        ownsWorker = sharedWorker == null;
        worker = ownsWorker ? Executors.newSingleThreadExecutor() : sharedWorker;
    }

    Task<Void> prepare() {
        if (store.ml) return com.google.android.gms.tasks.Tasks.forResult(null);
        return ExecutorTasks.submit(worker, () -> {
            checkCancelled();
            if (options != null) return null;
            store.runtime.begin();
            try {
                System.loadLibrary("aiplayer_m2m");
                readVocabulary();
                tokenizer = openTokenizer(store.file(M2mModelStore.PIECES).getAbsolutePath()
                        .getBytes(StandardCharsets.UTF_8));
                if (tokenizer == 0) throw new IOException(UiText.label("models.m2m_tokenizer_failed"));
                environment = OrtEnvironment.getEnvironment();
                try (OrtSession.SessionOptions settings = new OrtSession.SessionOptions()) {
                    settings.setIntraOpNumThreads(Math.min(4, Runtime.getRuntime().availableProcessors()));
                    encoder = environment.createSession(store.encoder().getAbsolutePath(), settings);
                    checkCancelled();
                    decoder = environment.createSession(store.decoder().getAbsolutePath(), settings);
                    if (store.large && (!encoder.getInputNames().equals(
                            new java.util.HashSet<>(Arrays.asList("input_ids", "attention_mask")))
                            || !encoder.getOutputNames().contains("last_hidden_state")
                            || !decoder.getInputNames().equals(new java.util.HashSet<>(Arrays.asList(
                                    "input_ids", "encoder_attention_mask", "encoder_hidden_states")))
                            || !decoder.getOutputNames().contains("logits"))) {
                        throw new IOException("Gói " + store.name + " có định dạng ONNX không tương thích.");
                    }
                }
                synchronized (this) {
                    checkCancelled();
                    options = new OrtSession.RunOptions();
                }
                store.loadError = null;
                return null;
            } catch (LinkageError error) {
                String detail = UiText.label("models.m2m_runtime_missing");
                if (!cancelled) store.loadError = detail;
                throw new IOException(detail, error);
            } catch (Exception error) {
                if (!cancelled) store.loadError = error.getMessage() == null
                        ? UiText.label("models.m2m_open_failed") : error.getMessage();
                throw error;
            } finally {
                store.runtime.finish(options != null);
                if (options == null) releaseResources();
            }
        });
    }

    Task<String> translate(String source, String target, String text) {
        return translateWithSlang(source, target, text, SlangDictionaryStore.snapshot(store.app));
    }

    Task<String> translateWithSlang(String source, String target, String text, SlangDictionaryStore.Snapshot slang) {
        return translatePrepared(source, target, text, slang, true, 1);
    }

    Task<String> translate(String source, String target, String text, boolean normalizeChinese, int beamWidth) {
        return translatePrepared(source, target, text, SlangDictionaryStore.snapshot(store.app),
                normalizeChinese, beamWidth);
    }

    private Task<String> translatePrepared(String source, String target, String raw, SlangDictionaryStore.Snapshot slang, boolean normalizeChinese, int beamWidth) {
        if (store.ml) {
            if (cancelled) return com.google.android.gms.tasks.Tasks.forCanceled();
            String pair = source + ">" + target + ":" + slang.signature;
            if (!pair.equals(mlPair)) {
                if (mlClient != null) mlClient.close();
                mlClient = new TranslationFallback(store.app, source, target, slang);
                mlPair = pair;
            }
            return mlClient.backup(raw);
        }
        String text = slang.normalize(source, raw);
        return ExecutorTasks.submit(worker, () -> {
            checkCancelled();
            Integer sourceId = languages.get("__" + source + "__");
            Integer targetId = languages.get("__" + target + "__");
            if (sourceId == null || targetId == null) throw new IOException(UiText.label("models.m2m_pair_unsupported"));
            List<String> results = new ArrayList<>();
            List<String> sentences = "vi".equals(source)
                    ? VietnameseTranslationInput.sentences(text, slang.packs.get("vi"))
                    : "en".equals(source)
                    ? EnglishTranslationInput.sentences(text, slang.packs.get("en"))
                    : "ko".equals(source)
                    ? KoreanTranslationInput.sentences(text, slang.packs.get("ko"))
                    : "ja".equals(source)
                    ? JapaneseTranslationInput.sentences(text, slang.packs.get("ja"))
                    : normalizeChinese && "zh".equals(source)
                    ? ChineseTranslationInput.sentences(text, slang.packs.get("zh")) : Collections.singletonList(text);
            for (String sentence : sentences) {
                for (String fragment : ContextTranslationClient.splitCue(sentence)) {
                    checkCancelled();
                    String key = sourceId + ":" + targetId + ":" + beamWidth + ":" + fragment;
                    String result = cacheEnabled ? fragmentCache.get(key) : null;
                    if (result == null) {
                        result = translateFragment(sourceId, targetId, fragment, beamWidth);
                        checkCancelled();
                        if (cacheEnabled && !result.trim().isEmpty()) fragmentCache.put(key, result);
                    }
                    results.add(result);
                }
            }
            return String.join(" ", results);
        });
    }

    private String translateFragment(int source, int target, String text, int beamWidth) throws Exception {
        checkCancelled();
        byte[][] pieces = encode(tokenizer, text.getBytes(StandardCharsets.UTF_8));
        if (pieces == null || pieces.length > 1022) throw new IOException(UiText.label("models.m2m_sentence_too_long"));
        long[] input = new long[pieces.length + 2];
        long[] mask = new long[input.length];
        Arrays.fill(mask, 1);
        input[0] = source;
        for (int i = 0; i < pieces.length; i++) {
            input[i + 1] = vocabulary.getOrDefault(new String(pieces[i], StandardCharsets.UTF_8), UNKNOWN);
        }
        input[input.length - 1] = EOS;
        try (OnnxTensor ids = tensor(input); OnnxTensor attention = tensor(mask)) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("input_ids", ids);
            inputs.put("attention_mask", attention);
            try (OrtSession.Result encoded = encoder.run(inputs, Collections.singleton("last_hidden_state"), options)) {
                OnnxTensor hidden = (OnnxTensor) encoded.get("last_hidden_state").orElseThrow(
                        () -> new IOException("Encoder M2M100 thiếu đầu ra."));
                return beamWidth == 1 ? decode(target, attention, hidden)
                        : decodeBeam(target, attention, hidden, beamWidth);
            }
        }
    }

    private String decode(int target, OnnxTensor attention, OnnxTensor hidden) throws Exception {
        long[] generated = new long[MAX_OUTPUT_TOKENS + 2];
        generated[0] = EOS;
        generated[1] = target;
        StringBuilder text = new StringBuilder();
        Map<String, OnnxTensor> inputs = new HashMap<>();
        inputs.put("encoder_attention_mask", attention);
        inputs.put("encoder_hidden_states", hidden);
        for (int length = 2; length < generated.length; length++) {
            int best = nextTokens(inputs, Arrays.copyOf(generated, length), 1).ids[0];
            if (best == EOS && text.length() > 0) return text.toString().replace('▁', ' ').trim();
            if (best == -1 || best == EOS) break;
            generated[length] = best;
            text.append(outputPieces.getOrDefault(best, "⁇"));
        }
        throw new IOException(UiText.label("models.m2m_sentence_incomplete"));
    }

    private String decodeBeam(int target, OnnxTensor attention, OnnxTensor hidden, int beamWidth) throws Exception {
        Map<String, OnnxTensor> inputs = new HashMap<>();
        inputs.put("encoder_attention_mask", attention);
        inputs.put("encoder_hidden_states", hidden);
        List<Beam> beams = Collections.singletonList(new Beam(new long[]{EOS, target}, 0));
        for (int step = 0; step < MAX_OUTPUT_TOKENS; step++) {
            List<Beam> candidates = new ArrayList<>();
            for (Beam beam : beams) {
                if (beam.finished()) {
                    candidates.add(beam);
                    continue;
                }
                NextTokens next = nextTokens(inputs, beam.tokens, beamWidth);
                for (int i = 0; i < next.ids.length; i++) {
                    int id = next.ids[i];
                    if (id < 0 || (id == EOS && beam.tokens.length == 2)) continue;
                    long[] extended = Arrays.copyOf(beam.tokens, beam.tokens.length + 1);
                    extended[beam.tokens.length] = id;
                    candidates.add(new Beam(extended, beam.score + next.scores[i]));
                }
            }
            candidates.sort((first, second) -> Double.compare(second.rank(), first.rank()));
            beams = candidates.subList(0, Math.min(beamWidth, candidates.size()));
            if (beams.stream().allMatch(Beam::finished)) break;
        }
        for (Beam beam : beams) {
            if (!beam.finished()) continue;
            StringBuilder text = new StringBuilder();
            for (int i = 2; i < beam.tokens.length - 1; i++) {
                text.append(outputPieces.getOrDefault((int) beam.tokens[i], "⁇"));
            }
            return text.toString().replace('▁', ' ').trim();
        }
        throw new IOException(UiText.label("models.m2m_sentence_incomplete"));
    }

    private NextTokens nextTokens(Map<String, OnnxTensor> inputs, long[] prefix, int count) throws Exception {
        checkCancelled();
        NextTokens next = new NextTokens(count);
        try (OnnxTensor tokens = tensor(prefix)) {
            inputs.put("input_ids", tokens);
            try (OrtSession.Result result = decoder.run(inputs, Collections.singleton("logits"), options)) {
                OnnxTensor logits = (OnnxTensor) result.get("logits").orElseThrow(
                        () -> new IOException("Decoder M2M100 thiếu đầu ra."));
                int width = Math.toIntExact(logits.getInfo().getShape()[2]);
                java.nio.FloatBuffer values = logits.getFloatBuffer();
                int offset = values.limit() - width;
                for (int id = 0; id < width; id++) {
                    if (id == EOS || id == UNKNOWN || outputPieces.containsKey(id)) {
                        next.offer(id, values.get(offset + id));
                    }
                }
                if (count > 1 && next.ids[0] != -1) {
                    double maximum = next.scores[0];
                    double sum = 0;
                    for (int id = 0; id < width; id++) {
                        if (id == EOS || id == UNKNOWN || outputPieces.containsKey(id)) {
                            float value = values.get(offset + id);
                            if (Float.isFinite(value)) sum += Math.exp(value - maximum);
                        }
                    }
                    double normalizer = maximum + Math.log(sum);
                    for (int i = 0; i < count; i++) next.scores[i] -= normalizer;
                }
            }
        }
        return next;
    }

    private static final class NextTokens {
        final int[] ids;
        final double[] scores;

        NextTokens(int count) {
            ids = new int[count];
            scores = new double[count];
            Arrays.fill(ids, -1);
            Arrays.fill(scores, Double.NEGATIVE_INFINITY);
        }

        void offer(int id, float score) {
            if (!Float.isFinite(score)) return;
            for (int i = 0; i < ids.length; i++) {
                if (score <= scores[i]) continue;
                System.arraycopy(ids, i, ids, i + 1, ids.length - i - 1);
                System.arraycopy(scores, i, scores, i + 1, scores.length - i - 1);
                ids[i] = id;
                scores[i] = score;
                break;
            }
        }
    }

    private static final class Beam {
        final long[] tokens;
        final double score;

        Beam(long[] tokens, double score) {
            this.tokens = tokens;
            this.score = score;
        }

        boolean finished() {
            return tokens.length > 2 && tokens[tokens.length - 1] == EOS;
        }

        double rank() {
            return score / Math.pow((tokens.length + 3) / 6.0, 0.6);
        }
    }

    private OnnxTensor tensor(long[] values) throws OrtException {
        return OnnxTensor.createTensor(environment, LongBuffer.wrap(values), new long[]{1, values.length});
    }

    private void readVocabulary() throws Exception {
        JSONObject vocab = readJson(M2mModelStore.VOCAB);
        for (Iterator<String> keys = vocab.keys(); keys.hasNext();) {
            String piece = keys.next();
            int id = vocab.getInt(piece);
            vocabulary.put(piece, id);
            if (id > UNKNOWN) outputPieces.put(id, piece);
        }
        JSONObject tokens = new JSONObject(new String(
                Files.readAllBytes(store.languageTokens().toPath()), StandardCharsets.UTF_8));
        if (store.large) {
            for (Iterator<String> keys = tokens.keys(); keys.hasNext();) {
                String code = keys.next();
                if (code.startsWith("__") && code.endsWith("__")) languages.put(code, tokens.getInt(code));
            }
        } else {
            JSONArray codes = tokens.getJSONArray("additional_special_tokens");
            for (int i = 0; i < codes.length(); i++) languages.put(codes.getString(i), vocab.length() + i);
        }
        if (!languages.containsKey("__vi__")) throw new IOException("Tokenizer thiếu mã tiếng Việt.");
    }

    private JSONObject readJson(String file) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(store.file(file).toPath()), StandardCharsets.UTF_8));
    }

    boolean missingMlPacks() { return mlClient != null && mlClient.missing; }

    boolean availableAfterPreparation() {
        return !cancelled;
    }

    synchronized Task<Void> recoverAfterTimeout() {
        if (cancelled) {
            return com.google.android.gms.tasks.Tasks.forException(new IOException("M2M100 đã đóng."));
        }
        if (store.ml) {
            if (mlClient != null) mlClient.close();
            mlClient = null;
            mlPair = null;
            return com.google.android.gms.tasks.Tasks.forResult(null);
        }
        if (options == null) return com.google.android.gms.tasks.Tasks.forException(
                new IOException("ONNX session unavailable"));
        sentenceCancelled = true;
        try {
            options.setTerminate(true);
        } catch (OrtException error) {
            return com.google.android.gms.tasks.Tasks.forException(error);
        }
        // The single worker resets the terminate flag after the old inference exits.
        return ExecutorTasks.submit(worker, () -> {
            synchronized (this) {
                if (cancelled) throw new IOException("M2M100 đã đóng.");
                options.setTerminate(false);
                sentenceCancelled = false;
            }
            return null;
        });
    }

    private void checkCancelled() throws IOException {
        if (cancelled || sentenceCancelled) throw new IOException("Đã dừng dịch M2M100.");
    }

    synchronized void close() {
        if (cancelled) return;
        cancelled = true;
        if (mlClient != null) mlClient.close();
        if (options != null) {
            try {
                options.setTerminate(true);
            } catch (OrtException error) {
                android.util.Log.w("M2mTranslation", "Cannot terminate ONNX run", error);
            }
        }
        worker.execute(this::releaseResources);
        if (ownsWorker) worker.shutdown();
    }

    private void releaseResources() {
        synchronized (this) {
            if (options != null) {
                options.close();
                options = null;
                store.runtime.release();
            }
        }
        try {
            if (encoder != null) encoder.close();
        } catch (OrtException error) {
            android.util.Log.w("M2mTranslation", "Cannot release encoder", error);
        } finally {
            encoder = null;
        }
        try {
            if (decoder != null) decoder.close();
        } catch (OrtException error) {
            android.util.Log.w("M2mTranslation", "Cannot release decoder", error);
        } finally {
            decoder = null;
        }
        if (tokenizer != 0) {
            closeTokenizer(tokenizer);
            tokenizer = 0;
        }
        fragmentCache.clear();
        vocabulary.clear();
        outputPieces.clear();
        languages.clear();
    }

    private static native long openTokenizer(byte[] path);
    private static native byte[][] encode(long handle, byte[] input);
    private static native void closeTokenizer(long handle);
}
