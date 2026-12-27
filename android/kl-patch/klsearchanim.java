// NOTE: no package decl -- compiled in root package,
// injected at smali root like klanim/klpoll.
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import com.itos.coui.search.CouiSearchBarState;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Search expand / cancel water-drop transition adapter
 *  (COUI anim overhaul, search slice only).
 *
 *  Diagnosis (2026-12-23 audit + this slice's read-only
 * 定位): the COUI prototype is already in the package and
 *  already used -- cw.h() composes
 *  rememberCouiSearchBarState(expanded) + SearchBarKt, and
 *  SearchBarKt renders body+cancel as CouiFloatingSurfaces
 *  (the metaball fusion renderer). The animation never
 *  plays, for two host-side reasons:
 *   1. Entry: the search page passes expanded=true, so
 *      CouiSearchBarState is constructed with all four
 *      springs (width/cancel/page/results) snapped to
 *      1000 and updateTarget(true) is a no-op. The cancel
 *      droplet is already separated on frame one.
 *   2. Cancel: the host onCancel unmounts the search page
 *      in the same click, so updateTarget(false) never
 *      gets a frame to merge the droplet back.
 *  getContentAlpha()/getResultsAlpha()/getPageProgress()
 *  exist on the state but had zero host readers, so the
 *  content layer hard-cut.
 *
 *  This adapter is the search-exclusive seam. It does not
 *  reimplement the metaball: it only drives the existing
 *  CouiSearchBarState springs and reads their progress.
 *   - register(state, expanded): first sight of a new
 *     expanded state resets it to collapsed (private
 *     setExpanded(false) + dispose$coui() snap-to-0,
 *     fail-open) before SearchBar composes, then posts
 *     updateTarget$coui(true) on the next frame, so
 *     width/cancel/page/results springs run 0->1000 and
 *     the cancel button pulls out of the bar as a fusing
 *     droplet (CouiFloatingSurfaces).
 *   - wrapCancel(onCancel, state): click first calls
 *     updateTarget$coui(false) (droplet merges back,
 *     springs retarget from current values, so cancelling
 *     mid-entry reverses continuously), then delivers the
 *     host callback after COLLAPSE_MS so the page stays
 *     mounted for the merge. Duplicate taps during the
 *     collapse are ignored; a collapsed/home bar passes
 *     through immediately. Wrapper identity is cached per
 *     (onCancel,state) pair so recomposition does not
 *     churn SearchBar's parameters.
 *   - decorate(modifier, state): expanded/running bars get
 *     one graphicsLayer driven by getPageProgress$coui()
 *     (alpha/translationY/scale/blur, identity at rest);
 *     the collapsed home bar is returned untouched (no
 *     extra layer over the COUI backdrop, klanim lesson).
 *     Layer values are dp-based and progress is clamped,
 *     so narrow/fold/tablet/landscape windows only change
 *     the bar's layout width, never the animation ranges.
 *
 *  3.0.110 crash fix (real-device log: NPE
 *  Boolean.booleanValue at klsearchanim.java:276, tap
 *  cancel/back after opening search): the wrapped host
 *  callback is NOT a no-arg onCancel. cw.h()'s third pe0
 *  is onExpandedChange: (Boolean) -> Unit. SearchBarKt
 *  invokes it with Boolean.FALSE on cancel and
 *  Boolean.TRUE on the home bar, and both host lambdas
 *  (qg cases for sh0/t4) check-cast + booleanValue()
 *  the argument. The old delayed delivery called
 *  onCancel.invoke(null), so the host unboxed null and
 *  crashed 380ms after every cancel tap. The wrapper now
 *  preserves the exact Boolean argument SearchBarKt sent
 *  (normalising a missing/non-Boolean argument to
 *  Boolean.FALSE, the only value that means "close")
 *  and delivers that same object on both the immediate
 *  and the delayed path. A Boolean.TRUE (open request)
 *  is never treated as a cancel: outside a collapse it
 *  passes through at once, during a collapse it is
 *  ignored like a duplicate tap so the pending FALSE
 *  delivery stays the single state transition.
 *
 *  3.0.110 jank fixes (search tap felt very laggy):
 *   - Per-frame layer block used reflection
 *     (reflect() + two Method.invoke + Float boxing)
 *     every draw frame. It now calls the state's public
 *     getters directly (descriptors verified against the
 *     in-tree CouiSearchBarState smali; the compile-time
 *     stub under src260/stubs3003 is never injected).
 *     Reflection remains only for the private
 *     setExpanded(boolean) on the once-per-entry path.
 *   - Blur RenderEffect radius halved (step 6 -> 3,
 *     i.e. max ~3*density px instead of ~6*density) and
 *     quantised to 4 levels instead of 7: blur cost
 *     scales with radius and each level switch rebuilds
 *     the effect pipeline, on top of the COUI backdrop
 *     blur + metaball SDF already running. Alpha/scale/
 *     translation feathering is unchanged.
 *   - The collapse guard re-posted a Choreographer
 *     callback every frame for 380ms, each doing
 *     reflection + currentTimeMillis, and could ping-pong
 *     updateTarget(true/false) against cw.h's SideEffect
 *     (4 spring retargets + snapshot writes per flip).
 *     It is now two timed re-assert checks (120/260ms);
 *     springs retarget from current values, so a flipped
 *     state still merges continuously.
 *   - register/wrapCancel/decorate run on every cw.h
 *     recomposition (every keystroke). Identity fast
 *     paths now skip the synchronized WeakHashMap
 *     lookups and the graphicsLayer modifier allocation
 *     when (state)/(onCancel,state)/(modifier,state)
 *     are unchanged; the maps remain the fallback for
 *     alternating home/search bars.
 *
 *  3.0.111 IME / timing fix (keyboard kept popping up,
 *  entry/exit animation not smooth): the expanded flag
 *  was ping-ponging during the collapse window. The host
 *  still passes expanded=true while the page stays
 *  mounted for the merge, so rememberCouiSearchBarState's
 *  SideEffect re-ran updateTarget(true) on every
 *  recomposition, wrapCancel's timed re-asserts flipped
 *  it back to false, and each flip (a) retargeted all
 *  four springs, (b) toggled the text field
 *  enabled/readOnly and the back handler, and (c) re-ran
 *  SearchBar's LaunchedEffect(expanded, enabled), which
 *  requestFocus()+keyboard.show() on true and
 *  hide()+clearFocus() on false -- the keyboard popped
 *  repeatedly and the merge stuttered/reversed. On entry
 *  the same effect fired requestFocus()+show() the
 *  moment expanded flipped true, so the IME inset resize
 *  fought the springs, the COUI backdrop blur, the
 *  metaball and this layer's blur in the same frames.
 *  Unified timing now:
 *   - shouldBlockExpand(): while a state is collapsing,
 *     updateTarget(true) is dropped at the
 *     CouiSearchBarState seam, so expanded flips exactly
 *     once per exit; the timed re-asserts are gone.
 *   - scheduleKeyboard(): the focus effect no longer
 *     shows the IME during the entry animation. One
 *     delayed (KEYBOARD_DELAY_MS) request per expanded
 *     session, cancelled by collapse / host toggle-off,
 *     skipped if the user already focused the field
 *     themselves (ownsFocus, including focus-then-dismiss
 *     -- a dismissed keyboard is never resurrected), and
 *     never rescheduled by recomposition, typing, theme
 *     or inset changes. Collapsed/home and collapsing
 *     bars never schedule. Reflection (requestFocus /
 *     show / ownsFocus read) runs once per entry, never
 *     per frame; if it cannot resolve, scheduleKeyboard
 *     returns false and the effect falls back to the
 *     original immediate behaviour.
 *   - Blur cost down again: levels 0..2 (was 0..3, max
 *     radius 1.5*density instead of 3*density, on top of
 *     the COUI backdrop blur) and the layer block reads
 *     one spring (page) instead of two, so one snapshot
 *     invalidation per frame; decorate() reuses the
 *     decorated modifier when the incoming modifier is
 *     equal, not only identical (cw.h allocates a fresh
 *     fillMaxWidth element per recomposition/keystroke).
 *
 *  3.0.119 content pull-through (recording 2026-12-23
 *  16:49, COUI reference: title/content pull up out,
 *  search content pulls in, cancel droplet fuses back
 *  and content pulls back): one content state machine
 *  under the bar springs. Tap search: home content
 *  (bz.c root) pulls up off-screen (-1.02 screen
 *  heights, alpha to 0, 280ms) before the host TRUE is
 *  delivered, then hot/history/results content (t4.b
 *  branches) pulls in from below (+0.62H to 0, 340ms)
 *  while the cancel droplet separates. Submit/clear
 *  (t4.b results-mode flip via noteSearchMode): content
 *  pulls up out (-0.55H) and comes back in from below
 *  (+0.55H to 0) in one 560ms leg, same upward travel.
 *  Cancel/back: during the existing 380ms droplet-fuse
 *  window search content pulls down out (+0.62H, the
 *  exact reverse of entry), then home content pulls
 *  back in from above (-0.62H to 0, 340ms). Legs are
 *  interruptible from the current factor/alpha, duplicate
 *  taps are dropped, a watchdog force-settles any leg,
 *  and if the host never mounts search after the home
 *  pull-out the home content is restored. Identity at
 *  rest on both surfaces; no blur on the content layer
 *  (translation+alpha only, backdrop already frosts).
 *
 *  Frame-cost / IME-race hardening (job28 task74 static
 *  re-check, no version bump, not published): the content
 *  legs read the frame snapshot inside the graphicsLayer
 *  blocks (deferred read, same mechanism the bar layer
 *  already uses for the page spring) instead of in
 *  decorateHome/decorateSearchContent composition, so a
 *  leg frame invalidates only the content layer instead
 *  of recomposing the whole home/search content scope
 *  every frame; refreshScreenH runs once per leg
 *  (startLeg) instead of per recomposition/keystroke;
 *  the collapse gate is a single volatile identity slot
 *  instead of a synchronized WeakHashMap lookup on every
 *  updateTarget call; and a keyboard reflection failure
 *  keeps the once-gate marked, so the immediate fallback
 *  can fire at most once per expanded session instead of
 *  on every focus-effect rerun. Real-device frame times
 *  and IME pop counts remain unverified (no adb/device
 *  channel); this is static evidence only.
 *
 *  Every entry point still fails open to the pre-existing
 *  behaviour (no animation) instead of breaking search.
 *  No privileged interface is touched; query/clear/cancel
 *  semantics are the host's, only their timing gains the
 *  merge window.
 *
 *  COUI is the open-source ItosEO/COUI-Kit (MPL-2.0);
 *  this file calls its existing public/internal state API
 *  at runtime and copies no library code.
 *
 *  3.0.135 owner screenshots (items 1+4): the collapsed
 *  search button was not a standard circle and tapping it
 *  did not pull the search box + cancel out of the button
 *  itself; the opening blur transition also stuttered.
 *  Root causes, all host-side geometry/timing, COUI
 *  SearchBar itself untouched:
 *   - Circle: klplaylistpage.searchModifier squeezed the
 *     bar into 52x52dp, but SearchBar internally pads
 *     horizontalMargin=16dp each side and its surface is
 *     surfaceHeight=40dp tall, leaving a 20x40dp vertical
 *     capsule. A true circle needs outer width
 *     40+16+16=72dp at the bar's own 52dp height: surface
 *     40x40dp, right edge inset 16dp exactly like the
 *     expanded cancel surface. searchModifier() below
 *     (moved here from klplaylistpage so the playlist
 *     file stays single-owner) applies that, and cw.h
 *     hides the placeholder while collapsed so no text
 *     sliver shows inside the circle.
 *   - Pull-out: beginEnter used to delay the host TRUE
 *     by the 280ms home pull-out, and the bar lives
 *     inside that home content layer, so the button
 *     itself flew up and faded out before the full-width
 *     bar snapped in on the search page. Now TRUE is
 *     delivered at once, the search page mounts with the
 *     bar at the button's exact 72x52 geometry, and the
 *     layout width morphs 72dp -> full width anchored
 *     TopEnd (right edge fixed) while the COUI width/
 *     cancel springs separate the cancel droplet: box
 *     and cancel visibly pull out of the button, one
 *     continuous leg. Cancel reverses the same morph
 *     1 -> 0 inside the existing 380ms droplet-merge
 *     window, landing back on the 72x52 circle before
 *     the host FALSE mounts home. Morph progress is
 *     interruptible from its current value; width is
 *     derived live from progress + klresponsive window
 *     width every composition, never a latched state.
 *     Trade-off: the home content pull-out leg no longer
 *     plays (page swaps at tap); search content still
 *     pulls in from below, home content still pulls
 *     back in on return.
 *   - Blur: decorate() used to add its own graphicsLayer
 *     (alpha floor 0.30, scale 0.98, -8dp shift, quantised
 *     RenderEffect blur) on top of the COUI backdrop
 *     frost; each blur step rebuilt the effect pipeline
 *     mid-spring and the bar ghosted/shifted instead of
 *     growing from the opaque button. decorate() is now
 *     identity: the only blur is COUI's native backdrop
 *     material (ABCD A版: COUI + 凝光 + touch motion,
 *     chosen because this is a single prominent entry
 *     over an existing backdrop, not a dense row where
 *     B版 would avoid sampling cost).
 *
 *  job73 task211 (136 real-device recording 41-47s):
 *  search open/close still showed the hot list shifted
 *  right and clipped, home shifted left on return, with
 *  a black gap -- read as double/ghost. Root cause was
 *  NOT duplicate composition (t4.b branches are mutually
 *  exclusive, one LazyColumn) and NOT the morph: the
 *  content legs below wrote the VERTICAL factor into
 *  ro1.D (translationX) and pinned ro1.L (translationY)
 *  to 0, the sole axis swap in the tree (klanim/
 *  klplayeranim/kldlpage all use D=0, L=vertical;
 *  klmarquee uses D for its horizontal offset). At
 *  factor 0.62 the hot list sat 0.62 screen-HEIGHTS to
 *  the right (off-screen = black gap), sliding in
 *  sideways while the bar morphed -- two motions, one
 *  ghost. Fixed by writing factor*screenH to L and 0
 *  to D in both content blocks (contentTy seam).
 *  Circle geometry (72x52 -> 40x40 surface) untouched.
 *  Also: beginEnter 900ms watchdog now carries a
 *  generation token, so a stale watchdog from a prior
 *  entry cannot reset morph/content of a re-entry. */
