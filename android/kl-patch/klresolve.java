package com.klmusic.app.data;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

/** Synchronous playback resolver fallback (2.9.24).
 *  Device playlog: resolve() logs "resolve start" but never reaches
 *  "resolve withContext-call", i.e. it throws between the entry log and
 *  withContext -- the only steps are Dispatchers access and
 *  new PlaybackResolver$resolve$2(...) (class load/verify of the
 *  coroutine lambda). Caller catchall swallows it and retries, so no
 * song ever plays. This fallback mirrors invokeSuspend logic
 * synchronously via reflection; Kuwo suspend resolveUrl is driven
 * with a blocking Continuation proxy.
 *
 * Soft-fix A (zombie threads): sync() used to join(90s) and then
 * abandon the worker, which kept resolving (and could still
 * rememberQ into the cache) while the caller retried and spawned
 * another -- unbounded pile-up of network threads, stale results
 * overwriting newer ones. Now: one active worker at a time; a call
 * for the same song+quality joins the in-flight worker
 * (single-flight), a call for a different song supersedes it
 * (generation bump + interrupt), checkpoints between sources abort
 * a superseded worker, and a join timeout invalidates+interrupts
 * the worker instead of abandoning it. Kuwo's latch wait is
 * likewise generation-aware and late resumes are ignored. */
public final class klresolve {
    private klresolve() {}

    private static final java.util.concurrent.atomic.AtomicInteger GEN =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static final Object ACTIVE_LOCK = new Object();
    private static Thread activeThread = null;
    private static String activeKey = null;
    private static Object[] activeOut = null;

    private static boolean stale(int gen) { return gen != GEN.get(); }

    // Cold-start: PlaybackResolver cache TTL is only 300s, so a
    // repeat play after 5min redoes the whole resolve+probe
    // chain. Own 15min cache of verified-full sources (key
    // includes rid/title/artist/dur/album/quality, so a variant
    // entry never joins an original's entry). force bypasses.
    private static final Map<String,Object[]> RESOLVED_CACHE =
            new ConcurrentHashMap<String,Object[]>();
    // Hedge prefetch: netease/kugou search+album results fetched
    // while Kuwo is still resolving (>1s), consumed below so a
    // Kuwo miss does not then pay those searches serially.
    private static final Map<String,Object[]> PREFETCH =
            new ConcurrentHashMap<String,Object[]>();

