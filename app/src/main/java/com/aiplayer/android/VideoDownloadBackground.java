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
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.os.PersistableBundle;
import android.os.PowerManager;

import java.io.File;

/** Android execution and notification support for one user-requested video transfer. */
public final class VideoDownloadBackground {
    static final String OPEN = "com.aiplayer.android.OPEN_VIDEO_DOWNLOAD";
    static final String FILE = "savedVideo";
    private static final String TOKEN = "downloadToken";
    private static final String CHANNEL = "video_downloads";
    private static final int JOB_ID = 4621;
    private static final int PROGRESS_ID = 4622;
    private static final int RESULT_ID = 4623;

    static boolean schedule(Context context, String token) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                PersistableBundle extras = new PersistableBundle();
                extras.putString(TOKEN, token);
                JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(context, TransferJob.class))
                        .setUserInitiated(true)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setExtras(extras)
                        .build();
                return context.getSystemService(JobScheduler.class).schedule(job) == JobScheduler.RESULT_SUCCESS;
            }
            return context.startForegroundService(new Intent(context, LegacyService.class)
                    .putExtra(TOKEN, token)) != null;
        } catch (RuntimeException unavailable) {
            android.util.Log.w("VideoDownload", "Could not schedule download", unavailable);
            return false;
        }
    }

    static void cancelPending(Context context, String token) {
        if (Build.VERSION.SDK_INT >= 34) context.getSystemService(JobScheduler.class).cancel(JOB_ID);
        else LegacyService.stopIfRunning(token);
    }

    static Notification progress(Context context, VideoDownloadFlow flow, String token, String status, int percent) {
        PendingIntent cancel = PendingIntent.getBroadcast(context, PROGRESS_ID,
                new Intent(context, CancelReceiver.class)
                        .setData(android.net.Uri.fromParts("video-download", token, null)).putExtra(TOKEN, token),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return notification(context, flow, null)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(flow.ui("player.downloading_video"))
                .setContentText(status)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, Math.max(0, percent), percent < 0)
                .addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel),
                        flow.ui("common.cancel"), cancel).build())
                .build();
    }

    static void result(Context context, VideoDownloadFlow flow, File file, String status) {
        int actionIcon = file == null ? android.R.drawable.ic_menu_rotate : android.R.drawable.ic_media_play;
        Notification notice = notification(context, flow, file)
                .setSmallIcon(file == null ? android.R.drawable.stat_notify_error : android.R.drawable.stat_sys_download_done)
                .setContentTitle(flow.ui(file == null ? "player.download_video" : "player.video_saved"))
                .setContentText(status)
                .addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(context, actionIcon),
                        flow.ui(file == null ? "common.retry" : "home.open"), openIntent(context, file)).build())
                .setStyle(new Notification.BigTextStyle().bigText(status))
                .setAutoCancel(true)
                .build();
        publish(context, RESULT_ID, notice);
    }

    static void update(Context context, Notification notice) {
        publish(context, PROGRESS_ID, notice);
    }

    private static void publish(Context context, int id, Notification notice) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        context.getSystemService(NotificationManager.class).notify(id, notice);
    }

    private static Notification.Builder notification(Context context, VideoDownloadFlow flow, File file) {
        context.getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, flow.ui("player.download_video"), NotificationManager.IMPORTANCE_LOW));
        return new Notification.Builder(context, CHANNEL).setLocalOnly(true)
                .setContentIntent(openIntent(context, file));
    }

    private static PendingIntent openIntent(Context context, File file) {
        Intent open = new Intent(context, MainActivity.class).setAction(OPEN)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (file != null) open.putExtra(FILE, file.getName());
        return PendingIntent.getActivity(context, file == null ? PROGRESS_ID : RESULT_ID,
                open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    public static final class TransferJob extends JobService {
        @Override public boolean onStartJob(JobParameters params) {
            if (Build.VERSION.SDK_INT < 34) return false;
            String token = params.getExtras().getString(TOKEN);
            VideoDownloadFlow flow = VideoDownloadFlow.get(this);
            Notification notice = flow.backgroundNotification(token);
            if (notice == null) return false;
            setNotification(params, PROGRESS_ID, notice, JOB_END_NOTIFICATION_POLICY_REMOVE);
            flow.startBackground(token, () -> jobFinished(params, false));
            return true;
        }

        @Override public boolean onStopJob(JobParameters params) {
            if (Build.VERSION.SDK_INT < 34) return false;
            String token = params.getExtras().getString(TOKEN);
            VideoDownloadFlow flow = VideoDownloadFlow.get(this);
            if (params.getStopReason() == JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY) {
                return flow.waitForNetwork(token);
            }
            flow.interruptBackground(token);
            return false;
        }
    }

    public static final class LegacyService extends Service {
        private static LegacyService running;
        private String token;
        private int transferStartId;
        private PowerManager.WakeLock wakeLock;
        private ConnectivityManager connectivity;
        private ConnectivityManager.NetworkCallback networkCallback;
        private Network runningNetwork;

        private static void stopIfRunning(String token) {
            LegacyService service = running;
            if (service != null && token.equals(service.token)) service.stopTransfer(service.transferStartId);
        }

        @Override public int onStartCommand(Intent intent, int flags, int startId) {
            String requested = intent == null ? null : intent.getStringExtra(TOKEN);
            VideoDownloadFlow flow = VideoDownloadFlow.get(this);
            Notification notice = flow.backgroundNotification(requested);
            if (notice == null) {
                // A cancelled request may still have a pending startForegroundService delivery.
                if (running != this) {
                    startForeground(PROGRESS_ID, notification(this, flow, null)
                            .setSmallIcon(android.R.drawable.stat_sys_download)
                            .setContentTitle(flow.ui("player.download_cancelled")).build());
                    stopForeground(STOP_FOREGROUND_REMOVE);
                }
                if (token == null) stopSelfResult(startId);
                return START_NOT_STICKY;
            }
            stopWatchingNetwork();
            releaseWakeLock();
            runningNetwork = null;
            token = requested;
            transferStartId = startId;
            startForeground(PROGRESS_ID, notice);
            running = this;
            wakeLock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AIPlayer:VideoDownload");
            wakeLock.acquire(6 * 60 * 60 * 1000L);
            connectivity = getSystemService(ConnectivityManager.class);
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                    if (networkCallback != this) return;
                    if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                        if (runningNetwork != null) return;
                        runningNetwork = network;
                        flow.startBackground(requested, () -> stopTransfer(startId));
                    } else {
                        onLost(network);
                    }
                }

                @Override public void onLost(Network network) {
                    if (networkCallback == this && network.equals(runningNetwork)) {
                        runningNetwork = null;
                        flow.waitForNetwork(requested);
                        Notification waiting = flow.backgroundNotification(requested);
                        if (waiting != null) update(LegacyService.this, waiting);
                    }
                }
            };
            connectivity.registerDefaultNetworkCallback(networkCallback, new Handler(Looper.getMainLooper()));
            return START_NOT_STICKY;
        }

        private void stopTransfer(int startId) {
            if (transferStartId != startId) return;
            token = null;
            stopWatchingNetwork();
            releaseWakeLock();
            stopForeground(STOP_FOREGROUND_REMOVE);
            if (running == this) running = null;
            stopSelfResult(startId);
        }

        @Override public void onDestroy() {
            if (running == this) running = null;
            stopWatchingNetwork();
            releaseWakeLock();
            VideoDownloadFlow.get(this).interruptBackground(token);
            super.onDestroy();
        }

        private void stopWatchingNetwork() {
            if (networkCallback == null) return;
            connectivity.unregisterNetworkCallback(networkCallback);
            networkCallback = null;
        }

        private void releaseWakeLock() {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            wakeLock = null;
        }

        @Override public IBinder onBind(Intent intent) { return null; }
    }

    public static final class CancelReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            VideoDownloadFlow.get(context).cancelBackground(intent.getStringExtra(TOKEN));
        }
    }
}
