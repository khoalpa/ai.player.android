package com.aiplayer.android;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LegacyModelsTest {
    @Rule public TemporaryFolder root = new TemporaryFolder();

    @Test public void cleanupOnlyRemovesRetiredPacksAndTheirStagingFiles() throws Exception {
        File directory = root.newFolder("context-model");
        for (String name : new String[]{"Qwen3-4B-Q4_K_M.gguf", "Qwen3-1.7B-Q4_K_M.gguf.part",
                "gemma-3-4b-it-Q4_K_M.gguf.import"}) {
            Files.write(new File(directory, name).toPath(), new byte[5]);
        }
        File translation = new File(directory, "translategemma-4b-it.Q4_K_M.gguf");
        Files.write(translation.toPath(), new byte[9]);
        File transcript = root.newFile("transcript.json");
        Files.write(new File(root.newFolder("translategemma-4b"), "translategemma-4b-it.Q4_K_M.gguf").toPath(), new byte[7]);
        Files.write(new File(root.newFolder("hy-mt1.5-1.8b.import"), "HY-MT1.5-1.8B-Q4_K_M.gguf.part").toPath(), new byte[3]);
        assertEquals("Qwen3 / Gemma 3 IT / TranslateGemma / HY-MT", LegacyModels.names(root.getRoot()));
        assertEquals(25, LegacyModels.bytes(root.getRoot()));
        LegacyModels.delete(root.getRoot());
        LegacyModels.delete(root.getRoot());
        assertEquals(0, LegacyModels.bytes(root.getRoot()));
        assertEquals(9, translation.length());
        assertTrue(transcript.isFile());
    }
}
