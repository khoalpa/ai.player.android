package com.aiplayer.android;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class ActivityHistoryTest {
    @Test public void limitedRangeIncludesBoundaryAndKeepsUndatedEntries() {
        PlaybackSessionStore.History history = new PlaybackSessionStore.History();
        history.recent.add(0L);
        history.recent.add(99L);
        history.positions.put(null, 100L);
        history.links.add(101L);
        history.reading.add(0L);
        history.reading.add(100L);
        assertArrayEquals(new int[]{0, 1, 1, 1}, history.counts(100));
        assertArrayEquals(new int[]{2, 1, 1, 2}, history.counts(0));
    }

    @Test public void emptyHistoryHasNoSelectableCategory() {
        assertArrayEquals(new int[4], new PlaybackSessionStore.History().counts(0));
    }
}
