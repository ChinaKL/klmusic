import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;

/** Multi-thread segmented update download (2.9.61).
 *
 * Splits the APK into up to 6 Range segments downloaded in parallel,
 * which helps when a single connection is throttled / slow. Resume is
 * kept via a sidecar state file (<apk>.seg) recording per-segment
 * progress, so an interrupted multi download resumes each segment
 * from its breakpoint instead of restarting; a partial file left by
 * the old single-stream downloader (valid prefix) is adopted as
 * already-downloaded prefix. 3.0.4 keeps the 6-segment layout
 * but cuts segments into 64KB chunks (3.0.5; 256KB in 3.0.4) (bitmap state, v=2) and
 * runs segments+2 workers (3.0.8: the +2 are true standby --
 * measured total bandwidth caps ~1.4MB/s and 8 active
 * connections were slower than 6, median 3.55s vs 3.28s for
 * the full package, so redundant workers no longer claim
 * fresh runs; they only take over failed chunks and hedge
 * provably stalled ones). Idle workers hedge the slowest
 * in-flight chunk with a duplicate copy instead of waiting, and
 * a single chunk failure is retried by another worker instead
 * of stopping the whole download (see downloadMulti). The outer
 * invokeSuspend wrapper still
 * auto-retries up to 8 times with backoff on IOException / HTTP 5xx,
 * and MD5 verification still gates success. If the server does not
 * honour Range (probe fails), falls back to the original
 * single-stream resume download internally.
 *
 * Soft-fix A:
 * - Session single-flight: download()/download2() hold one lock for
 *   the whole attempt. Progress state is static, so two concurrent
 *   attempts (double tap / manual + poll) corrupted each other's
 *   progress and wrote the same target file. A queued second attempt
 *   re-checks cancellation after acquiring the lock and hits the
 *   already-downloaded fast path if the first succeeded.
 * - Every connection is unregister()ed from klupd in a finally
 *   block (the registry previously only grew).
 * - Multi-segment failure叫停: the first segment failure disconnects
 *   all sibling connections and sets a stop flag, instead of letting
 *   the other segments download to completion before the retry.
 * - Resume state is bound to the package identity
 *   (url+size+expectedMd5 hash stored in the .seg sidecar, for both
 *   multi and single stream). Previously any same-size file/state
 *   was adopted, so a partial of a different build with the same
 *   size resumed into a corrupt hybrid that only MD5 caught at the
 *   very end (or, without MD5, not at all).
 *
 * 2.9.101 resume progress correspondence: an interrupted update
 * restarted its bar at 0 even though breakpoint bytes were already
 * on disk (downloadLocked/tryDelta reported 0 first; the delta
 * partial was deleted in finally and re-downloaded from scratch,
 * ignoring any full-package partial). Now the bar is seeded from
 * the bytes that will actually be adopted (segment state / single
 * prefix, same identity rules) before the first report, the delta
 * partial is kept on network interruption/cancel and resumed via
 * Range with its mapped progress seeded, and the delta phase never
 * reports below the full-package resume floor. If the full partial
 * already covers >=70%, delta is skipped and the full download
 * resumes directly. A server that ignores Range on single-stream
 * resume force-resets the bar to the true 0 instead of pinning it
 * at the old seed.
 */
public final class kldownload {
    private kldownload() {}

    private static final Object DL_LOCK = new Object();
    private static final int MAX_THREADS = 6; // segments, not workers
    private static final long MIN_SEGMENT = 512L * 1024L;

    // 3.0.56 multi-mirror port of desktop MultiDownload: 12
    // candidate lines (7 own servers + gh-proxy + ghfast +
    // GitCode + GitHub Releases + Tsinghua TUNA), probed in
    // parallel, only size-consistent 206 lines kept, workers
    // spread runs across lines weighted by measured speed
    // (per-line cap 3, under the servers' per-IP limit 4).
    // A line that dies is cooled down and its chunk retried
    // on another line -- a few dead mirrors never disconnect
    // the download. Domestic lines (GitCode/TUNA/gh-proxy/
    // ghfast) get a score boost so Hunan/China users prefer
    // the lines most likely fast locally; no location or IP
    // lookup is done. Probe is 128KB/line (desktop uses
    // 512KB; the phone package is only ~5MB, 12x512KB of
    // probe traffic would rival the package itself).
    // MD5/size verification in callers still gates install,
    // so a wrong/stale mirror file can never be installed.
    private static final String[] MIRROR_BASES = {
        "https://klmusic.go.altare.global",
        "https://klmusic.up.railway.app",
        "https://chinakl-node.fadehost.app",
        "https://no85z549-express-chinakl-node.apps-5.websson.cloud",
        "https://3000-agrizlrkx3roqjg6zrdeqgpvem.instabox.tech",
        // Silly plain HTTP: public packages only, hash-gated.
        "http://37.114.41.97:6660",
    };
    private static final int PROBE_BYTES = 128 * 1024;
    private static final int PER_LINE_MAX = 3;
    // 3.0.86 admin-only: up to 12 lines at once, 4 runs
    // (threads) per line = 48 active workers, small 2-chunk
    // runs so workers really spread. Server-verified email
    // isAdmin only; normal users keep 6+2 / cap 3.
    private static final int ADMIN_ACTIVE_WORKERS = 48;
    private static final int ADMIN_PER_LINE_MAX = 4;
    private static final int ADMIN_RUN_CHUNKS = 2;

    private static String fileNameOf(String url) {
        if (url == null) return "";
        String base = url;
        int q = base.indexOf('?');
        if (q >= 0) base = base.substring(0, q);
        int slash = base.lastIndexOf('/');
        return slash >= 0 ? base.substring(slash + 1) : base;
    }

