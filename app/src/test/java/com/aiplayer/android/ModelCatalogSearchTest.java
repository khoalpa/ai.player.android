package com.aiplayer.android;

import org.junit.Test;
import static org.junit.Assert.*;

public class ModelCatalogSearchTest {
    @Test public void identicalLabelsKeepDistinctSelectionKeys() {
        ModelCatalogSearch.Choice first = new ModelCatalogSearch.Choice("de-AT", "Tiếng Đức");
        ModelCatalogSearch.Choice second = new ModelCatalogSearch.Choice("de-DE", "Tiếng Đức");
        assertEquals("Tiếng Đức", second.toString());
        assertTrue(first.searchText.contains("tieng duc"));
        assertFalse(first.searchText.contains("de-de"));
        assertTrue(second.searchText.contains("de-de"));
        assertEquals("de-DE", second.key);
    }

    @Test public void vietnameseIsSearchableWithoutAccents() {
        assertEquals("tieng duc de-at", ModelCatalogSearch.normalize("Tiếng Đức de-AT"));
    }

    @Test public void japaneseVoicingIsSignificant() {
        assertNotEquals(ModelCatalogSearch.normalize("か"), ModelCatalogSearch.normalize("が"));
        assertEquals(ModelCatalogSearch.normalize("が"), ModelCatalogSearch.normalize("か\u3099"));
    }
}
