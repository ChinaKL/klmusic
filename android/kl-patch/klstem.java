import android.content.Context;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.providers.NNAPIFlags;
import java.io.File;
import java.nio.FloatBuffer;
import java.util.Collections;
import java.util.EnumSet;

/** 3.0.135 realtime stem separation (task154).
 * Streaming MDX-Net (UVR_MDXNET_9482, same model as
 * the whole-song klvocal preprocess, which stays as
 * fallback): decoded PCM is fed in as it plays, a
 * worker separates 5.92s chunks stepping 4.44s with
 * 25% Hann overlap-add, and mixed stems are emitted
 * delayed by the first chunk + inference. The delay
 * is emitted as silence and counted in silenceMs()
 * so playback position / lyrics stay aligned with
 * the audio actually heard. Vocal/accompaniment
 * gains are applied at emit time, so toggling them
 * takes effect on already-separated audio at once.
 * Inference tries NNAPI (FP16, CPU device disabled)
 * first, then NNAPI FP16, then CPU; the label shown
 * is only the provider that really created the
 * session plus measured ms/chunk, never a claim
 * that a specific NPU ran it or that it was faster.
 * Any failure or sustained slower-than-realtime
 * chunking fails over to plain passthrough: normal
 * playback is never held hostage by the model.
 * Rectify (review S1/S2/S3,G1/G2): ring slots are
 * cleared before first write of a new cycle, reset
 * clears failed + all static display state so the
 * same song can retry, and beginDrain()/drainDone()
 * let the player feed silence at EOS until the
 * delayed tail has actually been emitted. */
public final class klstem {
    static final int SR = 44100;
    static final int CHUNK = klvocal.CHUNK;      // 261120
    static final int STEP = CHUNK * 3 / 4;       // 195840
    private static final int RING = CHUNK * 4;   // 44.1k frames

    /** One chunk in, vocals out. Test seam. */
    public interface ChunkSeparator {
        float[][] separate(float[][] mix) throws Exception;
        String label();
        void close();
    }

    private static volatile String state = "未启用";
    private static volatile String provider = "";
    private static volatile long lastChunkMs = -1;
    private static volatile long chunksDone = 0;
    private static volatile long underrunChunks = 0;
    private static volatile long lastEmitAt = 0;
    private static volatile long silenceMsTotal = 0;
    // lifetime chunk count, only for the first-two
    // NNAPI-compile slow exemption; display state
    // (chunksDone etc.) is cleared by reset()
    private static volatile long chunksEver = 0;

    public static String state() { return state; }
    public static String provider() { return provider; }
    public static long lastChunkMs() { return lastChunkMs; }
    public static long chunksDone() { return chunksDone; }
    public static long silenceMs() { return silenceMsTotal; }
    public static boolean emitting() {
        return lastEmitAt > 0
                && System.currentTimeMillis() - lastEmitAt < 1800;
    }
    /** Real readiness: model file verified AND the
     *  ONNX Runtime native pack actually loaded
     *  (klneural owns that pack; klvocal alone used
     *  to assume it). Triggers pack load/download. */
    public static String notReadyReason(Context c) {
        if (c == null) return "无上下文";
        if (!klvocal.stdReady(c))
            return "标准模型未下载（卡拉OK页下载28.3MB）";
        if (!klneural.ready()) {
            klneural.ensure(c);
            return "运行时未就绪（" + klneural.state() + "）";
        }
        return null;
    }

    private final Context ctx;
    private final ChunkSeparator sep;
    private final Object lock = new Object();
    // input ring at source rate (stereo float)
    private float[][] inSr;
    private int inSrRate = 0;
    private long inSrTotal = 0;
    private long next44 = 0;
    // 44.1k mix ring + vocal overlap-add accumulators
    private final float[][] mixRing = new float[2][RING];
    private final float[][] vocAcc = new float[2][RING];
    private final float[] wAcc = new float[RING];
    private long in44Total = 0;
    private long nextChunkStart = 0;
    private long emitAvail44 = 0;
    private double emitPos44 = 0;
    private boolean startedEmit = false;
    private volatile boolean failed = false;
    private volatile int gen = 0;
    private long drainTarget44 = -1;
    private Thread worker;
    private double vocGainCur = -1, accGainCur = -1;
    private int slowStreak = 0;

