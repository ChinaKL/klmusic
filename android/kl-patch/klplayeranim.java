// NOTE: no package decl -- compiled in root package,
// injected at smali root like klanim/klsearchanim.
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.os.Looper;
import android.view.Choreographer;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Player / queue / lyrics-page (non-scroll area) expand
 *  + collapse one-shot animation (COUI overhaul, worker:
 *  player & lyrics page).
 *
 *  Diagnosis (read-only定位, 2026-12-23): every entry in
 *  this slice hard-cuts on close and most hard-cut on
 *  open, because the host conditionally composes them:
 *   - Full player page (di1.e -> gh1 root Column): tapping
 *     the bottom play bar swaps composition in one frame;
 *     the 收起播放页 button (gh1.l handler) unmounts it in
 *     the same click. No enter, no exit.
 *   - Play queue (gh1 播放列表 button -> di1.g COUI Bottom
 *     Dialog): the dialog's own material may fade in, but
 *     关闭/onDismiss (di1.g p2) unmounts instantly, so the
 *     close half never plays.
 *   - Lyrics settings (gh1 歌词设置 -> di1.f COUI Dialog):
 *     same shape, close handler di1.f p3.
 *   - Download confirm (di1.e COUI Dialog): same shape.
 *  This matches the user's screen recording: expand has
 *  some animation, close has none, some have none at all.
 *
 *  Fix, same seam the search slice proved (klsearchanim):
 *   - decorate(mod, kind) on the entry's root modifier:
 *     first composition after settled-closed begins the
 *     open morph; one graphicsLayer (alpha / scale /
 *     translationY / progressive blur, identity at rest)
 *     is driven by a reversible progress clock, so
 *     reversing mid-flight never jump-cuts.
 *   - wrapClose(handler, kind) on the close/dismiss
 *     handler: click begins the collapse morph and the
 *     host handler is delivered after CLOSE_MS, so the
 *     page/dialog stays mounted while it closes.
 *     Duplicate taps during collapse are ignored; a
 *     never-opened entry passes through immediately.
 *  Curves/durations come from the shared COUI baseline
 *  (klcouimotion enter/exit bezier = the in-package COUI
 *  dialog curves, DUR_EXPAND_MS/DUR_COLLAPSE_MS); window
 *  geometry comes from klresponsive. No shared definition
 *  is modified and no non-COUI component is introduced:
 *  the entries themselves stay the real COUI Dialog /
 *  backdrop components they already were.
 *
 *  Scrolling lyrics list (di1.c) is NOT touched: no call
 *  into it, no modifier on it, no state it reads. The
 *  player-page layer is identity (alpha 1, scale 1,
 *  translation 0, no blur) once settled, and it changes
 *  no layout size/padding, so the list's measure, scroll
 *  position and per-word rendering are unaffected; only
 *  the page-level enter/exit transform moves the whole
 *  page, list included, for <=420ms.
 *
 *  COUI is the open-source ItosEO/COUI-Kit (MPL-2.0);
 *  this file copies no library code. */
public final class klplayeranim {
    private klplayeranim() {}

    public static final int KIND_PLAYER = 1;
    public static final int KIND_QUEUE = 2;
    public static final int KIND_LYRSET = 3;
    public static final int KIND_DOWNLOAD = 4;
    private static final int KINDS = 5;

    public static final long OPEN_MS =
            klcouimotion.DUR_EXPAND_MS;    // 420
    public static final long CLOSE_MS =
            klcouimotion.DUR_COLLAPSE_MS;  // 340
    private static final long MAX_DELTA_NS = 100000000L;

