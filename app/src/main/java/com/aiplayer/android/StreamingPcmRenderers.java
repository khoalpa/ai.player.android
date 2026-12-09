package com.aiplayer.android;

import android.content.Context;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

@UnstableApi
final class StreamingPcmRenderers extends DefaultRenderersFactory {
    interface Listener {
        int captureGeneration();
        void pcm(int generation, byte[] mono, int sampleRate, long startUs);
    }

    private final Listener listener;

    StreamingPcmRenderers(Context context, Listener listener) {
        super(context);
        this.listener = listener;
    }

    @Override protected AudioSink buildAudioSink(Context context, boolean floatOutput,
                                                 boolean audioOutputPlaybackParameters) {
        return new CaptureSink(super.buildAudioSink(context, false, audioOutputPlaybackParameters));
    }

    private final class CaptureSink extends ForwardingAudioSink {
        private static final int WINDOW_MS = 2_000;
        private long streamOffsetUs;
        private long startUs;
        private int rate;
        private int channels;
        private int generation;
        private byte[] mono;
        private int written;
        private ByteBuffer previousInput;
        private int initialPosition;

        CaptureSink(AudioSink sink) { super(sink); }

        @Override public int getFormatSupport(Format format) {
            return MimeTypes.AUDIO_RAW.equals(format.sampleMimeType)
                    ? super.getFormatSupport(format) : AudioSink.SINK_FORMAT_UNSUPPORTED;
        }

        @Override public boolean supportsFormat(Format format) {
            return getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED;
        }

        @Override public void configure(Format format, int size, int[] channels)
                throws AudioSink.ConfigurationException {
            publish();
            super.configure(format, size, channels);
            rate = format.sampleRate;
            this.channels = format.channelCount;
            mono = format.pcmEncoding == C.ENCODING_PCM_16BIT && rate > 0 && rate <= 192_000
                    && this.channels > 0 ? new byte[rate * 2 * WINDOW_MS / 1000] : null;
        }

        @Override public void setOutputStreamOffsetUs(long offsetUs) {
            publish();
            super.setOutputStreamOffsetUs(offsetUs);
            streamOffsetUs = offsetUs;
        }

        @Override public boolean handleBuffer(ByteBuffer buffer, long presentationUs, int count)
                throws AudioSink.InitializationException, AudioSink.WriteException {
            int from = buffer.position();
            int currentGeneration = listener.captureGeneration();
            boolean capture = currentGeneration > 0 && mono != null;
            if (generation != currentGeneration) {
                written = 0;
                generation = currentGeneration;
            }
            if (previousInput != buffer) {
                previousInput = buffer;
                initialPosition = from;
            }
            ByteBuffer view = capture ? buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN) : null;
            boolean done = super.handleBuffer(buffer, presentationUs, count);
            if (capture && buffer.position() > from) {
                view.limit(buffer.position());
                int frameBytes = channels * 2;
                long timeUs = presentationUs - streamOffsetUs
                        + ((from - initialPosition) / frameBytes) * 1_000_000L / rate;
                consume(view, timeUs, frameBytes);
            }
            if (done) previousInput = null;
            return done;
        }

        private void consume(ByteBuffer source, long timeUs, int frameBytes) {
            long expected = startUs + written / 2L * 1_000_000 / rate;
            if (written > 0 && Math.abs(expected - timeUs) > 100_000) publish();
            long frame = 0;
            while (source.remaining() >= frameBytes) {
                if (written == 0) startUs = timeUs + frame * 1_000_000 / rate;
                int sum = 0;
                for (int index = 0; index < channels; index++) sum += source.getShort();
                int sample = sum / channels;
                mono[written++] = (byte) sample;
                mono[written++] = (byte) (sample >> 8);
                frame++;
                if (written == mono.length) publish();
            }
        }

        @Override public void playToEndOfStream() throws AudioSink.WriteException {
            publish();
            super.playToEndOfStream();
        }

        @Override public void flush() {
            written = 0;
            previousInput = null;
            super.flush();
        }

        private void publish() {
            if (written > 0 && generation > 0 && generation == listener.captureGeneration()) {
                listener.pcm(generation, Arrays.copyOf(mono, written), rate, startUs);
            }
            written = 0;
        }
    }
}
