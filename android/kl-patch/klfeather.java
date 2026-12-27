// NOTE: no package decl -- compiled in root package,
// injected at smali root like klcouiui/klchatblur.
// No external code: written for this app, Android SDK
// Canvas/Bitmap only (same capture technique the chat
// page's klchatblur already ships).
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

/** Top/bottom feather-blur band for sliding interfaces
 *  (job54 task135, user ruling: blur only, NO white
 *  base; nothing obscured at the very top/bottom;
 *  resident buttons above the feather).
 *
 *  One shared rule for every page (klcouiui.addFeather
 *  is the only entry point): 56dp band, capped at 10%
 *  of the scrollable height, floored at 28dp; the
 *  scrollable content behind the band is captured at
 *  1/8 scale and drawn back bilinear (downscale +
 *  upscale is the blur, klchatblur-proven), faded into
 *  the content with a DST_IN alpha mask (smoothstep,
 *  opaque at the edge, exact 0 at the inner end). No
 *  tint, no base colour, no white gradient: where the
 *  captured content is transparent the band stays
 *  transparent, and a capture failure draws nothing.
 *
 *  Band bounds follow the scrollable's own bounds
 *  inside the host frame, so resident bars outside the
 *  scroll region (top rows, bottom button bars) are
 *  never covered; klcouiui additionally brings direct
 *  resident siblings in front of the band. The band
 *  itself is never clickable/focusable, so touches
 *  always reach content and buttons under/over it.
 *
 *  Alpha ramps with scroll distance from the edge
 *  (smoothstep over the band height): scrolled to the
 *  top -> top band fully transparent, first content
 *  clear; scrolled to the bottom -> bottom band fully
 *  transparent, last content clear; in between, the
 *  side that still has content shows its band;
 *  content that fits (not scrollable) shows neither.
 *  A host with no scrollable at all but a single plain
 *  content view (avatar crop photo) keeps the band as
 *  a decorative edge blur; a static ViewGroup page
 *  gets no band. */
public final class klfeather extends View {
    public static final float BAND_DP = 56f;
    public static final float BAND_MIN_DP = 28f;
    public static final int CAPTURE_SCALE = 8;

    private final FrameLayout host;
    private final boolean topEdge;
    private final float dp;
    private final Paint paint =
            new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint fadePaint = new Paint();
    private Bitmap snap;
    private boolean capturing = false;
    private View scrollable;
    private boolean decorative = false;
    private float edgeAlpha = 0f;
    // Explicit mode (Compose dialog lists, job54
    // task135 rework): the scrollable is not a View,
    // so klcouiui supplies its bounds in host
    // coordinates, the edge alpha and the capture
    // source (the dialog ComposeView) from the
    // accessibility semantics tree. Same band height
    // rule, same mask, same no-white-base capture.
    private Rect explicitBounds;
    private View explicitSource;
    private boolean explicit = false;
    private int lastScrollY = Integer.MIN_VALUE;
    private boolean listenersOn = false;

    private final ViewTreeObserver.OnScrollChangedListener
            scrollListener =
            new ViewTreeObserver.OnScrollChangedListener() {
        public void onScrollChanged() { update(true); }
    };
    private final ViewTreeObserver.OnGlobalLayoutListener
            layoutListener =
            new ViewTreeObserver.OnGlobalLayoutListener() {
        public void onGlobalLayout() { update(false); }
    };

