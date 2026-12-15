package com.aiplayer.android;

import org.junit.Test;
import static org.junit.Assert.*;

public class LanguageSampleTest {
    @Test public void rejectsSilenceAndShortClips() {
        LanguageSample sample = new LanguageSample();
        assertTrue(sample.append(new byte[960000], 960000, 16000));
        assertNull(sample.samples());
        sample = new LanguageSample();
        sample.append(signal(8000), 16000, 16000);
        assertNull(sample.samples());
    }

    @Test public void resamplesAcrossBufferBoundaries() {
        for (int rate : new int[]{8000, 16000, 44100, 48000}) {
            LanguageSample sample = new LanguageSample();
            byte[] pcm = signal(rate);
            sample.append(pcm, 202, rate);
            sample.append(pcm, pcm.length - 202, rate);
            assertEquals(16000, sample.samples().length);
            assertEquals(-0.5f, sample.samples()[0], 0.0001f);
        }
    }

    @Test public void limitsRetainedAudio() {
        LanguageSample sample = new LanguageSample();
        assertTrue(sample.append(signal(320000), 640000, 16000));
        assertEquals(240000, sample.samples().length);
    }

    @Test public void metadataOnlySupportsModerateScores() {
        assertFalse(LanguageSample.confident(0.59f, true));
        assertTrue(LanguageSample.confident(0.61f, true));
        assertFalse(LanguageSample.confident(0.61f, false));
        assertTrue(LanguageSample.confident(0.81f, false));
        assertFalse(LanguageSample.confident(Float.NaN, true));
    }

    private static byte[] signal(int frames) {
        byte[] pcm = new byte[2 * frames];
        for (int i = 1; i < pcm.length; i += 2) pcm[i] = (byte) 0xc0;
        return pcm;
    }
}
