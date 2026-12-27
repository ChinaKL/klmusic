import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;
import com.klmusic.app.data.AuthKt;
import com.klmusic.app.data.UpdateInfo;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
/** 2.9.79: update/notice prompts no longer wait for restart or manual
 * check. A poll thread re-checks for updates (dg2 silent) and bumps a
 * snapshot tick that the notice host (s71) uses as its LaunchedEffect
 * key, so a newly published notice/update pops on whatever screen is
 * showing -- except the search page (COUI search bar expanded) and
 * the lyrics/player page (nq0 player-open state), where both dialog
 * hosts (c62 update, s71 notice) are gated off. Leaving those pages
 * triggers an immediate tick+check, so a pending prompt appears then.
 * A version the user cancelled is not re-popped by polling (manual
 * check / channel switch clears that via manual()).
 *
 * Soft-fix A (gate races / false suppression / battery):
 * - Blocked-state transitions bump the tick immediately from the
 *   setters (main thread, during composition). Previously only the
 *   2s poll noticed, so a dialog composed in the same frame the
 *   lyrics/search page opened could sit over it until the next tick,
 *   and a pending prompt waited up to 2s after leaving those pages.
 *   The tick read in c62/s71 composition forces both hosts to
 *   recompose and re-evaluate blocked() right away.
 * - Dismissal bookkeeping is lock-guarded and manual() opens a grace
 *   window: previously manual() clearing dismissedCode raced the poll
 *   thread, which could then record the *previous* dismissal (info
 *   still null, shownCode still set) and suppress the manual check's
 *   own result. A dismissal is also only recorded if the dialog was
 *   actually displayable (foreground, not blocked) while shown; info
 *   vanishing for other reasons (refresh, channel switch, download
 *   start) no longer counts as "user cancelled".
 * - foreground() reflection is cached and fails OPEN. Previously it
 *   re-ran Class.forName + 3 reflective calls every 2s forever, and
 *   any failure (renamed class/method) returned false, permanently
 *   suppressing every prompt. Dialog hosts only compose while the UI
 *   is alive, so failing open cannot pop over another app.
 * - getExpanded reflection is cached per state class; a state object
 *   whose getExpanded fails is dropped instead of re-throwing every
 *   poll. Poll sleep is adaptive (0.5s foreground / 15s background);
 *   transitions no longer depend on it, it is only a backstop.
 * 2.9.93: poll interval maxed to 2s (user 拉满), foreground sleep
 * granularity 0.5s so the 2s cadence is accurate; background
 * unchanged (no checks while backgrounded anyway). dg2 silent
 * check bypasses its 2s manual throttle and has an in-progress
 * guard, so overlapping checks cannot pile up.
 * 2.9.102: 2s polling replaced by a long connection. An events
 * thread holds GET /api/events?since=<seq> (server deploy-251
 * parks it ~45s, wakes it the moment a version/notice is
 * published); changed -> one silent check + tick. 100 devices
 * online = 100 parked connections instead of 50 check
 * requests/second. Fallbacks so an old server / dead connection
 * cannot lose prompts: events failure backs off 5s->60s and the
 * supervisor checks every 60s while events are down, plus a
 * 10-minute safety check even while events are up. Gate,
 * dismissal suppression and foreground rules unchanged; checks
 * requested while blocked/backgrounded run on unblock/kick.
 * 2.9.125: background checks too (user: background must be
 * able to check for updates, so returning to foreground does
 * not wait a long time for the prompt). The events long
 * connection now stays parked while backgrounded and the
 * supervisor runs the silent check there too (even if a
 * gated page was left open), so update info is already
 * fetched before the user returns; dismissal bookkeeping
 * still only counts a dialog actually displayable in
 * foreground, so a background-fetched prompt is never
 * recorded as cancelled. Background supervisor sleep
 * 15s -> 1s and a background->foreground transition kicks
 * an immediate tick+check, covering the case where the
 * system froze/killed the process or network in background
 * (no foreground service is added; a killed process can
 * only check on return, which now happens within ~1s). */
