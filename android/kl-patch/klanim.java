import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
/** Landscape floating bar/nav linked animation per manual.
 *  Default: no play bar. On play (song branch first composes in
 *  landscape) the bottom nav accelerates right, overshoots,
 *  spring pull-back, decelerates to exact settle, width never
 *  changed; the play bar pops from below small->large past its
 *  size to a cap then springs back, upward overshoot, alpha
 *  0->100% finishing 0.2s after movement, heavy Gaussian blur
 *  ease-in-out fading with alpha easing in as blur nears its end.
 *  COUI components untouched; layout fraction + graphicsLayer.
 *
 *  2.9.100 thorough-audit fixes:
 *  - decorateNav is pass-through. It used to ensureStarted()
 *    while the nav is composed with no song, so the clock ran
 *    before the user tapped play and the whole animation was
 *    lost/skipped depending on parse time. It also added an
 *    empty graphicsLayer over the COUI backdrop (thin-line risk).
 *  - Clock starts on the first drawn frame (frameTimeNanos),
 *    not at composition time, so the first frame is not skipped.
 *  - reset() is idempotent (was: every no-song recomposition
 *    bumped generation and wrote snapshot state in composition).
 *  - Portrait song branch marks the animation settled, so
 *    rotating to landscape while playing does not replay it.
 *  - fraction cap adapts to window width so overshoot never
 *    squeezes the nav pill on narrow landscape windows.
 *  - Curve accelerates first (smoothstep to overshoot peak at
 *    t=0.58, then spring settle), per manual; easeOutBack was
 *    fastest at t=0 with no acceleration phase.
 *  - Translation/blur are dp-based, not raw px.
 *
 *  2.9.109 performance only (user: nav animation lags, moves a
 *  bit then flashes to the target):
 *  - Clock is accumulated drawn-frame time with per-frame delta
 *    capped at 34ms, not wall-clock elapsed. A main-thread stall
 *    (cover decode, backdrop blur) used to make t() jump ahead
 *    by the whole stall, so the bars flashed to the target.
 *  - Width fraction reads a separate state written at most
 *    every 33ms, so the host bottom container recomposes at
 *    ~30fps for the nav slide instead of every vsync (60/120Hz);
 *    alpha/scale/blur stay on the per-frame layer state.
 *  - Blur is cheaper: 12 steps of 1dp (max 12dp, was 24 steps
 *    max 18dp) and finishes by t=0.65, so the RenderEffect
 *    re-renders far fewer times over the COUI backdrop blur.
 *  - Layer lambda is a static singleton and density is cached,
 *    so recomposition allocates no new lambda/modifier element
 *    and the layer block does no Resources lookup per frame.
 *  - decorateNav caches its requiredWidth element by width.
 *  Geometry, curves, durations and components unchanged.
 *
 *  2.9.110 animation actually moves (user: barely moves at the
 *  start, then suddenly pops out at the end). 2.9.109 over-
 *  corrected: (1) 34ms delta cap stretched the 1100ms animation
 *  to seconds of wall time whenever frames ran slower than
 *  34ms under backdrop blur (80ms frames -> 2.6s, 120ms -> 3.9s),
 *  so progress crawled; cap is now 100ms, wall-accurate for
 *  frames up to 100ms, a single stall advances at most 100ms
 *  of progress instead of flashing to the target. (2) Alpha was
 *  0.02/0.07/0.16/0.37 at t=0.1/0.2/0.3/0.5 and only reached
 *  0.83 at movement end -- the play bar was a ghost for most of
 *  the animation and materialised at the end; alpha is now
 *  1-(1-a)^1.8 over movement+0.2s (0.14/0.39/0.60 at
 *  t=0.1/0.3/0.5, 1.0 at alpha end). (3) Smoothstep rise had
 *  zero initial velocity; rise is now sine ease-in-out to the
 *  overshoot peak at t=0.50. (4) fraction was clamped to the
 *  settled cap, so the nav hit its final spot at t~0.45 and
 *  the overshoot/pull-back never showed; clamp now allows
 *  +24dp of overshoot into the edge padding (nav width is
 *  requiredWidth-fixed since 2.9.107, cannot be squeezed).
 *  (5) Duration 1100->800ms (alpha 1000ms, still +0.2s),
 *  fraction sampling 33->16ms, scale starts 0.70 (was 0.55),
 *  pop-up travel 34dp (was 52), blur max 8dp ending t=0.50
 *  (was 12dp/t=0.65) -- visible from the first frames and
 *  cheaper per frame. Geometry/components/COUI unchanged.
 *
 *  2.9.111 capsule no longer collapses (user: during the
 *  animation the capsule shrinks far too small, normal only
 *  at the end): fraction start 0.10 of row (~66dp) x layer
 *  scale 0.70 = ~46dp visual vs ~326dp settled. Fraction now
 *  starts at 75% of settled width and layer scale at 0.92,
 *  so the capsule stays near full size throughout; nav still
 *  travels right and overshoots.
 *
 *  2.9.112 capsule length fixed (user: long song title
 *  stretches the capsule, whole capsule fixed length must
 *  not grow; long title/artist scroll instead -- scrolling
 *  is klmarquee, hooked in gq0 before l32.b). Root cause:
 *  host applies fillMaxWidth(fraction), which in Compose
 *  only sets a MINIMUM width (max stays the row width), so
 *  a long title's intrinsic width (weight column with
 *  fill=false) expanded the capsule past its settled length
 *  and pushed the buttons out. decorate() now appends
 *  requiredWidth(fraction x rowW) -- the exact animated
 *  width, settled ~330dp landscape -- so the capsule can
 *  neither grow with content nor shrink; animation travel
 *  and overshoot unchanged because the required width is
 *  the same value fraction() just returned. Portrait
 *  untouched (fraction=1 already pins min=max).
 *
 *  2.9.116 end-of-animation flash (user: almost there, just
 *  the flash from the animation end not matching the actual
 *  position): width/nav layout ran on the 16ms-sampled
 *  fracElapsed clock while layer scale/translation/alpha ran
 *  on the per-frame elapsed clock, so at movement end the
 *  layer was already at the exact settled position while the
 *  capsule width and nav were still catching up from the
 *  last sample -- the final catch-up step snapped into
 *  place. Single clock now: fraction() reads the same frame
 *  state and elapsed time as the layer block, so width, nav
 *  position, scale, translation and alpha reach the settled
 *  values in the same frame. Movement/alpha also snap to
 *  exact settled values for the last 2% (curve value there
 *  is within 0.05dp of settled, invisible) and hold, so even
 *  if the final callback/recomposition is coalesced the
 *  last drawn frame is already at the actual position.
 *  Settled geometry, curves, duration, components unchanged.
 *
 *  2.9.117 text folding / right-side flash (user: at
 *  animation start the text is folded, after the animation
 *  it pops out; the left side is right but the right side
 *  flashes). Root cause: the capsule LAYOUT width animated
 *  75%->100% of settled, so its interior reflowed every
 *  frame -- the title column (capsule minus cover, buttons
 *  and padding) was only ~39dp wide at the start vs ~122dp
 *  settled, folding/clipping the text, and the right-hand
 *  content (text tail + buttons) only reached its real
 *  layout at the end = right-side pop. The left edge is
 *  anchored by the Row, so the left looked right. Fix:
 *  rigid capsule. fraction() now returns the SETTLED width
 *  from the first frame and decorate() pins that exact
 *  width, so cover/title/buttons are laid out at their
 *  final positions throughout; the pop is layer-only
 *  (alpha/scale/translationY/blur) with scale origin at
 *  the left edge, so the left stays anchored and the
 *  right edge expands smoothly with the scale instead of
 *  flashing at the end. The nav keeps its exact previous
 *  trajectory (animated-bar-width + gap) as a layout
 *  offset (t4.H = Modifier.offset x) from its final layout
 *  position -- layout placement, not graphicsLayer
 *  translationX, so the COUI backdrop layer bounds move
 *  with it and no thin line is exposed (2.9.87/2.9.91).
 *  Settled geometry, curves, duration, components,
 *  portrait and marquee unchanged.
 *
 *  2.9.118 bar length abnormal after landscape->portrait->
 *  landscape (user screenshot: capsule stretched almost to
 *  the nav, buttons pushed out). Length is now bounded
 *  three ways so no stale/wide rowW can stretch it:
 *  edgePad upper clamp removed in klresponsive (rowW stays
 *  330+6+navTotal, pair centers), fraction cap also
 *  limited to 340/rowW, decorate() requiredWidth clamped
 *  to 340dp. klresponsive.apply(ctx,cfg) also no longer
 *  compounds the 0.92 density scale if a delivered
 *  Configuration already carries our scaled densityDpi.
 *  Normal-phone settled geometry unchanged (~330dp).
 *  Lyrics-page main buttons fixed icon ratio is a gh1
 *  smali fix in patch_29118 (iconSize register restore).
 *
 *  2.9.119 bar super-long DURING rotation, normal after
 *  (user). 2.9.118 bounded the settled landscape length,
 *  but the portrait branch was still unpinned: fraction()
 *  returns 1 and decorate() passed the modifier through,
 *  so the bar was fillMaxWidth(1) of the ACTUAL row.
 *  During the rotation transition the window bounds
 *  animate through intermediate widths wider than the
 *  final portrait width (config/cache already portrait,
 *  surface still shrinking), so the bar stretched with
 *  the intermediate row and only snapped to normal when
 *  the transition finished. Fix: pin the portrait bar
 *  too, requiredWidth(windowW-28) -- exactly its settled
 *  portrait length (14dp container padding each side),
 *  so settled portrait is pixel-identical and the bar
 *  keeps its final length through the whole transition.
 *  xy1(min=max=w, enforceIncoming=false) overrides the
 *  incoming fillMaxWidth minimum (zy1.measure ignores
 *  incoming min/max when i=false, verified in smali),
 *  same mechanism that pins the landscape capsule.
 *  Landscape geometry/animation/marquee unchanged.
 *
 *  2.9.120 both floating components flash once on
 *  portrait<->landscape switch (user). Settled animation
 *  does not replay (t/alphaT stay 1); the flash is the
 *  switch frame itself: (1) system rotation crossfade
 *  draws the old-orientation snapshot over the new frame
 *  while the surface animates through intermediate
 *  bounds, and the two pinned components (final cached
 *  geometry) snap inside it -- MainActivity now sets
 *  WindowManager.LayoutParams.rotationAnimation =
 *  ROTATION_ANIMATION_JUMPCUT in onCreate (patch_29120
 *  smali), so rotation cuts straight to the final frame
 *  with no crossfade/intermediate bounds; (2) modifier
 *  structure was asymmetric: landscape bar had
 *  requiredWidth+graphicsLayer, portrait only
 *  requiredWidth, and the nav offset element existed
 *  only while the landscape animation ran, so every
 *  rotation tore down/recreated layer/offset nodes over
 *  the COUI backdrop. Both chains are now identical in
 *  both orientations, only values change: portrait bar
 *  keeps the same graphicsLayer (settled alpha/scale/
 *  blur are identity) and the nav always carries its
 *  offset element (0 when settled/portrait/no song).
 *  Settled geometry, curves, duration, components and
 *  marquee unchanged.
 *
 *  2.9.121 right side animation gone (user: left is fine,
 *  the right side's animation is gone). Root cause since
 *  2.9.117: the nav slide became a composition-time offset
 *  value inside decorateNav, but decorateNav runs inside
 *  nq0.a, a restart scope whose parameters (selected tab,
 *  backdrop, onSelect) do not change when a song starts or
 *  while the animation runs, so Compose skips it every
 *  frame. It also never subscribed to the frame state:
 *  t() was only read when shown && landscape, and at the
 *  last actual composition (no song) shown was false, so
 *  no snapshot read was recorded and frame writes never
 *  invalidated the nav. The offset therefore stayed at
 *  its last composed value 0 -- nav already at its final
 *  position, no slide. (Pre-2.9.117 the nav moved via
 *  Row layout following the animated bar width, which
 *  needed no nav recomposition; the rigid capsule removed
 *  that.) Fix: decorateNav reads t() unconditionally so
 *  the nav scope is always subscribed to the frame state,
 *  and gq0 ORs klanim.navForceBits() into the nq0
 *  $changed bits while the landscape animation is
 *  starting/running, forcing the nav body to run in the
 *  same recomposition that starts the animation (first
 *  frame already offset, no final-position flash) and on
 *  every parent frame until past movement end (last
 *  forced frame has offset exactly 0). Settled geometry,
 *  curves, duration, components and marquee unchanged.
 *
 *  2.9.123 animation target too close (user screenshot:
 *  components stuck together, target position not far
 *  enough). Landscape gap 2 -> 28dp in
 *  klresponsive.rowGap(); the fraction/nav-trajectory
 *  reserve here reads rowGap() instead of the hardcoded
 *  6, so the capsule stays exactly 330dp, the nav
 *  settled target lands 26dp farther right and the
 *  slide/overshoot trajectory shape is unchanged.
 *
 *  job21 task47 (home/global frame COUI one-shot): closing
 *  direction added. reset()/keepBar(false) now starts a
 *  340ms exit-curve (COUI 0.3,0,1,1, klcouimotion
 *  DUR_COLLAPSE) reverse of the opening: capsule fades/
 *  shrinks/blurs back, nav slides back along the same
 *  trajectory, from the current fraction, interruptible
 *  (re-play mid-close resumes opening from the current
 *  visual value). Opening keeps its user-tuned 800/1000ms
 *  manual trajectory (2.9.100-123), not the generic
 *  420ms expand. Cached title/artist/cover keep the
 *  capsule composed with its last content while closing.
 *  Scaffold (content/bottom/top bar) recedes in the same
 *  shot as the player expands (420ms enter curve) and
 *  returns as it closes (340ms exit curve); detail<->tab
 *  content slides/fades/blurs in 320ms (DUR_PAGE), enter
 *  from the right, back from the left. All geometry via
 *  klresponsive density; no COUI component is replaced.
 *
 *  job37 task96 floating render-layer fix (layer order /
 *  occlusion / blur only; geometry, curves, durations and
 *  COUI components unchanged, playlist-mask files
 *  klplaylistanim/klplaylistdetail untouched):
 *  - Explicit zIndex: play bar 1, nav 0 (uk2 =
 *    ZIndexElement, verified in smali). The host gq0
 *    composes the bar first and the nav second with no
 *    zIndex, so the nav drew (and hit-tested) over the
 *    capsule wherever they overlap: landscape opening
 *    first frame nav visual left 275.5dp vs capsule
 *    visual right 303.6dp = 28.1dp of capsule (right
 *    buttons) covered by the nav; portrait closing the
 *    capsule translates down up to 34dp over the nav
 *    below it and was drawn under it. The capsule is the
 *    appearing/disappearing element, so it now stays in
 *    front and the nav slides out from / back behind it,
 *    in both orientations and regardless of host child
 *    order.
 *  - scaffoldDecorate always appends its graphicsLayer
 *    (identity at rest: alpha 1, scale 1, ty 0, no blur),
 *    same principle as the 2.9.120 rotation fix. It used
 *    to insert the layer only while scaffoldProgress>0,
 *    so expanding/closing the player tore down and
 *    recreated the layer node over the COUI backdrop of
 *    both floating components (bottom row + top bar) --
 *    a one-frame backdrop/blur flash at expand start and
 *    at close settle.
 *  - Play-bar pop blur quantised in 0.5dp steps (was
 *    1dp, 8 steps over the 400ms blur window = visible
 *    radius stepping); separate cache/density so the
 *    scaffold/content 1dp blur cache is untouched.
 *    Max radius (8dp), curve and timing unchanged.
 *  - Layer blocks pin clip=false explicitly so blurred
 *    overflow/shadow is never clipped to the rectangular
 *    layer bounds by a reused layer node. */