    private static klstem active;
    public klstem(Context c) { this(c, null); }
    public klstem(Context c, ChunkSeparator s) {
        ctx = c == null ? null : c.getApplicationContext();
        sep = s;
        // one live engine per process: a new song's Dsp
        // retires the previous engine's worker instead
        // of leaking a blocked thread per song
        synchronized (klstem.class) {
            if (active != null && active != this) active.close();
            active = this;
        }
    }

    public boolean failed() { return failed; }

    public void reset() {
        synchronized (lock) {
            gen++;
            // S3/G1: a failed/slow run must be retryable
            // on the same song (seek / toggle edge reuses
            // this engine and only calls reset), and no
            // static display state may survive: a stale
            // emitting/provider would misreport
            // running-effective after the reset.
            failed = false;
            drainTarget44 = -1;
            vocGainCur = -1; accGainCur = -1;
            inSrTotal = 0; next44 = 0; in44Total = 0;
            nextChunkStart = 0; emitAvail44 = 0;
            emitPos44 = 0; startedEmit = false;
            slowStreak = 0;
            java.util.Arrays.fill(wAcc, 0f);
            for (int ch = 0; ch < 2; ch++) {
                java.util.Arrays.fill(vocAcc[ch], 0f);
                java.util.Arrays.fill(mixRing[ch], 0f);
            }
            state = "已请求·等待首段";
            provider = "";
            lastChunkMs = -1;
            chunksDone = 0;
            underrunChunks = 0;
            lastEmitAt = 0;
            silenceMsTotal = 0;
            lock.notifyAll();
        }
    }

    /** EOS drain (S2): capture how much real audio was
     *  fed; the player then feeds silence through
     *  process() until drainDone(), so the delayed
     *  tail (and a whole short song under one chunk)
     *  is emitted instead of truncated at EOS. */
    public void beginDrain() {
        synchronized (lock) {
            if (drainTarget44 < 0) drainTarget44 = in44Total;
            if (!failed) state = "分轨排空曲尾中";
            lock.notifyAll();
        }
    }
    public boolean drainDone() {
        synchronized (lock) {
            return failed || (drainTarget44 >= 0
                    && emitPos44 >= drainTarget44 - 1);
        }
    }
    public long drainTarget44() {
        synchronized (lock) { return drainTarget44; }
    }
    public long emitPos44() {
        synchronized (lock) { return Math.round(emitPos44); }
    }
    public long input44Total() {
        synchronized (lock) { return in44Total; }
    }

    public void close() {
        reset();
        Thread w = worker; worker = null;
        if (w != null) w.interrupt();
        if (sep != null) try { sep.close(); } catch (Throwable ignored) {}
    }

    private void ensureWorker() {
        if (worker != null && worker.isAlive()) return;
        final int myGen = gen;
        worker = new Thread(new Runnable() { public void run() {
            workerLoop(myGen);
        } }, "kl-stem");
        worker.setDaemon(true);
        worker.start();
    }

    // shared across songs: NNAPI session creation /
    // compile must not repeat every track
    private static ChunkSeparator ortSep;
    private ChunkSeparator separator() throws Exception {
        if (sep != null) return sep;
        synchronized (klstem.class) {
            if (ortSep == null) ortSep = new OrtSeparator(ctx);
            return ortSep;
        }
    }

