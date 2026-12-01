package com.aiplayer.android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class QwenRuntimeTest {
    @Test public void cpuRuntimeRemainsAvailableWhenVulkanIsOff() {
        QwenRuntime.Status status = QwenRuntime.probe(() -> {}, () -> false);
        assertTrue(status.cpuAvailable());
        assertFalse(status.vulkan);
        assertEquals(QwenRuntime.Failure.NONE, status.failure);
    }

    @Test public void distinguishesNativeLibraryAndJniFailures() {
        QwenRuntime.Status missing = QwenRuntime.probe(() -> {
            throw new UnsatisfiedLinkError("missing");
        }, () -> true);
        QwenRuntime.Status jni = QwenRuntime.probe(() -> {}, () -> {
            throw new UnsatisfiedLinkError("method");
        });
        assertEquals(QwenRuntime.Failure.NATIVE_LIBRARY, missing.failure);
        assertEquals(QwenRuntime.Failure.JNI, jni.failure);
    }
}