    // Per-kind reversible progress: 0 closed, 1 settled
    // open; direction +1 opening, -1 closing, 0 settled.
    private static final float[] progress = new float[KINDS];
    private static final int[] direction = new int[KINDS];
    private static final td1[] frame = new td1[KINDS];
    private static boolean clockRunning = false;
    private static long lastFrameNs = 0L;
    // Watchdog (job36-task94), same口径 as
    // klplaylistanim: Choreographer was the only driver;
    // a dropped callback / exception / stuck clockRunning
    // froze the lyrics/player layer mid-blur forever.
    // Each begin arms duration+300ms; expiry force-settles.
    private static final int[] watchdogGen = new int[KINDS];
    static final long WATCHDOG_SLACK_MS = 300L;
    // job83 task305 (137真机: animation good, blur stays
    // after it ends): the settled identity block only
    // clears the blur if decorate() actually runs once
    // more after the clock settles. The host scope
    // (gh1) has unchanged parameters, so Compose may
    // skip it on the final frame -- same failure the
    // nav slice hit in 2.9.121, fixed there with
    // navForceBits ORed into the host $changed. Here:
    // settlePending stays true from begin until a
    // decorate() call observes the settled state, and
    // forceBitsPlayer() (wired into the cu.c $changed
    // at aq0/li1/mi1, read in the parent scope) forces
    // the host body to run on every animation frame
    // AND on the first frame after settling, so the
    // identity layer (alpha 1, scale 1, blur null) is
    // applied exactly once at rest. Tail frame writes
    // after settling give that final recomposition
    // several chances to land even if the clock's last
    // write was conflated with animation frames.
    private static final boolean[] settlePending =
            new boolean[KINDS];
    // job88 task347 (138真机仍全屏模糊, 截图强度对应
    // progress<0.2冻结而非末帧跳过): progress is now
    // ALSO time-derived. begin* records the wall-clock
    // start; syncProgress() recomputes progress from
    // elapsed time on every read (decorate/block/
    // forceBits), so even if the Choreographer chain
    // dies, any later decorate/block run lands on the
    // exact settled state. Settled-open decorate()
    // returns the bare modifier (layer node torn down),
    // so blur removal does not depend on the block
    // update/renderEffect-clear path that froze on
    // device in 136/137/138. Tail writes repeat while
    // settlePending (bounded ~2s) and poke the
    // klresponsive tick to wake host scopes.
    private static final long[] beginUptime =
            new long[KINDS];
    private static final float[] beginProgress =
            new float[KINDS];
    private static long nowMs() {
        try { return SystemClock.uptimeMillis(); }
        catch (Throwable t) {
            return System.currentTimeMillis();
        }
    }
    static void syncProgress(int kind) {
        if (!valid(kind) || direction[kind] == 0
                || beginUptime[kind] == 0L) return;
        long dur = direction[kind] > 0
                ? OPEN_MS : CLOSE_MS;
        float p = beginProgress[kind]
                + direction[kind]
                * ((nowMs() - beginUptime[kind])
                        / (float) dur);
        if (direction[kind] > 0 && p >= 1f) {
            progress[kind] = 1f; direction[kind] = 0;
            beginUptime[kind] = 0L;
            settlePending[kind] = true;
            try { Log.i("KL139BLUR",
                    "player settled-open kind=" + kind); }
            catch (Throwable ignored) {}
            scheduleTailWrites(kind);
        } else if (direction[kind] < 0 && p <= 0f) {
            progress[kind] = 0f; direction[kind] = 0;
            beginUptime[kind] = 0L;
            settlePending[kind] = true;
            scheduleTailWrites(kind);
        } else if (p > progress[kind]
                && direction[kind] > 0
                || p < progress[kind]
                && direction[kind] < 0) {
            progress[kind] = p;
        }
    }
    private static void scheduleTailWrites(final int kind) {
        try {
            Handler h = new Handler(Looper.getMainLooper());
            long[] delays = {50L, 150L, 350L, 700L,
                    1200L, 2000L};
            for (final long d : delays) {
                h.postDelayed(new Runnable() {
                    public void run() {
                        if (!settlePending[kind]) return;
                        try { frame[kind].h(
                                System.nanoTime()); }
                        catch (Throwable ignored) {}
                        try { klresponsive.pokeTick(); }
                        catch (Throwable ignored) {}
                    }
                }, d);
            }
        } catch (Throwable ignored) {}
    }
    /** $changed force bits for the host call while the
     *  morph runs or its settled layer is unapplied. */
    public static int forceBits(int kind) {
        if (!valid(kind)) return 0;
        syncProgress(kind);
        frame[kind].g();
        return direction[kind] != 0
                || settlePending[kind] ? 4 : 0;
    }
    public static int forceBitsPlayer() {
        return forceBits(KIND_PLAYER);
    }
    private static void armWatchdog(final int kind,
            final int dir) {
        final int gen = ++watchdogGen[kind];
        long dur = dir > 0 ? OPEN_MS : CLOSE_MS;
        try {
            new Handler(Looper.getMainLooper())
                    .postDelayed(new Runnable() {
                public void run() {
                    if (gen != watchdogGen[kind]) return;
                    if (direction[kind] == dir)
                        forceSettle(kind);
                }
            }, dur + WATCHDOG_SLACK_MS);
        } catch (Throwable ignored) {}
    }
    /** Force-land kind on its direction's end state. */
    public static void forceSettle(int kind) {
        if (!valid(kind)) return;
        int dir = direction[kind];
        if (dir == 0) return;
        progress[kind] = dir > 0 ? 1f : 0f;
        direction[kind] = 0;
        beginUptime[kind] = 0L;
        settlePending[kind] = true;
        watchdogGen[kind]++;
        boolean any = false;
        for (int k = 1; k < KINDS; k++)
            if (direction[k] != 0) any = true;
        if (!any) clockRunning = false;
        try { frame[kind].h(System.nanoTime()); }
        catch (Throwable ignored) {}
        scheduleTailWrites(kind);
    }

