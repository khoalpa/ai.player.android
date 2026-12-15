package com.aiplayer.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

/** Keeps user-requested transcript/translation work alive after the UI closes. */
public final class VideoWorkService extends Service {
    static final String OPEN_WORK = "com.aiplayer.android.OPEN_VIDEO_WORK";
    static final String FINISHED_AT = "finished_at";
    private static final String CHANNEL = "video_processing";
    private static final String CANCEL = "com.aiplayer.android.CANCEL_WORK";
    private static final int ID = 10;
    private static final int RESULT_ID = 11;
    private static VideoWorkService running;
    private boolean stopping;
    private PowerManager.WakeLock wakeLock;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable deadline = () -> onTimeout(0, 0);

    @Override public void onCreate() {
        super.onCreate();
        notificationLanguages = new InterfaceLanguages(this);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, notificationLanguages.text("task.transcript_processing"),
                        NotificationManager.IMPORTANCE_LOW));
        wakeLock = getSystemService(PowerManager.class).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "AIPlayer:VideoProcessing");
        wakeLock.acquire(6 * 60 * 60 * 1000L);
        main.postDelayed(deadline, 6 * 60 * 60 * 1000L);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        stopping = false;
        // Always promote even if the work finished before this start was delivered.
        Notification notification = notification();
        try {
            if (Build.VERSION.SDK_INT >= 35) {
                startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING);
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(ID, notification);
            }
        } catch (RuntimeException ex) {
            VideoWork work = VideoWork.existing();
            if (work != null) work.stopBackgroundWork("task.background_failed");
            stopSelf();
            return START_NOT_STICKY;
        }
        running = this;
        VideoWork work = VideoWork.existing();
        if (intent != null && CANCEL.equals(intent.getAction()) && work != null && work.session.busy) {
            work.cancelWork(UiText.brief(UiText.label("task.stopped")));
        } else if (intent != null && CANCEL.equals(intent.getAction()) && work != null && work.pauseReview != null) {
            work.pauseReview.run();
        }
        refresh();
        return START_NOT_STICKY;
    }

    static void refresh() {
        if (running == null) return;
        VideoWork work = VideoWork.existing();
        if (work == null || (!work.session.busy && !work.savingResult() && work.backgroundReview == null)) {
            VideoWorkService service = running;
            running = null;
            service.stopping = true;
            service.stopForeground(STOP_FOREGROUND_REMOVE);
            service.stopSelf();
            if (work != null) work.serviceStopped();
        } else {
            running.getSystemService(NotificationManager.class).notify(ID, running.notification());
        }
    }

    private InterfaceLanguages notificationLanguages;

    private Notification notification() {
        VideoWork work = VideoWork.existing();
        String message = work == null || work.status() == null ? notificationLanguages.text("task.video_processing")
                : UiText.render(StorageSpace.display(this, work.status(), notificationLanguages), notificationLanguages::text);
        String stage = work == null || work.session.runningTask == null
                ? (work != null && work.savingResult() ? "task.saving" : "task.video_processing")
                : work.session.runningTask == VideoSession.Task.TRANSCRIPT
                        ? "task.creating_transcript" : "task.translating";
        String video = work == null ? null : work.session.videoName;
        int progress = work == null || !work.session.busy ? -1 : work.session.backgroundProgress();
        ImprovementReview review = work == null || work.session.busy ? null : work.backgroundReview;
        if (review != null) {
            stage = review.titleKey();
            message = review.modelLabel + " · " + review.completed + "/" + review.batchSize;
            video = review.name;
            progress = 100 * review.completed / Math.max(1, review.batchSize);
        }
        PendingIntent cancel = PendingIntent.getService(this, 1,
                new Intent(this, VideoWorkService.class).setAction(CANCEL),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(notificationLanguages.text(stage)).setContentText(message)
                .setSubText(video).setProgress(100, Math.max(0, progress), progress < 0)
                .setContentIntent(openWork(this, 0, 0)).setOngoing(true).setOnlyAlertOnce(true);
        if (review != null) {
            builder.addAction(new Notification.Action.Builder(null, notificationLanguages.text("player.stream_pause"), cancel).build());
        } else if (work != null && work.session.busy) {
            String details = TaskDetails.withModel(message, work.session.runningModel());
            String remaining = UiText.render(work.session.remainingTaskTime(), notificationLanguages::text);
            if (remaining != null) details += "\n" + remaining;
            builder.setStyle(new Notification.BigTextStyle().bigText(details));
            builder.addAction(new Notification.Action.Builder(null, notificationLanguages.text("common.cancel"), cancel).build());
        }
        return builder.build();
    }

    private static PendingIntent openWork(android.content.Context context, int request, long finishedAt) {
        Intent open = new Intent(context, MainActivity.class).setAction(OPEN_WORK)
                .putExtra(FINISHED_AT, finishedAt)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context, request, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void showResult(android.content.Context context, VideoWork.Result result) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(CHANNEL) == null) return;
        InterfaceLanguages languages = new InterfaceLanguages(context);
        String title = languages.text(result.task == VideoSession.Task.TRANSCRIPT
                ? "task.asr_ready" : "task.translation_done");
        manager.notify(RESULT_ID, new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title).setContentText(result.name).setAutoCancel(true)
                .setContentIntent(openWork(context, RESULT_ID, result.finishedAt)).build());
    }

    @Override public void onTimeout(int startId, int fgsType) {
        VideoWork work = VideoWork.existing();
        if (work != null) work.stopBackgroundWork("task.background_timeout");
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (running == this) running = null;
        VideoWork work = VideoWork.existing();
        if (work != null && !stopping) work.serviceStopped();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
