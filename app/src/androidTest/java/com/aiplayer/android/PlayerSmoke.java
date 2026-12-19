package com.aiplayer.android;

import android.app.Instrumentation;
import android.content.Context;
import android.media.ImageReader;
import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import java.util.concurrent.atomic.AtomicInteger;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import com.google.android.gms.tasks.Tasks;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

/** Exercises installed code with private temporary files, without changing user settings. */
final class PlayerSmoke {
    interface Probe { String run() throws Exception; }

    static JSONObject run(Instrumentation test) throws Exception {
        Context app = test.getTargetContext();
        JSONObject report = new JSONObject();
        check(report, "manual", () -> manual(app));
        check(report, "telegramPagination", PlayerSmoke::telegram);
        check(report, "video", () -> video(test, 0));
        check(report, "tts", () -> speech(app));
        check(report, "translation", () -> translate(app));
        return report;
    }

    private static void check(JSONObject report, String name, Probe probe) throws Exception {
        try { report.put(name, probe.run()); }
        catch (Exception | LinkageError e) { report.put(name, "FAIL " + e); }
    }

    private static void require(boolean ok, String reason) throws IOException {
        if (!ok) throw new IOException(reason);
    }

    private static String manual(Context app) throws Exception {
        List<TranscriptCue> cues = Arrays.asList(new TranscriptCue(0, 1500, "Hello"),
                new TranscriptCue(1600, 3000, "Goodbye"));
        String text = ManualTranscriptTranslation.export("sample", cues, "Translate")
                .replace("Hello", "Xin chào").replace("Goodbye", "Tạm biệt");
        List<String> expected = Arrays.asList("Xin chào", "Tạm biệt");
        require(ManualTranscriptTranslation.validate(text, "sample", cues).translations.equals(expected), "paste");
        File file = File.createTempFile("smoke-", ".txt", app.getCacheDir());
        try {
            Files.write(file.toPath(), ("\uFEFF" + text.replace("\n", "\r\n")).getBytes(StandardCharsets.UTF_8));
            try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                require(ManualTranscriptTranslation.validate(reader, "sample", cues).translations.equals(expected), "file");
            }
            try (Writer out = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8)) {
                for (int i = 0; i <= ManualTranscriptTranslation.MAX_CHARS / 10; i++) out.write("# 1234567\n");
            }
            try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                ManualTranscriptTranslation.validate(reader, "sample", cues);
                throw new IOException("oversize accepted");
            } catch (ManualTranscriptTranslation.TooLarge expectedLimit) { /* expected */ }
            try (Reader reader = new StringReader(text) {
                @Override public int read(char[] b, int off, int len) throws IOException {
                    Thread.currentThread().interrupt();
                    return super.read(b, off, len);
                }
            }) {
                ManualTranscriptTranslation.validate(reader, "sample", cues);
                throw new IOException("cancel ignored");
            } catch (CancellationException expectedCancel) { /* expected */ }
            finally { Thread.interrupted(); }
            require(new SubtitleChunker(expected.get(0), false, true).page(500, 1500).equals(expected.get(0)), "subtitle");
            return "PASS text,file,limit,cancel,subtitle";
        } finally { Files.deleteIfExists(file.toPath()); }
    }

    private static TelegramPublicContent.Post post(int n) {
        return new TelegramPublicContent.Post("https://t.me/testchannel/" + n, "", "", "", "", false);
    }

    private static String telegram() throws Exception {
        TelegramPreviewWindow window = new TelegramPreviewWindow();
        TelegramPostPagination pages = new TelegramPostPagination(Arrays.asList(post(102), post(101)));
        for (int n = 100; n > 0; n--) {
            int top = (100 - n) * 900;
            require(window.shouldScan(top, 800, false) && window.shouldLoad(top, top + 800), "viewport");
            require(pages.acceptOlder(Arrays.asList(post(n + 1), post(n))).size() == 1, "duplicate");
        }
        return "PASS 100 synthetic posts";
    }

    static JSONObject endurance(Instrumentation test, int minutes) throws Exception {
        if (minutes != 1 && minutes != 60) throw new IllegalArgumentException("Use 1 or 60 minutes");
        JSONObject report = new JSONObject();
        check(report, "telegram", () -> PlayerEndurance.telegram(test.getTargetContext()));
        PlayerEndurance.progress(test, report.toString());
        check(report, "playback", () -> video(test, minutes));
        return report;
    }

    private static String video(Instrumentation test, int minutes) throws Exception {
        File file = File.createTempFile("smoke-", ".mp4", test.getTargetContext().getCacheDir());
        ExoPlayer[] player = new ExoPlayer[1];
        ImageReader output = ImageReader.newInstance(1280, 720, android.graphics.ImageFormat.PRIVATE, 3);
        AtomicInteger frames = new AtomicInteger();
        output.setOnImageAvailableListener(reader -> {
            try (android.media.Image image = reader.acquireLatestImage()) {
                if (image != null) frames.incrementAndGet();
            }
        }, new android.os.Handler(android.os.Looper.getMainLooper()));
        try (InputStream input = test.getContext().getAssets().open("smoke.mp4")) {
            Files.copy(input, file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Context context = test.getTargetContext();
            test.runOnMainSync(() -> {
                ExoPlayer p = new ExoPlayer.Builder(context,
                        new DefaultRenderersFactory(context).setEnableDecoderFallback(true)).build();
                player[0] = p;
                p.setVideoSurface(output.getSurface());
                p.setVolume(0);
                if (minutes > 0) p.setRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ONE);
                p.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)));
                p.prepare();
                p.play();
            });
            long start = awaitPlayback(test, player[0], frames, 0, 0);
            if (minutes > 0) return PlayerEndurance.loop(test, player[0], frames, minutes);
            long[] seek = new long[2];
            test.runOnMainSync(() -> {
                ExoPlayer p = player[0];
                p.pause();
                seek[0] = p.getDuration() / 2;
                seek[1] = p.getCurrentPosition();
            });
            Thread.sleep(250);
            long[] paused = new long[1];
            test.runOnMainSync(() -> paused[0] = player[0].getCurrentPosition());
            require(seek[0] > 0 && Math.abs(paused[0] - seek[1]) < 100, "pause or duration");
            int before = frames.get();
            test.runOnMainSync(() -> { player[0].seekTo(seek[0]); player[0].play(); });
            long end = awaitPlayback(test, player[0], frames, before, seek[0]);
            return "PASS ExoPlayer frames=" + frames.get() + " play=" + start + " seek=" + seek[0] + " resumed=" + end;
        } finally {
            test.runOnMainSync(() -> {
                if (player[0] != null) player[0].release();
                output.setOnImageAvailableListener(null, null);
                output.close();
            });
            Files.deleteIfExists(file.toPath());
        }
    }

    private static long awaitPlayback(Instrumentation test, ExoPlayer player, AtomicInteger frames,
                                      int before, long from) throws Exception {
        long[] state = new long[2];
        Exception[] error = new Exception[1];
        for (int i = 0; i < 150; i++) {
            Thread.sleep(100);
            test.runOnMainSync(() -> {
                error[0] = player.getPlayerError();
                state[0] = player.getCurrentPosition();
                state[1] = player.getPlaybackState();
            });
            if (error[0] != null) throw error[0];
            if (frames.get() >= before + 2 && state[0] >= from + 200) return state[0];
        }
        throw new IOException("state=" + state[1] + " position=" + state[0] + " frames=" + frames.get());
    }

    private static String speech(Context app) throws Exception {
        ArrayBlockingQueue<Integer> events = new ArrayBlockingQueue<>(4);
        File file = File.createTempFile("smoke-", ".wav", app.getCacheDir());
        TextToSpeech tts = new TextToSpeech(app, events::offer);
        try {
            require(Integer.valueOf(0).equals(events.poll(15, TimeUnit.SECONDS)), "TTS init");
            if (tts.setLanguage(Locale.forLanguageTag("vi-VN")) < 0) return "SKIP no Vietnamese voice";
            if (tts.getVoice() == null || tts.getVoice().isNetworkConnectionRequired()) return "SKIP no local voice";
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                public void onStart(String id) {}
                public void onDone(String id) { events.offer(0); }
                public void onError(String id) { events.offer(-1); }
            });
            require(tts.synthesizeToFile("Xin chào", new android.os.Bundle(), file, "smoke") == 0, "TTS request");
            require(Integer.valueOf(0).equals(events.poll(20, TimeUnit.SECONDS)) && file.length() > 44, "TTS audio");
            return "PASS vi-VN synthesis";
        } finally { tts.shutdown(); Files.deleteIfExists(file.toPath()); }
    }

    private static String translate(Context app) throws Exception {
        M2mModelStore store = new M2mModelStore(app, false);
        if (!store.installed()) store = new M2mModelStore(app, true);
        if (!store.installed()) return "SKIP no M2M100";
        M2mTranslation engine = new M2mTranslation(store, null, false);
        try {
            Tasks.await(engine.prepare(), 120, TimeUnit.SECONDS);
            String result = Tasks.await(engine.translate("zh", "vi", "你好，今天过得怎么样？", true, 1),
                    120, TimeUnit.SECONDS);
            require(result != null && result.matches(".*[a-zA-Z].*"), "no Latin text");
            return "PASS zh-vi output: " + result;
        } finally { engine.close(); }
    }
}
