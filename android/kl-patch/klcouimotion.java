// NOTE: no package decl -- compiled in root package,
// injected at smali root like klanim/klcouiui.
//
// Shared COUI motion foundation (2026-12-23 COUI overhaul,
// shared-base worker). One canonical place for the curves,
// durations and interruptible expand/collapse behaviour that
// every click-to-expand entry (playlist / recent / recommend /
// search / settings rows / sheets) should share, so entries do
// not each hand-roll translation/alpha with different timing.
//
// Learning sources (no code copied; parameters observed):
//  - COUI demo APK com.itos.coui.demo 17.0.0 (user file
//    COUI____32_401z.apk) component catalogue recorded in
//    ~/memory/topics/coui.md: Effects (Backdrop/Fusion/
//    Material/ProgressiveBlur, AOSP+ChatGPT transitions),
//    Sheets half-screen blur, Dialogs material popups.
//  - In-package COUI library com.itos.coui (ItosEO/COUI-Kit,
//    MPL-2.0): motion/CouiSpring (spring value+velocity,
//    cancel/snapTo), navigation3/BackTransitionsKt
//    (defaultNavTransitionSpec/backCloseTransitionSpec),
//    effect/CouiGradientBlurKt + CouiCausticShaderKt
//    (Compose Modifier extensions -- not callable from the
//    plain-View third-level pages, hence the View-layer
//    equivalents in klcouiui), search/CouiSearchBarState +
//    effect/CouiMetaball* (search worker's territory).
//  - Existing in-tree COUI dialog resources:
//    res/anim/coui_dialog_enter_curve.xml = cubic-bezier
//    (0.3,0,0.1,1), exit curve (0.3,0,1,1), 250ms dialog
//    enter scale 0.8->1 + alpha. The curves below reuse
//    exactly those control points so View-layer motion
//    matches the COUI components already on screen.
//
// Guarantees for expand/collapse/toggle:
//  - Continuous: a repeat tap or direction reversal starts
//    from the CURRENT height/alpha, never snaps to an end.
//  - Interruptible: cancel() freezes cleanly; starting a new
//    animation cancels the old one first (no stacked
//    animators, no stuck half-height).
//  - Duration scales with remaining distance, so a reversal
//    mid-flight is proportionally shorter, not a full replay.
//  - Reduced motion (system animator scale 0) applies the
//    end state instantly.
//  - End state is exact: expanded = WRAP_CONTENT height,
//    alpha 1, translation 0; collapsed = GONE with the
//    original layout height restored for the next expand.
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

import java.util.WeakHashMap;

public final class klcouimotion {
    private klcouimotion() {}

    /** Shared durations (ms). Dialog-scale pops stay 250
     *  (COUI dialog resource); container expand/collapse is
     *  longer because height+content travel farther. */
    public static final long DUR_POP_MS = 250L;
    public static final long DUR_EXPAND_MS = 420L;
    public static final long DUR_COLLAPSE_MS = 340L;
    public static final long DUR_PAGE_MS = 320L;
    public static final long DUR_PRESS_MS = 160L;

    // ---- pure curves (unit-testable, no Android state) ----

    public static float clamp01(float x) {
        if (Float.isNaN(x)) return 0f;
        return x < 0f ? 0f : (x > 1f ? 1f : x);
    }

    public static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    /** Cubic-bezier easing solver (bisection on x). */
    public static float bezier(float x, float x1, float y1,
            float x2, float y2) {
        x = clamp01(x);
        if (x == 0f || x == 1f) return x;
        float lo = 0f, hi = 1f, t = x;
        for (int i = 0; i < 24; i++) {
            float u = 1f - t;
            float bx = 3f * u * u * t * x1
                    + 3f * u * t * t * x2 + t * t * t;
            if (Math.abs(bx - x) < 0.0005f) break;
            if (bx < x) lo = t; else hi = t;
            t = (lo + hi) * 0.5f;
        }
        float u = 1f - t;
        return 3f * u * u * t * y1
                + 3f * u * t * t * y2 + t * t * t;
    }

    /** COUI enter curve (0.3,0,0.1,1): fast start, long
     *  soft landing -- same control points as
     *  res/anim/coui_dialog_enter_curve.xml. */
    public static float enterEase(float x) {
        return bezier(x, 0.3f, 0f, 0.1f, 1f);
    }

