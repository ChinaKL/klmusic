import android.content.Context;
import com.klmusic.app.data.AuthStore;
import com.klmusic.app.data.UpdateInfo;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;

/** 3.0.10 update pre-download (user request).
 *
 * As soon as the update check surfaces a new version (long
 * connection / supervisor in klpoll, foreground or background,
 * any network -- no WiFi gate), the package starts downloading
 * in the background through the exact same engine and session
 * as a user-started update (kldownload.download2: delta first,
 * segmented multi-thread, breakpoint resume, MD5 gate;
 * klupd session: low-importance progress notification with
 * cancel, wake lock, foreground service when startable).
 * By the time the update prompt pops, the download is at
 * least started, usually finished and hash-verified on disk.
 *
 * Clicking update still shows the download UI: userBegin()
 * holds progress at the 启动加速引擎中 warm label for 2s
 * (dialog via the wrapped progress callback, notification via
 * klupd.holdProgress), then forwards the real-time
 * pre-download progress; the host download call then either
 * fast-paths the verified file or resumes the breakpoint --
 * never re-downloads finished bytes (kldownload single-flight
 * lock + resume identity rules).
 *
 * Failure/cancel semantics: a failed pre-download is silent
 * (no prompt change), retried at most 3 attempts with
 * backoff, then cooled down 5 minutes; clicking update runs
 * the normal download. Cancelling the pre-download
 * notification or dismissing the prompt stops it and does
 * not restart it for that version until a manual check
 * (klpoll.manual -> manualReset) or a newer version. A newer
 * version supersedes: the old pre-download is cancelled
 * (unless the user already attached to it by clicking
 * update) and the new one starts; kldownload cleanup removes
 * the superseded package files. MD5 mismatch deletes the
 * package inside kldownload as before.
 *
 * Session ownership: pre-download and an attached user
 * download share one klupd session. Whichever side finishes
 * last tears it down (decisions serialized on LOCK), so a
 * pre-download finishing/failing under an attached user
 * download never kills its notification/wake lock, and vice
 * versa. */
public final class klpre {
    private klpre() {}

    private static final Object LOCK = new Object();
    private static final long FAIL_COOLDOWN_MS = 5L * 60L * 1000L;
    private static final long WARM_MS = 2000L;

    private static int preCode = 0;
    private static volatile float preProgress = 0f;
    private static volatile boolean preRunning = false;
    private static volatile boolean preDone = false;
    private static int failedCode = 0;
    private static long failedAtMs = 0L;
    private static int stoppedCode = 0;
    private static UpdateInfo pending = null;
    private static Context pendingCtx = null;

    private static volatile boolean userAttached = false;
    private static int userCode = 0;
    private static int userGen = 0;
    private static volatile long userBeginMs = 0L;
    private static Object userCb = null;
    private static Method userCbMethod = null;
    private static float lastSent = -1f;

    /** Progress callback handed to kldownload for the
     *  pre-download; kldownload invokes invoke(Object) by
     *  reflection. */
    public static final class PreCb {
        public Object invoke(Object f) {
            if (f instanceof Number)
                preProgress = ((Number) f).floatValue();
            return null;
        }
    }

    /** Wraps the host dialog progress callback: holds reports
     *  during the 2s warm window after the user clicks update,
     *  then forwards monotonically (shared with the forwarder
     *  thread so the two sources never regress the bar). */
    public static final class Wrap {
        private final Object cb;
        private final int gen;
        Wrap(Object cb, int gen) { this.cb = cb; this.gen = gen; }
        public Object invoke(Object f) {
            if (f instanceof Number)
                sendProgress(gen, ((Number) f).floatValue());
            return null;
        }
    }

    public static Object wrapProgress(Object cb) {
        synchronized (LOCK) { return new Wrap(cb, userGen); }
    }

