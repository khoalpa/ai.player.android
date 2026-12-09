package com.aiplayer.android;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;

public class StreamingRecognitionPcmTest {
    @Test public void interpolatesSignedLittleEndianSamplesAndKeepsDuration() {
        byte[] input = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) -24_000).putShort((short) 24_000).array();
        byte[] output = OriginalAudioCaptionGenerator.upsamplePcm(input, 8_000, 16_000);

        assertArrayEquals(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) -24_000).putShort((short) 0)
                .putShort((short) 24_000).putShort((short) 24_000).array(), output);
        assertEquals(32_000, OriginalAudioCaptionGenerator.upsamplePcm(
                new byte[22_050], 11_025, 16_000).length);
    }
}
