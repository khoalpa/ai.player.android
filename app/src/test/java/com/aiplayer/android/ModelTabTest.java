package com.aiplayer.android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class ModelTabTest {
    @Test public void routesDownloadsToTheirOwnTab() {
        assertEquals(ModelTab.RECOGNITION, ModelTab.forDownload("vosk:ja"));
        assertEquals(ModelTab.TRANSLATION, ModelTab.forDownload("m2m100"));
        assertEquals(ModelTab.TRANSLATION, ModelTab.forDownload("m2m100-1.2b"));
        assertNull(ModelTab.forDownload("translategemma-4b"));
        assertNull(ModelTab.forDownload("hy-mt1.5-1.8b"));
        assertNull(ModelTab.forDownload("context:gemma-it"));
        assertNull(ModelTab.forDownload("context:light"));
        assertNull(ModelTab.forDownload("context:standard"));
    }

    @Test public void hidesMissingOrUnknownRequests() {
        assertNull(ModelTab.forDownload(null));
        assertNull(ModelTab.forDownload(""));
        assertNull(ModelTab.forDownload("unknown"));
    }
}
