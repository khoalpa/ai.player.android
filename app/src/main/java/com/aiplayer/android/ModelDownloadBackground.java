package com.aiplayer.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** Runs one user-requested model transfer independently of the model settings screen. */
public final class ModelDownloadBackground {
    static final String OPEN = "com.aiplayer.android.OPEN_MODEL_DOWNLOAD";
    private static final String TOKEN = "token";
    private static final String MODEL = "model";
    private static final String CHANNEL = "model_downloads";
    private static final int JOB_ID = 4631;
    private static final int NOTICE_ID = 4632;

    private final Context context;
    private final OfflineModels models;
    private InterfaceLanguages labels;
    private final SharedPreferences request;
    private final SharedPreferences preferences;
    private final ConnectivityManager connectivity;
    private final Set<Network> validatedWifi = new LinkedHashSet<>();
    private ConnectivityManager.NetworkCallback wifiCallback;
    private Network transferNetwork;
    private PowerManager.WakeLock wakeLock;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable runWhenReady = this::startWhenReady;
    private Runnable finish;
    private boolean paused;
    private boolean scheduled;
    private boolean running;
    private boolean cancelled;
    private long lastUpdate;

    ModelDownloadBackground(Context context, OfflineModels models) {
        this.context = context.getApplicationContext();
        this.models = models;
        request = context.getSharedPreferences(CHANNEL, Context.MODE_PRIVATE);
        String pending = request.getString(MODEL, "");
        if (pending.startsWith("context:") || LegacyModels.retiredTranslation(pending)) {
            request.edit().clear().apply();
        }
        preferences = context.getSharedPreferences("model_download_settings", Context.MODE_PRIVATE);
        connectivity = context.getSystemService(ConnectivityManager.class);
    }

    boolean wifiOnly() { return preferences.getBoolean("wifi_only", false); }

    void setWifiOnly(boolean wifiOnly) {
        preferences.edit().putBoolean("wifi_only", wifiOnly).apply();
    }

    private Network downloadNetwork() {
        if (!request.getBoolean("wifi_only", false)) {
            Network network = connectivity.getActiveNetwork();
            return usable(network, false) ? network : null;
        }
        return validatedWifi.isEmpty() ? null : validatedWifi.iterator().next();
    }

    private static NetworkRequest wifiRequest() {
        return new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
    }

