package com.klmusic.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

import java.io.File;
import java.io.FileInputStream;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** Update-download session control (2.9.62): foreground service for
 *  background downloading, notification progress with a cancel
 *  action, and the cancel flag the download loops poll.
 *
 * Soft-fix A (session single-flight / connection unregister / notify
 * cancel): a session generation owns the service+notification.
 * begin() while a session is active is ignored instead of resetting
 * the cancel flag under a running (possibly just-cancelled) download;
 * finish()/cancel() tear down immediately and only for the owning
 * generation (finishSession), so a stale finish from a previous
 * attempt cannot kill a newer session's notification, and a service
 * that starts after finish/cancel (startForegroundService is async)
 * recognises its stale generation and stops itself instead of
 * leaving an ongoing notification with no download behind it.
 * Connections must be unregister()ed by their owners; previously the
 * set only ever grew, leaking every connection of every attempt and
 * making cancel() disconnect long-dead sockets.
 *
 * 2.9.95 background-download stall: the dataSync foreground service
 * raises process importance but does NOT keep the CPU awake, and no
 * WakeLock was ever taken (the WAKE_LOCK permission was declared but
 * unused). Backgrounded / screen off, the CPU slept, socket reads
 * froze mid-download and only lurched forward on wakeups, so the
 * progress bar sat stuck until the app returned to the foreground.
 * A session now holds a PARTIAL_WAKE_LOCK from begin() until
 * finish()/cancel() (60-minute timeout as a leak safety net; the
 * package is ~5MB, far inside that even on weak networks with all
 * retries). */
public final class klupd {
    private klupd() {}

    public static final int NOTIFY_ID = 0x4b4c;
    public static final String EXTRA_SESSION = "klupd_session";
    private static final String CHANNEL = "kl_update_download";

    private static final AtomicInteger sessionSeq = new AtomicInteger(0);
    private static volatile int activeSession = 0;
    private static volatile boolean cancelled;
    private static volatile Context appCtx;
    private static volatile String versionLabel = "";
    private static volatile int lastPercent = -1;
    private static long lastNotifyMs;
    private static int warmTickerSession = 0;
    private static final Set<HttpURLConnection> conns =
            Collections.synchronizedSet(new HashSet<HttpURLConnection>());
    private static PowerManager.WakeLock wakeLock;
    /** Connections collected under the lock, disconnected after
     *  releasing it so a blocking disconnect cannot stall the
     *  main thread / FGS deadline (3.0.57). */
    private static List<HttpURLConnection> pendingDisconnect;
    private static volatile long wakeLockAtMs = 0L;
    /** Renew the 15min lease at most every 5min while a
     *  download session is active and making progress. */
    public static void renewWakeLock() {
        if (activeSession == 0 || cancelled) return;
        long now = System.currentTimeMillis();
        if (now - wakeLockAtMs < 5L * 60L * 1000L) return;
        synchronized (klupd.class) {
            if (activeSession != 0 && !cancelled
                    && now - wakeLockAtMs >= 5L * 60L * 1000L)
                acquireWakeLockLocked();
        }
    }

    // 3.0.10 pre-download: after the user clicks update the
    // notification holds the warm label for 2s (dialog side is
    // held by klpre's wrapped callback), then real-time
    // progress flows. Reports inside the window are dropped,
    // not queued -- the next report after the window carries
    // the true percentage, and the monotonic guard in
    // reportPercent prevents regression.
    private static volatile long holdUntilMs = 0L;
    public static void holdProgress(long ms) {
        holdUntilMs = System.currentTimeMillis() + ms;
    }

