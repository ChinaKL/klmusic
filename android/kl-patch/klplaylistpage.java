// NOTE: no package decl -- compiled in root package,
// injected at smali root like klanim/klplaylistanim.
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Choreographer;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Playlist page file-manager layout adapter
 *  (job50 task127, main-chat decision A).
 *
 *  Host seams (patch_3121.py):
 *   - cw.h collapsed search bar: searchModifier() turns
 *     the full-width COUI SearchBar into a 52dp circle
 *     pinned top-end (wrapContentSize TopEnd + size).
 *     The bar itself, its click target and the whole
 *     expand/cancel droplet flow (klsearchanim) are
 *     untouched; expanded=true returns the modifier
 *     unchanged, so the search page is byte-identical
 *     in behaviour.
 *   - th0 playlist group: notePlaylists(list) at entry,
 *     favCard() on the favourites Item (first, 96dp
 *     tall, icon 72dp in the host), playlistCard() on
 *     each self-built playlist Item (72dp, real song
 *     count stays in the host summary lambda reading
 *     LocalPlaylist.getSongs().size()), newCard() on
 *     the new-playlist Item (last in the card area).
 *     Below the card area the host adds a name-only
 *     list (same playlists, title lambda only, no
 *     icon/summary) -- see patch_3121.py.
 *
 *  Create animation: notePlaylists() baselines the ids
 *  present on first composition; an id appearing later
 *  is a freshly created playlist (LibraryRepo
 *  .createPlaylist updates the playlists StateFlow and
 *  pushes to PlaylistSyncer; the host recomposes th0
 *  with the fresh list, which is the pulled-back real
 *  name/count -- no placeholder data is ever shown).
 *  An EMPTY first frame does not baseline (3.0.124 fix):
 *  the host may compose once with an empty list before
 *  the real playlists arrive, and baselining that empty
 *  frame made every old playlist look newly created on
 *  arrival. The first non-empty list baselines instead,
 *  unless empty frames persisted past EMPTY_GRACE_MS --
 *  then empty was the real state (zero playlists) and
 *  the next arrival is a genuine first creation.
 *  For CREATE_MS the new card's content runs
 *  blur+transparent -> blur clearing to sharp while
 *  the card border/background (clip+background, outer
 *  modifiers) stays fully opaque: only the inner
 *  graphicsLayer carries alpha/blur. The name/count
 *  shown during the animation are read live by the
 *  host lambdas (oh0 title getName(), summary
 *  getSongs().size()) from the fresh LocalPlaylist
 *  instance th0 captures on each recomposition; this
 *  class keeps no name/count snapshot of its own.
 *
 *  COUI: no new component is introduced. Cards are the
 *  existing COUI Item rows with height/clip/background
 *  modifiers (same modifier families the host already
 *  uses: yy1 size, bz.r clip, eo0.j background,
 *  jp1.a rounded shape, gh.m graphicsLayer -- the
 *  klplaylistanim seam). Colours are translucent COUI
 *  accent blue so both themes keep contrast.
 *  Every entry point fails open to the plain host
 *  modifier. No privileged interface is touched. */
public final class klplaylistpage {
    private klplaylistpage() {}

    public static final long CREATE_MS = 900L;
    // Phase A share: content held blurry + transparent.
    static final float HOLD = 0.35f;
    static final float MAX_BLUR_DP = 14f;

    // Translucent accent tints (Compose Color ULong,
    // ARGB in the high 32 bits, sRGB).
    private static final long TINT_FAV = 0x242f7bff00000000L;
    private static final long TINT_CARD = 0x142f7bff00000000L;
    private static final long TINT_NEW = 0x0f2f7bff00000000L;

    // ---- pure curves (JVM-testable) ----
    public static float clamp01(float x) {
        return x < 0f ? 0f : (x > 1f ? 1f : x);
    }
    static float ease(float x) {
        x = clamp01(x);
        return x * x * (3f - 2f * x);
    }
    /** Create content alpha: held transparent through
     *  HOLD, then eases in to fully opaque. */
    public static float createAlpha(float p) {
        p = clamp01(p);
        if (p <= HOLD) return 0.12f;
        return 0.12f + 0.88f * ease((p - HOLD) / (1f - HOLD));
    }
    /** Create content blur: full through HOLD, then
     *  decays to sharp (blurry -> clear). */
    public static float createBlurDp(float p) {
        p = clamp01(p);
        if (p <= HOLD) return MAX_BLUR_DP;
        float u = 1f - ease((p - HOLD) / (1f - HOLD));
        return MAX_BLUR_DP * u * u;
    }
    public static float createProgress(long startMs,
            long nowMs) {
        if (startMs <= 0L) return 1f;
        return clamp01((nowMs - startMs) / (float) CREATE_MS);
    }