    /** COUI exit curve (0.3,0,1,1): gentle start, decisive
     *  finish -- coui_dialog_exit_curve.xml. */
    public static float exitEase(float x) {
        return bezier(x, 0.3f, 0f, 1f, 1f);
    }

    /** Container-transform ease: enter curve for opening,
     *  mirrored exit curve for closing so the pair reads as
     *  one reversible motion. */
    public static float containerEase(float x, boolean opening) {
        return opening ? enterEase(x) : exitEase(x);
    }

    /** Slight overshoot scale for pop/press release:
     *  0.96 -> 1.012 -> 1.0, exact at both ends. */
    public static float popScale(float x) {
        x = clamp01(x);
        float e = enterEase(x);
        float over = (float) Math.sin(Math.PI * x) * 0.012f
                * (1f - x);
        return 0.96f + 0.04f * e + over;
    }

    /** Alpha that is visible early (no ghost phase) yet
     *  finishes with the movement: 1-(1-e)^1.6. */
    public static float fadeEase(float x) {
        float e = enterEase(x);
        return 1f - (float) Math.pow(1f - e, 1.6);
    }

    /** Per-item stagger inside an expanding container:
     *  item i starts i*45ms-equivalent later (fraction of
     *  the whole), each item still finishes by x=1. */
    public static float stagger(int i, float x) {
        if (i <= 0) return clamp01(x);
        float delay = Math.min(0.30f, i * 0.06f);
        return clamp01((x - delay) / (1f - delay));
    }

    /** Duration for a travel distance: short hops stay
     *  snappy, long container morphs get the full time.
     *  Clamped 220..520ms, independent of screen size
     *  (distance is in dp, so every aspect ratio agrees). */
    public static long durationFor(float distanceDp,
            boolean opening) {
        float d = Math.abs(distanceDp);
        if (Float.isNaN(d)) d = 0f;
        long base = opening ? DUR_EXPAND_MS : DUR_COLLAPSE_MS;
        long ms = Math.round(base * (0.55f
                + 0.45f * Math.min(1f, d / 320f)));
        return Math.max(220L, Math.min(520L, ms));
    }

    private static Interpolator enterInterp;
    private static Interpolator exitInterp;

    public static Interpolator enterInterpolator() {
        if (enterInterp == null) {
            enterInterp = new PathInterpolator(
                    0.3f, 0f, 0.1f, 1f);
        }
        return enterInterp;
    }

    public static Interpolator exitInterpolator() {
        if (exitInterp == null) {
            exitInterp = new PathInterpolator(
                    0.3f, 0f, 1f, 1f);
        }
        return exitInterp;
    }

    public static boolean reducedMotion(Context ctx) {
        try {
            float s = Settings.Global.getFloat(
                    ctx.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f);
            return s == 0f;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- interruptible expand / collapse (View layer) ----

    private static final class State {
        ValueAnimator anim;
        boolean expanded;      // logical end state
        boolean animating;
        int fullHeightPx;      // measured wrap height
        int origHeight;        // layout height to restore
    }

    private static final WeakHashMap<View, State> STATES =
            new WeakHashMap<View, State>();

    private static State stateOf(View v) {
        State s = STATES.get(v);
        if (s == null) {
            s = new State();
            s.expanded = v.getVisibility() == View.VISIBLE;
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            s.origHeight = lp != null ? lp.height
                    : ViewGroup.LayoutParams.WRAP_CONTENT;
            STATES.put(v, s);
        }
        return s;
    }

    public static boolean isExpanded(View v) {
        if (v == null) return false;
        State s = STATES.get(v);
        return s != null ? s.expanded
                : v.getVisibility() == View.VISIBLE;
    }

    public static boolean isAnimating(View v) {
        State s = v == null ? null : STATES.get(v);
        return s != null && s.animating;
    }

    /** Stop any running expand/collapse, leaving the view
     *  exactly where it is (height/alpha untouched). */
    public static void cancel(View v) {
        State s = v == null ? null : STATES.get(v);
        if (s != null && s.anim != null) {
            s.anim.cancel();
            s.anim = null;
            s.animating = false;
        }
    }

    private static int measureFullHeight(View v) {
        int w = v.getWidth();
        if (w <= 0 && v.getParent() instanceof View) {
            w = ((View) v.getParent()).getWidth();
        }
        if (w <= 0) return v.getHeight();
        int wSpec = View.MeasureSpec.makeMeasureSpec(
                w, View.MeasureSpec.EXACTLY);
        int hSpec = View.MeasureSpec.makeMeasureSpec(
                0, View.MeasureSpec.UNSPECIFIED);
        v.measure(wSpec, hSpec);
        return v.getMeasuredHeight();
    }

    private static void setHeight(View v, int h) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp == null) return;
        lp.height = h;
        v.setLayoutParams(lp);
    }