    /** 3.0.10: user clicked update on a session that was just
     *  cancelled as a pre-download (notification cancel /
     *  prompt dismissed) and may still be unwinding. Revive
     *  the same session instead of letting the click die on
     *  the cancelled flag: clearing it lets the unwinding
     *  download continue the same package, and the host call
     *  then fast-paths/resumes under the single-flight lock.
     *  Returns false when there is no cancelled session to
     *  revive (caller begins a fresh one). */
    public static boolean resumeIfCancelled(Context ctx, String version) {
        synchronized (klupd.class) {
            if (activeSession == 0 || !cancelled) return false;
            cancelled = false;
            versionLabel = version == null ? "" : version;
            try {
                appCtx = ctx.getApplicationContext();
                acquireWakeLockLocked();
            } catch (Throwable t) {}
            startWarmTickerLocked(activeSession);
            return true;
        }
    }

    /** 3.0.10: a pre-download begun in the background may not
     *  have been allowed to start the foreground service
     *  (Android 12+ background FGS restrictions; beginSession
     *  fell back to a plain notification). When the user
     *  clicks update in the foreground, (re)start it so the
     *  download keeps FGS protection if backgrounded again.
     *  Restarting an already-running service is harmless:
     *  klupdsvc re-posts the same notification. */
    public static void ensureService(Context ctx) {
        try {
            int session = activeSession;
            if (session == 0 || cancelled || ctx == null) return;
            Context app = ctx.getApplicationContext();
            appCtx = app;
            Intent i = new Intent(app, klupdsvc.class);
            i.putExtra(EXTRA_SESSION, session);
            klupdsvc.startPending = true;
            try {
                app.startForegroundService(i);
            } catch (Throwable t) {
                klupdsvc.startPending = false;
                throw t;
            }
        } catch (Throwable t) {}
    }

    public static boolean isActive() { return activeSession != 0; }
    public static int activeSession() { return activeSession; }
    public static boolean isSessionCurrent(int session) {
        return session != 0 && session == activeSession && !cancelled;
    }

    /** Called once before the retry loop. Starts the foreground
     *  service so the download keeps running with the app in the
     *  background; failure to start it only loses the notification.
     *  Returns the session generation, or 0 if a session is already
     *  active (duplicate begin: the running session keeps ownership,
     *  its cancel flag is NOT reset). Hosts should prefer
     *  beginSession/finishSession; begin() keeps the old void
     *  descriptor for existing smali callers. */
    public static int beginSession(Context ctx, String version) {
        synchronized (klupd.class) {
            if (activeSession != 0) return 0;
            int session = sessionSeq.incrementAndGet();
            if (session == 0) session = sessionSeq.incrementAndGet();
            activeSession = session;
            cancelled = false;
            lastPercent = -1;
            lastNotifyMs = 0;
            versionLabel = version == null ? "" : version;
            try {
                appCtx = ctx.getApplicationContext();
                acquireWakeLockLocked();
                Intent i = new Intent(appCtx, klupdsvc.class);
                i.putExtra(EXTRA_SESSION, session);
                klupdsvc.startPending = true;
                try {
                    appCtx.startForegroundService(i);
                } catch (Throwable t) {
                    klupdsvc.startPending = false;
                    throw t;
                }
            } catch (Throwable t) {
                try {
                    if (appCtx != null) notifyProgress(0);
                } catch (Throwable t2) {}
            }
            startWarmTickerLocked(session);
            return session;
        }
    }

    /** 3.0.7: the thread-start window (connections warming up,
     *  first bytes not yet flowing) reads as a stuck 0-5% bar.
     *  Until progress passes 5% the dialog/notification show
     *  启动加速引擎中 with cycling dots instead; a resume seed
     *  already past 5% goes straight to the normal percentage.
     *  The ticker re-notifies and bumps the dialog host tick
     *  every 400ms so the dots animate even while no bytes have
     *  arrived yet; it exits past 5%, on session end/cancel, or
     *  after 3 minutes (label stays, animation stops). */
    public static String progressLabel(float f) {
        if (f <= 0.05f) return warmLabel();
        int p = (int) (f * 100f);
        if (p > 100) p = 100;
        return "已下载 " + p + "%";
    }

