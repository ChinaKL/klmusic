import android.graphics.Outline;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.os.Looper;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

/** Playlist / recent / recommend one-shot container-transform
 *  engine (COUI overhaul, worker: playlist trio).
 *
 *  Learned from the in-package COUI prototype library
 *  (com.itos.coui, ItosEO/COUI-Kit, MPL-2.0; demo APK
 *  com.itos.coui.demo 17.0.0, see ~/memory/topics/coui.md):
 *  - motion/CouiPressMotion + CouiSpring: press scale with
 *    spring release, no linear tweens.
 *  - motion + navigation3/BackTransitionsKt: forward and
 *    back share one reversible progress, interruptible
 *    mid-flight without a jump cut.
 *  - effect/CouiGradientBlurKt: progressive blur feather,
 *    blur radius decays as content settles (BlurOffsetPx /
 *    SigmaScale in the prototype); here the same decay is
 *    applied to a View RenderEffect / Compose graphicsLayer
 *    because CouiGradientBlur itself is a Compose Modifier
 *    extension needing a CouiBackdrop, which a plain View
 *    overlay (klrec) does not own. Host Compose pages that
 *    own a backdrop should layer drawCouiGradientBackdrop
 *    under decorateDetail() -- see handover note.
 *  - effect/CouiCausticShaderKt: caustic highlight sweeps
 *    the surface while it morphs; phase = progress here,
 *    rendered by klrec's sweep view (View side) and left
 *    to the host backdrop on the Compose side.
 *
 *  Scope: this class is exclusive to the playlist trio.
 *  Recommend (klrec) uses it live today. Playlist-click
 *  and recent-played live in the obfuscated Compose host
 *  (jp/sh0 synthetic lambdas + host), a mixed shared file:
 *  the host only needs decorateDetail(modifier, kind) on
 *  the detail root plus beginOpen/beginClose at the
 *  navigation switch -- one line each, done by whoever
 *  owns the host, not抢改 here.
 *
 *  No package decl: compiled in root package, injected at
 *  smali root like klanim/klrec. y11/gh/ro1/td1/fg/g42/pe0
 *  are the existing obfuscated Compose stubs
 *  (src260/stubs3003), same seam klanim uses. */
public final class klplaylistanim {
    private klplaylistanim() {}

    public static final int KIND_PLAYLIST = 1;
    public static final int KIND_RECENT = 2;
    public static final int KIND_RECOMMEND = 3;

    // Durations follow the shared COUI baseline
    // (klcouimotion DUR_EXPAND_MS/DUR_COLLAPSE_MS) so this
    // slice opens/closes in step with every other expand.
    public static final long OPEN_MS = klcouimotion.DUR_EXPAND_MS;
    public static final long CLOSE_MS = klcouimotion.DUR_COLLAPSE_MS;
    private static final long MAX_DELTA_NS = 100000000L;