public final class klpoll {
    private klpoll() {}
    private static final td1 tickState = new td1(0L);
    private static final AtomicLong tickCount = new AtomicLong(0L);
    private static final AtomicBoolean started = new AtomicBoolean(false);
    private static volatile boolean lyricsOpen = false;
    // Soft-fix B (stale reference): searchState was a strong static
    // ref to a composition-owned CouiSearchBarState. If the search
    // host left composition while expanded (tab switch / activity
    // recreate), the orphaned state kept expanded=true forever and
    // blocked() suppressed every update/notice prompt until the
    // search host happened to recompose. WeakReference lets the
    // disposed state be collected; blocked() then fails open.
    private static volatile java.lang.ref.WeakReference<Object> searchStateRef = null;
    private static volatile Method expandedMethod = null;
    private static volatile Class<?> expandedClass = null;
    private static volatile long lastActionMs = 0L;
    private static volatile boolean lastBlocked = false;

    // 3.0.51: system notification when a new version is
    // received (user request), foreground or background.
    // Own high-importance channel, separate from the
    // low-importance download-progress channel. One
    // notification per versionCode, persisted so restarts
    // do not re-notify; a version the user cancelled
    // (dismissedCode) is never notified and its shade
    // entry is withdrawn on dismissal. Tap opens the app
    // with klupd_open, which clears the dismissal and
    // kicks the prompt. Permission: requested once on
    // first MainActivity resume (shared flag with the
    // chat-page ask, so it is never asked twice); if it
    // is still missing when an update arrives in the
    // foreground, a once-per-version toast guides the
    // user to the system notification settings, and the
    // notification posts as soon as permission exists
    // (notifiedCode is only recorded after a real post).
    private static final String UPDATE_CHANNEL = "kl_update_notice";
    private static final int UPDATE_NOTIFY_ID = 0x4b4d;
    private static volatile int notifiedCode = 0;
    private static volatile long followUpUntilMs = 0L;
    private static volatile java.lang.ref.WeakReference<Activity>
            resumedRef = null;

    // dismissal state, guarded by DISMISS_LOCK
    private static final Object DISMISS_LOCK = new Object();
    private static int shownCode = 0;
    private static boolean shownDisplayable = false;
    private static int dismissedCode = 0;
    private static long manualGraceUntilMs = 0L;

    public static long tick() { return tickState.g(); }

    /** 3.0.7: klupd warm-window ticker bumps this (via reflection,
     *  packaged class cannot import the root package) so the
     *  update dialog recomposes and its 启动加速引擎中 dots
     *  animate before the first progress bytes arrive. */
    public static void bump() { bumpTick(); }

    // 2.9.104 crash fix: IllegalStateException "Unsupported
    // concurrent change during composition" -- tickState was
    // written BOTH during composition (setLyrics/setSearchState
    // setters run in composition and bumped directly) and
    // outside it (events/poll threads). Compose forbids a state
    // object modified by composition and outside it. Now every
    // bump is posted to the main looper, i.e. always outside
    // composition; hosts recompose next frame instead.
    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private static void bumpTick() {
        MAIN.post(new Runnable() {
            public void run() {
                tickState.h(tickCount.incrementAndGet());
            }
        });
    }

    /** Immediate tick on unblock transitions so a pending prompt
     *  appears at once (notice refetches via its tick-keyed effect,
     *  update dialog re-reads dg2 state). The silent update check
     *  itself stays on the poll thread -- setters run during
     *  composition, where kicking off dg2.a would be a side effect;
     *  zeroing lastActionMs makes the next poll cycle run it. */
    private static volatile Thread pollThread = null;
    private static volatile boolean checkWanted = false;
    private static volatile boolean eventsOk = false;
    private static volatile Context appCtx = null;
    private static void kick() {
        lastActionMs = 0L;
        checkWanted = true;
        bumpTick();
        Thread t = pollThread;
        if (t != null) t.interrupt();
    }
    /** Events thread / supervisor: run one silent check now if
     *  displayable, else remember it for the unblock kick. */
    private static void requestCheck() {
        checkWanted = true;
        Thread t = pollThread;
        if (t != null) t.interrupt();
    }

