package com.aiplayer.android;

import org.junit.Test;

import static com.aiplayer.android.ModelRouting.Engine.*;
import static org.junit.Assert.*;

public class ModelRoutingTest {
    @Test public void respectsInstalledChoice() {
        assertEquals(SMALL, ModelRouting.translation(SMALL, true, true));
        assertEquals(LARGE, ModelRouting.translation(LARGE, true, true));
    }

    @Test public void unavailableChoiceUsesInstalledModel() {
        assertEquals(SMALL, ModelRouting.translation(LARGE, true, false));
        assertEquals(LARGE, ModelRouting.translation(SMALL, false, true));
    }

    @Test public void noInstalledModelOffersPreferredDownload() {
        assertEquals(LARGE, ModelRouting.translation(LARGE, false, false));
        assertEquals(SMALL, ModelRouting.translation(SMALL, false, false));
    }
}
