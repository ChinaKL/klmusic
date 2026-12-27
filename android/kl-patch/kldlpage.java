// NOTE: no package decl -- compiled in root package,
// injected at smali root like klanim/klplaylistpage.
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.View;
import android.widget.Toast;
import com.klmusic.app.data.DownloadRecord;
import com.klmusic.app.data.DownloadStatus;
import com.klmusic.app.data.Song;
import java.io.File;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Downloads page re-layout + predictive-back switch
 *  (job51 task129, 3.0.123; rework fixes 3.0.126
 *  on the 3.0.125 baseline: select-all moved to the
 *  header card first-row right end, one-shot expand/
 *  collapse animation for the selection UI, manifest
 *  predictive-back opt-in + explicit SDK guards,
 *  tappable Checkbox, usage/favourite caching).
 *
 *  Host seams (patch_3123.py):
 *   - f30 case 0 (downloads list header): header(list,
 *     composer) replaces the plain group-title text.
 *     Shows download-directory usage as a pill button
 *     (tap = toast with exact bytes), the delete pill
 *     button immediately to its right, and in selection
 *     mode a select-all pill at the right end of the
 *     same first row (header top-right corner).
 *   - p30 downloads branch: item(...) replaces the old
 *     per-song Group card (n30) with the playlist-detail
 *     song row l32.d(song, null, index+1, isFav, false,
 *     onClick, onFav, onMenu, null, composer,
 *     Song.$stable, 554) -- byte-identical call to the
 *     playlist-detail branch of the same p30 class, so
 *     the playlist page itself is untouched. Download
 *     status/quality ride in Song.album so the subtitle
 *     reads "artist - quality - status" in the playlist
 *     layout. In selection mode a COUI Checkbox (the
 *     demo component com.itos.coui.checkbox.CheckboxKt,
 *     ItosEO/COUI-Kit MPL-2.0, same library the demo
 *     com.itos.coui.demo 17.0.0 ships) precedes the row
 *     and every row tap toggles selection.
 *   - nx footer: Footer lambda replaces the clear-all
 *     footer while selecting (cancel / delete-selected);
 *     otherwise it delegates to the original le footer.
 *   - vw1 settings list: Settings lambda adds a
 *     "通用" group with the 预返回手势 switch after the
 *     外观 group.
 *   - MainActivity.onCreate: applyPredictive(this).
 *
 *  Usage accounting reuses the existing download
 *  directory definition (e30.c: getExternalFilesDir(
 *  DIRECTORY_MUSIC)/KLMusic, fallback filesDir/KLMusic)
 *  and StatFs total bytes of that volume:
 *  percent = used / total. Total <= 0 or unavailable
 *  shows 占比暂不可用, never NaN/negative/>100%.
 *
 *  Deletion reuses LibraryRepo.removeDownload(rid,
 *  true) (record + file, same as the host single-delete
 *  and clear-all paths); running/queued records are
 *  cancelled through the host cancel callback first.
 *  Empty selection never deletes (toast only), and a
 *  COUI confirm dialog (cw.c, same as host clear-all)
 *  gates the actual deletion.
 *
 *  Predictive back: switch persisted in SharedPreferences
 *  "klui"/predictive_back, default off. The manifest
 *  opts in with android:enableOnBackInvokedCallback=
 *  "true" (patch_3126.py) so API 34+ actually delivers
 *  progress events; without it the switch could only
 *  save, never preview. Off (API 33+): only a plain
 *  no-preview forwarding callback is registered, which
 *  suppresses the system predictive peek the opt-in
 *  would otherwise add and forwards the committed back
 *  to the dispatcher exactly as before, so navigation
 *  behaviour stays as it was. On (API 34+):
 *  registers an OnBackAnimationCallback that previews
 *  the gesture (decor scale/translate following
 *  BackEvent progress/edge, reset on cancel) and
 *  forwards the committed back to the activity
 *  OnBackPressedDispatcher, so Compose BackHandlers
 *  still decide. API 33: plain OnBackInvokedCallback
 *  forwarding (no progress preview). Below 33 the
 *  switch is stored but has no platform effect.
 *  No privileged interface is touched. */
public final class kldlpage {
    private kldlpage() {}

    // ---------- selection state ----------
    private static boolean selecting = false;
    private static boolean confirmDelete = false;
    private static final Set<String> selected =
            new LinkedHashSet<String>();
    private static final td1 tick = new td1(0L);
    private static long tickVal = 0L;

    // Synchronized: usage() refresh bumps from its
    // background thread while clicks bump on main;
    // tickVal++ must not lose increments across them.
    static synchronized void bump() {
        tickVal++;
        tick.h(tickVal);
    }

    // ---- selection expand/collapse animation ----
    // One-shot reversible transition for every piece of
    // selection UI (header select-all pill + selection
    // row, footer, per-row Checkbox), following the
    // host route klplaylistpage/klplaylistanim use:
    // td1 frame snapshot + Choreographer clock +
    // Handler watchdog + gh.m graphicsLayer carrying
    // alpha/scale/translation/condensing blur (fg).
    // Curves and durations are the shared COUI motion
    // foundation klcouimotion (DUR_EXPAND_MS=420,
    // DUR_COLLAPSE_MS=340, enter/exit/fade ease,
    // reduced-motion honoured); reversing mid-flight
    // starts from the current progress, never snaps.
    // All offsets are dp/density based, so every
    // aspect ratio animates the same.
    public static final long EXPAND_MS = 420L;
    public static final long COLLAPSE_MS = 340L;
    private static float selProgress = 0f;
    private static float selAnimFrom = 0f;
    private static long selAnimStartMs = 0L;
    private static boolean selAnimOpening = false;
    private static boolean selClockRunning = false;
    private static Handler mainHandler = null;

