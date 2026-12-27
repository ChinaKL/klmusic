import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.DisplayMetrics;
import android.app.Activity;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/** Landscape/responsive rules (2.9.100 thorough audit).
 *  Window size (not whole display) is cached from the Activity
 *  Configuration in apply(); split-screen/foldable windows are
 *  judged by their own size. Portrait phone is untouched.
 *  Landscape: full screen (no narrow window), density x0.92 ONLY
 *  (fontScale untouched, so text scales -8% with components, not
 *  -15% from 0.92^2), recommended playlists 5 cols on wide
 *  landscape, recent-play grid by width tiers, page margins
 *  16..32dp doubled (edge +100%, cap 48). Lyrics player rows use
 *  targeted playerPad/mainRowPad/subRowPad instead of global
 *  hooks. gap() is now identity: the tc spacedBy hook never hit
 *  the lyrics rows (SpaceEvenly, no spacedBy >=16 anywhere) and
 *  could halve COUI dialog spacing. */
public final class klresponsive {
    private klresponsive() {}

    private static volatile float winW = 0f;
    private static volatile float winH = 0f;
    // 2.9.103: snapshot tick bumped on EVERY configuration change.
    // Host scopes (chunk/columns/padH/isLandscape/...) read it via
    // windowW() during composition, so rotation invalidates them
    // even when Compose skips them for unchanged params. Without
    // this, rotating back to portrait kept landscape layout:
    // recommended stayed 5 cols, recent 4 cols (user screenshot).
    private static final td1 tickState = new td1(0L);
    private static volatile long tickCount = 0L;
    private static void touch() { tickState.g(); }
    private static void bumpTick() { tickState.h(++tickCount); }
    // job88 task347: bounded settle poke for the
    //凝光 blur engines. Writing the tick invalidates
    // every host scope that read windowW/H/isLandscape
    // in composition (gq0/gh1 included), giving the
    // settled layer-removal decorate() a recomposition
    // even if the engine's own frame invalidation was
    // swallowed by a skipped parent scope. Values do
    // not change; callers bound the repeats.
    public static void pokeTick() { bumpTick(); }

    public static float windowW() {
        touch();
        float w = winW;
        if (w > 0f) return w;
        try {
            DisplayMetrics dm = Resources.getSystem().getDisplayMetrics();
            return dm.widthPixels / dm.density;
        } catch (Throwable t) { return 360f; }
    }
    public static float windowH() {
        touch(); // 3.0.3 item 26: subscribe like windowW, else
                 // scopes reading only height never recompose
        float h = winH;
        if (h > 0f) return h;
        try {
            DisplayMetrics dm = Resources.getSystem().getDisplayMetrics();
            return dm.heightPixels / dm.density;
        } catch (Throwable t) { return 640f; }
    }
    public static boolean isLandscape() {
        return windowW() > windowH();
    }
    private static boolean bad(float v) {
        return Float.isNaN(v) || Float.isInfinite(v);
    }
    private static int tiers(float w) {
        if (w >= 840f) return 4;
        if (w >= 600f) return 3;
        return 2;
    }
    /** Recent-play grid columns: width tiers in both orientations.
     *  (Was: any landscape forced 5,shrinking recent cards;
     *  only recommended playlists were asked to be 5.) */
    public static int columns() {
        return tiers(windowW());
    }
    /** Recommended playlist columns: 5 on wide landscape. */
    public static int recColumns() {
        float w = windowW();
        if (w > windowH() && w >= 700f) return 5;
        return tiers(w);
    }