    public klfeather(Context ctx, FrameLayout host,
            boolean topEdge, float dp) {
        super(ctx);
        this.host = host;
        this.topEdge = topEdge;
        this.dp = dp;
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(
                IMPORTANT_FOR_ACCESSIBILITY_NO);
        fadePaint.setXfermode(new PorterDuffXfermode(
                PorterDuff.Mode.DST_IN));
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!listenersOn) {
            ViewTreeObserver o = getViewTreeObserver();
            o.addOnScrollChangedListener(scrollListener);
            o.addOnGlobalLayoutListener(layoutListener);
            listenersOn = true;
        }
        post(new Runnable() {
            public void run() { update(true); }
        });
    }

    @Override protected void onDetachedFromWindow() {
        if (listenersOn) {
            ViewTreeObserver o = getViewTreeObserver();
            if (o.isAlive()) {
                o.removeOnScrollChangedListener(
                        scrollListener);
                o.removeOnGlobalLayoutListener(
                        layoutListener);
            }
            listenersOn = false;
        }
        super.onDetachedFromWindow();
    }

    /** Largest visible vertical scrollable under root
     *  (root itself included), or null. Horizontal-only
     *  scrollers never count: this feather is for the
     *  top/bottom edges of vertical sliding. */
    public static View findScrollable(View root) {
        if (root == null) return null;
        View best = null;
        long bestArea = 0;
        java.util.ArrayDeque<View> stack =
                new java.util.ArrayDeque<View>();
        stack.push(root);
        while (!stack.isEmpty()) {
            View v = stack.pop();
            if (v instanceof klfeather
                    || v instanceof klchatblur) continue;
            if (v.getVisibility() != VISIBLE) continue;
            if (isVerticalScrollable(v)) {
                long area = (long) v.getWidth()
                        * (long) v.getHeight();
                if (area > bestArea) {
                    bestArea = area;
                    best = v;
                }
            }
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++)
                    stack.push(g.getChildAt(i));
            }
        }
        return best;
    }

    private static boolean isVerticalScrollable(View v) {
        if (v instanceof HorizontalScrollView) return false;
        if (v instanceof ScrollView) return true;
        String n = v.getClass().getName();
        if (n.endsWith("NestedScrollView")
                || n.endsWith("RecyclerView")
                || n.endsWith("ListView")
                || n.endsWith("GridView")
                || n.endsWith("WebView")) return true;
        try {
            return v.canScrollVertically(-1)
                    || v.canScrollVertically(1);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Distance in px the content can still move
     *  toward the given edge (0 = already there). */
    public static int edgeDistance(View s, boolean top) {
        if (s == null) return 0;
        try {
            if (s instanceof ScrollView) {
                ScrollView sv = (ScrollView) s;
                if (top) return Math.max(0, sv.getScrollY());
                View child = sv.getChildCount() > 0
                        ? sv.getChildAt(0) : null;
                if (child == null) return 0;
                int range = child.getHeight()
                        + sv.getPaddingTop()
                        + sv.getPaddingBottom()
                        - sv.getHeight();
                return Math.max(0, range - sv.getScrollY());
            }
            // RecyclerView/ListView/WebView: public
            // compute*Scroll* methods, reached by name
            // because the classes are obfuscated here.
            java.lang.reflect.Method off = s.getClass()
                    .getMethod("computeVerticalScrollOffset");
            java.lang.reflect.Method rng = s.getClass()
                    .getMethod("computeVerticalScrollRange");
            java.lang.reflect.Method ext = s.getClass()
                    .getMethod("computeVerticalScrollExtent");
            int o = ((Number) off.invoke(s)).intValue();
            int r = ((Number) rng.invoke(s)).intValue();
            int e = ((Number) ext.invoke(s)).intValue();
            return top ? Math.max(0, o)
                    : Math.max(0, r - o - e);
        } catch (Throwable t) {
            try {
                return s.canScrollVertically(top ? -1 : 1)
                        ? Integer.MAX_VALUE / 2 : 0;
            } catch (Throwable t2) {
                return 0;
            }
        }
    }

    /** Shared alpha rule: 0 at the edge, smoothstep
     *  to 1 once scrolled a full ramp distance away. */
    public static float edgeAlpha(View s, boolean top,
            int rampPx) {
        if (s == null) return 1f;
        int d = edgeDistance(s, top);
        if (d <= 0) return 0f;
        if (rampPx <= 0) return 1f;
        float t = Math.min(1f, d / (float) rampPx);
        return t * t * (3f - 2f * t);
    }

    private View contentView() {
        for (int i = 0; i < host.getChildCount(); i++) {
            View c = host.getChildAt(i);
            if (!(c instanceof klfeather)) return c;
        }
        return null;
    }

    private int bandHeightPx(int scrollH) {
        int h = (int) (BAND_DP * dp);
        if (scrollH > 0) {
            int cap = (int) (scrollH * 0.10f);
            int floor = (int) (BAND_MIN_DP * dp);
            if (h > cap) h = Math.max(floor, cap);
            if (h > scrollH / 3 && scrollH / 3 > 0)
                h = Math.max(1, scrollH / 3);
        }
        return Math.max(1, h);
    }

    /** Re-find the scrollable (pages rebuild their
     *  scroll views), re-place the band over its edge,
     *  re-derive alpha. Cheap; called on scroll and
     *  layout. Invalidates only when something the
     *  draw depends on actually changed, or when the
     *  caller knows content scrolled under the band. */
    /** Explicit anchor for Compose dialog lists:
     *  bounds of the scrollable node in host
     *  coordinates, edge alpha already derived with
     *  the shared smoothstep rule, capture source =
     *  the view that draws the list (ComposeView).
     *  Resident dialog title/buttons sit outside the
     *  scrollable node bounds, so the band never
     *  covers them; the band stays non-clickable. */
    public void setExplicit(Rect bounds, float alpha,
            View source) {
        explicit = true;
        explicitSource = source;
        if (bounds == null || bounds.width() <= 0
                || bounds.height() <= 0) {
            explicitBounds = null;
            if (edgeAlpha != 0f) {
                edgeAlpha = 0f;
                setAlpha(0f);
                setVisibility(INVISIBLE);
            }
            return;
        }
        boolean changed = explicitBounds == null
                || !explicitBounds.equals(bounds)
                || alpha != edgeAlpha;
        explicitBounds = new Rect(bounds);
        int bandH = bandHeightPx(bounds.height());
        FrameLayout.LayoutParams lp =
                (FrameLayout.LayoutParams) getLayoutParams();
        if (lp == null) return;
        int wantTop = bounds.top - host.getPaddingTop();
        int wantBottom = host.getHeight() - bounds.bottom
                - host.getPaddingBottom();
        int wantLeft = bounds.left - host.getPaddingLeft();
        if (lp.width != bounds.width()
                || lp.height != bandH
                || lp.leftMargin != wantLeft
                || (topEdge && lp.topMargin != wantTop)
                || (!topEdge
                    && lp.bottomMargin != wantBottom)) {
            lp.width = bounds.width();
            lp.height = bandH;
            lp.leftMargin = wantLeft;
            lp.gravity = Gravity.LEFT
                    | (topEdge ? Gravity.TOP
                               : Gravity.BOTTOM);
            if (topEdge) lp.topMargin = wantTop;
            else lp.bottomMargin = wantBottom;
            setLayoutParams(lp);
            changed = true;
        }
        if (alpha != edgeAlpha) {
            edgeAlpha = alpha;
            setAlpha(alpha);
            changed = true;
        }
        int vis = alpha <= 0.001f ? INVISIBLE : VISIBLE;
        if (getVisibility() != vis) setVisibility(vis);
        if (changed && vis == VISIBLE) invalidate();
    }

    private void update(boolean scrolled) {
        if (explicit) {
            // Bounds/alpha are pushed by klcouiui's
            // dialog refresher; a scroll under the
            // band still needs a fresh capture.
            if (scrolled && edgeAlpha > 0.001f
                    && getVisibility() == VISIBLE)
                invalidate();
            return;
        }
        if (host == null || host.getWidth() <= 0) return;
        View found = findScrollable(host);
        View anchor = found;
        decorative = false;
        if (anchor == null) {
            View c = contentView();
            if (c != null && !(c instanceof ViewGroup)
                    && c.getWidth() > 0) {
                anchor = c;
                decorative = true;
            }
        }
        boolean changed = scrolled || found != scrollable;
        scrollable = found;
        if (anchor == null) {
            if (edgeAlpha != 0f) {
                edgeAlpha = 0f;
                setAlpha(0f);
                setVisibility(INVISIBLE);
            }
            return;
        }
        int[] mine = new int[2];
        int[] hosts = new int[2];
        anchor.getLocationOnScreen(mine);
        host.getLocationOnScreen(hosts);
        int dx = mine[0] - hosts[0];
        int dy = mine[1] - hosts[1];
        int bandH = bandHeightPx(anchor.getHeight());
        FrameLayout.LayoutParams lp =
                (FrameLayout.LayoutParams) getLayoutParams();
        if (lp == null) return;
        int wantW = anchor.getWidth();
        int wantLeft = dx - host.getPaddingLeft();
        int wantTop = dy - host.getPaddingTop();
        int wantBottom = host.getHeight()
                - (dy + anchor.getHeight())
                - host.getPaddingBottom();
        if (lp.width != wantW || lp.height != bandH
                || lp.leftMargin != wantLeft
                || (topEdge && lp.topMargin != wantTop)
                || (!topEdge
                    && lp.bottomMargin != wantBottom)) {
            lp.width = wantW;
            lp.height = bandH;
            lp.leftMargin = wantLeft;
            lp.gravity = Gravity.LEFT
                    | (topEdge ? Gravity.TOP
                               : Gravity.BOTTOM);
            if (topEdge) lp.topMargin = wantTop;
            else lp.bottomMargin = wantBottom;
            setLayoutParams(lp);
            changed = true;
        }
        float a = decorative ? 1f
                : edgeAlpha(scrollable, topEdge, bandH);
        if (a != edgeAlpha) {
            edgeAlpha = a;
            setAlpha(a);
            changed = true;
        }
        int vis = a <= 0.001f ? INVISIBLE : VISIBLE;
        if (getVisibility() != vis) setVisibility(vis);
        int sy = scrollable != null
                ? scrollable.getScrollY() : 0;
        if (sy != lastScrollY) {
            lastScrollY = sy;
            changed = true;
        }
        if (changed && vis == VISIBLE) invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || edgeAlpha <= 0.001f) return;
        View source = explicit ? explicitSource
                : scrollable != null
                ? scrollable : contentView();
        if (source == null) return;
        capture(source, w, h);
        if (snap == null || snap.isRecycled()) return;
        int save = canvas.saveLayer(0, 0, w, h, null);
        canvas.drawBitmap(snap,
                new Rect(0, 0, snap.getWidth(),
                        snap.getHeight()),
                new RectF(0, 0, w, h), paint);
        // Alpha mask only (black = opaque in DST_IN);
        // no colour is painted by the feather itself.
        int stops = 9;
        int[] colors = new int[stops];
        float[] pos = new float[stops];
        for (int i = 0; i < stops; i++) {
            float t = i / (float) (stops - 1);
            float smooth = t * t * (3f - 2f * t);
            int alpha = Math.round(255f * (1f - smooth));
            colors[i] = (alpha << 24);
            pos[i] = t;
        }
        fadePaint.setShader(new LinearGradient(
                0, topEdge ? 0 : h, 0, topEdge ? h : 0,
                colors, pos, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, fadePaint);
        canvas.restoreToCount(save);
    }

    private void capture(View source, int w, int h) {
        if (capturing) return;
        int sw = Math.max(1, w / CAPTURE_SCALE);
        int sh = Math.max(1, h / CAPTURE_SCALE);
        try {
            if (snap == null || snap.getWidth() != sw
                    || snap.getHeight() != sh) {
                if (snap != null) snap.recycle();
                snap = Bitmap.createBitmap(sw, sh,
                        Bitmap.Config.ARGB_8888);
            } else {
                snap.eraseColor(0);
            }
            int[] mine = new int[2];
            int[] theirs = new int[2];
            getLocationOnScreen(mine);
            source.getLocationOnScreen(theirs);
            int dx = mine[0] - theirs[0];
            int dy = mine[1] - theirs[1];
            Canvas c = new Canvas(snap);
            capturing = true;
            c.scale(1f / CAPTURE_SCALE,
                    1f / CAPTURE_SCALE);
            // Clip AFTER translate (job54 task135
            // rework, severe 1): clipRect is
            // transformed by the current matrix, so
            // clipping right after scale() put the
            // device clip at [dy/8,(dy+h)/8] -- for a
            // bottom band (dy >> h) that misses the
            // h/8-tall bitmap entirely and the snap
            // stayed transparent. After translate the
            // same rect maps to [0,w/8] x [0,h/8].
            c.translate(-dx, -dy);
            c.clipRect(dx, dy, dx + w, dy + h);
            source.draw(c);
        } catch (Throwable t) {
            // Blur is decoration; a capture failure
            // leaves the band transparent, never a
            // white block and never a crash.
            if (snap != null) {
                try { snap.eraseColor(0); }
                catch (Throwable ignored) {}
            }
        } finally {
            capturing = false;
        }
    }
}