    private static String warmLabel() {
        int dots = (int) ((System.currentTimeMillis() / 400L) % 4L);
        StringBuilder sb = new StringBuilder("启动加速引擎中");
        for (int i = 0; i < dots; i++) sb.append('.');
        return sb.toString();
    }

    /** Caller holds klupd.class. */
    private static void startWarmTickerLocked(final int session) {
        if (warmTickerSession == session) return;
        warmTickerSession = session;
        Thread t = new Thread(new Runnable() {
            public void run() {
                long end = System.currentTimeMillis() + 180000L;
                while (System.currentTimeMillis() < end) {
                    synchronized (klupd.class) {
                        if (session != activeSession || cancelled
                                || lastPercent > 5) {
                            if (warmTickerSession == session)
                                warmTickerSession = 0;
                            return;
                        }
                    }
                    int p;
                    synchronized (klupd.class) {
                        p = lastPercent < 0 ? 0 : lastPercent;
                    }
                    notifyProgress(p);
                    try {
                        Class.forName("klpoll")
                                .getMethod("bump").invoke(null);
                    } catch (Throwable t2) {}
                    try { Thread.sleep(400L); }
                    catch (InterruptedException e) { return; }
                }
                synchronized (klupd.class) {
                    if (warmTickerSession == session)
                        warmTickerSession = 0;
                }
            }
        }, "klupd-warm");
        t.setDaemon(true);
        t.start();
    }

    public static void begin(Context ctx, String version) {
        beginSession(ctx, version);
    }

    /** Called on success, final failure and cancel: stop the
     *  service and clear the notification. Only the owning
     *  generation tears down; a stale finish is a no-op. */
    public static void finishSession(int session) {
        synchronized (klupd.class) {
            if (session == 0 || session != activeSession) return;
            activeSession = 0;
            teardownLocked();
        }
        drainPendingDisconnect();
    }

    public static void finish() {
        synchronized (klupd.class) {
            if (activeSession == 0) return;
            activeSession = 0;
            teardownLocked();
        }
        drainPendingDisconnect();
    }

    private static void drainPendingDisconnect() {
        List<HttpURLConnection> live;
        synchronized (klupd.class) {
            live = pendingDisconnect;
            pendingDisconnect = null;
        }
        if (live == null) return;
        for (HttpURLConnection c : live) {
            try { c.disconnect(); } catch (Throwable t) {}
        }
    }

