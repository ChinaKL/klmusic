// NOTE: no package decl -- root package, same
// convention as klanim/klplayeranim (injected at
// smali root).
import android.view.Choreographer;

/** Play-button loading spinner state (job45 task116).
 *
 *  Single shared loading truth: ni1.e (isBuffering) in
 *  the player StateFlow ki1.c. The load coroutine sets
 *  e=true/d=false at load start and e=false on success
 *  (d=true) or failure, so both the floating play bar
 *  (zw.c/uw -> zw.d) and the lyrics page (di1.d/ch1)
 *  read the exact same flag here -- one place cannot
 *  spin while the other still shows the old icon.
 *
 *  Recomposition: isLoading()/icon()/desc()/spin() read
 *  the snapshot frame state (td1, same seam as klanim),
 *  subscribing the calling restart scope. Parents that
 *  already recompose on every ni1 change (gq0 floating
 *  bar host, gh1 lyrics page) call sync(e); on a flip
 *  sync writes the frame state, invalidating both
 *  button scopes even when isPlaying/title params are
 *  unchanged and Compose would otherwise skip them.
 *  While loading, a Choreographer clock writes the
 *  frame state every frame (drives the rotation and
 *  guarantees the load-end flip is seen even if a
 *  parent is not composed); it stops after one final
 *  write when loading ends, so no spinner can stick.
 *
 *  Visual: the existing Filled.Refresh vector icon
 *  (rx.B(), already in-package) rotated by a
 *  graphicsLayer (gh.m + ro1.t rotationZ, same seam
 *  as klplayeranim) inside the unchanged COUI Fab /
 *  icon buttons. No new component, no third-party
 *  code or asset. When not loading the caller keeps
 *  its original play/pause icon and description, so
 *  the restored icon follows the actual isPlaying
 *  state, never a hard-coded one. */
public final class klplayload {
    private klplayload() {}

    private static final td1 frame = new td1(0L);
    private static volatile boolean last = false;
    private static boolean clockRunning = false;
    private static long spinStartNanos = 0L;
    private static final long SPIN_MS = 900L;

    private static final pe0 layerBlock = new pe0() {
        public Object invoke(Object o) {
            ro1 s = (ro1) o;
            float angle = 0f;
            if (readLoading()) {
                long ms = (System.nanoTime()
                        - spinStartNanos) / 1000000L;
                if (ms < 0L) ms = 0L;
                angle = (ms % SPIN_MS) * 360f / SPIN_MS;
            }
            s.t(angle);
            return null;
        }
    };

    private static final Choreographer.FrameCallback cb =
            new Choreographer.FrameCallback() {
        public void doFrame(long frameTimeNanos) {
            frame.h(frameTimeNanos);
            if (readLoading()) {
                Choreographer.getInstance()
                        .postFrameCallback(this);
            } else {
                clockRunning = false;
                last = false;
                // Final write: buttons must restore the
                // play/pause icon for the actual state.
                frame.h(System.nanoTime());
            }
        }
    };

    /** Live shared loading flag; false on any error so
     *  a broken read can never stick the spinner. */
    private static boolean readLoading() {
        try {
            Object v = ki1.c.getValue();
            return v instanceof ni1 && ((ni1) v).e;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void ensureClock() {
        if (clockRunning) return;
        clockRunning = true;
        spinStartNanos = System.nanoTime();
        try {
            Choreographer.getInstance()
                    .postFrameCallback(cb);
        } catch (Throwable ignored) {
            clockRunning = false;
        }
    }

    /** For button composition: subscribes the caller
     *  to frame writes and returns the live flag. */
    public static boolean isLoading() {
        frame.g();
        boolean l = readLoading();
        if (l) ensureClock();
        return l;
    }

    /** Parent poke (gq0/gh1, already recomposing on
     *  ni1 changes): a flip invalidates both button
     *  scopes via the frame state. Writes only on
     *  change, never per recomposition. */
    public static void sync(boolean loading) {
        if (loading != last) {
            last = loading;
            frame.h(System.nanoTime());
        }
        if (loading) ensureClock();
    }

    /** Loading icon while loading, else the caller's
     *  original play/pause icon untouched. */
    public static zj0 icon(zj0 playPause) {
        return isLoading() ? rx.B() : playPause;
    }

    /** Loading description while loading, else the
     *  caller's original play/pause description. */
    public static String desc(String playPause) {
        return isLoading() ? "加载中" : playPause;
    }

    /** Gate for the shared icon-button renderers
     *  (zw.d/di1.b, also used by next/playlist/etc):
     *  only the play button ever carries this desc. */
    public static boolean isLoadDesc(String d) {
        return "加载中".equals(d);
    }

    /** job72 task200 (item 2): live click gate for the
     *  floating play bar renderer (zw.d). True only
     *  while this button carries the loading desc AND
     *  the shared loading flag is actually on right
     *  now -- read live on every recomposition (and
     *  isLoading() subscribes the caller to frame
     *  writes), so the click is disabled exactly while
     *  loading and restored the moment loading ends,
     *  never from a stale desc alone. Next/playlist
     *  buttons never carry the loading desc, so they
     *  stay clickable. */
    public static boolean gateLoading(String d) {
        return isLoadDesc(d) && isLoading();
    }

    /** Dark flag for the COUI loading dialog spinner
     *  (LoadingDialogKt.LoadingIndicator via its
     *  public synthetic bridge f): true draws the
     *  white spinner for dark surfaces, false the
     *  black one.
     *
     *  job73 task209 root-cause fix: job72 task200
     *  derived this from the play-icon tint luma,
     *  assuming a light tint means a dark surface.
     *  The floating bar play tint is the COUI accent
     *  in BOTH themes (zw.c passes
     *  CouiColorScheme.getAccent(): day 0xFF0080FF
     *  luma 104, night 0xFF1A8CFF luma 119, both
     *  below the old 128 midpoint), so the spinner
     *  was black even on the dark bar -- the black
     *  arc at ~3s in the 136 recording. Tint cannot
     *  tell the surface darkness here. Read the
     *  app's live dark-theme snapshot state instead
     *  (yp0.b(), the same flag zw.c itself reads to
     *  pick its material): it flips with the actual
     *  theme, so the spinner colour is decided by
     *  the real current state on every recomposition,
     *  never by a stale or inferred value. The tint
     *  parameter is kept only so the zw.d seam and
     *  its signature stay unchanged. */
    public static boolean spinnerDark(long tint) {
        try {
            return yp0.b();
        } catch (Throwable ignored) {
            // Never let a broken theme read stick the
            // spinner invisible: fall back to the old
            // tint-luma guess only on failure.
            long argb = tint >>> 32;
            long r = (argb >> 16) & 0xffL;
            long g = (argb >> 8) & 0xffL;
            long b = argb & 0xffL;
            return (r * 299L + g * 587L + b * 114L)
                    >= 128000L;
        }
    }

    /** Rotating layer for the loading icon. Caller
     *  applies it only while loading; identity angle
     *  when not loading as a safety net. */
    public static y11 spin(y11 mod) {
        frame.g();
        if (mod == null) mod = v11.e;
        return gh.m(mod, layerBlock);
    }
}
