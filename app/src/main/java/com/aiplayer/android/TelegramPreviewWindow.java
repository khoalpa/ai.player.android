package com.aiplayer.android;

/** Bounds thumbnail work during scrolling. Layout changes always force a new scan. */
final class TelegramPreviewWindow {
    private int lastTop;
    private int lastHeight;

    boolean shouldScan(int top, int height, boolean layoutChanged) {
        if (height <= 0) return false;
        if (!layoutChanged && height == lastHeight
                && Math.abs((long) top - lastTop) < Math.max(1, height / 4)) return false;
        lastTop = top;
        lastHeight = height;
        return true;
    }

    boolean shouldLoad(int start, int end) {
        return end >= lastTop - (long) lastHeight && start <= lastTop + 2L * lastHeight;
    }

    boolean shouldEvict(int start, int end) {
        return end < lastTop - 2L * lastHeight || start > lastTop + 3L * lastHeight;
    }
}
