import android.content.Context;
import android.widget.Toast;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Lyrics-page menu helpers (2.9.134).
 * Original design: both the top-right three-dot button and the
 * bottom shuffle/repeat icon opened the same "playback settings"
 * dialog (shuffle/repeat/font/reload). User asked: shuffle button
 * toggles shuffle directly; three-dot dialog is lyrics-only
 * (font/offset/alignment mode/reload), no shuffle inside.
 * di1.e entry stores the repeat/shuffle handlers here so the
 * bottom button in gh1 can invoke shuffle directly. Alignment
 * mode (priority/background) is stored for the future word-level
 * alignment; offset reuses kllyrics per-rid storage. */
public final class kllyrmenu {
    private kllyrmenu() {}
    private static final td1 alignTick = new td1(0L);
    private static volatile long alignCount = 0L;
    private static final td1 offsetTick = new td1(0L);
    private static volatile long offsetCount = 0L;
    private static volatile java.lang.ref.WeakReference<Context> activityRef = null;
    public static void setActivity(Context c) {
        activityRef = c == null ? null : new java.lang.ref.WeakReference<Context>(c);
    }
    private static Context uiCtx() {
        java.lang.ref.WeakReference<Context> r = activityRef;
        Context c = r == null ? null : r.get();
        return c != null ? c : appCtx();
    }
    private static volatile Object shuffleHandler;
    private static volatile Object repeatHandler;

