package com.aiplayer.android;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import androidx.core.content.FileProvider;
import androidx.core.content.pm.PackageInfoCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

final class DistributionUpdates {
    static String channel() { return "Standalone · GitHub"; }

    static boolean supportsAuthorSupport() { return true; }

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
        final String url;
        final String pageUrl;
        final String sha256;
        final long size;

        Release(long code, String version, String notes, String url, String pageUrl, String sha256, long size) {
            this.code = code;
            this.version = version;
            this.notes = notes;
            this.url = url;
            this.pageUrl = pageUrl;
            this.sha256 = sha256;
            this.size = size;
        }
    }

    private final MainActivity activity;
    private final AppUpdates ui;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final File directory;
    private boolean downloading;
    private boolean requestedInstallPermission;

    DistributionUpdates(MainActivity activity, AppUpdates ui) {
        this.activity = activity;
        this.ui = ui;
        directory = new File(activity.getCacheDir(), "app-updates");
    }

    void resume() {
        if (requestedInstallPermission && activity.getPackageManager().canRequestPackageInstalls()) {
            requestedInstallPermission = false;
            ui.offerAgain();
        }
    }

    void check() {
        worker.execute(() -> {
            try {
                Release release = findRelease();
                AppUpdates.Update available = release.code > BuildConfig.VERSION_CODE
                        ? update(release, cached(release).isFile()) : null;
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
        Log.w("AppUpdates", "Standalone update check failed: " + key, error);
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
        String url = assetUrl(apk, APK);
        String tag = release.getString("tag_name");
        if (tag.trim().isEmpty()) throw new CheckFailure(INVALID_METADATA);
        String pageUrl = "https://github.com/" + REPOSITORY + "/releases/tag/" + Uri.encode(tag);
        return new Release(code, version, release.optString("body"), url, pageUrl, sha, size);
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

    private AppUpdates.Update update(Release release, boolean ready) {
        if (BuildConfig.DEBUG) {
            return new AppUpdates.Update(release.code, activity.ui("updates.version") + " " + release.version,
                    release.notes, null, activity.ui("common.close"), null, false);
        }
        return new AppUpdates.Update(release.code, activity.ui("updates.version") + " " + release.version, release.notes, null,
                ready ? activity.ui("updates.install") : activity.ui("updates.download_apk"), () -> prepare(release, ready), ready);
    }

    private File cached(Release release) {
        return new File(directory, release.code + ".apk");
    }

    private void prepare(Release release, boolean install) {
        if (downloading) {
            ui.message(activity.ui("updates.preparing"));
            return;
        }
        downloading = true;
        ui.message(install ? activity.ui("updates.verifying_apk") : activity.ui("updates.downloading_apk"));
        worker.execute(() -> {
            File file = cached(release);
            try {
                if (file.isFile()) verify(release, file);
                else download(release, file);
                activity.runOnUiThread(() -> {
                    downloading = false;
                    if (!install || !ui.isResumed()) {
                        ui.ready(update(release, true));
                    } else if (activity.canInstallAppUpdate()) {
                        install(file);
                    } else {
                        ui.message(activity.ui("updates.finish_work"));
                    }
                });
            } catch (Exception error) {
                file.delete();
                Log.w("AppUpdates", "Standalone APK preparation failed", error);
                activity.runOnUiThread(() -> {
                    downloading = false;
                    ui.ready(update(release, false));
                    ui.message(activity.ui("updates.verify_failed"));
                });
            }
        });
    }

    private void download(Release release, File file) throws Exception {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("No update directory");
        File partial = File.createTempFile("download-", ".apk", directory);
        try {
            HttpsURLConnection connection = open(release.url);
            try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(partial)) {
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (Thread.currentThread().isInterrupted() || total > release.size) {
                        throw new IOException("APK download interrupted or too large");
                    }
                    output.write(buffer, 0, count);
                }
            } finally {
                connection.disconnect();
            }
            verify(release, partial);
            if (!partial.renameTo(file)) throw new IOException("Cannot save verified APK");
        } finally {
            partial.delete();
        }
    }

    @SuppressWarnings("deprecation") // Android 8 uses GET_SIGNATURES.
    private void verify(Release release, File file) throws Exception {
        if (file.length() != release.size) throw new IOException("APK size mismatch");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte value : digest.digest()) {
            hex.append(Character.forDigit((value >>> 4) & 15, 16));
            hex.append(Character.forDigit(value & 15, 16));
        }
        if (!release.sha256.equalsIgnoreCase(hex.toString())) throw new IOException("APK digest mismatch");
        PackageManager pm = activity.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo candidate = pm.getPackageArchiveInfo(file.getAbsolutePath(), flags);
        PackageInfo installed = pm.getPackageInfo(activity.getPackageName(), flags);
        if (candidate == null || !installed.packageName.equals(candidate.packageName)
                || PackageInfoCompat.getLongVersionCode(candidate) != release.code
                || !release.version.equals(candidate.versionName)
                || !matchesSigners(installed, candidate)) {
            throw new IOException("APK package, version or signer mismatch");
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean matchesSigners(PackageInfo installed, PackageInfo candidate) {
        Signature[] current;
        Signature[] update;
        if (Build.VERSION.SDK_INT >= 28) {
            if (installed.signingInfo == null || candidate.signingInfo == null) return false;
            current = installed.signingInfo.getApkContentsSigners();
            update = candidate.signingInfo.getApkContentsSigners();
        } else {
            current = installed.signatures;
            update = candidate.signatures;
        }
        return current != null && current.length > 0 && update != null && current.length == update.length
                && Arrays.asList(current).containsAll(Arrays.asList(update));
    }

    private void install(File file) {
        try {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                requestedInstallPermission = true;
                ui.message(activity.ui("updates.permission"));
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
                return;
            }
            Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", file);
            activity.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException error) {
            ui.message(activity.ui("updates.installer_failed"));
        }
    }

    void close() {
        worker.shutdownNow();
    }
}