    private void workerLoop(int myGen) {
        while (true) {
            float[][] chunk;
            long chunkStart;
            synchronized (lock) {
                while (myGen == gen && !failed
                        && in44Total - nextChunkStart < CHUNK) {
                    try { lock.wait(500); }
                    catch (InterruptedException e) { return; }
                }
                if (myGen != gen || failed) return;
                chunkStart = nextChunkStart;
                chunk = new float[2][CHUNK];
                for (int ch = 0; ch < 2; ch++)
                    for (int i = 0; i < CHUNK; i++)
                        chunk[ch][i] = mixRing[ch]
                                [(int) ((chunkStart + i) % RING)];
            }
            long t0 = System.currentTimeMillis();
            float[][] voc;
            try {
                ChunkSeparator s = separator();
                if (myGen == gen) provider = s.label();
                voc = s.separate(chunk);
                if (voc == null || voc.length < 2
                        || voc[0].length < CHUNK)
                    throw new IllegalStateException("分轨输出异常");
            } catch (Throwable t) {
                synchronized (lock) {
                    if (myGen != gen) return;
                    state = "分轨失败已直通：" + t.getMessage();
                    failed = true;
                    lock.notifyAll();
                }
                return;
            }
            long ms = System.currentTimeMillis() - t0;
            synchronized (lock) {
                if (myGen != gen) return;
                lastChunkMs = ms;
                // S1 ring reuse: this chunk's head
                // [chunkStart, +CHUNK-STEP) overlaps the
                // previous chunk and must keep its
                // accumulation; the rest is the first
                // write for those absolute positions, so
                // their ring slots still hold the cycle
                // from RING frames ago and must be
                // cleared before +=, or ~24s-old vocals
                // leak into every later cycle.
                for (int i = CHUNK - STEP; i < CHUNK; i++) {
                    int idx = (int) ((chunkStart + i) % RING);
                    vocAcc[0][idx] = 0f;
                    vocAcc[1][idx] = 0f;
                    wAcc[idx] = 0f;
                }
                for (int ch = 0; ch < 2; ch++)
                    for (int i = 0; i < CHUNK; i++) {
                        double fade = 0.5 - 0.5 * Math.cos(
                                2 * Math.PI * i / CHUNK) + 1e-3;
                        vocAcc[ch][(int) ((chunkStart + i) % RING)]
                                += (float) (voc[ch][i] * fade);
                    }
                for (int i = 0; i < CHUNK; i++) {
                    double fade = 0.5 - 0.5 * Math.cos(
                            2 * Math.PI * i / CHUNK) + 1e-3;
                    wAcc[(int) ((chunkStart + i) % RING)] += (float) fade;
                }
                nextChunkStart = chunkStart + STEP;
                emitAvail44 = Math.max(emitAvail44,
                        chunkStart + STEP);
                chunksDone++;
                chunksEver++;
                // slower than realtime for good: step is
                // 4.44s of audio; first two chunks ever
                // may carry NNAPI compile, exempt them
                if (chunksEver > 2 && ms > STEP * 1000L / SR) {
                    if (++slowStreak >= 3) {
                        state = "分轨跟不上实时（" + ms
                                + "ms/段）已直通";
                        failed = true;
                    }
                } else slowStreak = 0;
                if (!failed)
                    state = "分轨运行中（" + provider + "，"
                            + ms + "ms/段）";
                lock.notifyAll();
            }
        }
    }

