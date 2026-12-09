package com.aiplayer.android;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.MediaFormatUtil;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.exoplayer.BaseRenderer;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.FormatHolder;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.source.MediaSource;

import java.io.File;
import java.io.IOException;
import java.util.Objects;

@UnstableApi
final class StreamMp4Export implements Player.Listener {
    interface Callback {
        void finished(long startMs, long endMs, String errorKey);
    }

    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final ExoPlayer reader;
    private final Writer writer;
    private final Callback callback;
    private boolean finished;

    StreamMp4Export(Context context, File file, MediaSource source, long fromMs, long toMs,
                    int maxWidth, int maxHeight, Callback callback) {
        this.callback = callback;
        writer = new Writer(file, fromMs * 1000, toMs * 1000);
        var loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(1_000, 4_000, 250, 750).build();
        reader = new ExoPlayer.Builder(context, (handler, video, audio, text, metadata) ->
                new Renderer[] {new Samples(C.TRACK_TYPE_VIDEO), new Samples(C.TRACK_TYPE_AUDIO)})
                .setLoadControl(loadControl).build();
        var selection = reader.getTrackSelectionParameters().buildUpon()
                .setForceHighestSupportedBitrate(true);
        if (maxWidth > 0 && maxHeight > 0) {
            selection.setMaxVideoSize(maxWidth, maxHeight);
        }
        reader.setTrackSelectionParameters(selection.build());
        reader.setSeekParameters(SeekParameters.NEXT_SYNC);
        reader.setPlaybackSpeed(8f);
        reader.addListener(this);
        reader.setMediaSource(source, fromMs == 0 ? C.TIME_UNSET : fromMs);
    }

    void start() {
        reader.prepare();
        reader.play();
    }

    long positionMs() { return reader.getCurrentPosition(); }

    @Override public void onTracksChanged(Tracks tracks) {
        if (finished || tracks.isEmpty()) return;
        if (!tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
            close("export.unsupported_tracks");
            return;
        }
        boolean audioSelected = tracks.isTypeSelected(C.TRACK_TYPE_AUDIO);
        if (!audioSelected && tracks.containsType(C.TRACK_TYPE_AUDIO)) {
            close("export.unsupported_tracks");
            return;
        }
        writer.expectAudio(audioSelected);
    }

    @Override public void onTimelineChanged(androidx.media3.common.Timeline timeline, int reason) {
        if (!finished && reader.isCurrentMediaItemLive()) close("export.live_unavailable");
    }

    @Override public void onPlaybackStateChanged(int state) {
        if (state == Player.STATE_ENDED) close(null);
    }

