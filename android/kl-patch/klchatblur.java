// NOTE: no package decl -- root package like klchatpage
// (smali Lklchatblur;), used only by the chat page.
// No external code: written for this page, Android SDK
// Canvas/Bitmap only.
/** Frosted backdrop strip for the chat page top/bottom
 *  bars (job35-task92). The bars float over the message
 *  list; this view sits directly behind a bar and draws
 *  the list content behind it blurred, with an alpha
 *  fade at the inner edge. Capture is over the page's
 *  real base colour (scheme A, job80 task281): the
 *  message list itself is transparent, so a transparent
 *  capture left the sharp messages underneath showing
 *  through the bar while scrolling (feather ghost).
 *  The base follows the page theme via dark and matches
 *  klchatpage.bgColor() exactly -- no white block, no
 *  solid strip; the inner-edge fade still feathers to
 *  transparent. The strip also fades out entirely at the very top
 *  (top strip) / bottom (bottom strip) of the list,
 *  ramping with scroll distance like klfeather, so
 *  the first/last messages are never obscured.
 *
 *  How: capture only the strip of the source view that
 *  lies behind this view into a 1/8-scale bitmap (the
 *  downscale + bilinear upscale is the blur), draw it
 *  back full-size, then fade the inner edge with
 *  a DST_IN gradient. The source is a sibling subtree
 *  (message ScrollView / page content), never an
 *  ancestor of this view, so capture cannot recurse.
 *  Capture is clipped to the strip, so cost stays
 *  proportional to the bar, not the whole history.
 *  The page invalidates this view on scroll / new
 *  messages; between invalidations the last bitmap is
 *  redrawn as-is. */