    private static void finishExpand(View v, State s) {
        setHeight(v, s.origHeight > 0 ? s.origHeight
                : ViewGroup.LayoutParams.WRAP_CONTENT);
        v.setAlpha(1f);
        v.setTranslationY(0f);
        v.setVisibility(View.VISIBLE);
        s.expanded = true;
        s.animating = false;
        s.anim = null;
    }

    private static void finishCollapse(View v, State s) {
        v.setVisibility(View.GONE);
        setHeight(v, s.origHeight > 0 ? s.origHeight
                : ViewGroup.LayoutParams.WRAP_CONTENT);
        v.setAlpha(1f);
        v.setTranslationY(0f);
        s.expanded = false;
        s.animating = false;
        s.anim = null;
    }

    /** One-shot expand: height morphs from the current
     *  value to the measured wrap height while content
     *  fades/rises in on the COUI enter curve. Safe to call
     *  repeatedly or mid-collapse (reverses in place). */
    public static void expand(final View v,
            final Runnable onEnd) {
        if (v == null) return;
        final State s = stateOf(v);
        if (s.expanded && !s.animating
                && v.getVisibility() == View.VISIBLE) {
            if (onEnd != null) onEnd.run();
            return;
        }
        cancel(v);
        s.expanded = true;
        v.setVisibility(View.VISIBLE);
        int full = measureFullHeight(v);
        if (full > 0) s.fullHeightPx = full;
        final int target = s.fullHeightPx;
        final int start = Math.max(0, Math.min(
                v.getHeight(), target));
        final float startAlpha = v.getAlpha();
        if (target <= 0 || reducedMotion(v.getContext())) {
            finishExpand(v, s);
            if (onEnd != null) onEnd.run();
            return;
        }
        float density = v.getResources()
                .getDisplayMetrics().density;
        float distDp = density > 0
                ? (target - start) / density : 0f;
        long dur = durationFor(distDp, true);
        // Reversal from mid-collapse: keep proportional time.
        if (start > 0) {
            dur = Math.max(140L, Math.round(dur
                    * (float) (target - start) / target));
        }
        final float risePx = 12f * density;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(dur);
        a.setInterpolator(enterInterpolator());
        a.addUpdateListener(
                new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator va) {
                float f = (Float) va.getAnimatedValue();
                setHeight(v, Math.round(
                        lerp(start, target, f)));
                v.setAlpha(lerp(startAlpha, 1f,
                        fadeEase(f)));
                v.setTranslationY(risePx * (1f - f));
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            public void onAnimationCancel(Animator an) {
                cancelled = true;
            }
            public void onAnimationEnd(Animator an) {
                if (cancelled) return;
                finishExpand(v, s);
                if (onEnd != null) onEnd.run();
            }
        });
        s.anim = a;
        s.animating = true;
        setHeight(v, start);
        a.start();
    }

    /** One-shot collapse: exact reverse of expand() on the
     *  COUI exit curve; ends GONE. Safe mid-expand. */
    public static void collapse(final View v,
            final Runnable onEnd) {
        if (v == null) return;
        final State s = stateOf(v);
        if (!s.expanded && !s.animating
                && v.getVisibility() == View.GONE) {
            if (onEnd != null) onEnd.run();
            return;
        }
        cancel(v);
        s.expanded = false;
        final int start = Math.max(0, v.getHeight());
        if (start > 0) s.fullHeightPx = Math.max(
                s.fullHeightPx, start);
        final float startAlpha = v.getAlpha();
        if (start <= 0 || reducedMotion(v.getContext())) {
            finishCollapse(v, s);
            if (onEnd != null) onEnd.run();
            return;
        }
        float density = v.getResources()
                .getDisplayMetrics().density;
        float distDp = density > 0 ? start / density : 0f;
        long dur = durationFor(distDp, false);
        if (s.fullHeightPx > start) {
            dur = Math.max(120L, Math.round(dur
                    * (float) start / s.fullHeightPx));
        }
        final float risePx = 8f * density;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(dur);
        a.setInterpolator(exitInterpolator());
        a.addUpdateListener(
                new ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(ValueAnimator va) {
                float f = (Float) va.getAnimatedValue();
                setHeight(v, Math.round(
                        lerp(start, 0, f)));
                v.setAlpha(lerp(startAlpha, 0f, f));
                v.setTranslationY(risePx * f);
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            public void onAnimationCancel(Animator an) {
                cancelled = true;
            }
            public void onAnimationEnd(Animator an) {
                if (cancelled) return;
                finishCollapse(v, s);
                if (onEnd != null) onEnd.run();
            }
        });
        s.anim = a;
        s.animating = true;
        a.start();
    }

    /** Toggle with in-place reversal on repeat taps. */
    public static void toggle(View v, Runnable onEnd) {
        if (isExpanded(v)) collapse(v, onEnd);
        else expand(v, onEnd);
    }

    public static void expand(View v) { expand(v, null); }
    public static void collapse(View v) { collapse(v, null); }
    public static void toggle(View v) { toggle(v, null); }

    // ---- press feedback (COUI StateFeedback analogue) ----

    /** Scale 1 -> 0.97 on press, spring back on release/
     *  cancel. Never consumes the touch, so existing click
     *  handlers keep working unchanged. */
    public static void attachPressFeedback(final View v) {
        if (v == null) return;
        v.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View view, MotionEvent e) {
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    view.animate().scaleX(0.97f).scaleY(0.97f)
                            .setDuration(90L)
                            .setInterpolator(
                                    enterInterpolator())
                            .start();
                } else if (act == MotionEvent.ACTION_UP
                        || act == MotionEvent.ACTION_CANCEL) {
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(DUR_PRESS_MS)
                            .setInterpolator(
                                    enterInterpolator())
                            .start();
                }
                return false;
            }
        });
    }

    // ---- blur (View-layer GradientBlur analogue) ----

    /** Real RenderEffect blur on API 31+ (minSdk is 31).
     *  Radius in px; 0 clears. Guarded so audit/API checks
     *  and older runtimes degrade to no blur, never crash. */
    public static void setBlur(View v, float radiusPx) {
        if (v == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                if (radiusPx <= 0.5f) {
                    v.setRenderEffect(null);
                } else {
                    v.setRenderEffect(
                            RenderEffect.createBlurEffect(
                                    radiusPx, radiusPx,
                                    Shader.TileMode.CLAMP));
                }
            }
        } catch (Throwable t) {
            // Blur is decoration; never break the page.
        }
    }

    public static void clearBlur(View v) { setBlur(v, 0f); }

    // ---- page transitions (navigation3 analogue) ----

    private static int animId(Activity act, String name) {
        try {
            return act.getResources().getIdentifier(
                    name, "anim", act.getPackageName());
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Enter transition for a newly opened page: rise +
     *  fade + slight scale on the COUI enter curve
     *  (res/anim/kl_coui_page_enter.xml). No-op until the
     *  resources are rebuilt into the package. Call right
     *  after startActivity / in the new page's onCreate. */
    public static void enterTransition(Activity act) {
        if (act == null) return;
        try {
            int in = animId(act, "kl_coui_page_enter");
            int out = animId(act, "kl_coui_page_stay");
            if (in != 0) {
                act.overridePendingTransition(in, out);
            }
        } catch (Throwable t) {}
    }

    /** Reverse transition when leaving a page (back). */
    public static void exitTransition(Activity act) {
        if (act == null) return;
        try {
            int in = animId(act, "kl_coui_page_return");
            int out = animId(act, "kl_coui_page_close");
            if (in != 0 || out != 0) {
                act.overridePendingTransition(in, out);
            }
        } catch (Throwable t) {}
    }
}