    private static void sendProgress(int gen, float f) {
        Object cb;
        Method m;
        synchronized (LOCK) {
            if (gen != userGen || !userAttached) return;
            if (System.currentTimeMillis() - userBeginMs < WARM_MS)
                return; // warm window: dialog keeps 启动加速引擎中
            if (f <= lastSent) return;
            lastSent = f;
            cb = userCb;
            m = userCbMethod;
            if (cb == null) return;
            if (m == null) {
                try {
                    m = cb.getClass().getMethod("invoke", Object.class);
                    userCbMethod = m;
                } catch (Throwable t) { return; }
            }
        }
        try { m.invoke(cb, Float.valueOf(f)); } catch (Throwable t) {}
    }

    /** Called by klpoll every supervisor cycle while update
     *  info is present; cheap no-op unless a new version
     *  should start pre-downloading. */
    public static void maybeStart(Context ctx, Object infoObj) {
        try {
            if (ctx == null || !(infoObj instanceof UpdateInfo)) return;
            UpdateInfo info = (UpdateInfo) infoObj;
            int code = info.getVersionCode();
            if (code <= AuthStore.versionCodeForCheck()) return;
            Context app = ctx.getApplicationContext();
            synchronized (LOCK) {
                if (code == stoppedCode) return;
                if (preRunning) {
                    if (code != preCode) {
                        pending = info;
                        pendingCtx = app;
                        // Supersede now unless the user already
                        // clicked update on the old version.
                        if (!userAttached)
                            com.klmusic.app.klupd.cancel();
                    }
                    return;
                }
                if (preDone && code == preCode) return;
                if (code == failedCode
                        && System.currentTimeMillis() - failedAtMs
                                < FAIL_COOLDOWN_MS) return;
                if (com.klmusic.app.klupd.isActive()) return;
            }
            if (com.klmusic.app.klupd.downloaded(app, info)) {
                synchronized (LOCK) {
                    preCode = code;
                    preDone = true;
                    preProgress = 1f;
                }
                return;
            }
            synchronized (LOCK) {
                if (preRunning || code == stoppedCode
                        || com.klmusic.app.klupd.isActive()) return;
                preRunning = true;
                preDone = false;
                preCode = code;
                preProgress = 0f;
                if (pending != null
                        && pending.getVersionCode() == code) {
                    pending = null;
                    pendingCtx = null;
                }
            }
            Thread t = new Thread(new Runnable() {
                public void run() { worker(app, info); }
            }, "klpre-download");
            t.setDaemon(true);
            t.start();
        } catch (Throwable ignored) {}
    }

    private static void worker(Context app, UpdateInfo info) {
        int code = info.getVersionCode();
        int session = com.klmusic.app.klupd.beginSession(
                app, info.getVersionName());
        if (session == 0) {
            // A user session already owns downloading.
            synchronized (LOCK) { preRunning = false; }
            return;
        }
        boolean ok = false;
        try {
            File dir = new File(app.getCacheDir(), "updates");
            String installed = null;
            try {
                installed = app.getApplicationInfo().sourceDir;
            } catch (Throwable ignored) {}
            for (int attempt = 0; attempt < 3 && !ok; attempt++) {
                try {
                    kldownload.download2(info.getUrl(), dir.getPath(),
                            "KLMusic-" + info.getVersionName() + ".apk",
                            info.getSize(), info.getMd5(), new PreCb(),
                            AuthStore.versionCodeForCheck(), installed);
                    ok = true;
                } catch (IOException e) {
                    if (com.klmusic.app.klupd.isCancelled()
                            || attempt == 2) break;
                    try {
                        com.klmusic.app.klupd.sleepCancellable(
                                attempt == 0 ? 5000L : 15000L);
                    } catch (Throwable t) { break; }
                } catch (Throwable t) {
                    // 校验失败 / HTTP 4xx / 已取消: silent, the
                    // normal click-to-update path retries fresh.
                    break;
                }
            }
        } finally {
            boolean cancelled = com.klmusic.app.klupd.isCancelled();
            UpdateInfo next = null;
            Context nextCtx = null;
            synchronized (LOCK) {
                preRunning = false;
                if (ok) {
                    preDone = true;
                    preProgress = 1f;
                    if (failedCode == code) failedCode = 0;
                } else if (cancelled) {
                    // User cancel / supersede / prompt dismissed:
                    // do not restart this version on our own.
                    if (pending == null
                            || pending.getVersionCode() == code)
                        stoppedCode = code;
                } else {
                    failedCode = code;
                    failedAtMs = System.currentTimeMillis();
                }
                if (!userAttached) {
                    com.klmusic.app.klupd.finishSession(session);
                    if (pending != null
                            && pending.getVersionCode() != code) {
                        next = pending;
                        nextCtx = pendingCtx;
                    }
                    pending = null;
                    pendingCtx = null;
                }
            }
            if (next != null) maybeStart(nextCtx, next);
        }
    }