    static {
        for (int i = 0; i < KINDS; i++) frame[i] = new td1(0L);
    }

    private static boolean valid(int kind) {
        return kind > 0 && kind < KINDS;
    }

    public static float progress(int kind) {
        if (!valid(kind)) return 1f;
        syncProgress(kind);
        return progress[kind];
    }
    public static boolean isAnimating(int kind) {
        if (!valid(kind)) return false;
        syncProgress(kind);
        return direction[kind] != 0;
    }
    public static boolean isSettledOpen(int kind) {
        if (!valid(kind)) return false;
        syncProgress(kind);
        return progress[kind] >= 1f
                && direction[kind] == 0;
    }

    public static void beginOpen(int kind) {
        if (!valid(kind)) return;
        if (progress[kind] >= 1f) {
            direction[kind] = 0; watchdogGen[kind]++; return;
        }
        direction[kind] = 1;
        beginUptime[kind] = nowMs();
        beginProgress[kind] = progress[kind];
        settlePending[kind] = true;
        armWatchdog(kind, 1);
        ensureClock();
    }
    public static void beginClose(int kind) {
        if (!valid(kind)) return;
        if (progress[kind] <= 0f) {
            direction[kind] = 0; watchdogGen[kind]++; return;
        }
        direction[kind] = -1;
        beginUptime[kind] = nowMs();
        beginProgress[kind] = progress[kind];
        settlePending[kind] = true;
        armWatchdog(kind, -1);
        ensureClock();
    }
    /** Hard reset (host teardown / tests). */
    public static void reset(int kind) {
        if (!valid(kind)) return;
        direction[kind] = 0;
        progress[kind] = 0f;
        beginUptime[kind] = 0L;
        settlePending[kind] = true;
        watchdogGen[kind]++;
        frame[kind].h(System.nanoTime());
    }

    private static void ensureClock() {
        if (clockRunning) return;
        clockRunning = true;
        lastFrameNs = 0L;
        Choreographer.getInstance().postFrameCallback(
                new Choreographer.FrameCallback() {
            public void doFrame(long frameTimeNs) {
              try {
                float deltaMs = 0f;
                if (lastFrameNs != 0L) {
                    long delta = frameTimeNs - lastFrameNs;
                    if (delta < 0L) delta = 0L;
                    if (delta > MAX_DELTA_NS) delta = MAX_DELTA_NS;
                    deltaMs = delta / 1000000f;
                }
                lastFrameNs = frameTimeNs;
                boolean anyRunning = false;
                for (int k = 1; k < KINDS; k++) {
                    if (direction[k] == 0) continue;
                    long dur = direction[k] > 0
                            ? OPEN_MS : CLOSE_MS;
                    progress[k] += direction[k] * (deltaMs / dur);
                    if (progress[k] >= 1f) {
                        progress[k] = 1f; direction[k] = 0;
                    } else if (progress[k] <= 0f) {
                        progress[k] = 0f; direction[k] = 0;
                    }
                    frame[k].h(frameTimeNs);
                    if (direction[k] != 0) anyRunning = true;
                }
                if (anyRunning) {
                    Choreographer.getInstance()
                            .postFrameCallback(this);
                } else {
                    clockRunning = false;
                    // One last invalidation so the settled
                    // identity layer is drawn exactly.
                    for (int k = 1; k < KINDS; k++) {
                        frame[k].h(frameTimeNs + 1L);
                        if (settlePending[k])
                            scheduleTailWrites(k);
                    }
                }
              } catch (Throwable t) {
                for (int k = 1; k < KINDS; k++)
                    forceSettle(k);
                clockRunning = false;
              }
            }
        });
    }

