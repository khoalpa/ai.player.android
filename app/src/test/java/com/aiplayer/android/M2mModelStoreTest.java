package com.aiplayer.android;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class M2mModelStoreTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void deletesFilesOfIncompleteInstallation() throws IOException {
        File directory = temporary.newFolder("m2m");
        M2mModelStore model = new M2mModelStore(directory, false);
        Files.write(model.encoder().toPath(), new byte[5]);
        Files.write(new File(directory, model.decoder().getName() + ".part").toPath(), new byte[3]);

        assertEquals(8, model.partialBytes());
        assertEquals(8, model.storedBytes());
        model.deletePartial();
        assertFalse(directory.exists());
        assertEquals(0, model.storedBytes());
    }

    @Test public void reportsAnEmptyInstalledFileAsNeedingRepair() throws IOException {
        File directory = temporary.newFolder("m2m");
        M2mModelStore model = new M2mModelStore(directory, false);
        for (String name : new String[]{M2mModelStore.ENCODER, M2mModelStore.DECODER,
                M2mModelStore.PIECES, M2mModelStore.VOCAB, M2mModelStore.TOKENIZER_CONFIG}) {
            Files.write(model.file(name).toPath(), new byte[1]);
        }
        assertNull(model.repairError());

        Files.write(model.encoder().toPath(), new byte[0]);
        assertTrue(model.installed());
        assertNotNull(model.repairError());
    }

    @Test public void preservesInstalledFilesWhenDeletingPartialDownload() throws IOException {
        File directory = temporary.newFolder("m2m");
        M2mModelStore model = new M2mModelStore(directory, false);
        for (String name : new String[]{M2mModelStore.ENCODER, M2mModelStore.DECODER,
                M2mModelStore.PIECES, M2mModelStore.VOCAB, M2mModelStore.TOKENIZER_CONFIG}) {
            Files.write(model.file(name).toPath(), new byte[1]);
        }
        Files.write(new File(directory, model.encoder().getName() + ".part").toPath(), new byte[4]);

        assertEquals(4, model.partialBytes());
        assertEquals(9, model.storedBytes());
        model.deletePartial();
        assertTrue(model.installed());
        assertEquals(0, model.partialBytes());
        assertEquals(5, model.storedBytes());
    }
}
