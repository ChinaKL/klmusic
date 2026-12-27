// NOTE: no package decl on purpose -- root package,
// same convention as kluishell/kluiplayback/kluisearch.
//
// KLUI data wiring (job30 task83 rework, base/integration
// worker). This is the ONLY place that connects the KLUI
// core pages to existing business logic; page files stay
// presentation-only and expose injection points:
//   kluiplayback.setSharedCallback / setSharedState /
//     setSharedCover
//   kluilyrics.setSharedCallback / setSharedState
//   kluisearch.setHostCallback + setSharedState
// Nothing here reimplements search/playback/lyrics:
//   - Playback state/queue/mode: existing controller ki1
//     (state flow ki1.d -> PlayerState ni1: a=queue,
//     b=index, c=current Song, h=repeatMode qn1
//     OFF/ONE/ALL, i=shuffle). Next=ki1.b(false) (manual,
//     same as MediaSession onSkipToNext), prev=ki1.e(),
//     play-from-list=ki1.c(index,list) (login gate,
//     resolve, unplayable/preview judgement all inside),
//     repeat cycle replicates the COUI handler (mw):
//     OFF->ALL->ONE->OFF via ni1.a copy + w12.g CAS.
//   - Search: klauth.gate() (login + feature gate, same
//     as COUI search) then KuwoApi.search (the COUI
//     search source), driven blocking with the same
//     Continuation-proxy pattern klresolve uses for
//     KuwoApi.resolveUrl. Selecting a row plays through
//     ki1.c, i.e. the existing playback path.
//   - Lyrics: com.klmusic.app.data.kllyrics.load(Song)
//     (cache, gateLyrics, multi-source voting inside),
//     rows mapped to {startMs,text,endMs}.
//   - Cover: klcover.load(url,px) (disk cache + gate
//     inside), cleared on song change so no stale cover.
// State is re-read from the real PlayerState on a poll
// while the shell is alive; labels never follow click
// intent. COUI files are not touched by this class.
import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class kluiwire {
    private kluiwire() {}

    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());
    private static WeakReference<Activity> shellRef = null;
    private static boolean polling = false;
    private static String lastSig = null;
    private static String lastSongKey = null;
    private static final AtomicInteger lyricGen =
            new AtomicInteger(0);
    private static final AtomicInteger coverGen =
            new AtomicInteger(0);

    private static final Runnable POLL = new Runnable() {
        public void run() {
            if (!polling) return;
            try { syncState(false); } catch (Throwable ignored) {}
            if (polling) MAIN.postDelayed(this, 800);
        }
    };

    /** Called by kluishell.onCreate. */
    public static synchronized void attach(Activity shell) {
        shellRef = new WeakReference<Activity>(shell);
        kluiplayback.setSharedCallback(
                new kluiplayback.Callback() {
            public void onNext() { callKi1("b", false); }
            public void onPrev() { callKi1("e", null); }
            public void onCycleMode() { cycleMode(); }
        });
        kluilyrics.setSharedCallback(
                new kluilyrics.Callback() {
            public void onRetry() { reloadLyrics(); }
        });
        registerSearchHost();
        lastSig = null;
        syncState(true);
        if (!polling) {
            polling = true;
            MAIN.postDelayed(POLL, 800);
        }
    }

    /** Called by kluishell.onDestroy. */
    public static synchronized void detach(Activity shell) {
        Activity cur = shellRef == null ? null : shellRef.get();
        if (cur == shell) {
            polling = false;
            MAIN.removeCallbacks(POLL);
            shellRef = null;
        }
    }

    // ---------- reflection helpers ----------
    private static Object field(Object o, String n) {
        try {
            Field f = o.getClass().getField(n);
            return f.get(o);
        } catch (Throwable t) { return null; }
    }

    private static Object staticField(String cls, String n) {
        try {
            return Class.forName(cls).getField(n).get(null);
        } catch (Throwable t) { return null; }
    }

    private static String str(Object o, String m) {
        try {
            Object v = o.getClass().getMethod(m).invoke(o);
            return v == null ? "" : v.toString();
        } catch (Throwable t) { return ""; }
    }

    private static void callKi1(String name, Boolean arg) {
        try {
            Class<?> ki1 = Class.forName("ki1");
            if (arg == null) {
                ki1.getMethod(name).invoke(null);
            } else {
                ki1.getMethod(name, boolean.class)
                        .invoke(null, arg);
            }
        } catch (Throwable ignored) {}
        // Reflect the real post-action state promptly;
        // the poll keeps it honest afterwards.
        MAIN.postDelayed(new Runnable() {
            public void run() { syncState(false); }
        }, 150);
    }

    /** Current PlayerState (ni1) or null. */
    private static Object playerState() {
        try {
            Object flow = staticField("ki1", "d");
            if (flow == null) return null;
            return flow.getClass().getMethod("getValue")
                    .invoke(flow);
        } catch (Throwable t) { return null; }
    }

    // ---------- playback + lyrics + cover sync ----------
    private static void syncState(boolean force) {
        Object st = playerState();
        if (st == null) {
            // Controller not up yet: honest wired-empty,
            // never fake song data.
            kluiplayback.setSharedState("", "", "顺序播放",
                    null, false, false, false, true);
            return;
        }
        List<?> queue = (List<?>) field(st, "a");
        int index = ((Number) field(st, "b")).intValue();
        Object song = field(st, "c");
        Object repeat = field(st, "h");
        boolean shuffle = Boolean.TRUE.equals(field(st, "i"));
        int qsize = queue == null ? 0 : queue.size();
        int repOrd = repeat instanceof Enum
                ? ((Enum<?>) repeat).ordinal() : 0;
        String title = song == null ? "" : str(song, "getTitle");
        String artist = song == null ? "" : str(song, "getArtist");
        String rid = song == null ? "" : str(song, "getRid");
        String sig = rid + "|" + title + "|" + index + "|"
                + qsize + "|" + repOrd + "|" + shuffle;
        if (!force && sig.equals(lastSig)) return;
        lastSig = sig;

        String mode = repOrd == 1 ? "单曲循环"
                : repOrd == 2 ? "列表循环" : "顺序播放";
        if (shuffle) mode = mode + "·随机";
        boolean hasPrev = qsize > 1
                && (index > 0 || repOrd == 2);
        boolean hasNext = qsize > 1 && (index < qsize - 1
                || repOrd != 0 || shuffle);
        String queueLabel = qsize > 0
                ? (index + 1) + " / " + qsize : null;
        kluiplayback.setSharedState(title, artist, mode,
                queueLabel, song != null, hasPrev, hasNext,
                true);

        String songKey = song == null ? ""
                : rid + "|" + title + "|" + artist;
        if (!songKey.equals(lastSongKey)) {
            lastSongKey = songKey;
            onSongChanged(song);
        }
    }

    private static void onSongChanged(final Object song) {
        // Cover: clear first, never show the previous song.
        kluiplayback.setSharedCover(null);
        final int cg = coverGen.incrementAndGet();
        if (song != null) {
            final String url = str(song, "getCoverUrl");
            if (url.length() > 0) {
                new Thread(new Runnable() {
                    public void run() {
                        Bitmap b = null;
                        try { b = klcover.load(url, 440); }
                        catch (Throwable ignored) {}
                        if (b != null
                                && cg == coverGen.get()) {
                            kluiplayback.setSharedCover(b);
                        }
                    }
                }, "klui-cover").start();
            }
        }
        loadLyrics(song);
    }

    private static void reloadLyrics() {
        Object st = playerState();
        Object song = st == null ? null : field(st, "c");
        loadLyrics(song);
    }

    private static void loadLyrics(final Object song) {
        final int gen = lyricGen.incrementAndGet();
        if (song == null) {
            kluilyrics.setSharedState(
                    kluilyrics.STATE_NO_LYRICS, null,
                    "队列为空，先在搜索页选一首歌");
            return;
        }
        kluilyrics.setSharedState(kluilyrics.STATE_LOADING,
                null, null);
        new Thread(new Runnable() {
            public void run() {
                List<String[]> rows = null;
                String err = null;
                try {
                    Class<?> c = Class.forName(
                            "com.klmusic.app.data.kllyrics");
                    Object r = c.getMethod("load", Object.class)
                            .invoke(null, song);
                    if (r instanceof List) {
                        List<?> lines = (List<?>) r;
                        rows = new ArrayList<String[]>();
                        for (int i = 0; i < lines.size(); i++) {
                            Object ln = lines.get(i);
                            long t = ((Number) ln.getClass()
                                    .getMethod("getTimeMs")
                                    .invoke(ln)).longValue();
                            String text = str(ln, "getText");
                            long end = 0;
                            if (i + 1 < lines.size()) {
                                Object nx = lines.get(i + 1);
                                end = ((Number) nx.getClass()
                                        .getMethod("getTimeMs")
                                        .invoke(nx)).longValue();
                            }
                            rows.add(new String[]{
                                    String.valueOf(t), text,
                                    String.valueOf(end)});
                        }
                    }
                } catch (Throwable t) {
                    err = "歌词加载异常，请稍后重试";
                }
                if (gen != lyricGen.get()) return;
                if (err != null) {
                    kluilyrics.setSharedState(
                            kluilyrics.STATE_ERROR, null, err);
                } else if (rows == null || rows.isEmpty()) {
                    // kllyrics.load returns empty for both
                    // no-lyrics and gate refusal (the gate
                    // itself toasts); say both honestly.
                    kluilyrics.setSharedState(
                            kluilyrics.STATE_NO_LYRICS, null,
                            "这首歌暂无可用歌词（未登录时歌词会被拒绝）");
                } else {
                    kluilyrics.setSharedState(
                            kluilyrics.STATE_READY, rows, null);
                }
            }
        }, "klui-lyrics").start();
    }

    /** Repeat cycle, same order/CAS as the COUI handler
     *  (mw): OFF->ALL->ONE->OFF. Shuffle stays its own
     *  COUI toggle; the mode label shows it when on. */
    private static void cycleMode() {
        try {
            Object flow = staticField("ki1", "c");
            if (flow == null) return;
            Method getValue = flow.getClass()
                    .getMethod("getValue");
            Method cas = flow.getClass().getMethod("g",
                    Object.class, Object.class);
            Class<?> ni1 = Class.forName("ni1");
            Class<?> songCls = Class.forName(
                    "com.klmusic.app.data.Song");
            Class<?> qn1 = Class.forName("qn1");
            Method copy = ni1.getMethod("a", ni1, List.class,
                    int.class, songCls, boolean.class,
                    boolean.class, long.class, long.class,
                    qn1, boolean.class, String.class,
                    int.class, String.class, boolean.class,
                    int.class);
            String label = null;
            for (int attempt = 0; attempt < 10; attempt++) {
                Object st = getValue.invoke(flow);
                Object repeat = field(st, "h");
                int ord = repeat instanceof Enum
                        ? ((Enum<?>) repeat).ordinal() : 0;
                // qn1: e=OFF, f=ONE, g=ALL
                String nextField = ord == 0 ? "g"
                        : ord == 2 ? "f" : "e";
                Object next = qn1.getField(nextField).get(null);
                label = ord == 0 ? "列表循环"
                        : ord == 2 ? "单曲循环" : "顺序播放";
                Object updated = copy.invoke(null, st, null, 0,
                        null, false, false, 0L, 0L, next,
                        false, null, 0, null, false, 0x1f7f);
                if (Boolean.TRUE.equals(
                        cas.invoke(flow, st, updated))) {
                    break;
                }
                label = null;
            }
            Activity act = shellRef == null ? null
                    : shellRef.get();
            if (act != null && label != null) {
                Toast.makeText(act, label,
                        Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {}
        syncState(false);
    }

    // ---------- search ----------
    // Search host state: songs behind the last rows sent
    // to the page (onSelect index refers to these).
    private static final List<Object> searchSongs =
            new ArrayList<Object>();
    private static final AtomicInteger searchGen =
            new AtomicInteger(0);

    private static void goPlayback() {
        Activity act = shellRef == null ? null : shellRef.get();
        if (act instanceof kluishell) {
            ((kluishell) act).showRoute(
                    kluistyle.ROUTE_PLAYBACK);
        }
    }

    /** Register the real search host (kluisearch
     *  setHostCallback, page worker #85 injection point).
     *  createView delegates query/select/cancel here. */
    private static void registerSearchHost() {
        kluisearch.setHostCallback(new kluisearch.Callback() {
            public void onQuery(final String q) {
                final int g = searchGen.incrementAndGet();
                new Thread(new Runnable() {
                    public void run() { search(g, q); }
                }, "klui-search").start();
            }
            public void onSelect(int index) {
                List<Object> snapshot;
                synchronized (searchSongs) {
                    snapshot = new ArrayList<Object>(
                            searchSongs);
                }
                if (index < 0 || index >= snapshot.size())
                    return;
                try {
                    // Existing playback path: login gate,
                    // resolve, unplayable judgement inside.
                    Class.forName("ki1").getMethod("c",
                            int.class, List.class)
                            .invoke(null, index, snapshot);
                } catch (Throwable ignored) {}
                goPlayback();
                MAIN.postDelayed(new Runnable() {
                    public void run() { syncState(false); }
                }, 200);
            }
            public void onCancel() {
                searchGen.incrementAndGet();
                goPlayback();
            }
        });
    }

    private static void search(final int g,
            final String q) {
        final List<Object> songs = searchSongs;
        final AtomicInteger gen = searchGen;
        // Login/feature gate, same as COUI search. It can
        // block up to ~8s refreshing, hence this thread;
        // it toasts the reason itself on refusal.
        boolean ok = false;
        try { ok = klauth.gate(); } catch (Throwable ignored) {}
        if (g != gen.get()) return;
        if (!ok) {
            postSearch(gen, g, kluisearch.STATE_ERROR,
                    null, "搜索已被拒绝：请先登录或检查网络后重试");
            return;
        }
        Object result;
        try {
            result = kuwoSearch(q, 100);
        } catch (Throwable t) {
            postSearch(gen, g, kluisearch.STATE_ERROR,
                    null, "搜索失败：网络或音源暂时不可用");
            return;
        }
        if (g != gen.get()) return;
        if (result == null) {
            postSearch(gen, g, kluisearch.STATE_ERROR,
                    null, "搜索失败：网络或音源暂时不可用");
            return;
        }
        List<?> found = null;
        int total = 0;
        try {
            Object s = result.getClass().getMethod("getSongs")
                    .invoke(result);
            if (s instanceof List) found = (List<?>) s;
            total = ((Number) result.getClass()
                    .getMethod("getTotal").invoke(result))
                    .intValue();
        } catch (Throwable ignored) {}
        if (found == null || found.isEmpty()) {
            synchronized (songs) { songs.clear(); }
            postSearch(gen, g, kluisearch.STATE_EMPTY,
                    null, null);
            return;
        }
        String curRid = "";
        Object st = playerState();
        if (st != null) {
            Object cur = field(st, "c");
            if (cur != null) curRid = str(cur, "getRid");
        }
        List<String[]> rows = new ArrayList<String[]>();
        synchronized (songs) {
            songs.clear();
            for (Object song : found) {
                songs.add(song);
                String sub = str(song, "getArtist");
                String album = str(song, "getAlbum");
                if (album.length() > 0) {
                    sub = sub.length() > 0
                            ? sub + " · " + album : album;
                }
                int dur = 0;
                try {
                    dur = ((Number) song.getClass()
                            .getMethod("getDurationSec")
                            .invoke(song)).intValue();
                } catch (Throwable ignored) {}
                String durText = dur > 0
                        ? (dur / 60) + ":"
                                + String.format("%02d", dur % 60)
                        : "";
                String mark = curRid.length() > 0
                        && curRid.equals(str(song, "getRid"))
                        ? "playing" : "";
                rows.add(new String[]{str(song, "getTitle"),
                        sub, durText, mark});
            }
        }
        String msg = total > rows.size()
                ? "共" + total + "首，显示前" + rows.size() + "首"
                : null;
        postSearch(gen, g, kluisearch.STATE_RESULTS,
                rows, msg);
    }

    private static void postSearch(
            final AtomicInteger gen, final int g,
            final int state, final List<String[]> rows,
            final String msg) {
        if (g != gen.get()) return;
        // setSharedState hops to the main thread itself.
        try { kluisearch.setSharedState(state, rows, msg); }
        catch (Throwable ignored) {}
    }

    /** Drive KuwoApi.search (suspend) to completion,
     *  blocking; same Continuation-proxy pattern as
     *  klresolve.kuwoUrl. Returns SongPage or null. */
    private static Object kuwoSearch(String q, int rn)
            throws Exception {
        Object api = Class.forName(
                "com.klmusic.app.data.KuwoApi")
                .getField("INSTANCE").get(null);
        final Class<?> xs = Class.forName("xs");
        final CountDownLatch latch = new CountDownLatch(1);
        final Object[] box = new Object[1];
        final AtomicBoolean resumed = new AtomicBoolean(false);
        Object ctx = null;
        try {
            ctx = Class.forName("pz").getField("g").get(null);
        } catch (Throwable ignored) {}
        final Object fctx = ctx;
        Object cont = Proxy.newProxyInstance(
                kluiwire.class.getClassLoader(),
                new Class<?>[]{xs}, new InvocationHandler() {
            public Object invoke(Object proxy, Method m,
                    Object[] args) {
                if (m.getName().equals("getContext"))
                    return fctx;
                if (m.getName().equals("resumeWith")) {
                    if (resumed.compareAndSet(false, true)) {
                        box[0] = args[0];
                    }
                    latch.countDown();
                    return null;
                }
                if (m.getName().equals("toString"))
                    return "kluiwire-cont";
                if (m.getName().equals("hashCode"))
                    return System.identityHashCode(proxy);
                if (m.getName().equals("equals"))
                    return proxy == args[0];
                return null;
            }
        });
        Method m = api.getClass().getMethod("search",
                String.class, int.class, int.class, xs);
        Object r = m.invoke(api, q, rn, 0, cont);
        boolean suspended = false;
        try {
            Object marker = Class.forName("ju")
                    .getField("e").get(null);
            suspended = (r == marker);
        } catch (Throwable ignored) {}
        if (suspended) {
            if (!latch.await(30, TimeUnit.SECONDS)) return null;
            r = box[0];
        }
        // lo1 = Result failure wrapper.
        if (r != null && r.getClass().getName().equals("lo1"))
            return null;
        return r;
    }
}