    /** Re-evaluate the gate after a setter; act only on transitions so
     *  per-recomposition setter calls stay free. */
    private static void onGateMaybeChanged() {
        boolean b = blocked();
        if (b == lastBlocked) return;
        lastBlocked = b;
        if (b) {
            // Just became blocked: force dialog hosts to recompose now
            // so an already-composed dialog is withdrawn this frame,
            // not at the next 25s tick.
            bumpTick();
        } else if (foreground()) {
            kick();
        } else {
            bumpTick();
        }
    }

    public static void setLyrics(boolean open) {
        if (lyricsOpen == open) return;
        lyricsOpen = open;
        onGateMaybeChanged();
    }
    public static void setSearchState(Object s) {
        java.lang.ref.WeakReference<Object> ref = searchStateRef;
        if (ref == null || ref.get() != s) {
            searchStateRef = s == null ? null
                    : new java.lang.ref.WeakReference<Object>(s);
        }
        onGateMaybeChanged();
    }
    private static void persistDismissed() {
        try {
            Context c = appCtx;
            if (c != null) c.getSharedPreferences("klpoll", 0).edit()
                    .putInt("dismissedCode", dismissedCode).apply();
        } catch (Throwable ignored) {}
    }
    public static void manual() {
        synchronized (DISMISS_LOCK) {
            dismissedCode = 0;
            persistDismissed();
            shownCode = 0;
            shownDisplayable = false;
            // The poll thread may still see the pre-manual null info
            // for a cycle; do not let it re-record that dismissal.
            manualGraceUntilMs = System.currentTimeMillis() + 10000L;
        }
        // 3.0.10: manual check / channel switch also re-allows
        // pre-download for a cancelled/dismissed/failed version.
        try { klpre.manualReset(); } catch (Throwable ignored) {}
        // 3.0.61: manual check also clears the per-version
        // notified record, so a shade entry the user swiped
        // away (or a silent same-id update from older builds)
        // does not suppress the notification forever.
        try {
            Context c = appCtx;
            if (c != null) {
                android.content.SharedPreferences sp =
                        c.getSharedPreferences("klpoll", 0);
                android.content.SharedPreferences.Editor ed =
                        sp.edit();
                for (String k : sp.getAll().keySet())
                    if (k.startsWith("notifiedCode_")
                            || k.startsWith("notifyGuideCode_"))
                        ed.remove(k);
                ed.apply();
            }
            notifiedCode = 0;
        } catch (Throwable ignored) {}
    }
    public static boolean suppress(int code) {
        if (code == 0) return false;
        synchronized (DISMISS_LOCK) { return code == dismissedCode; }
    }
    public static boolean blocked() {
        if (lyricsOpen) return true;
        java.lang.ref.WeakReference<Object> ref = searchStateRef;
        Object s = ref == null ? null : ref.get();
        if (s == null && ref != null) searchStateRef = null; // collected
        if (s != null) {
            try {
                Method m = expandedMethod;
                if (m == null || expandedClass != s.getClass()) {
                    m = s.getClass().getMethod("getExpanded");
                    expandedMethod = m;
                    expandedClass = s.getClass();
                }
                return Boolean.TRUE.equals(m.invoke(s));
            } catch (Throwable ignored) {
                // Unusable state object: drop it so we neither throw
                // every poll nor stay suppressed on a stale object.
                java.lang.ref.WeakReference<Object> r2 = searchStateRef;
                if (r2 != null && r2.get() == s) searchStateRef = null;
                expandedMethod = null;
                expandedClass = null;
            }
        }
        return false;
    }

