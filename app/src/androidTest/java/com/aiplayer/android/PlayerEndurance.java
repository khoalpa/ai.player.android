package com.aiplayer.android;

import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import androidx.media3.exoplayer.ExoPlayer;
import com.google.android.gms.tasks.Tasks;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

final class PlayerEndurance {
    static void progress(Instrumentation test, String text) {
        Bundle result = new Bundle();
        result.putString("progress", text);
        test.sendStatus(1, result);
    }

    static String telegram(Context app) throws Exception {
        TelegramApiCredentialStore.Credentials config = new TelegramApiCredentialStore(app).load();
        if (config == null) return "SKIP Telegram session not configured";
        TdJsonTelegramSessionClient client = new TdJsonTelegramSessionClient(app, config.apiId, config.apiHash);
        try {
            CompletableFuture<Boolean> ready = new CompletableFuture<>();
            client.start(state -> {
                if (state == TelegramAuthorizationFlow.State.READY) ready.complete(true);
                else if (state != TelegramAuthorizationFlow.State.INITIALIZING) ready.complete(false);
            }, error -> { if (error != null) ready.complete(false); });
            if (!ready.get(45, TimeUnit.SECONDS)) return "SKIP Telegram session not ready";
            CompletableFuture<TelegramPublicContent> recent = new CompletableFuture<>();
            client.previewRecentPosts("telegram", recent::complete);
            TelegramPublicContent first = recent.get(35, TimeUnit.SECONDS);
            if (first == null || first.posts.isEmpty()) throw new IOException("No TDLib posts");
            TelegramPostPagination pages = new TelegramPostPagination(first.posts);
            CompletableFuture<TelegramPublicContent> older = new CompletableFuture<>();
            client.previewRecentPosts("telegram", pages.before(), older::complete);
            TelegramPublicContent next = older.get(35, TimeUnit.SECONDS);
            int count = next == null ? 0 : pages.acceptOlder(next.posts).size();
            if (count == 0) throw new IOException("No older TDLib posts");
            return "PASS @telegram TDLib recent=" + first.posts.size() + " older=" + count;
        } finally { client.closeTransport(); }
    }