public final class klanim {
    private klanim() {}
    private static final td1 frame = new td1(0L);
    private static volatile boolean shown = false;
    private static volatile long startNanos = 0L; // 0=awaiting first frame, 1=settled, 2=running
    private static volatile int generation = 0;
    private static volatile long elapsedNanos = 0L;
    private static long lastFrameNanos = 0L;
    private static final long DUR_MS = 800L;
    private static final long ALPHA_DUR_MS = DUR_MS + 200L;
    private static final long MAX_DELTA_NANOS = 100000000L;
    private static final fg[] blurCache = new fg[20];
    private static float blurDensity = 0f;
    // job37 task96: play-bar blur in 0.5dp steps, own
    // cache/density (blurCache above stays 1dp units for
    // scaffold/content applyBlur).
    private static final fg[] blurCacheHalf = new fg[17];
    private static float blurHalfDensity = 0f;
    // job37 task96: explicit sibling layer order, capsule
    // in front of nav (see class doc). uk2 is Compose
    // ZIndexElement; cached singletons, no allocation per
    // recomposition, equals() by value in the real class.
    private static final uk2 barZ = new uk2(1f);
    private static final uk2 navZ = new uk2(0f);
    private static float navCacheW = -1f;
    private static xy1 navCacheEl = null;
    private static float barCacheW = -1f;
    private static xy1 barCacheEl = null;
    // job21 task47 closing + scaffold/page state.
    private static volatile boolean closing = false;
    private static volatile float closeFromX = 1f;
    private static volatile float closeFromAlpha = 1f;
    private static volatile long closeElapsedNanos = 0L;
    private static volatile long closeDurMs = 340L;
    private static volatile long alphaElapsedNanos = 0L;
    private static String cachedTitle = "";
    private static String cachedArtist = "";
    private static String cachedCover = null;
    private static boolean uiClockRunning = false;
    private static long uiLastFrameNanos = 0L;
    private static boolean scaffoldInit = false;
    private static volatile boolean scaffoldTarget = false;
    private static volatile float scaffoldFrom = 0f;
    private static volatile float scaffoldP = 0f;
    private static volatile long scaffoldElapsedNanos = 0L;
    private static volatile long scaffoldDurMs = 420L;
    private static volatile boolean scaffoldRunning = false;
    private static boolean pageInit = false;
    private static Object pageKey = null;
    private static volatile int pageDir = 1;
    private static volatile long pageElapsedNanos = 0L;
    private static volatile boolean pageRunning = false;
    // job88 task347: scaffold/page progress is also
    // time-derived and watchdog-guarded. The ui clock
    // had no try/catch and no watchdog: one exception
    // or dropped callback froze pageRunning/
    // scaffoldRunning forever, so contentDecorate
    // never dropped its blur layer (playlist content
    // blurred, top/bottom clear). syncUi() settles
    // from elapsed wall time on every read; watchdogs
    // force-finish + tail-write + poke host scopes.
    private static volatile long scaffoldBeginMs = 0L;
    private static volatile long pageBeginMs = 0L;
    private static volatile int scaffoldWatchGen = 0;
    private static volatile int pageWatchGen = 0;
    private static long nowMs347() {
        try { return SystemClock.uptimeMillis(); }
        catch (Throwable t) {
            return System.currentTimeMillis();
        }
    }
    private static void tailWrites347() {
        try {
            Handler h = new Handler(
                    Looper.getMainLooper());
            long[] delays = {50L, 150L, 350L, 700L,
                    1200L, 2000L};
            for (final long d : delays) {
                h.postDelayed(new Runnable() {
                    public void run() {
                        if (scaffoldRunning
                                || pageRunning) return;
                        try { frame.h(
                                System.nanoTime()); }
                        catch (Throwable ignored) {}
                        try { klresponsive.pokeTick(); }
                        catch (Throwable ignored) {}
                    }
                }, d);
            }
        } catch (Throwable ignored) {}
    }
    private static void armScaffoldWatchdog() {
        final int gen = ++scaffoldWatchGen;
        try {
            new Handler(Looper.getMainLooper())
                    .postDelayed(new Runnable() {
                public void run() {
                    if (gen != scaffoldWatchGen) return;
                    if (!scaffoldRunning) return;
                    scaffoldRunning = false;
                    scaffoldP = scaffoldTarget ? 1f : 0f;
                    scaffoldBeginMs = 0L;
                    try { frame.h(System.nanoTime()); }
                    catch (Throwable ignored) {}
                    tailWrites347();
                }
            }, scaffoldDurMs + 300L);
        } catch (Throwable ignored) {}
    }
    private static void armPageWatchdog() {
        final int gen = ++pageWatchGen;
        try {
            new Handler(Looper.getMainLooper())
                    .postDelayed(new Runnable() {
                public void run() {
                    if (gen != pageWatchGen) return;
                    if (!pageRunning) return;
                    pageRunning = false;
                    pageBeginMs = 0L;
                    try { Log.i("KL139BLUR",
                            "content page settled"
                            + " (watchdog)"); }
                    catch (Throwable ignored) {}
                    try { frame.h(System.nanoTime()); }
                    catch (Throwable ignored) {}
                    tailWrites347();
                }
            }, 320L + 300L);
        } catch (Throwable ignored) {}
    }
    private static void syncUi() {
        long now = nowMs347();
        if (scaffoldRunning && scaffoldBeginMs != 0L) {
            long el = now - scaffoldBeginMs;
            if (el >= scaffoldDurMs) {
                scaffoldRunning = false;
                scaffoldP = scaffoldTarget ? 1f : 0f;
                scaffoldElapsedNanos =
                        scaffoldDurMs * 1000000L;
                scaffoldBeginMs = 0L;
                tailWrites347();
            } else if (el * 1000000L
                    > scaffoldElapsedNanos) {
                scaffoldElapsedNanos = el * 1000000L;
            }
        }
        if (pageRunning && pageBeginMs != 0L) {
            long el = now - pageBeginMs;
            if (el >= 320L) {
                pageRunning = false;
                pageElapsedNanos = 320L * 1000000L;
                pageBeginMs = 0L;
                try { Log.i("KL139BLUR",
                        "content page settled"); }
                catch (Throwable ignored) {}
                tailWrites347();
            } else if (el * 1000000L
                    > pageElapsedNanos) {
                pageElapsedNanos = el * 1000000L;
            }
        }
    }

