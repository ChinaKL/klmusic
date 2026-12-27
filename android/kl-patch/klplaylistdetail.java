// NOTE: no package decl -- compiled in root package,
// injected at smali root like klanim/klplaylistanim.
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Playlist-detail / recent / favourites container
 *  transition adapter (COUI overhaul, library slice).
 *
 *  Diagnosis (2026-12-23 read-only inventory): the three
 *  content-list detail pages -- local playlist, recent
 *  played (history) and favourites -- all compose through
 *  the obfuscated host do0.l(), and the remote playlist
 *  detail through do0.m(). Neither called the existing
 *  klplaylistanim engine, so tapping a playlist hard-cut
 *  to the detail and the top-bar back hard-cut away:
 *  exactly the "expand has animation, close does not /
 *  some have none at all" recording complaint. Only the
 *  recommend page (klrec, another slice) was wired.
 *
 *  This adapter is the library slice's seam. It does not
 *  reimplement motion: klplaylistanim (shared engine,
 *  used as-is) owns the reversible progress, container
 *  ease, spring scale, progressive blur decay and caustic
 *  phase learned from the in-package COUI prototype
 *  library com.itos.coui (ItosEO/COUI-Kit, MPL-2.0;
 *  demo com.itos.coui.demo 17.0.0, see
 *  ~/memory/topics/coui.md: motion/CouiSpring,
 *  navigation3 BackTransitions, effect/CouiGradientBlur
 *  + CouiCausticShader). klresponsive owns window-size
 *  adaptation; the detail root itself already composes
 *  under the COUI backdrop/top-app-bar in the host, and
 *  its menus/dialogs already go through COUI DialogKt
 *  (cw.c) and CouiPageComponents Item (cw.a), so no
 *  non-COUI component is introduced here.
 *
 *  Wiring (patch_playlistdetail.py, do0.l/do0.m only):
 *   - enter(key) at the top of do0.l/do0.m: first sight
 *     of a detail key resets the engine to the source
 *     card and begins the one-shot open; recompositions
 *     of the same key are no-ops, so the morph is never
 *     restarted mid-flight or after settling.
 *   - decorate(rootModifier, key) on the detail root:
 *     klplaylistanim.decorateDetail graphicsLayer
 *     (alpha / scale toward the tapped card / translation
 *     / progressive blur, identity when settled). Values
 *     are dp/progress based, so narrow, fold, tablet,
 *     landscape and small windows only change layout,
 *     never the animation ranges.
 *   - wrapBack(onBack) replaces the host onBack before
 *     it reaches the header/body: a tap first runs the
 *     reverse morph (beginClose, same progress reversed,
 *     interruptible) and only delivers the host onBack
 *     after CLOSE_MS, so the detail stays mounted for
 *     the closing animation instead of unmounting in the
 *     same click. Duplicate taps during the close are
 *     ignored; switching to a different detail mid-close
 *     cancels the pending delivery and opens the new one.
 *
 *  System back / gesture back (G3 self-heal): the host
 *  (gq0, worker 2) has no BackHandler, so a system back
 *  can unmount the detail without wrapBack ever running.
 *  enteredKey then stays set and the next entry of the
 *  same key would no-op with no expand morph. The
 *  adapter heals that itself: enter/decorate/wrapBack
 *  heartbeat while mounted, and the host onBack lambda
 *  is a remembered slot instance (verified at all four
 *  gq0 call sites: stable identity while mounted, a new
 *  instance after unmount + re-entry). Same key +
 *  heartbeat gap over STALE_GAP_MS + (onBack identity
 *  changed / old lambda collected / engine closed,
 *  closing externally, or kind taken over by another
 *  entry) = re-entry after a non-wrapBack leave, so the
 *  expand morph replays. A pure timeout clear of
 *  enteredKey was rejected: it would also fire while
 *  the page sits idle mounted, and wrapBack would then
 *  see enteredKey == null and deliver the top-bar back
 *  instantly with no close morph. Gap alone never
 *  replays, so an idle page recomposing after a pause
 *  does not false-play. The closing morph on the
 *  system-back path itself still needs the host to
 *  intercept back and call handleSystemBack(onBack)
 *  (see that method); until then that one path hard-
 *  cuts on close but no longer poisons the next open.
 *
 *  Every entry point fails open to the pre-existing
 *  behaviour (hard cut) instead of breaking navigation.
 *  No privileged interface is touched. */
