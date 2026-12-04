package com.aiplayer.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** App-private video downloads. Callbacks are dispatched on the main thread. */
final class SavedVideoStore {
    private static final OkHttpClient DOWNLOAD_CLIENT = PublicVideoHttp.client().newBuilder()
            .followRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    interface Callback { void done(File file, Exception error); }
    interface Progress { void update(long bytes, long total); }

    static final class Download {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile Call activeCall;
        void cancel() {
            cancelled.set(true);
            Call call = activeCall;
            if (call != null) call.cancel();
        }
        boolean isCancelled() { return cancelled.get(); }
    }

    private final Context context;
    private final SharedPreferences metadata;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private static boolean downloadPartialsChecked;

    SavedVideoStore(Context context) {
        this.context = context.getApplicationContext();
        metadata = this.context.getSharedPreferences("saved_video_metadata", Context.MODE_PRIVATE);
        cleanAbandonedDownloadPartials(new File(this.context.getFilesDir(), "saved_videos"));
    }

    private static synchronized void cleanAbandonedDownloadPartials(File directory) {
        if (downloadPartialsChecked) return;
        downloadPartialsChecked = true;
        // The first store in this process is created before any URL download can write a partial.
        File[] partials = directory.listFiles(file -> file.isFile()
                && file.getName().startsWith("video_") && file.getName().endsWith(".part"));
        if (partials != null) {
            for (File partial : partials) partial.delete();
        }
    }

    static String sourceKey(VideoSourceResolver.Source source) {
        return source.kind == VideoSourceResolver.Kind.DIRECT_FILE
                ? VideoUrlPolicy.directSourceKey(source.url) : telegramKey(source);
    }

    static String telegramKey(VideoSourceResolver.Source source) {
        if (source.kind == VideoSourceResolver.Kind.TELEGRAM_PRIVATE_POST) {
            String[] parts = source.url.getPath().replaceFirst("/$", "").split("/");
            return "c/" + parts[2] + "/" + parts[parts.length - 1];
        }
        return source.kind == VideoSourceResolver.Kind.TELEGRAM_PUBLIC_POST
                ? source.channel.toLowerCase(java.util.Locale.ROOT) + "/" + source.postId : null;
    }

    File findBySource(String key) {
        if (key == null) return null;
        for (File file : list()) {
            if (key.equals(metadata.getString(file.getName() + ".key", null))) return file;
        }
        return null;
    }

    void remember(File file, String source, String key, String title) {
        String filename = file.getName();
        metadata.edit().putString(filename + ".source", source)
                .putString(filename + ".key", key)
                .putString(filename + ".title", cleanTitle(title))
                .apply();
    }

    void forget(File file) {
        String name = file.getName();
        metadata.edit().remove(name + ".source").remove(name + ".key").remove(name + ".title").apply();
    }

    String displayName(File file) {
        String title = metadata.getString(file.getName() + ".title", null);
        return title == null || title.isEmpty() ? file.getName() : title;
    }

    String sourceLabel(File file) {
        String name = file.getName();
        String previous = name.startsWith("telegram_") ? "Telegram"
                : name.startsWith("video_") ? "URL" : name.startsWith("shared_") ? "Chia sẻ" : "";
        return metadata.getString(name + ".source", previous);
    }

    String telegramPostAddress(File file) {
        if (!"Telegram".equals(sourceLabel(file))) return null;
        String key = metadata.getString(file.getName() + ".key", null);
        return key == null ? null : "https://t.me/" + key;
    }

    static String nameFromUrl(String url) {
        return url == null ? null : android.net.Uri.parse(url).getLastPathSegment();
    }

    private static String cleanTitle(String title) {
        if (title == null) return null;
        String clean = title.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
        return clean.substring(0, Math.min(clean.length(), 180));
    }

    File[] list() {
        File[] files = directory().listFiles(file -> file.isFile() && !file.getName().endsWith(".part"));
        if (files == null) return new File[0];
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        return files;
    }

    File directory() {
        File dir = new File(context.getFilesDir(), "saved_videos");
        if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("Cannot create video directory");
        return dir;
    }

