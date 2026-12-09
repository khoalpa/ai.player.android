package com.aiplayer.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VoskModelCatalogTest {
    @Test
    public void knownPackagesReuseCatalogRows() {
        assertEquals("ja-large", VoskModelStore.keyForPackage("und", "vosk-model-ja-0.22"));
        assertEquals("ja", VoskModelStore.keyForPackage("ja", "vosk-model-small-ja-0.22.zip"));
    }

    @Test
    public void transcriptOriginsSupportKeysAndLegacyPackageNames() {
        String small = VoskModelStore.transcriptModelName("ja");
        assertEquals("vosk-model-small-ja-0.22", small);
        assertEquals(small, VoskModelStore.transcriptModelName(small));
        assertEquals("Vosk Small", VoskModelStore.transcriptModelFamily(small));

        String large = VoskModelStore.transcriptModelName("ja-large");
        assertEquals("vosk-model-ja-0.22", large);
        assertEquals("Vosk Large", VoskModelStore.transcriptModelFamily(large));

        String added = VoskModelStore.transcriptModelName("added~fr~custom-french");
        assertEquals("custom-french", added);
        assertEquals("Vosk", VoskModelStore.transcriptModelFamily(added));
    }

    @Test
    public void addedVariantsHaveIndependentKeysAndCacheVersions() {
        String small = VoskModelStore.keyForPackage("fr", "vosk-model-small-fr-0.22.zip");
        String large = VoskModelStore.keyForPackage("fr", "vosk-model-fr-0.22");
        assertTrue(VoskModelStore.isAdded(small));
        assertEquals("fr", VoskModelStore.addedLanguage(small));
        assertEquals("vosk-model-small-fr-0.22.zip", VoskModelStore.downloadPackage(small));
        assertNotEquals(VoskModelStore.modelVersion(small), VoskModelStore.modelVersion(large));
    }

    @Test
    public void unsafeNamesAndStagingDirectoriesAreNotModelKeys() {
        assertNull(VoskModelStore.keyForPackage("fr", "../model.zip"));
        assertNull(VoskModelStore.keyForPackage("fr", "vosk-model-fr.tmp.zip"));
        assertNull(VoskModelStore.keyForPackage("fr", "vosk-model-fr.backup.zip"));
    }
}