public final class klplaylistdetail {
    private klplaylistdetail() {}

    // Detail keys that are the recent-played (history)
    // page; everything else is a playlist/favourites page.
    static final String KEY_RECENT = "最近播放";

    // Heartbeat gap after which a same-key enter is
    // treated as possibly a re-entry (see class doc).
    // Open morph is 460ms with per-frame heartbeats, so
    // 800ms of silence means settled + left, or idle.
    static final long STALE_GAP_MS = 800L;

    private static String enteredKey = null;
    // job88 task347: heal-replay at most once per
    // entered key. A heal that fires repeatedly while
    // the page stays mounted (sparse recompositions
    // >800ms apart + onBack identity churn) replays
    // the staged-blur morph forever and the page
    // never stays clear. One heal still covers the
    // genuine system-back re-entry; later same-key
    // entries show clear without replaying blur.
    private static String healedKey = null;
    private static boolean closing = false;
    private static Runnable pendingDelivery = null;
    private static long lastSeenMs = 0L;
    private static boolean hasLastOnBack = false;
    private static WeakReference<ee0> lastOnBack = null;
    // Gap measured by the latest same-key enter(), armed
    // for the wrapBack() call that follows it in the
    // same composition (enter runs before wrapBack at
    // the do0.l/do0.m method top, so wrapBack cannot
    // measure the gap itself). Consumed once; a stale
    // arm (e.g. handleSystemBack with no fresh enter)
    // never heals.
    private static long healGapMs = -1L;
    private static long healArmedAtMs = 0L;
    private static final Handler main =
            new Handler(Looper.getMainLooper());

    // Wrapper cache: host onBack identity -> wrapper, so
    // recomposition does not churn the header parameters.
    private static final Map<ee0, ee0> wrappers =
            Collections.synchronizedMap(
                    new WeakHashMap<ee0, ee0>());

    /** Pure: which engine kind a detail key animates as. */
    public static int kindFor(String key) {
        return KEY_RECENT.equals(key)
                ? klplaylistanim.KIND_RECENT
                : klplaylistanim.KIND_PLAYLIST;
    }

    /** Pure state decision, unit-testable offline:
     *  0 = no-op (same detail recomposing, or same detail
     *  still closing), 1 = (re)open this key. */
    public static int enterAction(String key,
            String entered, boolean isClosing) {
        if (key == null) key = "";
        if (key.equals(entered)) return 0;
        return 1;
    }

    /** Pure G3 self-heal decision, unit-testable offline:
     *  1 = same key is a re-entry after a non-wrapBack
     *  leave (system back / gesture / tab switch), replay
     *  the expand morph; 0 = still mounted (or closing),
     *  do not false-play. Requires a heartbeat gap over
     *  STALE_GAP_MS plus a second signal: host onBack
     *  identity changed (remembered lambda recreated
     *  after unmount, or collected), or the shared engine
     *  no longer holds this page's settled-open state
     *  (closed/reset, closing without our closing flag,
     *  or kind taken over by another entry). Gap alone
     *  (idle page recomposing) never replays. */
    public static int healAction(String key,
            String entered, boolean isClosing,
            float progress, int direction, int engineKind,
            long gapMs, boolean onBackChanged) {
        if (key == null) key = "";
        if (!key.equals(entered) || isClosing) return 0;
        if (gapMs <= STALE_GAP_MS) return 0;
        if (onBackChanged) return 1;
        if (direction < 0) return 1;
        if (progress <= 0f && direction == 0) return 1;
        if (engineKind != 0
                && engineKind != kindFor(key)) return 1;
        return 0;
    }

    private static long nowMs() {
        try {
            return SystemClock.uptimeMillis();
        } catch (Throwable ignored) {
            return System.currentTimeMillis();
        }
    }

    /** Caller holds the class lock. */
    private static void clearEnteredLocked() {
        enteredKey = null;
        healedKey = null;
        hasLastOnBack = false;
        lastOnBack = null;
        healGapMs = -1L;
    }

