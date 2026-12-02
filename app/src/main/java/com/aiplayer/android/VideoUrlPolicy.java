package com.aiplayer.android;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.Locale;

/** Pure-Java URL rules used by the download pipeline. */
final class VideoUrlPolicy {
    static final int MAX_REDIRECTS = 5;
    static final long MAX_BYTES = 2L * 1024 * 1024 * 1024;
    private VideoUrlPolicy() {}

    static String directSourceKey(URL url) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(url.toExternalForm().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return "url:" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    static void requireDownloadablePath(URL url) {
        String path = url.getPath().toLowerCase(Locale.ROOT);
        if (path.endsWith(".m3u8") || path.endsWith(".mpd")) {
            throw new IllegalArgumentException(streamingMessage());
        }
    }

    static String streamingMessage() {
        return UiText.label("player.streaming_link");
    }

    static String downloadHttpError(int status) {
        switch (status) {
            case 401: return UiText.label("player.http_login");
            case 403: return UiText.label("player.http_forbidden");
            case 404:
            case 410: return UiText.label("player.http_missing");
            case 429: return UiText.label("player.http_rate_limit");
            default: return UiText.label(status >= 500 ? "player.http_server" : "player.http_not_video",
                    "status", Integer.toString(status));
        }
    }

    static URL requireHttps(String address) throws MalformedURLException {
        URL url = new URL(address);
        if (!"https".equalsIgnoreCase(url.getProtocol()) || url.getHost().isEmpty()
                || url.getUserInfo() != null || url.getRef() != null)
            throw new IllegalArgumentException(UiText.label("player.https_required"));
        return url;
    }

    private static String extension(URL url) {
        String path = url.getPath().toLowerCase(Locale.ROOT);
        for (String ext : new String[]{".mp4", ".webm", ".mkv"}) {
            if (path.endsWith(ext)) return ext;
        }
        return "";
    }

    static String downloadExtension(URL finalUrl, URL originalUrl, String contentType) {
        String mime = contentType == null ? ""
                : contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        switch (mime) {
            case "application/vnd.apple.mpegurl":
            case "application/x-mpegurl":
            case "audio/mpegurl":
            case "audio/x-mpegurl":
            case "application/dash+xml":
                throw new IllegalArgumentException(streamingMessage());
            case "text/html":
            case "application/xhtml+xml":
                throw new IllegalArgumentException(UiText.label("player.web_link_requires_file"));
            case "video/mp4":
            case "application/mp4": return ".mp4";
            case "video/webm": return ".webm";
            case "video/x-matroska": return ".mkv";
            case "":
            case "application/octet-stream":
                break;
            default:
                if (!mime.startsWith("video/")) {
                    throw new IllegalArgumentException(UiText.label("player.no_direct_video"));
                }
        }
        String extension = extension(finalUrl);
        if (extension.isEmpty()) extension = extension(originalUrl);
        return extension.isEmpty() ? ".video" : extension;
    }

    static URL redirect(URL previous, String location) throws MalformedURLException {
        if (location == null || location.trim().isEmpty()) throw new IllegalArgumentException(UiText.label("player.redirect_no_location"));
        return requireHttps(new URL(previous, location).toExternalForm());
    }
}