    /** All candidate URLs for one /apk/ file, original first,
     *  de-duplicated. Non-/apk/ URLs stay single-line. */
    private static java.util.List<String> mirrorCandidates(String url) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (url == null) return out;
        out.add(url);
        String fn = fileNameOf(url);
        if (fn.length() == 0 || url.indexOf("/apk/") < 0) return out;
        for (int i = 0; i < MIRROR_BASES.length; i++) {
            String u = MIRROR_BASES[i] + "/apk/" + fn;
            if (!out.contains(u)) out.add(u);
        }
        String gh = "https://github.com/ChinaKL/klmusic"
                + "/releases/latest/download/" + fn;
        String[] extra = {
            "https://gh-proxy.com/" + gh,
            "https://ghfast.top/" + gh,
            gh,
            "https://mirrors.tuna.tsinghua.edu.cn"
                    + "/github-release/ChinaKL/klmusic/" + fn,
        };
        for (int i = 0; i < extra.length; i++)
            if (!out.contains(extra[i])) out.add(extra[i]);
        // GitCode downloads by tag; try v-prefixed and bare.
        java.util.regex.Matcher vm = java.util.regex.Pattern
                .compile("-(\\d+\\.\\d+\\.\\d+)").matcher(fn);
        if (vm.find()) {
            String v = vm.group(1);
            String[] gc = {
                "https://gitcode.com/ChinaKL/klmusic"
                        + "/releases/download/v" + v + "/" + fn,
                "https://gitcode.com/ChinaKL/klmusic"
                        + "/releases/download/" + v + "/" + fn,
            };
            for (int i = 0; i < gc.length; i++)
                if (!out.contains(gc[i])) out.add(gc[i]);
        }
        return out;
    }

    /** Hunan/domestic priority weight applied to measured
     *  probe speed when ranking lines. */
    private static double domesticBoost(String u) {
        if (u.indexOf("gitcode.com") >= 0
                || u.indexOf("mirrors.tuna.tsinghua.edu.cn") >= 0)
            return 1.5;
        if (u.indexOf("gh-proxy.com") >= 0
                || u.indexOf("ghfast.top") >= 0)
            return 1.35;
        return 1.0;
    }

    private static final class Line {
        String url;
        double score;
    }

    /** Parallel 128KB Range probe of every candidate line.
     *  Keeps only 206 lines whose Content-Range total equals
     *  the expected size, ranked by boosted speed. Throws
     *  range-not-honored only when every responding line
     *  ignored Range; other total failure is a retryable
     *  IOException (outer retry resumes from the bitmap). */
    private static java.util.List<Line> probeLines(
            final String url, final long size) throws IOException {
        final java.util.List<String> cands = mirrorCandidates(url);
        java.util.List<Line> lines = new java.util.ArrayList<Line>();
        if (size <= 0 || cands.size() <= 1) {
            Line l = new Line();
            l.url = url;
            l.score = 1.0;
            lines.add(l);
            return lines;
        }
        final double[] scores = new double[cands.size()];
        final int[] codes = new int[cands.size()];
        Thread[] pool = new Thread[cands.size()];
        for (int i = 0; i < cands.size(); i++) {
            final int idx = i;
            pool[i] = new Thread(new Runnable() {
                public void run() {
                    HttpURLConnection c = null;
                    try {
                        long want = Math.min(PROBE_BYTES, size);
                        long t0 = System.currentTimeMillis();
                        c = open(cands.get(idx),
                                "bytes=0-" + (want - 1), 4000, 4000);
                        int code = c.getResponseCode();
                        codes[idx] = code;
                        if (code != 206) return;
                        long total = contentRangeField(
                                c.getHeaderField("Content-Range"), true);
                        if (total != size) return; // stale/wrong file
                        InputStream in = c.getInputStream();
                        byte[] buf = new byte[32768];
                        long got = 0;
                        int n;
                        while (got < want
                                && (n = in.read(buf, 0,
                                        (int) Math.min(buf.length,
                                                want - got))) > 0) {
                            got += n;
                        }
                        in.close();
                        if (got <= 0) return;
                        double sec = Math.max(0.05,
                                (System.currentTimeMillis() - t0)
                                        / 1000.0);
                        scores[idx] = got / sec
                                * domesticBoost(cands.get(idx));
                    } catch (Throwable t) {
                        // dead line: score stays 0, excluded
                    } finally {
                        if (c != null) {
                            c.disconnect();
                            unregisterConn(c);
                        }
                    }
                }
            });
            pool[i].start();
        }
        for (int i = 0; i < pool.length; i++) {
            try { pool[i].join(6000); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
        }
        checkCancel();
        boolean anyResponse = false;
        boolean allRangeIgnored = true;
        for (int i = 0; i < cands.size(); i++) {
            if (codes[i] != 0) {
                anyResponse = true;
                if (codes[i] != 200) allRangeIgnored = false;
            }
            if (scores[i] > 0) {
                Line l = new Line();
                l.url = cands.get(i);
                l.score = scores[i];
                lines.add(l);
            }
        }
        if (lines.isEmpty()) {
            if (anyResponse && allRangeIgnored)
                throw new IllegalStateException("range-not-honored");
            throw new IOException(
                    "all mirrors unreachable, resume retry");
        }
        java.util.Collections.sort(lines,
                new java.util.Comparator<Line>() {
                    public int compare(Line a, Line b) {
                        return Double.compare(b.score, a.score);
                    }
                });
        return lines;
    }

    // progress callback (obfuscated Function1) invoked via reflection
    // 3.0.11 generic mode: same segmented engine (6 active
    // segments + 2 standby redundant workers, chunk bitmap
    // resume) for non-update downloads (word model pack),
    // isolated from the update session: own cancel flag and
    // connection registry, no update notification progress.
    // DL_LOCK still serializes against update downloads so
    // the shared progress statics cannot interleave.
    private static volatile boolean genericMode = false;
    private static volatile AtomicBoolean genericCancel = null;
    private static final java.util.Set<HttpURLConnection> genericConns =
            java.util.Collections.synchronizedSet(
                    new java.util.HashSet<HttpURLConnection>());
    private static boolean cancelledNow() {
        if (genericMode) {
            AtomicBoolean c = genericCancel;
            return c != null && c.get();
        }
        return com.klmusic.app.klupd.isCancelled();
    }
    private static void checkCancel() {
        if (cancelledNow())
            throw new IllegalStateException("\u5df2\u53d6\u6d88\u4e0b\u8f7d");
    }
    private static void registerConn(HttpURLConnection c) {
        if (genericMode) {
            genericConns.add(c);
            if (cancelledNow()) {
                try { c.disconnect(); } catch (Throwable ignored) {}
            }
        } else {
            com.klmusic.app.klupd.register(c);
        }
    }
    private static void unregisterConn(HttpURLConnection c) {
        if (c != null) genericConns.remove(c);
        com.klmusic.app.klupd.unregister(c);
    }
    private static void disconnectAll() {
        if (genericMode) {
            java.util.List<HttpURLConnection> live;
            synchronized (genericConns) {
                live = new java.util.ArrayList<HttpURLConnection>(
                        genericConns);
            }
            for (HttpURLConnection c : live) {
                try { c.disconnect(); } catch (Throwable ignored) {}
            }
        } else {
            com.klmusic.app.klupd.disconnectAll();
        }
    }
    /** Generic multi-thread download: 6 segments + 2 standby
     *  redundant workers, chunk-bitmap resume (.seg sidecar
     *  kept on cancel/failure), single-stream fallback when
     *  Range is not honoured. Caller verifies hash. Progress
     *  callback invoke(Float fraction). */
    public static File downloadGeneric(String url, String dirPath,
            String fileName, long size, Object onProgress,
            AtomicBoolean cancel) throws IOException {
        synchronized (DL_LOCK) {
            genericMode = true;
            genericCancel = cancel;
            try {
                checkCancel();
                File dir = new File(dirPath);
                dir.mkdirs();
                File target = containedFile(dir, fileName);
                File state = new File(dir, fileName + ".seg");
                if (target.exists() && size > 0
                        && target.length() == size
                        && !state.exists()) {
                    return target;
                }
                String id = identity(url, size, "");
                progressCb = onProgress;
                progressMethod = null;
                totalBytes = size;
                doneBytes = resumeBytes(target, state, size, id);
                lastReported = -1f;
                try {
                    report(0);
                    if (size >= MIN_SEGMENT * 2) {
                        try {
                            downloadMulti(url, target, state, size, id);
                        } catch (IllegalStateException e) {
                            if (!"range-not-honored".equals(
                                    e.getMessage())) throw e;
                            doneBytes = 0;
                            lastReported = -1f;
                            downloadSingle(url, target, state, size, id);
                        }
                    } else {
                        downloadSingle(url, target, state, size, id);
                    }
                    if (size > 0 && target.length() != size) {
                        throw new IOException(
                                "download incomplete, resume retry");
                    }
                    state.delete();
                    doneBytes = totalBytes;
                    lastReported = -1f;
                    report(0);
                    return target;
                } finally {
                    progressCb = null;
                    progressMethod = null;
                }
            } finally {
                genericMode = false;
                genericCancel = null;
                genericConns.clear();
            }
        }
    }

    private static Object progressCb;
    private static Method progressMethod;
    private static long totalBytes;
    private static long doneBytes;
    private static float lastReported = -1f;

    private static synchronized void report(long delta) {
        doneBytes += delta;
        if (totalBytes <= 0) return;
        float f = (float) doneBytes / (float) totalBytes;
        if (f > 1f) f = 1f;
        if (f - lastReported < 0.002f && f < 1f) return;
        lastReported = f;
        if (!genericMode) com.klmusic.app.klupd.reportPercent(f);
        if (progressCb == null) return;
        try {
            if (progressMethod == null) {
                progressMethod = progressCb.getClass()
                        .getMethod("invoke", Object.class);
            }
            progressMethod.invoke(progressCb, Float.valueOf(f));
        } catch (Throwable t) {}
    }

    private static HttpURLConnection open(String url, String range)
            throws IOException {
        return open(url, range, 8000, 15000); // 3.0.83 net-switch: fail fast, retry resumes
    }

    private static HttpURLConnection open(String url, String range,
                                          int connectMs, int readMs)
            throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        c.setRequestProperty("User-Agent", "okhttp/4.12.0");
        c.setRequestProperty("Accept-Encoding", "identity");
        if (range != null) c.setRequestProperty("Range", range);
        registerConn(c);
        return c;
    }

    /** Identity a resume breakpoint is bound to.
     *  3.0.3 item 32: bound to size+expectedMd5 (+ URL basename
     *  only), NOT the full URL -- a CDN/signed-URL change for
     *  the same package no longer voids the breakpoint. The
     *  delta caller appends "|currentCode" to the URL, which
     *  survives in the basename key. */
    private static String identity(String url, long size, String expectedMd5) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String base = url == null ? "" : url;
            int q = base.indexOf('?');
            if (q >= 0) base = base.substring(0, q);
            int slash = base.lastIndexOf('/');
            if (slash >= 0) base = base.substring(slash + 1);
            String raw = base + "|" + size + "|"
                    + (expectedMd5 == null ? "" : expectedMd5.toLowerCase());
            byte[] d = md.digest(raw.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) {
                sb.append(String.format("%02x", d[i] & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return size + "|" + expectedMd5;
        }
    }

    private static String md5(File f) throws IOException {
        InputStream in = null;
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            in = new FileInputStream(f);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) {
                sb.append(String.format("%02x", d[i] & 0xff));
            }
            return sb.toString();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(String.valueOf(e));
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    // job92: expected hash 32位=MD5(旧兼容) / 64位=SHA-256(现行)。
    private static boolean validHash(String h) {
        return h != null && (h.matches("[0-9a-fA-F]{32}")
                || h.matches("[0-9a-fA-F]{64}"));
    }
    private static String hashOf(File f, String expected) throws IOException {
        if (expected != null && expected.length() == 64) {
            InputStream in = null;
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                in = new FileInputStream(f);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
                StringBuilder sb = new StringBuilder();
                for (byte b : md.digest())
                    sb.append(String.format("%02x", b & 0xff));
                return sb.toString();
            } catch (IOException e) { throw e; }
            catch (Exception e) { throw new IOException(String.valueOf(e)); }
            finally {
                if (in != null) try { in.close(); } catch (IOException ignored) {}
            }
        }
        return md5(f);
    }
    // job92: 落盘名规范化后必须仍在目标目录内(共用入口一处修全覆盖)
    private static File containedFile(File dir, String fileName)
            throws IOException {
        if (fileName == null || fileName.length() == 0
                || fileName.indexOf('/') >= 0
                || fileName.indexOf('\\') >= 0
                || fileName.equals(".") || fileName.equals(".."))
            throw new IOException("bad file name");
        File target = new File(dir, fileName);
        String dirPath = dir.getCanonicalPath();
        if (!target.getCanonicalPath().startsWith(dirPath + File.separator))
            throw new IOException("bad file name");
        return target;
    }

    /** Bytes already on disk that a resumed download of this package
     *  will actually adopt, mirroring downloadMulti/downloadSingle
     *  adoption rules exactly (segment state layout+identity, else
     *  identity-bound single prefix). Seeds the progress bar so an
     *  interrupted update resumes at its real percentage instead of
     *  flashing/restarting at 0. 3.0.4: multi state is a chunk
     *  bitmap (v=2); an old segDone-prefix state converts by
     *  rounding each segment prefix down to whole chunks,
     *  exactly like downloadMulti, so the seed never counts bytes
     *  that will be re-downloaded (and re-reported). */
    private static long resumeBytes(File target, File state, long size,
                                    String id) {
        if (size <= 0 || !target.exists()) return 0;
        if (size >= MIN_SEGMENT * 2 && state.exists()
                && target.length() == size) {
            int threads = (int) Math.min(MAX_THREADS, size / MIN_SEGMENT);
            if (threads < 2) threads = 2;
            long segLen = (size + threads - 1) / threads;
            try {
                Properties p = new Properties();
                InputStream in = new FileInputStream(state);
                p.load(in);
                in.close();
                if (id.equals(p.getProperty("id", ""))
                        && Long.parseLong(p.getProperty("size", "0")) == size
                        && Integer.parseInt(p.getProperty("threads", "0")) == threads
                        && Long.parseLong(p.getProperty("segLen", "0")) == segLen) {
                    ChunkMap map = buildChunkMap(size, threads, segLen);
                    boolean[] done = loadBitmap(p, map, threads);
                    return Math.min(adoptedBytes(done, map), size);
                }
            } catch (Exception e) {
                // fall through to prefix rule, same as downloadMulti
            }
        }
        if (id.equals(readStateId(state))) {
            long len = target.length();
            if (len > 0 && len < size) return len;
        }
        return 0;
    }

    /** Adopted bytes of a multi-threaded delta partial from its
     *  bitmap sidecar (<apk>.delta.seg), or -1 when the sidecar
     *  is absent/invalid. The delta file itself is preallocated
     *  to full delta length by downloadMulti, so file length
     *  alone must never be read as downloaded bytes. */
    private static long deltaAdoptedBytes(File delta, File deltaSeg,
                                          long dLen, String dId) {
        if (dLen <= 0 || !delta.exists() || delta.length() != dLen
                || !deltaSeg.exists()) return -1;
        int threads = (int) Math.min(MAX_THREADS, dLen / MIN_SEGMENT);
        if (threads < 2) threads = 2;
        long segLen = (dLen + threads - 1) / threads;
        try {
            Properties p = new Properties();
            InputStream in = new FileInputStream(deltaSeg);
            p.load(in);
            in.close();
            if (!dId.equals(p.getProperty("id", ""))
                    || Long.parseLong(p.getProperty("size", "0")) != dLen
                    || Integer.parseInt(p.getProperty("threads", "0")) != threads
                    || Long.parseLong(p.getProperty("segLen", "0")) != segLen) {
                return -1;
            }
            ChunkMap map = buildChunkMap(dLen, threads, segLen);
            return adoptedBytes(loadBitmap(p, map, threads), map);
        } catch (Exception e) {
            return -1;
        }
    }

    /** Delta breakpoint sidecar (<apk>.delta.id): identity the
     *  partial delta is bound to + its total length, so a resumed
     *  delta can seed mapped progress before connecting. */
    private static Properties readDeltaState(File deltaState) {
        try {
            if (!deltaState.exists()) return null;
            Properties p = new Properties();
            InputStream in = new FileInputStream(deltaState);
            p.load(in);
            in.close();
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    private static volatile String deltaBaseMd5 = null;
    private static void saveDeltaState(File deltaState, String id,
                                       long dLen) {
        try {
            Properties p = new Properties();
            p.setProperty("id", id == null ? "" : id);
            p.setProperty("dLen", String.valueOf(dLen));
            // 3.0.3 item 32: bind the delta breakpoint to the
            // installed baseline MD5 (KLDELTA1 header carries
            // only fromSize/toSize, no baseline hash).
            if (deltaBaseMd5 != null)
                p.setProperty("baseMd5", deltaBaseMd5);
            File tmp = new File(deltaState.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                p.store(out, null);
                out.flush();
                out.getFD().sync(); // fsync before rename
            } finally {
                out.close();
            }
            if (!tmp.renameTo(deltaState)) {
                deltaState.delete();
                tmp.renameTo(deltaState);
            }
        } catch (Exception e) {}
    }
    /** 3.0.3 item 32: validate a 206 Content-Range exactly.
     *  expectEnd/expectTotal <0 = don't care. Missing or
     *  mismatched range = the bytes are not what was asked
     *  for; writing them at the resume offset corrupts. */
    private static void checkRange(HttpURLConnection c, long expectStart,
                                   long expectEnd, long expectTotal)
            throws IOException {
        String range = c.getHeaderField("Content-Range");
        long start = contentRangeField(range, false);
        long total = contentRangeField(range, true);
        long end = -1;
        try {
            int dash = range == null ? -1 : range.indexOf('-');
            int slash = range == null ? -1 : range.indexOf('/');
            if (dash >= 0 && slash > dash)
                end = Long.parseLong(
                        range.substring(dash + 1, slash).trim());
        } catch (Exception e) { end = -1; }
        if (start != expectStart
                || (expectEnd >= 0 && end != expectEnd)
                || (expectTotal > 0 && total > 0 && total != expectTotal)) {
            throw new IOException("bad Content-Range: " + range
                    + " expect " + expectStart + "-" + expectEnd
                    + "/" + expectTotal);
        }
    }

    /** Entry called from UpdateChecker$download$3.klDownloadEntry.
     *  Returns the downloaded APK file. Throws IOException (retryable
     *  network failure) or IllegalStateException (HTTP error / MD5
     *  mismatch, message wording matches the existing retry filter). */
    public static File download(String url, String dirPath, String fileName,
                                long size, String expectedMd5, Object onProgress)
            throws IOException {
        synchronized (DL_LOCK) {
            return downloadLocked(url, dirPath, fileName, size,
                    expectedMd5, onProgress);
        }
    }

    /** Delete every other version's package/breakpoint files in the
     *  updates dir, keeping only fileName and its own state/delta
     *  breakpoint. Called at full-download start and after a
     *  successful download2 (delta path included -- previously a
     *  delta success left the superseded pre-downloaded package,
     *  ~4.9MB per version, accumulating until install+launch). */
    private static void cleanupOthers(File dir, String fileName) {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            for (int i = 0; i < files.length; i++) {
                String name = files[i].getName();
                if (!name.startsWith("KLMusic-")) continue;
                if (!(name.endsWith(".apk") || name.endsWith(".apk.seg")
                        || name.endsWith(".apk.delta")
                        || name.endsWith(".apk.delta.id")
                        || name.endsWith(".apk.delta.seg")
                        || name.endsWith(".apk.tmp"))) continue;
                if (name.equals(fileName)
                        || name.equals(fileName + ".seg")
                        || name.equals(fileName + ".delta")
                        || name.equals(fileName + ".delta.id")
                        || name.equals(fileName + ".delta.seg")
                        || name.equals(fileName + ".tmp")) continue;
                files[i].delete();
            }
        } catch (Throwable ignored) {}
    }

    private static File downloadLocked(String url, String dirPath,
                                String fileName, long size,
                                String expectedMd5, Object onProgress)
            throws IOException {
        checkCancel();
        // job92 fail-closed: 大小/哈希缺失或不合格式直接拒绝，
        // 服务器谎报大小/截断/换包都过不了整包哈希。
        if (size <= 0 || !validHash(expectedMd5))
            throw new IllegalStateException("安装包校验失败，请重试");
        File dir = new File(dirPath);
        dir.mkdirs();
        File target = containedFile(dir, fileName);
        File state = new File(dir, fileName + ".seg");
        File delta = new File(dir, fileName + ".delta");
        File deltaState = new File(dir, fileName + ".delta.id");

        // cleanup: only current target package (and its state) remains;
        // the current delta breakpoint survives a delta->full fallback
        // so the next attempt can resume it instead of restarting at 0
        cleanupOthers(dir, fileName);

        boolean hasMd5 = validHash(expectedMd5);
        if (target.exists() && size > 0 && target.length() == size
                && hasMd5 && hashOf(target, expectedMd5)
                        .equalsIgnoreCase(expectedMd5)) {
            state.delete();
            delta.delete();
            deltaState.delete();
            return target;
        }

        String id = identity(url, size, expectedMd5);
        progressCb = onProgress;
        progressMethod = null;
        totalBytes = size;
        // Seed from adopted breakpoint bytes: the first report (dialog
        // + notification) already shows the resumed percentage.
        doneBytes = resumeBytes(target, state, size, id);
        lastReported = -1f;
        if (!genericMode) com.klmusic.app.klupd.resetProgress();
        try {
            report(0);
            if (size >= MIN_SEGMENT * 2) {
                // No separate Range probe: it cost a full extra
                // DNS/TLS/TTFB round trip (~0.7s via CF BYPASS
                // origin) before any byte moved -- the slow start.
                // Segments are the probe: a 200 instead of 206
                // throws range-not-honored before any write, then
                // we fall back to single-stream resume.
                try {
                    downloadMulti(url, target, state, size, id);
                } catch (IllegalStateException e) {
                    if (!"range-not-honored".equals(e.getMessage())) throw e;
                    doneBytes = 0;
                    lastReported = -1f;
                    if (!genericMode) com.klmusic.app.klupd.resetProgress();
                    downloadSingle(url, target, state, size, id);
                }
            } else {
                downloadSingle(url, target, state, size, id);
            }
            if (target.length() != size) {
                throw new IOException("download incomplete, resume retry");
            }
            if (!hashOf(target, expectedMd5).equalsIgnoreCase(expectedMd5)) {
                target.delete();
                state.delete();
                delta.delete();
                deltaState.delete();
                throw new IllegalStateException("安装包校验失败，请重试");
            }
            state.delete();
            delta.delete();
            deltaState.delete();
            doneBytes = totalBytes;
            lastReported = -1f;
            report(0);
            return target;
        } finally {
            // Do not retain the caller's progress callback (captures
            // Compose state) between attempts.
            progressCb = null;
            progressMethod = null;
        }
    }


    /** 2.9.74 entry with incremental-update reserve: try the delta
     *  package for the installed version first
     *  (<full>-from-<currentCode>.delta next to the full APK, format
     *  KLDELTA1 generated by the server at publish time), apply it
     *  against the installed APK, verify size+MD5 of the result.
     *  ANY delta failure (404/no delta yet, bad format, base mismatch,
     *  checksum mismatch, network error) silently falls back to the
     *  full 6-thread download; only user cancel propagates. */
    public static File download2(String url, String dirPath, String fileName,
                                 long size, String expectedMd5, Object onProgress,
                                 int currentCode, String installedPath)
            throws IOException {
        synchronized (DL_LOCK) {
            return download2Locked(url, dirPath, fileName, size,
                    expectedMd5, onProgress, currentCode, installedPath);
        }
    }

    /** 3.0.5 head: warm DNS/TLS/connection pool with a 1-byte
     *  Range request while delta checks run, so the first real
     *  request (delta or first segment) reuses a live connection
     *  instead of paying full handshake + origin TTFB serially
     *  (~0.7-1.4s measured). Fully consuming the 1-byte body
     *  returns the connection to HttpURLConnection's pool. */
    private static void warmup(final String url) {
        new Thread(new Runnable() {
            public void run() {
                HttpURLConnection c = null;
                try {
                    c = open(url, "bytes=0-0");
                    if (c.getResponseCode() == 206) {
                        InputStream in = c.getInputStream();
                        byte[] b = new byte[64];
                        while (in.read(b) > 0) {}
                        in.close();
                    } else {
                        c.disconnect();
                    }
                } catch (Throwable t) {
                    if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
                } finally {
                    if (c != null) unregisterConn(c);
                }
            }
        }).start();
    }

    private static File download2Locked(String url, String dirPath,
                                 String fileName, long size,
                                 String expectedMd5, Object onProgress,
                                 int currentCode, String installedPath)
            throws IOException {
        checkCancel();
        if (size <= 0 || !validHash(expectedMd5))
            throw new IllegalStateException("安装包校验失败，请重试");
        warmup(url);
        if (currentCode > 0 && installedPath != null && size > 0) {
            try {
                File f = tryDelta(url, dirPath, fileName, size, expectedMd5,
                        onProgress, currentCode, installedPath);
                if (f != null) {
                    // Superseded pre-downloaded packages go now that
                    // the new one is verified on disk. On failure the
                    // old package stays usable.
                    cleanupOthers(new File(dirPath), fileName);
                    return f;
                }
            } catch (IllegalStateException e) {
                if (e.getMessage() != null
                        && e.getMessage().contains("已取消")) throw e;
            } catch (Throwable t) {
                // fall through to full download
            }
        }
        return download(url, dirPath, fileName, size, expectedMd5, onProgress);
    }

    private static String deltaUrl(String url, int currentCode) {
        int q = url.indexOf('?');
        String base = q >= 0 ? url.substring(0, q) : url;
        if (!base.endsWith(".apk")) return null;
        return base.substring(0, base.length() - 4)
                + "-from-" + currentCode + ".delta";
    }

    /** Delta download progress mapped onto 0..70% of full size. */
    private static long deltaMapped(long size, long got, long dLen) {
        long cap = size * 7 / 10;
        if (dLen > 0) return Math.min(cap, got * cap / dLen);
        return Math.min(got, cap);
    }

    /** "bytes <start>-<end>/<total>" header field, -1 if absent. */
    private static long contentRangeField(String header, boolean total) {
        try {
            if (header == null) return -1;
            if (total) {
                int slash = header.lastIndexOf('/');
                if (slash < 0) return -1;
                return Long.parseLong(header.substring(slash + 1).trim());
            }
            int sp = header.indexOf(' ');
            int dash = header.indexOf('-', sp);
            if (sp < 0 || dash < 0) return -1;
            return Long.parseLong(header.substring(sp + 1, dash).trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private static File tryDelta(String url, String dirPath, String fileName,
                                 long size, String expectedMd5, Object onProgress,
                                 int currentCode, String installedPath)
            throws IOException {
        String dUrl = deltaUrl(url, currentCode);
        if (dUrl == null) return null;
        File installed = new File(installedPath);
        if (!installed.isFile() || installed.length() <= 0) return null;
        File dir = new File(dirPath);
        dir.mkdirs();
        File target = containedFile(dir, fileName);
        File state = new File(dir, fileName + ".seg");
        File delta = new File(dir, fileName + ".delta");
        File deltaState = new File(dir, fileName + ".delta.id");
        File deltaSeg = new File(dir, fileName + ".delta.seg");
        File tmp = new File(dir, fileName + ".tmp");
        // already have the full package verified: reuse, no download
        boolean hasMd5 = validHash(expectedMd5);
        if (target.exists() && target.length() == size && hasMd5
                && hashOf(target, expectedMd5).equalsIgnoreCase(expectedMd5)) {
            delta.delete();
            deltaState.delete();
            deltaSeg.delete();
            return target;
        }
        // Progress floor: full-package bytes already on disk. The
        // delta phase never reports below this, so resuming after an
        // interruption shows the percentage already owned instead of
        // restarting the bar at 0. With >=70% already downloaded,
        // skip delta entirely and resume the full package directly.
        long floor = resumeBytes(target, state, size,
                identity(url, size, expectedMd5));
        if (floor >= size * 7 / 10) return null;
        // Delta breakpoint: adopt only an identity-bound partial.
        String dId = identity(dUrl + "|" + currentCode, size, expectedMd5);
        long got = 0;
        long dLen = -1;
        Properties ds = readDeltaState(deltaState);
        if (delta.exists() && ds != null
                && dId.equals(ds.getProperty("id", ""))) {
            got = delta.length();
            try {
                dLen = Long.parseLong(ds.getProperty("dLen", "-1"));
            } catch (Exception e) {
                dLen = -1;
            }
            if (dLen > 0 && got > dLen) {
                got = 0;
                dLen = -1;
                delta.delete();
                deltaState.delete();
            }
        } else if (delta.exists()) {
            delta.delete();
            deltaState.delete();
            deltaSeg.delete();
        }
        if (deltaSeg.exists()) {
            // Multi-threaded delta partial: file is preallocated,
            // only the bitmap says what is actually downloaded.
            long adopted = deltaAdoptedBytes(delta, deltaSeg, dLen, dId);
            if (adopted >= 0) {
                got = adopted;
            } else {
                got = 0;
                dLen = -1;
                delta.delete();
                deltaState.delete();
                deltaSeg.delete();
            }
        }
        // 3.0.8: delta downloads multi-threaded like the full
        // package (see below), so it wins whenever it is
        // meaningfully smaller. The 3.0.5 rule skipped deltas
        // >75% for the full package, but measured 2026-12-17
        // the 75.4% delta single-stream took 2.92s median vs
        // 3.28s (6 conn) / 3.55s (8 conn) for the full package:
        // skipping it downloaded 33% more bytes over a capped
        // ~1.4MB/s pipe and felt slower. Only skip >95%, where
        // probe+apply overhead eats the saving, unless already
        // half downloaded.
        if (dLen > size * 19 / 20 && got < dLen / 2) {
            delta.delete();
            deltaState.delete();
            deltaSeg.delete();
            return null;
        }
        // Baseline identity: MD5 of the installed APK, computed
        // on a side thread (also warms it into page cache for
        // apply) in parallel with the delta connection instead
        // of serially before it. Joined before any use below.
        final File installedF = installed;
        Thread baseThread = new Thread(new Runnable() {
            public void run() {
                try {
                    deltaBaseMd5 = md5(installedF);
                } catch (Exception e) {
                    deltaBaseMd5 = null;
                }
            }
        });
        baseThread.start();
        if (got > 0) {
            try { baseThread.join(); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (got > 0 && ds != null && deltaBaseMd5 != null) {
            String bound = ds.getProperty("baseMd5", "");
            if (bound.length() > 0
                    && !bound.equalsIgnoreCase(deltaBaseMd5)) {
                // Delta partial was fetched against a different
                // installed build: discard, do not resume.
                got = 0;
                dLen = -1;
                delta.delete();
                deltaState.delete();
            }
        }
        boolean keepDelta = got > 0;
        boolean deltaComplete = dLen > 0 && got == dLen;
        try {
            progressCb = onProgress;
            progressMethod = null;
            totalBytes = size;
            doneBytes = Math.max(floor, deltaMapped(size, got, dLen));
            lastReported = -1f;
            if (!genericMode) com.klmusic.app.klupd.resetProgress();
            report(0);
            // baseThread (baseline MD5) already warmed the
            // installed APK into page cache for apply.
            if (!deltaComplete) {
                // 3.0.8: multi-threaded delta download, same
                // segmented engine as the full package. The old
                // single-stream delta was the speed regression:
                // at 75-82% of full size it still beat the full
                // download on bytes, but one connection left the
                // capped pipe underfilled at head/tail.
                if (dLen <= 0) {
                    // Probe total length (also confirms Range).
                    // 3.0.56: if the origin line fails, try the
                    // other mirror lines before giving up on
                    // delta; downloadMulti re-probes and spreads
                    // the actual delta download across lines.
                    dLen = -1;
                    java.util.List<String> dcands =
                            mirrorCandidates(dUrl);
                    for (int di = 0; di < dcands.size()
                            && dLen <= 0; di++) {
                        HttpURLConnection c = null;
                        try {
                            c = open(dcands.get(di), "bytes=0-0",
                                    di == 0 ? 15000 : 3000,
                                    di == 0 ? 60000 : 3000);
                            if (c.getResponseCode() == 206) {
                                dLen = contentRangeField(c.getHeaderField(
                                        "Content-Range"), true);
                                InputStream pin = c.getInputStream();
                                byte[] pb = new byte[64];
                                while (pin.read(pb) > 0) {}
                                pin.close();
                            }
                        } catch (Throwable t) {
                            if (cancelledNow()) throw new IllegalStateException(
                                    "已取消下载");
                        } finally {
                            if (c != null) {
                                c.disconnect();
                                unregisterConn(c);
                            }
                        }
                    }
                    if (dLen <= 0) {
                        keepDelta = false;
                        return null; // no delta anywhere: full
                    }
                    if (dLen <= 0 || dLen >= size) {
                        keepDelta = false;
                        return null;
                    }
                    if (dLen > size * 19 / 20 && got < dLen / 2) {
                        keepDelta = false;
                        return null;
                    }
                }
                try { baseThread.join(); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                saveDeltaState(deltaState, dId, dLen);
                if (got > 0 && !deltaSeg.exists()) {
                    // Seed the bitmap from a single-stream prefix
                    // left by an older build so those bytes are
                    // adopted, not re-downloaded.
                    int dThreads = (int) Math.min(MAX_THREADS,
                            dLen / MIN_SEGMENT);
                    if (dThreads < 2) dThreads = 2;
                    long dSegLen = (dLen + dThreads - 1) / dThreads;
                    ChunkMap dMap = buildChunkMap(dLen, dThreads,
                            dSegLen);
                    boolean[] dDone = new boolean[dMap.total];
                    long[] prefixes = new long[dThreads];
                    for (int i = 0; i < dThreads; i++) {
                        long segStart = i * dSegLen;
                        long max = Math.min(dSegLen, dLen - segStart);
                        prefixes[i] = Math.max(0,
                                Math.min(got - segStart, max));
                    }
                    applyPrefixes(dDone, dMap, prefixes);
                    saveStateMulti(deltaSeg, dLen, dThreads, dSegLen,
                            dId, dMap, dDone);
                }
                // From here an interruption keeps the partial +
                // bitmap for resume.
                keepDelta = true;
                doneBytes = Math.max(floor,
                        deltaMapped(size, got, dLen));
                report(0);
                // Map delta bytes onto 0..70% of the bar:
                // downloadMulti counts raw adopted delta bytes in
                // doneBytes, so scale the denominator. The report
                // gate is monotonic, so the full-package floor
                // seeded above is never reported below.
                totalBytes = dLen * 10 / 7;
                try {
                    downloadMulti(dUrl, delta, deltaSeg, dLen, dId);
                } catch (IllegalStateException e) {
                    if (e.getMessage() != null
                            && e.getMessage().contains("已取消")) {
                        throw e;
                    }
                    // range-not-honored / definitive HTTP: delta
                    // route is dead, caller falls back to full.
                    keepDelta = false;
                    return null;
                } finally {
                    totalBytes = size;
                }
                doneBytes = size * 7 / 10;
                report(0);
                deltaComplete = true;
            }
            try { baseThread.join(); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            // MD5 is computed during apply; no second full read.
            String appliedMd5;
            try {
                appliedMd5 = applyDelta(installed, delta, tmp, size, true);
            } catch (IOException e) {
                keepDelta = false; // bad delta: definitive, do not resume
                throw e;
            }
            // Cancel during apply keeps the complete delta for retry.
            if (tmp.length() != size) {
                keepDelta = false;
                return null;
            }
            String appliedHash = expectedMd5 != null
                    && expectedMd5.length() == 64
                    ? hashOf(tmp, expectedMd5) : appliedMd5;
            if (!hasMd5 || !appliedHash.equalsIgnoreCase(expectedMd5)) {
                keepDelta = false;
                return null;
            }
            if (target.exists()) target.delete();
            if (!tmp.renameTo(target)) {
                keepDelta = false;
                return null;
            }
            state.delete();
            keepDelta = false;
            doneBytes = size;
            lastReported = -1f;
            report(0);
            return target;
        } finally {
            if (!keepDelta) {
                delta.delete();
                deltaState.delete();
                deltaSeg.delete();
            }
            tmp.delete();
            progressCb = null;
            progressMethod = null;
        }
    }

    /** KLDELTA1: magic(8) fromSize(i64) toSize(i64), then ops:
     *  0=end, 1=copy(offset i64, len i32), 2=insert(len i32, bytes). */
    private static String applyDelta(File base, File delta, File outFile,
                                   long expectedSize, boolean progress)
            throws IOException {
        // Buffered both sides + 256KB buffer: previously an
        // unbuffered DataInputStream/FileOutputStream turned every
        // op header and small copy into raw syscalls -- the slow
        // tail after the delta itself had downloaded fast.
        DataInputStream in = new DataInputStream(new BufferedInputStream(
                new FileInputStream(delta), 262144));
        RandomAccessFile raf = new RandomAccessFile(base, "r");
        BufferedOutputStream out = new BufferedOutputStream(
                new FileOutputStream(outFile), 262144);
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("MD5");
        } catch (Exception e) {
            throw new IOException(String.valueOf(e));
        }
        try {
            byte[] magic = new byte[8];
            in.readFully(magic);
            if (!"KLDELTA1".equals(new String(magic, "US-ASCII"))) {
                throw new IOException("bad delta magic");
            }
            long fromSize = in.readLong();
            long toSize = in.readLong();
            if (fromSize != base.length() || toSize != expectedSize) {
                throw new IOException("delta base/target mismatch");
            }
            byte[] buf = new byte[262144];
            long written = 0;
            while (true) {
                checkCancel();
                int op = in.read();
                if (op < 0) throw new EOFException("delta truncated");
                if (op == 0) break;
                if (op == 1) {
                    long off = in.readLong();
                    int len = in.readInt();
                    if (off < 0 || len < 0 || off + len > fromSize) {
                        throw new IOException("delta copy out of range");
                    }
                    raf.seek(off);
                    int remain = len;
                    while (remain > 0) {
                        int n = raf.read(buf, 0, Math.min(buf.length, remain));
                        if (n <= 0) throw new EOFException("base truncated");
                        out.write(buf, 0, n);
                        md.update(buf, 0, n);
                        remain -= n;
                        written += n;
                        if (progress && toSize > 0) {
                            doneBytes = toSize * 7 / 10
                                    + written * (toSize * 3 / 10) / toSize;
                            report(0);
                        }
                    }
                } else if (op == 2) {
                    int len = in.readInt();
                    if (len < 0) throw new IOException("delta insert len");
                    int remain = len;
                    while (remain > 0) {
                        int n = in.read(buf, 0, Math.min(buf.length, remain));
                        if (n <= 0) throw new EOFException("delta truncated");
                        out.write(buf, 0, n);
                        md.update(buf, 0, n);
                        remain -= n;
                        written += n;
                        if (progress && toSize > 0) {
                            doneBytes = toSize * 7 / 10
                                    + written * (toSize * 3 / 10) / toSize;
                            report(0);
                        }
                    }
                } else {
                    throw new IOException("bad delta op " + op);
                }
                if (written > toSize) throw new IOException("delta overflow");
            }
            if (written != toSize) throw new IOException("delta size mismatch");
            out.flush();
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) {
                sb.append(String.format("%02x", d[i] & 0xff));
            }
            return sb.toString();
        } finally {
            out.close();
            raf.close();
            in.close();
        }
    }

    /** True if server honours Range for this URL. HTTP errors throw
     *  (4xx non-retryable via wrapper filter, 5xx retryable). */
    private static boolean probeRange(String url, long size) throws IOException {
        HttpURLConnection c = open(url, "bytes=0-0");
        try {
            int code = c.getResponseCode();
            if (code == 206) {
                checkRange(c, 0, 0, size);
                return true;
            }
            if (code == 200) return false;
            throw new IllegalStateException("下载失败（HTTP " + code + "）");
        } finally {
            c.disconnect();
            unregisterConn(c);
        }
    }

    private static void downloadSingle(String url, File target, File state,
                                       long size, String id)
            throws IOException {
        long resume = 0;
        if (target.exists() && id.equals(readStateId(state))) {
            long len = target.length();
            if (len > 0 && (size <= 0 || len < size)) resume = len;
        }
        if (resume == 0 && target.exists() && target.length() > 0
                && !id.equals(readStateId(state))) {
            // Partial of a different package: never adopt its prefix.
            target.delete();
        }
        // Bind the breakpoint to this package before writing bytes,
        // so an interrupted single-stream download can resume and a
        // different package cannot adopt it.
        saveState(state, size, 1, size, new long[]{resume}, id);
        HttpURLConnection c = open(url,
                resume > 0 ? "bytes=" + resume + "-" : null);
        try {
            int code = c.getResponseCode();
            if (code != 200 && code != 206) {
                throw new IllegalStateException("下载失败（HTTP " + code + "）");
            }
            boolean append = resume > 0 && code == 206;
            if (append) checkRange(c, resume, -1, size);
            if (!append && resume > 0) {
                // Server ignored Range: the file restarts from zero,
                // so force the bar (dialog + notification) back to
                // the true 0 instead of pinning it at the seed.
                resume = 0;
                lastReported = -1f;
                if (!genericMode) com.klmusic.app.klupd.resetProgress();
            }
            doneBytes = resume;
            report(0);
            InputStream in = c.getInputStream();
            FileOutputStream out = new FileOutputStream(target, append);
            try {
                byte[] buf = new byte[65536];
                int n;
                while (true) {
                    checkCancel();
                    if (size > 0 && doneBytes >= size) break;
                    n = in.read(buf);
                    if (n <= 0) break;
                    out.write(buf, 0, n);
                    report(n);
                }
            } finally {
                out.close();
                in.close();
            }
        } finally {
            c.disconnect();
            unregisterConn(c);
        }
        if (size > 0 && doneBytes < size) {
            throw new IOException("download incomplete, resume retry");
        }
    }

    // ---- 3.0.4 redundant-backup multi download ----
    // Segment layout is unchanged (up to 6 segments, same segLen
    // derivation, so old breakpoints keep their meaning), but each
    // segment is cut into 256KB chunks tracked by a bitmap in the
    // .seg sidecar (v=2, bits=hex, chunk index i = byte i/8 bit
    // i%8, segment-major order). seg0..segN are still written, as
    // the contiguous done prefix of each segment, so an older
    // build reading a v2 state resumes from a safe prefix (it
    // re-downloads adopted chunks past the first hole) and this
    // build reading an old state converts each segDone prefix to
    // whole chunks (rounding down <1 chunk per segment).
    //
    // segments+2 workers (8 at full size) claim unclaimed chunks.
    // A claim is a run of up to RUN_CHUNKS contiguous unclaimed
    // chunks inside one segment, streamed over ONE Range request
    // (per-chunk requests would pay a full RTT per 256KB on the
    // high-latency origin); each chunk is buffered in memory and
    // adopted (written + bitmap + progress) as it completes, so
    // a failed run loses at most the partial chunk. When no
    // unclaimed chunk remains, idle workers hedge: duplicate the
    // longest in-flight chunk (or, if all in-flight chunks are
    // already hedged, the oldest claimed-but-queued chunk of a
    // slow run) into memory. First copy to finish is adopted;
    // the later copy is compared against the file and discarded
    // without counting progress again. A mismatch un-marks the
    // chunk and requeues it (neither copy is trusted).
    //
    // A single chunk failure (network, 429/5xx, bad Content-Range,
    // short body) only releases that chunk for another worker,
    // with backoff, up to MAX_CHUNK_ATTEMPTS; only range-not-
    // honored (200), a definitive HTTP error, exhausted chunk
    // attempts, or user cancel stop the whole download.
    private static final int REDUNDANT_WORKERS = 2;
    private static final int CHUNK_BYTES = 64 * 1024; // 3.0.5: finer head/tail granularity
    private static final int RUN_CHUNKS = 8; // 512KB per Range run, same as before
    private static final long HEDGE_MIN_AGE_MS = 1000L; // 3.0.8: a hedge pays ~0.7s TTFB for 64KB; only duplicate a chunk in flight far beyond its ~0.3s expected time
    private static final long QUEUED_HEDGE_MIN_AGE_MS = 3000L; // 3.0.8: queued chunks in a normal 512KB run age up to ~2.2s; 700ms duplicated healthy runs and stole shared bandwidth
    private static final int MAX_CHUNK_ATTEMPTS = 5;
    private static final long SAVE_EVERY_BYTES = 1048576L;

    /** Chunk geometry: segment-major, chunks never cross a
     *  segment boundary (last chunk of a segment may be short). */
    private static final class ChunkMap {
        int[] seg;
        long[] start;
        int[] len;
        int total;
    }

    private static ChunkMap buildChunkMap(long size, int threads,
                                          long segLen) {
        int total = 0;
        for (int i = 0; i < threads; i++) {
            long segActual = Math.min(segLen, size - i * segLen);
            if (segActual > 0)
                total += (int) ((segActual + CHUNK_BYTES - 1) / CHUNK_BYTES);
        }
        ChunkMap map = new ChunkMap();
        map.seg = new int[total];
        map.start = new long[total];
        map.len = new int[total];
        map.total = total;
        int idx = 0;
        for (int i = 0; i < threads; i++) {
            long segStart = i * segLen;
            long segActual = Math.min(segLen, size - segStart);
            for (long off = 0; off < segActual; off += CHUNK_BYTES) {
                map.seg[idx] = i;
                map.start[idx] = segStart + off;
                map.len[idx] = (int) Math.min(CHUNK_BYTES, segActual - off);
                idx++;
            }
        }
        return map;
    }

    private static long adoptedBytes(boolean[] done, ChunkMap map) {
        long sum = 0;
        for (int i = 0; i < map.total; i++) if (done[i]) sum += map.len[i];
        return sum;
    }

    /** Bitmap from a layout+identity-matched state: v2 bits when
     *  valid, else old segDone prefixes rounded down to chunks.
     *  Throws NumberFormatException on a corrupt seg field, like
     *  the old parser, so callers fall back to the prefix rule. */
    private static boolean[] loadBitmap(Properties p, ChunkMap map,
                                        int threads) {
        boolean[] done = new boolean[map.total];
        String bits = p.getProperty("bits", "");
        if ("2".equals(p.getProperty("v", ""))
                && String.valueOf(CHUNK_BYTES).equals(p.getProperty("chunk", ""))
                && String.valueOf(map.total).equals(p.getProperty("chunks", ""))
                && bits.length() == ((map.total + 7) / 8) * 2) {
            try {
                for (int i = 0; i < map.total; i++) {
                    int b = Integer.parseInt(
                            bits.substring((i / 8) * 2, (i / 8) * 2 + 2), 16);
                    done[i] = (b & (1 << (i % 8))) != 0;
                }
                return done;
            } catch (NumberFormatException e) {
                // corrupt bits: fall through to seg prefixes
                for (int i = 0; i < map.total; i++) done[i] = false;
            }
        }
        long[] prefix = new long[threads];
        for (int i = 0; i < threads; i++)
            prefix[i] = Long.parseLong(p.getProperty("seg" + i, "0"));
        applyPrefixes(done, map, prefix);
        return done;
    }

    /** Mark every chunk fully inside its segment's done prefix. */
    private static void applyPrefixes(boolean[] done, ChunkMap map,
                                      long[] prefix) {
        long[] segStart = new long[prefix.length];
        for (int i = 0; i < map.total; i++) {
            int s = map.seg[i];
            if (i == 0 || map.seg[i - 1] != s) segStart[s] = map.start[i];
            long chunkEndInSeg = map.start[i] - segStart[s] + map.len[i];
            if (chunkEndInSeg <= prefix[s]) done[i] = true;
        }
    }

    /** Contiguous done prefix per segment, for seg0..segN. */
    private static long[] segPrefixes(boolean[] done, ChunkMap map,
                                      int threads) {
        long[] prefix = new long[threads];
        boolean[] broken = new boolean[threads];
        for (int i = 0; i < map.total; i++) {
            int s = map.seg[i];
            if (broken[s]) continue;
            if (done[i]) prefix[s] += map.len[i];
            else broken[s] = true;
        }
        return prefix;
    }

    private static String bitsHex(boolean[] done, int total) {
        StringBuilder sb = new StringBuilder();
        for (int byteIdx = 0; byteIdx * 8 < total; byteIdx++) {
            int b = 0;
            for (int bit = 0; bit < 8; bit++) {
                int i = byteIdx * 8 + bit;
                if (i < total && done[i]) b |= 1 << bit;
            }
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    /** Shared state of one downloadMulti attempt. Chunk states:
     *  0 unclaimed, 1 claimed-queued (in a run, not yet receiving),
     *  2 in-flight (owner receiving it now), 3 done. hedged[i]
     *  means a duplicate copy is also being fetched. All chunk
     *  fields and raf access are guarded by lock; state-file
     *  saves are serialized by saveLock (lock order saveLock ->
     *  lock, never the reverse). */
    private static final class Multi {
        String url;
        String id;
        File state;
        long size;
        int threads;
        long segLen;
        ChunkMap map;
        final Object lock = new Object();
        final Object saveLock = new Object();
        byte[] st;
        int[] owner;
        boolean[] hedged;
        int[] fails;
        long[] claimMs;
        long[] flightMs;
        int doneCount;
        long adopted;
        long lastSaved;
        final AtomicBoolean stop = new AtomicBoolean(false);
        final AtomicBoolean saveQueued = new AtomicBoolean(false);
        volatile boolean closed;
        IOException failure;
        IllegalStateException httpFailure;
        RandomAccessFile raf;
        // 3.0.56 mirror lines, guarded by lock
        String[] lineUrls;
        double[] lineWeights;
        long[] lineDeadUntil;
        int[] lineInFlight;
        int lineSeq;
        int maxAttempts;
        int activeWorkers;
        int perLineMax;
        int runChunks;
    }

    /** Pick a mirror line for one run, weighted by probed
     *  speed, skipping cooled-down lines and lines already at
     *  PER_LINE_MAX concurrent runs. Returns -2 when every
     *  live line is at cap (caller waits briefly). If every
     *  line is cooled down, revives the earliest-expiring one
     *  instead of stalling -- chunk attempts bound the total. */
    private static int pickLine(Multi m) {
        synchronized (m.lock) {
            long now = System.currentTimeMillis();
            double totalW = 0;
            int earliest = -1;
            long earliestUntil = Long.MAX_VALUE;
            boolean anyCapped = false;
            for (int i = 0; i < m.lineUrls.length; i++) {
                if (m.lineDeadUntil[i] > now) {
                    if (m.lineDeadUntil[i] < earliestUntil) {
                        earliestUntil = m.lineDeadUntil[i];
                        earliest = i;
                    }
                    continue;
                }
                if (m.lineInFlight[i] >= m.perLineMax) {
                    anyCapped = true;
                    continue;
                }
                totalW += m.lineWeights[i];
            }
            if (totalW <= 0) {
                if (anyCapped) return -2;
                int i = earliest >= 0 ? earliest : 0;
                m.lineDeadUntil[i] = 0;
                m.lineInFlight[i]++;
                return i;
            }
            m.lineSeq++;
            double r = ((m.lineSeq * 0.6180339887) % 1.0) * totalW;
            for (int i = 0; i < m.lineUrls.length; i++) {
                if (m.lineDeadUntil[i] > now
                        || m.lineInFlight[i] >= m.perLineMax)
                    continue;
                r -= m.lineWeights[i];
                if (r <= 0) {
                    m.lineInFlight[i]++;
                    return i;
                }
            }
            for (int i = m.lineUrls.length - 1; i >= 0; i--) {
                if (m.lineDeadUntil[i] <= now
                        && m.lineInFlight[i] < m.perLineMax) {
                    m.lineInFlight[i]++;
                    return i;
                }
            }
            return -2;
        }
    }

    private static void releaseLine(Multi m, int idx, long deadMs) {
        if (idx < 0) return;
        synchronized (m.lock) {
            if (m.lineInFlight[idx] > 0) m.lineInFlight[idx]--;
            if (deadMs > 0)
                m.lineDeadUntil[idx] =
                        System.currentTimeMillis() + deadMs;
        }
    }

    private static void globalFail(Multi m, IOException io,
                                   IllegalStateException http) {
        synchronized (m.lock) {
            if (http != null && m.httpFailure == null) m.httpFailure = http;
            if (io != null && m.failure == null) m.failure = io;
        }
        if (m.stop.compareAndSet(false, true)) {
            disconnectAll();
        }
    }

    private static boolean isComplete(Multi m) {
        synchronized (m.lock) { return m.doneCount >= m.map.total; }
    }

    private static void globalCancel(Multi m) {
        globalFail(m, null, new IllegalStateException("已取消下载"));
    }

    /** Claim work for a worker. Returns null = wait (nothing
     *  claimable/hedgeable yet), empty = all done, else a run of
     *  chunk indices (hedgeOut[0] true = single duplicate chunk). */
    private static int[] claim(Multi m, int wid, boolean[] hedgeOut) {
        hedgeOut[0] = false;
        synchronized (m.lock) {
            if (m.doneCount >= m.map.total) return new int[0];
            long now = System.currentTimeMillis();
            // 3.0.8: redundant workers (wid >= threads) are true
            // standby. Measured: 6 active connections median
            // 3.28s vs 8 active 3.55s on the capped pipe, so
            // they do not claim fresh runs; they take over a
            // chunk that already failed once, or hedge below.
            boolean redundant = wid >= m.activeWorkers;
            for (int i = 0; i < m.map.total; i++) {
                if (m.st[i] != 0) continue;
                if (redundant) {
                    if (m.fails[i] == 0) continue;
                    m.st[i] = 1;
                    m.owner[i] = wid;
                    m.claimMs[i] = now;
                    return new int[]{i};
                }
                int seg = m.map.seg[i];
                int end = i;
                while (end + 1 < m.map.total
                        && end + 1 - i < m.runChunks
                        && m.st[end + 1] == 0
                        && m.map.seg[end + 1] == seg) {
                    end++;
                }
                int[] run = new int[end - i + 1];
                for (int j = i; j <= end; j++) {
                    m.st[j] = 1;
                    m.owner[j] = wid;
                    m.claimMs[j] = now;
                    run[j - i] = j;
                }
                return run;
            }
            // No unclaimed chunk: hedge the longest in-flight
            // chunk that has no duplicate yet. Near the very end
            // (<=2 chunks left) hedge immediately -- idle workers
            // have nothing better to do and tail latency is the
            // whole point; otherwise wait for the chunk to prove
            // itself slow, so duplicates are not sprayed at chunks
            // that are about to finish anyway.
            boolean tail = m.map.total - m.doneCount <= 2; // 3.0.8: last 2 chunks hedge at once; wider tail hedging sprayed duplicate connections at chunks about to finish
            int best = -1;
            long bestAge = -1;
            for (int i = 0; i < m.map.total; i++) {
                if (m.st[i] == 2 && !m.hedged[i]) {
                    long age = now - m.flightMs[i];
                    if (age > bestAge) { bestAge = age; best = i; }
                }
            }
            if (best >= 0 && (tail || bestAge >= HEDGE_MIN_AGE_MS)) {
                m.hedged[best] = true;
                hedgeOut[0] = true;
                return new int[]{best};
            }
            if (best >= 0) return null; // in-flight, not slow yet
            // Every in-flight chunk already hedged (or none): take
            // over the oldest claimed-but-queued chunk of a slow
            // run, so a stalled owner cannot pin its whole run
            // until the 60s read timeout.
            best = -1;
            bestAge = -1;
            for (int i = 0; i < m.map.total; i++) {
                if (m.st[i] == 1 && !m.hedged[i]) {
                    long age = now - m.claimMs[i];
                    if (age > bestAge) { bestAge = age; best = i; }
                }
            }
            if (best >= 0 && (tail || bestAge >= QUEUED_HEDGE_MIN_AGE_MS)) {
                m.hedged[best] = true;
                hedgeOut[0] = true;
                return new int[]{best};
            }
            return null;
        }
    }

    /** Adopt a fully received chunk. Returns 0 = adopted now
     *  (written, marked, progress counted), 1 = duplicate of an
     *  already-adopted chunk, verified identical and discarded
     *  (no progress), 2 = duplicate disagrees with the adopted
     *  copy: chunk un-marked and requeued, progress backed out.
     *  Throws IOException only when writing a fresh adoption
     *  fails (chunk left un-marked for retry). */
    private static int adopt(Multi m, int wid, int chunk, byte[] buf,
                             int len) throws IOException {
        int result;
        boolean exhausted = false;
        boolean complete = false;
        synchronized (m.lock) {
            if (m.st[chunk] != 3) {
                m.raf.seek(m.map.start[chunk]);
                m.raf.write(buf, 0, len);
                m.st[chunk] = 3;
                m.owner[chunk] = -1;
                m.doneCount++;
                m.adopted += len;
                complete = m.doneCount >= m.map.total;
                result = 0;
            } else {
                boolean same = true;
                try {
                    byte[] onDisk = new byte[len];
                    m.raf.seek(m.map.start[chunk]);
                    m.raf.readFully(onDisk);
                    for (int i = 0; i < len; i++) {
                        if (onDisk[i] != buf[i]) { same = false; break; }
                    }
                } catch (IOException e) {
                    // Cannot verify (disk read error): keep the
                    // adopted copy; final MD5 still gates success.
                    same = true;
                }
                if (m.owner[chunk] == wid) m.owner[chunk] = -1;
                if (same) {
                    result = 1;
                } else {
                    m.st[chunk] = 0;
                    m.owner[chunk] = -1;
                    m.hedged[chunk] = false;
                    m.doneCount--;
                    m.adopted -= len;
                    m.fails[chunk]++;
                    exhausted = m.fails[chunk] >= m.maxAttempts;
                    result = 2;
                }
            }
        }
        if (result == 0) {
            report(len);
            if (complete) {
                // Every chunk adopted: remaining workers only
                // hold duplicate copies. Disconnect them so the
                // join below does not wait out the slowest
                // straggler the hedge just beat.
                disconnectAll();
            }
        }
        if (result == 2) {
            report(-len);
            if (exhausted) {
                globalFail(m, new IOException(
                        "chunk verification failed repeatedly, resume retry"),
                        null);
            }
        }
        return result;
    }

    /** Release this worker's not-yet-done chunks of a run from
     *  fromIdx on. A chunk with a hedge copy in flight becomes
     *  an orphan (state 1, no owner): the hedge may still adopt
     *  it, and if the hedge fails it is freed then. Chunks owned
     *  by another worker (re-claimed after a mismatch un-mark)
     *  are never touched. */
    private static void releaseRun(Multi m, int wid, int[] run,
                                   int fromIdx) {
        synchronized (m.lock) {
            for (int j = fromIdx; j < run.length; j++) {
                int chunk = run[j];
                if (m.owner[chunk] != wid || m.st[chunk] == 3) continue;
                m.owner[chunk] = -1;
                m.st[chunk] = m.hedged[chunk] ? (byte) 1 : (byte) 0;
            }
        }
    }

    /** Record a failed attempt on a chunk (its run claims must
     *  already be released). Returns backoff ms before this
     *  worker claims again, or -1 when attempts are exhausted
     *  with no other copy in flight and the download must stop
     *  (outer retry resumes from the bitmap). If another copy
     *  is still in flight, exhaustion is deferred to its
     *  outcome instead of killing a chunk that may succeed. */
    private static long chunkFailed(Multi m, int chunk, boolean hedge) {
        synchronized (m.lock) {
            m.fails[chunk]++;
            if (hedge) {
                m.hedged[chunk] = false;
                if (m.st[chunk] == 1 && m.owner[chunk] == -1)
                    m.st[chunk] = 0; // orphan nobody else will fetch
            }
            if (m.st[chunk] == 0 && m.fails[chunk] >= m.maxAttempts)
                return -1;
            long backoff = 250L * m.fails[chunk];
            return backoff > 2000L ? 2000L : backoff;
        }
    }

    /** Persist the bitmap (fsync inside saveStateMulti) when at
     *  least SAVE_EVERY_BYTES were adopted since the last save,
     *  or when forced. Data file is synced first so a persisted
     *  bitmap never claims bytes a power loss could roll back. */
    private static void maybeSave(final Multi m, boolean force) {
        if (!force) {
            // 3.0.5: persist off the adopting worker. The fsync
            // pair (data + state) used to stall whichever worker
            // crossed each 1MB boundary, jittering head/tail.
            synchronized (m.lock) {
                if (m.adopted - m.lastSaved < SAVE_EVERY_BYTES) return;
            }
            if (!m.saveQueued.compareAndSet(false, true)) return;
            new Thread(new Runnable() {
                public void run() {
                    try { doSave(m, false); }
                    finally {
                        m.saveQueued.set(false);
                        maybeSave(m, false); // coalesced follow-up
                    }
                }
            }).start();
            return;
        }
        doSave(m, true);
    }

    private static void doSave(Multi m, boolean force) {
        synchronized (m.saveLock) {
            if (m.closed) return;
            boolean[] snapshot;
            long adopted;
            boolean needSync;
            synchronized (m.lock) {
                if (!force && m.adopted - m.lastSaved < SAVE_EVERY_BYTES)
                    return;
                snapshot = new boolean[m.map.total];
                for (int i = 0; i < m.map.total; i++)
                    snapshot[i] = m.st[i] == 3;
                adopted = m.adopted;
                needSync = adopted > m.lastSaved;
            }
            // Skip the data fsync when no new bytes were adopted
            // since the last save (initial identity bind, resumed
            // state): those bytes were synced when first saved.
            if (needSync) {
                try { m.raf.getFD().sync(); } catch (Exception e) {}
            }
            saveStateMulti(m.state, m.size, m.threads, m.segLen, m.id,
                    m.map, snapshot);
            synchronized (m.lock) {
                if (adopted > m.lastSaved) m.lastSaved = adopted;
            }
        }
    }

    /** Sleep in slices so cancel/stop stay responsive. Returns
     *  false when the worker should exit (stop or cancelled;
     *  cancel is recorded as the global failure). */
    private static boolean sleepResponsive(Multi m, long ms) {
        long end = System.currentTimeMillis() + ms;
        while (true) {
            if (m.stop.get()) return false;
            if (cancelledNow()) {
                globalCancel(m);
                return false;
            }
            long left = end - System.currentTimeMillis();
            if (left <= 0) return true;
            try {
                Thread.sleep(Math.min(left, 100L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** Fetch one claimed run (or one hedge chunk). Returns
     *  backoff ms for the worker loop; global failures (range-
     *  not-honored, definitive HTTP, cancel, exhausted chunk)
     *  are recorded via globalFail and stop the attempt. */
    private static long fetchRun(Multi m, int wid, int[] run,
                                 boolean hedge) {
        int first = run[0];
        int last = run[run.length - 1];
        long rangeStart = m.map.start[first];
        long rangeEnd = m.map.start[last] + m.map.len[last] - 1;
        long rangeLen = rangeEnd - rangeStart + 1;
        int cur = first;
        int curIdx = 0;
        HttpURLConnection c = null;
        InputStream in = null;
        boolean reusable = false;
        int lineIdx = -1;
        long lineDeadMs = 0;
        try {
            if (m.stop.get()) {
                releaseRun(m, wid, run, 0);
                if (hedge) chunkFailed(m, first, true);
                return 0;
            }
            checkCancel();
            // 3.0.56: each run rides one mirror line, weighted
            // by probed speed; failures cool that line down and
            // the chunk is retried on another line.
            while ((lineIdx = pickLine(m)) == -2) {
                if (m.stop.get() || cancelledNow()) {
                    releaseRun(m, wid, run, 0);
                    if (hedge) chunkFailed(m, first, true);
                    if (cancelledNow()) globalCancel(m);
                    return 0;
                }
                if (!sleepResponsive(m, 100L)) {
                    releaseRun(m, wid, run, 0);
                    if (hedge) chunkFailed(m, first, true);
                    return 0;
                }
            }
            c = open(m.lineUrls[lineIdx],
                    "bytes=" + rangeStart + "-" + rangeEnd);
            int code = c.getResponseCode();
            if (cancelledNow()) {
                releaseRun(m, wid, run, 0);
                if (hedge) chunkFailed(m, first, true);
                globalCancel(m);
                return 0;
            }
            if (code == 200) {
                releaseRun(m, wid, run, 0);
                lineDeadMs = 600000L;
                if (m.lineUrls.length > 1) {
                    // One mirror ignores Range: cool it down and
                    // retry the chunk on another line instead of
                    // abandoning multi-mirror for single-stream.
                    long backoff = chunkFailed(m, first, hedge);
                    if (backoff < 0) {
                        globalFail(m, new IOException(
                                "下载失败（HTTP 200），resume retry"),
                                null);
                        return 0;
                    }
                    return backoff;
                }
                // Server ignores Range: same global fallback to
                // single-stream as before, before any write.
                globalFail(m, null,
                        new IllegalStateException("range-not-honored"));
                return 0;
            }
            if (code != 206) {
                releaseRun(m, wid, run, 0);
                // code<=0: response never arrived (disconnect race
                // / stale pooled connection), retryable like 5xx.
                if (code <= 0 || code == 429 || code >= 500) {
                    lineDeadMs = code == 429 ? 60000L : 30000L;
                    long backoff = chunkFailed(m, first, hedge);
                    if (backoff < 0) {
                        globalFail(m, new IOException("下载失败（HTTP "
                                + code + "），resume retry"), null);
                        return 0;
                    }
                    return backoff;
                }
                lineDeadMs = 600000L;
                if (m.lineUrls.length > 1) {
                    // Definitive error on one mirror (404 stale
                    // cache, 403 guard): not global any more.
                    long backoff = chunkFailed(m, first, hedge);
                    if (backoff < 0) {
                        globalFail(m, new IOException("下载失败（HTTP "
                                + code + "），resume retry"), null);
                        return 0;
                    }
                    return backoff;
                }
                globalFail(m, null, new IllegalStateException(
                        "下载失败（HTTP " + code + "）"));
                return 0;
            }
            checkRange(c, rangeStart, rangeEnd, m.size);
            in = c.getInputStream();
            byte[] buf = new byte[CHUNK_BYTES];
            for (int idx = 0; idx < run.length; idx++) {
                cur = run[idx];
                curIdx = idx;
                if (m.stop.get()) {
                    releaseRun(m, wid, run, idx);
                    if (hedge) chunkFailed(m, cur, true);
                    return 0;
                }
                checkCancel();
                if (!hedge) {
                    synchronized (m.lock) {
                        if (m.owner[cur] == wid && m.st[cur] == 1) {
                            m.st[cur] = 2;
                            m.flightMs[cur] = System.currentTimeMillis();
                        }
                    }
                }
                int len = m.map.len[cur];
                int got = 0;
                while (got < len) {
                    int n = in.read(buf, got, len - got);
                    if (n < 0) throw new IOException(
                            "download incomplete, resume retry");
                    got += n;
                }
                int res = adopt(m, wid, cur, buf, len);
                if (res != 0) {
                    // Hedge beat us (or copies disagree): abandon
                    // the rest of this run so its chunks can be
                    // claimed fresh instead of streaming through
                    // duplicates on a slow connection.
                    releaseRun(m, wid, run, idx + 1);
                    if (hedge) {
                        synchronized (m.lock) { m.hedged[cur] = false; }
                    }
                    return 0;
                }
                if (hedge) {
                    synchronized (m.lock) { m.hedged[cur] = false; }
                }
                maybeSave(m, false);
            }
            // Fully consumed exactly Content-Length bytes: close
            // the stream and let the connection return to the
            // pool instead of paying a new handshake per run.
            reusable = c.getContentLengthLong() == rangeLen;
            return 0;
        } catch (IllegalStateException e) {
            releaseRun(m, wid, run, curIdx);
            if (hedge) chunkFailed(m, cur, true);
            if (cancelledNow()
                    || (e.getMessage() != null
                        && e.getMessage().contains("已取消"))) {
                globalCancel(m);
            } else if (!m.stop.get()) {
                globalFail(m, null, e);
            }
            return 0;
        } catch (IOException e) {
            releaseRun(m, wid, run, curIdx);
            if (m.stop.get()) {
                if (hedge) chunkFailed(m, cur, true);
                return 0; // sibling global failure disconnected us
            }
            if (cancelledNow()) {
                if (hedge) chunkFailed(m, cur, true);
                globalCancel(m);
                return 0;
            }
            if (isComplete(m)) return 0; // duplicate woken by completion
            lineDeadMs = 30000L; // dead/slow line: cool down, retry elsewhere
            long backoff = chunkFailed(m, cur, hedge);
            if (backoff < 0) {
                globalFail(m, e, null);
                return 0;
            }
            return backoff;
        } catch (RuntimeException e) {
            // e.g. disconnect racing getResponseCode inside the
            // HTTP stack. A worker must never die silently: its
            // claimed chunks would pin the rest in claim-wait
            // forever. Treat like a chunk network failure.
            releaseRun(m, wid, run, curIdx);
            if (m.stop.get()) {
                if (hedge) chunkFailed(m, cur, true);
                return 0;
            }
            if (cancelledNow()) {
                if (hedge) chunkFailed(m, cur, true);
                globalCancel(m);
                return 0;
            }
            if (isComplete(m)) return 0; // duplicate woken by completion
            lineDeadMs = 30000L; // dead/slow line: cool down, retry elsewhere
            long backoff = chunkFailed(m, cur, hedge);
            if (backoff < 0) {
                globalFail(m, new IOException(String.valueOf(e)), null);
                return 0;
            }
            return backoff;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            if (c != null) {
                if (!reusable || m.stop.get()
                        || cancelledNow()) {
                    c.disconnect();
                }
                unregisterConn(c);
            }
            releaseLine(m, lineIdx, lineDeadMs);
        }
    }

    private static void downloadMulti(final String url, final File target,
                                      final File state, final long size,
                                      final String id)
            throws IOException {
        int threads = (int) Math.min(MAX_THREADS, size / MIN_SEGMENT);
        if (threads < 2) threads = 2;
        final long segLen = (size + threads - 1) / threads;
        final ChunkMap map = buildChunkMap(size, threads, segLen);
        boolean[] done = new boolean[map.total];

        // resume state: matching layout wins; else adopt old prefix
        boolean resumed = false;
        if (state.exists() && target.exists() && target.length() == size) {
            try {
                Properties p = new Properties();
                InputStream in = new FileInputStream(state);
                p.load(in);
                in.close();
                if (id.equals(p.getProperty("id", ""))
                        && Long.parseLong(p.getProperty("size", "0")) == size
                        && Integer.parseInt(p.getProperty("threads", "0")) == threads
                        && Long.parseLong(p.getProperty("segLen", "0")) == segLen) {
                    done = loadBitmap(p, map, threads);
                    resumed = true;
                }
            } catch (Exception e) {
                resumed = false;
                done = new boolean[map.total];
            }
        }
        if (!resumed) {
            // Adopt an old single-stream prefix only if it is bound
            // to this same package identity; a same-size partial of
            // another build must start from zero.
            long prefix = 0;
            if (target.exists() && id.equals(readStateId(state))) {
                long len = target.length();
                if (len > 0 && len < size) prefix = len;
            }
            long[] prefixes = new long[threads];
            for (int i = 0; i < threads; i++) {
                long start = i * segLen;
                long max = Math.min(segLen, size - start);
                prefixes[i] = Math.max(0, Math.min(prefix - start, max));
            }
            applyPrefixes(done, map, prefixes);
        }
        // 3.0.56: parallel mirror probe + weighted lines.
        // Skipped when <=1MB remains (probe would cost more
        // than it saves at the tail); original line only then.
        long remaining = size - adoptedBytes(done, map);
        java.util.List<Line> lines;
        if (remaining > 1048576L) {
            lines = probeLines(url, size);
        } else {
            lines = new java.util.ArrayList<Line>();
            Line only = new Line();
            only.url = url;
            only.score = 1.0;
            lines.add(only);
        }
        RandomAccessFile raf = new RandomAccessFile(target, "rw");
        if (!resumed) raf.setLength(size);

        final Multi m = new Multi();
        m.lineUrls = new String[lines.size()];
        m.lineWeights = new double[lines.size()];
        m.lineDeadUntil = new long[lines.size()];
        m.lineInFlight = new int[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            m.lineUrls[i] = lines.get(i).url;
            // Floor so a slow-but-live line still gets some
            // runs (true multi-line sharing, not winner-take-all).
            m.lineWeights[i] = Math.max(lines.get(i).score,
                    lines.get(0).score * 0.15);
        }
        m.maxAttempts = Math.max(MAX_CHUNK_ATTEMPTS,
                lines.size() * 2);
        boolean adminDl = false;
        try { adminDl = klchat.isAdminSync(); }
        catch (Throwable ignored) {}
        m.activeWorkers = adminDl ? ADMIN_ACTIVE_WORKERS : threads;
        m.perLineMax = adminDl ? ADMIN_PER_LINE_MAX : PER_LINE_MAX;
        m.runChunks = adminDl ? ADMIN_RUN_CHUNKS : RUN_CHUNKS;
        m.url = url;
        m.id = id;
        m.state = state;
        m.size = size;
        m.threads = threads;
        m.segLen = segLen;
        m.map = map;
        m.st = new byte[map.total];
        m.owner = new int[map.total];
        m.hedged = new boolean[map.total];
        m.fails = new int[map.total];
        m.claimMs = new long[map.total];
        m.flightMs = new long[map.total];
        m.raf = raf;
        for (int i = 0; i < map.total; i++) {
            m.owner[i] = -1;
            if (done[i]) {
                m.st[i] = 3;
                m.doneCount++;
                m.adopted += map.len[i];
            }
        }
        m.lastSaved = m.adopted;
        doneBytes = m.adopted;
        report(0);
        // Bind identity + bitmap before any byte moves (also
        // persists an old-prefix conversion immediately).
        maybeSave(m, true);

        int workers = m.activeWorkers + REDUNDANT_WORKERS;
        Thread[] pool = new Thread[workers];
        boolean interrupted = false;
        try {
            for (int i = 0; i < workers; i++) {
                final int wid = i;
                pool[i] = new Thread(new Runnable() {
                    public void run() {
                        boolean[] hedgeOut = new boolean[1];
                        try {
                        while (!m.stop.get()) {
                            if (cancelledNow()) {
                                globalCancel(m);
                                return;
                            }
                            int[] run = claim(m, wid, hedgeOut);
                            if (run != null && run.length == 0) return;
                            if (run == null) {
                                if (!sleepResponsive(m, 100L)) return;
                                continue;
                            }
                            long backoff = fetchRun(m, wid, run, hedgeOut[0]);
                            if (backoff > 0
                                    && !sleepResponsive(m, backoff)) {
                                return;
                            }
                        }
                        } catch (Throwable t) {
                            // Last resort: never leave sibling
                            // workers waiting on a dead worker's
                            // claims. Outer retry resumes.
                            if (!m.stop.get()
                                    && !cancelledNow()) {
                                globalFail(m, new IOException(
                                        "download worker failed: " + t),
                                        null);
                            }
                        }
                    }
                });
                pool[i].start();
            }
            // 3.0.83 stall watchdog: WiFi/mobile switch leaves
            // old sockets hanging (no bytes, no error) and the
            // update looked stuck. If no chunk lands for 10s,
            // disconnect every hung connection so workers fail
            // fast and re-claim on the new network; clear line
            // cooldowns + chunk fail counts (old-network verdicts
            // must not exhaust attempts on the new network).
            Thread watchdog = new Thread(new Runnable() {
                public void run() {
                    long lastAdopted = -1;
                    long lastProgressMs = System.currentTimeMillis();
                    while (!m.stop.get() && !m.closed
                            && !cancelledNow()) {
                        try { Thread.sleep(2000L); }
                        catch (InterruptedException e) { return; }
                        long adopted; boolean complete;
                        synchronized (m.lock) {
                            adopted = m.adopted;
                            complete = m.doneCount >= m.map.total;
                        }
                        if (complete) return;
                        long now = System.currentTimeMillis();
                        if (adopted != lastAdopted) {
                            lastAdopted = adopted;
                            lastProgressMs = now;
                            continue;
                        }
                        if (now - lastProgressMs >= 10000L) {
                            synchronized (m.lock) {
                                java.util.Arrays.fill(m.fails, 0);
                                java.util.Arrays.fill(
                                        m.lineDeadUntil, 0L);
                            }
                            disconnectAll();
                            lastProgressMs = now;
                        }
                    }
                }
            }, "kl-dl-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
            for (int i = 0; i < workers; i++) {
                boolean joined = false;
                while (!joined) {
                    try {
                        pool[i].join();
                        joined = true;
                    } catch (InterruptedException e) {
                        // Stop everyone and still wait for workers
                        // to exit, so an outer retry cannot overlap
                        // writers on the same file/state.
                        interrupted = true;
                        m.stop.set(true);
                        disconnectAll();
                    }
                }
            }
        } finally {
            // Complete: caller MD5-gates then deletes the state,
            // so a final fsync pair only delays the tail. On
            // failure/cancel the bitmap is persisted for resume.
            if (!isComplete(m)) maybeSave(m, true);
            m.closed = true;
            try { raf.close(); } catch (IOException ignored) {}
        }
        if (m.doneCount < map.total) {
            if (interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
            if (m.httpFailure != null) throw m.httpFailure;
            if (m.failure != null) throw m.failure;
            throw new IOException("download incomplete, resume retry");
        }
        // All chunks adopted: a cancel/failure recorded by a
        // duplicate worker racing completion does not undo a
        // finished download (MD5 in the caller still gates it).
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static String readStateId(File state) {
        if (state == null || !state.exists()) return null;
        InputStream in = null;
        try {
            Properties p = new Properties();
            in = new FileInputStream(state);
            p.load(in);
            return p.getProperty("id");
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        }
    }

    private static synchronized void saveState(File state, long size,
                                               int threads, long segLen,
                                               long[] segDone, String id) {
        Properties p = new Properties();
        p.setProperty("id", id == null ? "" : id);
        p.setProperty("size", String.valueOf(size));
        p.setProperty("threads", String.valueOf(threads));
        p.setProperty("segLen", String.valueOf(segLen));
        for (int i = 0; i < threads; i++) {
            p.setProperty("seg" + i, String.valueOf(segDone[i]));
        }
        writeStateFile(state, p);
    }

    /** 3.0.4 v2 state: same identity/layout fields and seg0..segN
     *  contiguous prefixes as the old format (downgrade-safe),
     *  plus v/chunk/chunks/bits describing the chunk bitmap. */
    private static synchronized void saveStateMulti(File state, long size,
                                                    int threads, long segLen,
                                                    String id, ChunkMap map,
                                                    boolean[] done) {
        Properties p = new Properties();
        p.setProperty("id", id == null ? "" : id);
        p.setProperty("size", String.valueOf(size));
        p.setProperty("threads", String.valueOf(threads));
        p.setProperty("segLen", String.valueOf(segLen));
        long[] prefix = segPrefixes(done, map, threads);
        for (int i = 0; i < threads; i++) {
            p.setProperty("seg" + i, String.valueOf(prefix[i]));
        }
        p.setProperty("v", "2");
        p.setProperty("chunk", String.valueOf(CHUNK_BYTES));
        p.setProperty("chunks", String.valueOf(map.total));
        p.setProperty("bits", bitsHex(done, map.total));
        writeStateFile(state, p);
    }

    /** tmp + fsync + rename, so a crash never leaves a torn
     *  state file claiming bytes that were not adopted. */
    private static void writeStateFile(File state, Properties p) {
        try {
            File tmp = new File(state.getPath() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                p.store(out, null);
                out.flush();
                out.getFD().sync(); // 3.0.3 item 32 fsync
            } finally {
                out.close();
            }
            if (!tmp.renameTo(state)) {
                state.delete();
                tmp.renameTo(state);
            }
        } catch (Exception e) {}
    }
}