    public static float clamp01(float x) {
        if (Float.isNaN(x)) return 0f;
        return x < 0f ? 0f : (x > 1f ? 1f : x);
    }
    /** Pure progress: from -> target (1 opening, 0
     *  closing) on the klcouimotion curve. */
    public static float selProgressAt(float from,
            boolean opening, long startMs, long nowMs) {
        if (startMs <= 0L) return opening ? 1f : 0f;
        long dur = opening ? EXPAND_MS : COLLAPSE_MS;
        float t = clamp01((nowMs - startMs) / (float) dur);
        float e = opening ? klcouimotion.enterEase(t)
                : klcouimotion.exitEase(t);
        float target = opening ? 1f : 0f;
        return clamp01(from + (target - from) * e);
    }
    public static float selAlpha(float p) {
        return klcouimotion.fadeEase(clamp01(p));
    }
    public static float selScale(float p) {
        return 0.96f + 0.04f
                * klcouimotion.enterEase(clamp01(p));
    }
    public static float selBlurDp(float p) {
        float u = 1f - klcouimotion.enterEase(clamp01(p));
        return 10f * u * u;
    }
    public static float selShiftDp(float p) {
        float u = 1f - klcouimotion.enterEase(clamp01(p));
        return -8f * u;
    }
    /** Gentler layer for the song rows themselves, so
     *  the list settles instead of blinking. */
    public static float selRowAlpha(float p) {
        return 0.35f + 0.65f * selAlpha(p);
    }
    public static float selRowScale(float p) {
        return 0.985f + 0.015f
                * klcouimotion.enterEase(clamp01(p));
    }
    public static float selRowBlurDp(float p) {
        float u = 1f - klcouimotion.enterEase(clamp01(p));
        return 4f * u * u;
    }
    static float currentSelProgress() {
        if (selAnimStartMs > 0L) {
            float p = selProgressAt(selAnimFrom,
                    selAnimOpening, selAnimStartMs,
                    SystemClock.uptimeMillis());
            selProgress = p;
            if (p == (selAnimOpening ? 1f : 0f))
                selAnimStartMs = 0L;
        }
        return selProgress;
    }
    /** Selection UI stays composed while collapsing. */
    static boolean selVisible() {
        return selecting || currentSelProgress() > 0.001f;
    }
    private static Handler mainHandler() {
        if (mainHandler == null) mainHandler =
                new Handler(Looper.getMainLooper());
        return mainHandler;
    }
    static void startSelAnim(boolean opening) {
        float nowP = currentSelProgress();
        selAnimFrom = nowP;
        selProgress = nowP;
        try {
            Context ctx = appContext();
            if (ctx != null
                    && klcouimotion.reducedMotion(ctx)) {
                selProgress = opening ? 1f : 0f;
                selAnimOpening = opening;
                selAnimStartMs = 0L;
                return;
            }
        } catch (Throwable ignored) {}
        selAnimOpening = opening;
        selAnimStartMs = SystemClock.uptimeMillis();
        ensureSelClock();
        try {
            final long dur = opening ? EXPAND_MS
                    : COLLAPSE_MS;
            mainHandler().postDelayed(new Runnable() {
                public void run() {
                    if (selAnimStartMs > 0L
                            && SystemClock.uptimeMillis()
                                    - selAnimStartMs
                                    > dur + 400L) {
                        selProgress = selAnimOpening
                                ? 1f : 0f;
                        selAnimStartMs = 0L;
                        bump();
                    }
                }
            }, dur + 400L);
        } catch (Throwable ignored) {}
    }
    private static void ensureSelClock() {
        if (selClockRunning) return;
        selClockRunning = true;
        try {
            Choreographer.getInstance()
                    .postFrameCallback(
                    new Choreographer.FrameCallback() {
                public void doFrame(long t) {
                    float p = currentSelProgress();
                    try { tick.h(t); }
                    catch (Throwable ignored) {}
                    boolean done = selAnimStartMs == 0L
                            || p == (selAnimOpening
                                    ? 1f : 0f);
                    if (!done) {
                        Choreographer.getInstance()
                                .postFrameCallback(this);
                    } else {
                        selClockRunning = false;
                        selAnimStartMs = 0L;
                        selProgress = selAnimOpening
                                ? 1f : 0f;
                        try { tick.h(t + 1L); }
                        catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable t) {
            selClockRunning = false;
            selProgress = selAnimOpening ? 1f : 0f;
            selAnimStartMs = 0L;
        }
    }
    public static boolean isSelecting() { return selecting; }
    public static int selectedCount() { return selected.size(); }

    static void enterSelection() {
        selecting = true;
        selected.clear();
        confirmDelete = false;
        startSelAnim(true);
        bump();
    }
    static void exitSelection() {
        selecting = false;
        selected.clear();
        confirmDelete = false;
        startSelAnim(false);
        bump();
    }
    static void toggle(String rid) {
        if (rid == null) return;
        if (!selected.remove(rid)) selected.add(rid);
        bump();
    }
    static void selectAll(List list) {
        selected.clear();
        if (list != null) {
            for (Object o : list) {
                try {
                    String rid = ((DownloadRecord) o).getRid();
                    if (rid != null) selected.add(rid);
                } catch (Throwable ignored) {}
            }
        }
        bump();
    }

    // ---------- usage accounting (pure helpers) ----------
    public static String fmtBytes(long b) {
        if (b < 0) b = 0;
        if (b < 1024) return b + " B";
        double v = b;
        String[] u = {"KB", "MB", "GB", "TB"};
        int i = -1;
        while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
        return String.format(Locale.US, "%.1f %s", v, u[i]);
    }
    /** Percent text; total<=0 -> unavailable, clamped. */
    public static String percentText(long used, long total) {
        if (total <= 0 || used < 0) return "占比暂不可用";
        double p = used * 100.0 / total;
        if (Double.isNaN(p) || Double.isInfinite(p))
            return "占比暂不可用";
        if (p < 0) p = 0;
        if (p > 100) p = 100;
        return String.format(Locale.US,
                p < 1 ? "%.2f%%" : "%.1f%%", p);
    }
    static File downloadDir(Context ctx) {
        File base = null;
        try {
            base = ctx.getExternalFilesDir(
                    Environment.DIRECTORY_MUSIC);
        } catch (Throwable ignored) {}
        if (base == null) base = ctx.getFilesDir();
        return new File(base, "KLMusic");
    }
    static long dirSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return Math.max(0, f.length());
        long sum = 0;
        File[] kids = null;
        try { kids = f.listFiles(); } catch (Throwable ignored) {}
        if (kids != null) {
            for (File k : kids) sum += dirSize(k);
        }
        return sum;
    }
    static long totalBytes(File dir) {
        try {
            File d = dir;
            while (d != null && !d.exists()) d = d.getParentFile();
            if (d == null) return 0;
            return new StatFs(d.getPath()).getTotalBytes();
        } catch (Throwable t) {
            return 0;
        }
    }

    // Volatile: written by the kldl-usage background
    // thread, read during composition on main.
    private static volatile long cacheAt = 0;
    private static volatile long cacheUsed = 0;
    private static volatile long cacheTotal = 0;
    private static volatile int cacheKey = -1;
    private static volatile boolean usageComputing =
            false;
    /** Usage cache keyed by list size only -- selection
     *  toggles/select-all bump the tick but must never
     *  rescan the directory on the main thread. Every
     *  refresh, including first paint and the first
     *  header after a deletion (invalidateUsage), runs
     *  on the kldl-usage background thread and bumps
     *  when done; the stale value (0/0 on first paint,
     *  shown as 占比暂不可用) is returned meanwhile, so
     *  composition never blocks on a directory scan. */
    static long[] usage(Context ctx, int listSize) {
        long now = System.currentTimeMillis();
        int key = listSize;
        if (ctx != null && (key != cacheKey
                || now - cacheAt > 1500)) {
            if (!usageComputing) {
                usageComputing = true;
                final Context app =
                        ctx.getApplicationContext();
                final int k = key;
                try {
                    new Thread(new Runnable() {
                        public void run() {
                            try {
                                File dir = downloadDir(app);
                                cacheUsed = dirSize(dir);
                                cacheTotal =
                                        totalBytes(dir);
                                cacheKey = k;
                                cacheAt = System
                                        .currentTimeMillis();
                            } catch (Throwable ignored) {
                            } finally {
                                usageComputing = false;
                                bump();
                            }
                        }
                    }, "kldl-usage").start();
                } catch (Throwable t) {
                    usageComputing = false;
                }
            }
        }
        return new long[]{cacheUsed, cacheTotal};
    }
    static void invalidateUsage() {
        cacheKey = -1;
        cacheAt = 0;
    }

    // ---------- context / repo via reflection ----------
    static Context appContext() {
        try {
            Class<?> as = Class.forName(
                    "com.klmusic.app.data.AuthStore");
            Field f = as.getDeclaredField("appContext");
            f.setAccessible(true);
            return (Context) f.get(null);
        } catch (Throwable t) {
            return null;
        }
    }
    private static Object repoCache = null;
    private static Method mIsFav = null;
    private static final java.util.Map<String, Boolean>
            favCache =
            new java.util.HashMap<String, Boolean>();
    private static long favCacheAt = 0;
    static Object repo(Context ctx) throws Exception {
        if (repoCache == null) {
            Class<?> lr = Class.forName(
                    "com.klmusic.app.data.LibraryRepo");
            Object comp = lr.getField("Companion")
                    .get(null);
            repoCache = comp.getClass()
                    .getMethod("get", Context.class)
                    .invoke(comp,
                            ctx.getApplicationContext());
        }
        return repoCache;
    }
    /** Favourite lookup cached for 2s so per-row
     *  recomposition during selection toggles does no
     *  reflection; external changes show within 2s. */
    static boolean isFav(Context ctx, String rid) {
        long now = System.currentTimeMillis();
        if (now - favCacheAt > 2000) {
            favCache.clear();
            favCacheAt = now;
        }
        Boolean hit = favCache.get(rid);
        if (hit != null) return hit.booleanValue();
        try {
            Object r = repo(ctx);
            if (mIsFav == null) mIsFav = r.getClass()
                    .getMethod("isFavorite", String.class);
            Object v = mIsFav.invoke(r, rid);
            boolean fav = Boolean.TRUE.equals(v);
            favCache.put(rid, Boolean.valueOf(fav));
            return fav;
        } catch (Throwable t) {
            return false;
        }
    }
    static void noteFavToggled(String rid) {
        Boolean hit = favCache.get(rid);
        if (hit != null) favCache.put(rid,
                Boolean.valueOf(!hit.booleanValue()));
    }
    static void toast(String s) {
        try {
            Context ctx = appContext();
            if (ctx != null) Toast.makeText(ctx, s,
                    Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }

    private static volatile boolean deleting = false;
    /** Batch delete off the main thread: cancelling
     *  in-flight downloads stays on the calling (main)
     *  thread via the host callback, exactly as before;
     *  the per-record removeDownload loop (StateFlow
     *  update + file delete + scheduleSave, verified in
     *  LibraryRepo.smali) runs sequentially on the
     *  kldl-delete background thread so selecting many
     *  songs cannot block a frame. Selection exits at
     *  once (collapse animation unchanged); the result
     *  toast and usage invalidation post back to main.
     *  A second batch while one is running is refused
     *  with a toast instead of racing it. */
    static void deleteSelected(List list, pe0 cancel) {
        Context ctx = appContext();
        if (ctx == null || selected.isEmpty()) {
            toast("请先选择要删除的歌曲");
            return;
        }
        if (deleting) {
            toast("正在删除，请稍候");
            return;
        }
        final List<String> rids =
                new ArrayList<String>(selected);
        // cancel in-flight downloads first, same host
        // callback the old row used, on the main thread
        if (list != null && cancel != null) {
            for (String rid : rids) {
                for (Object o : list) {
                    try {
                        DownloadRecord rec =
                                (DownloadRecord) o;
                        if (rid.equals(rec.getRid())
                                && (rec.getStatus()
                                    == DownloadStatus.RUNNING
                                    || rec.getStatus()
                                    == DownloadStatus.QUEUED)) {
                            cancel.invoke(rid);
                        }
                    } catch (Throwable ignored) {}
                }
            }
        }
        final Object r;
        final Method remove;
        try {
            r = repo(ctx);
            remove = r.getClass().getMethod(
                    "removeDownload", String.class,
                    boolean.class);
        } catch (Throwable t) {
            toast("删除失败，请重试");
            return;
        }
        deleting = true;
        exitSelection();
        try {
            new Thread(new Runnable() {
                public void run() {
                    int failed = 0;
                    for (String rid : rids) {
                        try {
                            remove.invoke(r, rid,
                                    Boolean.TRUE);
                        } catch (Throwable t) {
                            failed++;
                        }
                    }
                    final int f = failed;
                    deleting = false;
                    mainHandler().post(new Runnable() {
                        public void run() {
                            invalidateUsage();
                            if (f == 0) {
                                toast("已删除 "
                                        + rids.size()
                                        + " 首下载");
                            } else {
                                toast("已删除 "
                                        + (rids.size() - f)
                                        + " 首，"
                                        + f + " 首删除失败");
                            }
                            bump();
                        }
                    });
                }
            }, "kldl-delete").start();
        } catch (Throwable t) {
            deleting = false;
            toast("删除失败，请重试");
        }
    }

    // ---------- predictive back switch ----------
    private static final String PREFS = "klui";
    private static final String KEY_PRED = "predictive_back";
    private static WeakReference<Activity> activityRef = null;
    private static Object backCallback = null;

    public static boolean predictiveEnabled(Context ctx) {
        try {
            if (ctx == null) return false;
            return ctx.getSharedPreferences(PREFS, 0)
                    .getBoolean(KEY_PRED, false);
        } catch (Throwable t) {
            return false;
        }
    }
    public static void setPredictive(Context ctx, boolean on) {
        try {
            if (ctx != null) {
                SharedPreferences.Editor e = ctx
                        .getSharedPreferences(PREFS, 0).edit();
                e.putBoolean(KEY_PRED, on);
                e.apply();
            }
        } catch (Throwable ignored) {}
        Activity a = activityRef == null ? null
                : activityRef.get();
        if (a != null) applyPredictive(a);
        bump();
    }
    public static void applyPredictive(Activity a) {
        if (a == null) return;
        activityRef = new WeakReference<Activity>(a);
        // Explicit SDK guard: getOnBackInvokedDispatcher
        // and android.window.OnBackInvokedCallback are
        // API 33; below that the switch is stored only
        // and back behaves exactly as before. No
        // catch-as-guard.
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            Object dispatcher = a.getOnBackInvokedDispatcher();
            if (backCallback != null) {
                dispatcher.getClass().getMethod(
                        "unregisterOnBackInvokedCallback",
                        Class.forName(
                          "android.window.OnBackInvokedCallback"))
                        .invoke(dispatcher, backCallback);
                backCallback = null;
                resetDecor(a);
            }
            Object cb;
            if (!predictiveEnabled(a)) {
                // Manifest opt-in is static, so off
                // registers a plain no-preview forwarder:
                // no system predictive peek, committed
                // back forwarded to the dispatcher --
                // navigation exactly as before opt-in.
                cb = new PlainCallback(a);
            } else if (Build.VERSION.SDK_INT >= 34) {
                cb = new AnimCallback(a);
            } else {
                // API 33 on: forwarding only, the
                // platform delivers no progress events.
                cb = new PlainCallback(a);
            }
            dispatcher.getClass().getMethod(
                    "registerOnBackInvokedCallback", int.class,
                    Class.forName(
                      "android.window.OnBackInvokedCallback"))
                    .invoke(dispatcher, 0, cb);
            backCallback = cb;
        } catch (Throwable ignored) {}
    }
    static void forwardBack(Activity a) {
        resetDecor(a);
        try {
            Object d = a.getClass()
                    .getMethod("getOnBackPressedDispatcher")
                    .invoke(a);
            d.getClass().getMethod("onBackPressed")
                    .invoke(d);
        } catch (Throwable t) {
            try { a.finish(); } catch (Throwable ignored) {}
        }
    }
    static void resetDecor(Activity a) {
        try {
            View v = a.getWindow().getDecorView();
            v.setScaleX(1f);
            v.setScaleY(1f);
            v.setTranslationX(0f);
        } catch (Throwable ignored) {}
    }
    static void previewBack(Activity a, float progress,
            int edge) {
        try {
            float p = progress < 0 ? 0
                    : progress > 1 ? 1 : progress;
            View v = a.getWindow().getDecorView();
            float s = 1f - 0.05f * p;
            v.setScaleX(s);
            v.setScaleY(s);
            float dp = a.getResources()
                    .getDisplayMetrics().density;
            // edge 0 = left, 1 = right (BackEvent)
            v.setTranslationX((edge == 1 ? -1 : 1)
                    * 24f * dp * p);
        } catch (Throwable ignored) {}
    }
    /** API 34+ animation callback; only loaded there. */
    static final class AnimCallback
            implements android.window.OnBackAnimationCallback {
        private final WeakReference<Activity> ref;
        AnimCallback(Activity a) {
            ref = new WeakReference<Activity>(a);
        }
        public void onBackStarted(
                android.window.BackEvent e) {}
        public void onBackProgressed(
                android.window.BackEvent e) {
            if (Build.VERSION.SDK_INT < 34) return;
            Activity a = ref.get();
            if (a != null) previewBack(a,
                    e.getProgress(), e.getSwipeEdge());
        }
        public void onBackCancelled() {
            Activity a = ref.get();
            if (a != null) resetDecor(a);
        }
        public void onBackInvoked() {
            Activity a = ref.get();
            if (a != null) forwardBack(a);
        }
    }
    /** API 33 plain callback; only loaded there. */
    static final class PlainCallback
            implements android.window.OnBackInvokedCallback {
        private final WeakReference<Activity> ref;
        PlainCallback(Activity a) {
            ref = new WeakReference<Activity>(a);
        }
        public void onBackInvoked() {
            Activity a = ref.get();
            if (a != null) forwardBack(a);
        }
    }

    // ---------- compose helpers ----------
    interface Body { void compose(nq c); }

    private static Method mGroup, mItem, mDivider, mText;
    private static Method mGroupSettings, mItemSettings;
    // Settings-page groups use the settings-only COUI
    // variants (GroupSettings/ItemSettings: row 50dp,
    // card corner 20dp, file-manager replica job103
    // task454); download-page calls keep the shared
    // Group/Item exactly as 141 shipped.
    private static Method groupMethod(boolean settings)
            throws Exception {
        if (settings) {
            if (mGroupSettings == null)
                mGroupSettings = Class.forName(
                    "com.itos.coui.layout.CouiPageComponentsKt")
                    .getMethod("GroupSettings", y11.class,
                            String.class, String.class,
                            ue0.class,
                            Class.forName("com.itos.coui.layout"
                                    + ".CouiPageColors"),
                            ue0.class, nq.class, int.class,
                            int.class);
            return mGroupSettings;
        }
        if (mGroup == null) mGroup = Class.forName(
                "com.itos.coui.layout.CouiPageComponentsKt")
                .getMethod("Group", y11.class, String.class,
                        String.class, ue0.class,
                        Class.forName("com.itos.coui.layout"
                                + ".CouiPageColors"),
                        ue0.class, nq.class, int.class,
                        int.class);
        return mGroup;
    }
    private static Method itemMethod(boolean settings)
            throws Exception {
        if (settings) {
            if (mItemSettings == null)
                mItemSettings = Class.forName(
                    "com.itos.coui.layout.CouiPageComponentsKt")
                    .getMethod("ItemSettings-yBXNGS4",
                            y11.class, te0.class, float.class,
                            te0.class, te0.class, ee0.class,
                            boolean.class, boolean.class,
                            Class.forName("cc1"), te0.class,
                            nq.class, int.class, int.class);
            return mItemSettings;
        }
        if (mItem == null) mItem = Class.forName(
                "com.itos.coui.layout.CouiPageComponentsKt")
                .getMethod("Item-yBXNGS4", y11.class,
                        te0.class, float.class, te0.class,
                        te0.class, ee0.class, boolean.class,
                        boolean.class, Class.forName("cc1"),
                        te0.class, nq.class, int.class,
                        int.class);
        return mItem;
    }
    private static Method dividerMethod() throws Exception {
        if (mDivider == null) mDivider = Class.forName(
                "com.itos.coui.layout.CouiPageComponentsKt")
                .getMethod("Divider-Zi-j2fk", y11.class,
                        float.class, float.class, long.class,
                        nq.class, int.class, int.class);
        return mDivider;
    }
    private static Method textMethod() throws Exception {
        // Shipped signature (TextKt.smali):
        // Text-egLN_18(Ly11;String;CouiTextKind;J
        //   Lpe0;Lf52;IILnq;II)V. The old lookup used
        // ng2/o82 for params 5/6, so getMethod always
        // threw NoSuchMethodException: every text() on
        // the download header and the settings row
        // failed (139 rethrew it as the group crash;
        // 140 degraded to skipping the text, so both
        // pages still showed missing/error text).
        if (mText == null) mText = Class.forName(
                "com.itos.coui.text.TextKt")
                .getMethod("Text-egLN_18", y11.class,
                        String.class, Class.forName(
                        "com.itos.coui.text.CouiTextKind"),
                        long.class, pe0.class,
                        Class.forName("f52"), int.class,
                        int.class, nq.class, int.class,
                        int.class);
        return mText;
    }
    static void group(nq c, String title, String summary,
            ue0 content) {
        group(c, title, summary, content, cw.w(v11.e));
    }
    private static final java.util.Set<String>
            reflFailLogged =
            java.util.Collections.synchronizedSet(
                    new java.util.HashSet<String>());
    /** Log a reflective compose failure once per site
     *  (unwrapping InvocationTargetException to the
     *  real cause the 139 crash log truncated away)
     *  and degrade instead of crashing the whole page
     *  during composition. Per-site, so a download
     *  failure cannot mask a settings failure. */
    static void logReflFail(String where, Throwable t) {
        if (!reflFailLogged.add(where)) return;
        Throwable cause = t;
        if (t instanceof InvocationTargetException
                && ((InvocationTargetException) t)
                        .getTargetException() != null)
            cause = ((InvocationTargetException) t)
                    .getTargetException();
        try {
            Log.e("KLDL141", where
                    + " reflective compose failed,"
                    + " degraded: " + cause, cause);
        } catch (Throwable ignored) {}
    }
    static void group(nq c, String title, String summary,
            ue0 content, y11 mod) {
        group(c, title, summary, content, mod, false);
    }
    static void groupSettings(nq c, String title,
            String summary, ue0 content) {
        group(c, title, summary, content, cw.w(v11.e),
                true);
    }
    static void group(nq c, String title, String summary,
            ue0 content, y11 mod, boolean settings) {
        // Group's first insn is content.getClass(): a null
        // content is a guaranteed NPE inside the reflective
        // call, so never hand it one.
        if (content == null) return;
        if (mod == null) mod = cw.w(v11.e);
        Method m;
        try {
            m = groupMethod(settings);
        } catch (Throwable t) {
            // Lookup failed before Group emitted any group
            // or node, so composer state is untouched:
            // compose the content directly without the
            // card chrome. Our contents ignore the
            // ColumnScope receiver, and changed=6 makes
            // their V() check execute the body.
            logReflFail("group-lookup", t);
            try {
                content.b(null, c, Integer.valueOf(6));
            } catch (Throwable t2) {
                logReflFail("group-fallback-content", t2);
            }
            return;
        }
        try {
            if (title == null) {
                m.invoke(null, mod,
                        null, null, null, null, content, c,
                        196608, 30);
            } else {
                m.invoke(null, mod,
                        title, summary, null, null, content,
                        c, 197040, 24);
            }
        } catch (Throwable t) {
            // Target/content threw mid-composition (139:
            // header content in selection mode reached a
            // reflective leaf whose method name did not
            // exist). Rethrowing here is the guaranteed
            // crash; returning lets the caller close its
            // own restart group. Leaf helpers below catch
            // their own failures first, so Group normally
            // still closes its groups in order.
            logReflFail("group", t);
        }
    }
    static void item(nq c, te0 leading, float leadingSize,
            te0 summary, te0 trailing, ee0 onClick,
            te0 title) {
        item(c, yy1.b(v11.e, 1f), leading, leadingSize,
                summary, trailing, onClick, title);
    }
    static void itemSettings(nq c, te0 leading,
            float leadingSize, te0 summary, te0 trailing,
            ee0 onClick, te0 title) {
        item(c, yy1.b(v11.e, 1f), leading, leadingSize,
                summary, trailing, onClick, title, true);
    }
    static void item(nq c, y11 mod, te0 leading,
            float leadingSize, te0 summary, te0 trailing,
            ee0 onClick, te0 title) {
        item(c, mod, leading, leadingSize, summary,
                trailing, onClick, title, false);
    }
    static void item(nq c, y11 mod, te0 leading,
            float leadingSize, te0 summary, te0 trailing,
            ee0 onClick, te0 title, boolean settings) {
        try {
            itemMethod(settings).invoke(null, mod,
                    leading, leadingSize, summary, trailing,
                    onClick, false, false, null, title, c,
                    805334454, 448);
        } catch (Throwable t) {
            logReflFail("item", t);
        }
    }
    static void divider(nq c) {
        try {
            dividerMethod().invoke(null, null, 0f, 0f, 0L,
                    c, 0, 15);
        } catch (Throwable t) {
            logReflFail("divider", t);
        }
    }
    static void divider(nq c, y11 mod) {
        try {
            // modifier supplied: clear its default bit
            dividerMethod().invoke(null, mod, 0f, 0f, 0L,
                    c, 0, 14);
        } catch (Throwable t) {
            logReflFail("divider", t);
        }
    }
    static long schemeColor(Object s, String name,
            long fallback) {
        try {
            Object v = s.getClass().getMethod(name).invoke(s);
            return ((Number) v).longValue();
        } catch (Throwable t) {
            return fallback;
        }
    }
    static void text(nq c, y11 mod, String s,
            String kind, long color) {
        try {
            // Default mask 177 (host ai1 call, modifier
            // null) has bit0 set = use default modifier;
            // clear it when a modifier is supplied or
            // pill background/clickable/weight/spacer
            // modifiers are silently dropped.
            textMethod().invoke(null, mod, s, textKind(kind), color,
                    null, null, 1, 0, c, 1573248,
                    mod == null ? 177 : 176);
        } catch (Throwable t) {
            logReflFail("text", t);
        }
    }
    static te0 textLambda(final String s,
            final String kind, final long color) {
        return new te0() {
            public Object invoke(Object a, Object b) {
                nf0 c = (nf0) a;
                int changed = ((Number) b).intValue();
                if (c.V(changed & 1, (changed & 3) != 2)) {
                    text(c, null, s, kind, color);
                } else {
                    c.Y();
                }
                return tf2.a;
            }
        };
    }
    static ee0 click(final Runnable r) {
        return new ee0() {
            public Object invoke() {
                r.run();
                return tf2.a;
            }
        };
    }
    /** Row layout, boilerplate copied from host l30. */
    static void row(nq composer, y11 modifier,
            final Body body) {
        nf0 c = (nf0) composer;
        rp1 measure = qp1.a(gh.c, y1.q, c, 48);
        int hash = Long.hashCode(c.U);
        ff1 locals = c.l();
        y11 mod = do0.E(c, modifier == null ? v11.e
                : modifier);
        gq.b.getClass();
        c.h0();
        if (c.T) {
            c.k(qr0.U);
        } else {
            c.q0();
        }
        n62.h(c, y1.B, measure);
        n62.h(c, y1.A, locals);
        n62.h(c, y1.C, Integer.valueOf(hash));
        n62.g(c);
        n62.h(c, y1.z, mod);
        body.compose(c);
        c.q(true);
    }
    static y11 pillMod(long bg, ee0 onClick) {
        y11 m = eo0.y(v11.e, 14f, 8f);
        m = bz.r(m, jp1.a(999f));
        m = eo0.j(m, bg, jp1.a(999f));
        if (onClick != null) m = gh.w(m, true, null, false, null,
                onClick);
        return m;
    }
    static void pill(nq c, String label, long bg,
            long fg, ee0 onClick) {
        text(c, pillMod(bg, onClick), label,
                "ItemTitle", fg);
    }
    static void spacerW(nq c, float dp) {
        // width spacer inside Row via padded empty text
        text(c, eo0.y(v11.e, dp / 2, 0f), "",
                "ItemSummary", 0L);
    }
    /** Flexible spacer: sp1.a() is the host RowScope
     *  weight(1f, fill=true) modifier, pushing what
     *  follows to the row's right end. */
    static void spacerWeight(nq c) {
        text(c, sp1.a(), "", "ItemSummary", 0L);
    }

    // graphicsLayer blocks for the selection transition
    private static pe0 selLayerBlock = null;
    private static pe0 selRowLayerBlock = null;
    private static final fg[] selBlurCache = new fg[6];
    private static float selBlurDensity = 0f;
    private static void applySelBlur(ro1 s, float blurDp,
            float density) {
        int step = Math.round(blurDp / 2f);
        if (step <= 0) { s.k(null); return; }
        if (step > 5) step = 5;
        if (selBlurDensity != density) {
            selBlurDensity = density;
            for (int i = 0; i < selBlurCache.length; i++)
                selBlurCache[i] = null;
        }
        if (selBlurCache[step] == null)
            selBlurCache[step] =
                    new fg(step * 2f * density);
        s.k(selBlurCache[step]);
    }
    /** Strong layer for selection-only UI. Settled
     *  expanded attaches no layer at all. */
    static y11 selLayer(y11 mod) {
        try {
            float p = currentSelProgress();
            if (selecting && p >= 0.999f) return mod;
            if (selLayerBlock == null)
                selLayerBlock = new pe0() {
                    public Object invoke(Object o) {
                        ro1 s = (ro1) o;
                        float p = currentSelProgress();
                        float density = s.getDensity();
                        if (density <= 0f) density = 2.75f;
                        s.b(selAlpha(p));
                        s.C(g42.a(0.5f, 0f));
                        float sc = selScale(p);
                        s.m(sc); s.q(sc);
                        s.L(selShiftDp(p) * density);
                        s.D(0f);
                        applySelBlur(s, selBlurDp(p),
                                density);
                        return null;
                    }
                };
            return gh.m(mod, selLayerBlock);
        } catch (Throwable t) {
            return mod;
        }
    }
    /** Gentle layer for song rows while the Checkbox
     *  column expands/collapses beside them. */
    static y11 selRowLayer(y11 mod) {
        try {
            float p = currentSelProgress();
            if (selecting && p >= 0.999f) return mod;
            if (selRowLayerBlock == null)
                selRowLayerBlock = new pe0() {
                    public Object invoke(Object o) {
                        ro1 s = (ro1) o;
                        float p = currentSelProgress();
                        float density = s.getDensity();
                        if (density <= 0f) density = 2.75f;
                        s.b(selRowAlpha(p));
                        s.C(g42.a(0.5f, 0.5f));
                        float sc = selRowScale(p);
                        s.m(sc); s.q(sc);
                        s.L(selShiftDp(p) * 0.5f * density);
                        s.D(0f);
                        applySelBlur(s, selRowBlurDp(p),
                                density);
                        return null;
                    }
                };
            return gh.m(mod, selRowLayerBlock);
        } catch (Throwable t) {
            return mod;
        }
    }

    static Object colorScheme(nq c) {
        try {
            Class<?> t = Class.forName(
                    "com.itos.coui.theme.CouiTheme");
            Object inst = t.getField("INSTANCE").get(null);
            return t.getMethod("getColorScheme",
                    nq.class, int.class).invoke(inst, c, 6);
        } catch (Throwable e) {
            return null;
        }
    }
    private static java.util.Map<String, Object> kinds =
            new java.util.HashMap<String, Object>();
    static Object textKind(String name) throws Exception {
        Object v = kinds.get(name);
        if (v == null) {
            Class<?> k = Class.forName(
                    "com.itos.coui.text.CouiTextKind");
            v = Enum.valueOf((Class) k, name);
            kinds.put(name, v);
        }
        return v;
    }
    private static Method mCheckbox, mSwitch;
    static void checkbox(nq c, boolean checked) {
        checkbox(c, checked, null);
    }
    /** Demo Checkbox (same component, same checked/
     *  unchecked styling); the modifier carries the
     *  selection transition layer plus a clickable
     *  wrapper with 6dp padding so tapping the box
     *  itself toggles, not only the song row. */
    static void checkbox(nq c, boolean checked,
            y11 mod) {
        try {
            if (mCheckbox == null) mCheckbox = Class.forName(
                    "com.itos.coui.checkbox.CheckboxKt")
                    .getMethod("Checkbox", y11.class,
                            boolean.class, boolean.class,
                            ix1.class, ix1.class,
                            Class.forName("com.itos.coui"
                                    + ".checkbox"
                                    + ".CouiCheckboxColors"),
                            nq.class, int.class, int.class);
            // modifier supplied: clear its default bit
            mCheckbox.invoke(null, mod, checked, true,
                    null, null, null, c, 0,
                    mod == null ? 57 : 56);
        } catch (Throwable t) {
            logReflFail("checkbox", t);
        }
    }
    static y11 checkboxMod(final String rid) {
        y11 m = eo0.y(selLayer(v11.e), 6f, 6f);
        return gh.w(m, true, null, false, null,
                click(new Runnable() {
                    public void run() {
                        if (selecting) toggle(rid);
                    }
                }));
    }
    static void switchView(nq c, boolean on, pe0 onChange) {
        try {
            // Real package is com.itos.coui.switch;
            // "p000switch" is the decompiler's stand-in
            // for the Java keyword and does not exist at
            // runtime -- Class.forName on it threw
            // ClassNotFoundException inside the settings
            // Group content, so the settings page crashed
            // on open (139). Host call site g5 confirms
            // SwitchKt + mask 0x7f9.
            if (mSwitch == null) mSwitch = Class.forName(
                    "com.itos.coui.switch.SwitchKt")
                    .getMethod("Switch", y11.class,
                            boolean.class, pe0.class,
                            boolean.class,
                            Class.forName("com.itos.coui"
                                    + ".switch"
                                    + ".CouiSwitchColors"),
                            boolean.class, r31.class,
                            pe0.class, boolean.class,
                            String.class, boolean.class,
                            nq.class, int.class, int.class,
                            int.class);
            mSwitch.invoke(null, null, on, onChange, false,
                    null, false, null, null, false, null,
                    false, c, 0, 0, 0x7f9);
        } catch (Throwable t) {
            // Degrade to no toggle rather than crashing
            // the whole settings page (see logReflFail).
            logReflFail("switch", t);
        }
    }

    // ---------- header ----------
    public static void header(final List list, nq composer) {
        nf0 c = (nf0) composer;
        c.f0(0x4b4c4401);
        if (c.V(1, true)) {
            tick.g();
            final Context ctx = appContext();
            int total = list == null ? 0 : list.size();
            int done = 0;
            if (list != null) {
                for (Object o : list) {
                    try {
                        if (((DownloadRecord) o).isDone())
                            done++;
                    } catch (Throwable ignored) {}
                }
            }
            // Prune stale selection: records deleted
            // elsewhere (single-row delete, clear-all)
            // while selection state persisted must not
            // linger in the count or a later batch
            // delete. Runs during header composition on
            // the current list only; no bump (this frame
            // already renders the pruned count) and no
            // animation state is touched.
            if (!selected.isEmpty()) {
                Set<String> live =
                        new java.util.HashSet<String>();
                if (list != null) {
                    for (Object o : list) {
                        try {
                            String rid =
                                    ((DownloadRecord) o)
                                            .getRid();
                            if (rid != null) live.add(rid);
                        } catch (Throwable ignored) {}
                    }
                }
                selected.retainAll(live);
                if (selected.isEmpty())
                    confirmDelete = false;
            }
            long[] u = usage(ctx, total);
            final long used = u[0], tot = u[1];
            Object scheme = colorScheme(c);
            final long onSurface = schemeColor(scheme,
                    "getOnSurface-0d7_KjU",
                    0xff14141400000000L);
            final long variant = schemeColor(scheme,
                    "getOnSurfaceVariant-0d7_KjU",
                    0xff82828700000000L);
            final long accent = schemeColor(scheme,
                    "getAccent-0d7_KjU", 0xff0a84ff00000000L);
            final long red = 0xffff3b3000000000L;
            cw.e("下载列表 · " + done + " 首已下载", null,
                    c, 0);
            final String usageLabel = "占用 "
                    + fmtBytes(used) + " · 占总储存 "
                    + percentText(used, tot);
            final boolean sel = selecting;
            final boolean selVis = selVisible();
            final int selCount = selected.size();
            ue0 content = new ue0() {
                public Object b(Object a, Object b2,
                        Object b3) {
                    nf0 cc = (nf0) b2;
                    int changed = ((Number) b3).intValue();
                    if (cc.V(changed & 1,
                            (changed & 17) != 16)) {
                        row(cc, cw.w(v11.e), new Body() {
                            public void compose(nq rc) {
                                pill(rc, usageLabel,
                                        0x1a2f7bff00000000L,
                                        onSurface,
                                        click(new Runnable() {
                                    public void run() {
                                        toast("下载目录占用 "
                                                + used + " 字节"
                                                + "，总储存 "
                                                + tot + " 字节");
                                    }
                                }));
                                spacerW(rc, 8f);
                                pill(rc, sel ? "取消选择"
                                                : "删除",
                                        0x1aff3b3000000000L,
                                        red,
                                        click(new Runnable() {
                                    public void run() {
                                        // Live read, not the
                                        // composition-time
                                        // sel snapshot: a
                                        // fast double-tap
                                        // before recompose
                                        // must toggle back,
                                        // not re-enter.
                                        if (selecting)
                                            exitSelection();
                                        else
                                            enterSelection();
                                    }
                                }));
                                if (selVis) {
                                    // header top-right:
                                    // flexible spacer
                                    // pushes select-all
                                    // to the first row's
                                    // right end
                                    spacerWeight(rc);
                                    text(rc,
                                            selLayer(pillMod(
                                                0x1a2f7bff00000000L,
                                                click(new Runnable() {
                                            public void run() {
                                                if (selecting)
                                                    selectAll(list);
                                            }
                                        }))),
                                            "全选",
                                            "ItemTitle",
                                            accent);
                                }
                            }
                        });
                        if (selVis) {
                            divider(cc, selLayer(v11.e));
                            item(cc,
                                    selLayer(yy1.b(v11.e,
                                            1f)),
                                    null, 0f,
                                    textLambda("已选 "
                                            + selCount + " 首",
                                            "ItemSummary",
                                            variant),
                                    textLambda("",
                                            "ItemValue",
                                            accent),
                                    click(new Runnable() {
                                        public void run() {
                                            if (selecting)
                                                selectAll(list);
                                        }
                                    }),
                                    textLambda("选择删除",
                                            "ItemTitle",
                                            onSurface));
                        }
                    } else {
                        cc.Y();
                    }
                    return tf2.a;
                }
            };
            group(c, null, null, content);
            ty.f(c, yy1.d(v11.e, 10f));
            if (confirmDelete) {
                c.e0(0x4b4c4402);
                cw.c("删除选中的下载？",
                        "将删除选中的 " + selCount
                                + " 首下载记录和已下载的文件，"
                                + "不能恢复。",
                        "删除",
                        click(new Runnable() {
                            public void run() {
                                confirmDelete = false;
                                deleteSelected(list,
                                        lastCancel);
                            }
                        }),
                        click(new Runnable() {
                            public void run() {
                                confirmDelete = false;
                                bump();
                            }
                        }), null, true, c, 1597878);
                c.q(false);
            } else {
                c.e0(0x4b4c4403);
                c.q(false);
            }
        } else {
            c.Y();
        }
        bm1 u2 = c.u();
        if (u2 != null) {
            u2.d = new te0() {
                public Object invoke(Object a, Object b) {
                    header(list, (nq) a);
                    return tf2.a;
                }
            };
        }
    }
    private static pe0 lastCancel = null;

    // ---------- song item (playlist layout) ----------
    public static void item(final DownloadRecord rec,
            final int index, final pe0 play,
            final pe0 cancel, final pe0 retry,
            final o41 pendingDelete, nq composer) {
        lastCancel = cancel;
        nf0 c = (nf0) composer;
        c.f0(0x4b4c4404);
        if (c.V(1, true)) {
            tick.g();
            final Context ctx = appContext();
            final boolean sel = selecting;
            final boolean selVis = selVisible();
            final boolean isSel = rec != null
                    && selected.contains(rec.getRid());
            String status;
            DownloadStatus st = rec.getStatus();
            if (st == DownloadStatus.DONE) {
                status = "已下载完成";
            } else if (st == DownloadStatus.RUNNING) {
                status = "下载中 "
                        + (int) (rec.getProgress() * 100f)
                        + "%";
            } else if (st == DownloadStatus.QUEUED) {
                status = "等待中";
            } else if (st == DownloadStatus.FAILED) {
                status = rec.getError() != null
                        ? rec.getError() : "下载失败";
            } else {
                status = "已取消";
            }
            String album = rec.getQuality();
            album = (album == null || album.length() == 0)
                    ? status : album + " · " + status;
            final Song song = new Song(rec.getRid(),
                    rec.getTitle() == null
                            || rec.getTitle().length() == 0
                            ? "未知歌曲" : rec.getTitle(),
                    rec.getArtist() == null ? ""
                            : rec.getArtist(),
                    album, 0,
                    rec.getCoverUrl() == null ? ""
                            : rec.getCoverUrl(),
                    Collections.<String>emptyList(), false);
            ee0 onClick = click(new Runnable() {
                public void run() {
                    // Live selecting/selVisible, not
                    // the composition snapshot: taps
                    // landing before recompose after
                    // enter/exit must follow the new
                    // mode, not play/toggle wrongly.
                    if (selecting) toggle(rec.getRid());
                    else if (selVisible()) return;
                    else if (play != null) play.invoke(rec);
                }
            });
            ee0 onFav = click(new Runnable() {
                public void run() {
                    if (selecting) {
                        toggle(rec.getRid());
                        return;
                    }
                    if (selVisible()) return;
                    try {
                        Object r = repo(ctx);
                        r.getClass().getMethod(
                                "toggleFavorite", Song.class)
                                .invoke(r, song);
                        noteFavToggled(rec.getRid());
                        bump();
                    } catch (Throwable ignored) {}
                }
            });
            ee0 onMenu = click(new Runnable() {
                public void run() {
                    if (selecting) {
                        toggle(rec.getRid());
                        return;
                    }
                    if (selVisible()) return;
                    DownloadStatus s = rec.getStatus();
                    if (s == DownloadStatus.DONE) {
                        if (pendingDelete != null)
                            pendingDelete.setValue(rec);
                    } else if (s == DownloadStatus.RUNNING
                            || s == DownloadStatus.QUEUED) {
                        if (cancel != null)
                            cancel.invoke(rec.getRid());
                    } else if (retry != null) {
                        retry.invoke(rec);
                    }
                }
            });
            final boolean fav = ctx != null
                    && isFav(ctx, rec.getRid());
            if (selVis) {
                final ee0 oc = onClick, of = onFav,
                        om = onMenu;
                row(c, selRowLayer(cw.w(v11.e)),
                        new Body() {
                    public void compose(nq rc) {
                        checkbox(rc, isSel,
                                checkboxMod(rec.getRid()));
                        l32.d(song, null,
                                Integer.valueOf(index + 1),
                                fav, false, oc, of, om,
                                null, rc, Song.$stable, 554);
                    }
                });
            } else {
                l32.d(song, null,
                        Integer.valueOf(index + 1), fav,
                        false, onClick, onFav, onMenu, null,
                        c, Song.$stable, 554);
            }
        } else {
            c.Y();
        }
        bm1 u = c.u();
        if (u != null) {
            u.d = new te0() {
                public Object invoke(Object a, Object b) {
                    item(rec, index, play, cancel, retry,
                            pendingDelete, (nq) a);
                    return tf2.a;
                }
            };
        }
    }

    // ---------- footer ----------
    public static final class Footer implements ue0 {
        private final o41 clearConfirm;
        private final List list;
        private final pe0 cancel;
        public Footer(o41 clearConfirm, List list,
                pe0 cancel) {
            this.clearConfirm = clearConfirm;
            this.list = list;
            this.cancel = cancel;
        }
        public Object b(Object a, Object b2, Object b3) {
            nf0 c = (nf0) b2;
            int changed = ((Number) b3).intValue();
            if (!c.V(changed & 1, (changed & 17) != 16)) {
                c.Y();
                return tf2.a;
            }
            tick.g();
            if (!selVisible()) {
                // original clear-all footer (le case 2)
                ue0 orig = new le(clearConfirm, (byte) 2);
                return orig.b(a, b2, b3);
            }
            lastCancel = cancel;
            final int n = selected.size();
            Object scheme = colorScheme(c);
            final long onSurface = schemeColor(scheme,
                    "getOnSurface-0d7_KjU",
                    0xff14141400000000L);
            final long variant = schemeColor(scheme,
                    "getOnSurfaceVariant-0d7_KjU",
                    0xff82828700000000L);
            ue0 content = new ue0() {
                public Object b(Object a2, Object b22,
                        Object b32) {
                    nf0 cc = (nf0) b22;
                    int ch = ((Number) b32).intValue();
                    if (cc.V(ch & 1, (ch & 17) != 16)) {
                        cw.b("取消选择",
                                click(new Runnable() {
                                    public void run() {
                                        exitSelection();
                                    }
                                }), false, false, null, cc,
                                6, 28);
                        divider(cc);
                        cw.b("删除选中（" + n + " 首）",
                                click(new Runnable() {
                                    public void run() {
                                        if (selected
                                                .isEmpty()) {
                                            toast("请先选择"
                                                    + "要删除的歌曲");
                                        } else {
                                            confirmDelete =
                                                    true;
                                            bump();
                                        }
                                    }
                                }), true, false,
                                n == 0 ? "未选中任何歌曲"
                                        : null,
                                cc, 390, 8);
                    } else {
                        cc.Y();
                    }
                    return tf2.a;
                }
            };
            group(c, null, null, content,
                    selLayer(cw.w(v11.e)));
            ty.f(c, yy1.d(v11.e, 24f));
            return tf2.a;
        }
    }

    // ---------- settings switch ----------
    public static final class Settings implements ue0 {
        private final Object scheme;
        private final Context ctx;
        public Settings(Object scheme,
                Context ctx) {
            this.scheme = scheme;
            this.ctx = ctx;
        }
        public Object b(Object a, Object b2, Object b3) {
            nf0 c = (nf0) b2;
            int changed = ((Number) b3).intValue();
            if (!c.V(changed & 1, (changed & 17) != 16)) {
                c.Y();
                return tf2.a;
            }
            tick.g();
            final Context context = ctx != null ? ctx
                    : appContext();
            final boolean on = predictiveEnabled(context);
            final long onSurface = schemeColor(scheme,
                    "getOnSurface-0d7_KjU",
                    0xff14141400000000L);
            final long variant = schemeColor(scheme,
                    "getOnSurfaceVariant-0d7_KjU",
                    0xff82828700000000L);
            ue0 content = new ue0() {
                public Object b(Object a2, Object b22,
                        Object b32) {
                    nf0 cc = (nf0) b22;
                    int ch = ((Number) b32).intValue();
                    if (cc.V(ch & 1, (ch & 17) != 16)) {
                        te0 trailing = new te0() {
                            public Object invoke(Object x,
                                    Object y) {
                                nf0 c2 = (nf0) x;
                                int ch2 = ((Number) y)
                                        .intValue();
                                if (c2.V(ch2 & 1,
                                        (ch2 & 3) != 2)) {
                                    switchView(c2,
                                            on,
                                            new pe0() {
                                        public Object invoke(
                                                Object v) {
                                            setPredictive(
                                                    context,
                                                    Boolean.TRUE
                                                        .equals(v));
                                            return tf2.a;
                                        }
                                    });
                                } else {
                                    c2.Y();
                                }
                                return tf2.a;
                            }
                        };
                        itemSettings(cc, null, 0f,
                                textLambda(on
                                        ? "已开启：边缘滑动时"
                                                + "预览返回"
                                        : "已关闭：普通返回",
                                        "ItemSummary",
                                        variant),
                                trailing,
                                click(new Runnable() {
                                    public void run() {
                                        // Live pref read,
                                        // not the composed
                                        // on snapshot, so
                                        // rapid row taps
                                        // toggle each time.
                                        setPredictive(context,
                                                !predictiveEnabled(
                                                        context));
                                    }
                                }),
                                textLambda("预返回手势",
                                        "ItemTitle",
                                        onSurface));
                    } else {
                        cc.Y();
                    }
                    return tf2.a;
                }
            };
            groupSettings(c, "通用", "手势与返回", content);
            return tf2.a;
        }
    }
}