    /** Feed decoded PCM, replace buf with delayed
     *  mixed stems (silence while first chunk is
     *  still separating). Returns false only when
     *  failed over: caller then plays buf as-is. */
    public boolean process(short[] buf, int frames,
            int channels, int sr, int vocalPct, int accompPct) {
        if (failed || frames <= 0 || sr <= 0) return false;
        try {
            ensureWorker();
            synchronized (lock) {
                if (inSr == null || inSrRate != sr) {
                    inSrRate = sr;
                    inSr = new float[2][sr * 24];
                    inSrTotal = 0; next44 = 0;
                }
                int cap = inSr[0].length;
                for (int i = 0; i < frames; i++) {
                    float l = buf[i * channels] / 32768f;
                    float r = channels > 1
                            ? buf[i * channels + 1] / 32768f : l;
                    int idx = (int) (inSrTotal % cap);
                    inSr[0][idx] = l; inSr[1][idx] = r;
                    inSrTotal++;
                }
                // resample source -> 44.1k into mix ring
                while (true) {
                    double pos = next44 * (double) sr / SR;
                    long j = (long) Math.floor(pos);
                    if (j + 1 >= inSrTotal) break;
                    double frac = pos - j;
                    for (int ch = 0; ch < 2; ch++) {
                        float a = inSr[ch][(int) (j % cap)];
                        float b = inSr[ch][(int) ((j + 1) % cap)];
                        mixRing[ch][(int) (next44 % RING)] =
                                (float) (a + (b - a) * frac);
                    }
                    next44++;
                }
                in44Total = next44;
                lock.notifyAll();
            }
            double vocTgt = clampPct(vocalPct) / 100.0;
            double accTgt = clampPct(accompPct) / 100.0;
            if (vocGainCur < 0) { vocGainCur = vocTgt; accGainCur = accTgt; }
            double step44 = (double) SR / sr;
            double ramp = 1.0 / Math.max(1, sr / 20); // 50ms
            int silence = 0;
            synchronized (lock) {
                for (int i = 0; i < frames; i++) {
                    vocGainCur += clamp(vocTgt - vocGainCur,
                            -ramp, ramp);
                    accGainCur += clamp(accTgt - accGainCur,
                            -ramp, ramp);
                    if (emitPos44 >= emitAvail44
                            || (drainTarget44 >= 0
                                && emitPos44 >= drainTarget44)) {
                        for (int ch = 0; ch < channels; ch++)
                            buf[i * channels + ch] = 0;
                        silence++;
                        continue;
                    }
                    long j = (long) Math.floor(emitPos44);
                    double frac = emitPos44 - j;
                    for (int ch = 0; ch < channels; ch++) {
                        int c = Math.min(ch, 1);
                        double mix = lerpRing(mixRing[c], j, frac);
                        double voc = lerpAcc(c, j, frac);
                        double inst = mix - voc * 1.007;
                        double v = inst * accGainCur
                                + voc * vocGainCur;
                        double av = Math.abs(v);
                        if (av > 0.89)
                            v = Math.signum(v) * (0.89 + 0.08
                                    * Math.tanh((av - 0.89) / 0.08));
                        buf[i * channels + ch] = (short) Math.max(
                                -32768, Math.min(32767,
                                        Math.round(v * 32767)));
                    }
                    emitPos44 += step44;
                    startedEmit = true;
                    lastEmitAt = System.currentTimeMillis();
                }
                if (silence > 0) {
                    silenceMsTotal += silence * 1000L / sr;
                    if (startedEmit && silence == frames)
                        underrunChunks++;
                    if (!startedEmit && !failed)
                        state = "分轨缓冲中（首段约6秒+推理）";
                }
            }
            return !failed;
        } catch (Throwable t) {
            state = "分轨失败已直通：" + t.getMessage();
            failed = true;
            return false;
        }
    }

