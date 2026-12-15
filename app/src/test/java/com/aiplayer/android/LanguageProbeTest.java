package com.aiplayer.android;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import org.junit.Test;
import static org.junit.Assert.*;

public class LanguageProbeTest {
    private final Queue<Runnable> worker = new ArrayDeque<>();
    private final Queue<Runnable> ui = new ArrayDeque<>();
    private final Queue<Runnable> timers = new ArrayDeque<>();
    private final List<String> results = new ArrayList<>();
    private final LanguageProbe probe = new LanguageProbe(worker::add, ui::add, timers::add, timers::remove);

    @Test public void timeoutWinsAgainstQueuedSuccessAndAllowsRetry() {
        probe.start("track", true, cancelled -> "ja", results::add);
        worker.remove().run();
        timers.remove().run();
        ui.remove().run();
        assertEquals(1, results.size());
        assertNull(results.get(0));
        assertTrue(probe.failed("track"));
        assertFalse(probe.running());
        assertNull(probe.cached("track"));
        probe.start("track", true, cancelled -> "vi", results::add);
        worker.remove().run();
        ui.remove().run();
        assertFalse(probe.failed("track"));
        assertEquals("vi", probe.cached("track"));
        assertTrue(timers.isEmpty());
    }

    @Test public void failedRetryDoesNotReuseThePreviousLanguage() {
        probe.start("track", true, cancelled -> "vi", results::add);
        worker.remove().run();
        ui.remove().run();
        probe.start("track", true, cancelled -> null, results::add);
        worker.remove().run();
        ui.remove().run();
        assertNull(probe.cached("track"));
        assertTrue(probe.failed("track"));
        assertFalse(probe.failed("other"));
        probe.reset();
        assertFalse(probe.failed("track"));
    }

    @Test public void reopeningSameTrackDiscardsPostedResult() {
        probe.start("same", true, cancelled -> "en", results::add);
        worker.remove().run();
        probe.reset();
        probe.start("same", true, cancelled -> "ko", results::add);
        ui.remove().run();
        assertTrue(probe.running());
        worker.remove().run();
        ui.remove().run();
        assertEquals(List.of("ko"), results);
        probe.reset();
        assertNull(probe.cached("same"));
    }

    @Test public void expiredQueueEntrySkipsDecoding() {
        probe.start("old", false, cancelled -> { throw new AssertionError(); }, results::add);
        probe.start("new", false, cancelled -> "zh", results::add);
        worker.remove().run();
        worker.remove().run();
        ui.remove().run();
        assertEquals(List.of("zh"), results);
        assertNull(probe.cached("new"));
        assertTrue(timers.isEmpty());
    }

    @Test public void resetSignalsCancellationDuringDecode() {
        probe.start("track", true, cancelled -> {
            assertFalse(cancelled.getAsBoolean());
            probe.reset();
            assertTrue(cancelled.getAsBoolean());
            return "vi";
        }, results::add);
        worker.remove().run();
        assertTrue(ui.isEmpty());
        assertTrue(timers.isEmpty());
        assertTrue(results.isEmpty());
    }
}
