package com.aiplayer.android;

import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

final class GitHubUpdates implements DistributionUpdates {
    private static final String REPOSITORY = "khoalpa/ai.player.android";
    private static final String RELEASE = "https://api.github.com/repos/" + REPOSITORY + "/releases/latest";
    private static final String APK = "app-standalone-release.apk";
    private static final String METADATA = "update.json";
    private static final long MAX_APK_BYTES = 512L * 1024 * 1024;
    private static final String NO_RELEASE = "updates.no_release";
    private static final String MISSING_ASSETS = "updates.missing_assets";
    private static final String INVALID_METADATA = "updates.invalid_metadata";
    private static final String CONNECTION_ERROR = "updates.github_connection";

    private static final class CheckFailure extends IOException {
        final int httpStatus;

        CheckFailure(String message) {
            this(message, 0);
        }

        CheckFailure(String message, int httpStatus) {
            super(message);
            this.httpStatus = httpStatus;
        }
    }

    private static final class Release {
        final long code;
        final String version;
        final String notes;
        final String pageUrl;

        Release(long code, String version, String notes, String pageUrl) {
            this.code = code;
            this.version = version;
            this.notes = notes;
            this.pageUrl = pageUrl;
        }
    }

    private final MainActivity activity;
    private final AppUpdates ui;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    GitHubUpdates(MainActivity activity, AppUpdates ui) {
        this.activity = activity;
        this.ui = ui;
    }

    @Override
    public void resume() {}

    @Override
    public void check() {
        worker.execute(() -> {
            try {
                Release release = findRelease();
                AppUpdates.Update available = release.code > BuildConfig.VERSION_CODE
                        ? update(release) : null;
                String summary = release.code < BuildConfig.VERSION_CODE
                        ? activity.ui("updates.local_newer") : activity.ui("updates.up_to_date");
                String published = release.version + " · " + activity.ui("updates.build") + " " + release.code;
                activity.runOnUiThread(() ->
                        ui.checked(available, null, summary, published, release.pageUrl));
            } catch (CheckFailure error) {
                reportCheckFailure(error, error.getMessage());
            } catch (JSONException error) {
                reportCheckFailure(error, INVALID_METADATA);
            } catch (IOException error) {
                reportCheckFailure(error, CONNECTION_ERROR);
            }
        });
    }

    private void reportCheckFailure(Exception error, String key) {
        Log.w("AppUpdates", "GitHub update check failed: " + key, error);
        activity.runOnUiThread(() -> ui.checked(null, error instanceof CheckFailure
                && ((CheckFailure) error).httpStatus != 0
                ? activity.ui(key, "status", Integer.toString(((CheckFailure) error).httpStatus))
                : activity.ui(key)));
    }

    private Release findRelease() throws IOException, JSONException {
        HttpsURLConnection connection = open(RELEASE);
        JSONObject release;
        try {
            checkResponse(connection, NO_RELEASE);
            release = readJson(connection, 1024 * 1024);
        } finally {
            connection.disconnect();
        }
        if (release.getBoolean("draft") || release.getBoolean("prerelease")) throw new CheckFailure(NO_RELEASE);
        JSONArray assets = release.getJSONArray("assets");
        JSONObject metadata = asset(assets, METADATA);
        JSONObject apk = asset(assets, APK);
        if (metadata == null || apk == null) {
            throw new CheckFailure(MISSING_ASSETS);
        }
        connection = open(assetUrl(metadata, METADATA));
        JSONObject manifest;
        try {
            checkResponse(connection, MISSING_ASSETS);
            manifest = readJson(connection, 16 * 1024);
        } finally {
            connection.disconnect();
        }
        long code = manifest.getLong("versionCode");
        if (code <= 0) throw new CheckFailure(INVALID_METADATA);
        long size = apk.getLong("size");
        String sha = manifest.getString("sha256");
        String version = manifest.getString("versionName");
        if (!APK.equals(manifest.getString("apk")) || !sha.matches("[a-fA-F0-9]{64}")
                || version.trim().isEmpty() || version.length() > 80 || size <= 0 || size > MAX_APK_BYTES) {
            throw new CheckFailure(INVALID_METADATA);
        }
        assetUrl(apk, APK);
        String tag = release.getString("tag_name");
        if (tag.trim().isEmpty()) throw new CheckFailure(INVALID_METADATA);
        String pageUrl = "https://github.com/" + REPOSITORY + "/releases/tag/" + Uri.encode(tag);
        return new Release(code, version, release.optString("body"), pageUrl);
    }

    private static void checkResponse(HttpsURLConnection connection, String notFound) throws IOException {
        int status = connection.getResponseCode();
        if (status == 404) throw new CheckFailure(notFound);
        if (status == 429 || (status == 403 && "0".equals(connection.getHeaderField("X-RateLimit-Remaining")))) {
            throw new CheckFailure("updates.github_rate_limited");
        }
        if (status != 200) throw new CheckFailure("updates.github_http", status);
    }

    private static JSONObject asset(JSONArray assets, String name) throws JSONException {
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if (name.equals(asset.optString("name")) && "uploaded".equals(asset.optString("state"))) return asset;
        }
        return null;
    }

    private static String assetUrl(JSONObject asset, String name) throws CheckFailure, JSONException {
        String value = asset.getString("browser_download_url");
        URL url;
        try {
            url = new URL(value);
        } catch (java.net.MalformedURLException error) {
            throw new CheckFailure(INVALID_METADATA);
        }
        if (!"https".equals(url.getProtocol()) || !"github.com".equals(url.getHost())
                || !url.getPath().startsWith("/" + REPOSITORY + "/releases/download/")
                || !url.getPath().endsWith("/" + name)) {
            throw new CheckFailure(INVALID_METADATA);
        }
        return value;
    }

    private static HttpsURLConnection open(String address) throws IOException {
        URL url = new URL(address);
        for (int redirects = 0; redirects <= 5; redirects++) {
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null
                    || (url.getPort() != -1 && url.getPort() != 443)
                    || !("api.github.com".equals(host) || "github.com".equals(host)
                    || "release-assets.githubusercontent.com".equals(host)
                    || "objects.githubusercontent.com".equals(host))) {
                throw new IOException("Unexpected update host");
            }
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(30_000);
            boolean keep = false;
            try {
                int status = connection.getResponseCode();
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
                    keep = true;
                    return connection;
                }
                String location = connection.getHeaderField("Location");
                if (location == null) throw new IOException("Missing redirect location");
                url = new URL(url, location);
            } finally {
                if (!keep) connection.disconnect();
            }
        }
        throw new IOException("Too many update redirects");
    }

    private static JSONObject readJson(HttpsURLConnection connection, int limit) throws IOException, JSONException {
        try (InputStream input = connection.getInputStream();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > limit) throw new CheckFailure(INVALID_METADATA);
                output.write(buffer, 0, count);
            }
            return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    private AppUpdates.Update update(Release release) {
        Runnable openRelease = () -> {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.pageUrl)));
            } catch (android.content.ActivityNotFoundException error) {
                ui.message(activity.ui("updates.release_page_failed"));
            }
        };
        return new AppUpdates.Update(release.code, activity.ui("updates.version") + " " + release.version,
                release.notes, null, activity.ui("updates.view_release"), openRelease, false);
    }

    @Override
    public void close() {
        worker.shutdownNow();
    }
}
