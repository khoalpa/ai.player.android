package com.aiplayer.android;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@UnstableApi
final class OnlineVideoExport {
    interface AcquireSource {
        void acquire(BooleanSupplier cancelled, Consumer<MediaSource> ready,
                     Consumer<String> failure, Consumer<Runnable> cleanup);
    }

    private static final long NO_PROGRESS_MS = 60_000;
    private final MainActivity activity;
    private final AppSettings settings;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Job job;
    private AlertDialog options;
    private boolean closed;

    private static final class Job {
        final long start;
        final long end;
        final List<TranscriptCue> cues;
        final TranscriptExport.Content subtitles;
        final File file;
        volatile boolean cancelled;
        StreamMp4Export render;
        Runnable cleanup;
        AlertDialog dialog;
        ProgressBar progress;
        TextView status;
        String srt;
        long lastPosition;
        long stalledSince = android.os.SystemClock.elapsedRealtime();
        boolean choosing;
        boolean copying;
        boolean writingSubtitles;

        Job(long start, long end, List<TranscriptCue> cues, TranscriptExport.Content subtitles, File file) {
            this.start = start;
            this.end = end;
            this.cues = cues;
            this.subtitles = subtitles;
            this.file = file;
        }
    }

    OnlineVideoExport(MainActivity activity, AppSettings settings) {
        this.activity = activity;
        this.settings = settings;
    }

