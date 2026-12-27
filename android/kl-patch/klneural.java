import android.content.Context;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.FloatBuffer;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 音质提升模型 (3.0.77): local neural bandwidth
 * extension, extreme-performance mode. NovaSR
 * (Apache-2.0, 16kHz->48kHz, ~24k params) on ONNX
 * Runtime 1.20.0 (MIT), arm64 pack downloaded on
 * demand (~6.6MB, SHA-256 pinned, not in APK).
 * Adapts all songs: any sample rate / mono / stereo /
 * bitrate / source. Only the generated >7.5kHz band
 * is mixed back (gain adapts to how much high band
 * the original already has), original audio below
 * that is untouched. Falls back to plain DSP when
 * the pack is absent/downloading/failed, with the
 * real state shown on the audio page. */
public final class klneural {
    public static final String PACK_URL =
        "https://klmusic.go.altare.global/apk/klneural-novasr-arm64.zip";
    public static final long PACK_BYTES = 6649454L;
    public static final String PACK_SHA256 =
        "63cb01abfe594fcebcc8907a49b8660bec4cb0dc8c7d96603f4327087a541195";
    private static volatile String state = "未下载";
    private static volatile boolean ready = false;
    private static volatile boolean busy = false;
    private static OrtEnvironment env;
    private static OrtSession session;
    private static volatile long lastInferMs = -1;
    private static volatile boolean failed = false;
    private static volatile long failedAt = 0L;
    private static volatile String lastError = "";
    public static boolean failed() { return failed; }
    public static String lastError() { return lastError; }
    /** Retry after failure: drop stale native copies so a
     *  half-copied .so from the failed attempt is recopied. */
    public static void retry(Context ctx) {
        if (ctx == null) return;
        try {
            File cache = new File(ctx.getCodeCacheDir(), "klneural");
            File[] fs = cache.listFiles();
            if (fs != null) for (File f : fs) {
                f.setWritable(true);
                if (f.getName().endsWith(".tmp")) f.delete();
            }
        } catch (Throwable ignored) {}
        failed = false; failedAt = 0L; lastError = "";
        slowBypass = false; slowStreak = 0; monoMode = true;
        resetEnhanceState();
        cleanCached = false;
        state = "未下载";
        ensure(ctx);
    }
    private static volatile boolean monoMode = true;
    // job11-task23: inference slower than realtime even in
    // mono-HF mode used to starve AudioTrack forever (the
    // watchdog only downgraded stereo->mono, never off):
    // every song stuttered and progress ran slow. After 3
    // consecutive over-budget blocks, bypass the model for
    // the rest of the session. The model page only offers
    // retry() when failed() is true, and slowBypass is not
    // a failure, so there is no in-app retry entry for it:
    // restarting the app is the only recovery until the
    // page grows one (out of scope here, UI untouched).
    private static volatile boolean slowBypass = false;
    private static int slowStreak = 0;
    public static boolean slowBypass() { return slowBypass; }

    private klneural() {}
    public static String state() {
        if (slowBypass)
            return "音质提升模型处理过慢，已自动停用，重启应用可重试";
        return ready ? ("音质提升模型已就绪"
                + (lastInferMs >= 0 ? "（推理" + lastInferMs + "ms/整块"
                + lastBlockMs + "ms"
                + (monoMode ? "，单声道高频" : "，双声道") + "）" : ""))
                : state;
    }
    public static boolean ready() { return ready; }

    private static File dir(Context c) {
        return new File(c.getFilesDir(), "klneural");
    }
    private static boolean packComplete(Context c) {
        return packClean(c);
    }
    /** Like klword packComplete, stricter: local pack dir
     *  must contain exactly the 3 expected files (unique,
     *  sizes sane), no extra/misc/tmp files or subdirs. */
    private static volatile boolean cleanCached = false;
    public static boolean packClean(Context c) {
        // downloaded+clean once: cache state, pause re-checks
        if (cleanCached) return true;
        if (c == null) return false;
        File d = dir(c);
        File[] fs = d.listFiles();
        if (fs == null || fs.length != 3) return false;
        java.util.Set<String> want = new java.util.HashSet<String>(
            java.util.Arrays.asList("novasr.onnx",
                "libonnxruntime.so", "libonnxruntime4j_jni.so"));
        for (File f : fs) {
            if (!f.isFile() || !want.remove(f.getName()))
                return false;
        }
        boolean ok = want.isEmpty()
            && new File(d, "novasr.onnx").length() > 100000
            && new File(d, "libonnxruntime.so").length() > 10000000
            && new File(d, "libonnxruntime4j_jni.so").length() > 500000;
        if (ok) cleanCached = true;
        return ok;
    }