    /** Called at the top of do0.l/do0.m during
     *  composition, before the detail root composes. */
    public static void enter(String key) {
        if (key == null) key = "";
        long now = nowMs();
        boolean reopen;
        synchronized (klplaylistdetail.class) {
            long gap = lastSeenMs == 0L
                    ? 0L : now - lastSeenMs;
            lastSeenMs = now;
            if (enterAction(key, enteredKey, closing) == 0) {
                // Same key: arm the gap for the wrapBack
                // identity check that follows in this
                // composition, and heal here if the engine
                // state already proves a stale enteredKey.
                healGapMs = gap;
                healArmedAtMs = now;
                float p = 1f;
                int dir = 0;
                int k = 0;
                try {
                    p = klplaylistanim.progress();
                    // Direction sign is not exposed. Our
                    // own open/close morphs (460/380ms)
                    // heartbeat per frame, so an engine
                    // still animating after a stale gap is
                    // not ours: treat as externally
                    // closing (direction -1 for healAction).
                    if (klplaylistanim.isAnimating()) {
                        dir = gap > STALE_GAP_MS ? -1 : 1;
                    }
                    k = klplaylistanim.kind();
                } catch (Throwable ignored) {}
                reopen = healAction(key, enteredKey, closing,
                        p, dir, k, gap, false) == 1;
                // job36-task94: same key re-entered while
                // the engine sits settled-closed and we are
                // NOT in our own close morph = stale
                // enteredKey (system back / tab switch /
                // watchdog-closed). The old heal needed an
                // 800ms gap + second signal, so a quick
                // re-entry no-oped and the detail stayed at
                // progress 0: max blur, alpha floor, blank.
                // Reopen unconditionally in this state.
                if (!reopen && !closing && p <= 0f && dir == 0)
                    reopen = true;
                if (reopen && key.equals(healedKey)
                        && p >= 1f && dir == 0)
                    reopen = false;
                if (reopen) healedKey = key;
                if (!reopen) return;
                healGapMs = -1L;
            } else {
                reopen = true;
                if (closing && pendingDelivery != null) {
                    // Navigated to a different detail while
                    // the old one was closing: the pending
                    // unmount must not fire into the new
                    // page.
                    main.removeCallbacks(pendingDelivery);
                    pendingDelivery = null;
                }
                closing = false;
                enteredKey = key;
                // New page: its wrapBack sets lastOnBack;
                // no identity heal for a fresh open.
                hasLastOnBack = false;
                lastOnBack = null;
                healGapMs = -1L;
            }
        }
        if (reopen) {
            try {
                klplaylistanim.reset();
                klplaylistanim.beginOpen(kindFor(key));
            } catch (Throwable ignored) {
                // Fail open: detail shows without the morph.
            }
        }
    }

    /** Detail root modifier gets the transition layer. */
    public static y11 decorate(y11 mod, String key) {
        boolean healOpen = false;
        synchronized (klplaylistdetail.class) {
            if (key != null && key.equals(enteredKey)) {
                lastSeenMs = nowMs();
                // job36-task94: mounted, entered, not
                // closing, yet engine settled-closed ->
                // start the open morph now (see enter()).
                if (!closing) {
                    try {
                        healOpen = klplaylistanim.isClosed();
                    } catch (Throwable ignored) {}
                }
            }
        }
        if (healOpen) {
            try {
                klplaylistanim.beginOpen(kindFor(key));
            } catch (Throwable ignored) {}
        }
        if (mod == null) return mod;
        try {
            return klplaylistanim.decorateDetail(
                    mod, kindFor(key));
        } catch (Throwable ignored) {
            return mod;
        }
    }

