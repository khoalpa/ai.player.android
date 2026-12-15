package com.aiplayer.android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ModelListOrderTest {
    @Test public void transfersComeBeforeReadyDefaultsAndOtherInstalledModels() {
        int preferred = ModelListOrder.rank(false, true, true);
        int installed = ModelListOrder.rank(false, false, true);
        assertTrue(ModelListOrder.rank(true, false, false) < preferred);
        assertTrue(ModelListOrder.rank(true, true, true) < preferred);
        assertTrue(preferred < installed);
        assertTrue(installed < ModelListOrder.rank(false, false, false));
    }

    @Test public void missingDefaultDoesNotPromotePartialFiles() {
        assertEquals(ModelListOrder.rank(false, false, false), ModelListOrder.rank(false, true, false));
    }
}