    // ---- pure geometry/curves (JVM-testable) ----
    /** Travel distance in dp for a window height: the
     *  player page rises farther than a dialog; short
     *  windows (landscape/small-window) travel less so
     *  the morph never overshoots the visible area.
     *  dp-based, so every aspect ratio agrees. */
    public static float travelDp(int kind, float winH) {
        float base = kind == KIND_PLAYER ? 56f : 32f;
        if (winH > 0f && winH < 420f) base *= 0.6f;
        return base;
    }
    /** Settled rect in dp {left,top,right,bottom} the
     *  entry occupies, for ratio verification. Player:
     *  full window. Queue (bottom dialog): centred,
     *  max 560dp wide, bottom-anchored, height capped
     *  at 72% of window. Settings/download dialogs:
     *  centred, max 480dp wide. Narrow windows keep
     *  12dp side insets; wide windows centre. */
    public static float[] targetRectDp(int kind,
            float winW, float winH) {
        if (kind == KIND_PLAYER || winW <= 0f || winH <= 0f)
            return new float[]{0f, 0f, winW, winH};
        float maxW = kind == KIND_QUEUE ? 560f : 480f;
        float w = Math.min(winW - 24f, maxW);
        if (w < 200f) w = Math.max(120f, winW - 16f);
        float left = (winW - w) / 2f;
        if (kind == KIND_QUEUE) {
            float h = Math.min(winH * 0.72f, winH - 24f);
            return new float[]{left, winH - h, left + w, winH};
        }
        float h = Math.min(winH * 0.8f, 640f);
        float top = (winH - h) / 2f;
        return new float[]{left, top, left + w, top + h};
    }
    /** Layer alpha at progress p: visible early, exact
     *  1 settled, floored so content never ghosts. */
    public static float alpha(float p) {
        return 0.25f + 0.75f * klcouimotion.fadeEase(p);
    }
    /** Layer scale: grows from the tapped entry
     *  (play bar / queue button), exact 1 settled. */
    public static float scale(int kind, float p) {
        float from = kind == KIND_PLAYER ? 0.92f : 0.96f;
        float e = klcouimotion.containerEase(p, true);
        return klcouimotion.lerp(from, 1f, e);
    }
    /** Progressive 凝光 blur in dp: strongest at the
     *  source state, zero settled, last third crisp. */
    public static float blurDp(float p) {
        float u = 1f - klcouimotion.containerEase(p, true);
        return 14f * u * u;
    }

    // ---- Compose layer ----
    private static final fg[] blurCache = new fg[8];
    private static float blurDensity = 0f;
    // job73 task210 (136真机返工, items 2/3): the layer
    // block must NOT be a singleton. job72 task201 read
    // the frame snapshot inside the singleton block and
    // expected Compose to re-run it; on device it never
    // did (lyrics page frozen at alpha 0.25 / 14dp blur
    // for seconds, watchdog settle included). Root
    // cause, verified in the 136 tree: gh.m builds a
    // bg (BlockGraphicsLayerModifier) element whose
    // equals() compares the block by identity, and the
    // cg node returns shouldAutoInvalidate=false, so a
    // snapshot read inside the block invalidates
    // nothing and an equal element never calls
    // update(). The layer therefore kept its first
    // frame forever. Fix at the seam: decorate() reads
    // the frame state in composition (that subscription
    // does recompose, same pattern as the search width
    // morph) and, whenever progress has moved, hands
    // gh.m a NEW block instance capturing the live
    // progress. A non-equal element forces
    // bg.update() -> e71.x1(block, force=true) -> layer
    // invalidation, so the block re-runs with the
    // current alpha/scale/blur every frame, opening and
    // closing alike (one-shot, reversible). Settled
    // progress is constant, so the identity block
    // (alpha 1, scale 1, translation 0, blur null) is
    // cached and reused: no per-recomposition churn at
    // rest, and the node is never torn down (no
    // backdrop flash from inserting/removing the layer).
    // State is judged live from progress/direction at
    // composition time, never from the tap or a pref.
    private static final pe0[] layerBlockCache =
            new pe0[KINDS];
    private static final float[] layerBlockP =
            new float[KINDS];
    static {
        for (int i = 0; i < KINDS; i++)
            layerBlockP[i] = Float.NaN;
    }
    private static pe0 layerBlockFor(final int kind,
            final float p) {
        if (layerBlockCache[kind] != null
                && layerBlockP[kind] == p)
            return layerBlockCache[kind];
        pe0 block = new pe0() {
            public Object invoke(Object o) {
                frame[kind].g();
                // job83 task305: apply the LIVE progress,
                // not the value captured when this block
                // instance was created. If decorate()
                // stops running before settling (host
                // scope skipped) but the layer block
                // re-runs on a later draw/invalidation,
                // it must land on the settled identity
                // (blur null), never replay a stale
                // mid-animation blur. The captured p
                // remains only the cache key that forces
                // a new element per progress change.
                syncProgress(kind);
                float p = progress[kind];
                ro1 s = (ro1) o;
                float density = s.getDensity();
                if (density <= 0f) density = 2.75f;
                s.b(alpha(p));
                // Origin toward the entry at the bottom
                // (play bar / bottom dialog), not centre.
                s.C(g42.a(0.5f, kind == KIND_PLAYER
                        ? 0.85f : 0.9f));
                float sc = scale(kind, p);
                s.m(sc); s.q(sc);
                float winH = 0f;
                try { winH = klresponsive.windowH(); }
                catch (Throwable ignored) {}
                float e = klcouimotion.containerEase(p, true);
                s.L((1f - e) * travelDp(kind, winH) * density);
                s.D(0f);
                int step = Math.round(blurDp(p) / 2f);
                if (step <= 0) { s.k(null); }
                else {
                    if (step > 7) step = 7;
                    if (blurDensity != density) {
                        blurDensity = density;
                        for (int i = 0; i < blurCache.length; i++)
                            blurCache[i] = null;
                    }
                    if (blurCache[step] == null)
                        blurCache[step] =
                                new fg(step * 2f * density);
                    s.k(blurCache[step]);
                }
                return null;
            }
        };
        layerBlockCache[kind] = block;
        layerBlockP[kind] = p;
        return block;
    }