    static String loop(Instrumentation test, ExoPlayer player, AtomicInteger frames, int minutes) throws Exception {
        Context app = test.getTargetContext();
        VoskModelStore models = new VoskModelStore(app, key -> new ModelRuntime());
        OriginalAudioCaptionGenerator asr = new OriginalAudioCaptionGenerator(app, models);
        ArrayBlockingQueue<Integer> events = new ArrayBlockingQueue<>(8);
        TextToSpeech tts = new TextToSpeech(app, events::offer);
        File wave = File.createTempFile("endurance-", ".wav", app.getCacheDir());
        M2mTranslation engine = null;
        try {
            if (!Integer.valueOf(0).equals(events.poll(20, TimeUnit.SECONDS))) throw new IOException("TTS init");
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                public void onStart(String id) {}
                public void onDone(String id) { events.offer(0); }
                public void onError(String id) { events.offer(-1); }
            });
            String key = null;
            List<String> candidates = new ArrayList<>(Arrays.asList("zh","en","vi","zh-large","en-large","vi-large"));
            candidates.addAll(models.installedAddedModels());
            for (String k : candidates) {
                String lang = VoskModelStore.speechLanguage(k);
                if (Arrays.asList("zh","en","vi").contains(lang) && models.isDownloaded(k)
                        && localVoice(tts, lang)) { key = k; break; }
            }
            if (key == null) return "SKIP no matching offline voice and installed Vosk model";
            String source = VoskModelStore.speechLanguage(key);
            String sentence = source.equals("zh") ? "你好，今天天气很好，我们一起去公园散步。"
                    : source.equals("en") ? "Hello everyone. Today we are going for a walk in the park."
                    : "Xin chào các bạn. Hôm nay chúng ta cùng đi dạo trong công viên.";
            synthesize(tts, events, wave, sentence);
            M2mModelStore store = new M2mModelStore(app, false);
            if (!store.installed()) store = new M2mModelStore(app, true);
            if (!store.installed()) return "SKIP M2M100 missing";
            engine = new M2mTranslation(store, null, false);
            Tasks.await(engine.prepare(), 120, TimeUnit.SECONDS);
            long started = SystemClock.elapsedRealtime(), last = started, peak = 0;
            int cycles = 0, previous = frames.get(), loops = 0;
            AtomicInteger repeats = new AtomicInteger();
            test.runOnMainSync(() -> player.addListener(new androidx.media3.common.Player.Listener() {
                @Override public void onMediaItemTransition(androidx.media3.common.MediaItem item, int reason) {
                    if (reason == androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) repeats.incrementAndGet();
                }
            }));
            if (!localVoice(tts, "vi")) return "SKIP Vietnamese offline voice unavailable";
            File spoken = File.createTempFile("endurance-out-", ".wav", app.getCacheDir());
            try {
                do {
                    long tick = SystemClock.elapsedRealtime();
                    CompletableFuture<String> transcript = new CompletableFuture<>();
                    asr.generate(android.net.Uri.fromFile(wave), 0, key, new OriginalAudioCaptionGenerator.Callback() {
                        public boolean isCancelled() { return transcript.isCancelled(); }
                        public void onStatus(String status) {}
                        public void onCues(List<TranscriptCue> cues) {}
                        public void onFinished(List<TranscriptCue> cues, String status) {
                            transcript.complete(cues.isEmpty() ? "" : cues.get(0).sourceText);
                        }
                    });
                    String text = transcript.get(120, TimeUnit.SECONDS);
                    if (text.trim().isEmpty()) throw new IOException("No ASR output for " + source);
                    String target = source.equals("vi") ? "en" : "vi";
                    String translated = Tasks.await(engine.translate(source, target, text, true, 1), 90, TimeUnit.SECONDS);
                    if (source.equals("vi")) translated = Tasks.await(engine.translate("en", "vi", translated, false, 1),
                            90, TimeUnit.SECONDS);
                    if (translated.trim().isEmpty()) throw new IOException("Empty translation");
                    synthesize(tts, events, spoken, translated);
                    cycles++;
                    Thread.sleep(Math.max(0, 12_000 - (SystemClock.elapsedRealtime() - tick)));
                    int current = frames.get();
                    if (current <= previous) throw new IOException("No new frames in cycle " + cycles);
                    previous = current;
                    peak = Math.max(peak, android.os.Debug.getPss());
                    long now = SystemClock.elapsedRealtime();
                    if (cycles == 1 || now - last >= 60_000) {
                        progress(test, "seconds=" + (now-started)/1000 + " cycles=" + cycles + " frames=" + current
                                + " repeats=" + repeats.get() + " peakPssKiB=" + peak);
                        last = now;
                    }
                } while (SystemClock.elapsedRealtime() - started < minutes * 60_000L);
                loops = repeats.get();
                if (loops < minutes * 4) throw new IOException("Insufficient repeats: " + loops);
                return "PASS minutes=" + minutes + " repeats=" + loops + " frames=" + previous + " ASR=" + source
                        + " translation+TTS cycles=" + cycles + " sampledPeakPssKiB=" + peak;
            } finally { Files.deleteIfExists(spoken.toPath()); }
        } finally {
            tts.shutdown();
            asr.close();
            models.close();
            if (engine != null) engine.close();
            Files.deleteIfExists(wave.toPath());
        }
    }

    private static boolean localVoice(TextToSpeech tts, String lang) {
        Locale language = lang.equals("zh") ? Locale.CHINA : lang.equals("en") ? Locale.US : Locale.forLanguageTag("vi-VN");
        return tts.setLanguage(language) >= 0 && tts.getVoice() != null && !tts.getVoice().isNetworkConnectionRequired();
    }

    private static void synthesize(TextToSpeech tts, BlockingQueue<Integer> events, File wave, String text)
            throws Exception {
        if (tts.synthesizeToFile(text, new Bundle(), wave, UUID.randomUUID().toString()) != 0
                || !Integer.valueOf(0).equals(events.poll(25, TimeUnit.SECONDS)) || wave.length() <= 44)
            throw new IOException("TTS output missing");
    }
}
