package com.aiplayer.android;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSpec;

import org.json.JSONObject;

import java.io.EOFException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.concurrent.TimeUnit;

@UnstableApi
final class TelegramVideoDataSource extends BaseDataSource {
    interface RangeReader {
        JSONObject file(long offset, long limit) throws IOException, InterruptedException;
        boolean closed();
    }

    private static final long RANGE_BYTES = 1024 * 1024;
    private final RangeReader reader;
    private final long fileSize;
    private JSONObject file;
    private long rangeStart = -1;
    private long rangeEnd = -1;
    private long position;
    private long remaining;
    private Uri uri;
    private boolean opened;
    private String path;
    private RandomAccessFile input;

    TelegramVideoDataSource(RangeReader reader, JSONObject file) {
        super(true);
        this.reader = reader;
        this.file = file;
        long size = file.optLong("size");
        fileSize = size > 0 ? size : C.LENGTH_UNSET;
    }

    @Override public long open(DataSpec spec) throws IOException {
        transferInitializing(spec);
        if (fileSize != C.LENGTH_UNSET && spec.position > fileSize) throw new EOFException();
        uri = spec.uri;
        position = spec.position;
        rangeStart = -1;
        rangeEnd = -1;
        remaining = spec.length == C.LENGTH_UNSET && fileSize != C.LENGTH_UNSET
                ? fileSize - position : spec.length;
        opened = true;
        transferStarted(spec);
        return remaining;
    }

    @Override public int read(byte[] target, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (remaining == 0) return C.RESULT_END_OF_INPUT;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25);
        try {
            while (!reader.closed() && !Thread.currentThread().isInterrupted()) {
                JSONObject local = file.optJSONObject("local");
                if (local != null) {
                    boolean complete = local.optBoolean("is_downloading_completed");
                    long start = local.optLong("download_offset");
                    long end = complete ? file.optLong("size")
                            : start + local.optLong("downloaded_prefix_size");
                    if (complete && position >= end) return C.RESULT_END_OF_INPUT;
                    String currentPath = local.optString("path");
                    if (!currentPath.isEmpty() && (complete || position >= start) && position < end) {
                        int count = (int) Math.min(length, end - position);
                        if (remaining != C.LENGTH_UNSET) count = (int) Math.min(count, remaining);
                        try {
                            if (!currentPath.equals(path)) {
                                closeInput();
                                input = new RandomAccessFile(currentPath, "r");
                                path = currentPath;
                            }
                            input.seek(position);
                            int read = input.read(target, offset, count);
                            if (read > 0) {
                                position += read;
                                if (remaining != C.LENGTH_UNSET) remaining -= read;
                                bytesTransferred(read);
                                return read;
                            }
                        } catch (java.io.FileNotFoundException moved) {
                            // TDLib can rename the file when a range completes.
                        }
                    }
                }
                if (System.nanoTime() >= deadline) throw new IOException("Telegram video range timed out");
                if (position < rangeStart || position >= rangeEnd) {
                    long limit = fileSize == C.LENGTH_UNSET ? RANGE_BYTES : Math.min(RANGE_BYTES, fileSize - position);
                    if (limit <= 0) return C.RESULT_END_OF_INPUT;
                    file = reader.file(position, limit);
                    rangeStart = position;
                    rangeEnd = position + limit;
                } else {
                    Thread.sleep(150);
                    file = reader.file(position, 0);
                    JSONObject updated = file.optJSONObject("local");
                    if (updated != null && !updated.optBoolean("is_downloading_active")
                            && !updated.optBoolean("is_downloading_completed")
                            && position >= updated.optLong("download_offset") + updated.optLong("downloaded_prefix_size")) {
                        throw new IOException("Telegram video range stopped");
                    }
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        throw new java.io.InterruptedIOException("Telegram video read cancelled");
    }

    @Override public Uri getUri() { return uri; }

    private void closeInput() throws IOException {
        RandomAccessFile previous = input;
        input = null;
        path = null;
        if (previous != null) previous.close();
    }

    @Override public void close() throws IOException {
        uri = null;
        try {
            closeInput();
        } finally {
            if (opened) {
                opened = false;
                transferEnded();
            }
        }
    }
}