    /** Page-margin horizontal padding: landscape doubles 16..32dp
     *  (edge spacing +100%, cap 48dp so COUI internals are not
     *  blown up); portrait and other values untouched. */
    public static float padH(float v) {
        if (bad(v)) return 0f;
        if (v < 16f || v > 32f || !isLandscape()) return v;
        float out = v * 2f;
        return out > 48f ? 48f : out;
    }
    /** Identity since 2.9.100: see class doc. Lyrics button-row
     *  spacing is handled by mainRowPad/subRowPad. */
    public static float gap(float v) {
        return bad(v) ? 0f : v;
    }
    /** Lyrics progress bar + time row horizontal padding.
     *  Portrait 24. Landscape: bar length = 70% of the portrait-
     *  padded length (shorter by 30%), centered. Result >32 so
     *  padH passes it through unchanged. */
    public static float playerPad() {
        if (!isLandscape()) return 24f;
        float w = windowW();
        float pad = (w - 0.7f * (w - 48f)) / 2f;
        if (pad < 48f) pad = 48f;
        // narrow degrade: never pad past half the window
        float maxPad = Math.max(8f, (w - 120f) / 2f);
        return pad > maxPad ? maxPad : pad;
    }
    /** Lyrics main control row (52+72+52=176dp buttons,
     *  SpaceEvenly). Portrait gap ~34dp at 360dp wide; landscape
     *  padding centers the row at 244dp wide so gaps halve to
     *  ~17dp and edge spacing far exceeds +100%. */
    public static float mainRowPad() {
        if (!isLandscape()) return 24f;
        float w = windowW();
        float pad = (w - 244f) / 2f;
        if (pad < 48f) pad = 48f;
        float maxPad = Math.max(8f, (w - 176f) / 2f);
        if (pad > maxPad) pad = maxPad;
        return pad > 340f ? 340f : pad;
    }
    /** Lyrics secondary row (6 buttons x 48dp = 288dp,
     *  SpaceEvenly; 3.0.63 share button is the 6th):
     *  centered at 288dp wide, gaps roughly halved.
     *  Narrow portrait (<360dp) shrinks the padding so
     *  the 288dp row still fits (320dp window -> 16dp
     *  pads); the share button itself also shrinks
     *  below 330dp (klshare.shareBtnSize). */
    public static float subRowPad() {
        if (!isLandscape()) {
            float w = windowW();
            if (w > 0f && w < 360f) {
                float pad = (w - 288f) / 2f;
                if (pad < 8f) pad = 8f;
                if (pad > 24f) pad = 24f;
                return pad;
            }
            return 24f;
        }
        float w = windowW();
        float pad = (w - 288f) / 2f;
        if (pad < 48f) pad = 48f;
        float maxPad = Math.max(8f, (w - 288f) / 2f);
        if (pad > maxPad) pad = maxPad;
        return pad > 340f ? 340f : pad;
    }
    /** OLD nav total length, copied not estimated (2.9.107):
     *  pre-2.9.104 decorateNav was pass-through and the host
     *  bottom container (gq0) is fillMaxWidth with 14dp
     *  horizontal padding in portrait, so the NavigationBar
     *  total width was exactly windowW-28. Inside COUI
     *  NavigationBar the visible menu pill is total-136
     *  (left/right 56dp nodes + spacing), which is why
     *  requiredWidth(224/178/210) in 2.9.104-106 left only
     *  88/42/74dp for the buttons (tiny oval, buttons gone).
     *  Landscape copies the old portrait total: short side
     *  windowH-28. */
    /** Display size in base-density dp, orientation-free
     *  (long/short side). The cached window dp can inflate
     *  across rotations: each onConfigurationChanged mutates
     *  densityDpi by the 0.92 landscape scale, and a later
     *  delivered Configuration may carry screenWidthDp
     *  recomputed from that scaled dpi while densityDpi
     *  itself is reset, so the 2.9.118 alreadyScaled guard
     *  misses it and windowW grows ~1/0.92 per cycle.
     *  User screenshot 2.9.121: bar left edge at ~223dp
     *  (edgePad from an inflated ~1079dp cache vs ~776dp
     *  actual layout width), pair pushed right, nav pill
     *  flush with the right screen edge. Capping the cache
     *  at the real display size keeps split-screen windows
     *  (cache smaller) on the cached value. */
    private static float sysLongDp() {
        try {
            DisplayMetrics dm = Resources.getSystem().getDisplayMetrics();
            return Math.max(dm.widthPixels, dm.heightPixels) / dm.density;
        } catch (Throwable t) { return 100000f; }
    }
    private static float sysShortDp() {
        try {
            DisplayMetrics dm = Resources.getSystem().getDisplayMetrics();
            return Math.min(dm.widthPixels, dm.heightPixels) / dm.density;
        } catch (Throwable t) { return 100000f; }
    }
    public static float navTotal() {
        float base = isLandscape()
                ? Math.min(windowH(), sysShortDp())
                : Math.min(windowW(), sysShortDp());
        float t = base - 28f;
        // 3.0.3 item 26: the old 260dp floor broke the user's
        // fixed navTotal=shortSide-28 rule on narrow windows
        // and forced the nav wider than the window (overflow).
        // Floor removed; formula is exact in the phone range.
        // The 420dp cap stays as a tablet sanity cap only
        // (short side >448dp is outside the fixed-rule phone
        // geometry the module centring was tuned for).
        if (t < 0f) t = 0f;
        if (t > 420f) t = 420f;
        return t;
    }
    /** Floating pair geometry (landscape), 2.9.122 user:
     *  shift both components left as a whole and center by
     *  the midpoint of the play bar's LEFT edge and the
     *  nav's RIGHT edge at maximum length. The visible
     *  extent is bar 330 + rowGap + nav pill right offset:
     *  inside COUI NavigationBar the menu pill starts
     *  after the 56dp left FloatingNode and its width is
     *  navTotal-136, so the pill's right edge sits at
     *  navTotal-80 from the nav layout left; the remaining
     *  80dp (right node + slack) is invisible. Centering
     *  the layout total (old formula) therefore never
     *  centered what the user sees. Actual layout width
     *  is base window dp / 0.92 landscape density scale.
     *  Screenshot check: layout ~776dp, navTotal ~297,
     *  visible extent 330+2+217=549, edgePad ~114dp --
     *  the pair moves ~110dp left from the screenshot and
     *  the visible midpoint lands on the screen center.
     *  Component lengths, gap, animation untouched. */
    /** The two floating components as ONE module (2.9.124
     *  user: do not center the play bar alone, integrate
     *  play bar + nav as a single module and center that,
     *  play bar on the left). Module width = play bar
     *  330 + gap + nav pill right extent (navTotal-80).
     *  2.9.122/123 centered this module in formula but
     *  capped layoutW at sysLongDp(): Resources.getSystem()
     *  density does not match this device's base density,
     *  so the cap underestimated the real layout width
     *  (screenshot module 321..1341px of 2048, centre
     *  831 vs screen centre 1024 -- whole module sat left
     *  of centre). windowW() is the cached base-density
     *  window width; actual layout dp = windowW/0.92
     *  landscape density scale, no system-density cap.
     *  Rotation inflation is already normalised in
     *  apply(ctx,cfg). Component lengths/gap/animation
     *  unchanged; only the module's left edge moves so
     *  the module midpoint lands on the screen centre and
     *  the play bar sits left of centre within it. */
    public static float moduleWidth() {
        return 330f + rowGap() + (navTotal() - 80f);
    }
    // 2.9.131: measured decor size in actual layout dp.
    // Cached cfg dp proved path-dependent: fresh landscape
    // sat left of centre, portrait->landscape reverted to
    // the old right-flush position, because cfg
    // screenWidthDp/densityDpi arrive already-scaled on
    // some rotation paths and fresh on others, so
    // windowW()/0.92 both under- and over-estimates the
    // real layout width. The decor view's measured px
    // width divided by the resources density Compose
    // itself uses is the layout width by definition, on
    // every path. Listener updates it on every layout
    // (rotation included) and bumps the tick so the
    // floating pair recentres immediately.
    private static volatile float measW = 0f;
    private static volatile float measH = 0f;
    // 3.0.3 item 26: WeakReference -- the old strong static
    // reference leaked the whole Activity via its decor view.
    private static java.lang.ref.WeakReference<View> measDecorRef = null;
    private static void readMeasured(View v) {
        try {
            int w = v.getWidth(); int h = v.getHeight();
            if (w <= 0 || h <= 0) return;
            float d = v.getResources().getDisplayMetrics().density;
            if (d <= 0f) return;
            float nw = w / d; float nh = h / d;
            if (Math.abs(nw - measW) > 0.5f
                    || Math.abs(nh - measH) > 0.5f) {
                measW = nw; measH = nh; bumpTick();
            }
        } catch (Throwable t) {}
    }
    private static void ensureMeasured(Context ctx) {
        try {
            if (!(ctx instanceof Activity)) return;
            View decor = ((Activity) ctx).getWindow().getDecorView();
            if (decor == null) return;
            View prev = measDecorRef == null ? null : measDecorRef.get();
            if (decor != prev) {
                measDecorRef = new java.lang.ref.WeakReference<View>(decor);
                final java.lang.ref.WeakReference<View> self =
                        measDecorRef;
                decor.addOnLayoutChangeListener(
                    new View.OnLayoutChangeListener() {
                        public void onLayoutChange(View v, int l,
                                int t, int r, int b, int ol,
                                int ot, int orr, int ob) {
                            // Ignore stale decor of a dead Activity.
                            if (self.get() == v) readMeasured(v);
                        }
                    });
            }
            readMeasured(decor);
        } catch (Throwable t) {}
    }
    public static float edgePad() {
        if (!isLandscape()) return 14f;
        float layoutW = (measW > measH && measW > 0f)
                ? measW : windowW() / 0.92f;
        float e = (layoutW - moduleWidth()) / 2f;
        // 3.0.3 item 26 narrow-landscape degrade: the 28dp
        // floor pushed the module off the right edge when the
        // window is narrower than module+56. Component lengths
        // and navTotal formula are user-fixed, so degrade the
        // edge pad first (down to 8dp) before overflowing.
        if (e < 28f) e = layoutW >= moduleWidth() + 56f ? 28f
                : Math.max(8f, e);
        return e;
    }
    /** Row width as klanim/klmarquee expect it: the pair
     *  layout total 330 + rowGap + navTotal, so
     *  fraction() cap yields exactly the 330dp capsule
     *  and the nav travel is unchanged. Deliberately NOT
     *  windowW-2*edgePad anymore: edgePad now centers the
     *  VISIBLE extent, so the row's invisible nav tail
     *  (80dp) overflows into the right padding, still on
     *  screen. Portrait value unused by callers. */
    public static float rowW() {
        if (!isLandscape()) return windowW() - 28f;
        return 330f + rowGap() + navTotal();
    }
    public static float barPad(float v) {
        return isLandscape() ? edgePad() : v;
    }
    public static float navPad() { return 0f; }
    /** Gap between floating play bar and nav. 2.9.108 user
     *  asked only to reduce it (landscape 6 -> 2); 2.9.123
     *  user screenshot: after the 2.9.122 visible-extent
     *  centering the two components sit stuck together
     *  (bar right edge 864px, nav pill left 911px, 47px
     *  visible gap) and the animation target position is
     *  not far enough. Landscape gap 2 -> 28dp, so the
     *  nav's settled target lands 26dp farther from the
     *  bar. edgePad()/rowW() now read rowGap() instead of
     *  hardcoded 2/6, so the visible-extent midpoint stays
     *  centered, the capsule stays exactly 330dp and the
     *  nav travel trajectory is unchanged. Portrait Column
     *  spacing unchanged (10). 2.9.125 user: still too
     *  close, separate a bit more: landscape 28 -> 40dp.
     *  moduleWidth()/edgePad()/rowW() all read rowGap(),
     *  so the module stays centred as one unit.
     *  2.9.126 user: separate another 10%: 40 -> 44dp.
     *  2.9.127 user: another +8%: 44 -> 47.52dp.
     *  2.9.128 user: another +5%: 47.52 -> 49.896dp.
     *  Note the VISIBLE gap is rowGap + 56dp (the nav's
     *  invisible left FloatingNode sits between the bar
     *  and the visible pill), so +5% on rowGap is only
     *  ~+2.3% on the visible separation, and module
     *  centring moves each block only half the increase
     *  (~1.2dp each) -- why each step looks like a small
     *  piece is missing.
     *  2.9.129 user: another +20%: 49.896 -> 59.8752dp
     *  (visible gap 105.896 -> 115.8752dp).
     *  2.9.130 user: another +30%: 59.8752 -> 77.83776dp
     *  (visible gap 115.8752 -> 133.83776dp).
     *  2.9.131 user: shrink 10%: 77.83776 -> 70.053984dp
     *  (visible gap 133.83776 -> 126.053984dp). */
    public static float rowGap() {
        return isLandscape() ? 70.053984f : 10f;
    }
    public static float barFraction(float v) {
        if (bad(v)) v = 1f;
        return isLandscape() ? 0.59f : v;
    }

