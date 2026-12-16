package com.aiplayer.android;

import java.nio.file.Path;
import org.junit.Test;

public class SlangNormalizerTest {
    @Test public void writesStayOrderedAcrossReopeningSettings() throws Exception {
        java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CompletableFuture<String> read = new java.util.concurrent.CompletableFuture<>();
        StringBuilder history = new StringBuilder();
        SlangDictionaryStore.worker("vi").execute(() -> {
            try {
                gate.await();
                history.append("update");
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                read.completeExceptionally(error);
            }
        });
        try {
            SlangDictionaryStore.worker("vi").execute(() -> history.append("-remove"));
            SlangDictionaryStore.worker("vi").execute(() -> read.complete(history.toString()));
            org.junit.Assert.assertNotSame(SlangDictionaryStore.worker("vi"), SlangDictionaryStore.worker("en"));
        } finally {
            gate.countDown();
        }
        org.junit.Assert.assertEquals("update-remove", read.get(5, java.util.concurrent.TimeUnit.SECONDS));
    }

    @Test public void validatePacksAndNormalization() throws Exception {
        SlangDictionaryChecks.verify(Path.of("src/main/assets/slang"));
    }
}