    // ---- new-playlist tracking ----
    // Empty-first-frame grace: an empty list seen before
    // baselining is treated as "not loaded yet" for this
    // long; only empty frames persisting past it count
    // as a real zero-playlist state. Local playlists are
    // loaded synchronously in the LibraryRepo
    // constructor, so a normal restart's real list
    // arrives on the next composition, far inside this.
    public static final long EMPTY_GRACE_MS = 3000L;
    private static final Set<String> known =
            new HashSet<String>();
    private static boolean baselined = false;
    private static long firstEmptyMs = 0L;
    private static final Map<String, Long> animStart =
            new HashMap<String, Long>();
    private static final td1 frame = new td1(0L);
    private static boolean clockRunning = false;
    private static final Handler main =
            new Handler(Looper.getMainLooper());

    static String idOf(Object playlist) {
        try {
            Method m = playlist.getClass()
                    .getMethod("getId");
            Object v = m.invoke(playlist);
            return v == null ? null : v.toString();
        } catch (Throwable t) { return null; }
    }
    /** Pure: has an empty pre-baseline state persisted
     *  long enough to count as real zero playlists? */
    public static boolean emptyGraceExpired(
            long firstEmpty, long nowMs) {
        return firstEmpty > 0L
                && nowMs - firstEmpty >= EMPTY_GRACE_MS;
    }

    /** Called by th0 on every composition with the
     *  host's fresh playlist list. The first non-empty
     *  list baselines existing ids (no animation for old
     *  playlists, even if earlier frames were empty
     *  while the real list had not arrived yet); empty
     *  frames before that do not baseline unless they
     *  persist past EMPTY_GRACE_MS (real zero-playlist
     *  state). A later unseen id starts the create
     *  animation; its displayed name/count come from
     *  the host lambdas reading the fresh list, not
     *  from any snapshot here. */
    public static synchronized void notePlaylists(
            List<?> playlists) {
        try {
            if (playlists == null) return;
            long now = SystemClock.uptimeMillis();
            Set<String> current = new HashSet<String>();
            for (Object pl : playlists) {
                if (pl == null) continue;
                String id = idOf(pl);
                if (id != null) current.add(id);
            }
            if (!baselined) {
                if (current.isEmpty()) {
                    if (firstEmptyMs == 0L) {
                        firstEmptyMs = now;
                    } else if (emptyGraceExpired(
                            firstEmptyMs, now)) {
                        baselined = true;
                    }
                    // Not loaded yet (or just confirmed
                    // really empty): nothing to animate.
                    known.retainAll(current);
                    animStart.keySet().retainAll(current);
                    return;
                }
                if (!emptyGraceExpired(firstEmptyMs, now)) {
                    // First real list arriving: baseline
                    // every id, animate none of them.
                    known.addAll(current);
                    baselined = true;
                    animStart.keySet().retainAll(current);
                    return;
                }
                // Empty persisted past the grace, so it
                // was real: fall through, arrivals below
                // are genuine new creations.
                baselined = true;
            }
            for (String id : current) {
                if (!known.contains(id)) {
                    animStart.put(id, now);
                    ensureClock();
                    armWatchdog(id);
                }
            }
            // Deleted playlists leave the known set; a
            // recreated playlist always has a new UUID.
            known.retainAll(current);
            known.addAll(current);
            animStart.keySet().retainAll(current);
        } catch (Throwable ignored) {}
    }

    public static synchronized boolean isAnimating(
            String id) {
        Long s = id == null ? null : animStart.get(id);
        if (s == null) return false;
        if (createProgress(s, SystemClock.uptimeMillis())
                >= 1f) {
            animStart.remove(id);
            return false;
        }
        return true;
    }
    private static void armWatchdog(final String id) {
        try {
            main.postDelayed(new Runnable() {
                public void run() {
                    synchronized (klplaylistpage.class) {
                        animStart.remove(id);
                    }
                    try {
                        frame.h(System.nanoTime());
                    } catch (Throwable ignored) {}
                }
            }, CREATE_MS + 400L);
        } catch (Throwable ignored) {}
    }