    public static void setHandlers(Object repeat, Object shuffle) {
        repeatHandler = repeat;
        shuffleHandler = shuffle;
    }
    private static Object invokeHandler(Object h) {
        try {
            if (h != null) {
                Method m = h.getClass().getMethod("invoke");
                m.setAccessible(true);
                return m.invoke(h);
            }
        } catch (Throwable ignored) {}
        return tf2.a;
    }
    /** ee0 for the bottom shuffle button: direct toggle. */
    public static ee0 shuffleEe0() {
        return new ee0() {
            public Object invoke() { return invokeHandler(shuffleHandler); }
        };
    }
    private static Context appCtx() {
        try {
            Class<?> c = Class.forName("com.klmusic.app.data.AuthStore");
            Field f = c.getDeclaredField("appContext");
            f.setAccessible(true);
            return (Context) f.get(null);
        } catch (Throwable t) { return null; }
    }
    /** ee0 for offset row: opens segmented-bar offset page. */
    public static ee0 offsetEe0() {
        return new ee0() {
            public Object invoke() {
                try {
                    Context ctx = uiCtx();
                    Object has = lyricsCall("hasOffsetSong", new Class<?>[0], new Object[0]);
                    if (!Boolean.TRUE.equals(has)) {
                        if (ctx != null) Toast.makeText(ctx,
                            "先播放一首歌，再调歌词偏移", Toast.LENGTH_LONG).show();
                        return tf2.a;
                    }
                    android.content.Intent i = new android.content.Intent();
                    i.setClassName(ctx, "com.klmusic.app.kloffset");
                    if (!(ctx instanceof android.app.Activity))
                        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    if (ctx instanceof android.app.Activity)
                        ((android.app.Activity) ctx)
                            .overridePendingTransition(
                                android.R.anim.fade_in,
                                android.R.anim.fade_out);
                } catch (Throwable ignored) {}
                return tf2.a;
            }
        };
    }
    private static Object lyricsCall(String name, Class<?>[] sig, Object[] args) {
        try {
            Class<?> c = Class.forName("com.klmusic.app.data.kllyrics");
            Method m = c.getMethod(name, sig);
            m.setAccessible(true);
            return m.invoke(null, args);
        } catch (Throwable t) { return null; }
    }
    /** ee0 adjusting per-song offset by delta ms (COUI rows). */
    public static ee0 offsetAdjEe0(final int delta) {
        return new ee0() {
            public Object invoke() {
                try {
                    Context ctx = uiCtx();
                    Object has = lyricsCall("hasOffsetSong", new Class<?>[0], new Object[0]);
                    if (!Boolean.TRUE.equals(has)) {
                        if (ctx != null) Toast.makeText(ctx,
                            "先播放一首歌，再调歌词偏移", Toast.LENGTH_LONG).show();
                        return tf2.a;
                    }
                    Object r = (delta == Integer.MIN_VALUE)
                        ? lyricsCall("resetOffsetMs", new Class<?>[0], new Object[0])
                        : lyricsCall("adjustOffsetMs", new Class<?>[]{long.class},
                              new Object[]{Long.valueOf(delta)});
                    offsetTick.h(++offsetCount);
                    if (ctx != null && r instanceof Number) {
                        double sec = ((Number) r).longValue() / 1000.0;
                        Toast.makeText(ctx, "歌词偏移 " + (sec >= 0 ? "+" : "") + sec
                            + " 秒，重进歌词页生效", Toast.LENGTH_SHORT).show();
                    }
                } catch (Throwable ignored) {}
                return tf2.a;
            }
        };
    }
    /** 3.0.3 item 25: kloffset page calls this after saving so
     *  the menu header (offsetLabel) is not stale on return. */
    public static void bumpOffsetTick() {
        offsetTick.h(++offsetCount);
    }
    public static String alignModeLabel() {
        try {
            Context c = appCtx();
            if (c != null) {
                String v = c.getSharedPreferences("kllyralign", 0)
                        .getString("mode", "background");
                return "priority".equals(v) ? "优先运行" : "后台运行";
            }
        } catch (Throwable ignored) {}
        return "后台运行";
    }
    /** ee0 toggling alignment mode immediately (2.9.137).
     * Old AlertDialog used application context -> BadToken,
     * swallowed -> tap did nothing. Now tap flips priority/
     * background, commits, bumps snapshot tick so the dialog
     * label recomposes in place, Toast confirms. */
    public static ee0 alignEe0() {
        return new ee0() {
            public Object invoke() {
                try {
                    Context ctx = uiCtx();
                    if (ctx == null) return tf2.a;
                    String cur = ctx.getSharedPreferences("kllyralign", 0)
                            .getString("mode", "background");
                    String next = "priority".equals(cur) ? "background" : "priority";
                    ctx.getSharedPreferences("kllyralign", 0).edit()
                        .putString("mode", next).commit();
                    alignTick.h(++alignCount);
                    if ("priority".equals(next)) {
                        maybePromptModel(ctx);
                        try {
                            Class.forName("klword")
                                .getMethod("kick").invoke(null);
                        } catch (Throwable ignored) {}
                    }
                    Toast.makeText(ctx,
                        "逐字对齐模式已切换：" + ("priority".equals(next) ? "优先运行" : "后台运行"),
                        Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
                return tf2.a;
            }
        };
    }
    private static void maybePromptModel(final Context ctx) {
        try {
            Class<?> c = Class.forName("klword");
            try {
                int st = ((Number) c.getMethod("modelState")
                        .invoke(null)).intValue();
                if (st == 1) {
                    int pct = ((Number) c.getMethod("modelPct")
                            .invoke(null)).intValue();
                    Toast.makeText(ctx,
                        "逐字模型下载中 " + pct + "%",
                        Toast.LENGTH_SHORT).show();
                    return;
                }
            } catch (Throwable ignored) {}
            Method ready = c.getMethod("modelReady");
            if (Boolean.TRUE.equals(ready.invoke(null))) return;
            // Engine ready (modelPackDownloaded == modelReady
            // since 3.0.14): never re-prompt the download.
            try {
                Method packed = c.getMethod("modelPackDownloaded");
                // 3.0.11: only guide when no model; downloaded
                // means do not disturb in lyrics settings.
                if (Boolean.TRUE.equals(packed.invoke(null))) return;
            } catch (Throwable ignored) {}
            // 3.0.3 item 37: was a native AlertDialog. Now the
            // klmodelpage confirm page: real COUI DialogButtons
            // (A版); title/message TextViews (COUI Dialog full
            // parameter set has no proven standalone shape --
            // stated blocker in klmodelpage).
            // 3.0.11: first switch to priority launches the
            // model download flow right away (intro page);
            // if the page cannot open from this context,
            // start the download directly instead of making
            // the user toggle twice.
            try {
                android.content.Intent i = new android.content.Intent();
                i.setClassName(ctx, "com.klmusic.app.klmodelpage");
                if (!(ctx instanceof android.app.Activity))
                    i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                    if (ctx instanceof android.app.Activity)
                        klcouimotion.enterTransition(
                                (android.app.Activity) ctx);
            } catch (Throwable pageFail) {
                Toast.makeText(ctx,
                    "开始下载逐字对齐模型（约41MB）",
                    Toast.LENGTH_LONG).show();
                c.getMethod("downloadModel",
                        android.content.Context.class)
                 .invoke(null, ctx);
            }
        } catch (Throwable ignored) {}
    }
    /** Title lambda text for offset header: live current value. */
    public static String offsetLabel() {
        offsetTick.g(); // snapshot read: header recomposes on adjust
        Object r = lyricsCall("currentOffsetMs", new Class<?>[0], new Object[0]);
        double sec = (r instanceof Number) ? ((Number) r).longValue() / 1000.0 : 0;
        return "歌词偏移 · 当前 " + (sec >= 0 ? "+" : "") + sec + " 秒";
    }
    public static String alignLabel() {
        alignTick.g(); // snapshot read: label recomposes on toggle
        return "逐字对齐模式";
    }
    /** Right-side blue value: only the mode, realtime. */
    public static String alignValueLabel() {
        alignTick.g();
        return alignModeLabel();
    }
    /** klword calls this on model download progress/state
     *  change so the settings row refreshes in realtime. */
    public static void bumpModelTick() {
        // Defer snapshot write to main looper next frame:
        // callers include composition (setPos->maybeSchedule)
        // and align threads; writing inline crashed with
        // "Unsupported concurrent change during composition".
        new android.os.Handler(
                android.os.Looper.getMainLooper())
                .post(new Runnable() {
            public void run() { alignTick.h(++alignCount); }
        });
    }
    /** Main-settings 逐字模型 row click: open model page. */
    public static ee0 modelEe0() {
        return new ee0() {
            public Object invoke() {
                try {
                    Context ctx = uiCtx();
                    if (ctx == null) return tf2.a;
                    android.content.Intent i =
                            new android.content.Intent();
                    i.setClassName(ctx,
                            "com.klmusic.app.klmodelpage");
                    if (!(ctx instanceof android.app.Activity))
                        i.addFlags(android.content.Intent
                                .FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    if (ctx instanceof android.app.Activity)
                        klcouimotion.enterTransition(
                                (android.app.Activity) ctx);
                } catch (Throwable ignored) {}
                return tf2.a;
            }
        };
    }
    /** Realtime tick: settings model rows re-read state 1/s. */
    private static volatile boolean ticking = false;
    private static void ensureTicker() {
        if (ticking) return;
        ticking = true;
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(new Runnable() {
            public void run() {
                alignTick.h(++alignCount);
                new android.os.Handler(
                        android.os.Looper.getMainLooper())
                        .postDelayed(this, 1000);
            }
        }, 1000);
    }
    /** Main-settings value: only 已启用/未启用, realtime. */
    public static String modelValueLabel() {
        ensureTicker();
        alignTick.g();
        try {
            Class<?> c = Class.forName("klword");
            int st = ((Number) c.getMethod("modelState")
                    .invoke(null)).intValue();
            boolean ok = st == 2 && (Boolean) c
                    .getMethod("engineVerified").invoke(null);
            // job12-task25: symmetric with the audio row
            // below. Model downloaded (persisted on-state)
            // but engine unverified in this process
            // (update/restart reset the flag): kick the
            // real verify; the 1s ticker flips the row to
            // enabled once it passes. verifyEngineAsync
            // self-guards busy/alignBusy/60s failure
            // cooldown; st!=2 (not downloaded/deleted)
            // never kicks, so manual off stays off.
            if (st == 2 && !ok)
                c.getMethod("verifyEngineAsync").invoke(null);
            if (ok) return "\u5df2\u542f\u7528";
        } catch (Throwable ignored) {}
        return "\u672a\u542f\u7528";
    }
    /** Subtitle: realtime model download status. */
    public static String modelStatusLabel() {
        alignTick.g();
        try {
            Class<?> c = Class.forName("klword");
            int st = ((Number) c.getMethod("modelState")
                    .invoke(null)).intValue();
            if (st == 1) {
                int pct = ((Number) c.getMethod("modelPct")
                        .invoke(null)).intValue();
                return "逐字模型下载中 " + pct + "%";
            }
            if (st == 2) {
                boolean ok = (Boolean) c.getMethod("engineVerified")
                        .invoke(null);
                return ok ? "逐字对齐引擎已接入，听歌自动对齐"
                        : "逐字模型已下载，引擎启用中";
            }
            if (st == 3) return "逐字模型下载失败，切到优先运行重试";
        } catch (Throwable ignored) {}
        return "逐字模型未下载（约41MB）";
    }

    /** Settings 模型管理 group: 音质提升模型 row click. */
    public static ee0 audioModelEe0() {
        return new ee0() {
            public Object invoke() {
                try {
                    Context ctx = uiCtx();
                    if (ctx == null) return tf2.a;
                    android.content.Intent i =
                            new android.content.Intent();
                    i.setClassName(ctx,
                            "com.klmusic.app.klaudiopage");
                    // model page only: download/enable/status,
                    // never the 音效 preset/slider/EQ page
                    i.putExtra("modelOnly", true);
                    if (!(ctx instanceof android.app.Activity))
                        i.addFlags(android.content.Intent
                                .FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                    if (ctx instanceof android.app.Activity)
                        klcouimotion.enterTransition(
                                (android.app.Activity) ctx);
                } catch (Throwable ignored) {}
                return tf2.a;
            }
        };
    }
    public static String audioModelValueLabel() {
        ensureTicker();
        alignTick.g();
        try {
            Context ctx = uiCtx();
            boolean on = ctx != null && klaudio.extreme(ctx);
            Class<?> neural = Class.forName("klneural");
            boolean ready = (Boolean) neural
                    .getMethod("ready").invoke(null);
            // Model persisted on but engine not started (app
            // process restart resets ready, and nothing else
            // called ensure until audio buffers flowed): the
            // outer row showing 未启用 must also kick the real
            // start, then the 1s ticker flips it to 已启用
            // only once ready (smoke inference passed).
            // job12-task25: do not double-block on failed()
            // here -- that made one transient failure (e.g.
            // load racing an update) stick at 未启用
            // forever from this row. klneural.ensure itself
            // enforces the 60s failure cooldown, so kicking
            // every tick is safe and retries after it.
            if (on && !ready && ctx != null) {
                neural.getMethod("ensure", Context.class)
                        .invoke(null, ctx);
            }
            boolean clean = ctx != null && (Boolean) neural
                    .getMethod("packClean", Context.class)
                    .invoke(null, ctx);
            boolean running = false;
            try { running = (Boolean) Class.forName("klplayer")
                    .getMethod("neuralRunning").invoke(null);
            } catch (Throwable ignored) {}
            if (on && ready && clean && running) return "\u5df2\u542f\u7528";
        } catch (Throwable ignored) {}
        return "\u672a\u542f\u7528";
    }
}