    // 3.0.3 item 27/28: actual layout density/fontScale as last
    // applied (Compose reads these), for klmarquee/klanim
    // measurement instead of Resources.getSystem() values.
    private static volatile float curDensity = 0f;
    private static volatile float curFontScale = 0f;
    public static float density() {
        float d = curDensity;
        if (d > 0f) return d;
        try {
            return Resources.getSystem().getDisplayMetrics().density;
        } catch (Throwable t) { return 2f; }
    }
    public static float fontScale() {
        float f = curFontScale;
        if (f > 0f) return f;
        try {
            return Resources.getSystem().getConfiguration().fontScale;
        } catch (Throwable t) { return 1f; }
    }
    private static void noteDensity(Configuration cfg, int dpi) {
        if (dpi > 0) curDensity = dpi / 160f;
        if (cfg != null && cfg.fontScale > 0f)
            curFontScale = cfg.fontScale;
    }
    private static float scaleFor(float w, float h) {
        if (w > h) return 0.92f;
        if (w >= 840f) return 1.12f;
        if (w >= 600f && h >= 480f) return 1.06f;
        return 1f;
    }
    private static int baseDpi = 0;
    private static int wroteDpi = -1;
    // 3.0.3 item 26: dpi state is per-Activity. A new Activity
    // (recreate/process restore/second window) must not inherit
    // the previous one's base/wrote pair, or alreadyScaled
    // misfires and the 0.92 scale compounds or vanishes.
    private static java.lang.ref.WeakReference<Context> dpiOwner = null;
    private static void isolateDpi(Context ctx) {
        Context prev = dpiOwner == null ? null : dpiOwner.get();
        if (ctx != null && prev != ctx) {
            dpiOwner = new java.lang.ref.WeakReference<Context>(ctx);
            baseDpi = 0;
            wroteDpi = -1;
            measW = 0f;
            measH = 0f;
        }
    }

