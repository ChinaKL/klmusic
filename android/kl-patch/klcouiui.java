// NOTE: no package decl -- compiled in root package,
// injected at smali root like klchatbtn/klcouslider.
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared COUI layout kit for third-level pages
 *  (音效/模型/聊天/管理/公告): page/card colours,
 *  20dp grouped cards, grey section titles, hairline
 *  dividers and the top+bottom feather blur for
 *  sliding interfaces (klfeather: captured-content
 *  blur only, no white base, transparent at the very
 *  top/bottom, resident buttons above the band,
 *  non-clickable so touches pass through).
 *  Interactive controls stay real COUI components
 *  (klchatbtn/klcoubtn/klcouslider/klchatinput/
 *  klchatdlg); this kit only does layout chrome. */
public final class klcouiui {
    private klcouiui() {}

    public static int bg(boolean dark) {
        return dark ? Color.rgb(18, 18, 20)
                    : Color.rgb(242, 243, 245);
    }
    public static int card(boolean dark) {
        return dark ? Color.rgb(28, 28, 32) : Color.WHITE;
    }
    public static int title(boolean dark) {
        return dark ? Color.WHITE : Color.rgb(20, 20, 20);
    }
    public static int body(boolean dark) {
        return dark ? Color.rgb(200, 200, 200)
                    : Color.rgb(60, 60, 60);
    }
    public static int sub(boolean dark) {
        return dark ? Color.rgb(150, 150, 155)
                    : Color.rgb(130, 130, 135);
    }
    public static GradientDrawable rounded(int color,
            float radiusDp, float dp) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(radiusDp * dp);
        g.setColor(color);
        return g;
    }
    /** COUI grouped card: white/dark, 20dp radius,
     *  16dp padding, 12dp bottom margin. */
    public static LinearLayout cardView(Context ctx,
            boolean dark, float dp) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundedStroke(card(dark), dark
                ? Color.argb(36, 255, 255, 255)
                : Color.argb(18, 0, 0, 0), 20, dp));
        int p = (int) (16 * dp);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (12 * dp);
        c.setLayoutParams(lp);
        return c;
    }
    /** Grey small section title above a card (COUI
     *  Settings template). */
    public static TextView section(Context ctx,
            String s, boolean dark, float dp) {
        TextView v = new TextView(ctx);
        v.setText(s);
        v.setTextSize(13);
        v.setTextColor(sub(dark));
        v.setPadding((int) (4 * dp), (int) (10 * dp),
                (int) (4 * dp), (int) (6 * dp));
        return v;
    }
    public static TextView bodyText(Context ctx,
            String s, boolean dark, float size) {
        TextView v = new TextView(ctx);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(body(dark));
        v.setLineSpacing(0, 1.25f);
        return v;
    }
    public static View divider(Context ctx,
            boolean dark, float dp) {
        View v = new View(ctx);
        v.setBackgroundColor(dark
                ? Color.argb(40, 255, 255, 255)
                : Color.argb(24, 0, 0, 0));
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, (int) dp));
        lp.topMargin = (int) (10 * dp);
        lp.bottomMargin = (int) (10 * dp);
        v.setLayoutParams(lp);
        return v;
    }
    /** First card of a page, tinted like the file-manager
     *  example's favourites card (klplaylistpage
     *  TINT_FAV translucent accent, same 20dp radius /
     *  16dp padding / 12dp bottom margin as cardView).
     *  Holds the page status line. */
    public static LinearLayout statusCard(Context ctx,
            boolean dark, float dp) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundedStroke(
                dark ? Color.argb(46, 47, 123, 255)
                     : Color.argb(36, 47, 123, 255),
                dark ? Color.argb(36, 255, 255, 255)
                     : Color.argb(18, 0, 0, 0), 20, dp));
        int p = (int) (16 * dp);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (12 * dp);
        c.setLayoutParams(lp);
        return c;
    }
    /** COUI native expand/navigation arrow: COUI's own
     *  coui_pop_up_next drawable (com.itos.coui
     *  R$drawable, ItosEO/COUI-Kit MPL-2.0, already in
     *  this tree; MenuKt renders it as a 14x24dp
     *  CouiIcon for submenu rows). Not a text glyph,
     *  not a hand-drawn imitation. Tinted with the
     *  body colour so it works in dark mode. */
    public static ImageView arrowView(Context ctx,
            float dp, int tint, String desc) {
        ImageView arrow = new ImageView(ctx);
        int arrowId = ctx.getResources().getIdentifier(
                "coui_pop_up_next", "drawable",
                ctx.getPackageName());
        if (arrowId != 0) arrow.setImageResource(arrowId);
        arrow.setColorFilter(tint);
        arrow.setContentDescription(desc);
        arrow.setLayoutParams(new LinearLayout.LayoutParams(
                (int) (14 * dp), (int) (24 * dp)));
        return arrow;
    }
    /** File-manager list row (klplaylistpage card-row
     * 口径): title left (16sp), optional subtitle under
     *  it (13sp sub colour), native arrow right, whole
     *  row is the tap target with COUI press feedback.
     *  Caller adds divider() between rows inside a
     *  cardView. Minimum height 64dp like the example's
     *  smallest card row. */
    public static LinearLayout navRow(Context ctx,
            boolean dark, float dp, String titleText,
            String subText, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight((int) (64 * dp));
        row.setPadding(0, (int) (8 * dp), 0, (int) (8 * dp));
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(ctx);
        t.setText(titleText);
        t.setTextSize(16);
        t.setTextColor(title(dark));
        texts.addView(t);
        if (subText != null && !subText.isEmpty()) {
            TextView s = new TextView(ctx);
            s.setText(subText);
            s.setTextSize(13);
            s.setTextColor(sub(dark));
            s.setPadding(0, (int) (3 * dp), 0, 0);
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(arrowView(ctx, dp, body(dark), titleText));
        if (click != null) {
            row.setClickable(true);
            row.setFocusable(true);
            klcouimotion.attachPressFeedback(row);
            row.setOnClickListener(click);
        }
        return row;
    }
    /** Blur companion for a shared expand/collapse:
     *  klcouimotion morphs height/alpha/rise but
     *  exposes no per-frame hook, so the 凝光 blur
     *  radius runs on the same duration/curve here
     *  and clears at the end. One shared copy for
     *  every expandable card (was duplicated per
     *  page). */
    public static void blurCompanion(final View v,
            boolean expanding, float dp) {
        if (v == null) return;
        Object old = v.getTag();
        if (old instanceof android.animation.ValueAnimator)
            ((android.animation.ValueAnimator) old).cancel();
        if (klcouimotion.reducedMotion(v.getContext())) {
            klcouimotion.clearBlur(v);
            return;
        }
        float r = 14f * dp;
        final android.animation.ValueAnimator a =
                android.animation.ValueAnimator.ofFloat(
                        expanding ? r : 0f, expanding ? 0f : r);
        a.setDuration(expanding
                ? klcouimotion.DUR_EXPAND_MS
                : klcouimotion.DUR_COLLAPSE_MS);
        a.setInterpolator(expanding
                ? klcouimotion.enterInterpolator()
                : klcouimotion.exitInterpolator());
        a.addUpdateListener(new android.animation
                .ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(
                    android.animation.ValueAnimator va) {
                klcouimotion.setBlur(v,
                        (Float) va.getAnimatedValue());
            }
        });
        a.addListener(new android.animation
                .AnimatorListenerAdapter() {
            public void onAnimationEnd(
                    android.animation.Animator an) {
                klcouimotion.clearBlur(v);
                if (v.getTag() == a) v.setTag(null);
            }
        });
        v.setTag(a);
        a.start();
    }
    /** Expandable info card, one shared implementation
     *  for 音质/音效/逐字模型 pages: heading row (bold
     *  15sp title left, COUI native arrow right) over
     *  a 14sp body. Tap the heading row: expand AND
     *  collapse both run the shared COUI morph
     *  (klcouimotion.toggle, reversible mid-flight)
     *  with synced blur; the arrow stays put (COUI's
     *  up/down double chevron is its expandable
     *  affordance), state shows in the body, the
     *  arrow alpha (full expanded / 0.4 collapsed)
     *  and the content description. */
    public static LinearLayout expandCard(Context ctx,
            boolean dark, final float dp,
            final String head, String bodyText) {
        LinearLayout c = cardView(ctx, dark, dp);
        LinearLayout headRow = new LinearLayout(ctx);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        headRow.setMinimumHeight((int) (40 * dp));
        TextView h = new TextView(ctx);
        h.setText(head);
        h.setTextSize(15);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(title(dark));
        headRow.addView(h, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final ImageView arrow = arrowView(ctx, dp,
                body(dark), head + " 已展开");
        headRow.addView(arrow);
        c.addView(headRow);
        final TextView b = new TextView(ctx);
        b.setText(bodyText);
        b.setTextSize(14);
        b.setTextColor(body(dark));
        b.setLineSpacing(0, 1.25f);
        b.setPadding(0, (int) (6 * dp), 0, 0);
        c.addView(b);
        headRow.setClickable(true);
        headRow.setFocusable(true);
        klcouimotion.attachPressFeedback(headRow);
        headRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean expanding =
                        !klcouimotion.isExpanded(b);
                arrow.setContentDescription(head
                        + (expanding ? " 已展开" : " 已折叠"));
                arrow.animate()
                        .alpha(expanding ? 1f : 0.4f)
                        .setDuration(klcouimotion.DUR_POP_MS)
                        .setInterpolator(expanding
                                ? klcouimotion
                                        .enterInterpolator()
                                : klcouimotion
                                        .exitInterpolator())
                        .start();
                blurCompanion(b, expanding, dp);
                klcouimotion.toggle(b);
            }
        });
        return c;
    }
    /** Feather edge selectors for addFeather. */
    public static final int EDGE_TOP = 1;
    public static final int EDGE_BOTTOM = 2;

    /** Feather band height in px: 56dp normally,
     *  capped at 10% of the host height, floored at
     *  28dp (klfeather re-derives the same rule from
     *  the scrollable's own height once laid out). */
    public static int featherHeightPx(FrameLayout host,
            float dp) {
        int h = (int) (klfeather.BAND_DP * dp);
        if (host != null && host.getHeight() > 0) {
            int cap = (int) (host.getHeight() * 0.10f);
            int floor = (int) (klfeather.BAND_MIN_DP * dp);
            if (h > cap) h = Math.max(floor, cap);
        }
        return h;
    }

    private static boolean hasClickable(View v) {
        if (v == null || v instanceof klfeather) return false;
        if (v.isClickable() || v.isFocusable()) return true;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g =
                    (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++)
                if (hasClickable(g.getChildAt(i)))
                    return true;
        }
        return false;
    }

    private static boolean containsView(View root,
            View target) {
        if (root == target) return true;
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup g =
                    (android.view.ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++)
                if (containsView(g.getChildAt(i), target))
                    return true;
        }
        return false;
    }

    /** Top+bottom feather-blur bands over the sliding
     *  area (job54 task135): blur only, no white base,
     *  transparent at the very top/bottom, band bounds
     *  follow the scrollable so resident bars outside
     *  the scroll region are never covered, and direct
     *  resident siblings with clickable content are
     *  brought in front of the band (buttons added
     *  after this call are in front by construction).
     *  The band is never clickable/focusable. Call
     *  after the content is added to the host. */
    public static void addFeather(FrameLayout host,
            boolean dark, float dp, int edges) {
        if (host == null) return;
        // Any feathered page also watches for dialog
        // windows opened above it (severe 3).
        if (host.getContext()
                instanceof android.app.Activity)
            watchDialogs((android.app.Activity)
                    host.getContext());
        // Resident direct siblings (not the scrollable
        // and not an ancestor of it) must stay above
        // the feather, visually and for touches.
        View scrollable = klfeather.findScrollable(host);
        java.util.List<View> residents =
                new java.util.ArrayList<View>();
        if (scrollable != null) {
            for (int i = 0; i < host.getChildCount(); i++) {
                View c = host.getChildAt(i);
                if (c instanceof klfeather) continue;
                if (containsView(c, scrollable)) continue;
                if (hasClickable(c)) residents.add(c);
            }
        }
        int h = featherHeightPx(host, dp);
        if ((edges & EDGE_TOP) != 0) {
            klfeather top = new klfeather(
                    host.getContext(), host, true, dp);
            FrameLayout.LayoutParams tlp =
                    new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, h);
            tlp.gravity = Gravity.TOP;
            host.addView(top, tlp);
        }
        if ((edges & EDGE_BOTTOM) != 0) {
            klfeather bottom = new klfeather(
                    host.getContext(), host, false, dp);
            FrameLayout.LayoutParams blp =
                    new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, h);
            blp.gravity = Gravity.BOTTOM;
            host.addView(bottom, blp);
        }
        for (View r : residents) r.bringToFront();
    }

    public static void addFeather(FrameLayout host,
            boolean dark, float dp) {
        addFeather(host, dark, dp, EDGE_TOP | EDGE_BOTTOM);
    }

    // ---- dialog feather (job54 task135 rework,
    // severe 3): sliding lists inside popups get the
    // same klfeather bands as pages. Native
    // AlertDialog lists/message scroll views are real
    // Views: bands overlay the dialog decor and
    // follow the scrollable's own bounds, so the
    // title and resident dialog buttons (outside the
    // list bounds) are never covered and the band
    // never intercepts touches. COUI Compose dialogs
    // (song/lyrics menus, playlist queue, single
    // choice) have no scrollable View; their list
    // bounds + edge state come from the Compose
    // accessibility semantics tree and drive
    // klfeather explicit mode with the ComposeView
    // as capture source. No white base anywhere:
    // same captured-content blur as pages.
    // The old addSheen/sheen white overlay API was
    // removed here (no callers; white overlay over a
    // sliding area violates the no-white-base rule).

    private static boolean hasFeather(FrameLayout host) {
        for (int i = 0; i < host.getChildCount(); i++)
            if (host.getChildAt(i) instanceof klfeather)
                return true;
        return false;
    }

    /** Feather a native dialog's internal sliding
     *  list/message area. Call right after show();
     *  attachment is posted so the decor is laid
     *  out first. Safe to call more than once. */
    public static void addFeatherToDialog(
            android.app.Dialog d, final boolean dark) {
        try {
            if (d == null || d.getWindow() == null) return;
            final View decor = d.getWindow().getDecorView();
            if (decor == null) return;
            decor.post(new Runnable() {
                public void run() {
                    attachDialogFeather(decor, dark);
                }
            });
        } catch (Throwable ignored) {}
    }

    static void attachDialogFeather(final View decor,
            boolean dark) {
        try {
            if (!(decor instanceof FrameLayout)) return;
            final FrameLayout host = (FrameLayout) decor;
            if (hasFeather(host)) return;
            float dp = host.getResources()
                    .getDisplayMetrics().density;
            if (klfeather.findScrollable(host) != null) {
                addFeather(host, dark, dp);
                return;
            }
            final View compose = findComposeView(host);
            if (compose == null) return;
            int h = featherHeightPx(host, dp);
            final klfeather top = new klfeather(
                    host.getContext(), host, true, dp);
            FrameLayout.LayoutParams tlp =
                    new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, h);
            tlp.gravity = Gravity.TOP;
            host.addView(top, tlp);
            final klfeather bottom = new klfeather(
                    host.getContext(), host, false, dp);
            FrameLayout.LayoutParams blp =
                    new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, h);
            blp.gravity = Gravity.BOTTOM;
            host.addView(bottom, blp);
            top.setExplicit(null, 0f, compose);
            bottom.setExplicit(null, 0f, compose);
            final long[] last = new long[1];
            host.getViewTreeObserver()
                    .addOnPreDrawListener(
                    new android.view.ViewTreeObserver
                            .OnPreDrawListener() {
                public boolean onPreDraw() {
                    long now = android.os.SystemClock
                            .uptimeMillis();
                    if (now - last[0] >= 120L) {
                        last[0] = now;
                        refreshComposeFeather(host,
                                compose, top, bottom);
                    }
                    return true;
                }
            });
            host.post(new Runnable() {
                public void run() {
                    refreshComposeFeather(host, compose,
                            top, bottom);
                }
            });
        } catch (Throwable ignored) {}
    }

    private static View findComposeView(View root) {
        java.util.ArrayDeque<View> stack =
                new java.util.ArrayDeque<View>();
        stack.push(root);
        while (!stack.isEmpty()) {
            View v = stack.pop();
            if (v.getClass().getName()
                    .contains("ComposeView")) return v;
            if (v instanceof android.view.ViewGroup) {
                android.view.ViewGroup g =
                        (android.view.ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++)
                    stack.push(g.getChildAt(i));
            }
        }
        return null;
    }

    private static float smoothstep(float t) {
        t = Math.max(0f, Math.min(1f, t));
        return t * t * (3f - 2f * t);
    }

    /** Read the largest scrollable semantics node in
     *  the dialog ComposeView and push its bounds +
     *  edge alphas to the bands. At the very
     *  top/bottom the matching band alpha is 0;
     *  a list that fits (no scroll range/actions)
     *  gets no band. Any failure leaves bands
     *  transparent, never a white block. */
    private static void refreshComposeFeather(
            FrameLayout host, View compose,
            klfeather top, klfeather bottom) {
        android.view.accessibility
                .AccessibilityNodeInfo root = null;
        try {
            root = compose.createAccessibilityNodeInfo();
            if (root == null) return;
            android.graphics.Rect best = null;
            long bestArea = 0;
            float bestTop = 0f, bestBottom = 0f;
            java.util.ArrayDeque<android.view
                    .accessibility.AccessibilityNodeInfo>
                    stack = new java.util.ArrayDeque<
                    android.view.accessibility
                            .AccessibilityNodeInfo>();
            stack.push(root);
            int seen = 0;
            while (!stack.isEmpty() && seen < 400) {
                android.view.accessibility
                        .AccessibilityNodeInfo n =
                        stack.pop();
                seen++;
                boolean fwd = false, back = false;
                try {
                    for (android.view.accessibility
                            .AccessibilityNodeInfo
                            .AccessibilityAction a
                            : n.getActionList()) {
                        if (a.getId() == android.view
                                .accessibility
                                .AccessibilityNodeInfo
                                .ACTION_SCROLL_FORWARD)
                            fwd = true;
                        if (a.getId() == android.view
                                .accessibility
                                .AccessibilityNodeInfo
                                .ACTION_SCROLL_BACKWARD)
                            back = true;
                    }
                } catch (Throwable ignored) {}
                if (n.isScrollable() || fwd || back) {
                    android.graphics.Rect b =
                            new android.graphics.Rect();
                    n.getBoundsInScreen(b);
                    long area = (long) b.width()
                            * (long) b.height();
                    float ta, ba;
                    android.view.accessibility
                            .AccessibilityNodeInfo
                            .RangeInfo r = null;
                    try { r = n.getRangeInfo(); }
                    catch (Throwable ignored) {}
                    if (r != null
                            && r.getMax() > r.getMin()) {
                        float frac = (r.getCurrent()
                                - r.getMin())
                                / (r.getMax() - r.getMin());
                        frac = Math.max(0f,
                                Math.min(1f, frac));
                        ta = smoothstep(frac / 0.05f);
                        ba = smoothstep(
                                (1f - frac) / 0.05f);
                    } else {
                        ta = back ? 1f : 0f;
                        ba = fwd ? 1f : 0f;
                    }
                    if (area > bestArea
                            && b.width() > 0
                            && b.height() > 0) {
                        bestArea = area;
                        best = b;
                        bestTop = ta;
                        bestBottom = ba;
                    }
                }
                for (int i = 0; i < n.getChildCount(); i++) {
                    android.view.accessibility
                            .AccessibilityNodeInfo c =
                            n.getChild(i);
                    if (c != null) stack.push(c);
                }
            }
            if (best == null) {
                top.setExplicit(null, 0f, compose);
                bottom.setExplicit(null, 0f, compose);
                return;
            }
            int[] loc = new int[2];
            host.getLocationOnScreen(loc);
            android.graphics.Rect bounds =
                    new android.graphics.Rect(
                    best.left - loc[0], best.top - loc[1],
                    best.right - loc[0],
                    best.bottom - loc[1]);
            float dp = host.getResources()
                    .getDisplayMetrics().density;
            // Sanity: a real dialog list is wide and
            // at least ~60dp tall; anything else is a
            // semantics artefact, leave bands off.
            if (bounds.width() < host.getWidth() * 0.4f
                    || bounds.height() < 60f * dp) {
                top.setExplicit(null, 0f, compose);
                bottom.setExplicit(null, 0f, compose);
                return;
            }
            bounds.left = Math.max(0, bounds.left);
            bounds.top = Math.max(0, bounds.top);
            bounds.right = Math.min(host.getWidth(),
                    bounds.right);
            bounds.bottom = Math.min(host.getHeight(),
                    bounds.bottom);
            top.setExplicit(bounds, bestTop, compose);
            bottom.setExplicit(bounds, bestBottom,
                    compose);
        } catch (Throwable ignored) {
        } finally {
            if (root != null) {
                try { root.recycle(); }
                catch (Throwable ignored) {}
            }
        }
    }

    // Dialog watcher: COUI Compose dialogs are
    // separate windows with no Java call site in
    // this tree (song/lyrics menus, queue), so the
    // activity decor watches window-focus/layout
    // and scans this process's windows for dialog
    // decors to feather. Reflection is guarded:
    // if the platform blocks it, dialogs simply
    // keep their previous look, nothing crashes.
    private static final java.util.WeakHashMap<View,
            Boolean> WATCHED =
            new java.util.WeakHashMap<View, Boolean>();
    private static final android.os.Handler MAIN =
            new android.os.Handler(
                    android.os.Looper.getMainLooper());

    public static void watchDialogs(
            final android.app.Activity act) {
        try {
            if (act == null || act.getWindow() == null)
                return;
            final View decor =
                    act.getWindow().getDecorView();
            if (decor == null) return;
            synchronized (WATCHED) {
                if (WATCHED.containsKey(decor)) return;
                WATCHED.put(decor, Boolean.TRUE);
            }
            decor.getViewTreeObserver()
                    .addOnWindowFocusChangeListener(
                    new android.view.ViewTreeObserver
                            .OnWindowFocusChangeListener() {
                public void onWindowFocusChanged(
                        boolean hasFocus) {
                    scheduleDialogScan(act);
                }
            });
            final long[] last = new long[1];
            decor.getViewTreeObserver()
                    .addOnGlobalLayoutListener(
                    new android.view.ViewTreeObserver
                            .OnGlobalLayoutListener() {
                public void onGlobalLayout() {
                    long now = android.os.SystemClock
                            .uptimeMillis();
                    if (now - last[0] >= 500L) {
                        last[0] = now;
                        scheduleDialogScan(act);
                    }
                }
            });
            scheduleDialogScan(act);
        } catch (Throwable ignored) {}
    }

    private static void scheduleDialogScan(
            final android.app.Activity act) {
        MAIN.postDelayed(new Runnable() {
            public void run() { scanDialogWindows(act); }
        }, 200L);
        MAIN.postDelayed(new Runnable() {
            public void run() { scanDialogWindows(act); }
        }, 700L);
    }

    private static void scanDialogWindows(
            android.app.Activity act) {
        try {
            if (act == null || act.isFinishing()) return;
            View own = act.getWindow() == null ? null
                    : act.getWindow().getDecorView();
            Class<?> wmg = Class.forName(
                    "android.view.WindowManagerGlobal");
            Object inst = wmg.getMethod("getInstance")
                    .invoke(null);
            java.lang.reflect.Field f =
                    wmg.getDeclaredField("mViews");
            f.setAccessible(true);
            Object views = f.get(inst);
            java.util.List<View> list =
                    new java.util.ArrayList<View>();
            if (views instanceof java.util.List) {
                for (Object o : (java.util.List) views)
                    if (o instanceof View)
                        list.add((View) o);
            } else if (views != null
                    && views.getClass().isArray()) {
                int n = java.lang.reflect.Array
                        .getLength(views);
                for (int i = 0; i < n; i++) {
                    Object o = java.lang.reflect.Array
                            .get(views, i);
                    if (o instanceof View)
                        list.add((View) o);
                }
            }
            for (View decor : list) {
                if (decor == own) continue;
                android.view.ViewGroup.LayoutParams lp =
                        decor.getLayoutParams();
                if (!(lp instanceof android.view
                        .WindowManager.LayoutParams))
                    continue;
                int type = ((android.view.WindowManager
                        .LayoutParams) lp).type;
                // Dialog/popup windows only; activity
                // windows (type 1/2) are never touched.
                if (type < 1000) continue;
                attachDialogFeather(decor, false);
            }
        } catch (Throwable ignored) {}
    }

    /** Rounded card background with hairline stroke
     *  (COUI grouped-card edge definition, esp. dark). */
    public static GradientDrawable roundedStroke(int color,
            int strokeColor, float radiusDp, float dp) {
        GradientDrawable g = rounded(color, radiusDp, dp);
        g.setStroke(Math.max(1, (int) dp), strokeColor);
        return g;
    }
    public static void addFeather(FrameLayout host,
            boolean dark) {
        if (host == null) return;
        addFeather(host, dark, host.getResources()
                .getDisplayMetrics().density);
    }
    /** Wrap a scroll/content view in a feathered
     *  frame (for pages whose root is a ScrollView). */
    public static FrameLayout featherWrap(View content,
            boolean dark, float dp) {
        FrameLayout host = new FrameLayout(
                content.getContext());
        host.setBackgroundColor(bg(dark));
        host.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        addFeather(host, dark, dp);
        return host;
    }
}