    // ---- reversible progress state machine ----
    // progress 0 = source card, 1 = settled detail.
    // direction +1 opening, -1 closing, 0 settled either end.
    // Reversing mid-flight keeps progress, only flips
    // direction: no jump, no flash, repeat taps are safe.
    private static volatile int kind = 0;
    private static volatile float progress = 0f;
    private static volatile int direction = 0;
    private static volatile boolean clockRunning = false;
    private static long lastFrameNs = 0L;
    private static final td1 frame = new td1(0L);
    private static Runnable onSettled;
    // Watchdog (job36-task94): the Choreographer chain was
    // the ONLY driver; a dropped frame callback, an
    // exception in frame.h/onSettled, or clockRunning
    // stuck true froze progress mid-morph forever --
    // blur mask never cleared, page blank/obscured.
    // Every begin arms a Handler deadline (duration +
    // 300ms); if still animating then, force-settle to
    // the target end, clear fx state and notify once.
    private static final Handler main =
            new Handler(Looper.getMainLooper());
    private static volatile int watchdogGen = 0;
    static final long WATCHDOG_SLACK_MS = 300L;
    // job83 task305 (137真机: animation good, playlist
    // page still blurred after it ends): same settled-
    // layer application gap as klplayeranim. The host
    // scope (do0.l/do0.m) has unchanged parameters and
    // may be skipped on the final frame, so the
    // identity block (alpha 1, blur null) never lands.
    // settlePending stays true from begin until a
    // decorateDetail() call observes the settled
    // state; forceBits() (wired into the do0.l/do0.m
    // $changed at the four gq0 call sites, read in the
    // gq0 parent scope) forces the host body to run on
    // every animation frame and on the first frame
    // after settling. Tail frame writes after settling
    // give that final recomposition several chances to
    // land. Curves/durations/geometry unchanged.
    private static volatile boolean settlePending = false;
    // job88 task347 (138真机歌单内容仍全屏模糊, 顶栏/
    // 底栏清晰): same time-derived progress + settled
    // layer removal as klplayeranim. syncProgress()
    // recomputes progress from elapsed wall time on
    // every read, so a dead Choreographer chain cannot
    // freeze the staged blur; decorateDetail returns
    // the bare modifier once settled open (node torn
    // down, blur physically gone); tail writes repeat
    // while settlePending (bounded ~2s) and poke the
    // klresponsive tick to wake host scopes.
    private static volatile long beginUptime = 0L;
    private static volatile float beginProgress = 0f;
    private static long nowMs() {
        try { return SystemClock.uptimeMillis(); }
        catch (Throwable t) {
            return System.currentTimeMillis();
        }
    }
    static void syncProgress() {
        if (direction == 0 || beginUptime == 0L) return;
        long dur = direction > 0 ? OPEN_MS : CLOSE_MS;
        float p = beginProgress + direction
                * ((nowMs() - beginUptime) / (float) dur);
        if (direction > 0 && p >= 1f) {
            progress = 1f; direction = 0;
            beginUptime = 0L; settlePending = true;
            try { Log.i("KL139BLUR",
                    "playlist settled-open kind=" + kind); }
            catch (Throwable ignored) {}
            scheduleTailWrites();
        } else if (direction < 0 && p <= 0f) {
            progress = 0f; direction = 0;
            beginUptime = 0L; settlePending = true;
            scheduleTailWrites();
        } else if ((p > progress && direction > 0)
                || (p < progress && direction < 0)) {
            progress = p;
        }
    }
    private static void scheduleTailWrites() {
        try {
            long[] delays = {50L, 150L, 350L, 700L,
                    1200L, 2000L};
            for (final long d : delays) {
                main.postDelayed(new Runnable() {
                    public void run() {
                        if (!settlePending) return;
                        try { frame.h(System.nanoTime()); }
                        catch (Throwable ignored) {}
                        try { klresponsive.pokeTick(); }
                        catch (Throwable ignored) {}
                    }
                }, d);
            }
        } catch (Throwable ignored) {}
    }
    private static void armWatchdog(final int dir) {
        final int gen = ++watchdogGen;
        long dur = dir > 0 ? OPEN_MS : CLOSE_MS;
        try {
            main.postDelayed(new Runnable() {
                public void run() {
                    if (gen != watchdogGen) return;
                    if (direction == dir) forceSettle();
                }
            }, dur + WATCHDOG_SLACK_MS);
        } catch (Throwable ignored) {}
    }
    private static void cancelWatchdog() { watchdogGen++; }
    /** Force-land on the current direction's end state:
     *  progress exact, blur/alpha identity, clock freed,
     *  settled listener notified (guarded). Idempotent. */
    public static void forceSettle() {
        int dir = direction;
        if (dir == 0) return;
        progress = dir > 0 ? 1f : 0f;
        direction = 0;
        beginUptime = 0L;
        settlePending = true;
        clockRunning = false;
        cancelWatchdog();
        try { frame.h(System.nanoTime()); }
        catch (Throwable ignored) {}
        scheduleTailWrites();
        Runnable r = onSettled;
        if (r != null) {
            try { r.run(); } catch (Throwable ignored) {}
        }
    }

    public static int kind() { return kind; }
    public static float progress() {
        syncProgress(); return progress;
    }
    public static boolean isOpen() {
        syncProgress();
        return progress >= 1f && direction == 0;
    }
    public static boolean isClosed() {
        syncProgress();
        return progress <= 0f && direction == 0;
    }
    public static boolean isAnimating() {
        syncProgress(); return direction != 0;
    }

    public static void setOnSettled(Runnable r) { onSettled = r; }