    void show(ExoPlayer source, StreamingCaptions captions, AcquireSource acquire) {
        if (closed) return;
        if (job != null || options != null) {
            notify(ui("export.busy"));
            return;
        }
        if (source.isCurrentMediaItemLive()) {
            notify(ui("export.live_unavailable"));
            return;
        }
        long duration = source.getDuration();
        if (duration <= 0 || source.getCurrentMediaItem() == null) {
            notify(ui("export.not_ready"));
            return;
        }
        boolean resumeOnDismiss = source.getPlayWhenReady();
        source.pause();
        long position = Math.max(0, Math.min(source.getCurrentPosition(), duration - 1));
        List<TranscriptCue> subtitles = captions.snapshotCues();
        Format quality = source.getVideoFormat();
        LinearLayout body = WebVideoDialogLayout.body(activity);

        RadioGroup mode = new RadioGroup(activity);
        RadioButton clip = radio(mode, "export.clip");
        RadioButton whole = radio(mode, "export.whole");
        WebVideoDialogLayout.add(body, mode, 4);
        boolean canClip = source.isCurrentMediaItemSeekable();
        clip.setEnabled(canClip);
        mode.check(canClip ? clip.getId() : whole.getId());

        LinearLayout times = WebVideoDialogLayout.column(activity);
        long defaultStart = Math.min(position / 1000 * 1000, Math.max(0, duration - 1000));
        EditText from = time(times, "export.from", defaultStart);
        EditText to = time(times, "export.to", Math.min(duration, defaultStart + 30_000));
        WebVideoDialogLayout.add(body, times, 4);
        times.setVisibility(canClip ? View.VISIBLE : View.GONE);
        mode.setOnCheckedChangeListener((group, id) -> times.setVisibility(id == clip.getId() ? View.VISIBLE : View.GONE));
        TextView hint = new TextView(activity);
        hint.setText(ui(canClip ? "export.keyframe_note" : "export.sequential_note"));
        WebVideoDialogLayout.add(body, hint, 4);

        Spinner srt = new Spinner(activity);
        if (!subtitles.isEmpty()) {
            TextView title = new TextView(activity);
            title.setText(ui("export.subtitle_file"));
            WebVideoDialogLayout.add(body, title, 12);
            var adapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item,
                    List.of(ui("common.off"), ui("player.stream_original"), ui("player.stream_translation"),
                            ui("export.bilingual")));
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            srt.setAdapter(adapter);
            WebVideoDialogLayout.add(body, srt, 0);
        }
        AlertDialog dialog = new PlayerAppearance.DialogBuilder(activity, settings)
                .setTitle(ui("export.title")).setView(WebVideoDialogLayout.scroll(body))
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("export.title"), null).create();
        dialog.setOnDismissListener(ignored -> {
            if (options == dialog) {
                options = null;
                if (!closed && resumeOnDismiss) source.play();
            }
        });
        options = dialog;
        PlayerAppearance.showDialog(dialog, settings);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> {
            long start = 0;
            long end = duration;
            if (mode.getCheckedRadioButtonId() == clip.getId()) {
                try {
                    start = VideoExportRange.parse(from.getText().toString());
                    end = VideoExportRange.parse(to.getText().toString());
                    if (to.getText().toString().equals(VideoExportRange.format(duration))) end = duration;
                    if (start >= end || end > duration) throw new IllegalArgumentException();
                } catch (IllegalArgumentException invalid) {
                    to.setError(ui("export.invalid_range"));
                    return;
                }
            }
            int subtitleIndex = srt.getSelectedItemPosition();
            TranscriptExport.Content content = subtitleIndex > 0
                    ? TranscriptExport.Content.values()[subtitleIndex - 1] : null;
            options = null;
            dialog.dismiss();
            begin(start, end, subtitles, content, quality, acquire);
        });
    }

    private RadioButton radio(RadioGroup group, String label) {
        RadioButton option = new RadioButton(activity);
        option.setId(View.generateViewId());
        option.setText(ui(label));
        group.addView(option);
        return option;
    }

    private EditText time(LinearLayout body, String key, long initial) {
        TextView label = new TextView(activity);
        label.setText(ui(key));
        WebVideoDialogLayout.add(body, label, 4);
        EditText input = new EditText(activity);
        input.setSingleLine();
        input.setText(VideoExportRange.format(initial));
        WebVideoDialogLayout.add(body, input, 0);
        return input;
    }

    private void begin(long start, long end, List<TranscriptCue> cues, TranscriptExport.Content subtitles,
                       Format quality, AcquireSource acquire) {
        if (closed || job != null) return;
        File staging;
        try {
            File cache = new File(activity.getCacheDir(), "stream-exports");
            Files.createDirectories(cache.toPath());
            File[] stale = cache.listFiles(file -> file.isFile()
                    && file.lastModified() < System.currentTimeMillis() - 24 * 60 * 60_000L);
            if (stale != null) for (File file : stale) file.delete();
            long expected = quality == null || quality.bitrate <= 0 ? 0
                    : (quality.bitrate + 384_000L) * (end - start) / 8_000;
            StorageSpace.require(cache, expected + StorageSpace.VIDEO_RESERVE);
            staging = File.createTempFile("export-", ".mp4", cache);
        } catch (IOException error) {
            notify(StorageSpace.isLowSpace(error.getMessage())
                    ? activity.displayFailure(error.getMessage()) : ui("export.failed"));
            return;
        }
        Job active = new Job(start, end, cues, subtitles, staging);
        job = active;
        progress(active, "export.preparing");
        monitor(active);
        try {
            acquire.acquire(() -> closed || active.cancelled || job != active, mediaSource -> {
                if (job != active || active.cancelled) return;
                try {
                    active.render = new StreamMp4Export(activity, active.file, mediaSource, start, end,
                            quality == null ? 0 : quality.width, quality == null ? 0 : quality.height,
                            (actualStart, actualEnd, error) -> ready(active, actualStart, actualEnd, error));
                    active.render.start();
                } catch (RuntimeException failure) {
                    cancelRender(active, "export.failed");
                }
            }, error -> discard(active, error), cleanup -> {
                if (job == active && !active.cancelled) active.cleanup = cleanup;
                else cleanup.run();
            });
        } catch (RuntimeException failure) {
            cancelRender(active, "export.failed");
        }
    }

    private void progress(Job active, String label) {
        LinearLayout body = WebVideoDialogLayout.body(activity);
        active.status = new TextView(activity);
        active.status.setText(ui(label));
        WebVideoDialogLayout.add(body, active.status, 8);
        active.progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        active.progress.setMax(100);
        active.progress.setIndeterminate(true);
        WebVideoDialogLayout.add(body, active.progress, 8);
        active.dialog = new PlayerAppearance.DialogBuilder(activity, settings)
                .setTitle(ui("export.title")).setView(body)
                .setNegativeButton(ui("common.cancel"), (dialog, which) -> {
                    if (active.copying) active.cancelled = true;
                    else cancelRender(active, null);
                }).create();
        active.dialog.setCanceledOnTouchOutside(false);
        active.dialog.setOnCancelListener(ignored -> {
            if (active.copying) active.cancelled = true;
            else cancelRender(active, null);
        });
        PlayerAppearance.showDialog(active.dialog, settings);
    }

    private void monitor(Job active) {
        main.postDelayed(() -> {
            if (job != active || active.cancelled || active.choosing || active.copying) return;
            long now = android.os.SystemClock.elapsedRealtime();
            if (active.render != null) {
                long position = active.render.positionMs();
                if (position > active.lastPosition) {
                    active.lastPosition = position;
                    active.stalledSince = now;
                }
                active.progress.setIndeterminate(false);
                active.progress.setProgress((int) Math.max(0, Math.min(99,
                        (position - active.start) * 100 / (active.end - active.start))));
            }
            if (now - active.stalledSince > NO_PROGRESS_MS) cancelRender(active, "export.stalled");
            else monitor(active);
        }, 500);
    }

    private void ready(Job active, long start, long end, String error) {
        if (job != active) return;
        if (active.cancelled || error != null) {
            discard(active, active.cancelled || "export.cancelled".equals(error) ? null : ui(error));
            return;
        }
        if (active.subtitles != null) {
            active.srt = TranscriptExport.render(VideoExportRange.subtitles(active.cues, start, end),
                    active.subtitles, TranscriptExport.Format.SRT);
        }
        releaseSource(active);
        dismissProgress(active);
        active.render = null;
        active.choosing = true;
        Intent intent = document("video/mp4", "AI Player " + System.currentTimeMillis() + ".mp4");
        try {
            activity.chooseOnlineExportDocument(intent);
        } catch (RuntimeException failure) {
            discard(active, ui("export.failed"));
        }
    }

    void documentResult(Uri uri) {
        Job active = job;
        if (active == null || !active.choosing) return;
        active.choosing = false;
        if (uri == null || closed) {
            discard(active, active.writingSubtitles ? ui("export.video_saved") : null);
            return;
        }
        active.copying = true;
        progress(active, "export.writing");
        new Thread(() -> {
            boolean saved = false;
            try (OutputStream output = activity.getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new IOException("Missing output");
                if (active.writingSubtitles) {
                    if (!active.cancelled) output.write(active.srt.getBytes(StandardCharsets.UTF_8));
                } else {
                    copyVideo(active, output);
                }
                saved = !active.cancelled;
            } catch (IOException | RuntimeException failure) {
                saved = false;
            }
            String leftover = null;
            if (!saved) {
                try {
                    if (!DocumentsContract.deleteDocument(activity.getContentResolver(), uri)) {
                        leftover = documentName(uri);
                    }
                } catch (Exception ignored) {
                    leftover = documentName(uri);
                }
            }
            boolean success = saved;
            String remainingFile = leftover;
            main.post(() -> copied(active, success, remainingFile));
        }, "online-video-export").start();
    }

    private void copyVideo(Job active, OutputStream output) throws IOException {
        try (InputStream input = Files.newInputStream(active.file.toPath())) {
            byte[] bytes = new byte[256 * 1024];
            long copied = 0;
            int progress = -1;
            for (int read; !active.cancelled && (read = input.read(bytes)) >= 0;) {
                output.write(bytes, 0, read);
                copied += read;
                int percent = (int) Math.min(100, copied * 100 / Math.max(1, active.file.length()));
                if (percent == progress) continue;
                progress = percent;
                main.post(() -> {
                    if (job == active && active.copying && !active.cancelled) {
                        active.progress.setIndeterminate(false);
                        active.progress.setProgress(percent);
                    }
                });
            }
        }
    }

    private String documentName(Uri uri) {
        try (var cursor = activity.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        } catch (RuntimeException ignored) {
            // The provider may restrict metadata access after a failed write.
        }
        String name = uri.getLastPathSegment();
        return name == null ? uri.toString() : name;
    }

    private void copied(Job active, boolean saved, String leftover) {
        active.copying = false;
        if (job != active) {
            active.file.delete();
            return;
        }
        dismissProgress(active);
        if (!saved || closed) {
            discard(active, leftover != null ? activity.ui("export.partial_file", "name", leftover)
                    : closed || active.cancelled ? null : ui("export.failed"));
        } else if (!active.writingSubtitles && active.srt != null && !TextChecks.isBlank(active.srt)) {
            active.file.delete();
            active.writingSubtitles = true;
            active.choosing = true;
            try {
                activity.chooseOnlineExportDocument(document(TranscriptExport.Format.SRT.mimeType, "AI Player.srt"));
            } catch (RuntimeException failure) {
                discard(active, ui("export.video_saved"));
            }
        } else {
            discard(active, ui(active.writingSubtitles ? "export.both_saved"
                    : active.srt == null ? "export.video_saved" : "export.no_subtitles_in_clip"));
        }
    }

    private Intent document(String type, String title) {
        return new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type).putExtra(Intent.EXTRA_TITLE, title);
    }

    private void cancelRender(Job active, String error) {
        if (job != active) return;
        active.cancelled = true;
        if (active.render != null) active.render.cancel();
        else discard(active, null);
        if (!closed && error != null) notify(ui(error));
    }

    private void discard(Job active, String message) {
        if (job != active) return;
        active.cancelled = true;
        job = null;
        releaseSource(active);
        dismissProgress(active);
        if (!active.copying) active.file.delete();
        if (!closed && message != null) notify(message);
    }

    private void releaseSource(Job active) {
        Runnable cleanup = active.cleanup;
        active.cleanup = null;
        if (cleanup != null) cleanup.run();
    }

    private void dismissProgress(Job active) {
        if (active.dialog != null) {
            active.dialog.dismiss();
            active.dialog = null;
        }
    }

    void stopRendering() {
        AlertDialog dialog = options;
        options = null;
        if (dialog != null) dialog.dismiss();
        Job active = job;
        if (active != null && !active.copying && !active.choosing) cancelRender(active, null);
    }

    void close() {
        closed = true;
        stopRendering();
        if (job != null) discard(job, null);
        main.removeCallbacksAndMessages(null);
    }

    private String ui(String key) { return activity.ui(key); }
    private void notify(String message) {
        android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_LONG).show();
    }
}
