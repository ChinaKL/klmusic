import android.content.res.Resources;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.DisplayMetrics;
import android.view.Choreographer;
import java.util.ArrayList;

/** Smooth continuous marquee for the floating play bar
 *  title (slot 0, ItemTitle 16sp) / artist (slot 1,
 *  ItemSummary 13sp). 2.9.113 replaces the 2.9.112 string
 *  window (user: scrolling looked very laggy, characters
 *  popped in one by one; wants one fixed window, text
 *  scrolling non-stop from its original position, both
 *  sides blurred/masked so text is hidden as it reaches
 *  the edge, no character-by-character popping).
 *
 *  How: the full text is laid out once at its natural
 *  width (requiredWidth of text+gap+text, duplicated so
 *  the loop is seamless) inside a fixed window
 *  (fillMaxWidth of the title column). A graphicsLayer
 *  clip+offscreen node bounds the window, drawWithContent
 *  applies a horizontal alpha gradient with BlendMode
 *  DstIn (transparent at both edges, opaque in the
 *  middle) so glyphs fade out as they cross either edge
 *  instead of being hard-clipped, and an inner
 *  graphicsLayer translationX moves the whole laid-out
 *  text by fractional pixels every frame. Offset is
 *  computed from elapsed time in the layer/draw phase
 *  (snapshot tick read there, like klanim), so there is
 *  no recomposition per frame and motion is vsync-smooth
 *  at any refresh rate. Starts at the original position,
 *  holds ~0.9s, then scrolls left at 32dp/s non-stop;
 *  at the wrap point the second copy sits exactly where
 *  the first started, so the loop never jumps or pauses.
 *  Left-edge fade strength follows how far the text has
 *  moved from its original position, so the first
 *  character is fully opaque at rest. Short text gets
 *  the same modifier with zero offset and no fade, so a
 *  rotation that flips long/short is handled by the
 *  string change (duplicated vs plain) recomposing Text.
 *  Ticker self-stops 3s after the last long text was
 *  composed. Capsule length is untouched (klanim pins
 *  it); this only windows the text column inside it. */
public final class klmarquee {
    private klmarquee() {}
    private static final td1 tick = new td1(0L);
    private static volatile boolean running = false;
    private static volatile long lastCallNanos = 0L;
    private static volatile long pausedAtNanos = 0L;
    private static final String GAP = "        ";
    private static final float SPEED_DP_S = 32f;
    private static final long HOLD_NANOS = 900000000L;
    private static final float FADE_DP = 12f;

    private static final String[] texts = new String[2];
    private static final boolean[] longs = new boolean[2];
    private static final float[] cycleDp = new float[2];
    private static final float[] contentDp = new float[2];
    private static final long[] startNanos = new long[2];
    private static final y11[] modCache = new y11[2];
    private static final pe0[] transBlock = new pe0[2];
    private static final pe0[] fadeBlock = new pe0[2];
    private static oi brushCache = null;
    private static long brushKey = -1L;
    // 3.0.3 item 27: per-slot cache key includes text +
    // actual density + fontScale + window width, so rotation/
    // font-size changes and same-slot text swaps never reuse
    // a stale measured width or modifier.
    private static final String[] slotKeys = new String[2];

    private static final pe0 clipBlock = new pe0() {
        public Object invoke(Object o) {
            ro1 s = (ro1) o;
            s.d(true);   // clip to the fixed window bounds
            s.f(1);      // compositingStrategy = Offscreen,
                         // so DstIn fade only erases text
            return null;
        }
    };

