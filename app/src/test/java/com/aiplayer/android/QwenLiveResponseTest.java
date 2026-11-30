package com.aiplayer.android;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class QwenLiveResponseTest {
    @Test
    public void showsCompleteNoteBeforeResponseCloses() {
        String output = "{\"notes\":[{\"id\":1,\"fact\":\"Gọi là \\\"anh\\\" {ở nhà}\"},{\"id\":2,\"fact\":\"";
        assertEquals("Câu 7 · Gọi là \"anh\" {ở nhà}",
                QwenLiveResponse.completeItems(output.getBytes(StandardCharsets.UTF_8), true, List.of(4, 6, 8)));
    }

    @Test
    public void waitsForCompleteUtf8AndTranslationObject() {
        String prefix = "{\"translations\":[{\"id\":0,\"text\":\"";
        byte[] response = (prefix + "Ồ, chào anh.\"}]}").getBytes(StandardCharsets.UTF_8);
        assertEquals("", QwenLiveResponse.completeItems(Arrays.copyOf(response, prefix.length() + 1),
                false, List.of(2)));
        assertEquals("Câu 3 · Ồ, chào anh.", QwenLiveResponse.completeItems(response, false, List.of(2)));
    }

    @Test
    public void skipsInvalidIdsAndHandlesEmptyArray() {
        byte[] invalid = "{\"translations\":[{\"id\":4,\"text\":\"Chào.\"}]}".getBytes(StandardCharsets.UTF_8);
        byte[] empty = "{\"notes\":[]}".getBytes(StandardCharsets.UTF_8);
        assertEquals("", QwenLiveResponse.completeItems(invalid, false, List.of(0)));
        assertEquals("", QwenLiveResponse.completeItems(empty, true, List.of(0)));
    }
}