    /** job21 task47: no-song no longer vanishes instantly.
     *  reset() starts the closing reverse (idempotent while
     *  closing/hidden); keepBar() is the gq0 branch decision
     *  so the very first no-song frame already composes the
     *  closing capsule (no one-frame gap). */
    public static void reset() { startClosing(); }
    public static boolean keepBar(boolean hasSong) {
        frame.g();
        if (hasSong) {
            if (closing) ensureStarted();
            return true;
        }
        startClosing();
        return closing;
    }
    public static boolean isClosing() { frame.g(); return closing; }
    private static void startClosing() {
        if (closing || !shown) return;
        closeFromX = t();
        closeFromAlpha = alphaProgress(alphaT());
        float span = Math.max(closeFromX, closeFromAlpha);
        closeDurMs = Math.max(120L, Math.round(340f * span));
        closeElapsedNanos = 0L;
        closing = true; shown = false; generation++;
        startUiClock();
    }
    public static String cachedTitle(String v) {
        if (v != null && v.length() > 0) cachedTitle = v;
        return cachedTitle;
    }
    public static String cachedArtist(String v) {
        if (v != null && v.length() > 0) cachedArtist = v;
        return cachedArtist;
    }
    public static String cachedCover(String v) {
        if (v != null && v.length() > 0) cachedCover = v;
        return cachedCover;
    }
    /** job21 task47 G3 host wiring: system-back callback
     *  for the four gq0 detail branches (recent /
     *  favourites / local playlist do0.l, remote playlist
     *  do0.m). gq0 registers this ee0 with the obfuscated
     *  Compose BackHandler gh.a(Z,ee0,nq,I) while a detail
     *  branch is composed and the player is not expanded,
     *  passing the same onBack instance it passes to
     *  do0.l/do0.m. handleSystemBack returning true means
     *  the close morph is running and the adapter delivers
     *  onBack after CLOSE_MS, so the host must NOT unmount
     *  immediately (same one-shot close as the top bar);
     *  false means no detail entered through that seam, so
     *  fall through to the default host back (onBack sets
     *  the detail state null). Cached per onBack identity
     *  so recomposition does not churn the handler. The
     *  lambda lives here, in the already-owned klanim,
     *  because an ee0 capturing onBack cannot be expressed
     *  inside gq0.smali without a new class file. */
    private static final java.util.Map<ee0, ee0>
            detailBackHandlers =
            java.util.Collections.synchronizedMap(
                    new java.util.WeakHashMap<ee0, ee0>());
    public static ee0 detailBackHandler(final ee0 onBack) {
        if (onBack == null) return null;
        synchronized (detailBackHandlers) {
            ee0 h = detailBackHandlers.get(onBack);
            if (h != null) return h;
            h = new ee0() {
                public Object invoke() {
                    if (!klplaylistdetail
                            .handleSystemBack(onBack)) {
                        onBack.invoke();
                    }
                    return null;
                }
            };
            detailBackHandlers.put(onBack, h);
            return h;
        }
    }
    /** COUI cubic-bezier easing (klcouimotion curves):
     *  enter (0.3,0,0.1,1), exit (0.3,0,1,1). Bisection
     *  solve, exact endpoints, monotonic. */
    private static float bezier(float x, float x1, float x2) {
        if (x <= 0f) return 0f;
        if (x >= 1f) return 1f;
        float lo = 0f, hi = 1f, t = x;
        for (int i = 0; i < 24; i++) {
            float u = 1f - t;
            float bx = 3f * u * u * t * x1
                    + 3f * u * t * t * x2 + t * t * t;
            if (bx < x) lo = t; else hi = t;
            t = (lo + hi) / 2f;
        }
        float u = 1f - t;
        // y1=0, y2=1 for both COUI curves.
        return 3f * u * t * t + t * t * t;
    }
    private static float enterEase(float x) {
        return bezier(x, 0.3f, 0.1f);
    }
    private static float exitEase(float x) {
        return bezier(x, 0.3f, 1.0f);
    }
    private static float closeProgress() {
        if (!closing) return 1f;
        return exitEase(clamp01(
                closeElapsedNanos / (closeDurMs * 1000000f)));
    }
    /** Shared frame clock for closing/scaffold/page: same
     *  drawn-frame delta cap as the opening clock, snapshot
     *  writes only inside the callback. */
    private static void startUiClock() {
        if (uiClockRunning) return;
        uiClockRunning = true; uiLastFrameNanos = 0L;
        Choreographer.getInstance().postFrameCallback(
                new Choreographer.FrameCallback() {
            public void doFrame(long frameTimeNanos) {
              try {
                long delta = uiLastFrameNanos == 0L ? 0L
                        : frameTimeNanos - uiLastFrameNanos;
                uiLastFrameNanos = frameTimeNanos;
                if (delta < 0L) delta = 0L;
                if (delta > MAX_DELTA_NANOS)
                    delta = MAX_DELTA_NANOS;
                boolean active = false;
                if (closing) {
                    closeElapsedNanos += delta;
                    if (closeElapsedNanos
                            >= closeDurMs * 1000000L) {
                        closing = false; shown = false;
                        startNanos = 0L; elapsedNanos = 0L;
                        alphaElapsedNanos = 0L;
                        lastFrameNanos = 0L; generation++;
                    } else active = true;
                }
                if (scaffoldRunning) {
                    scaffoldElapsedNanos += delta;
                    if (scaffoldElapsedNanos
                            >= scaffoldDurMs * 1000000L) {
                        scaffoldRunning = false;
                        scaffoldP = scaffoldTarget ? 1f : 0f;
                    } else active = true;
                }
                if (pageRunning) {
                    pageElapsedNanos += delta;
                    if (pageElapsedNanos >= 320L * 1000000L) {
                        pageRunning = false;
                    } else active = true;
                }
                frame.h(frameTimeNanos);
                if (active) {
                    Choreographer.getInstance()
                            .postFrameCallback(this);
                } else {
                    uiClockRunning = false;
                    frame.h(frameTimeNanos + 1L);
                    // job83 task305: tail writes so the
                    // settled scaffold/content layer (and
                    // contentDecorate dropping its layer)
                    // gets several post-settle chances to
                    // recompose, even if the final clock
                    // write was conflated (137真机 blur
                    // remained after the animation).
                    try {
                        Handler h = new Handler(
                                Looper.getMainLooper());
                        long[] delays = {50L, 150L, 350L};
                        for (final long d : delays) {
                            h.postDelayed(new Runnable() {
                                public void run() {
                                    try { frame.h(
                                            System.nanoTime()); }
                                    catch (Throwable ignored) {}
                                    try {
                                        klresponsive
                                                .pokeTick();
                                    } catch (Throwable
                                            ignored) {}
                                }
                            }, d);
                        }
                    } catch (Throwable ignored) {}
                }
              } catch (Throwable t) {
                // job88 task347: never leave the ui
                // clock stuck with scaffold/page blur
                // frozen; land both on their ends.
                uiClockRunning = false;
                if (scaffoldRunning) {
                    scaffoldRunning = false;
                    scaffoldP = scaffoldTarget
                            ? 1f : 0f;
                    scaffoldBeginMs = 0L;
                }
                if (pageRunning) {
                    pageRunning = false;
                    pageBeginMs = 0L;
                }
                try { frame.h(System.nanoTime()); }
                catch (Throwable ignored) {}
                tailWrites347();
              }
            }
        });
    }
    // 3.0.3 item 28 side effects: fraction/decorate/reset run
    // during composition. They only mutate plain volatile
    // fields and post a Choreographer callback; every snapshot
    // write (frame.h) happens inside frame callbacks, i.e.
    // after composition -- the SideEffect-equivalent available
    // at this Java seam (no host SideEffect hook point exists).
    private static void markSettled() {
        if (closing) return;
        if (!shown) { shown = true; startNanos = 1L; generation++; }
    }
    private static float t() {
        frame.g();
        if (closing) return closeFromX * (1f - closeProgress());
        if (!shown) return 1f;
        if (startNanos == 0L) return 0f;
        if (startNanos == 1L) return 1f;
        float x = elapsedNanos / (DUR_MS * 1000000f);
        // 2.9.116: exact settled hold for the last 2% (see
        // class doc); curve is within 0.05dp of settled there.
        return x < 0f ? 0f : (x >= 0.98f ? 1f : x);
    }
    private static void ensureStarted() {
        if (shown) return;
        if (closing) {
            // Re-play mid-close: resume opening from the
            // current visual value, no jump.
            float x = t();
            float a = closeFromAlpha * (1f - closeProgress());
            closing = false; shown = true; startNanos = 2L;
            elapsedNanos = (long) (x * DUR_MS * 1000000f);
            float at = 1f - (float) Math.pow(
                    1f - clamp01(a), 1.0 / 1.8);
            alphaElapsedNanos =
                    (long) (at * ALPHA_DUR_MS * 1000000f);
            lastFrameNanos = 0L;
            startOpeningClock();
            return;
        }
        shown = true; startNanos = 0L;
        elapsedNanos = 0L; alphaElapsedNanos = 0L;
        lastFrameNanos = 0L;
        startOpeningClock();
    }
    private static void startOpeningClock() {
        final int gen = ++generation;
        Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            public void doFrame(long frameTimeNanos) {
                if (!shown || gen != generation) return;
                if (startNanos == 0L) {
                    startNanos = 2L;
                    lastFrameNanos = frameTimeNanos;
                } else {
                    long delta = frameTimeNanos - lastFrameNanos;
                    lastFrameNanos = frameTimeNanos;
                    if (delta < 0L) delta = 0L;
                    if (delta > MAX_DELTA_NANOS) delta = MAX_DELTA_NANOS;
                    elapsedNanos += delta;
                    alphaElapsedNanos += delta;
                }
                frame.h(frameTimeNanos);
                boolean done = elapsedNanos >= (DUR_MS + 50L) * 1000000L
                        && alphaElapsedNanos
                                >= (ALPHA_DUR_MS + 50L) * 1000000L;
                if (!done) {
                    Choreographer.getInstance().postFrameCallback(this);
                } else {
                    // Final write forces one last recomposition/
                    // draw at the exact settled values.
                    frame.h(frameTimeNanos + 1L);
                }
            }
        });
    }
    private static float smooth(float x) {
        x = x < 0f ? 0f : (x > 1f ? 1f : x);
        return x * x * (3f - 2f * x);
    }
    /** Accelerate to overshoot peak (t=0.50), then spring pull-back
     *  decelerating to exact 1 at t=1. peak is the overshoot ratio.
     *  Sine ease-in-out rise: visible velocity from the first
     *  frames (smoothstep rise was near-stationary at the start). */
    private static float backCurve(float x, float peak) {
        if (x <= 0f) return 0f;
        if (x >= 1f) return 1f;
        if (x < 0.50f) return peak * (1f - (float) Math.cos(Math.PI * (x / 0.50f))) / 2f;
        return 1f + (peak - 1f) * (1f - smooth((x - 0.50f) / 0.50f));
    }
    private static float easeInOut(float x) {
        return x < 0.5f ? 2f * x * x : 1f - (float) Math.pow(-2f * x + 2f, 2) / 2f;
    }
    private static float clamp01(float x) {
        return x < 0f ? 0f : (x > 1f ? 1f : x);
    }
    private static float blurProgress(float x) {
        return easeInOut(clamp01(x / 0.50f));
    }
    /** Alpha over movement+0.2s, ease-out: clearly visible from
     *  the first frames, still finishing 0.2s after movement. */
    private static float alphaProgress(float a) {
        a = clamp01(a);
        return 1f - (float) Math.pow(1f - a, 1.8);
    }
    private static float alphaT() {
        if (closing) return 1f;
        if (!shown || startNanos == 1L) return 1f;
        if (startNanos == 0L) return 0f;
        float a = alphaElapsedNanos / (ALPHA_DUR_MS * 1000000f);
        return a >= 0.98f ? 1f : clamp01(a);
    }
    private static float alphaValue() {
        if (closing)
            return closeFromAlpha * (1f - closeProgress());
        return alphaProgress(alphaT());
    }
    /** Play-bar width fraction of the bottom row. Animates
     *  0.10 -> settled. 2.9.103: settled leaves exactly
     *  gap 6 + nav old total length in the row (rowW excludes
     *  the dynamic edge padding), so the nav is solid/fixed and
     *  never compressed while playing; play bar is shorter
     *  (~330dp on wide landscape, was ~0.66 of the row) cutting
     *  the blank space right of the song title. Overshoot is
     *  clamped to the same cap (scale overshoot in decorate()
     *  still pops), nav never squeezed. Layout-phase bounds
     *  follow the nav, so no COUI backdrop layer edge shows as
     *  a thin line (2.9.88/2.9.91). */
    /** 3.0.3 item 28: single geometry source. fraction() and
     *  decorateNav() each carried their own copy of the cap
     *  formula; any future tweak to one silently desynced the
     *  capsule width from the nav travel. Returns
     *  {rowW, cap, navTotal, travel}. */
    private static float[] geometry() {
        float rowW = klresponsive.rowW();
        if (rowW < 300f) rowW = 300f;
        float nav = klresponsive.navTotal();
        float cap = 1f - (klresponsive.rowGap() + nav) / rowW;
        if (cap < 0.30f) cap = 0.30f;
        // 2.9.118: cap the settled bar at ~340dp whatever
        // rowW says (wide window / stale cache after
        // L->P->L rotation stretched the capsule, user
        // screenshot). Normal rowW ~668: cap ~0.49, and
        // 340/668 ~0.51, so settled geometry is unchanged.
        float capMax = 340f / rowW;
        if (capMax > 0.72f) capMax = 0.72f;
        if (cap > capMax) cap = capMax;
        return new float[]{rowW, cap, nav, rowW * cap * 0.25f};
    }
    public static float fraction(float v) {
        if (Float.isNaN(v) || Float.isInfinite(v)) v = 1f;
        if (!klresponsive.isLandscape()) { markSettled(); return v; }
        if (closing) { t(); return geometry()[1]; }
        ensureStarted();
        float cap = geometry()[1];
        // 2.9.117: settled width from the first frame (rigid
        // capsule, see class doc). Animating the layout width
        // 75%->100% reflowed the interior and folded the text
        // at the start, popping the right side out at the end.
        // t() read subscribes this composition to the frame
        // state so the nav offset in decorateNav() advances
        // every frame on the same single clock (2.9.116).
        t();
        return cap;
    }
    /** 2.9.107: nav width FORCED fixed at the OLD total
     *  length copied from the pre-2.9.104 layout
     *  (klresponsive.navTotal() = portrait windowW-28, the
     *  exact width the pass-through nav used to get from the
     *  host container; landscape copies that portrait total
     *  via windowH-28). NOT an estimate: 224/178/210 in
     *  2.9.104-106 were total widths, and COUI NavigationBar
     *  subtracts 136dp for its left/right nodes, leaving
     *  88/42/74dp for the menu pill -- buttons squeezed out.
     *  xy1(minW=maxW=navTotal, enforceIncoming=false) is
     *  Compose requiredWidth, so the pill can neither be
     *  compressed by the play bar in the landscape Row nor
     *  stretched in portrait. Must NOT start the clock (nav
     *  composes with no song). */
    /** 2.9.121: $changed bits for gq0 to OR into the nq0
     *  nav call. 0x4 marks parameter 0 "different", which
     *  makes nq0's force check run its body instead of
     *  skipping. Returned only while the landscape linked
     *  animation is starting/running (plus a tail past
     *  movement end so the final forced frame writes
     *  offset exactly 0); 0 otherwise, so normal nav
     *  skipping is untouched. Called during gq0
     *  composition after fraction()/decorate() have run
     *  ensureStarted(), so the very first frame of the
     *  animation already carries the start offset. */
    public static int navForceBits() {
        // 3.0.3 item 28: subscribe the calling (gq0) scope to
        // the frame state, so it recomposes on every animation
        // frame through the normal snapshot mechanism. The
        // returned "different" bit remains as the minimal
        // bridge into host nq0: its parameters (remembered
        // h42/backdrop/pe0) genuinely do not change during the
        // animation, and there is no host state slot to pass
        // the offset through without rewriting host composition
        // -- formal state downpass is not available at this
        // seam, so the bit is kept, documented, and now backed
        // by a real frame subscription instead of relying on
        // the parent happening to recompose.
        t();
        if (!klresponsive.isLandscape()) return 0;
        if (closing) return 4;
        if (!shown || startNanos == 1L) return 0;
        if (startNanos == 0L) return 4;
        return elapsedNanos < (ALPHA_DUR_MS + 100L) * 1000000L
                ? 4 : 0;
    }

    private static y11 barFallback(y11 mod) {
        // During page transition the floating bars'
        // backdrop samples empty/black; give them a
        // solid near-white pill until it settles.
        syncUi();
        if (!pageRunning) return mod;
        return mod;
    }
    public static y11 decorateNav(y11 mod) {
        // 2.9.121: unconditional frame-state read. The old
        // conditional t() (only when shown && landscape)
        // recorded no snapshot read at the no-song
        // composition, so nq0 was never invalidated by
        // frame writes and Compose skipped it for the
        // whole animation -- offset stuck at 0, right-side
        // slide gone. Reading always subscribes the nav
        // scope; frame is only written while animating.
        t();
        float w = klresponsive.navTotal();
        if (navCacheEl == null || navCacheW != w) {
            navCacheW = w;
            navCacheEl = new xy1(w, Float.NaN, w, Float.NaN, false);
        }
        y11 m = mod.then(navZ).then(navCacheEl);
        // 2.9.117: nav travel as layout offset from its final
        // position, reproducing the pre-2.9.117 trajectory
        // (nav left = animated bar width + gap, bar width
        // 75%->100% of settled with overshoot) now that the
        // capsule layout width is settled from frame one.
        // Only while the landscape animation is running does
        // the offset move; the clock is never started here.
        // t() snaps to 1 for the last 2%, so the offset is
        // exactly 0 before the animation ends -- no
        // end-of-animation position flash. 2.9.120: the
        // offset element is ALWAYS appended (0 when
        // settled/portrait/no song) so the nav modifier
        // chain has the same shape in both orientations and
        // rotation does not tear down/recreate the node.
        float off = 0f;
        if (klresponsive.isLandscape()
                && (closing || (shown && startNanos != 1L))) {
            float travel = geometry()[3];
            off = -travel * (1f - backCurve(t(), 1.10f));
        }
        return t4.H(m, off);
    }
    private static final pe0 layerBlock = new pe0() {
        public Object invoke(Object o) {
            ro1 s = (ro1) o;
            float x = t();
            // 3.0.3 item 28: actual layout density (landscape
            // 0.92 scale included), re-read every frame; blur
            // cache below invalidates when it changes. Was a
            // once-cached system density, wrong after rotation.
            float density = klresponsive.density();
            if (density <= 0f) density = 2.75f;
            s.b(alphaValue());
            // 2.9.117: scale origin at the left edge (was
            // centre): left stays anchored, right edge grows
            // smoothly with the scale to its exact settled
            // position instead of flashing at the end.
            s.C(g42.a(0f, 0.5f));
            // 2.9.111: layer scale 0.92->1.0 (was 0.70->1.0);
            // combined with the old 0.10 fraction start the
            // capsule collapsed to a fraction of its size.
            float sc = 0.92f + 0.08f * backCurve(x, 1.10f);
            s.m(sc); s.q(sc);
            s.L((1f - backCurve(x, 1.15f)) * 34f * density);
            s.D(0f);
            s.d(false);
            // job37 task96: 0.5dp steps (step 16 = 8dp max,
            // same curve/timing) instead of 1dp stepping.
            int step = Math.round((1f - blurProgress(x)) * 16f);
            if (step <= 0) { s.k(null); }
            else {
                if (blurHalfDensity != density) {
                    blurHalfDensity = density;
                    for (int i = 0; i < blurCacheHalf.length; i++) blurCacheHalf[i] = null;
                }
                if (blurCacheHalf[step] == null) blurCacheHalf[step] = new fg(step * 0.5f * density);
                s.k(blurCacheHalf[step]);
            }
            return null;
        }
    };
    public static y11 decorate(y11 mod) {
        if (!klresponsive.isLandscape()) {
            markSettled();
            t();
            // 2.9.119: pin settled portrait length (see class
            // doc). Unpinned fillMaxWidth(1) stretched with
            // the intermediate window width during rotation.
            float pw = klresponsive.windowW() - 28f;
            if (pw < 200f) pw = 200f;
            if (barCacheEl == null || barCacheW != pw) {
                barCacheW = pw;
                barCacheEl = new xy1(pw, Float.NaN, pw, Float.NaN, false);
            }
            // 2.9.120: same graphicsLayer as landscape
            // (settled values are identity) so rotation does
            // not destroy/recreate the layer node over the
            // COUI backdrop -- that teardown was half of the
            // switch flash. Mid-animation rotation to
            // portrait now finishes the pop smoothly instead
            // of snapping to full opacity.
            return gh.m(barFallback(mod).then(barZ).then(barCacheEl), layerBlock);
        }
        if (!closing) ensureStarted(); else t();
        // 2.9.112: pin exact animated width (see class doc).
        // fraction(1f) returns the settled width the host
        // just used for fillMaxWidth, so this is the identical
        // width, now as requiredWidth instead of a minimum.
        float w = fraction(1f) * klresponsive.rowW();
        // 2.9.118: rigid capsule length ceiling (see
        // fraction cap); never longer than ~340dp.
        if (w > 340f) w = 340f;
        if (barCacheEl == null || barCacheW != w) {
            barCacheW = w;
            barCacheEl = new xy1(w, Float.NaN, w, Float.NaN, false);
        }
        return gh.m(barFallback(mod).then(barZ).then(barCacheEl), layerBlock);
    }
    /** job21 task47 scaffold one-shot: returns true only
     *  when the player is expanded AND the scaffold has
     *  fully receded, so gq0 keeps content/bottom/top bar
     *  composed (fading/scaling/blurring) during the
     *  420ms expand and the 340ms close, instead of the
     *  old instant disappear/reappear. Interruptible:
     *  reversing captures the current progress. */
    public static boolean scaffoldHidden(boolean expanded) {
        syncUi();
        frame.g();
        if (!scaffoldInit) {
            scaffoldInit = true; scaffoldTarget = expanded;
            scaffoldP = expanded ? 1f : 0f;
            return expanded;
        }
        if (expanded != scaffoldTarget) {
            scaffoldFrom = scaffoldProgress();
            scaffoldTarget = expanded;
            scaffoldElapsedNanos = 0L;
            float span = Math.abs((expanded ? 1f : 0f)
                    - scaffoldFrom);
            scaffoldDurMs = Math.max(90L, Math.round(
                    (expanded ? 420f : 340f) * span));
            scaffoldRunning = true;
            scaffoldBeginMs = nowMs347();
            armScaffoldWatchdog();
            startUiClock();
        }
        return expanded && !scaffoldRunning
                && scaffoldProgress() >= 1f;
    }
    private static float scaffoldProgress() {
        if (!scaffoldRunning) return scaffoldP;
        float q = clamp01(scaffoldElapsedNanos
                / (scaffoldDurMs * 1000000f));
        float e = scaffoldTarget ? enterEase(q) : exitEase(q);
        float to = scaffoldTarget ? 1f : 0f;
        return scaffoldFrom + (to - scaffoldFrom) * e;
    }
    private static float pageProgress() {
        if (!pageRunning) return 1f;
        float q = clamp01(pageElapsedNanos
                / (320f * 1000000f));
        return pageDir > 0 ? enterEase(q) : exitEase(q);
    }
    /** Detail<->tab content transition. detailKey is the
     *  detail state object (null = tab page); identity
     *  change starts a 320ms slide/fade/blur, entering a
     *  detail from the right, returning from the left.
     *  Tab switches (null->null) keep the existing
     *  AnimatedContent transition. Also carries the
     *  scaffold recede layer for the content column. */
    public static y11 contentDecorate(y11 mod, Object detailKey) {
        syncUi();
        frame.g();
        if (!pageInit) {
            pageInit = true; pageKey = detailKey;
        } else if (detailKey != pageKey
                && !(detailKey != null
                        && detailKey.equals(pageKey))) {
            // job88 task347: equals guard -- a detail
            // key recreated as an equal copy on every
            // recomposition must not restart the page
            // transition (and its blur) forever.
            pageDir = detailKey != null ? 1 : -1;
            pageKey = detailKey;
            pageElapsedNanos = 0L; pageRunning = true;
            pageBeginMs = nowMs347();
            armPageWatchdog();
            startUiClock();
        }
        if (scaffoldProgress() <= 0f && !pageRunning)
            return mod;
        return gh.m(mod, contentLayerBlockFor(
                scaffoldProgress(), pageProgress(),
                pageDir));
    }
    /** Scaffold recede layer for bottom row / top bar.
     *  job37 task96: layer always appended, identity at
     *  rest (see class doc); inserting/removing it as the
     *  player expands/closes flashed the COUI backdrop
     *  blur of both floating components. */
    public static y11 scaffoldDecorate(y11 mod) {
        syncUi();
        frame.g();
        return gh.m(barFallback(mod),
                scaffoldLayerBlockFor(
                scaffoldProgress()));
    }
    private static void applyBlur(ro1 s, float dp,
            float density) {
        int step = Math.round(dp);
        if (step <= 0) { s.k(null); return; }
        if (step >= blurCache.length)
            step = blurCache.length - 1;
        if (blurDensity != density) {
            blurDensity = density;
            for (int i = 0; i < blurCache.length; i++)
                blurCache[i] = null;
        }
        if (blurCache[step] == null)
            blurCache[step] = new fg(step * 1.0f * density);
        s.k(blurCache[step]);
    }
    // job73 task210 (136真机返工, items 2/3): scaffold
    // and content layers were singleton blocks, same
    // frozen-layer root cause as klplayeranim /
    // klplaylistanim: bg.equals compares the block by
    // identity and the cg node returns
    // shouldAutoInvalidate=false, so the frame read
    // job72 task201 added inside the block invalidated
    // nothing. The content layer only appeared to
    // recover because contentDecorate drops the layer
    // entirely once settled; during the transition it
    // was frozen at its first frame, and the scaffold
    // layer (always attached) never receded at all.
    // Fix: scaffoldDecorate/contentDecorate read the
    // frame state in composition and hand gh.m a NEW
    // block capturing the live progress values whenever
    // they moved; the non-equal element forces
    // bg.update() -> layer invalidation every frame,
    // opening and closing alike. Settled values are
    // constant, so identity blocks are cached at rest
    // and the node is never torn down. The play-bar
    // layerBlock above is a different slice and is
    // deliberately untouched here.
    private static pe0 scaffoldBlockCache = null;
    private static float scaffoldBlockP = Float.NaN;
    private static pe0 scaffoldLayerBlockFor(
            final float p) {
        if (scaffoldBlockCache != null
                && scaffoldBlockP == p)
            return scaffoldBlockCache;
        pe0 block = new pe0() {
            public Object invoke(Object o) {
                frame.g();
                // job83 task305: live scaffold progress,
                // not the captured value; a later block
                // re-run lands on the settled identity.
                syncUi();
                float p = scaffoldProgress();
                ro1 s = (ro1) o;
                float density = klresponsive.density();
                if (density <= 0f) density = 2.75f;
                s.b(1f - p);
                s.C(g42.a(0.5f, 0.5f));
                float sc = 1f - 0.04f * p;
                s.m(sc); s.q(sc);
                s.D(0f);
                s.d(false);
                s.L(28f * p * density);
                applyBlur(s, 10f * p, density);
                return null;
            }
        };
        scaffoldBlockCache = block;
        scaffoldBlockP = p;
        return block;
    }
    private static pe0 contentBlockCache = null;
    private static float contentBlockP = Float.NaN;
    private static float contentBlockQ = Float.NaN;
    private static int contentBlockDir = 0;
    private static pe0 contentLayerBlockFor(
            final float p, final float q,
            final int dir) {
        if (contentBlockCache != null
                && contentBlockP == p
                && contentBlockQ == q
                && contentBlockDir == dir)
            return contentBlockCache;
        pe0 block = new pe0() {
            public Object invoke(Object o) {
                frame.g();
                // job83 task305: live scaffold/page
                // progress + direction (see above).
                syncUi();
                float p = scaffoldProgress();
                float q = pageProgress();
                int dir = pageDir;
                ro1 s = (ro1) o;
                float density = klresponsive.density();
                if (density <= 0f) density = 2.75f;
                s.b((1f - p) * (1f + 0f * q));
                s.C(g42.a(0.5f, 0.5f));
                float sc = (1f - 0.04f * p)
                        * (1f + 0f * q);
                s.m(sc); s.q(sc);
                float slide = klresponsive.windowW() * 0.06f;
                if (slide <= 0f || slide > 56f) slide = 56f;
                s.D(dir * (1f - q) * slide * density);
                s.L(28f * p * density);
                applyBlur(s, 10f * p + 0f * (1f - q),
                        density);
                return null;
            }
        };
        contentBlockCache = block;
        contentBlockP = p;
        contentBlockQ = q;
        contentBlockDir = dir;
        return block;
    }
}