    /** Prompt dismissed for this version: stop pre-downloading
     *  it (breakpoint retained) unless the user already
     *  clicked update. */
    public static void onDismissed(int code) {
        synchronized (LOCK) {
            if (code == 0) return;
            if (preRunning && preCode == code && !userAttached) {
                stoppedCode = code;
                com.klmusic.app.klupd.cancel();
            } else if (!preDone || preCode != code) {
                stoppedCode = code;
            }
        }
    }

    /** Manual check / channel switch: allow pre-download again
     *  for a previously cancelled/dismissed/failed version. */
    public static void manualReset() {
        synchronized (LOCK) {
            stoppedCode = 0;
            failedCode = 0;
            failedAtMs = 0L;
        }
    }

    /** User clicked update. Attaches to the shared session
     *  (starting or reviving it if needed), holds the warm
     *  label 2s, then forwards real-time progress. Returns a
     *  generation so a stale finish cannot tear down a newer
     *  click's session. */
    public static int userBegin(Context ctx, Object infoObj,
                                Object onProgress) {
        int gen;
        int code = 0;
        String version = "";
        try {
            if (infoObj instanceof UpdateInfo) {
                code = ((UpdateInfo) infoObj).getVersionCode();
                version = ((UpdateInfo) infoObj).getVersionName();
            }
        } catch (Throwable ignored) {}
        synchronized (LOCK) {
            userAttached = true;
            userCode = code;
            gen = ++userGen;
            userBeginMs = System.currentTimeMillis();
            userCb = onProgress;
            userCbMethod = null;
            lastSent = -1f;
            if (pending != null && pending.getVersionCode() == code) {
                pending = null;
                pendingCtx = null;
            }
            if (stoppedCode == code) stoppedCode = 0;
        }
        try {
            // Revive a just-cancelled pre-download session the
            // user explicitly asked to continue, else begin.
            if (!com.klmusic.app.klupd.resumeIfCancelled(ctx, version))
                com.klmusic.app.klupd.begin(ctx, version);
            com.klmusic.app.klupd.holdProgress(WARM_MS);
            com.klmusic.app.klupd.ensureService(ctx);
        } catch (Throwable ignored) {}
        final int g = gen;
        final int c = code;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    long wait = userBeginMs + WARM_MS
                            - System.currentTimeMillis();
                    if (wait > 0) Thread.sleep(wait);
                    while (true) {
                        synchronized (LOCK) {
                            if (g != userGen || !userAttached) return;
                            if (preCode != c
                                    || (!preRunning && !preDone))
                                return; // normal download reports
                        }
                        sendProgress(g, preProgress);
                        synchronized (LOCK) {
                            if (preDone && preCode == c) return;
                        }
                        Thread.sleep(200L);
                    }
                } catch (Throwable ignored) {}
            }
        }, "klpre-forward");
        t.setDaemon(true);
        t.start();
        return gen;
    }

    public static void userFinish(int gen) {
        synchronized (LOCK) {
            if (gen != userGen) return;
            userAttached = false;
            userCb = null;
            userCbMethod = null;
            // Last side out tears the session down; a still
            // running pre-download keeps it (unless cancelled,
            // where teardown already happened in cancel()).
            if (!preRunning
                    || com.klmusic.app.klupd.isCancelled())
                com.klmusic.app.klupd.finish();
        }
    }
}