    private static void cacheWindow(Configuration cfg) {
        if (cfg != null && cfg.screenWidthDp > 0 && cfg.screenHeightDp > 0) {
            winW = cfg.screenWidthDp;
            winH = cfg.screenHeightDp;
        }
    }
    /** onCreate path: scale densityDpi only (never fontScale). */
    public static void apply(Context ctx) {
        isolateDpi(ctx);
        ensureMeasured(ctx);
        try {
            Resources res = ctx.getResources();
            Configuration cfg = res.getConfiguration();
            cacheWindow(cfg);
            bumpTick();
            if (cfg.densityDpi <= 0) return;
            if (cfg.densityDpi != wroteDpi) baseDpi = cfg.densityDpi;
            if (baseDpi <= 0) baseDpi = cfg.densityDpi;
            int dpi = Math.round(baseDpi * scaleFor(windowW(), windowH()));
            wroteDpi = dpi;
            noteDensity(cfg, dpi);
            if (dpi != cfg.densityDpi) {
                cfg.densityDpi = dpi;
                res.updateConfiguration(cfg, null);
            }
        } catch (Throwable t) {}
    }
    /** onConfigurationChanged path: the incoming Configuration is
     *  the fresh unscaled system config and is what Compose reads
     *  density from, so scale must be written into it BEFORE
     *  super.onConfigurationChanged. (2.9.94 applied only to
     *  resources before super, so rotation lost the 0.92 scale.) */
    public static void apply(Context ctx, Configuration cfg) {
        isolateDpi(ctx);
        ensureMeasured(ctx);
        try {
            if (cfg == null || cfg.densityDpi <= 0) {
                cacheWindow(cfg);
                bumpTick();
                return;
            }
            // 2.9.118: if the delivered Configuration already
            // carries OUR scaled densityDpi (wroteDpi), it is
            // not a fresh system config: treating it as the
            // base would compound the 0.92 landscape scale on
            // every L->P->L cycle, inflating the layout dp
            // window each time and stretching the floating
            // play bar. Keep the original base and normalize
            // the cached window dp back to base density.
            boolean alreadyScaled = wroteDpi > 0 && baseDpi > 0
                    && cfg.densityDpi == wroteDpi
                    && cfg.densityDpi != baseDpi;
            cacheWindow(cfg);
            if (alreadyScaled) {
                float r = (float) cfg.densityDpi / (float) baseDpi;
                winW *= r;
                winH *= r;
            } else {
                baseDpi = cfg.densityDpi;
            }
            bumpTick();
            int dpi = Math.round(baseDpi * scaleFor(windowW(), windowH()));
            cfg.densityDpi = dpi;
            wroteDpi = dpi;
            noteDensity(cfg, dpi);
        } catch (Throwable t) {}
    }