    /** Self-heal pack dir: old versions extracted NOTICE.txt
     *  (or left tmp/misc files) next to the 3 pack files, so
     *  the exactly-3 packClean check failed forever and the
     *  outer row stayed 未启用 even with a complete pack.
     *  When the 3 required files are present and sane, drop
     *  the misc files instead of re-downloading 6.6MB. */
    private static void healPackDir(Context c) {
        try {
            File d = dir(c);
            boolean sane = new File(d, "novasr.onnx").length() > 100000
                && new File(d, "libonnxruntime.so").length() > 10000000
                && new File(d, "libonnxruntime4j_jni.so").length() > 500000;
            if (!sane) return;
            File[] fs = d.listFiles();
            if (fs == null) return;
            for (File f : fs) {
                String nm = f.getName();
                if (f.isFile()
                        && !nm.equals("novasr.onnx")
                        && !nm.equals("libonnxruntime.so")
                        && !nm.equals("libonnxruntime4j_jni.so"))
                    f.delete();
            }
            cleanCached = false;
        } catch (Throwable ignored) {}
    }

    /** Start download/load in background if needed.
     *  After a failure, auto callers (playback buffers, the
     *  settings outer row) must not restart the load every
     *  buffer/second: 60s cooldown, explicit retry() and
     *  re-toggling from the model page bypass it via retry. */
    public static synchronized void ensure(final Context ctx) {
        if (ready || busy || ctx == null) return;
        if (failed && System.currentTimeMillis() - failedAt < 60000L)
            return;
        busy = true;
        final Context c = ctx.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            try {
                healPackDir(c);
                if (!packComplete(c)) download(c);
                load(c);
                // smoke run on silence: prove engine really runs
                float[] z = new float[4000];
                float[] o = runModel(new float[][]{z})[0];
                if (o == null || o.length < 11000)
                    throw new IllegalStateException("smoke输出异常");
                ready = true; state = "已就绪";
                // success must clear any stale failure, or the
                // page keeps popping the error dialog and the
                // state never reads as truly enabled
                failed = false; failedAt = 0L; lastError = "";
            } catch (Throwable e) {
                ready = false; failed = true;
                failedAt = System.currentTimeMillis();
                lastError = String.valueOf(e);
                state = "音质提升模型加载失败，点重试";
            } finally { busy = false; }
        } }, "kl-neural-load").start();
    }

    // 3.0.93: multi-mirror resume. Was single main-server
    // stream, restart from 0 every retry -> stuck 0-14% loop
    // on a flaky line. Now partial bytes are kept, each retry
    // Range-resumes on the next mirror, progress never resets.
    private static final String[] PACK_MIRRORS = {
        "https://klmusic.go.altare.global",
        "https://no85z549-express-chinakl-node.apps-5.websson.cloud",
        "https://3000-agrizlrkx3roqjg6zrdeqgpvem.instabox.tech",
        "https://klmusic.up.railway.app",
        "https://chinakl-node.fadehost.app",
    };
    private static File packTmp(Context c) {
        // outside pack dir so the exactly-3-files check stays clean
        return new File(c.getFilesDir(), "klneural-pack.zip.tmp");
    }
    private static void download(Context c) throws Exception {
        File zip = packTmp(c);
        if (zip.length() > PACK_BYTES) zip.delete();
        Exception last = null;
        for (int a = 0; a < 24; a++) {
            try { downloadOnce(c, zip, a); break; }
            catch (Exception e) {
                last = e;
                if (zip.length() == PACK_BYTES && !shaOk(zip)) {
                    zip.delete(); // full but corrupt: start clean
                }
                state = "音质提升模型下载中 "
                        + Math.min(99, zip.length() * 100 / PACK_BYTES)
                        + "%（换线续传）";
                Thread.sleep(Math.min(8000, 1000L << Math.min(a, 3)));
            }
        }
        if (zip.length() != PACK_BYTES || !shaOk(zip)) {
            if (zip.length() == PACK_BYTES) zip.delete();
            throw last != null ? last
                    : new IllegalStateException("模型包校验失败");
        }
        state = "音质提升模型解压中";
        File d = dir(c); d.mkdirs();
        // clear misc/partial files so pack dir ends exactly-3
        File[] old = d.listFiles();
        if (old != null) for (File f : old) {
            String nm = f.getName();
            if (!nm.equals("novasr.onnx")
                    && !nm.equals("libonnxruntime.so")
                    && !nm.equals("libonnxruntime4j_jni.so"))
                f.delete();
        }
        byte[] buf = new byte[65536]; int n;
        ZipInputStream zin = new ZipInputStream(new FileInputStream(zip));
        ZipEntry e;
        while ((e = zin.getNextEntry()) != null) {
            String name = new File(e.getName()).getName();
            // pack zip also carries NOTICE.txt: extracting it
            // made exactly-3 check fail forever (模型包不完整)
            if (!name.equals("novasr.onnx")
                    && !name.equals("libonnxruntime.so")
                    && !name.equals("libonnxruntime4j_jni.so"))
                continue;
            File f = new File(d, name);
            FileOutputStream fo = new FileOutputStream(f);
            while ((n = zin.read(buf)) > 0) fo.write(buf, 0, n);
            fo.close();
        }
        zin.close(); zip.delete();
        cleanCached = false;
        if (!packComplete(c)) throw new IllegalStateException("模型包不完整");
    }
    private static boolean shaOk(File zip) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            InputStream in = new FileInputStream(zip);
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            in.close();
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest())
                sb.append(String.format("%02x", b));
            return PACK_SHA256.equals(sb.toString());
        } catch (Exception e) { return false; }
    }
    private static void downloadOnce(Context c, File zip, int attempt)
            throws Exception {
        long have = zip.length();
        if (have == PACK_BYTES) return;
        String url = PACK_MIRRORS[attempt % PACK_MIRRORS.length]
                + "/apk/klneural-novasr-arm64.zip";
        state = "音质提升模型下载中 "
                + Math.min(99, have * 100 / PACK_BYTES) + "%";
        HttpURLConnection conn = (HttpURLConnection)
                new URL(url).openConnection();
        conn.setConnectTimeout(8000); conn.setReadTimeout(20000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 KLMusic");
        if (have > 0)
            conn.setRequestProperty("Range", "bytes=" + have + "-");
        int code = conn.getResponseCode();
        boolean append = have > 0 && code == 206;
        if (code != 200 && code != 206) {
            conn.disconnect();
            throw new IllegalStateException("模型包下载HTTP " + code);
        }
        if (have > 0 && code == 200) have = 0; // Range ignored
        InputStream in = conn.getInputStream();
        FileOutputStream out = new FileOutputStream(zip, append);
        byte[] buf = new byte[65536]; long got = have; int n;
        try {
            while ((n = in.read(buf)) > 0) {
                if (got + n > PACK_BYTES) n = (int) (PACK_BYTES - got);
                out.write(buf, 0, n); got += n;
                state = "音质提升模型下载中 "
                        + Math.min(99, got * 100 / PACK_BYTES) + "%";
                if (got >= PACK_BYTES) break;
            }
        } finally { out.close(); in.close(); conn.disconnect(); }
        if (got != PACK_BYTES)
            throw new IllegalStateException("模型包未下完 " + got);
    }

    private static void load(Context c) throws Exception {
        state = "音质提升模型加载中";
        // .so must live in codeCacheDir (W^X), read-only
        File cache = new File(c.getCodeCacheDir(), "klneural");
        cache.mkdirs();
        for (String name : new String[]{"libonnxruntime.so",
                "libonnxruntime4j_jni.so"}) {
            File src = new File(dir(c), name);
            File dst = new File(cache, name);
            if (dst.length() != src.length()) {
                File tmp = new File(cache, name + ".tmp");
                InputStream in = new FileInputStream(src);
                FileOutputStream out = new FileOutputStream(tmp);
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.close(); in.close();
                dst.delete(); tmp.renameTo(dst);
            }
            dst.setExecutable(true, false);
            dst.setReadOnly();
        }
        System.setProperty("onnxruntime.native.path",
                cache.getAbsolutePath());
        // ORT Android load() only does loadLibrary(jni) and
        // ignores native.path, so downloaded .so in codeCache
        // was never found (UnsatisfiedLinkError). Preload by
        // absolute path, dependency first; OnnxRuntime.smali
        // load() is also patched to honour native.path.
        System.load(new File(cache, "libonnxruntime.so")
                .getAbsolutePath());
        System.load(new File(cache, "libonnxruntime4j_jni.so")
                .getAbsolutePath());
        env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        int cores = Runtime.getRuntime().availableProcessors();
        opts.setIntraOpNumThreads(Math.max(1, Math.min(2, cores / 2))); // leave CPU for word aligner
        opts.setInterOpNumThreads(1);
        opts.setOptimizationLevel(
                OrtSession.SessionOptions.OptLevel.ALL_OPT);
        session = env.createSession(
                new File(dir(c), "novasr.onnx").getAbsolutePath(), opts);
    }

    /** in: [batch][samples@16k] -> [batch][~3*samples@48k] */
    private static synchronized float[][] runModel(float[][] in)
            throws Exception {
        int batch = in.length, len = in[0].length;
        FloatBuffer fb = FloatBuffer.allocate(batch * len);
        for (float[] ch : in) fb.put(ch);
        fb.rewind();
        OnnxTensor tensor = OnnxTensor.createTensor(env, fb,
                new long[]{batch, 1, len});
        long t0 = System.currentTimeMillis();
        OrtSession.Result r = session.run(
                Collections.singletonMap("audio_16k", tensor));
        lastInferMs = System.currentTimeMillis() - t0;
        Object v = r.get(0).getValue();
        tensor.close(); r.close();
        float[][][] out = (float[][][]) v;
        float[][] res = new float[batch][];
        for (int i = 0; i < batch; i++) res[i] = out[i][0];
        return res;
    }

    // ---- DSP helpers (3.0.108 负优化修复) ----
    // Old chain: one-pole HP at 7.5k leaked midrange
    // (-6dB@4k, -2.8dB@10k measured), phase-shifted vs
    // original, linear resampling aliased, per-block gain
    // jumps + 512-sample fade-to-zero AM at 4Hz, hard clip.
    // Now: 4th-order Butterworth filtfilt (zero phase,
    // reflection padded), windowed-sinc resampling,
    // fullband sources auto-bypass, smoothed gain, HF-only
    // peak limiting. Weak-but-safe over strong-but-worse.
    private static float[] resample(float[] in, int from, int to) {
        if (from == to) return in.clone();
        int outLen = (int) ((long) in.length * to / from);
        float[] out = new float[outLen];
        double step = (double) from / to;
        double cutoff = Math.min(1.0, (double) to / from) * 0.92;
        int radius = 16;
        for (int i = 0; i < outLen; i++) {
            double pos = i * step;
            int centre = (int) Math.round(pos);
            double sum = 0, norm = 0;
            for (int j = centre - radius; j <= centre + radius; j++) {
                double d = pos - j;
                double x = Math.PI * cutoff * d;
                double sinc = Math.abs(x) < 1e-9 ? 1.0
                        : Math.sin(x) / x;
                double u = d / (radius + 1);
                double win = Math.abs(u) >= 1 ? 0
                        : 0.42 + 0.5 * Math.cos(Math.PI * u)
                        + 0.08 * Math.cos(2 * Math.PI * u);
                double w = sinc * win * cutoff;
                int jj = Math.max(0, Math.min(in.length - 1, j));
                sum += in[jj] * w; norm += w;
            }
            out[i] = (float) (norm != 0 ? sum / norm : 0);
        }
        return out;
    }
    // one biquad section, RBJ Butterworth (Q per section)
    private static void biquad(float[] x, int sr, double fc,
            double q, boolean high) {
        double w = 2 * Math.PI * fc / sr;
        double alpha = Math.sin(w) / (2 * q);
        double cos = Math.cos(w);
        double b0, b1, b2;
        if (high) { b0 = (1 + cos) / 2; b1 = -(1 + cos); b2 = b0; }
        else { b0 = (1 - cos) / 2; b1 = 1 - cos; b2 = b0; }
        double a0 = 1 + alpha, a1 = -2 * cos, a2 = 1 - alpha;
        double x1 = x[0], x2 = x[0], y1 = x[0], y2 = x[0];
        if (high) { y1 = 0; y2 = 0; }
        for (int i = 0; i < x.length; i++) {
            double x0 = x[i];
            double y0 = (b0 * x0 + b1 * x1 + b2 * x2
                    - a1 * y1 - a2 * y2) / a0;
            x[i] = (float) y0;
            x2 = x1; x1 = x0; y2 = y1; y1 = y0;
        }
    }
    private static float[] reflectPad(float[] x, int pad) {
        int n = x.length;
        pad = Math.min(pad, Math.max(0, n - 1));
        float[] out = new float[n + 2 * pad];
        for (int i = 0; i < pad; i++) out[i] = x[pad - i];
        System.arraycopy(x, 0, out, pad, n);
        for (int i = 0; i < pad; i++)
            out[pad + n + i] = x[n - 2 - i];
        return out;
    }
    /** Zero-phase 4th-order Butterworth, in place. */
    private static void filtfilt(float[] x, int sr, double fc,
            boolean high) {
        if (x.length < 8 || fc >= sr * 0.49) {
            if (high && fc >= sr * 0.49)
                java.util.Arrays.fill(x, 0f);
            return;
        }
        int pad = Math.min(2048, x.length - 1);
        float[] y = reflectPad(x, pad);
        double[] qs = {0.54119610, 1.30656297};
        for (double q : qs) biquad(y, sr, fc, q, high);
        // reverse, filter again, reverse: zero phase
        reverse(y);
        for (double q : qs) biquad(y, sr, fc, q, high);
        reverse(y);
        System.arraycopy(y, pad, x, 0, x.length);
    }
    private static void reverse(float[] x) {
        for (int i = 0, j = x.length - 1; i < j; i++, j--) {
            float t = x[i]; x[i] = x[j]; x[j] = t;
        }
    }
    private static void lowpass(float[] x, int sr, double fc) {
        filtfilt(x, sr, fc, false);
    }
    private static void highpass(float[] x, int sr, double fc) {
        filtfilt(x, sr, fc, true);
    }

    // Fullband detection with hysteresis: default bypass,
    // enable only after sustained HF deficiency (codec
    // lowpass / low sample rate), disable fast when real
    // HF returns. Quiet HF passages alone never enable.
    private static volatile boolean fullbandBypass = true;
    private static int deficientStreak = 0, fullbandStreak = 0;
    private static final double[] smoothGain = new double[2];
    private static float[][] prevIn16 = null;
    private static int prevSr = 0, prevCh = 0;
    private static long lastEnhanceAt = 0;
    public static boolean fullbandBypass() { return fullbandBypass; }
    private static void resetEnhanceState() {
        fullbandBypass = true;
        deficientStreak = 0; fullbandStreak = 0;
        smoothGain[0] = smoothGain[1] = 0;
        prevIn16 = null;
    }

    /** Enhance one block in place. Returns true only when
     *  generated HF was actually mixed in (three-state UI
     *  must not claim running on bypass/drop). */
    private static volatile long lastBlockMs = -1;
    public static boolean enhanceBlock(short[] buf, int frames,
            int channels, int sr) {
        long blockT0 = System.currentTimeMillis();
        if (!ready) return false;
        try {
            int ch = Math.min(channels, 2);
            if (sr != prevSr || ch != prevCh
                    || blockT0 - lastEnhanceAt > 1000)
                resetEnhanceState();
            prevSr = sr; prevCh = ch; lastEnhanceAt = blockT0;
            float[][] orig = new float[ch][frames];
            for (int i = 0; i < frames; i++)
                for (int c = 0; c < ch; c++)
                    orig[c][i] = buf[i * channels + c] / 32768f;
            // --- source HF measurement (steep, zero phase) ---
            double eTot = 0, eHf = 0;
            for (int c = 0; c < ch; c++) {
                float[] hf = orig[c].clone();
                highpass(hf, sr, 8000);
                for (int i = 0; i < frames; i++) {
                    eTot += orig[c][i] * orig[c][i];
                    eHf += hf[i] * hf[i];
                }
            }
            double rms = Math.sqrt(eTot / Math.max(1, frames * ch));
            double hfRatio = eTot > 1e-12 ? eHf / eTot : 0;
            boolean deficient = sr <= 24000
                    || (rms > 0.01 && hfRatio < 0.0001);
            boolean fullband = sr > 24000 && hfRatio > 0.0005;
            if (deficient) { deficientStreak++; fullbandStreak = 0; }
            else if (fullband) { fullbandStreak++; deficientStreak = 0; }
            if (fullbandBypass && deficientStreak >= 8)
                fullbandBypass = false;
            if (!fullbandBypass && fullbandStreak >= 4) {
                fullbandBypass = true;
                smoothGain[0] = smoothGain[1] = 0;
            }
            if (fullbandBypass) {
                lastBlockMs = System.currentTimeMillis() - blockT0;
                return false; // original untouched, no model run
            }
            boolean mono = monoMode || ch == 1;
            int batch = mono ? 1 : ch;
            float[][] in16 = new float[batch][];
            int ctx16 = 400; // 25ms model context from prev block
            for (int b = 0; b < batch; b++) {
                float[] src;
                if (mono && ch == 2) {
                    src = new float[frames];
                    for (int i = 0; i < frames; i++)
                        src[i] = (orig[0][i] + orig[1][i]) * 0.5f;
                } else src = orig[b].clone();
                if (sr > 16000) lowpass(src, sr, 7200);
                float[] cur = resample(src, sr, 16000);
                float[] prev = (prevIn16 != null
                        && b < prevIn16.length) ? prevIn16[b] : null;
                if (prev != null && prev.length >= ctx16) {
                    float[] joined = new float[ctx16 + cur.length];
                    System.arraycopy(prev, prev.length - ctx16,
                            joined, 0, ctx16);
                    System.arraycopy(cur, 0, joined, ctx16,
                            cur.length);
                    in16[b] = joined;
                } else in16[b] = cur;
                if (prevIn16 == null || prevIn16.length != batch)
                    prevIn16 = new float[batch][];
                prevIn16[b] = cur;
            }
            float[][] out48 = runModel(in16);
            boolean applied = false;
            for (int c = 0; c < ch; c++) {
                float[] gen = out48[mono ? 0 : c];
                // trim context (400@16k -> 1200@48k)
                int trim = Math.min(1200,
                        Math.max(0, gen.length - frames * 48000 / sr));
                float[] hf48 = new float[gen.length - trim];
                System.arraycopy(gen, trim, hf48, 0, hf48.length);
                if (sr < 48000) lowpass(hf48, 48000,
                        Math.min(20000, sr * 0.45));
                highpass(hf48, 48000, 8000);
                float[] hf = resample(hf48, 48000, sr);
                double cTot = 0, cHf = 0, cGen = 0;
                float[] origHf = orig[c].clone();
                highpass(origHf, sr, 8000);
                int m = Math.min(frames, hf.length);
                for (int i = 0; i < m; i++) {
                    cTot += orig[c][i] * orig[c][i];
                    cHf += origHf[i] * origHf[i];
                    cGen += hf[i] * hf[i];
                }
                // conservative target: fill to 0.1% HF energy,
                // gain cap 1.0 (was 0.8% / cap 3.0)
                double target = 0.001 * cTot;
                double want = cGen > 1e-12
                        ? Math.sqrt(Math.max(0, target - cHf) / cGen)
                        : 0;
                want = Math.min(want, 1.0);
                if (mono && ch == 2) want *= 0.7;
                double from = smoothGain[c];
                double to = from + (want - from) * 0.05;
                smoothGain[c] = to;
                if (Math.max(from, to) <= 0.01) continue;
                for (int i = 0; i < m; i++) {
                    double g = from + (to - from) * i / m;
                    double add = hf[i] * g;
                    double v = orig[c][i] + add;
                    // HF-only peak cap: never hard-clip, never
                    // touch original below the ceiling
                    if (v > 0.99 && add > 0)
                        v = Math.max(orig[c][i], 0.99);
                    else if (v < -0.99 && add < 0)
                        v = Math.min(orig[c][i], -0.99);
                    buf[i * channels + c] = (short) Math.max(-32768,
                            Math.min(32767, Math.round(v * 32767)));
                }
                applied = true;
            }
            lastBlockMs = System.currentTimeMillis() - blockT0;
            long blockMs = frames * 1000L / sr;
            if (!monoMode && lastBlockMs > blockMs * 70 / 100)
                monoMode = true;
            else if (monoMode && lastBlockMs > blockMs * 85 / 100) {
                if (++slowStreak >= 2) slowBypass = true;
            } else slowStreak = 0;
            return applied;
        } catch (Throwable e) {
            failed = true;
            failedAt = System.currentTimeMillis();
            lastError = String.valueOf(e);
            state = "音质提升模型运行失败，点重试";
            ready = false;
            return false;
        }
    }
}