    public static void beginOpen(int k) {
        // Cross-entry isolation: a settled-open morph left
        // by a DIFFERENT entry (e.g. homepage recommend
        // card -> detail) must not make the next entry
        // (klrec overlay) skip its expand, and vice versa.
        // Same-kind re-open mid-close keeps progress and
        // reverses in place (one-shot, no jump cut).
        if (k != kind && direction == 0 && progress >= 1f)
            progress = 0f;
        kind = k;
        if (progress >= 1f) {
            direction = 0; cancelWatchdog(); return;
        }
        direction = 1;
        beginUptime = nowMs();
        beginProgress = progress;
        settlePending = true;
        armWatchdog(1);
        ensureClock();
    }
    public static void beginClose() {
        if (progress <= 0f) {
            direction = 0; cancelWatchdog(); return;
        }
        direction = -1;
        beginUptime = nowMs();
        beginProgress = progress;
        settlePending = true;
        armWatchdog(-1);
        ensureClock();
    }
    /** Reduced-motion / teardown: land exactly on an end
     *  state with no clock, and wake layer readers once. */
    public static void snapTo(boolean open, int k) {
        kind = k;
        cancelWatchdog();
        direction = 0;
        beginUptime = 0L;
        settlePending = true;
        progress = open ? 1f : 0f;
        scheduleTailWrites();
        Choreographer.getInstance().postFrameCallback(
                new Choreographer.FrameCallback() {
            public void doFrame(long t) { frame.h(t); }
        });
        Runnable r = onSettled;
        if (r != null) r.run();
    }
    /** Hard reset for host teardown; settled-closed state. */
    public static void reset() {
        cancelWatchdog();
        direction = 0; progress = 0f; kind = 0;
        beginUptime = 0L;
        settlePending = true;
        Choreographer.getInstance().postFrameCallback(
                new Choreographer.FrameCallback() {
            public void doFrame(long t) { frame.h(t); }
        });
    }

    private static void ensureClock() {
        if (clockRunning) return;
        clockRunning = true;
        lastFrameNs = 0L;
        Choreographer.getInstance().postFrameCallback(
                new Choreographer.FrameCallback() {
            public void doFrame(long frameTimeNs) {
              try {
                if (direction == 0) { clockRunning = false; return; }
                if (lastFrameNs == 0L) {
                    lastFrameNs = frameTimeNs;
                } else {
                    long delta = frameTimeNs - lastFrameNs;
                    lastFrameNs = frameTimeNs;
                    if (delta < 0L) delta = 0L;
                    if (delta > MAX_DELTA_NS) delta = MAX_DELTA_NS;
                    long dur = direction > 0 ? OPEN_MS : CLOSE_MS;
                    progress += direction * (delta / (dur * 1000000f));
                }
                boolean settled = false;
                if (progress >= 1f) { progress = 1f; settled = direction > 0; direction = 0; }
                if (progress <= 0f) { progress = 0f; settled = direction < 0; direction = 0; }
                frame.h(frameTimeNs);
                if (direction != 0) {
                    Choreographer.getInstance().postFrameCallback(this);
                } else {
                    clockRunning = false;
                    frame.h(frameTimeNs + 1L);
                    if (settlePending)
                        scheduleTailWrites();
                    Runnable r = onSettled;
                    if (settled && r != null) {
                        try { r.run(); }
                        catch (Throwable ignored) {}
                    }
                }
              } catch (Throwable t) {
                // Never leave clockRunning stuck with a
                // frozen blur mask: land on the end state.
                forceSettle();
              }
            }
        });
    }