    // Cached AppForeground lookup; resolved=false until first success.
    private static volatile Object fgInstance = null;
    private static volatile Method fgGetActive = null;
    private static volatile Method fgGetValue = null;
    private static volatile boolean fgBroken = false;
    private static boolean foreground() {
        if (fgBroken) return true; // fail open, see class doc
        try {
            Object inst = fgInstance;
            if (inst == null) {
                Class<?> c = Class.forName("com.klmusic.app.data.AppForeground");
                inst = c.getField("INSTANCE").get(null);
                fgGetActive = c.getMethod("getActive");
                fgInstance = inst;
            }
            Object flow = fgGetActive.invoke(inst);
            Method gv = fgGetValue;
            if (gv == null || gv.getDeclaringClass() != flow.getClass()) {
                gv = flow.getClass().getMethod("getValue");
                fgGetValue = gv;
            }
            return Boolean.TRUE.equals(gv.invoke(flow));
        } catch (Throwable ignored) {
            fgBroken = true;
            return true;
        }
    }

    private static void ensureUpdateChannel(Context ctx) {
        try {
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(
                    UPDATE_CHANNEL, "软件更新",
                    NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("发现新版本时提醒你更新");
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {}
    }

    private static boolean notifyPermissionGranted(Context ctx) {
        if (android.os.Build.VERSION.SDK_INT < 33) return true;
        try {
            return ctx.checkSelfPermission(
                    "android.permission.POST_NOTIFICATIONS")
                    == android.content.pm.PackageManager
                            .PERMISSION_GRANTED;
        } catch (Throwable ignored) { return false; }
    }

    /** Ask once ever (flag shared with the chat-page ask in
     *  klchat.requestNotifyPermission), on the main screen,
     *  so a background update can actually notify. Denial
     *  is remembered; guidance happens at update time. */
    private static void maybeRequestNotifyPermission(Activity a) {
        try {
            ensureUpdateChannel(a);
            if (android.os.Build.VERSION.SDK_INT < 33) return;
            if (notifyPermissionGranted(a)) return;
            android.content.SharedPreferences sp = a
                    .getSharedPreferences("klchat_notify", 0);
            if (sp.getBoolean("perm_asked", false)) return;
            sp.edit().putBoolean("perm_asked", true).apply();
            a.requestPermissions(new String[]{
                    "android.permission.POST_NOTIFICATIONS"}, 4702);
        } catch (Throwable ignored) {}
    }

    private static Activity resumedActivity() {
        java.lang.ref.WeakReference<Activity> r = resumedRef;
        return r == null ? null : r.get();
    }

    /** Notification tap: clear any dismissal for the pending
     *  version and kick, so the update prompt shows (gated
     *  pages still defer it until left, as before). */
    private static void handleOpenIntent(Activity a) {
        try {
            Intent i = a.getIntent();
            if (i == null || i.getIntExtra("klupd_open", 0) != 1)
                return;
            i.removeExtra("klupd_open");
            manual();
            kick();
        } catch (Throwable ignored) {}
    }

    private static void guideNotifyPermission(final int code) {
        try {
            final Context app = appCtx;
            if (app == null || resumedActivity() == null) return;
            android.content.SharedPreferences sp = app
                    .getSharedPreferences("klpoll", 0);
            if (sp.getInt("notifyGuideCode_" + klupdcheck.lastChannel(), 0) == code) return;
            sp.edit().putInt("notifyGuideCode_" + klupdcheck.lastChannel(), code).apply();
            MAIN.post(new Runnable() {
                public void run() {
                    try {
                        Toast.makeText(app,
                                "发现新版本。未开启通知权限，"
                                + "开启后收到更新会提醒你："
                                + "系统设置→应用→KL音乐→通知",
                                Toast.LENGTH_LONG).show();
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    /** Post the update system notification once per version.
     *  Called from the supervisor cycle whenever update info
     *  is present and not dismissed. */
    private static void maybeNotifyUpdate(Context app,
            UpdateInfo info) {
        try {
            int code = info.getVersionCode();
            if (code == 0) return;
            if (app.getSharedPreferences("klpoll", 0).getInt(
                    "notifiedCode_" + klupdcheck.lastChannel(), 0) == code)
                return;
            ensureUpdateChannel(app);
            NotificationManager nm = (NotificationManager)
                    app.getSystemService(
                            Context.NOTIFICATION_SERVICE);
            boolean ready = nm != null
                    && nm.areNotificationsEnabled()
                    && notifyPermissionGranted(app);
            if (ready) {
                NotificationChannel ch =
                        nm.getNotificationChannel(UPDATE_CHANNEL);
                if (ch != null && ch.getImportance()
                        == NotificationManager.IMPORTANCE_NONE)
                    ready = false;
            }
            if (!ready) {
                // Not recorded as notified: once permission
                // exists a later cycle posts it. Foreground
                // gets a once-per-version guide toast.
                guideNotifyPermission(code);
                return;
            }
            String version = info.getVersionName();
            if (version == null) version = "";
            Intent launch = app.getPackageManager()
                    .getLaunchIntentForPackage(app.getPackageName());
            if (launch == null) return;
            launch.putExtra("klupd_open", 1);
            launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(
                    app, code, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            int icon = app.getResources().getIdentifier(
                    "ic_launcher", "mipmap", app.getPackageName());
            if (icon == 0) icon = 17301633;
            String notes = info.getNotes();
            String body = "点击查看更新并下载";
            if (notes != null && notes.trim().length() > 0) {
                String n = notes.trim().replace('\n', ' ');
                if (n.length() > 160)
                    n = n.substring(0, 160) + "…";
                body = n;
            }
            Notification n = new Notification.Builder(
                    app, UPDATE_CHANNEL)
                    .setSmallIcon(icon)
                    .setContentTitle("KL音乐有新版本 " + version)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle()
                            .bigText(body))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(false)
                    .setCategory(Notification.CATEGORY_STATUS)
                    .build();
            // 3.0.61: fresh id per versionCode. Reusing
            // UPDATE_NOTIFY_ID made each new version a
            // silent update of the previous shade entry
            // (no heads-up/sound) -- "no update
            // notification" even though it posted.
            nm.notify(updateNotifyId(code), n);
            notifiedCode = code;
            app.getSharedPreferences("klpoll", 0).edit()
                    .putInt("notifiedCode_" + klupdcheck.lastChannel(), code).apply();
        } catch (Throwable ignored) {}
    }

    private static int updateNotifyId(int code) {
        return 480000 + (code % 100000);
    }
    public static void clearForChannelSwitch() {
        cancelUpdateNotification();
    }
    private static void cancelUpdateNotification() {
        try {
            Context app = appCtx;
            if (app == null) return;
            NotificationManager nm = (NotificationManager)
                    app.getSystemService(
                            Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(UPDATE_NOTIFY_ID);
                if (notifiedCode != 0)
                    nm.cancel(updateNotifyId(notifiedCode));
            }
        } catch (Throwable ignored) {}
    }

    public static void start(final Context ctx) {
        if (ctx == null || !started.compareAndSet(false, true)) return;
        final Context app = ctx.getApplicationContext();
        appCtx = app;
        synchronized (DISMISS_LOCK) {
            try {
                dismissedCode = app.getSharedPreferences("klpoll", 0)
                        .getInt("dismissedCode", 0);
                notifiedCode = app.getSharedPreferences("klpoll", 0)
                        .getInt("notifiedCode", 0);
            } catch (Throwable ignored) {}
        ensureUpdateChannel(app);
        }
        // 3.0.3 item 33: foreground-return prompt via lifecycle
        // callback (instant), so the supervisor can sleep 30s
        // in background instead of waking every 1s forever.
        // Background silent check + events long connection are
        // unchanged (2.9.125 user rule).
        try {
            if (app instanceof android.app.Application) {
                ((android.app.Application) app)
                    .registerActivityLifecycleCallbacks(
                    new android.app.Application
                            .ActivityLifecycleCallbacks() {
                        public void onActivityResumed(
                                android.app.Activity a) {
                            resumedRef = new java.lang.ref
                                    .WeakReference<Activity>(a);
                            handleOpenIntent(a);
                            if (a.getClass().getName().endsWith(
                                    "MainActivity"))
                                maybeRequestNotifyPermission(a);
                            checkWanted = true;
                            lastActionMs = 0L;
                            bumpTick();
                            Thread t = pollThread;
                            if (t != null) t.interrupt();
                        }
                        public void onActivityCreated(
                                android.app.Activity a,
                                android.os.Bundle b) {}
                        public void onActivityStarted(
                                android.app.Activity a) {}
                        public void onActivityPaused(
                                android.app.Activity a) {
                            if (resumedActivity() == a)
                                resumedRef = null;
                        }
                        public void onActivityStopped(
                                android.app.Activity a) {}
                        public void onActivitySaveInstanceState(
                                android.app.Activity a,
                                android.os.Bundle b) {}
                        public void onActivityDestroyed(
                                android.app.Activity a) {}
                    });
            }
        } catch (Throwable ignored) {}
        lastActionMs = 0L; // first supervisor pass checks at once
        checkWanted = true;
        lastBlocked = blocked();
        Thread t = new Thread(new Runnable() {
            public void run() {
                boolean wasFg = true;
                while (true) {
                    boolean fg = foreground();
                    // 3.0.51: for ~15s after a check runs,
                    // cycle every 1s even in background so a
                    // just-fetched update notifies promptly
                    // instead of after the 30s sleep.
                    long sleepMs = fg ? 500L
                            : (System.currentTimeMillis()
                                    < followUpUntilMs
                                    ? 1000L : 30000L);
                    try { Thread.sleep(sleepMs); }
                    catch (InterruptedException e) { /* kick: check now */ }
                    fg = foreground();
                    if (fg && !wasFg) {
                        // Back to foreground: prompt at once with
                        // whatever the background check fetched,
                        // and re-check in case background was
                        // frozen/killed by the system.
                        checkWanted = true;
                        lastActionMs = 0L;
                        bumpTick();
                    }
                    wasFg = fg;
                    try {
                        boolean b = blocked();
                        Object info = dg2.d.getValue();
                        int justDismissed = 0;
                        synchronized (DISMISS_LOCK) {
                            if (info instanceof UpdateInfo) {
                                int code = ((UpdateInfo) info).getVersionCode();
                                if (code != shownCode) {
                                    shownCode = code;
                                    shownDisplayable = false;
                                }
                                if (!b && fg) shownDisplayable = true;
                            } else if (shownCode != 0) {
                                long now = System.currentTimeMillis();
                                if (shownDisplayable
                                        && now > manualGraceUntilMs) {
                                    dismissedCode = shownCode;
                                    justDismissed = shownCode;
                                    // 3.0.3 item 33: persist --
                                    // process restart must not
                                    // resurrect a cancelled prompt.
                                    persistDismissed();
                                }
                                shownCode = 0;
                                shownDisplayable = false;
                            }
                        }
                        // 3.0.10 pre-download: start as soon as a
                        // new version is known -- foreground or
                        // background, gated page or not, any
                        // network -- so it is at least running
                        // when the prompt pops. A dismissed
                        // version stops and is not restarted
                        // until manual check / newer version.
                        try {
                            if (justDismissed != 0) {
                                klpre.onDismissed(justDismissed);
                                // Cancelled version: withdraw
                                // its shade entry too.
                                cancelUpdateNotification();
                            }
                            if (info instanceof UpdateInfo
                                    && !suppress(((UpdateInfo) info)
                                            .getVersionCode())) {
                                klpre.maybeStart(app, info);
                                maybeNotifyUpdate(app,
                                        (UpdateInfo) info);
                            }
                        } catch (Throwable ignored) {}
                        if (b != lastBlocked) {
                            // Transition the setters missed (e.g. search
                            // state mutated without recomposition).
                            lastBlocked = b;
                            if (!b && foreground()) kick();
                            else bumpTick();
                            continue;
                        }
                        long now = System.currentTimeMillis();
                        // 3.0.61 auto-push hardening: the silent
                        // check now runs every 60s regardless of
                        // the events connection (was 10 min while
                        // events were up -- a silently dead long
                        // connection meant up to 10 min, and with
                        // the foreground gated-page deferral
                        // below, indefinitely, with no check, no
                        // notification and no pre-download), and
                        // it also runs while a gated page
                        // (lyrics/search) is foreground: only the
                        // dialog is gated, discovery/notification/
                        // pre-download must not wait for the user
                        // to leave the page.
                        long interval = 60000L;
                        if (checkWanted
                                || now - lastActionMs >= interval) {
                            checkWanted = false;
                            lastActionMs = now;
                            followUpUntilMs = now + 30000L;
                            bumpTick();
                            dg2.a(app, true);
                        }
                        // Watchdog: dg2's in-progress guard (f)
                        // is only cleared when its coroutine
                        // finishes; a hung fetch would block
                        // every later check forever. If a check
                        // has been in flight >90s, clear the
                        // guard so the next cycle can retry.
                        if (now - lastActionMs > 90000L) {
                            try {
                                java.lang.reflect.Field ff =
                                        Class.forName("dg2")
                                                .getField("f");
                                if (ff.getBoolean(null)) {
                                    ff.setBoolean(null, false);
                                    checkWanted = true;
                                }
                            } catch (Throwable ignored) {}
                        }
                    } catch (Throwable ignored) {}
                }
            }
        }, "klpoll");
        t.setDaemon(true);
        pollThread = t;
        t.start();
        Thread ev = new Thread(new Runnable() {
            public void run() { eventsLoop(); }
        }, "klevents");
        ev.setDaemon(true);
        ev.start();
    }

    /** Long connection: park on /api/events, server wakes us on
     *  publish/notice. 2.9.125: stays parked in background too,
     *  so a publish while backgrounded triggers the silent
     *  check there and the prompt is ready on return. */
    private static void eventsLoop() {
        long seq = 0L;
        long backoffMs = 5000L;
        while (true) {
            try {
                URL url = new URL("https://klmusic.go.altare.global"
                        + "/api/events?since=" + seq);
                HttpURLConnection c =
                        (HttpURLConnection) url.openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(60000); // server parks ~45s
                c.setRequestProperty("X-App-Key", AuthKt.APP_KEY);
                c.setRequestProperty("Accept", "application/json");
                int code = c.getResponseCode();
                if (code != 200) throw new java.io.IOException(
                        "events http " + code);
                BufferedReader r = new BufferedReader(
                        new InputStreamReader(c.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[512];
                int n;
                while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
                r.close();
                c.disconnect();
                String body = sb.toString();
                long newSeq = parseSeq(body);
                // 3.0.3 item 33: seq going backwards = server
                // reset/restart; adopt the new seq and check
                // once, else since=<old huge seq> parks forever
                // and publishes are missed.
                if (newSeq > 0L && seq > 0L && newSeq < seq) {
                    seq = newSeq;
                    requestCheck();
                } else if (newSeq > 0L) {
                    seq = newSeq;
                }
                eventsOk = true;
                backoffMs = 5000L;
                if (body.indexOf("\"changed\": true") >= 0
                        || body.indexOf("\"changed\":true") >= 0) {
                    requestCheck();
                }
                // changed=false: server parked the full ~45s,
                // loop and re-park immediately.
            } catch (Throwable ignored) {
                eventsOk = false;
                // jittered backoff: fleets of clients must not
                // reconnect in lockstep after a server restart
                long jittered = (long) (backoffMs
                        * (0.75 + Math.random() * 0.5));
                try { Thread.sleep(jittered); }
                catch (InterruptedException e) {}
                if (backoffMs < 60000L) backoffMs *= 2L;
            }
        }
    }

    private static long parseSeq(String body) {
        int i = body.indexOf("\"seq\"");
        if (i < 0) return 0L;
        i = body.indexOf(':', i);
        if (i < 0) return 0L;
        long v = 0L;
        boolean any = false;
        for (int j = i + 1; j < body.length(); j++) {
            char ch = body.charAt(j);
            if (ch >= '0' && ch <= '9') { v = v * 10L + (ch - '0'); any = true; }
            else if (any) break;
        }
        return any ? v : 0L;
    }
}