    /** Wrap the host onBack so the closing morph is seen
     *  before the host unmounts the detail page. */
    public static ee0 wrapBack(final ee0 onBack) {
        if (onBack == null) return onBack;
        // G3 identity heal: a remembered host onBack keeps
        // its identity while mounted; a different (or
        // collected) instance after a stale heartbeat gap
        // means this same-key page was unmounted without
        // wrapBack (system back) and re-entered, so replay
        // the expand morph enter() had to no-op. Our own
        // wrapper coming back through a restart lambda is
        // not an identity change.
        boolean isWrapper = false;
        try {
            isWrapper = wrappers.containsValue(onBack);
        } catch (Throwable ignored) {}
        if (!isWrapper) {
            String healKey = null;
            synchronized (klplaylistdetail.class) {
                long now = nowMs();
                boolean changed = hasLastOnBack
                        && (lastOnBack == null
                                || lastOnBack.get() != onBack);
                boolean armed = healGapMs >= 0L
                        && now - healArmedAtMs <= 500L;
                if (armed && enteredKey != null
                        && !enteredKey.equals(healedKey)
                        && healAction(enteredKey, enteredKey,
                                closing, 1f, 0,
                                kindFor(enteredKey),
                                healGapMs, changed) == 1) {
                    healKey = enteredKey;
                }
                healGapMs = -1L;
                hasLastOnBack = true;
                lastOnBack = new WeakReference<ee0>(onBack);
                lastSeenMs = now;
            }
            if (healKey != null) {
                healedKey = healKey;
                try {
                    klplaylistanim.reset();
                    klplaylistanim.beginOpen(
                            kindFor(healKey));
                } catch (Throwable ignored) {}
            }
        }
        synchronized (wrappers) {
            ee0 w = wrappers.get(onBack);
            if (w != null) return w;
            w = new ee0() {
                public Object invoke() {
                    synchronized (klplaylistdetail.class) {
                        if (closing) return null;
                        if (enteredKey == null) {
                            // Never entered through the seam
                            // (e.g. restored state): keep the
                            // original instant behaviour.
                            return onBack.invoke();
                        }
                        closing = true;
                    }
                    try {
                        if (klplaylistanim.isClosed()) {
                            synchronized (
                                    klplaylistdetail.class) {
                                closing = false;
                                clearEnteredLocked();
                            }
                            return onBack.invoke();
                        }
                        klplaylistanim.beginClose();
                    } catch (Throwable ignored) {
                        synchronized (klplaylistdetail.class) {
                            closing = false;
                            clearEnteredLocked();
                        }
                        return onBack.invoke();
                    }
                    Runnable deliver = new Runnable() {
                        public void run() {
                            synchronized (
                                    klplaylistdetail.class) {
                                if (pendingDelivery != this) {
                                    return;
                                }
                                pendingDelivery = null;
                                closing = false;
                                clearEnteredLocked();
                            }
                            try {
                                klplaylistanim.reset();
                            } catch (Throwable ignored) {}
                            onBack.invoke();
                        }
                    };
                    synchronized (klplaylistdetail.class) {
                        pendingDelivery = deliver;
                    }
                    main.postDelayed(deliver,
                            klplaylistanim.CLOSE_MS);
                    return null;
                }
            };
            wrappers.put(onBack, w);
            return w;
        }
    }

    /** HANDOVER for worker 1 / worker 2 (host owner):
     *  system-back closing morph. gq0.smali currently has
     *  no BackHandler / OnBackPressed callback at the four
     *  detail branches (do0.l calls at gq0 lines ~692
     *  recent, ~825 favourites, ~1154 local playlist;
     *  do0.m at ~1260 remote playlist), so system back /
     *  predictive gesture unmounts the detail instantly.
     *  Host fix, one call at the navigation-state level:
     *  when a detail branch is active, intercept system
     *  back (BackHandler in the gq0 host composition) and
     *  call handleSystemBack(hostOnBack) with the same
     *  onBack instance passed to do0.l/do0.m; if it
     *  returns true the back is consumed and the host
     *  must NOT unmount immediately -- wrapBack runs
     *  beginClose and delivers hostOnBack after CLOSE_MS,
     *  which performs the unmount. If it returns false
     *  (no detail entered through this seam) the host
     *  runs its default back behaviour. Do not call
     *  klplaylistanim.beginClose directly without the
     *  delayed delivery, or the page unmounts mid-morph.
     *  Until the host lands this, the adapter self-heal
     *  above keeps the next same-key open animated. */
    public static boolean handleSystemBack(ee0 onBack) {
        if (onBack == null) return false;
        synchronized (klplaylistdetail.class) {
            if (enteredKey == null) return false;
            // No fresh enter() precedes a system back, so
            // disarm the identity heal: this call must
            // close, never replay the open morph.
            healGapMs = -1L;
        }
        wrapBack(onBack).invoke();
        return true;
    }
}
