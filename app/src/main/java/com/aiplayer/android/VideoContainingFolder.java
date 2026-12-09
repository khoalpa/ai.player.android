package com.aiplayer.android;

import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;

import java.io.File;

final class VideoContainingFolder {
    private static final String EXTERNAL_STORAGE = "com.android.externalstorage.documents";
    private static final String XIAOMI_FILES = "com.android.fileexplorer.documents";

    final String path;
    final Uri location;

    private VideoContainingFolder(String path, Uri location) {
        this.path = path;
        this.location = location;
    }

    static VideoContainingFolder from(Uri video, File localFile) {
        if (localFile != null) {
            File parent = localFile.getParentFile();
            if (parent == null) return null;
            String path = parent.getPath();
            String primary = Environment.getExternalStorageDirectory().getPath();
            if (path.equals(primary) || path.startsWith(primary + "/")) {
                String relative = path.equals(primary) ? "" : path.substring(primary.length() + 1);
                return external("primary", relative);
            }
            return new VideoContainingFolder(path, null);
        }

        if (!"content".equals(video.getScheme())) return null;
        String authority = video.getAuthority();
        if (!EXTERNAL_STORAGE.equals(authority) && !XIAOMI_FILES.equals(authority)) return null;
        String id;
        try {
            id = DocumentsContract.getDocumentId(video);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        int separator = id.indexOf(':');
        if (separator < 1) return null;
        String volume = id.substring(0, separator);
        String filePath = id.substring(separator + 1);
        if (XIAOMI_FILES.equals(authority)) {
            String root = "primary".equals(volume)
                    ? "/storage/emulated/0/" : "/storage/" + volume + "/";
            if (filePath.startsWith(root)) filePath = filePath.substring(root.length());
        }
        if (filePath.isEmpty() || filePath.startsWith("/") || filePath.endsWith("/")) return null;
        for (String part : filePath.split("/")) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return null;
        }
        int lastSlash = filePath.lastIndexOf('/');
        return external(volume, lastSlash < 0 ? "" : filePath.substring(0, lastSlash));
    }

    private static VideoContainingFolder external(String volume, String relative) {
        String path = relative.isEmpty() || !"primary".equals(volume)
                ? volume + (relative.isEmpty() ? "" : "/" + relative) : relative;
        // Android's file browser cannot navigate these app-specific directories.
        boolean restricted = relative.equals("Android/data") || relative.startsWith("Android/data/")
                || relative.equals("Android/obb") || relative.startsWith("Android/obb/");
        Uri location = restricted ? null
                : DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE, volume + ":" + relative);
        return new VideoContainingFolder(path, location);
    }
}