    private static void prefetchCross(final String q) {
        if (PREFETCH.containsKey(q)) return;
        final Object[] box = new Object[]{null, null, null, null,
                Long.valueOf(System.currentTimeMillis())};
        PREFETCH.put(q, box);
        if (PREFETCH.size() > 16) PREFETCH.clear();
        PREFETCH.put(q, box);
        String[] apis = {"com.klmusic.app.data.NeteaseApi",
                "com.klmusic.app.data.KugouApi"};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        Object api = inst(apis[idx]);
                        box[idx * 2] = scall(api.getClass(),
                            "search$default",
                            new Class<?>[]{api.getClass(), String.class,
                                int.class, int.class, Object.class},
                            api, q, 0, 2, null);
                    } catch (Throwable ignored) {}
                    try { box[idx * 2 + 1] =
                            albumMapCached(idx == 0, q); }
                    catch (Throwable ignored) {}
                }
            }, "klresolve-prefetch");
            t.setDaemon(true); t.start();
        }
        log("klresolve hedge-prefetch start");
    }

    /** Prefetched [list, albums] for source 0=netease 1=kugou,
     *  waiting briefly for the hedge thread; null if absent. */
    private static Object[] prefetchTake(String q, int idx) {
        Object[] box = PREFETCH.get(q);
        if (box == null) return null;
        if (System.currentTimeMillis() - (Long) box[4] > 120000L) {
            PREFETCH.remove(q); return null;
        }
        long deadline = System.currentTimeMillis() + 6000;
        while ((box[idx * 2] == null || box[idx * 2 + 1] == null)
                && System.currentTimeMillis() < deadline) {
            try { Thread.sleep(50); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt(); break;
            }
        }
        if (box[idx * 2] == null) return null;
        log("klresolve hedge-prefetch hit src=" + idx);
        return new Object[]{box[idx * 2], box[idx * 2 + 1]};
    }
    /** 3.0.104 per-source quality ordinal (klaudio prefs). */
    static int effQ(String src, int globalOrd) {
        try {
            Class<?> ka = Class.forName("klaudio");
            Object c = ka.getMethod("context").invoke(null);
            if (c != null) return (Integer) ka.getMethod("effQuality",
                    android.content.Context.class, String.class, int.class)
                    .invoke(null, c, src, globalOrd);
        } catch (Throwable ignored) {}
        return globalOrd;
    }
    static int globalQ() {
        try {
            Class<?> ka = Class.forName("klaudio");
            Object c = ka.getMethod("context").invoke(null);
            if (c != null) return (Integer) ka.getMethod("globalQuality",
                    android.content.Context.class).invoke(null, c);
        } catch (Throwable ignored) {}
        return 1;
    }
    static Object qualityEnum(Object quality, int ord) {
        try {
            Object[] vals = (Object[]) quality.getClass()
                    .getMethod("values").invoke(null);
            if (ord >= 0 && ord < vals.length) return vals[ord];
        } catch (Throwable ignored) {}
        return quality;
    }

    private static String songKey(Object song, Object quality, boolean force) {
        try {
            // Include rid/duration/album: an original and a DJ
            // entry can share plain title+artist; joining the
            // other version's in-flight resolve would play it.
            return call(song, "getRid", new Class<?>[0]) + "|"
                    + call(song, "getTitle", new Class<?>[0]) + "|"
                    + call(song, "getArtist", new Class<?>[0]) + "|"
                    + call(song, "getDurationSec", new Class<?>[0]) + "|"
                    + call(song, "getAlbum", new Class<?>[0]) + "|"
                    + ((Enum<?>) quality).ordinal() + "|" + force;
        } catch (Throwable t) {
            return System.identityHashCode(song) + "|" + force;
        }
    }

    private static Object call(Object o, String m, Class<?>[] t, Object... a) throws Exception {
        Method mm = o.getClass().getMethod(m, t);
        mm.setAccessible(true);
        return mm.invoke(o, a);
    }
    private static Object scall(Class<?> c, String m, Class<?>[] t, Object... a) throws Exception {
        Method mm = c.getMethod(m, t);
        mm.setAccessible(true);
        return mm.invoke(null, a);
    }
    private static Object inst(String cls) throws Exception {
        Class<?> c = Class.forName(cls);
        Field f = c.getField("INSTANCE");
        return f.get(null);
    }
    private static void log(String s) {
        try { scall(Class.forName("com.klmusic.app.data.klplaylog"), "log",
                new Class<?>[]{String.class}, s); } catch (Throwable ignored) {}
    }
    private static boolean isPreview(Object src) throws Exception {
        return (Boolean) call(src, "isPreview", new Class<?>[0]);
    }
    private static long totalBytes(Object src) throws Exception {
        return (Long) call(src, "getTotalBytes", new Class<?>[0]);
    }
    private static Object probe(Object resolver, String url, int dur, String name) {
        try {
            return scall(resolver.getClass(), "access$probe",
                new Class<?>[]{resolver.getClass(), String.class, int.class, String.class},
                resolver, url, dur, name);
        } catch (Throwable t) { log("klresolve probe-exc " + t); return null; }
    }
    private static Object rememberQ(Object resolver, Object song, Object quality, Object src) {
        try {
            return scall(resolver.getClass(), "access$rememberQ",
                new Class<?>[]{resolver.getClass(), song.getClass(), quality.getClass(), src.getClass()},
                resolver, song, quality, src);
        } catch (Throwable t) { return src; }
    }
    // 3.0.3 item 30: ONE normalisation/judgement implementation
    // (kllyrics, same package) for playback and lyrics. The
    // copies here drifted: bracket unification, duet token
    // split, film-suffix "ost" word boundary and core-title
    // stripping are now literally the same code both sides.
    private static String norm(String s) {
        return kllyrics.normTitle(s);
    }
    private static java.util.List<String> artistTokens(String s) {
        return kllyrics.artistTokens(s);
    }
    private static boolean artistExact(String a, String b) {
        return kllyrics.artistExact(a, b);
    }
    private static boolean forbiddenVariant(String s) {
        return kllyrics.forbiddenVariant(s);
    }
    private static String coreTitleRaw(String s) {
        return kllyrics.coreTitleRaw(s);
    }
    private static boolean titleAligned(String a, String b) {
        return kllyrics.titleAligned(a, b);
    }
    /** Strong variant markers for ALBUM names. Album gate must
     *  be narrower than title gate: compilations like
     *  "全年伤感歌曲大盘点" / "车载金唱盘" often contain the
     *  original recording, while "中文慢摇舞曲" / "SOT电Remix
     *  专辑" are DJ recordings. Only explicit DJ/remix/live/
     *  cover-style album markers reject. */
    public static boolean albumVariant(String album) {
        if (album == null) return false;
        String n = norm(album);
        return n.contains("dj") || n.contains("remix")
            || n.contains("\u6162\u6447") || n.contains("\u7535\u97f3")
            || n.contains("\u591c\u5e97") || n.contains("\u821e\u66f2")
            || n.contains("\u4e32\u70e7") || n.contains("\u53d8\u901f")
            || n.contains("live") || n.contains("\u6f14\u5531\u4f1a")
            || n.contains("\u7ffb\u5531") || n.contains("\u4f34\u594f")
            || n.contains("karaoke") || n.contains("instrumental")
            || n.contains("\u7eaf\u97f3\u4e50")
            || n.contains("\u94a2\u7434\u7248")
            || n.contains("\u5973\u58f0\u7248")
            || n.contains("\u7537\u58f0\u7248")
            || n.contains("\u4f24\u611f\u7248")
            || n.contains("\u6c1b\u56f4\u7248")
            || n.contains("\u6296\u97f3\u7248")
            || n.contains("\u52a0\u901f\u7248")
            || n.contains("\u51cf\u901f\u7248")
            || n.contains("\u7834\u788e\u7248")
            || n.contains("\u5fc3\u788e\u7248")
            || n.contains("nightcore") || n.contains("reverb")
            || n.contains("sped") || n.contains("slowed");
    }
    /** Variant marker in a title/artist/keyword text: the shared
     *  kllyrics list (which already covers 钢琴/纯音乐/清唱/
     *  抖音/氛围/变速/电音/夜店/慢摇) plus the strong markers
     *  it lacks (舞曲, 车载版). Bare 车载 is NOT a marker:
     *  compilations like 车载金唱盘 contain original recordings,
     *  so blocking it mis-kills originals (same narrow-table
     *  principle as albumVariant). One shared list for playback,
     *  lyrics and fallback sources -- no per-source drift. */
    public static boolean variantText(String s) {
        if (forbiddenVariant(s)) return true;
        if (s == null) return false;
        String n = norm(s);
        return n.contains("\u821e\u66f2")
            || n.contains("\u8f66\u8f7d\u7248");
    }
    private static boolean requestedVariant(String title, String artist) {
        return variantText(title) || variantText(artist);
    }
    /** Search keyword explicitly asks for a variant version. */
    public static boolean requestedVariantText(String s) {
        return variantText(s);
    }
    /** Clicked entry looks plain (title/artist carry no variant
     *  marker) but its album is a DJ/remix/live album: playing it
     *  by rid would play the variant while labelled original.
     *  PlaybackResolver diverts such entries to sync(), which
     *  skips the rid-direct sources and searches cross-source
     *  for the original (or reports unable-to-play). An entry
     *  whose title/artist openly carries the marker is an
     *  actively chosen variant and is never diverted. */
    public static boolean entryVariantPlain(Object song) {
        try {
            String title = (String) call(song, "getTitle", new Class<?>[0]);
            String artist = (String) call(song, "getArtist", new Class<?>[0]);
            String album = (String) call(song, "getAlbum", new Class<?>[0]);
            boolean v = !requestedVariant(title, artist) && albumVariant(album);
            if (v) log("klresolve entry-variant-album " + title + "/" + album);
            return v;
        } catch (Throwable t) { return false; }
    }
    private static double score(String title, String artist, String mt, String ma) {
        // Variant recordings (DJ/live/cover etc.) never substitute
        // for a requested original. The marker may hide in the
        // candidate artist (e.g. "原歌手/DJ某") while its title
        // stays plain, so check both fields -- title-only let
        // DJ candidates pass with a full score. When the user
        // actively chose a variant (marker in requested title/
        // artist), variant candidates stay eligible.
        if (!requestedVariant(title, artist)
                && (variantText(mt) || variantText(ma))) return -1;
        double s = 0;
        if (titleAligned(title, mt)) s += 3;
        if (artistExact(artist, ma)) s += 1;
        return s;
    }
    // Soft-fix B: candidate duration gate paired with lyrics
    // (|diff| <= 5s when both known). Same title+artist but a very
    // different duration is a different edit/version; probe() only
    // checks the audio is not a preview of the expected length.
    /** Candidate duration diff for tie-breaking; 9999 unknown. */
    private static int candDiff(int songDur, Object m, String getter, boolean millis) {
        if (songDur <= 0) return 9999;
        try {
            long v = ((Number) call(m, getter, new Class<?>[0])).longValue();
            long cand = millis ? v / 1000 : v;
            if (cand <= 0) return 9999;
            return (int) Math.abs(songDur - cand);
        } catch (Throwable t) { return 9999; }
    }
    // 3.0.99 plan A duration gate with fallback tiers: known diff
    // >5s is a different recording (reject); diff <=2s is tier 0
    // (same recording), 3-5s tier 1 (metadata drift fallback),
    // unknown duration tier 2 (last resort, never beats a known
    // match). Unlike 3.0.94, unknown/3-5s are not one-vote vetoes,
    // so a song with imperfect metadata still plays.
    private static int durationTier(int songDur, Object m, String getter, boolean millis) {
        if (songDur <= 0) return 2;
        try {
            long v = ((Number) call(m, getter, new Class<?>[0])).longValue();
            long cand = millis ? v / 1000 : v;
            if (cand <= 0) return 2;
            long diff = Math.abs(songDur - cand);
            if (diff <= 2) return 0;
            if (diff <= 5) return 1;
            log("klresolve reject-duration song=" + songDur + " cand=" + cand);
            return -1;
        } catch (Throwable ignored) { return 2; }
    }
    private static boolean durationOk(int songDur, Object m, String getter, boolean millis) {
        return durationTier(songDur, m, getter, millis) >= 0;
    }

    // Generic recording-version distinction (restored from
    // 3.0.91/94, plan A softening): same title+artist often has
    // old/new recordings on different albums. Album/cover identity
    // only adjusts score -- mismatch is a penalty, never a veto --
    // so cross-source album naming differences cannot silence a
    // song whose duration and title/artist match.
    private static String normAlbum(String s) {
        return s == null ? "" : s.replaceAll("[\\s()\\[\\]（）·\\-_,.!！，。、'\"~～:：;；/\\\\|]", "").toLowerCase();
    }
    private static boolean albumExact(String a, String b) {
        String x = normAlbum(a), y = normAlbum(b);
        return x.length() > 0 && x.equals(y);
    }
    private static double coverScore(String a, String b) {
        if (a == null || b == null || a.length() == 0 || b.length() == 0) return 0;
        String x = a.substring(a.lastIndexOf('/') + 1).split("[?#]")[0];
        String y = b.substring(b.lastIndexOf('/') + 1).split("[?#]")[0];
        return x.length() > 4 && x.equals(y) ? 3 : 0;
    }
    private static String httpGet(String url) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                new java.net.URL(url).openConnection();
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            c.setRequestProperty("Referer", "https://music.163.com/");
            java.io.InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close(); c.disconnect();
            return bos.toString("UTF-8");
        } catch (Throwable t) { return null; }
    }
    // Album-map cache for variantCandidate (primary coroutine
    // path): one extra search per song+source, reused across
    // candidates and repeat plays. An empty map means the lookup
    // failed (network/parse) and is NEVER cached: caching it
    // poisoned the album gate for the whole process lifetime
    // (every later candidate looked "album unknown" and passed).
    // Non-empty maps expire after 10 minutes so a candidate that
    // was outside one search ordering gets re-checked later.
    private static final Map<String,Map<String,String>> ALBUM_CACHE =
            new java.util.concurrent.ConcurrentHashMap<String,Map<String,String>>();
    private static final Map<String,Long> ALBUM_CACHE_EXP =
            new java.util.concurrent.ConcurrentHashMap<String,Long>();
    private static Map<String,String> albumMapCached(boolean netease, String q) {
        String k = (netease ? "ne|" : "kg|") + q;
        long now = System.currentTimeMillis();
        Map<String,String> m = ALBUM_CACHE.get(k);
        Long exp = ALBUM_CACHE_EXP.get(k);
        if (m != null && exp != null && exp.longValue() > now) return m;
        if (ALBUM_CACHE.size() > 64) { ALBUM_CACHE.clear(); ALBUM_CACHE_EXP.clear(); }
        m = albumMap(netease, q);
        if (m != null && !m.isEmpty()) {
            ALBUM_CACHE.put(k, m);
            ALBUM_CACHE_EXP.put(k, Long.valueOf(now + 600000L));
        } else {
            ALBUM_CACHE.remove(k);
            ALBUM_CACHE_EXP.remove(k);
            log("klresolve albumMap-empty-not-cached " + k);
        }
        return m;
    }
    /** True when a cross-source candidate is a variant recording
     *  (DJ/live/cover/...) that must not substitute for the
     *  requested original. Marker may hide in candidate title,
     *  artist, or album (Match objects carry no album, so it is
     *  looked up by id/hash). Actively chosen variant (marker in
     *  requested title/artist) is never rejected here. Called
     *  from PlaybackResolver.rankedMatches (primary path) so
     *  both resolve paths share one gate. Never throws. */
    public static boolean variantCandidate(Object song, Object cand) {
        // Fail-closed once the request is a plain original and the
        // candidate title aligns: if the candidate album cannot be
        // verified (no id/hash, lookup failed, candidate outside
        // every search ordering tried), reject the candidate and
        // let resolution fall to the next candidate/source, ending
        // in unable-to-play if nothing verifies. Passing it (the
        // old fail-open) is exactly how a plain-labelled DJ
        // recording substituted for the original. Actively chosen
        // variants and title-irrelevant candidates are unaffected.
        boolean strict = false;
        try {
            String title = (String) call(song, "getTitle", new Class<?>[0]);
            String artist = (String) call(song, "getArtist", new Class<?>[0]);
            if (requestedVariant(title, artist)) return false;
            String mt = (String) call(cand, "getTitle", new Class<?>[0]);
            // Irrelevant candidates are scoring's problem; do
            // not spend an album lookup on them.
            if (!titleAligned(title, mt)
                    && !norm(title).equals(norm(mt))) return false;
            strict = true;
            String ma = (String) call(cand, "getArtist", new Class<?>[0]);
            if (variantText(mt) || variantText(ma)) {
                log("klresolve reject-variant cand=" + mt + "/" + ma);
                return true;
            }
            String id = null; boolean netease = true;
            try { id = (String) call(cand, "getId", new Class<?>[0]); }
            catch (Throwable ignored) {}
            if (id == null) {
                try {
                    id = ((String) call(cand, "getHash", new Class<?>[0])).toLowerCase();
                    netease = false;
                } catch (Throwable ignored) {}
            }
            if (id == null) {
                log("klresolve reject-variant-unverifiable no-id " + mt + "/" + ma);
                return true;
            }
            // The candidate list and this lookup can use slightly
            // different queries (core title vs raw title), so try
            // the orderings a candidate could have come from
            // before declaring it unverifiable.
            String[] queries = {
                (coreTitleRaw(title) + " " + artist).trim(),
                (title + " " + artist).trim(),
                ((mt == null ? "" : mt) + " " + (ma == null ? "" : ma)).trim()
            };
            String meta = null;
            java.util.Set<String> tried = new java.util.HashSet<String>();
            for (String q : queries) {
                if (q.length() == 0 || !tried.add(q)) continue;
                meta = albumMapCached(netease, q).get(id);
                if (meta != null) break;
            }
            if (meta == null) {
                log("klresolve reject-variant-unverifiable id=" + id + " " + mt + "/" + ma);
                return true;
            }
            String album = meta.split("\n", -1)[0];
            if (albumVariant(album)) {
                log("klresolve reject-variant-album " + album);
                return true;
            }
            return false;
        } catch (Throwable t) {
            if (strict) log("klresolve reject-variant-unverifiable exc=" + t);
            return strict;
        }
    }
    /** id/hash -> "album\n0\ncover" for netease/kugou candidates. */
    private static Map<String,String> albumMap(boolean netease, String q) {
        Map<String,String> map = new HashMap<String,String>();
        try {
            String enc = java.net.URLEncoder.encode(q, "UTF-8");
            if (netease) {
                String body = httpGet("http://music.163.com/api/search/get?s=" + enc
                    + "&type=1&offset=0&total=true&limit=100");
                if (body == null) return map;
                org.json.JSONObject result = new org.json.JSONObject(body).optJSONObject("result");
                org.json.JSONArray songs = result == null ? null : result.optJSONArray("songs");
                if (songs != null) for (int i = 0; i < songs.length(); i++) {
                    org.json.JSONObject it = songs.optJSONObject(i);
                    if (it == null) continue;
                    org.json.JSONObject al = it.optJSONObject("album");
                    map.put(String.valueOf(it.optLong("id")),
                        (al == null ? "" : al.optString("name")) + "\n0\n" + (al == null ? "" : al.optString("picUrl")));
                }
            } else {
                // Kugou caps pagesize at 30; two pages cover
                // candidates that one ordering pushed past 30.
                final String[] bodies = new String[3];
                Thread[] pth = new Thread[3];
                for (int page = 1; page <= 2; page++) {
                    final int pg = page;
                    pth[pg] = new Thread(new Runnable() {
                        public void run() {
                            bodies[pg] = httpGet("http://mobilecdn.kugou.com/api/v3/search/song?format=json&keyword="
                                + enc + "&page=" + pg + "&pagesize=30&showtype=1");
                        }
                    }); pth[pg].setDaemon(true); pth[pg].start();
                }
                for (int page = 1; page <= 2; page++) {
                    try { pth[page].join(9000); } catch (Throwable ignored) {}
                    String body = bodies[page];
                    if (body == null) continue;
                    org.json.JSONObject data = new org.json.JSONObject(body).optJSONObject("data");
                    org.json.JSONArray info = data == null ? null : data.optJSONArray("info");
                    if (info != null) for (int i = 0; i < info.length(); i++) {
                        org.json.JSONObject it = info.optJSONObject(i);
                        if (it == null) continue;
                        org.json.JSONObject tp = it.optJSONObject("trans_param");
                        map.put(it.optString("hash").toLowerCase(), it.optString("album_name") + "\n0\n" + (tp == null ? "" : tp.optString("union_cover")));
                    }
                }
            }
        } catch (Throwable t) { log("klresolve albumMap-exc " + t); }
        return map;
    }
    /** Effective cross-source score: album exact +2, cover exact
     *  +3, both albums known but different -1.5 (penalty only). */
    private static double albumAdjusted(double s, String songAlbum, String candAlbum,
                                        String songCover, String candCover) {
        boolean ae = albumExact(songAlbum, candAlbum);
        double v = s + (ae ? 2 : 0) + coverScore(songCover, candCover);
        if (!ae && songAlbum != null && songAlbum.length() > 0
                && candAlbum != null && candAlbum.length() > 0) v -= 1.5;
        return v;
    }

    /** Drive KuwoApi.resolveUrl (suspend) to completion, blocking. */
    private static String kuwoUrl(Object song, Object quality, final int gen) {
        try {
            final Object kuwo = inst("com.klmusic.app.data.KuwoApi");
            final Class<?> xs = Class.forName("xs");
            final CountDownLatch latch = new CountDownLatch(1);
            final Object[] box = new Object[1];
            final boolean[] done = new boolean[1];
            final java.util.concurrent.atomic.AtomicBoolean resumed =
                    new java.util.concurrent.atomic.AtomicBoolean(false);
            Object ctx = null;
            try {
                Class<?> pz = Class.forName("pz");
                ctx = pz.getField("g").get(null);
            } catch (Throwable ignored) {}
            final Object fctx = ctx;
            Object cont = Proxy.newProxyInstance(klresolve.class.getClassLoader(),
                new Class<?>[]{xs}, new InvocationHandler() {
                    public Object invoke(Object proxy, Method m, Object[] args) {
                        if (m.getName().equals("getContext")) return fctx;
                        if (m.getName().equals("resumeWith")) {
                            // Late resume after timeout/supersede: drop.
                            if (!stale(gen) && resumed.compareAndSet(false, true)) {
                                box[0] = args[0]; done[0] = true;
                            }
                            latch.countDown();
                            return null;
                        }
                        if (m.getName().equals("toString")) return "klresolve-cont";
                        if (m.getName().equals("hashCode")) return System.identityHashCode(proxy);
                        if (m.getName().equals("equals")) return proxy == args[0];
                        return null;
                    }
                });
            Method ru = kuwo.getClass().getMethod("resolveUrl", song.getClass(), quality.getClass(), xs);
            ru.setAccessible(true);
            Object r = ru.invoke(kuwo, song, quality, cont);
            // COROUTINE_SUSPENDED marker is ju.e
            boolean suspended = false;
            try {
                Object marker = Class.forName("ju").getField("e").get(null);
                suspended = (r == marker);
            } catch (Throwable ignored) {}
            if (suspended) {
                long deadline = System.currentTimeMillis() + 45000L;
                while (!latch.await(500, TimeUnit.MILLISECONDS)) {
                    if (stale(gen)) { log("klresolve kuwo superseded"); return null; }
                    if (System.currentTimeMillis() >= deadline) {
                        log("klresolve kuwo timeout"); return null;
                    }
                }
                if (!done[0]) return null;
                r = box[0];
            }
            if (r != null && r.getClass().getName().equals("lo1")) {
                log("klresolve kuwo failure");
                return null;
            }
            return (String) r;
        } catch (Throwable t) {
            log("klresolve kuwo-exc " + t);
            return null;
        }
    }

    public static Object sync(final Object song, final Object quality, final boolean force) {
        // Run on a worker thread so network never touches the caller thread;
        // caller (IO coroutine) blocks waiting, same net effect as suspend.
        final String key = songKey(song, quality, force);
        final String cacheKey = songKey(song, quality, false);
        if (!force) {
            Object[] hit = RESOLVED_CACHE.get(cacheKey);
            if (hit != null && (Long) hit[1]
                    > System.currentTimeMillis()) {
                log("klresolve own-cache-hit");
                return hit[0];
            }
        }
        final Object[] out;
        final Thread th;
        final int gen;
        synchronized (ACTIVE_LOCK) {
            if (activeThread != null && activeThread.isAlive()
                    && key.equals(activeKey)) {
                // Single-flight: same song already resolving, join it
                // instead of spawning a duplicate network worker.
                out = activeOut;
                th = activeThread;
                gen = GEN.get();
                log("klresolve sync join-inflight");
            } else {
                if (activeThread != null && activeThread.isAlive()) {
                    // Different song: supersede the old worker. The
                    // generation bump makes its checkpoints abort and
                    // its result unusable; interrupt wakes latch waits.
                    GEN.incrementAndGet();
                    activeThread.interrupt();
                    log("klresolve sync supersede-inflight");
                }
                gen = GEN.incrementAndGet();
                out = new Object[1];
                final Object[] fout = out;
                final int fgen = gen;
                th = new Thread(new Runnable() {
                    public void run() {
                        try {
                            Object r = syncInner(song, quality, force, fgen);
                            if (!stale(fgen)) fout[0] = r;
                        } catch (Throwable t) {
                            log("klresolve sync-exc " + t);
                        } finally {
                            synchronized (ACTIVE_LOCK) {
                                if (activeThread == Thread.currentThread()) {
                                    activeThread = null;
                                    activeKey = null;
                                    activeOut = null;
                                }
                            }
                        }
                    }
                }, "klresolve");
                th.setDaemon(true);
                activeThread = th;
                activeKey = key;
                activeOut = out;
                th.start();
            }
        }
        try { th.join(90000); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (th.isAlive()) {
            // Timed out: invalidate + interrupt instead of abandoning
            // a zombie that keeps resolving and writing the cache.
            synchronized (ACTIVE_LOCK) {
                if (activeThread == th) {
                    GEN.incrementAndGet();
                    activeThread = null;
                    activeKey = null;
                    activeOut = null;
                }
            }
            th.interrupt();
            log("klresolve sync timeout-worker-invalidated");
            return null;
        }
        if (stale(gen)) {
            log("klresolve sync superseded-result-dropped");
            return null;
        }
        log("klresolve sync done " + (out[0] != null));
        if (out[0] != null) {
            try {
                if (!isPreview(out[0])) {
                    if (RESOLVED_CACHE.size() > 128)
                        RESOLVED_CACHE.clear();
                    RESOLVED_CACHE.put(cacheKey, new Object[]{out[0],
                        Long.valueOf(System.currentTimeMillis()
                                + 900000L)});
                }
            } catch (Throwable ignored) {}
        }
        return out[0];
    }

    private static Object syncInner(Object song, Object quality, boolean force, int gen) throws Exception {
        long tStart = System.currentTimeMillis();
        log("klresolve start");
        final Object resolver = inst("com.klmusic.app.data.PlaybackResolver");
        String title = (String) call(song, "getTitle", new Class<?>[0]);
        String artist = (String) call(song, "getArtist", new Class<?>[0]);
        int dur = (Integer) call(song, "getDurationSec", new Class<?>[0]);
        String songAlbum = "";
        try { songAlbum = (String) call(song, "getAlbum", new Class<?>[0]); } catch (Throwable ignored) {}
        if (songAlbum == null) songAlbum = "";
        String songCover = "";
        try { songCover = (String) call(song, "getCoverUrl", new Class<?>[0]); } catch (Throwable ignored) {}
        if (songCover == null) songCover = "";
        final int ordinal = ((Enum<?>) quality).ordinal();
        // Plain-labelled entry on a variant album (e.g. Kuwo/Qishui
        // DJ entry saved in a playlist): its rid audio and any
        // source cached under that rid are the variant recording.
        // Skip cache + rid-direct sources; cross-source search by
        // plain title+artist below finds the original or nothing.
        boolean entryVar = !requestedVariant(title, artist) && albumVariant(songAlbum);
        if (entryVar) log("klresolve entry-variant-album sync " + title + "/" + songAlbum);
        if (!force && dur > 0 && !entryVar) {
            try {
                Map<?, ?> cache = (Map<?, ?>) scall(resolver.getClass(), "access$getCache$p", new Class<?>[0]);
                String key = (String) scall(resolver.getClass(), "cacheKey",
                    new Class<?>[]{song.getClass(), quality.getClass()}, song, quality);
                Object entry = cache.get(key);
                if (entry != null) {
                    long exp = (Long) call(entry, "getExpiresAt", new Class<?>[0]);
                    Object src = call(entry, "getSource", new Class<?>[0]);
                    if (exp > System.currentTimeMillis() && src != null && !isPreview(src)) {
                        log("klresolve cache-hit");
                        return src;
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (dur <= 0) {
            // Share links may omit duration; without it the fallback
            // duration gate is disabled and a different recording of
            // the same title/artist can win. Recover it (and album,
            // opportunistically) by exact rid. Plan A: only when
            // duration is missing, not merely album, to avoid an
            // extra search on every play.
            try {
                String rid = (String) call(song, "getRid", new Class<?>[0]);
                String q = java.net.URLEncoder.encode(
                    (coreTitleRaw(title) + " " + artist).trim(), "UTF-8");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL("https://search.kuwo.cn/r.s?client=kt&pn=0&rn=50&all="
                        + q + "&vipver=1&ft=music&encoding=utf8&rformat=json&mobi=1")
                        .openConnection();
                c.setConnectTimeout(8000); c.setReadTimeout(8000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0");
                java.io.InputStream in = c.getInputStream();
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                org.json.JSONArray list = new org.json.JSONObject(
                    bos.toString("UTF-8")).optJSONArray("abslist");
                if (list != null) for (int i = 0; i < list.length(); i++) {
                    org.json.JSONObject it = list.optJSONObject(i);
                    if (it == null) continue;
                    String mrid = it.optString("MUSICRID").replace("MUSIC_", "");
                    if (mrid.equals(rid)) {
                        String ds = it.optString("DURATION").trim();
                        if (!ds.isEmpty()) dur = Integer.parseInt(ds);
                        if (songAlbum.length() == 0) songAlbum = it.optString("ALBUM");
                        log("klresolve dur-recovered rid=" + rid + " dur=" + dur + " album=" + songAlbum);
                        break;
                    }
                }
            } catch (Throwable t) { log("klresolve dur-recover-exc " + t); }
        }
        Object preview = null;
        Object kuwoFull = null;
        // Kuwo (rid-direct; skipped for plain-labelled variant
        // entries, whose rid audio is the DJ/remix recording).
        // Cold-start hedge: Kuwo used to block serially (latch
        // deadline 45s) before any other source was even asked.
        // Now Kuwo+probe runs on a thread; if not done in 1s,
        // netease/kugou search+album prefetch starts in parallel
        // (consumed below on a Kuwo miss); Kuwo phase capped at
        // 8s, after which cross-source proceeds and the late
        // Kuwo result is dropped (generation check on return).
        if (!entryVar) {
            final Object[] kBox = new Object[2]; // src, preview
            final int fgen2 = gen;
            final int fdur0 = dur;
            Thread kTh = new Thread(new Runnable() {
                public void run() {
                    try {
                        String kurl = kuwoUrl(song,
                            qualityEnum(quality, effQ("kuwo", ordinal)),
                            fgen2);
                        log("klresolve kuwo url=" + (kurl != null));
                        if (kurl == null) return;
                        Object src = probe(resolver, kurl, fdur0,
                                "\u9177\u6211");
                        if (src == null) {
                            try {
                                src = scall(resolver.getClass(),
                                    "klUnverifiedSource",
                                    new Class<?>[]{String.class,
                                        String.class},
                                    kurl, "\u9177\u6211");
                            } catch (Throwable ignored) {}
                            kBox[1] = src;
                        } else if (!isPreview(src)) {
                            kBox[0] = src;
                        } else {
                            kBox[1] = src;
                        }
                    } catch (Throwable ignored) {}
                }
            }, "klresolve-kuwo");
            kTh.setDaemon(true); kTh.start();
            try { kTh.join(1000); } catch (Throwable ignored) {}
            if (kTh.isAlive() && !stale(gen))
                prefetchCross((coreTitleRaw(title) + " " + artist).trim());
            try { kTh.join(7000); } catch (Throwable ignored) {}
            if (stale(gen)) return null;
            log("klresolve timing kuwo="
                    + (System.currentTimeMillis() - tStart) + "ms"
                    + (kTh.isAlive() ? " capped" : ""));
            if (kBox[0] != null) {
                kuwoFull = kBox[0];
                // Exact rid source wins at every quality (plan A):
                // never let a same-title different recording from
                // another source override it while chasing quality.
                return rememberQ(resolver, song, quality, kBox[0]);
            }
            if (kBox[1] != null) preview = kBox[1];
        } else {
            prefetchCross((coreTitleRaw(title) + " " + artist).trim());
        }
        if (stale(gen)) return null;
        final int fdur = dur;
        // Netease
        try {
            final Object api = inst("com.klmusic.app.data.NeteaseApi");
            final String q = (coreTitleRaw(title) + " " + artist).trim();
            Object[] pf = prefetchTake(q, 0);
            List<?> list;
            Map<String,String> albums;
            if (pf != null) {
                list = (List<?>) pf[0];
                albums = pf[1] != null ? (Map<String,String>) pf[1]
                        : albumMapCached(true, q);
            } else {
                final Map<String,String>[] albBox = new Map[1];
                Thread albTh = new Thread(new Runnable() {
                    public void run() { albBox[0] = albumMapCached(true, q); }
                }); albTh.setDaemon(true); albTh.start();
                list = (List<?>) scall(api.getClass(), "search$default",
                    new Class<?>[]{api.getClass(), String.class, int.class, int.class, Object.class},
                    api, q, 0, 2, null);
                albTh.join(9000);
                albums = albBox[0] != null
                        ? albBox[0] : albumMapCached(true, q);
            }
            List<Object[]> scored = new ArrayList<Object[]>();
            for (Object m : list) {
                double s = score(title, artist,
                    (String) call(m, "getTitle", new Class<?>[0]),
                    (String) call(m, "getArtist", new Class<?>[0]));
                int tier = durationTier(dur, m, "getDurationMs", true);
                if (s >= 4 && tier >= 0) {
                    String meta = albums.get((String) call(m, "getId", new Class<?>[0]));
                    String[] mp = meta == null ? new String[0] : meta.split("\n", -1);
                    // Album-hidden variant (e.g. candidate title/
                    // artist plain but album "中文慢摇舞曲" /
                    // "SOT电Remix专辑"): a DJ recording must not
                    // substitute for a requested original. Album
                    // mismatch alone stays a penalty (plan A);
                    // only an explicit variant marker rejects.
                    if (!requestedVariant(title, artist)
                            && (meta == null || albumVariant(mp[0]))) {
                        // meta==null: album unverifiable (lookup
                        // failed / candidate outside search
                        // ordering). Fail-closed like
                        // variantCandidate; never pass a possible
                        // DJ recording as the original.
                        log(meta == null
                            ? "klresolve reject-variant-unverifiable " + title + "/" + artist
                            : "klresolve reject-variant-album " + mp[0]);
                        continue;
                    }
                    double eff = albumAdjusted(s, songAlbum,
                        mp.length > 0 ? mp[0] : null, songCover,
                        mp.length > 2 ? mp[2] : "");
                    scored.add(new Object[]{eff, m,
                        Integer.valueOf(candDiff(dur, m, "getDurationMs", true)),
                        Integer.valueOf(tier)});
                }
            }
            // Plan A order: duration tier first (<=2s beats 3-5s
            // beats unknown), then album/cover-adjusted score,
            // then closer duration diff.
            Collections.sort(scored, new Comparator<Object[]>() {
                public int compare(Object[] a, Object[] b) {
                    int c = Integer.compare((Integer) a[3], (Integer) b[3]);
                    if (c != 0) return c;
                    c = Double.compare((Double) b[0], (Double) a[0]);
                    if (c != 0) return c;
                    return Integer.compare((Integer) a[2], (Integer) b[2]);
                }
            });
            // parallel candidate probe (batches of 4),
            // rank order preserved when picking winner
            int lim = Math.min(8, scored.size());
            for (int base = 0; base < lim && !stale(gen); base += 4) {
                int bn = Math.min(4, lim - base);
                final Object[] srcs = new Object[bn];
                Thread[] ths = new Thread[bn];
                for (int bi = 0; bi < bn; bi++) {
                    final int idx = bi;
                    final Object m = scored.get(base + bi)[1];
                    ths[bi] = new Thread(new Runnable() {
                        public void run() {
                            try {
                                String id = (String) call(m, "getId", new Class<?>[0]);
                                String url = (String) call(api, "playUrl",
                                        new Class<?>[]{String.class}, id);
                                if (url != null) srcs[idx] = probe(
                                        resolver, url, fdur, "\u7f51\u6613\u4e91");
                            } catch (Throwable ignored) {}
                        }
                    }); ths[bi].setDaemon(true); ths[bi].start();
                }
                for (int bi = 0; bi < bn; bi++) {
                    try { ths[bi].join(20000); } catch (Throwable ignored) {}
                    Object src = srcs[bi];
                    if (src == null) continue;
                    if (!isPreview(src)) {
                        log("klresolve timing total=" + (System.currentTimeMillis()-tStart) + "ms netease");
                        return rememberQ(resolver, song, quality, src);
                    }
                    if (preview == null || totalBytes(src) > totalBytes(preview)) preview = src;
                }
            }
        } catch (Throwable t) { log("klresolve netease-exc " + t); }
        if (stale(gen)) return null;
        // Kugou
        try {
            final Object api = inst("com.klmusic.app.data.KugouApi");
            final String q = (coreTitleRaw(title) + " " + artist).trim();
            Object[] pf = prefetchTake(q, 1);
            List<?> list;
            Map<String,String> albums;
            if (pf != null) {
                list = (List<?>) pf[0];
                albums = pf[1] != null ? (Map<String,String>) pf[1]
                        : albumMapCached(false, q);
            } else {
                final Map<String,String>[] albBox = new Map[1];
                Thread albTh = new Thread(new Runnable() {
                    public void run() { albBox[0] = albumMapCached(false, q); }
                }); albTh.setDaemon(true); albTh.start();
                list = (List<?>) scall(api.getClass(), "search$default",
                    new Class<?>[]{api.getClass(), String.class, int.class, int.class, Object.class},
                    api, q, 0, 2, null);
                albTh.join(9000);
                albums = albBox[0] != null
                        ? albBox[0] : albumMapCached(false, q);
            }
            List<Object[]> scored = new ArrayList<Object[]>();
            for (Object m : list) {
                double s = score(title, artist,
                    (String) call(m, "getTitle", new Class<?>[0]),
                    (String) call(m, "getArtist", new Class<?>[0]));
                int tier = durationTier(dur, m, "getDurationSec", false);
                if (s >= 4 && tier >= 0) {
                    String meta = albums.get(((String) call(m, "getHash", new Class<?>[0])).toLowerCase());
                    String[] mp = meta == null ? new String[0] : meta.split("\n", -1);
                    // Album-hidden variant (e.g. candidate title/
                    // artist plain but album "中文慢摇舞曲" /
                    // "SOT电Remix专辑"): a DJ recording must not
                    // substitute for a requested original. Album
                    // mismatch alone stays a penalty (plan A);
                    // only an explicit variant marker rejects.
                    if (!requestedVariant(title, artist)
                            && (meta == null || albumVariant(mp[0]))) {
                        // meta==null: album unverifiable (lookup
                        // failed / candidate outside search
                        // ordering). Fail-closed like
                        // variantCandidate; never pass a possible
                        // DJ recording as the original.
                        log(meta == null
                            ? "klresolve reject-variant-unverifiable " + title + "/" + artist
                            : "klresolve reject-variant-album " + mp[0]);
                        continue;
                    }
                    double eff = albumAdjusted(s, songAlbum,
                        mp.length > 0 ? mp[0] : null, songCover,
                        mp.length > 2 ? mp[2] : "");
                    scored.add(new Object[]{eff, m,
                        Integer.valueOf(candDiff(dur, m, "getDurationSec", false)),
                        Integer.valueOf(tier)});
                }
            }
            // Plan A order: duration tier, adjusted score, diff.
            Collections.sort(scored, new Comparator<Object[]>() {
                public int compare(Object[] a, Object[] b) {
                    int c = Integer.compare((Integer) a[3], (Integer) b[3]);
                    if (c != 0) return c;
                    c = Double.compare((Double) b[0], (Double) a[0]);
                    if (c != 0) return c;
                    return Integer.compare((Integer) a[2], (Integer) b[2]);
                }
            });
            int lim = Math.min(8, scored.size());
            for (int base = 0; base < lim && !stale(gen); base += 4) {
                int bn = Math.min(4, lim - base);
                final Object[] srcs = new Object[bn];
                Thread[] ths = new Thread[bn];
                for (int bi = 0; bi < bn; bi++) {
                    final int idx = bi;
                    final Object m = scored.get(base + bi)[1];
                    ths[bi] = new Thread(new Runnable() {
                        public void run() {
                            try {
                                String hash = (String) call(m, "getHash", new Class<?>[0]);
                                String url = (String) scall(api.getClass(), "playUrl$default",
                                    new Class<?>[]{api.getClass(), String.class, boolean.class, int.class, Object.class},
                                    api, hash, effQ("kugou", ordinal) >= 1, 2, null);
                                if (url != null) srcs[idx] = probe(
                                        resolver, url, fdur, "\u9177\u72d7");
                            } catch (Throwable ignored) {}
                        }
                    }); ths[bi].setDaemon(true); ths[bi].start();
                }
                for (int bi = 0; bi < bn; bi++) {
                    try { ths[bi].join(20000); } catch (Throwable ignored) {}
                    Object src = srcs[bi];
                    if (src == null) continue;
                    if (!isPreview(src)) {
                        log("klresolve timing total=" + (System.currentTimeMillis()-tStart) + "ms kugou");
                        return rememberQ(resolver, song, quality, src);
                    }
                    if (preview == null || totalBytes(src) > totalBytes(preview)) preview = src;
                }
            }
        } catch (Throwable t) { log("klresolve kugou-exc " + t); }
        if (stale(gen)) return null;
        // Fallback sources in parallel (qs/QQ/migu/bili),
        // priority order preserved when picking winner;
        // strict probe/full checks unchanged per source.
        {
            String rid0 = null;
            try { rid0 = (String) call(song, "getRid", new Class<?>[0]); }
            catch (Throwable ignored) {}
            final String frid = rid0;
            final String ftitle = title, fartist = artist,
                    falbum = songAlbum;
            String[][] fbSrc = {{"\u6c7d\u6c34", "qs"},
                {"QQ\u97f3\u4e50", "qq"}, {"\u54aa\u5495", "migu"},
                {"B\u7ad9", "bili"}};
            final Object[] fbOut = new Object[4];
            Thread[] fbTh = new Thread[4];
            for (int fi = 0; fi < 4; fi++) {
                final int idx = fi;
                final String[] js = fbSrc[fi];
                fbTh[fi] = new Thread(new Runnable() {
                    public void run() {
                        try {
                            String url = "qs".equals(js[1])
                                ? klqs.url(ftitle, fartist, fdur, frid, falbum)
                                : "qq".equals(js[1])
                                ? kljs.qq(ftitle, fartist, fdur)
                                : "migu".equals(js[1])
                                ? kljs.migu(ftitle, fartist, fdur)
                                : kljs.bili(ftitle, fartist, fdur);
                            log("klresolve " + js[1] + " url=" + (url != null));
                            if (url != null)
                                fbOut[idx] = probe(resolver, url, fdur, js[0]);
                        } catch (Throwable tt) {
                            log("klresolve " + js[1] + "-exc " + tt);
                        }
                    }
                }); fbTh[fi].setDaemon(true); fbTh[fi].start();
            }
            for (int fi = 0; fi < 4; fi++) {
                try { fbTh[fi].join(30000); } catch (Throwable ignored) {}
                if (stale(gen)) return null;
                Object src = fbOut[fi];
                if (src != null && !isPreview(src)) {
                    log("klresolve timing total="
                            + (System.currentTimeMillis() - tStart)
                            + "ms fallback-" + fbSrc[fi][1]);
                    return rememberQ(resolver, song, quality, src);
                }
            }
        }
        if (stale(gen)) return null;
        // YouTube via idle backup servers (main server not used)
        try {
            String yurl = klyt.url(title, artist, dur);
            log("klresolve yt url=" + (yurl != null));
            if (yurl != null && !stale(gen)) {
                Object src = probe(resolver, yurl, dur, "YouTube");
                if (src != null && !isPreview(src)) return rememberQ(resolver, song, quality, src);
            }
        } catch (Throwable t) { log("klresolve yt-exc " + t); }
        if (stale(gen)) return null;
        if (kuwoFull != null) return rememberQ(resolver, song, quality, kuwoFull);
        log("klresolve no-full-source preview-discarded=" + (preview != null));
        return null;
    }
}