    private static void ensureClock() {
        if (clockRunning) return;
        clockRunning = true;
        try {
            Choreographer.getInstance()
                    .postFrameCallback(
                    new Choreographer.FrameCallback() {
                public void doFrame(long t) {
                    boolean any = false;
                    synchronized (klplaylistpage.class) {
                        long now =
                                SystemClock.uptimeMillis();
                        java.util.Iterator<Map.Entry<String,
                                Long>> it = animStart
                                .entrySet().iterator();
                        while (it.hasNext()) {
                            Map.Entry<String, Long> e =
                                    it.next();
                            if (createProgress(
                                    e.getValue(), now)
                                    >= 1f) {
                                it.remove();
                            } else {
                                any = true;
                            }
                        }
                    }
                    try { frame.h(t); }
                    catch (Throwable ignored) {}
                    if (any) {
                        Choreographer.getInstance()
                                .postFrameCallback(this);
                    } else {
                        clockRunning = false;
                        try { frame.h(t + 1L); }
                        catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable t) {
            clockRunning = false;
        }
    }

    // ---- modifiers ----
    // job103 task453: card corner 16 -> 20dp, the
    // file-manager main-card radius
    // (main_card_corner_radius 20dp, report
    // job96-task393 sec.2.6/8.1 category entry).
    // Heights/tints unchanged: favourites amplified
    // first and new-playlist last are the owner's
    // earlier playlist spec, not report values.
    private static y11 card(y11 mod, float heightDp,
            long tint) {
        y11 m = yy1.d(mod, heightDp);
        m = bz.r(m, jp1.a(20f));
        m = eo0.j(m, tint, jp1.a(20f));
        return m;
    }

    /** Favourites: first and amplified (96dp card;
     *  host also raises its icon to 72dp). */
    public static y11 favCard(y11 mod) {
        if (mod == null) return mod;
        try { return card(mod, 96f, TINT_FAV); }
        catch (Throwable t) { return mod; }
    }

    /** New-playlist button card (last in card area). */
    public static y11 newCard(y11 mod) {
        if (mod == null) return mod;
        try { return card(mod, 64f, TINT_NEW); }
        catch (Throwable t) { return mod; }
    }

    private static final Map<String, pe0> layerBlocks =
            new HashMap<String, pe0>();
    private static final fg[] blurCache = new fg[8];
    private static float blurDensity = 0f;

    /** Self-built playlist card. Border/background are
     *  outer modifiers and stay opaque; while the
     *  create animation runs, an inner graphicsLayer
     *  carries the content alpha/blur. At rest no layer
     *  is attached (no empty layer over the backdrop). */
    public static y11 playlistCard(y11 mod,
            Object playlist) {
        if (mod == null) return mod;
        try {
            frame.g();
            y11 m = card(mod, 72f, TINT_CARD);
            final String id = idOf(playlist);
            if (id == null || !isAnimating(id)) return m;
            pe0 block;
            synchronized (klplaylistpage.class) {
                block = layerBlocks.get(id);
                if (block == null) {
                    block = new pe0() {
                        public Object invoke(Object o) {
                            // job72 task201: snapshot
                            // read inside layer block,
                            // else create-card alpha/blur
                            // freezes at first frame.
                            frame.g();
                            ro1 s = (ro1) o;
                            long start;
                            synchronized (
                                    klplaylistpage.class) {
                                Long v = animStart.get(id);
                                start = v == null
                                        ? 0L : v.longValue();
                            }
                            float p = createProgress(start,
                                    SystemClock
                                            .uptimeMillis());
                            float density = s.getDensity();
                            if (density <= 0f)
                                density = 2.75f;
                            s.b(createAlpha(p));
                            float blur = createBlurDp(p);
                            int step = Math.round(blur / 2f);
                            if (step <= 0) {
                                s.k(null);
                            } else {
                                if (step > 7) step = 7;
                                if (blurDensity != density) {
                                    blurDensity = density;
                                    for (int i = 0;
                                            i < blurCache.length;
                                            i++)
                                        blurCache[i] = null;
                                }
                                if (blurCache[step] == null)
                                    blurCache[step] = new fg(
                                            step * 2f * density);
                                s.k(blurCache[step]);
                            }
                            return null;
                        }
                    };
                    layerBlocks.put(id, block);
                }
            }
            return gh.m(m, block);
        } catch (Throwable t) {
            return mod;
        }
    }

    /** Collapsed search: 52dp circle at top-end.
     *  Expanded search page: modifier unchanged. */
    public static y11 searchModifier(y11 mod,
            boolean expanded) {
        if (mod == null || expanded) return mod;
        try {
            return yy1.h(yy1.n(mod, y1.i, false), 52f);
        } catch (Throwable t) {
            return mod;
        }
    }
}
