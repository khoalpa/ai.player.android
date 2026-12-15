package com.aiplayer.android;

import java.util.Arrays;

/** A bounded 16 kHz mono sample. Drop quiet 20 ms frames before inference. */
final class LanguageSample {
    private final float[] data = new float[16_000 * 15];
    private int size;
    private int phase;
    private float energy;
    private int frames;
    private double sum;
    private int count;

    boolean append(byte[] pcm, int length, int rate) {
        for (int i = 0; i + 1 < length && size < data.length; i += 2) {
            float value = (short) ((pcm[i] & 255) | pcm[i + 1] << 8) / 32768f;
            sum += value;
            count++;
            phase += 16_000;
            if (phase < rate) continue;
            float average = (float) (sum / count);
            sum = 0;
            count = 0;
            while (phase >= rate && size < data.length) {
                phase -= rate;
                data[size++] = average;
                energy += average * average;
                if (size % 320 == 0) {
                    frames++;
                    if (energy < 320 * 0.003f * 0.003f) size -= 320;
                    energy = 0;
                }
            }
        }
        return size == data.length || frames >= 1500;
    }

    float[] samples() {
        return size < 16_000 ? null : Arrays.copyOf(data, size);
    }

    static boolean confident(float score, boolean matchesTrack) {
        return score >= (matchesTrack ? 0.60f : 0.80f) && score <= 1;
    }
}
