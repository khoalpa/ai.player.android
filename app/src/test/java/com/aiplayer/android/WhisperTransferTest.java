package com.aiplayer.android;

import org.junit.Test;
import java.util.ArrayDeque;
import java.util.Queue;
import static com.aiplayer.android.WhisperModel.*;
import static org.junit.Assert.*;

public class WhisperTransferTest {
    private final Queue<Runnable> worker = new ArrayDeque<>();
    private final Queue<Runnable> ui = new ArrayDeque<>();
    private int updates;
    private final WhisperTransfer transfer = new WhisperTransfer(worker::add, ui::add, () -> updates++);

    @Test public void importWaitsForVerificationAndDeliversResultOnce() {
        transfer.start(BASE, true, (cancelled, progress) -> {
            progress.accept(3);
            progress.accept(5);
            progress.accept(98);
            progress.accept(99);
            return true;
        });
        assertEquals(-1, transfer.percent());
        worker.remove().run();
        while (ui.size() > 1) ui.remove().run();
        assertEquals(99, transfer.percent());
        assertEquals(4, updates);
        assertSame(BASE, transfer.active());
        assertNull(transfer.takeImportResult());
        ui.remove().run();
        assertNull(transfer.active());
        assertEquals(-1, transfer.percent());
        assertSame(WhisperTransfer.Result.INSTALLED, transfer.takeImportResult());
        assertNull(transfer.takeImportResult());
    }

    @Test public void cancelledQueuedImportNeverOpensFileOrOverlapsNextWriter() {
        transfer.start(TINY, true, (cancelled, progress) -> { throw new AssertionError(); });
        transfer.cancel(BASE);
        assertFalse(transfer.cancelling());
        transfer.cancel(TINY);
        transfer.start(BASE, false, (cancelled, progress) -> true);
        assertTrue(transfer.cancelling());
        assertSame(TINY, transfer.active());
        worker.remove().run();
        assertTrue(worker.isEmpty());
        ui.remove().run();
        assertFalse(transfer.cancelling());
        assertNull(transfer.takeImportResult());
    }

    @Test public void lateCancellationCannotUndoVerifiedInstall() {
        transfer.start(BASE, true, (cancelled, progress) -> true);
        worker.remove().run();
        transfer.cancel(BASE);
        ui.remove().run();
        assertSame(WhisperTransfer.Result.INSTALLED, transfer.takeImportResult());
    }

    @Test public void failedImportCanBeRetriedAndDownloadDoesNotReportImport() {
        transfer.start(TINY, true, (cancelled, progress) -> false);
        worker.remove().run();
        ui.remove().run();
        assertSame(WhisperTransfer.Result.FAILED, transfer.takeImportResult());
        transfer.start(TINY, false, (cancelled, progress) -> true);
        assertEquals(0, transfer.percent());
        worker.remove().run();
        ui.remove().run();
        assertNull(transfer.takeImportResult());
    }

    @Test public void cancellationDuringCopySuppressesPendingProgressAndFailure() {
        transfer.start(BASE, true, (cancelled, progress) -> {
            progress.accept(40);
            transfer.cancel(BASE);
            assertTrue(cancelled.getAsBoolean());
            return false;
        });
        worker.remove().run();
        ui.remove().run();
        assertEquals(-1, transfer.percent());
        ui.remove().run();
        assertNull(transfer.takeImportResult());
        assertNull(transfer.active());
    }
}