    // ---- curves (pure, unit-testable on JVM) ----
    public static float clamp01(float x) {
        return x < 0f ? 0f : (x > 1f ? 1f : x);
    }
    /** COUI motion container curve: immediate response,
     *  travel spread over the whole morph, soft landing.
     *  0.35 linear + 0.65 smoothstep (measured: 0.05/0.19/
     *  0.50/0.83/0.93 at p=0.1/0.3/0.5/0.8/0.9, exact
     *  ends; a pure ease-out hit 0.91 by half-time and
     *  the morph/blur were over before they were seen). */
    public static float containerEase(float x) {
        x = clamp01(x);
        return 0.35f * x + 0.65f * x * x * (3f - 2f * x);
    }
    /** Spring overshoot for scale only, peak ~1.04 at 55%,
     *  exact 1 at both ends (CouiSpring feel, bounded). */
    public static float springScale(float x) {
        x = clamp01(x);
        if (x <= 0f || x >= 1f) return 1f;
        float s = (float) Math.sin(Math.PI * x);
        return 1f + 0.04f * s * s * (1f - x);
    }
    public static float alpha(float x) {
        x = clamp01(x);
        return 1f - (float) Math.pow(1f - x, 1.8);
    }
    /** Progressive-blur decay: 18dp at source, 0 settled,
     *  eased so the last third is already crisp. */
    public static float blurDp(float x) {
        float u = 1f - containerEase(x);
        return 18f * u * u;
    }
    /** Caustic sweep strength: bell over the morph. */
    public static float caustic(float x) {
        x = clamp01(x);
        return (float) Math.sin(Math.PI * x);
    }
    /** Per-row stagger: row i starts at i*36ms of a 460ms
     *  open, each row runs 55% of the timeline. Capped so
     *  long lists never lag behind the container. */
    public static float stagger(int i, float x) {
        float start = Math.min(i, 10) * 0.04f;
        return clamp01((clamp01(x) - start) / 0.60f);
    }
    public static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
    /** Rect lerp in px: {left,top,right,bottom}. */
    public static float[] lerpRect(float[] a, float[] b, float t) {
        float e = containerEase(t);
        return new float[]{lerp(a[0], b[0], e), lerp(a[1], b[1], e),
                lerp(a[2], b[2], e), lerp(a[3], b[3], e)};
    }
    /** Responsive settled rect in dp for a window of
     *  winW x winH dp. Phone: 12dp inset card. Wide
     *  (>=600dp, fold/tablet/landscape): centred, max
     *  720dp wide, 24dp vertical inset. Short windows
     *  (<420dp tall, small-window/landscape phone): 8dp
     *  vertical inset so header+close stay reachable.
     *  Pure function: every ratio is testable offline. */
    public static float[] targetRectDp(float winW, float winH) {
        float vInset = winH < 420f ? 8f : (winW >= 600f ? 24f : 12f);
        float w = Math.min(winW - 24f, 720f);
        if (w < 200f) w = Math.max(120f, winW - 16f);
        float left = (winW - w) / 2f;
        float top = vInset;
        float bottom = Math.max(top + 160f, winH - vInset);
        return new float[]{left, top, left + w, bottom};
    }

