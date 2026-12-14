package com.aiplayer.android;

import org.junit.Test;

import static com.aiplayer.android.ModelRouting.Engine.*;
import static org.junit.Assert.*;

public class ModelRoutingTest {
    @Test public void respectsInstalledChoice() {
        for (ModelRouting.Engine engine : ModelRouting.Engine.values()) {
            assertEquals(engine, ModelRouting.translation(engine, true, true, true));
        }
    }

    @Test public void unavailableChoiceUsesInstalledPairFirst() {
        assertEquals(ML, ModelRouting.translation(LARGE, true, true, false));
        assertEquals(ML, ModelRouting.translation(SMALL, true, false, true));
    }

    @Test public void missingLanguagePackUsesInstalledOfflineModel() {
        assertEquals(SMALL, ModelRouting.translation(ML, false, true, true));
        assertEquals(LARGE, ModelRouting.translation(ML, false, false, true));
        assertEquals(SMALL, ModelRouting.translation(LARGE, false, true, false));
    }

    @Test public void noOfflineModelLeavesMlKitSetupAvailable() {
        assertEquals(ML, ModelRouting.translation(LARGE, false, false, false));
    }

    @Test public void speechBackupExpiresAndIsScopedToFailedLanguage() {
        assertTrue(ModelRouting.useBackup("ja", "ja", true, 999, 1000));
        assertFalse(ModelRouting.useBackup("ja", "ja", true, 1000, 1000));
        assertFalse(ModelRouting.useBackup("en", "ja", true, 999, 1000));
        assertFalse(ModelRouting.useBackup("ja", "ja", false, 999, 1000));
        assertFalse(ModelRouting.useBackup("ja", null, true, 999, 1000));
    }
}