    @Override public void onPlayerError(androidx.media3.common.PlaybackException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof PublicVideoHttp.RangeUnsupportedException) {
                close("export.range_unavailable");
                return;
            }
        }
        close("export.failed");
    }

    void cancel() { close("export.cancelled"); }

    private void close(String error) {
        if (finished) return;
        finished = true;
        reader.removeListener(this);
        reader.release();
        if (!writer.finish() && error == null) error = "export.empty";
        long startMs = writer.startUs / 1000;
        callback.finished(startMs, error == null ? startMs + writer.durationMs() : startMs, error);
    }

    private final class Samples extends BaseRenderer {
        private final FormatHolder holder = new FormatHolder();
        private final DecoderInputBuffer input = new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
        private final boolean video;
        private boolean buffered;
        private boolean ended;
        private long offset = C.TIME_UNSET;
        private Format format;

        Samples(int trackType) {
            super(trackType);
            video = trackType == C.TRACK_TYPE_VIDEO;
        }

        @Override public String getName() { return video ? "MP4 video export" : "MP4 audio export"; }

        @Override public int supportsFormat(Format format) {
            String mime = format.sampleMimeType;
            boolean supported = video ? MimeTypes.VIDEO_H264.equals(mime) || MimeTypes.VIDEO_H265.equals(mime)
                    : MimeTypes.AUDIO_AAC.equals(mime);
            return RendererCapabilities.create(!supported ? C.FORMAT_UNSUPPORTED_TYPE
                    : format.drmInitData != null ? C.FORMAT_UNSUPPORTED_DRM : C.FORMAT_HANDLED);
        }

        @Override protected void onStreamChanged(Format[] formats, long startPositionUs, long offsetUs,
                                                MediaSource.MediaPeriodId id) {
            if (offset == C.TIME_UNSET) offset = offsetUs;
        }

        @Override protected void onPositionReset(long positionUs, boolean joining) {
            buffered = false;
            ended = false;
        }

        @Override public boolean isReady() { return ended || buffered || isSourceReady(); }
        @Override public boolean isEnded() { return ended; }

        @Override public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
            if (ended) return;
            try {
                for (int count = 0; count < 24; count++) {
                    if (!buffered) {
                        input.clear();
                        int result = readSource(holder, input, 0);
                        if (result == C.RESULT_FORMAT_READ) {
                            format = holder.format;
                            if (format == null) throw new IOException("Missing format");
                            writer.format(video, format);
                            continue;
                        }
                        if (result != C.RESULT_BUFFER_READ) return;
                        if (input.isEndOfStream()) {
                            endTrack();
                            return;
                        }
                        if (input.isEncrypted()) throw new IOException("Encrypted export sample");
                        input.flip();
                        if (input.data == null || !input.data.hasRemaining()) continue;
                        buffered = true;
                    }
                    long timeUs = input.timeUs - offset;
                    if (input.timeUs > positionUs + 500_000L) return;
                    if (writer.atEnd(video, input.isKeyFrame(), timeUs)) {
                        endTrack();
                        return;
                    }
                    if (!writer.sample(video, input, timeUs)) return;
                    buffered = false;
                }
            } catch (IOException | RuntimeException failure) {
                throw createRendererException(failure, format, false, androidx.media3.common.PlaybackException.ERROR_CODE_IO_UNSPECIFIED);
            }
        }

        private void endTrack() {
            ended = true;
            if (writer.done(video)) main.post(() -> close(null));
        }
    }

    private static final class Writer {
        final File file;
        final long fromUs;
        final long endUs;
        long startUs = C.TIME_UNSET;
        private Format video;
        private Format audio;
        private Boolean expectAudio;
        private MediaMuxer muxer;
        private int videoTrack;
        private int audioTrack = -1;
        private boolean muxing;
        private boolean closed;
        private boolean videoDone;
        private boolean audioDone;
        private long clipEndUs = C.TIME_UNSET;
        private long lastWrittenUs;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

        Writer(File file, long fromUs, long endUs) {
            this.file = file;
            this.fromUs = fromUs;
            this.endUs = endUs;
        }

        synchronized void expectAudio(boolean selected) {
            if (expectAudio == null) expectAudio = selected;
        }

        synchronized void format(boolean isVideo, Format format) throws IOException {
            if (closed) return;
            Format previous = isVideo ? video : audio;
            if (muxing && previous != null && !compatible(previous, format)) {
                throw new IOException("Track format changed");
            }
            if (isVideo) video = format;
            else audio = format;
        }

        synchronized boolean sample(boolean isVideo, DecoderInputBuffer input, long timeUs) throws IOException {
            if (closed) return true;
            if (timeUs < fromUs) return true;
            if (expectAudio == null || video == null || (expectAudio && audio == null)) return false;
            if (!isVideo && timeUs >= endUs && clipEndUs == C.TIME_UNSET && !videoDone) return false;
            if (startUs == C.TIME_UNSET) {
                if (!isVideo) return false;
                if (!input.isKeyFrame()) return true;
                startUs = timeUs;
                start();
            }
            if (timeUs >= startUs && (isVideo || audioTrack >= 0)) {
                info.set(input.data.position(), input.data.remaining(), timeUs - startUs,
                        input.isKeyFrame() ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                muxer.writeSampleData(isVideo ? videoTrack : audioTrack, input.data, info);
                lastWrittenUs = Math.max(lastWrittenUs, timeUs);
            }
            return true;
        }

        synchronized boolean atEnd(boolean isVideo, boolean keyFrame, long timeUs) {
            // Keep the final GOP in decode order, including references for reordered frames.
            if (isVideo && keyFrame && timeUs >= endUs) clipEndUs = timeUs;
            return clipEndUs != C.TIME_UNSET && timeUs >= clipEndUs;
        }

        long durationMs() {
            try {
                MediaMetadataRetriever metadata = new MediaMetadataRetriever();
                try {
                    metadata.setDataSource(file.getAbsolutePath());
                    long duration = Long.parseLong(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                    if (duration > 0) return duration;
                } finally {
                    metadata.release();
                }
            } catch (IOException | RuntimeException ignored) {
                // Fall back to the latest timestamp successfully written to the MP4.
            }
            return Math.max(1, (lastWrittenUs - startUs + 999) / 1000);
        }

        private void start() throws IOException {
            muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            videoTrack = muxer.addTrack(MediaFormatUtil.createMediaFormatFromFormat(video));
            if (video.rotationDegrees == 90 || video.rotationDegrees == 180 || video.rotationDegrees == 270) {
                muxer.setOrientationHint(video.rotationDegrees);
            }
            if (expectAudio) audioTrack = muxer.addTrack(MediaFormatUtil.createMediaFormatFromFormat(audio));
            muxer.start();
            muxing = true;
        }

        synchronized boolean done(boolean isVideo) {
            if (isVideo) videoDone = true;
            else audioDone = true;
            return videoDone && (Boolean.FALSE.equals(expectAudio) || audioDone);
        }

        synchronized boolean finish() {
            closed = true;
            if (muxer == null) return false;
            boolean success = muxing;
            try {
                if (muxing) muxer.stop();
            } catch (RuntimeException failed) {
                success = false;
            } finally {
                try {
                    muxer.release();
                } catch (RuntimeException failed) {
                    success = false;
                }
            }
            return success;
        }

        private boolean compatible(Format first, Format second) {
            return Objects.equals(first.sampleMimeType, second.sampleMimeType)
                    && first.width == second.width && first.height == second.height
                    && first.rotationDegrees == second.rotationDegrees
                    && first.channelCount == second.channelCount && first.sampleRate == second.sampleRate
                    && first.initializationDataEquals(second);
        }
    }
}