    private static float measureDp(String s, int slot) {
        // 3.0.3 item 27: measure with the ACTUAL layout density
        // and fontScale klresponsive applied (landscape 0.92
        // scale, user font size), not Resources.getSystem().
        // 16/13sp are the COUI ItemTitle/ItemSummary sizes the
        // host actually renders these slots at.
        float density = klresponsive.density();
        float scaled = density * klresponsive.fontScale();
        Paint p = new Paint();
        p.setTypeface(Typeface.create(
                slot == 0 ? "sans-serif-medium" : "sans-serif",
                Typeface.NORMAL));
        p.setTextSize((slot == 0 ? 16f : 13f) * scaled);
        return p.measureText(s) / density;
    }
    private static String slotKey(String s, int slot) {
        return s + '|' + Math.round(klresponsive.density() * 1000f)
                + '|' + Math.round(klresponsive.fontScale() * 1000f)
                + '|' + Math.round(windowDp());
    }
    private static float windowDp() {
        float capsule;
        if (klresponsive.isLandscape()) {
            float rowW = klresponsive.rowW();
            if (rowW < 300f) rowW = 300f;
            float cap = 1f - (6f + klresponsive.navTotal()) / rowW;
            if (cap < 0.30f) cap = 0.30f;
            if (cap > 0.72f) cap = 0.72f;
            capsule = rowW * cap;
        } else {
            capsule = klresponsive.windowW() - 28f;
        }
        float w = capsule - 208f;
        return w < 80f ? 80f : w;
    }
    /** Refresh per-slot state; returns true if scrolling. */
    private static boolean ensure(String s, int slot) {
        if (s == null || s.length() == 0) return false;
        String key = slotKey(s, slot);
        if (!key.equals(slotKeys[slot])) {
            slotKeys[slot] = key;
            texts[slot] = s;
            float textW = measureDp(s, slot);
            cycleDp[slot] = measureDp(s + GAP, slot);
            longs[slot] = textW > windowDp() + 2f;
            contentDp[slot] = (longs[slot]
                    ? measureDp(s + GAP + s, slot) : textW) + 4f;
            startNanos[slot] = System.nanoTime();
            modCache[slot] = null;
        } else {
            // Rotation can flip long/short for the same song.
            boolean l = measureDp(s, slot) > windowDp() + 2f;
            if (l != longs[slot]) {
                longs[slot] = l;
                contentDp[slot] = (l
                        ? measureDp(s + GAP + s, slot)
                        : measureDp(s, slot)) + 4f;
                startNanos[slot] = System.nanoTime();
                modCache[slot] = null;
            }
        }
        if (longs[slot]) {
            lastCallNanos = System.nanoTime();
            ensureTicker();
        }
        return longs[slot];
    }
    private static void ensureTicker() {
        if (running) return;
        running = true;
        // Resume after a pause: shift start times by the paused
        // span so elapsed (and the scroll position) freezes while
        // the ticker is stopped instead of jumping on return.
        if (pausedAtNanos != 0L) {
            long shift = System.nanoTime() - pausedAtNanos;
            if (shift > 0L) {
                for (int i = 0; i < startNanos.length; i++)
                    if (startNanos[i] != 0L) startNanos[i] += shift;
            }
            pausedAtNanos = 0L;
        }
        Choreographer.getInstance().postFrameCallback(
                new Choreographer.FrameCallback() {
            public void doFrame(long frameTimeNanos) {
                if (System.nanoTime() - lastCallNanos
                        > 3000000000L) {
                    running = false;
                    pausedAtNanos = System.nanoTime();
                    return;
                }
                tick.h(frameTimeNanos);
                Choreographer.getInstance().postFrameCallback(this);
            }
        });
    }
    /** Current leftward offset in dp for a slot. Reads the
     *  snapshot tick: call only from layer/draw phase.
     *  3.0.2 item 13: draw renews the ticker. Previously only
     *  composition (ensure) refreshed lastCallNanos, so 3s
     *  without recomposition stopped the ticker and froze the
     *  marquee mid-scroll even while it was on screen. */
    private static float offsetDp(int slot) {
        tick.g();
        if (longs[slot]) {
            lastCallNanos = System.nanoTime();
            ensureTicker();
        }
        if (!longs[slot] || cycleDp[slot] <= 0f) return 0f;
        long elapsed = System.nanoTime() - startNanos[slot]
                - HOLD_NANOS;
        if (elapsed <= 0L) return 0f;
        float dist = elapsed / 1000000000f * SPEED_DP_S;
        float off = dist % cycleDp[slot];
        return off < 0f ? 0f : off;
    }
    public static String scroll(String s, int slot) {
        if (slot < 0 || slot > 1) slot = 0;
        return ensure(s, slot) ? s + GAP + s : s;
    }
    // Single-arg entry points for host smali hooks: host
    // methods (gq0/zw/tw) have no dead temp register for a
    // slot int -- 2.9.113 borrowed gq0 v4/v5, which are live
    // across the :goto_22/:goto_25 merges (v5 reference,
    // v4 float), causing VerifyError v5 BooleanConstant.
    public static String scroll0(String s) { return scroll(s, 0); }
    public static String scroll1(String s) { return scroll(s, 1); }
    public static y11 modifier0(String s) { return modifier(s, 0); }
    public static y11 modifier1(String s) { return modifier(s, 1); }
    public static y11 modifier(String s, int slot) {
        if (slot < 0 || slot > 1) slot = 0;
        if (s == null || s.length() == 0) return null;
        ensure(s, slot);
        if (modCache[slot] != null) return modCache[slot];
        final int sl = slot;
        if (transBlock[slot] == null) {
            transBlock[slot] = new pe0() {
                public Object invoke(Object o) {
                    ro1 r = (ro1) o;
                    r.D(-offsetDp(sl) * r.getDensity());
                    return null;
                }
            };
            fadeBlock[slot] = new pe0() {
                public Object invoke(Object o) {
                    sr0 scope = (sr0) o;
                    scope.a(); // drawContent
                    if (!longs[sl]) return null;
                    long size = scope.B().s();
                    float w = Float.intBitsToFloat(
                            (int) (size >> 32));
                    float h = Float.intBitsToFloat(
                            (int) (size & 4294967295L));
                    if (w <= 0f || h <= 0f) return null;
                    float density = scope.getDensity();
                    float fade = FADE_DP * density;
                    if (fade > w / 2f) fade = w / 2f;
                    // Left fade grows as text leaves its
                    // original position (and shrinks as the
                    // second copy arrives back at it), so
                    // the first glyph is solid at rest.
                    float off = offsetDp(sl);
                    float dist = Math.min(off,
                            cycleDp[sl] - off);
                    float leftA = dist / FADE_DP;
                    if (leftA > 1f) leftA = 1f;
                    if (leftA < 0f) leftA = 0f;
                    // brush key includes density/fade px (27)
                    long key = ((long) (int) w << 32)
                            | ((long) Math.round(leftA * 16f) << 16)
                            | Math.round(density * 100f);
                    if (brushCache == null || brushKey != key) {
                        brushKey = key;
                        ArrayList colors = new ArrayList();
                        long black = 0xFF00000000000000L;
                        long left = black
                                - ((long) ((1f - leftA) * 255f)
                                        << 56);
                        colors.add(new nn(left));
                        colors.add(new nn(black));
                        colors.add(new nn(black));
                        colors.add(new nn(0L));
                        ArrayList stops = new ArrayList();
                        stops.add(Float.valueOf(0f));
                        stops.add(Float.valueOf(fade / w));
                        stops.add(Float.valueOf(1f - fade / w));
                        stops.add(Float.valueOf(1f));
                        long end = ((long) Float.floatToRawIntBits(
                                Float.POSITIVE_INFINITY) << 32);
                        brushCache = new nw0(colors, stops, 0L, end);
                    }
                    scope.n(brushCache, 0L, size, 1f, sa0.e, 6);
                    return null;
                }
            };
        }
        y11 m = gh.m(v11.e, clipBlock);
        m = yy1.b(m, 1f);                    // fixed window
        m = yk2.p(m, fadeBlock[slot]);       // edge fade
        m = m.then(new xy1(contentDp[slot], Float.NaN,
                contentDp[slot], Float.NaN, false));
        m = gh.m(m, transBlock[slot]);       // smooth shift
        modCache[slot] = m;
        return m;
    }
}