    private void watchWifi() {
        if (wifiCallback != null || !request.getBoolean("wifi_only", false)) return;
        wifiCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                if (wifiCallback != this) return;
                if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    if (validatedWifi.add(network)) {
                        main.removeCallbacks(runWhenReady);
                        main.post(runWhenReady);
                    }
                } else {
                    validatedWifi.remove(network);
                }
            }

            @Override public void onLost(Network network) {
                if (wifiCallback == this) validatedWifi.remove(network);
            }
        };
        connectivity.registerNetworkCallback(wifiRequest(), wifiCallback, main);
    }

    private void stopWatchingWifi() {
        if (wifiCallback == null) return;
        connectivity.unregisterNetworkCallback(wifiCallback);
        wifiCallback = null;
        validatedWifi.clear();
    }

    private boolean usable(Network network, boolean wifiOnly) {
        if (network == null) return false;
        NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(network);
        return capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                && (!wifiOnly || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
    }

    String taskToken() { return request.getString(TOKEN, ""); }

    String model() { return request.getString(MODEL, null); }

    boolean active() {
        return running || scheduled || (model() != null && Build.VERSION.SDK_INT >= 34
                && context.getSystemService(JobScheduler.class).getPendingJob(JOB_ID) != null);
    }

    void enqueue(String model) {
        if (active() || models.transferring(model)) return;
        if (models.downloaded(model)) {
            if (model.equals(model())) complete(true);
            return;
        }
        String token = UUID.randomUUID().toString();
        boolean wifiOnly = wifiOnly();
        if (!request.edit().putString(MODEL, model).putString(TOKEN, token)
                .putBoolean("wifi_only", wifiOnly).commit()) return;
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PersistableBundle extras = new PersistableBundle();
                extras.putString(TOKEN, token);
                JobInfo.Builder job = new JobInfo.Builder(JOB_ID, new ComponentName(context, TransferJob.class))
                        .setUserInitiated(true)
                        .setExtras(extras);
                if (wifiOnly) {
                    job.setRequiredNetwork(wifiRequest());
                } else {
                    job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
                }
                scheduled = context.getSystemService(JobScheduler.class).schedule(job.build()) == JobScheduler.RESULT_SUCCESS;
            } else {
                scheduled = context.startForegroundService(new Intent(context, LegacyService.class)
                        .putExtra(TOKEN, token)) != null;
            }
        } catch (RuntimeException error) {
            android.util.Log.w("ModelDownload", "Could not schedule transfer", error);
        }
        models.downloadChanged();
    }

    private boolean matches(String token) {
        return token != null && token.equals(request.getString(TOKEN, null));
    }

    private void start(Runnable completed) {
        scheduled = true;
        finish = completed;
        watchWifi();
        main.post(runWhenReady);
    }

    private void startWhenReady() {
        String model = model();
        if (finish == null || model == null || running) return;
        if (models.downloaded(model)) {
            complete(true);
            return;
        }
        Network network = downloadNetwork();
        if (network == null || models.transferring(model)) {
            update(true);
            main.postDelayed(runWhenReady, 2000);
            return;
        }
        cancelled = false;
        paused = false;
        running = true;
        transferNetwork = network;
        if (Build.VERSION.SDK_INT < 34) {
            wakeLock = context.getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AIPlayer:ModelDownload");
            wakeLock.acquire(6 * 60 * 60 * 1000L);
        }
        models.startBackgroundDownload(model, network);
    }

    void stateChanged() {
        if (!running) return;
        if (models.transferring(model())) {
            update(false);
            return;
        }
        running = false;
        releaseWakeLock();
        boolean installed = models.downloaded(model());
        if (installed || cancelled) {
            complete(true);
        } else if (finish != null) {
            if (paused || !usable(transferNetwork, request.getBoolean("wifi_only", false))) {
                main.post(runWhenReady);
            } else {
                complete(false);
                main.post(models::downloadChanged);
            }
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
    }

    private void complete(boolean clear) {
        if (clear) request.edit().clear().apply();
        scheduled = false;
        Runnable completed = finish;
        finish = null;
        stopWatchingWifi();
        main.removeCallbacks(runWhenReady);
        if (completed != null) completed.run();
        models.downloadChanged();
    }

    void cancel() {
        if (model() == null) return;
        cancelled = true;
        if (running) {
            models.cancelBackgroundDownload(model());
        } else {
            complete(true);
            if (Build.VERSION.SDK_INT >= 34) context.getSystemService(JobScheduler.class).cancel(JOB_ID);
        }
    }

    private boolean stop(boolean retry) {
        releaseWakeLock();
        finish = null;
        stopWatchingWifi();
        main.removeCallbacks(runWhenReady);
        scheduled = retry;
        paused = retry;
        if (running) models.cancelBackgroundDownload(model());
        models.downloadChanged();
        return retry;
    }

    String status() {
        if (running) return models.downloadStatus(model());
        return UiText.label(active() ? "models.waiting_network" : "models.download_interrupted_status");
    }

    private void update(boolean immediately) {
        long now = SystemClock.elapsedRealtime();
        if (!immediately && now - lastUpdate < 750) return;
        lastUpdate = now;
        try {
            context.getSystemService(NotificationManager.class).notify(NOTICE_ID, notice());
        } catch (SecurityException denied) {
            android.util.Log.d("ModelDownload", "Notification permission unavailable");
        }
    }

    private Notification notice() {
        if (labels == null) labels = new InterfaceLanguages(context);
        context.getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, labels.text("settings.models"), NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(context, NOTICE_ID,
                new Intent(context, MainActivity.class).setAction(OPEN).putExtra(MODEL, model())
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String token = request.getString(TOKEN, "");
        PendingIntent cancel = PendingIntent.getBroadcast(context, NOTICE_ID,
                new Intent(context, CancelReceiver.class)
                        .setData(android.net.Uri.fromParts(CHANNEL, token, null)).putExtra(TOKEN, token),
                PendingIntent.FLAG_IMMUTABLE);
        int percent = running ? models.downloadPercent(model()) : -1;
        return new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(models.downloadName(model()))
                .setContentText(UiText.render(status(), labels::text)).setContentIntent(open)
                .setProgress(100, Math.max(0, percent), percent < 0)
                .setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel),
                        labels.text("common.cancel"), cancel).build())
                .build();
    }

    static String requestedModel(Intent intent) {
        return intent.getStringExtra(MODEL);
    }

    private static ModelDownloadBackground obtain(Context context) {
        return VideoWork.obtain(context).models.downloads;
    }

    public static final class TransferJob extends JobService {
        @Override public boolean onStartJob(JobParameters params) {
            if (Build.VERSION.SDK_INT < 34) return false;
            ModelDownloadBackground work = obtain(this);
            if (!work.matches(params.getExtras().getString(TOKEN))) return false;
            setNotification(params, NOTICE_ID, work.notice(), JOB_END_NOTIFICATION_POLICY_REMOVE);
            work.start(() -> jobFinished(params, false));
            return true;
        }

        @Override public boolean onStopJob(JobParameters params) {
            if (Build.VERSION.SDK_INT < 34) return false;
            ModelDownloadBackground work = obtain(this);
            return work.matches(params.getExtras().getString(TOKEN))
                    && work.stop(params.getStopReason() == JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY);
        }
    }

    public static final class LegacyService extends Service {
        private String token;

        @Override public int onStartCommand(Intent intent, int flags, int startId) {
            ModelDownloadBackground work = obtain(this);
            String requested = intent == null ? null : intent.getStringExtra(TOKEN);
            if (!work.matches(requested)) {
                if (token == null) {
                    // Cancellation can clear the request before Android delivers the start.
                    InterfaceLanguages languages = new InterfaceLanguages(this);
                    getSystemService(NotificationManager.class).createNotificationChannel(
                            new NotificationChannel(CHANNEL, languages.text("settings.models"),
                                    NotificationManager.IMPORTANCE_LOW));
                    startForeground(NOTICE_ID, new Notification.Builder(this, CHANNEL)
                            .setSmallIcon(android.R.drawable.stat_sys_download)
                            .setContentTitle(languages.text("settings.models")).build());
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelfResult(startId);
                }
                return START_NOT_STICKY;
            }
            token = requested;
            startForeground(NOTICE_ID, work.notice());

            work.start(() -> {
                token = null;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelfResult(startId);
            });
            return START_NOT_STICKY;
        }

        @Override public void onDestroy() {
            ModelDownloadBackground work = obtain(this);
            if (work.matches(token)) work.stop(false);
            super.onDestroy();
        }

        @Override public IBinder onBind(Intent intent) { return null; }
    }

    public static final class CancelReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            ModelDownloadBackground work = obtain(context);
            if (work.matches(intent.getStringExtra(TOKEN))) work.cancel();
        }
    }
}