    Download download(String address, boolean offerPlayback, Progress progress, Callback callback) {
        Download task = new Download();
        executor.execute(() -> {
            File temp = null;
            Response response = null;
            try {
                URL url = VideoUrlPolicy.requireHttps(address);
                URL originalUrl = url;
                for (int redirects = 0; ; redirects++) {
                    if (task.isCancelled()) throw new IOException(UiText.label("player.download_cancelled"));
                    if (!offerPlayback) VideoUrlPolicy.requireDownloadablePath(url);
                    Call call = DOWNLOAD_CLIENT.newCall(new Request.Builder().url(url)
                            .header("Accept-Encoding", "identity").build());
                    task.activeCall = call;
                    if (task.isCancelled()) throw new IOException(UiText.label("player.download_cancelled"));
                    response = call.execute();
                    int status = response.code();
                    if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                        if (redirects >= VideoUrlPolicy.MAX_REDIRECTS) throw new IOException(UiText.label("player.too_many_redirects"));
                        URL next = VideoUrlPolicy.redirect(url, response.header("Location"));
                        response.body().close();
                        response = null;
                        url = next;
                        continue;
                    }
                    if (status != 200) {
                        throw new IOException(VideoUrlPolicy.downloadHttpError(status));
                    }
                    break;
                }
                String contentType = response.header("Content-Type");
                try (java.io.BufferedInputStream input = new java.io.BufferedInputStream(response.body().byteStream())) {
                    input.mark(WebVideoFinder.PREFIX_BYTES);
                    WebVideoFinder.Kind kind = WebVideoFinder.inspect(
                            WebVideoFinder.readPrefix(input, WebVideoFinder.PREFIX_BYTES), contentType);
                    if (task.isCancelled()) throw new IOException(UiText.label("player.download_cancelled"));
                    if (kind == WebVideoFinder.Kind.PAGE) throw new WebVideoFinder.PageResponse();
                    if (kind == WebVideoFinder.Kind.HLS || kind == WebVideoFinder.Kind.DASH) {
                        if (offerPlayback) throw new WebVideoFinder.StreamResponse(url, kind);
                        throw new IOException(VideoUrlPolicy.streamingMessage());
                    }
                    if (kind == WebVideoFinder.Kind.OTHER) {
                        throw new IOException(UiText.label("player.response_not_video"));
                    }
                    input.reset();
                    String extension = VideoUrlPolicy.downloadExtension(url, originalUrl, contentType);
                    String name = "video_" + System.currentTimeMillis() + "_" +
                            java.util.UUID.randomUUID().toString().substring(0, 8) + extension;
                    File dir = directory();
                    File destination = new File(dir, name);
                    temp = new File(dir, name + ".part");
                    long length = response.body().contentLength();
                    if (length > VideoUrlPolicy.MAX_BYTES) throw new IOException(UiText.label("player.video_limit"));
                    if (length > 0) StorageSpace.require(dir, length + StorageSpace.VIDEO_RESERVE);
                    main.post(() -> progress.update(0, length));
                    long bytes = 0;
                    long lastUpdate = 0;
                    try (FileOutputStream output = new FileOutputStream(temp)) {
                        byte[] buffer = new byte[65536];
                        int n;
                        while ((n = input.read(buffer)) != -1) {
                            if (task.isCancelled()) throw new IOException(UiText.label("player.download_cancelled"));
                            bytes += n;
                            if (bytes > VideoUrlPolicy.MAX_BYTES) throw new IOException(UiText.label("player.video_limit"));
                            StorageSpace.require(dir, n + StorageSpace.WRITE_RESERVE);
                            output.write(buffer, 0, n);
                            long now = SystemClock.elapsedRealtime();
                            if (now - lastUpdate > 300) {
                                lastUpdate = now;
                                long current = bytes;
                                main.post(() -> progress.update(current, length));
                            }
                        }
                        output.getFD().sync();
                    }
                    if (task.isCancelled()) throw new IOException(UiText.label("player.download_cancelled"));
                    if (length >= 0 && bytes != length) throw new IOException(UiText.label("player.download_incomplete"));
                    validateVideo(temp);
                    if (task.isCancelled()) throw new IOException(UiText.label("player.download_cancelled"));
                    if (!temp.renameTo(destination)) throw new IOException(UiText.label("player.save_video_failed"));
                    main.post(() -> callback.done(destination, null));
                }
            } catch (Exception error) {
                if (temp != null) temp.delete();
                main.post(() -> callback.done(null, error));
            } finally {
                task.activeCall = null;
                if (response != null) response.body().close();
            }
        });
        return task;
    }

    static void validateVideo(File file) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getPath());
            for (int index = 0; index < extractor.getTrackCount(); index++) {
                String mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("video/")) continue;
                extractor.selectTrack(index);
                if (extractor.getSampleTime() >= 0) return;
                extractor.unselectTrack(index);
            }
        } catch (IOException | RuntimeException invalid) {
            throw new IOException(UiText.label("player.download_invalid_video"), invalid);
        } finally {
            extractor.release();
        }
        throw new IOException(UiText.label("player.no_video_track"));
    }
}