    // ---- 2026-12-23 shared COUI overhaul: full-ratio
    // rules (pure additions; no existing value changes).
    // Every expand/transition layout should derive from
    // window dp + these breakpoints, never from a single
    // assumed phone aspect ratio, so portrait, landscape,
    // foldable, tablet, split-screen and 150% font scale
    // all follow the same rule set.

    /** Width breakpoint: 0 compact (<600dp, phones),
     *  1 medium (600-839dp, foldable/split/tablet-portrait),
     *  2 expanded (>=840dp, tablet/landscape-large).
     *  Matches the tiers() thresholds already used for
     *  grid columns. */
    public static int breakpoint() {
        float w = windowW();
        if (w >= 840f) return 2;
        if (w >= 600f) return 1;
        return 0;
    }

    /** Aspect class: 0 portrait (<0.9), 1 squarish
     *  (0.9-1.1, foldable inner / split-screen),
     *  2 landscape (>1.1). Squarish windows must not be
     *  treated as either phone orientation. */
    public static int aspectClass() {
        float w = windowW();
        float h = windowH();
        if (h <= 0f) return 0;
        float r = w / h;
        if (r > 1.1f) return 2;
        if (r >= 0.9f) return 1;
        return 0;
    }

    /** Max content width for a page/expanded container:
     *  full width on compact, capped and centred on
     *  medium/expanded so lines and cards never stretch
     *  across a tablet. Never exceeds windowW-32. */
    public static float contentMaxWidthDp() {
        float w = windowW();
        float cap = breakpoint() == 2 ? 840f
                : breakpoint() == 1 ? 640f : w;
        float max = w - 32f;
        if (max < 240f) max = Math.max(0f, w);
        return Math.min(cap, max);
    }

