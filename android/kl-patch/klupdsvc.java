package com.klmusic.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;

/** Foreground service keeping the update download alive in the
 *  background. 3.0.57 hardening after a real-device
 *  ForegroundServiceDidNotStartInTimeException on 3.0.56 despite
 *  the 3.0.55 fg()-first fix. Remaining holes closed here:
 *
 *  1. fg() used to build the RICH notification first, which took
 *     the klupd.class lock (currentPercent) and made several
 *     binder calls (channel, PendingIntents, launch intent) on
 *     the main thread before startForeground. A download thread
 *     holding that lock through teardown/cancel disconnects could
 *     stall the main thread past the ~5s FGS deadline. Now fg()
 *     posts a minimal inline notification FIRST -- no klupd lock,
 *     no rich build -- and only afterwards upgrades it to the
 *     rich progress notification via NotificationManager.notify.
 *  2. fg() failures were swallowed after one rich + one minimal
 *     attempt. Now three attempts: minimal with explicit
 *     dataSync type, minimal 2-arg, bare builder. fgDone records
 *     success so klupd teardown knows whether stopService is safe.
 *  3. klupd teardown/cancel used to stopService() unconditionally;
 *     if that raced ahead of this service's creation (async
 *     startForegroundService), the service could be destroyed
 *     before ever calling startForeground, which still raises
 *     ForegroundServiceDidNotStartInTimeException. klupd now
 *     skips stopService while a start is pending and fg has not
 *     happened; this service then sees the stale/cancelled
 *     session in onStartCommand, goes foreground, and stops
 *     itself. */
public class klupdsvc extends Service {
    public static final String ACTION_CANCEL =
            "com.klmusic.app.CANCEL_UPDATE_DOWNLOAD";

    /** True once startForeground has succeeded for this instance. */
    static volatile boolean fgDone = false;
    /** True between startForegroundService and fg/onDestroy. */
    static volatile boolean startPending = false;

    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification minimal() {
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(new NotificationChannel(
                        "kl_update_download", "更新下载",
                        NotificationManager.IMPORTANCE_LOW));
            }
        } catch (Throwable t) {}
        return new Notification.Builder(this, "kl_update_download")
                .setContentTitle("正在下载更新")
                .setSmallIcon(17301633)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    /** Minimal-first foreground entry; never touches klupd locks. */
    private void fg() {
        if (fgDone) return;
        try {
            startForeground(klupd.NOTIFY_ID, minimal(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            fgDone = true;
            startPending = false;
            return;
        } catch (Throwable t) {}
        try {
            startForeground(klupd.NOTIFY_ID, minimal());
            fgDone = true;
            startPending = false;
            return;
        } catch (Throwable t) {}
        try {
            Notification n = new Notification.Builder(
                    this, "kl_update_download")
                    .setContentTitle("正在下载更新")
                    .setSmallIcon(17301633)
                    .build();
            startForeground(klupd.NOTIFY_ID, n);
            fgDone = true;
            startPending = false;
        } catch (Throwable t) {}
    }

    /** Upgrade the minimal notification to the rich progress one.
     *  Only after fg() succeeded, so a slow/failed rich build can
     *  never endanger the FGS deadline. */
    private void rich() {
        if (!fgDone) return;
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(klupd.NOTIFY_ID, klupd.buildNotification(
                        this, klupd.currentPercent()));
            }
        } catch (Throwable t) {}
    }

    private void stopNow(int startId) {
        try { stopForeground(true); } catch (Throwable t) {}
        stopSelf(startId);
    }

    public void onCreate() {
        super.onCreate();
        fg();
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        fg();
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            int session = intent.getIntExtra(klupd.EXTRA_SESSION, 0);
            if (session == 0 || session == klupd.activeSession()) {
                klupd.cancel();
            }
            stopNow(startId);
            return START_NOT_STICKY;
        }
        int session = intent == null ? 0
                : intent.getIntExtra(klupd.EXTRA_SESSION, 0);
        if (!klupd.isSessionCurrent(session)) {
            // Session finished/cancelled/superseded before we were
            // scheduled (or null-intent restart): fg already done
            // above, now stop without lingering.
            stopNow(startId);
            return START_NOT_STICKY;
        }
        rich();
        return START_NOT_STICKY;
    }

    public void onDestroy() {
        fgDone = false;
        startPending = false;
        super.onDestroy();
    }
}