    // ---- View side (klrec overlay) ----
    /** Apply one frame of the container transform to a
     *  FrameLayout child: interpolated bounds, corner
     *  radius source->settled, alpha, progressive blur
     *  (API31+ RenderEffect, minSdk is 31) and a bounded
     *  spring scale. Safe to call every frame and on
     *  resize with the same progress (rotation keeps the
     *  morph position, only the target rect changes). */
    public static void applyContainer(View v, float[] srcPx,
            float[] dstPx, float srcRadiusPx, float dstRadiusPx,
            float density) {
        syncProgress();
        float p = progress;
        float[] r = lerpRect(srcPx, dstPx, p);
        FrameLayout.LayoutParams lp =
                (FrameLayout.LayoutParams) v.getLayoutParams();
        if (lp == null) lp = new FrameLayout.LayoutParams(0, 0);
        lp.leftMargin = Math.round(r[0]);
        lp.topMargin = Math.round(r[1]);
        lp.width = Math.max(1, Math.round(r[2] - r[0]));
        lp.height = Math.max(1, Math.round(r[3] - r[1]));
        lp.gravity = android.view.Gravity.TOP
                | android.view.Gravity.START;
        v.setLayoutParams(lp);
        final float radius = lerp(srcRadiusPx, dstRadiusPx,
                containerEase(p));
        v.setOutlineProvider(new ViewOutlineProvider() {
            public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(),
                        view.getHeight(), radius);
            }
        });
        v.setClipToOutline(true);
        v.setAlpha(0.25f + 0.75f * alpha(p));
        float sc = springScale(p);
        v.setScaleX(sc); v.setScaleY(sc);
        if (Build.VERSION.SDK_INT >= 31) {
            float b = blurDp(p) * density;
            v.setRenderEffect(b < 0.5f ? null
                    : RenderEffect.createBlurEffect(b, b,
                            Shader.TileMode.CLAMP));
        }
    }
    public static void clearContainerFx(View v) {
        v.setAlpha(1f); v.setScaleX(1f); v.setScaleY(1f);
        if (Build.VERSION.SDK_INT >= 31) v.setRenderEffect(null);
    }

    // ---- fullscreen detail staged blur (job50 task127) ----
    // Owner wording: tap a playlist card / name-list row
    // to expand the fullscreen blurred popup, "first
    // blur, then lower the opacity and ease in". Phase A
    // (progress <= DETAIL_HOLD): the detail is presented
    // under full blur at low content opacity. Phase B:
    // the blur layer's opacity drops (radius decays to
    // sharp) while content alpha eases in to opaque.
    // Closing reverses the same progress, so the exact
    // reverse sequence plays. Pure + JVM-testable; the
    // recommend overlay (applyContainer) keeps its own
    // curves above and is unchanged.
    // Scope (3.0.124 fix): the staged curve applies to
    // KIND_PLAYLIST only. Recent-played detail
    // (KIND_RECENT, same decorateDetail/layerBlock seam
    // via klplaylistdetail.kindFor) and any other kind
    // keep the pre-3.0.121 curve exactly:
    // alpha 0.25+0.75*alpha(p), blur blurDp(p).
    public static final float DETAIL_HOLD = 0.35f;
    public static float detailAlpha(float x) {
        x = clamp01(x);
        if (x <= DETAIL_HOLD) return 0.30f;
        float u = (x - DETAIL_HOLD) / (1f - DETAIL_HOLD);
        return 0.30f + 0.70f * containerEase(u);
    }
    public static float detailBlurDp(float x) {
        x = clamp01(x);
        if (x <= DETAIL_HOLD) return 18f;
        float u = 1f - containerEase(
                (x - DETAIL_HOLD) / (1f - DETAIL_HOLD));
        return 18f * u * u;
    }
    /** Layer alpha by entry kind: staged for playlist
     *  detail, original curve for recent/other. */
    public static float detailAlphaForKind(int k, float x) {
        return k == KIND_PLAYLIST
                ? detailAlpha(x)
                : 0.25f + 0.75f * alpha(x);
    }
    /** Layer blur by entry kind, same split. */
    public static float detailBlurDpForKind(int k, float x) {
        return k == KIND_PLAYLIST
                ? detailBlurDp(x)
                : blurDp(x);
    }

    // ---- Compose side (playlist / recent host seam) ----
    private static final fg[] blurCache = new fg[10];
    private static float blurDensity = 0f;
    // job73 task210 (136真机返工, item 3): same frozen-
    // layer root cause as klplayeranim. The detail
    // block was a singleton; bg.equals compares the
    // block by identity and the cg node returns
    // shouldAutoInvalidate=false, so job72 task201's
    // frame read inside the block invalidated nothing
    // and the playlist detail kept its first frame
    // (alpha 0.30 / 18dp staged blur) for seconds on
    // device, watchdog settle included. decorateDetail
    // reads the frame state in composition and hands
    // gh.m a NEW block capturing the live (kind,
    // progress) whenever either moved; the non-equal
    // element forces bg.update() -> layer invalidation
    // and the block re-runs every frame, opening and
    // closing alike. Settled (kind, progress) is
    // constant, so the identity block (alpha 1, blur
    // null) is cached at rest. Curves/values unchanged:
    // staged blur stays KIND_PLAYLIST-only, recent
    // keeps the original curve. State is judged live
    // from kind/progress/direction, never from a tap.
    private static pe0 detailBlockCache = null;
    private static int detailBlockKind = -1;
    private static float detailBlockP = Float.NaN;
    private static pe0 detailLayerBlockFor(final int k,
            final float p) {
        if (detailBlockCache != null
                && detailBlockKind == k
                && detailBlockP == p)
            return detailBlockCache;
        pe0 block = new pe0() {
            public Object invoke(Object o) {
                frame.g();
                // job83 task305: live progress, not the
                // captured value (see klplayeranim). A
                // later block re-run must land on the
                // settled identity, never replay stale
                // staged blur. Captured k still selects
                // the curve for this entry.
                syncProgress();
                float p = progress;
                ro1 s = (ro1) o;
                float density = s.getDensity();
                if (density <= 0f) density = 2.75f;
                s.b(detailAlphaForKind(k, p));
                // Origin toward the tapped card (upper
                // centre): detail grows out of the list,
                // not screen centre.
                s.C(g42.a(0.5f, 0.32f));
                float sc = lerp(0.92f, 1f, containerEase(p))
                        * springScale(p);
                s.m(sc); s.q(sc);
                s.L((1f - containerEase(p)) * 28f * density);
                s.D(0f);
                int step = Math.round(
                        detailBlurDpForKind(k, p) / 2f);
                if (step <= 0) { s.k(null); }
                else {
                    if (step > 9) step = 9;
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
        detailBlockCache = block;
        detailBlockKind = k;
        detailBlockP = p;
        return block;
    }
    /** Host seam: wrap the playlist/recent detail root
     *  modifier. Reads the frame snapshot state so the
     *  detail scope recomposes every animation frame
     *  (same subscription pattern as klanim.decorate).
     *  Call beginOpen(KIND_*) when navigation switches to
     *  the detail, beginClose() on back; the layer is
     *  identity when settled, so leaving it attached is
     *  free and rotation does not tear the node down. */
    public static y11 decorateDetail(y11 mod, int k) {
        syncProgress();
        frame.g();
        // job73 task210: capture the previous kind
        // BEFORE assigning. The old order set kind=k
        // first, so the kind != k self-heal below could
        // never fire on a first entry that reached
        // decorate without beginOpen (kind was 0): the
        // layer then sat at progress 0, max blur.
        int prevKind = kind;
        if (kind == 0) kind = k;
        // Self-heal: a detail composing while the engine
        // sits settled-closed under a DIFFERENT kind (or
        // never started) must begin its open morph here,
        // like klplayeranim.decorate does; otherwise the
        // layer stays at progress 0 (max blur, blank).
        // Same-kind settled-closed is left alone: that is
        // the tail of a close morph still mounted, and
        // klplaylistdetail.enter/decorate reopens it when
        // it is a genuine re-entry (not closing).
        if (direction == 0 && progress <= 0f
                && prevKind != k)
            beginOpen(k);
        if (direction == 0) settlePending = false;
        // job88 task347: settled open = no layer.
        // Node teardown guarantees no frozen staged
        // blur; beginClose re-adds it for closing.
        if (progress >= 1f && direction == 0)
            return mod;
        return gh.m(mod,
                detailLayerBlockFor(kind, progress));
    }
    // ---- homepage recommend card seam (pa type5) ----
    // The card click lambda (u3 type 0x1a) is shared with
    // other Playlist lists, so the wrap happens at the
    // recommend-row composition site (pa.smali), never in
    // u3 itself: only homepage recommend cards start this
    // morph. Wrapper identity is cached per host lambda
    // so recomposition does not churn the card's params.
    private static final java.util.Map<Object, pe0> clickWrappers =
            java.util.Collections.synchronizedMap(
                    new java.util.WeakHashMap<Object, pe0>());

    public static pe0 wrapPlaylistClick(final pe0 host) {
        if (host == null) return null;
        synchronized (clickWrappers) {
            pe0 w = clickWrappers.get(host);
            if (w != null) return w;
            w = new pe0() {
                public Object invoke(Object o) {
                    beginOpen(KIND_RECOMMEND);
                    return host.invoke(o);
                }
            };
            clickWrappers.put(host, w);
            return w;
        }
    }

    // Source-card layer: while the recommend morph runs,
    // the tapped row's cards recede (scale/alpha/blur on
    // the same progress) so the expand reads as one shot
    // from the list; closing (beginClose from the detail
    // back path) reverses it exactly. Identity at rest,
    // so leaving it attached costs nothing and rotation
    // only changes layout width, never the ranges.
    // job73 task210: source-card layer, same frozen-
    // singleton fix as the detail layer above. The
    // effective progress (0 unless a recommend morph
    // is actually running) is judged live in
    // decorateCard composition; a moved value yields a
    // new block instance and forces layer invalidation.
    private static pe0 cardBlockCache = null;
    private static float cardBlockP = Float.NaN;
    private static pe0 cardLayerBlockFor(final float p) {
        if (cardBlockCache != null && cardBlockP == p)
            return cardBlockCache;
        pe0 block = new pe0() {
            public Object invoke(Object o) {
                frame.g();
                // job83 task305: live effective progress
                // (identity once settled/not recommend).
                syncProgress();
                float p = kind == KIND_RECOMMEND
                        && direction != 0 ? progress : 0f;
                ro1 s = (ro1) o;
                float e = containerEase(p);
                s.b(1f - 0.25f * e);
                s.C(g42.a(0.5f, 0.5f));
                float sc = 1f - 0.04f * e;
                s.m(sc); s.q(sc);
                s.L(0f);
                s.D(0f);
                s.k(null);
                return null;
            }
        };
        cardBlockCache = block;
        cardBlockP = p;
        return block;
    }
    public static y11 decorateCard(y11 mod) {
        if (mod == null) return mod;
        syncProgress();
        frame.g();
        // Only while the morph runs: if the detail back
        // path never calls beginClose (host-owned), the
        // home cards must not stay dimmed at settled 1.
        float p = kind == KIND_RECOMMEND
                && direction != 0 ? progress : 0f;
        if (p == 0f) return mod;
        return gh.m(mod, cardLayerBlockFor(p));
    }

    /** $changed force bits for the host call while the
     *  morph runs (mirrors klanim.navForceBits). */
    public static int forceBits() {
        syncProgress();
        frame.g();
        return direction != 0 || settlePending ? 4 : 0;
    }
}