    /** Shared page horizontal padding by breakpoint:
     *  16 compact / 24 medium / 32 expanded, landscape
     *  compact keeps the existing doubled-edge rule via
     *  padH(16) so current pages are unchanged. */
    public static float pagePadH() {
        int b = breakpoint();
        if (b == 2) return 32f;
        if (b == 1) return 24f;
        return padH(16f);
    }

    /** Width an expanded container should morph to for a
     *  requested fraction of the window, clamped to the
     *  content cap and a 240dp floor (or the window itself
     *  on very narrow split-screen). */
    public static float expandWidthDp(float fraction) {
        if (bad(fraction) || fraction <= 0f) fraction = 1f;
        if (fraction > 1f) fraction = 1f;
        float w = windowW() * fraction;
        float cap = contentMaxWidthDp();
        if (w > cap) w = cap;
        float floor = Math.min(240f, windowW());
        return w < floor ? floor : w;
    }

    /** Clamp a dp value into [min,max], NaN-safe. */
    public static float clampDp(float v, float min,
            float max) {
        if (bad(v)) return min;
        if (v < min) return min;
        if (v > max) return max;
        return v;
    }

    /** True when the window is short enough (landscape
     *  phone / split-screen) that vertical chrome must
     *  shrink: feather bands, headers, expand targets. */
    public static boolean isShortWindow() {
        return windowH() > 0f && windowH() < 480f;
    }

    public static List chunk(List list) {
        if (list == null) return new ArrayList();
        int cols = Math.max(1, recColumns());
        ArrayList rows = new ArrayList();
        for (int i = 0; i < list.size(); i += cols) {
            int end = Math.min(i + cols, list.size());
            rows.add(new ArrayList(list.subList(i, end)));
        }
        return rows;
    }
}