    /** Caller holds klupd.class. Failure only loses the wake lock;
     *  the foreground service still runs. */
    private static void acquireWakeLockLocked() {
        try {
            if (appCtx == null) return;
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) appCtx
                        .getSystemService(Context.POWER_SERVICE);
                if (pm == null) return;
                wakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "klmusic:update-download");
                wakeLock.setReferenceCounted(false);
            }
            // 3.0.3 item 39: 15min lease, renewed on progress
            // (renewWakeLock), instead of one 60min hold that
            // keeps the CPU awake long after a stuck download.
            wakeLock.acquire(15L * 60L * 1000L);
            wakeLockAtMs = System.currentTimeMillis();
        } catch (Throwable t) {}
    }

    /** Caller holds klupd.class. */
    private static void releaseWakeLockLocked() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable t) {}
    }

    /** Caller holds klupd.class. stopService racing ahead of a
     *  pending startForegroundService can destroy klupdsvc before
     *  it ever calls startForeground, raising
     *  ForegroundServiceDidNotStartInTimeException (3.0.57).
     *  While a start is pending and fg has not happened, skip the
     *  stop: the service sees the stale/cancelled session, goes
     *  foreground, and stops itself. */
    private static void stopServiceSafelyLocked() {
        try {
            if (appCtx == null) return;
            if (klupdsvc.startPending && !klupdsvc.fgDone) return;
            appCtx.stopService(new Intent(appCtx, klupdsvc.class));
        } catch (Throwable t) {}
    }

    private static void teardownLocked() {
        releaseWakeLockLocked();
        // Any connection still registered at teardown belongs to a
        // loop that should already have exited; disconnect so a
        // straggler cannot keep writing after the session ended.
        synchronized (conns) {
            pendingDisconnect =
                    new ArrayList<HttpURLConnection>(conns);
            conns.clear();
        }
        try {
            stopServiceSafelyLocked();
            if (appCtx != null) {
                NotificationManager nm = (NotificationManager)
                        appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.cancel(NOTIFY_ID);
            }
        } catch (Throwable t) {}
    }

    /** Notification cancel action. Disconnecting live connections
     *  makes blocked reads fail immediately instead of waiting out
     *  the read timeout; loops then see the flag and abort with a
     *  non-retryable cancelled error. Partial files stay for resume.
     *  Tears the service/notification down at once: previously they
     *  lingered until the download loop noticed and called finish(),
     *  which never happens if the loop already exited or is stuck
     *  outside a network read. The session stays "active" (cancelled)
     *  until finish() so a duplicate begin cannot resurrect it; the
     *  retry wrapper's finish() releases it. */
    public static void cancel() {
        cancelled = true;
        synchronized (klupd.class) {
            releaseWakeLockLocked();
            synchronized (conns) {
                pendingDisconnect =
                        new ArrayList<HttpURLConnection>(conns);
            }
            try {
                stopServiceSafelyLocked();
                if (appCtx != null) {
                    NotificationManager nm = (NotificationManager)
                            appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm != null) nm.cancel(NOTIFY_ID);
                }
            } catch (Throwable t) {}
        }
        drainPendingDisconnect();
    }

    public static boolean isCancelled() {
        return cancelled;
    }

    public static void checkCancelled() {
        if (cancelled) throw new IllegalStateException("已取消下载");
    }

    public static void register(HttpURLConnection c) {
        if (c == null) return;
        conns.add(c);
        if (cancelled) {
            try { c.disconnect(); } catch (Throwable t) {}
        }
    }

    /** Owners must call this in their finally block. */
    public static void unregister(HttpURLConnection c) {
        if (c != null) conns.remove(c);
    }

    /** Disconnect every live connection without cancelling the
     *  session (multi-segment download: one segment failed, stop the
     *  rest instead of letting them run to completion). */
    public static void disconnectAll() {
        List<HttpURLConnection> live;
        synchronized (conns) {
            live = new ArrayList<HttpURLConnection>(conns);
        }
        for (HttpURLConnection c : live) {
            try { c.disconnect(); } catch (Throwable t) {}
        }
    }

    /** Retry backoff that wakes up on cancel. */
    public static void sleepCancellable(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (true) {
            checkCancelled();
            long left = end - System.currentTimeMillis();
            if (left <= 0) return;
            try {
                Thread.sleep(Math.min(left, 200L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                checkCancelled();
                return;
            }
        }
    }

    public static int currentPercent() {
        // No lock: called from klupdsvc on the main thread inside
        // the FGS start deadline; a lock holder doing network
        // teardown must never stall it (3.0.57).
        int p = lastPercent;
        return p < 0 ? 0 : p;
    }

    /** A new attempt (retry / delta->full fallback) restarts the bar;
     *  without this the monotonic guard below would pin it. */
    public static void resetProgress() {
        synchronized (klupd.class) {
            lastPercent = -1;
            lastNotifyMs = 0;
            // A retry/fallback re-enters the warm window; restart
            // the dots ticker if it already exited past 5%.
            if (activeSession != 0 && !cancelled)
                startWarmTickerLocked(activeSession);
        }
    }

    public static void reportPercent(float f) {
        renewWakeLock();
        if (System.currentTimeMillis() < holdUntilMs) return;
        int p = (int) (f * 100f);
        if (p < 0) p = 0;
        if (p > 100) p = 100;
        synchronized (klupd.class) {
            if (activeSession == 0 || cancelled) return;
            // Segment threads report concurrently; never let the
            // notification regress or flicker out of order.
            if (p <= lastPercent) return;
            long now = System.currentTimeMillis();
            // 2.9.101: a resume seed is a large jump; never let the
            // 400ms throttle swallow it and leave the notification
            // showing the pre-resume percentage.
            if (p < 100 && now - lastNotifyMs < 400
                    && p - lastPercent < 5) return;
            lastPercent = p;
            lastNotifyMs = now;
        }
        notifyProgress(p);
    }

    private static void notifyProgress(int percent) {
        try {
            Context ctx = appCtx;
            if (ctx == null || activeSession == 0 || cancelled) return;
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIFY_ID,
                    buildNotification(ctx, percent));
        } catch (Throwable t) {}
    }

    public static Notification buildNotification(Context ctx, int percent) {
        NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL, "更新下载", NotificationManager.IMPORTANCE_LOW));
        }
        Intent cancelIntent = new Intent(ctx, klupdsvc.class);
        cancelIntent.setAction(klupdsvc.ACTION_CANCEL);
        cancelIntent.putExtra(EXTRA_SESSION, activeSession);
        PendingIntent cancelPi = PendingIntent.getService(ctx, 7,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        boolean warm = percent <= 5;
        Notification.Builder b = new Notification.Builder(ctx, CHANNEL)
                .setContentTitle("正在下载更新 " + versionLabel)
                .setContentText(warm ? warmLabel()
                        : "已下载 " + percent + "%")
                .setSmallIcon(17301633) // android.R.drawable.stat_sys_download
                .setProgress(100, percent, warm)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, "取消下载", cancelPi);
        try {
            Intent launch = ctx.getPackageManager()
                    .getLaunchIntentForPackage(ctx.getPackageName());
            if (launch != null) {
                b.setContentIntent(PendingIntent.getActivity(ctx, 8, launch,
                        PendingIntent.FLAG_UPDATE_CURRENT
                                | PendingIntent.FLAG_IMMUTABLE));
            }
        } catch (Throwable t) {}
        return b.build();
    }

    // 2.9.96: downloaded-package probe for the update dialog.
    // Mirrors UpdateChecker download reuse rule exactly: cache file
    // updates/KLMusic-<version>.apk exists, length == size, MD5
    // matches (blank MD5 never counts as downloaded). Result cached
    // on path+length+mtime+expected MD5 so the 2s poll recomposition
    // does not re-hash 4.7MB every tick.
    private static String dlCacheKey;
    private static boolean dlCacheVal;

    public static boolean downloaded(Context ctx, Object info) {
        try {
            if (ctx == null || info == null) return false;
            Class<?> c = info.getClass();
            String version = (String) c.getMethod("getVersionName").invoke(info);
            long size = ((Number) c.getMethod("getSize").invoke(info)).longValue();
            String md5 = (String) c.getMethod("getMd5").invoke(info);
            if (version == null || md5 == null || md5.length() == 0) return false;
            File f = new File(new File(ctx.getCacheDir(), "updates"),
                    "KLMusic-" + version + ".apk");
            if (!f.isFile() || f.length() != size) return false;
            String key = f.getAbsolutePath() + "|" + f.length() + "|"
                    + f.lastModified() + "|" + md5;
            synchronized (klupd.class) {
                if (key.equals(dlCacheKey)) return dlCacheVal;
            }
            boolean ok = md5.equalsIgnoreCase(hashOf(f, md5.length()));
            synchronized (klupd.class) { dlCacheKey = key; dlCacheVal = ok; }
            return ok;
        } catch (Throwable t) { return false; }
    }

    private static String hashOf(File f, int hashLen) throws Exception {
        MessageDigest md = MessageDigest.getInstance(
                hashLen == 64 ? "SHA-256" : "MD5");
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally { in.close(); }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }
}
