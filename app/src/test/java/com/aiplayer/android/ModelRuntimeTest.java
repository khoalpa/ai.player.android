package com.aiplayer.android;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ModelRuntimeTest {
    @Test public void failedOpenAndLastCloseRestoreDownloadedLabel() {
        ModelRuntime runtime = new ModelRuntime();
        assertEquals("models.downloaded", runtime.state().label);
        runtime.begin();
        assertEquals(TelegramModelState.LOADING, runtime.state());
        runtime.finish(false);
        assertEquals("models.downloaded", runtime.state().label);
        runtime.begin();
        runtime.finish(true);
        runtime.begin();
        runtime.finish(true);
        runtime.release();
        assertEquals(TelegramModelState.READY, runtime.state());
        runtime.begin();
        runtime.release();
        assertEquals(TelegramModelState.LOADING, runtime.state());
        runtime.finish(false);
        assertEquals("models.downloaded", runtime.state().label);
    }
}
