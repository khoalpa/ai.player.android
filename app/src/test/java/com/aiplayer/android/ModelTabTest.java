package com.aiplayer.android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ModelTabTest {
    @Test public void routesDownloadsToTheirOwnTab() {
        assertEquals(ModelTab.RECOGNITION, ModelTab.forDownload("vosk:ja"));
        assertEquals(ModelTab.TRANSLATION, ModelTab.forDownload("m2m100"));
        assertEquals(ModelTab.TRANSLATION, ModelTab.forDownload("m2m100-1.2b"));
        assertEquals(ModelTab.IMPROVEMENT, ModelTab.forDownload("context:light"));
        assertEquals(ModelTab.IMPROVEMENT, ModelTab.forDownload("context:standard"));
    }

    @Test public void hidesMissingOrUnknownRequests() {
        assertNull(ModelTab.forDownload(null));
        assertNull(ModelTab.forDownload(""));
        assertNull(ModelTab.forDownload("unknown"));
    }
}