    /** Root-modifier seam. First composition after
     *  settled-closed starts the open morph; while
     *  closing/opening it only subscribes to the frame
     *  state. Identity layer when settled, so leaving
     *  it attached costs nothing and rotation keeps
     *  the morph position (only geometry re-derives). */
    public static y11 decorate(y11 mod, int kind) {
        if (mod == null || !valid(kind)) return mod;
        syncProgress(kind);
        if (progress[kind] <= 0f && direction[kind] == 0)
            beginOpen(kind);
        frame[kind].g();
        if (direction[kind] == 0)
            settlePending[kind] = false;
        // job88 task347: settled open = no layer at
        // all. The node is torn down, so no frozen
        // alpha/blur can remain; beginClose re-adds
        // the layer for the closing morph. Animation
        // during the morph is unchanged.
        if (progress[kind] >= 1f && direction[kind] == 0)
            return mod;
        return gh.m(mod,
                layerBlockFor(kind, progress[kind]));
    }
    public static y11 decoratePlayer(y11 mod) {
        return decorate(mod, KIND_PLAYER);
    }
    public static y11 decorateQueue(y11 mod) {
        return decorate(mod, KIND_QUEUE);
    }
    public static y11 decorateLyrset(y11 mod) {
        return decorate(mod, KIND_LYRSET);
    }
    public static y11 decorateDownload(y11 mod) {
        return decorate(mod, KIND_DOWNLOAD);
    }

    // ---- close-handler wrapping ----
    private static final Map<Object, Map<Integer, ee0>> wrappers =
            Collections.synchronizedMap(
                    new WeakHashMap<Object, Map<Integer, ee0>>());

    /** Wrap a close/dismiss handler so the collapse
     *  morph is seen before the host unmounts the entry.
     *  Wrapper identity is cached per (handler, kind) so
     *  recomposition does not churn host parameters and
     *  the dialog's onDismiss + action share one guard. */
    public static ee0 wrapClose(final ee0 handler,
            final int kind) {
        if (handler == null || !valid(kind)) return handler;
        synchronized (wrappers) {
            Map<Integer, ee0> byKind = wrappers.get(handler);
            if (byKind == null) {
                byKind = new WeakHashMap<Integer, ee0>();
                wrappers.put(handler, byKind);
            }
            ee0 w = byKind.get(kind);
            if (w != null) return w;
            w = new ee0() {
                private boolean collapsing = false;
                public Object invoke() {
                    if (collapsing) return null;
                    if (progress[kind] <= 0f
                            && direction[kind] == 0) {
                        return handler.invoke();
                    }
                    collapsing = true;
                    beginClose(kind);
                    new Handler(Looper.getMainLooper())
                            .postDelayed(new Runnable() {
                        public void run() {
                            collapsing = false;
                            handler.invoke();
                        }
                    }, CLOSE_MS);
                    return null;
                }
            };
            byKind.put(kind, w);
            return w;
        }
    }
    public static ee0 wrapClosePlayer(ee0 h) {
        return wrapClose(h, KIND_PLAYER);
    }
    public static ee0 wrapCloseQueue(ee0 h) {
        return wrapClose(h, KIND_QUEUE);
    }
    public static ee0 wrapCloseLyrset(ee0 h) {
        return wrapClose(h, KIND_LYRSET);
    }
    public static ee0 wrapCloseDownload(ee0 h) {
        return wrapClose(h, KIND_DOWNLOAD);
    }
}