public final class klsearchanim {
    private klsearchanim() {}

    /** Host callback delivery delay: long enough for the
     *  cancel/width springs (0.5/0.25 in updateTarget) to
     *  visibly merge, short enough that leaving search
     *  still feels instant. */
    static final long COLLAPSE_MS = 380L;

    /** Entry keyboard delay: the page/results springs
     *  (0.35 damping) and this layer's blur (gone by
     *  progress ~0.75) settle first, then the IME inset
     *  resize runs on its own instead of fighting the
     *  entry animation frame by frame. */
    static final long KEYBOARD_DELAY_MS = 400L;

    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());

    // Identity guards: entry reset once per state object.
    private static final Map<Object, Boolean> seen =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    // Wrapper cache: onCancel -> (state -> wrapper).
    private static final Map<Object, Map<Object, pe0>> wrappers =
            Collections.synchronizedMap(
                    new WeakHashMap<Object, Map<Object, pe0>>());

    // Only the private setExpanded(boolean) still needs
    // reflection, once per search entry. Everything else
    // is a direct call on the public state API.
    private static volatile Method mSetExpanded = null;
    private static volatile boolean reflectBroken = false;

    private static CouiSearchBarState asState(Object state) {
        return state instanceof CouiSearchBarState
                ? (CouiSearchBarState) state : null;
    }

    private static boolean setExpandedFalse(CouiSearchBarState s) {
        if (reflectBroken) return false;
        try {
            Method m = mSetExpanded;
            if (m == null) {
                m = CouiSearchBarState.class.getDeclaredMethod(
                        "setExpanded", boolean.class);
                m.setAccessible(true);
                mSetExpanded = m;
            }
            m.invoke(s, Boolean.FALSE);
            return true;
        } catch (Throwable t) {
            reflectBroken = true;
            return false;
        }
    }

    // Identity of the currently-expanded search state, set
    // by register(). decorate() compares identity instead of
    // reading the state's snapshot delegates during
    // composition: a composition read would subscribe cw.h
    // to pageProgress, recompose it every spring frame, and
    // rememberCouiSearchBarState's SideEffect would then
    // re-run updateTarget(true) and fight the cancel merge.
    private static volatile WeakReference<CouiSearchBarState>
            expandedRef = null;

    // States whose pending entry-expand was cancelled
    // before the posted frame ran (tap cancel in the same
    // frame the search page appears): the posted
    // updateTarget(true) must not resurrect them.
    private static final Map<Object, Boolean> cancelledEntry =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());

    // Recomposition fast path: cw.h calls register() on
    // every recomposition; the same expanded state needs
    // no map lookup, no allocation, no work at all.
    private static volatile Object lastRegistered = null;

    // The state inside the collapse merge window (only
    // one search page can be leaving at a time). While it
    // is set, updateTarget(true) for that state is blocked
    // at the CouiSearchBarState seam (shouldBlockExpand),
    // so remember's SideEffect cannot resurrect expanded,
    // retarget the springs, or re-run the focus effect
    // (keyboard show) mid-exit. Cleared when the host
    // callback is delivered or the host toggles off.
    // Single volatile identity slot, not a synchronized
    // WeakHashMap: shouldBlockExpand runs on every
    // updateTarget call (every cw.h recomposition, i.e.
    // every keystroke), and the map version paid a lock +
    // WeakHashMap stale-entry expunge on that hot path
    // for a set that never holds more than one state.
    private static volatile WeakReference<Object>
            collapsingRef = null;

    private static boolean isCollapsing(Object state) {
        WeakReference<Object> ref = collapsingRef;
        return state != null && ref != null
                && ref.get() == state;
    }

    private static void clearCollapsing(Object state) {
        if (isCollapsing(state)) collapsingRef = null;
    }

    // Keyboard once-per-expanded-session gate: a state in
    // here has its single delayed focus request pending
    // or already delivered; recompositions must not
    // schedule another. Removed on collapse / toggle-off
    // so a genuine re-entry gets its one request again.
    private static final Map<Object, Boolean> keyboardOnce =
            Collections.synchronizedMap(new WeakHashMap<Object, Boolean>());
    private static final Map<Object, Runnable> pendingKeyboard =
            Collections.synchronizedMap(new WeakHashMap<Object, Runnable>());

    // Once-per-entry reflection for the focus seam (the
    // requester/keyboard/ownsFocus types are obfuscated
    // Compose internals: sc0.a(requester) is
    // FocusRequester.requestFocus(), s00.b() is
    // SoftwareKeyboardController.show(), t12.getValue()
    // reads the ownsFocus snapshot). Resolved and cached
    // on first schedule; never touched per frame.
    private static volatile Method mRequestFocus = null;
    private static volatile Method mShowKeyboard = null;
    private static volatile Method mOwnsFocus = null;
    private static volatile boolean focusReflectBroken = false;

    private static boolean resolveFocusReflect(Object requester,
                                               Object keyboard,
                                               Object ownsFocus) {
        if (focusReflectBroken) return false;
        try {
            if (mRequestFocus == null) {
                Class<?> sc0 = Class.forName("sc0");
                mRequestFocus = sc0.getMethod("a", sc0);
            }
            if (keyboard != null && mShowKeyboard == null) {
                mShowKeyboard = keyboard.getClass().getMethod("b");
            }
            if (ownsFocus != null && mOwnsFocus == null) {
                mOwnsFocus = Class.forName("t12")
                        .getMethod("getValue");
            }
            return true;
        } catch (Throwable t) {
            focusReflectBroken = true;
            return false;
        }
    }

    /** Gate at CouiSearchBarState.updateTarget$coui:
     *  drop expand requests while collapsing. Every other
     *  transition (entry expand, collapse, host toggle)
     *  passes through unchanged. */
    public static boolean shouldBlockExpand(Object state,
                                            boolean target) {
        return target && state != null
                && isCollapsing(state);
    }

    /** Cancel any pending keyboard request for a state.
     *  Called from the focus effect's collapsed/disabled
     *  branch, which also runs on a mere enabled flip
     *  while still in search (tapping other buttons can
     *  toggle enabled/searching state): the once gate
     *  must SURVIVE that, or the effect's next enabled
     *  run re-schedules and the keyboard pops again
     *  without the user ever tapping inside the search
     *  box (2026-12-23 owner report: other buttons raise
     *  the search box; it may pop only once, until the
     *  next tap inside the box). Re-arming is
     *  disarmKeyboard()'s job, on true exit only. */
    public static void cancelKeyboard(Object state) {
        if (state == null) return;
        Runnable pending;
        synchronized (pendingKeyboard) {
            pending = pendingKeyboard.remove(state);
        }
        if (pending != null) MAIN.removeCallbacks(pending);
    }

    /** True exit (cancel/back delivered, host toggled
     *  off, collapse finished): cancel any pending
     *  request AND re-arm the once gate, so the next
     *  genuine tap inside the search box gets its one
     *  keyboard pop again. */
    static void disarmKeyboard(Object state) {
        cancelKeyboard(state);
        if (state != null) keyboardOnce.remove(state);
    }

    /** Focus-effect seam (SearchBar's
     *  LaunchedEffect(expanded, enabled), expanded branch
     *  only): schedule the single delayed focus+show for
     *  this expanded session instead of popping the IME
     *  mid-animation. Returns true when handled (already
     *  scheduled/shown counts as handled -- duplicates are
     *  dropped); false only when reflection cannot
     *  resolve, so the caller falls back to the original
     *  immediate requestFocus()+show(). */
    public static boolean scheduleKeyboard(final Object state,
                                           final Object requester,
                                           final Object keyboard,
                                           final Object ownsFocus) {
        CouiSearchBarState s = asState(state);
        if (s == null || requester == null) return false;
        if (isCollapsing(state)) return true;
        synchronized (keyboardOnce) {
            if (keyboardOnce.containsKey(state)) return true;
            keyboardOnce.put(state, Boolean.TRUE);
        }
        if (!resolveFocusReflect(requester, keyboard, ownsFocus)) {
            // Keep the once-gate marked: the caller falls
            // back to the original immediate request+show
            // for THIS call only. Removing the gate here
            // (the old code) let every later focus-effect
            // rerun (enabled flip, recomposition) fall back
            // again and re-pop the IME repeatedly -- the
            // exact bug this seam exists to stop, on the
            // reflection-failure path. Later calls return
            // true above and are dropped; tapping the field
            // still focuses natively.
            return false;
        }
        Runnable task = new Runnable() {
            public void run() {
                synchronized (pendingKeyboard) {
                    if (pendingKeyboard.get(state) != this) return;
                    pendingKeyboard.remove(state);
                }
                // Left search, or collapsing: never pop.
                if (isCollapsing(state)) return;
                CouiSearchBarState st = asState(state);
                if (st == null || !st.getExpanded()) return;
                try {
                    // User already focused the field (and
                    // may have dismissed the IME since):
                    // their focus state wins, do not re-pop.
                    if (ownsFocus != null && mOwnsFocus != null
                            && Boolean.TRUE.equals(
                                    mOwnsFocus.invoke(ownsFocus))) {
                        return;
                    }
                    Object ok = mRequestFocus.invoke(null, requester);
                    if (Boolean.TRUE.equals(ok) && keyboard != null
                            && mShowKeyboard != null) {
                        mShowKeyboard.invoke(keyboard);
                    }
                } catch (Throwable ignored) {
                    // Fail open: tapping the field still
                    // focuses and shows the IME natively.
                }
            }
        };
        synchronized (pendingKeyboard) {
            pendingKeyboard.put(state, task);
        }
        MAIN.postDelayed(task, KEYBOARD_DELAY_MS);
        return true;
    }

    /** Called from cw.h() right after remember+setSearchState,
     *  during composition, before SearchBar composes. */
    public static void register(final Object state, boolean expanded) {
        CouiSearchBarState s = asState(state);
        if (s == null) return;
        if (!expanded) {
            // Same composition toggling back to the collapsed
            // home bar: drop the expanded identity, else
            // decorate() keeps the transition layer (alpha
            // floor 0.30) on the home bar -- the classic
            // "close animation missing, bar stays ghosted".
            WeakReference<CouiSearchBarState> ref = expandedRef;
            if (ref != null && ref.get() == s) expandedRef = null;
            // Host toggled off abruptly: morph back at rest.
            resetMorph();
            if (lastRegistered == s) lastRegistered = null;
            // Host toggled off: no pending keyboard may
            // pop on the collapsed bar, and a stale
            // collapse block must not eat the next entry.
            disarmKeyboard(s);
            clearCollapsing(s);
            return;
        }
        // Search page mounted: hot/history content pulls
        // in, and the bar width morphs out of the button.
        // Idempotent across recompositions/keystrokes.
        maybeBeginSearchIn();
        if (!isCollapsing(s)) startMorph(true);
        WeakReference<CouiSearchBarState> ref = expandedRef;
        if (state == lastRegistered && ref != null
                && ref.get() == s) {
            return; // hot recomposition path: nothing changed
        }
        cancelledEntry.remove(state);
        expandedRef = new WeakReference<CouiSearchBarState>(s);
        lastRegistered = state;
        synchronized (seen) {
            if (seen.containsKey(state)) {
                // Same state object re-entering after a
                // collapse (springs back at 0, expanded
                // false): treat as a fresh entry, else
                // updateTarget(true) would never re-run
                // and the bar would stay spring-collapsed.
                boolean exp;
                try { exp = s.getExpanded(); }
                catch (Throwable t) { exp = true; }
                if (exp) return;
            }
            seen.put(state, Boolean.TRUE);
        }
        // Reset to collapsed so frame one matches the home
        // bar (full-width pill, no cancel droplet yet),
        // then expand on the next frame: the springs --
        // not a hand-written curve -- produce the pull-out.
        if (!setExpandedFalse(s)) return;
        try {
            s.dispose$coui();
        } catch (Throwable t) {
            return; // fail open: original snapped-open bar
        }
        final WeakReference<CouiSearchBarState> wref =
                new WeakReference<CouiSearchBarState>(s);
        Choreographer.getInstance().postFrameCallback(
                new Choreographer.FrameCallback() {
            public void doFrame(long frameTimeNanos) {
                CouiSearchBarState st = wref.get();
                if (st == null || cancelledEntry.containsKey(st))
                    return;
                try {
                    st.updateTarget$coui(true);
                } catch (Throwable ignored) {}
            }
        });
    }

    // Recomposition fast path for wrapCancel: same
    // (onCancel,state) pair returns the same wrapper
    // without touching the synchronized maps.
    private static volatile Object lastWrapCancel = null;
    private static volatile Object lastWrapState = null;
    private static volatile pe0 lastWrapper = null;

    /** Wrap the host onExpandedChange so the droplet merge
     *  is seen before the host unmounts the search page.
     *  The argument is a Boolean (TRUE=open, FALSE=close)
     *  and must reach the host unchanged -- see the
     *  3.0.110 crash note above. */
    public static pe0 wrapCancel(final pe0 onCancel,
                                 final Object state) {
        final CouiSearchBarState s = asState(state);
        if (onCancel == null || s == null) return onCancel;
        if (onCancel == lastWrapCancel && state == lastWrapState
                && lastWrapper != null) {
            return lastWrapper;
        }
        synchronized (wrappers) {
            Map<Object, pe0> byState = wrappers.get(onCancel);
            if (byState == null) {
                byState = new WeakHashMap<Object, pe0>();
                wrappers.put(onCancel, byState);
            }
            pe0 w = byState.get(state);
            if (w == null) {
                w = new pe0() {
                    private boolean collapsing = false;
                    public Object invoke(Object o) {
                        // Preserve the exact Boolean the host
                        // expects; a missing/non-Boolean
                        // argument can only mean "close".
                        final Object arg = o instanceof Boolean
                                ? o : Boolean.FALSE;
                        if (Boolean.TRUE.equals(arg)) {
                            // Open request, never a cancel.
                            // During a collapse it must not
                            // race the pending FALSE delivery.
                            // 3.0.119: home content pulls up
                            // off-screen first; beginEnter
                            // delivers this same TRUE when
                            // the pull-out lands (duplicate
                            // taps while entering are dropped).
                            if (collapsing) return null;
                            // Already expanded: a stray
                            // TRUE (other buttons / effect
                            // reruns) must not re-raise the
                            // search box or keyboard. It
                            // pops once per entry, until
                            // the next tap inside the box
                            // after a real exit.
                            try {
                                if (s.getExpanded())
                                    return null;
                            } catch (Throwable ignored) {}
                            return beginEnter(onCancel, arg)
                                    ? null : onCancel.invoke(arg);
                        }
                        if (collapsing) return null;
                        boolean expanded;
                        try {
                            expanded = s.getExpanded();
                        } catch (Throwable t) {
                            expanded = false;
                        }
                        if (!expanded) {
                            // Cancel before the entry frame ran:
                            // stop the pending expand and drop
                            // the expanded identity at once.
                            cancelledEntry.put(s, Boolean.TRUE);
                            disarmKeyboard(s);
                            WeakReference<CouiSearchBarState> ref =
                                    expandedRef;
                            if (ref != null && ref.get() == s)
                                expandedRef = null;
                            if (lastRegistered == s)
                                lastRegistered = null;
                            cancelEntryContent();
                            return onCancel.invoke(arg);
                        }
                        collapsing = true;
                        // Block the remember SideEffect's
                        // updateTarget(true) for the whole
                        // merge window (shouldBlockExpand at
                        // the state seam): expanded flips
                        // once, springs merge uninterrupted,
                        // and the focus effect runs its
                        // collapsed branch exactly once
                        // (hide + clearFocus, no re-pop).
                        // This replaces the old timed
                        // re-asserts, which ping-ponged
                        // expanded and re-popped the IME.
                        collapsingRef =
                                new WeakReference<Object>(s);
                        // Width morphs back into the button
                        // in step with the droplet merge.
                        startMorph(false);
                        cancelKeyboard(s);
                        // 3.0.119: search content pulls down
                        // out in step with the droplet fuse.
                        beginExitContent();
                        try {
                            s.updateTarget$coui(false);
                        } catch (Throwable ignored) {}
                        MAIN.postDelayed(new Runnable() {
                            public void run() {
                                collapsing = false;
                                clearCollapsing(s);
                                // Exit delivered: re-arm the
                                // once gate for the next tap
                                // inside the search box.
                                disarmKeyboard(s);
                                WeakReference<CouiSearchBarState>
                                        ref = expandedRef;
                                if (ref != null && ref.get() == s)
                                    expandedRef = null;
                                if (lastRegistered == s)
                                    lastRegistered = null;
                                // Deliver the preserved Boolean,
                                // never null: the host lambda
                                // unboxes it (3.0.109 crash).
                                onCancel.invoke(arg);
                                // 3.0.119: home content pulls
                                // back in from above.
                                beginReturnHome();
                            }
                        }, COLLAPSE_MS);
                        return null;
                    }
                };
                byState.put(state, w);
            }
            lastWrapCancel = onCancel;
            lastWrapState = state;
            lastWrapper = w;
            return w;
        }
    }

    /** Expanded search bar: identity. The old transition
     *  layer (alpha floor / scale / shift / quantised
     *  RenderEffect blur over the COUI backdrop) is gone:
     *  it ghosted the bar at morph start, shifted it off
     *  the button, and rebuilt the blur pipeline at each
     *  step mid-spring (owner item 1: opening animation
     *  and blur transition abnormal). The bar now grows
     *  from the opaque button by layout width only
     *  (searchModifier), frosted solely by COUI's native
     *  backdrop material. Kept as a seam so cw.h wiring
     *  is unchanged. */
    public static y11 decorate(y11 mod, Object state) {
        return mod;
    }

    // ---- button <-> search-box width morph (items 1+4) ----
    // Collapsed geometry: outer 72x52dp. SearchBar pads
    // 16dp each side internally, surfaceHeight is 40dp,
    // so the visible surface is exactly 40x40dp: a
    // standard circle (COUI search action min width is
    // likewise 40dp), right edge inset 16dp, matching
    // the expanded cancel surface's right inset.
    static final float BUTTON_W_DP = 72f;
    static final float BAR_H_DP = 52f;
    static final long MORPH_IN_MS = 420L;
    private static volatile float morphP = 0f;
    private static volatile boolean morphRunning = false;
    private static volatile boolean morphToExpand = false;
    private static float morphFrom = 0f, morphTo = 0f;
    private static long morphStartNs = 0L;
    private static long morphDurMs = 1L;
    private static volatile int morphGen = 0;
    private static final td1 morphFrame = new td1(0L);

    /** Pure: layout width at morph progress p. */
    public static float morphWidth(float p, float targetW) {
        float t = targetW < BUTTON_W_DP ? BUTTON_W_DP : targetW;
        return BUTTON_W_DP + (t - BUTTON_W_DP) * clamp01(p);
    }
    public static float morphProgress() { return morphP; }

    private static float layoutTargetW() {
        try {
            float w = klresponsive.windowW();
            if (klresponsive.isLandscape()) w = w / 0.92f;
            if (w >= 200f && w <= 2400f) return w;
        } catch (Throwable ignored) {}
        return 360f;
    }

    static void resetMorph() {
        morphGen++;
        morphRunning = false;
        morphToExpand = false;
        morphP = 0f;
        try { morphFrame.h(System.nanoTime()); }
        catch (Throwable ignored) {}
    }

    /** Start/reverse the width morph from its current
     *  progress. Idempotent when already heading to (or
     *  settled at) the requested end, so register() may
     *  call it on every recomposition. */
    static synchronized void startMorph(boolean expand) {
        float to = expand ? 1f : 0f;
        if (morphRunning && morphTo == to) return;
        if (!morphRunning && morphP == to) {
            morphToExpand = expand;
            return;
        }
        morphFrom = morphP;
        morphTo = to;
        morphToExpand = expand;
        float span = Math.abs(to - morphFrom);
        long full = expand ? MORPH_IN_MS : COLLAPSE_MS;
        morphDurMs = Math.max(90L,
                Math.round(full * span));
        morphStartNs = 0L;
        morphRunning = true;
        final int gen = ++morphGen;
        try {
            MAIN.postDelayed(new Runnable() {
                public void run() {
                    synchronized (klsearchanim.class) {
                        if (gen == morphGen && morphRunning)
                            settleMorph();
                    }
                }
            }, morphDurMs + 450L);
        } catch (Throwable ignored) {}
        Choreographer.getInstance().postFrameCallback(
                new Choreographer.FrameCallback() {
            public void doFrame(long frameTimeNs) {
                synchronized (klsearchanim.class) {
                    if (gen != morphGen || !morphRunning)
                        return;
                    if (morphStartNs == 0L)
                        morphStartNs = frameTimeNs;
                    float q = (frameTimeNs - morphStartNs)
                            / (morphDurMs * 1000000f);
                    if (q >= 1f) { settleMorph(); return; }
                    morphP = morphFrom + (morphTo - morphFrom)
                            * contentEase(q);
                    try { morphFrame.h(frameTimeNs); }
                    catch (Throwable ignored) {}
                }
                Choreographer.getInstance()
                        .postFrameCallback(this);
            }
        });
        try { morphFrame.h(System.nanoTime()); }
        catch (Throwable ignored) {}
    }

    private static void settleMorph() {
        morphP = morphTo;
        morphRunning = false;
        morphGen++;
        try { morphFrame.h(System.nanoTime()); }
        catch (Throwable ignored) {}
    }

    private static volatile Object lastButtonMod = null;
    private static volatile y11 lastButtonDecorated = null;

    /** cw.h search-bar modifier seam (replaces
     *  klplaylistpage.searchModifier, same call site).
     *  Collapsed: 72x52 required size pinned TopEnd --
     *  the standard circle. Expanded while morphing:
     *  required width grows/shrinks between 72dp and
     *  full layout width, TopEnd anchored so the right
     *  edge never moves and the box + cancel pull out
     *  of / back into the button. Expanded settled:
     *  modifier untouched (host fillMaxWidth). Reading
     *  morphFrame subscribes the cw.h scope so each
     *  morph frame recomposes the bar at its new width;
     *  at rest nothing writes the frame. State is read
     *  live (expanded argument + morph progress), so
     *  the button form always matches actual state. */
    public static y11 searchModifier(y11 mod,
            boolean expanded) {
        if (mod == null) return mod;
        try {
            morphFrame.g();
            if (!expanded) {
                if (lastButtonDecorated != null
                        && (mod == lastButtonMod
                            || mod.equals(lastButtonMod)))
                    return lastButtonDecorated;
                y11 m = yy1.f(yy1.n(mod, y1.i, false),
                        BUTTON_W_DP, BAR_H_DP);
                lastButtonMod = mod;
                lastButtonDecorated = m;
                return m;
            }
            if (!morphRunning && morphP >= 1f) return mod;
            float w = morphWidth(morphP, layoutTargetW());
            return yy1.f(yy1.n(mod, y1.i, false),
                    w, BAR_H_DP);
        } catch (Throwable t) {
            return mod;
        }
    }

    // ---- 3.0.119 content pull-through state machine ----
    // One leg at a time on one surface. factor is the
    // content translationY in screen heights (negative =
    // pulled up, positive = pulled down); alpha rides the
    // same leg. Entry travel is upward (home out the top,
    // search in from below), exit is its exact reverse
    // (search out the bottom, home back in from above),
    // submit keeps travelling upward (out the top, back
    // in from below). Reversing mid-leg starts from the
    // current factor/alpha, so no leg ever jump-cuts.
    // 3.0.128: cancel inside HOME_OUT pulls home back
    // from the current factor/alpha (cancelEntry-
    // Content), and a mode flip mid-SEARCH_IN/SUBMIT
    // queues one SUBMIT leg for settle instead of
    // hard-starting from 0/1.
    static final int SURFACE_HOME = 0;
    static final int SURFACE_SEARCH = 1;
    static final int LEG_NONE = 0;
    static final int LEG_HOME_OUT = 1;
    static final int LEG_SEARCH_IN = 2;
    static final int LEG_SUBMIT = 3;
    static final int LEG_SEARCH_OUT = 4;
    static final int LEG_HOME_IN = 5;
    static final long HOME_OUT_MS = 280L;
    static final long SEARCH_IN_MS = 340L;
    static final long SUBMIT_MS = 560L;
    static final long HOME_IN_MS = 340L;
    static final float HOME_OUT_FACTOR = -1.02f;
    static final float SEARCH_IN_FACTOR = 0.62f;
    static final float SUBMIT_FACTOR = 0.55f;

    private static volatile int surface = SURFACE_HOME;
    private static volatile int leg = LEG_NONE;
    private static volatile float factor = 0f;
    private static volatile float alpha = 1f;
    private static volatile boolean entering = false;
    private static volatile boolean pendingSearchIn = false;
    private static volatile int enterGen = 0;
    private static volatile float screenHpx = 2400f;
    private static long legStartNs = 0L;
    private static long legDurMs = 1L;
    private static float fromF = 0f, toF = 0f;
    private static float fromA = 1f, toA = 1f;
    private static Runnable legDone = null;
    private static volatile int legGen = 0;
    private static volatile boolean clockRunning = false;
    private static final td1 contentFrame = new td1(0L);
    private static boolean modeKnown = false;
    // Mode flips that arrived mid-leg (SEARCH_IN /
    // SUBMIT): queued, one SUBMIT leg each, run by
    // settleLeg() when the current leg lands. A flip
    // must never hard-start SUBMIT from 0/1 while
    // content is displaced (that jump-cut was the
    // 3.0.119 review finding), and must not be lost
    // or duplicated: noteSearchMode only counts a
    // real flip, settleLeg decrements exactly once
    // per queued leg it starts.
    private static int pendingSubmitCount = 0;
    private static boolean lastResultsMode = false;

    // Pure curves (JVM-testable, no Android types).
    public static float clamp01(float x) {
        return x < 0f ? 0f : (x > 1f ? 1f : x);
    }
    /** Same container curve as klplaylistanim: travel
     *  spread over the whole leg, soft landing. */
    public static float contentEase(float x) {
        x = clamp01(x);
        float s = x * x * (3f - 2f * x);
        return 0.35f * x + 0.65f * s;
    }
    public static float lerpF(float a, float b, float t) {
        return a + (b - a) * t;
    }
    /** Submit leg: out up to -SUBMIT_FACTOR by 45%, then
     *  back in from +SUBMIT_FACTOR to 0. Continuous
     *  upward travel; the swap point is fully out. */
    public static float submitFactor(float p) {
        p = clamp01(p);
        if (p < 0.45f)
            return -SUBMIT_FACTOR * contentEase(p / 0.45f);
        return SUBMIT_FACTOR
                * (1f - contentEase((p - 0.45f) / 0.55f));
    }
    public static float submitAlpha(float p) {
        p = clamp01(p);
        if (p < 0.45f) return 1f - contentEase(p / 0.45f);
        return contentEase((p - 0.45f) / 0.55f);
    }
    public static int contentSurface() { return surface; }
    public static int contentLeg() { return leg; }
    public static float contentFactor() { return factor; }
    public static float contentAlpha() { return alpha; }

    private static void startLeg(int newLeg, float fF, float tF,
                                 float fA, float tA, long durMs,
                                 Runnable done) {
        // Screen height once per leg, not per
        // recomposition: decorateHome/decorateSearchContent
        // used to refresh it on every composition (every
        // keystroke on the search surface). Rotation
        // mid-leg keeps the leg's height until it settles
        // (<=560ms), which only scales the travel factor.
        refreshScreenH();
        leg = newLeg;
        fromF = fF; toF = tF; fromA = fA; toA = tA;
        factor = fF; alpha = fA;
        legDurMs = durMs > 0L ? durMs : 1L;
        legStartNs = 0L;
        legDone = done;
        final int gen = ++legGen;
        // Watchdog: a dropped frame chain must never leave
        // content pulled off-screen or invisible.
        try {
            MAIN.postDelayed(new Runnable() {
                public void run() {
                    if (gen == legGen && leg != LEG_NONE)
                        settleLeg();
                }
            }, legDurMs + 450L);
        } catch (Throwable ignored) {}
        ensureClock();
        try { contentFrame.h(System.nanoTime()); }
        catch (Throwable ignored) {}
    }

    private static void settleLeg() {
        if (leg == LEG_NONE) return;
        if (leg == LEG_SUBMIT) { factor = 0f; alpha = 1f; }
        else { factor = toF; alpha = toA; }
        leg = LEG_NONE;
        legGen++;
        Runnable r = legDone;
        legDone = null;
        try { contentFrame.h(System.nanoTime()); }
        catch (Throwable ignored) {}
        if (r != null) {
            try { r.run(); } catch (Throwable ignored) {}
        }
        // Drain one queued mode flip now that this leg
        // has landed at rest (factor 0 / alpha 1 on the
        // search surface), so its SUBMIT leg starts
        // from rest instead of jump-cutting mid-leg.
        // If legDone started another leg, wait for that
        // leg's settle; exit/enter/cancel clear the
        // queue, so a stale flip cannot resurrect here.
        if (pendingSubmitCount > 0
                && surface == SURFACE_SEARCH
                && leg == LEG_NONE) {
            pendingSubmitCount--;
            startLeg(LEG_SUBMIT, 0f, 0f, 1f, 1f,
                    SUBMIT_MS, null);
        }
    }

    private static void ensureClock() {
        if (clockRunning) return;
        clockRunning = true;
        try {
            Choreographer.getInstance().postFrameCallback(
                    new Choreographer.FrameCallback() {
                public void doFrame(long frameTimeNs) {
                    try {
                        if (leg == LEG_NONE) {
                            clockRunning = false;
                            return;
                        }
                        if (legStartNs == 0L)
                            legStartNs = frameTimeNs;
                        float p = (frameTimeNs - legStartNs)
                                / (legDurMs * 1000000f);
                        if (p >= 1f) {
                            clockRunning = false;
                            settleLeg();
                            return;
                        }
                        if (leg == LEG_SUBMIT) {
                            factor = submitFactor(p);
                            alpha = submitAlpha(p);
                        } else {
                            float e = contentEase(p);
                            factor = lerpF(fromF, toF, e);
                            alpha = lerpF(fromA, toA, e);
                        }
                        contentFrame.h(frameTimeNs);
                        Choreographer.getInstance()
                                .postFrameCallback(this);
                    } catch (Throwable t) {
                        clockRunning = false;
                        settleLeg();
                    }
                }
            });
        } catch (Throwable t) {
            clockRunning = false;
            settleLeg();
        }
    }

    /** Tap search on the home bar: deliver the host
     *  TRUE at once (return false) so the search page
     *  mounts with the bar at button geometry and the
     *  width morph pulls box + cancel out of the button.
     *  The old HOME_OUT delay moved/faded the button
     *  itself with the home content layer before the
     *  full-width bar snapped in. Search content still
     *  pulls in from below via pendingSearchIn; if the
     *  host never mounts search (gate/error), restore
     *  home content and morph instead of leaving a
     *  displaced surface. Duplicate taps while entering
     *  are dropped by the caller-side expanded check
     *  and the surface guard here. */
    static boolean beginEnter(final pe0 host, final Object arg) {
        if (entering) return true; // duplicate tap: dropped
        if (surface == SURFACE_SEARCH && leg == LEG_NONE
                && pendingSearchIn) return true;
        entering = false;
        surface = SURFACE_SEARCH;
        factor = SEARCH_IN_FACTOR;
        alpha = 0f;
        pendingSearchIn = true;
        modeKnown = false;
        pendingSubmitCount = 0;
        final int gen = ++enterGen;
        MAIN.postDelayed(new Runnable() {
            public void run() {
                if (!pendingSearchIn || gen != enterGen)
                    return;
                pendingSearchIn = false;
                resetContentHome();
                resetMorph();
            }
        }, 900L);
        return false;
    }

    static void maybeBeginSearchIn() {
        if (!pendingSearchIn) return;
        pendingSearchIn = false;
        surface = SURFACE_SEARCH;
        startLeg(LEG_SEARCH_IN, SEARCH_IN_FACTOR, 0f,
                0f, 1f, SEARCH_IN_MS, null);
    }

    /** Cancel/back: search content pulls down out during
     *  the droplet-fuse window (reverse of entry). */
    static void beginExitContent() {
        pendingSearchIn = false;
        entering = false;
        modeKnown = false;
        pendingSubmitCount = 0;
        surface = SURFACE_SEARCH;
        startLeg(LEG_SEARCH_OUT, factor, SEARCH_IN_FACTOR,
                alpha, 0f, COLLAPSE_MS, null);
    }

    /** Host FALSE delivered, home mounting: home content
     *  pulls back in from above. */
    static void beginReturnHome() {
        surface = SURFACE_HOME;
        startLeg(LEG_HOME_IN, -SEARCH_IN_FACTOR, 0f,
                0f, 1f, HOME_IN_MS, null);
    }

    /** Cancel/back before expanded ever flipped (tap
     *  search, then cancel inside the HOME_OUT window):
     *  the pending TRUE delivery dies with the leg, and
     *  home content pulls back from wherever it had
     *  reached instead of snapping to rest (the other
     *  3.0.119 review finding). FALSE is delivered
     *  exactly once by the wrapCancel caller; this
     *  only retargets the content leg. Already at
     *  rest: settle in place, no leg needed. */
    static void cancelEntryContent() {
        pendingSearchIn = false;
        entering = false;
        modeKnown = false;
        pendingSubmitCount = 0;
        surface = SURFACE_HOME;
        if (factor == 0f && alpha == 1f) {
            leg = LEG_NONE;
            legGen++;
            legDone = null;
            try { contentFrame.h(System.nanoTime()); }
            catch (Throwable ignored) {}
            return;
        }
        startLeg(LEG_HOME_IN, factor, 0f,
                alpha, 1f, HOME_IN_MS, null);
    }

    static void resetContentHome() {
        pendingSearchIn = false;
        entering = false;
        modeKnown = false;
        pendingSubmitCount = 0;
        surface = SURFACE_HOME;
        leg = LEG_NONE;
        legGen++;
        legDone = null;
        factor = 0f;
        alpha = 1f;
        try { contentFrame.h(System.nanoTime()); }
        catch (Throwable ignored) {}
    }

    /** t4.b results-mode seam (p10): suggestions
     *  (hot/history) <-> results flip pulls the mounted
     *  content up out and back in from below. First call
     *  after entry only sets the baseline. */
    public static void noteSearchMode(boolean resultsMode) {
        if (!modeKnown) {
            modeKnown = true;
            lastResultsMode = resultsMode;
            return;
        }
        if (resultsMode == lastResultsMode) return;
        lastResultsMode = resultsMode;
        if (surface != SURFACE_SEARCH) return;
        if (leg == LEG_SEARCH_OUT || leg == LEG_HOME_OUT)
            return; // leaving/entering: flip is moot
        if (leg == LEG_SEARCH_IN || leg == LEG_SUBMIT) {
            // Mid-leg flip: queue it. Starting SUBMIT
            // here would hard-reset factor/alpha to
            // 0/1 from wherever content currently is
            // (e.g. +0.62H/0 during SEARCH_IN).
            pendingSubmitCount++;
            return;
        }
        startLeg(LEG_SUBMIT, 0f, 0f, 1f, 1f, SUBMIT_MS, null);
    }

    private static void refreshScreenH() {
        try {
            float h = android.content.res.Resources
                    .getSystem().getDisplayMetrics().heightPixels;
            if (h > 200f) screenHpx = h;
        } catch (Throwable ignored) {}
    }

    /** job73 task211 dex seam: vertical content travel.
     *  ro1.D is translationX, ro1.L is translationY;
     *  the factor is in screen heights, so it belongs
     *  on L only. Worker5: grep contentTy in smali and
     *  confirm its result feeds L, with D pinned 0. */
    static float contentTy(float factor, float screenH) {
        return factor * screenH;
    }

    private static final pe0 homeContentBlock = new pe0() {
        public Object invoke(Object o) {
            ro1 s = (ro1) o;
            // Deferred snapshot read inside the layer
            // block (same mechanism as the bar layer's
            // page-spring read): a leg frame invalidates
            // only this layer. Reading it in
            // decorateHome composition instead subscribed
            // the whole home scope and recomposed it on
            // every animation frame.
            contentFrame.g();
            boolean mine = surface == SURFACE_HOME;
            s.b(mine ? alpha : 1f);
            s.m(1f); s.q(1f);
            s.D(0f);
            s.L(mine ? contentTy(factor, screenHpx)
                    : 0f);
            s.k(null);
            return null;
        }
    };
    private static final pe0 searchContentBlock = new pe0() {
        public Object invoke(Object o) {
            ro1 s = (ro1) o;
            // Deferred read, see homeContentBlock: layer
            // invalidation per leg frame, no recomposition
            // of the hot/history/results scope per frame.
            contentFrame.g();
            boolean mine = surface == SURFACE_SEARCH;
            s.b(mine ? alpha : 0f);
            s.m(1f); s.q(1f);
            s.D(0f);
            s.L(mine ? contentTy(factor, screenHpx)
                    : contentTy(SEARCH_IN_FACTOR,
                            screenHpx));
            s.k(null);
            return null;
        }
    };

    private static volatile Object lastHomeMod = null;
    private static volatile y11 lastHomeDecorated = null;
    private static volatile Object lastSearchMod = null;
    private static volatile y11 lastSearchDecorated = null;

    /** bz.c home root modifier. No snapshot read in
     *  composition (the layer block reads it deferred);
     *  identity at rest. */
    public static y11 decorateHome(y11 mod) {
        if (mod == null) return mod;
        if (lastHomeDecorated != null
                && (mod == lastHomeMod
                    || mod.equals(lastHomeMod))) {
            return lastHomeDecorated;
        }
        y11 decorated = gh.m(mod, homeContentBlock);
        lastHomeMod = mod;
        lastHomeDecorated = decorated;
        return decorated;
    }

    /** t4.b content-branch modifier (hot/history list,
     *  searching/empty text, results list). First compose
     *  after the home pull-out starts the pull-in. */
    public static y11 decorateSearchContent(y11 mod) {
        if (mod == null) return mod;
        // No composition snapshot read / screen-height
        // refresh here (per keystroke); the layer block
        // reads the frame deferred and startLeg refreshes
        // the height once per leg. maybeBeginSearchIn
        // stays: first compose after the pull-out (and
        // register(), every cw.h recomposition) starts
        // the pull-in leg.
        maybeBeginSearchIn();
        if (lastSearchDecorated != null
                && (mod == lastSearchMod
                    || mod.equals(lastSearchMod))) {
            return lastSearchDecorated;
        }
        y11 decorated = gh.m(mod, searchContentBlock);
        lastSearchMod = mod;
        lastSearchDecorated = decorated;
        return decorated;
    }
}
