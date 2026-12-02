package com.aiplayer.android;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class StorageSpaceTest {
    @Test
    public void sharedCapacityCheckAllowsExactFitAndReportsTheRequiredAndAvailableBytes() throws IOException {
        StorageSpace.require(1024, 1024);
        IOException failure = assertThrows(IOException.class, () -> StorageSpace.require(1024, 512));
        assertTrue(StorageSpace.isLowSpace(failure.getMessage()));
        assertTrue(failure.getMessage().endsWith("1024\t512"));
        assertFalse(StorageSpace.isLowSpace("Not enough storage"));
    }
}