    private double lerpRing(float[] ring, long j, double frac) {
        float a = ring[(int) (j % RING)];
        float b = ring[(int) ((j + 1) % RING)];
        return a + (b - a) * frac;
    }
    private double lerpAcc(int ch, long j, double frac) {
        double a = vocAcc[ch][(int) (j % RING)]
                / Math.max(wAcc[(int) (j % RING)], 1e-10f);
        double b = vocAcc[ch][(int) ((j + 1) % RING)]
                / Math.max(wAcc[(int) ((j + 1) % RING)], 1e-10f);
        return a + (b - a) * frac;
    }
    private static int clampPct(int p) {
        return p < 0 ? 0 : (p > 100 ? 100 : p);
    }
    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** ORT session with NNAPI-first provider chain.
     *  STFT/iSTFT identical params to klvocal. */
    static final class OrtSeparator implements ChunkSeparator {
        private final Context ctx;
        private OrtSession sess;
        private String label = "未创建";
        OrtSeparator(Context c) { ctx = c; }
        public String label() { return label; }
        public void close() {
            try { if (sess != null) sess.close(); }
            catch (Throwable ignored) {}
            sess = null;
        }
        private OrtSession create() throws Exception {
            File model = klvocal.stdModel(ctx);
            String[][] tries = {
                {"NNAPI·FP16·禁CPU设备", "nnapi-fp16-nocpu"},
                {"NNAPI·FP16", "nnapi-fp16"},
                {"CPU回退", "cpu"},
            };
            Exception last = null;
            for (String[] t : tries) {
                OrtSession.SessionOptions so =
                        new OrtSession.SessionOptions();
                try {
                    so.setOptimizationLevel(OrtSession
                            .SessionOptions.OptLevel.ALL_OPT);
                    if ("nnapi-fp16-nocpu".equals(t[1])) {
                        so.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16,
                                NNAPIFlags.CPU_DISABLED));
                        so.setIntraOpNumThreads(2);
                    } else if ("nnapi-fp16".equals(t[1])) {
                        so.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16));
                        so.setIntraOpNumThreads(2);
                    } else {
                        so.setIntraOpNumThreads(4);
                    }
                    OrtSession s = OrtEnvironment.getEnvironment()
                            .createSession(model.getAbsolutePath(), so);
                    label = t[0];
                    return s;
                } catch (Throwable e) {
                    last = e instanceof Exception
                            ? (Exception) e : new Exception(e);
                    try { so.close(); } catch (Throwable ignored) {}
                }
            }
            throw last != null ? last
                    : new IllegalStateException("ORT会话创建失败");
        }
        public float[][] separate(float[][] mix) throws Exception {
            if (sess == null) sess = create();
            try {
                return runOnce(mix);
            } catch (Throwable t) {
                // NNAPI partition may fail at run time on
                // some drivers: one CPU retry, then give up
                if (label.startsWith("CPU")) throw asEx(t);
                close();
                OrtSession.SessionOptions so =
                        new OrtSession.SessionOptions();
                so.setIntraOpNumThreads(4);
                sess = OrtEnvironment.getEnvironment().createSession(
                        klvocal.stdModel(ctx).getAbsolutePath(), so);
                label = "CPU回退（NNAPI运行失败）";
                return runOnce(mix);
            }
        }
        private Exception asEx(Throwable t) {
            return t instanceof Exception
                    ? (Exception) t : new Exception(t);
        }
        private float[][] runOnce(float[][] mix) throws Exception {
            int dimF = klvocal.DIMF, dimT = klvocal.DIMT;
            int nfft = klvocal.NFFT, hop = klvocal.HOP;
            float[] inp = new float[4 * dimF * dimT];
            double[] re = new double[nfft], im = new double[nfft];
            for (int ch = 0; ch < 2; ch++) {
                for (int t = 0; t < dimT; t++) {
                    for (int i = 0; i < nfft; i++) {
                        int idx = t * hop + i - nfft / 2;
                        double v = (idx >= 0 && idx < CHUNK)
                                ? mix[ch][idx] : 0;
                        re[i] = v * klvocal.WIN[i]; im[i] = 0;
                    }
                    klvocal.fft(re, im, false);
                    for (int f = 0; f < dimF; f++) {
                        inp[(ch * 2) * dimF * dimT + f * dimT + t]
                                = (float) re[f];
                        inp[(ch * 2 + 1) * dimF * dimT + f * dimT + t]
                                = (float) im[f];
                    }
                }
            }
            OrtEnvironment env = OrtEnvironment.getEnvironment();
            OnnxTensor tensor = OnnxTensor.createTensor(env,
                    FloatBuffer.wrap(inp),
                    new long[]{1, 4, dimF, dimT});
            OrtSession.Result res = sess.run(
                    Collections.singletonMap("input", tensor));
            float[][][][] out = (float[][][][]) res.get(0).getValue();
            tensor.close(); res.close();
            float[][] voc = new float[2][CHUNK];
            for (int ch = 0; ch < 2; ch++) {
                double[] acc = new double[nfft + hop * (dimT - 1)];
                double[] ws = new double[acc.length];
                for (int t = 0; t < dimT; t++) {
                    java.util.Arrays.fill(re, 0);
                    java.util.Arrays.fill(im, 0);
                    for (int f = 0; f < dimF; f++) {
                        re[f] = out[0][ch * 2][f][t];
                        im[f] = out[0][ch * 2 + 1][f][t];
                        if (f > 0) {
                            re[nfft - f] = re[f];
                            im[nfft - f] = -im[f];
                        }
                    }
                    klvocal.fft(re, im, true);
                    for (int i = 0; i < nfft; i++) {
                        acc[t * hop + i] += re[i] * klvocal.WIN[i];
                        ws[t * hop + i] += klvocal.WIN[i]
                                * klvocal.WIN[i];
                    }
                }
                for (int i = 0; i < CHUNK; i++) {
                    int idx = nfft / 2 + i;
                    voc[ch][i] = (float) (acc[idx]
                            / Math.max(ws[idx], 1e-10));
                }
            }
            return voc;
        }
    }
}