public final class klchatblur extends android.view.View {
    private android.view.View source;
    private final boolean dark;
    private final boolean topEdge;
    private android.graphics.Bitmap snap;
    private final android.graphics.Paint paint =
            new android.graphics.Paint(
                    android.graphics.Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.Paint fadePaint =
            new android.graphics.Paint();
    private boolean capturing = false;

    public klchatblur(android.content.Context ctx,
            boolean dark, boolean topEdge) {
        super(ctx);
        this.dark = dark;
        this.topEdge = topEdge;
        setClickable(false);
        setFocusable(false);
        // dark selects the page base colour the
        // capture is composited over (pageBaseColor).
        fadePaint.setXfermode(
                new android.graphics.PorterDuffXfermode(
                        android.graphics.PorterDuff.Mode
                                .DST_IN));
    }

    /** Page base colour under the transparent message
     *  list; must match klchatpage.bgColor() exactly
     *  (dark rgb(18,18,20), light rgb(242,243,245)) so
     *  the bar strip reads as the page itself, blurred,
     *  never as a white/solid block. Dex identifier for
     *  scheme-A verification: pageBaseColor. */
    private int pageBaseColor() {
        return dark ? 0xff121214 : 0xfff2f3f5;
    }

    public void setSource(android.view.View v) {
        source = v;
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // job72 task201: first draw may have run before
        // the source was laid out / scrolled to rest,
        // leaving a transparent strip with nothing to
        // invalidate it. Recapture once attached.
        post(new Runnable() {
            public void run() { invalidate(); }
        });
    }

    @Override protected void onSizeChanged(int w, int h,
            int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (w != ow || h != oh) invalidate();
    }

    @Override protected void onDraw(
            android.graphics.Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        // Scroll-distance alpha (shared klfeather
        // rule): fully transparent at the edge the
        // strip belongs to, full once scrolled a
        // fade-tail (28dp) away from it. No scrollable
        // (state page) keeps the bar backdrop.
        android.view.View scrollable =
                klfeather.findScrollable(source);
        float ramp = 28f * getResources()
                .getDisplayMetrics().density;
        float a = scrollable == null ? 1f
                : klfeather.edgeAlpha(scrollable, topEdge,
                        (int) ramp);
        if (a <= 0.001f) return;
        capture(w, h);
        // Composite offscreen so the DST_IN fade only
        // erases this strip, not what is beneath it.
        int save = canvas.saveLayer(0, 0, w, h, null);
        if (snap != null && !snap.isRecycled()) {
            canvas.drawBitmap(snap,
                    new android.graphics.Rect(
                            0, 0, snap.getWidth(),
                            snap.getHeight()),
                    new android.graphics.RectF(0, 0, w, h),
                    paint);
        }
        if (a < 1f) {
            // Overall strip alpha via a DST_IN fill.
            android.graphics.Paint alphaPaint =
                    new android.graphics.Paint();
            alphaPaint.setColor(
                    ((int) (a * 255f)) << 24);
            alphaPaint.setXfermode(
                    new android.graphics
                            .PorterDuffXfermode(
                            android.graphics.PorterDuff
                                    .Mode.DST_IN));
            canvas.drawRect(0, 0, w, h, alphaPaint);
        }
        // Inner-edge fade: opaque at the bar, fully
        // transparent at the inner edge (bottom for the
        // top bar, top for the bottom bar).
        // Opaque over the bar (72%), then the shared
        // smoothstep falloff to exact 0 at the inner
        // edge. Alpha mask only; no colour painted.
        int stops = 9;
        int[] colors = new int[stops];
        float[] pos = new float[stops];
        for (int i = 0; i < stops; i++) {
            float t = i / (float) (stops - 1);
            float u = t <= 0.72f ? 0f
                    : (t - 0.72f) / 0.28f;
            float smooth = u * u * (3f - 2f * u);
            int alpha = Math.round(255f * (1f - smooth));
            colors[i] = (alpha << 24);
            pos[i] = t;
        }
        android.graphics.LinearGradient grad =
                new android.graphics.LinearGradient(
                        0, topEdge ? 0 : h,
                        0, topEdge ? h : 0,
                        colors, pos,
                        android.graphics.Shader.TileMode
                                .CLAMP);
        fadePaint.setShader(grad);
        canvas.drawRect(0, 0, w, h, fadePaint);
        canvas.restoreToCount(save);
    }

    private void capture(int w, int h) {
        if (capturing || source == null) return;
        int sw = Math.max(1, w / klfeather.CAPTURE_SCALE);
        int sh = Math.max(1, h / klfeather.CAPTURE_SCALE);
        try {
            if (snap == null || snap.getWidth() != sw
                    || snap.getHeight() != sh) {
                if (snap != null) snap.recycle();
                snap = android.graphics.Bitmap.createBitmap(
                        sw, sh,
                        android.graphics.Bitmap.Config
                                .ARGB_8888);
            }
            // Offset of this strip inside the source, in
            // source coordinates (both on screen).
            int[] mine = new int[2];
            int[] theirs = new int[2];
            getLocationOnScreen(mine);
            source.getLocationOnScreen(theirs);
            int dx = mine[0] - theirs[0];
            int dy = mine[1] - theirs[1];
            // Scheme A: fill with the page base colour
            // first, then draw the (transparent-backed)
            // list over it, so the blurred copy is
            // opaque over the bar and covers the sharp
            // messages beneath; only the inner-edge
            // DST_IN fade lets content through again.
            snap.eraseColor(pageBaseColor());
            android.graphics.Canvas c =
                    new android.graphics.Canvas(snap);
            capturing = true;
            c.scale(1f / klfeather.CAPTURE_SCALE,
                    1f / klfeather.CAPTURE_SCALE);
            // Clip AFTER translate (job54 task135
            // rework, severe 1): clipRect uses the
            // current matrix; clipping right after
            // scale() put the device clip at
            // [dy/8,(dy+h)/8], missing the h/8-tall
            // bitmap for the bottom strip (dy >> h)
            // so it captured nothing. After
            // translate the rect maps to
            // [0,w/8] x [0,h/8].
            c.translate(-dx, -dy);
            c.clipRect(dx, dy, dx + w, dy + h);
            source.draw(c);
        } catch (Throwable t) {
            // A blur failure leaves the strip
            // transparent; never a white block, never
            // a crash.
            try { if (snap != null) snap.eraseColor(0); }
            catch (Throwable ignored) {}
        } finally {
            capturing = false;
        }
    }
}
