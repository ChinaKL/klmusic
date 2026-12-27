import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;

/** Own realtime DSP playback chain (3.0.68).
 * Replaces MediaPlayer + system audiofx entirely:
 * MediaExtractor -> MediaCodec decode -> own DSP
 * -> AudioTrack. DSP written from scratch borrowing
 * ideas from MIT projects (DSRE high-frequency
 * restoration, MyPlayer EQ/widening, audiophile
 * harmonic exciter): RBJ biquad shelves/peaking,
 * highpass+tanh harmonic exciter, mid/side stereo
 * widening, loudness gain. No Equalizer/BassBoost/
 * Virtualizer/LoudnessEnhancer, no limiter. */
public final class klplayer {
    private static final Object LOCK = new Object();
    private static int gen = 0;
    private static Thread thread;
    private static AudioTrack track;
    private static volatile boolean playing = false;
    private static volatile boolean paused = false;
    private static volatile boolean released = true;
    private static volatile int durationMs = 0;
    private static volatile long seekBaseMs = 0;
    private static volatile long headBase = 0;
    private static volatile int sampleRate = 44100;
    // Rate of the live AudioTrack (0 = no track yet). The
    // playback head counts frames at THIS rate, while
    // sampleRate already follows the decoder output format;
    // dividing the old head by a just-changed sampleRate
    // misreports progress (22.05k head / 44.1k = half).
    private static volatile int trackSampleRate = 0;
    private static volatile float volume = 1f;
    private static volatile int seekRequestMs = -1;
    private static volatile String status = "等待播放";
    private static Object preparedCb, errorCb, completionCb;
    private static Object current;
    // Realtime overload ladder (job11-task23): 0 = neural+DSP,
    // 1 = DSP only (neural bypassed), 2 = clean PCM (all
    // processing bypassed). Processing that cannot keep up
    // with realtime starves AudioTrack: audible stutter and
    // progress advancing slower than the song. There was no
    // fallback at all, so an overloaded device stayed slow
    // and stuttering for every song. Reset per song.
    static volatile int overloadLevel = 0;
    /** Pure decision: next overload level given measured
     *  processing time vs the audio duration it produced. */
    static int overloadNext(long procNs, long audioNs, int level) {
        return overloadNext(procNs, audioNs, level, 1);
    }
    static int overloadNext(long procNs, long audioNs, int level,
            int procMode) {
        if (audioNs < 500000000L) return level; // 0.5s window
        int pct = procMode == 0 ? 40 : (procMode == 2 ? 85 : 65);
        if (procNs > audioNs * pct / 100 && level < 2) return level + 1;
        return level;
    }
    /** Pure decision: an AudioTrack built for trackSr/trackCh
     *  cannot correctly play decoder output at outSr/outCh.
     *  Playing 44.1kHz PCM through a 22.05kHz track is uniform
     *  half-speed slow playback (HE-AAC SBR output vs the
     *  container rate is the classic case). */
    static boolean trackNeedsRecreate(int trackSr, int trackCh,
            int outSr, int outCh) {
        return trackSr != outSr || trackCh != outCh;
    }
    /** Pure position: head/headBase are frames of the track
     *  built at trackSr, so only trackSr may convert them to
     *  ms -- never the (possibly just-changed) decoder output
     *  rate. Guards: unknown rate or head behind base keeps
     *  seekBase; result clamps to duration when known. */
    static long positionMs(long seekBase, long head,
            long headBase, int trackSr, int duration) {
        if (trackSr <= 0) return seekBase;
        long pos = seekBase + (head - headBase) * 1000L / trackSr;
        if (pos < 0) pos = seekBase;
        if (duration > 0 && pos > duration) pos = duration;
        return pos;
    }

    private klplayer() {}

    public static String status() { return liveStatus(); }
    public static void resetOverload() { overloadLevel = 0; }
    // 3.0.107 live-effect metrics: written by DSP per block,
    // UI three-state (requested/running-effective/degraded)
    // reads these, never prefs alone.
    static volatile long lastFxAt = 0, lastEqAt = 0;
    static volatile long lastNeuralAppliedAt = 0, lastNeuralDropAt = 0;
    static volatile long fxBlocks = 0, eqBlocks = 0;
    static volatile long neuralAppliedBlocks = 0, neuralDroppedBlocks = 0;
    static volatile double eqPeakDb = 0, eqMaxAbsDb = 0, fxEffect = 0;
    static volatile boolean eqZeroCurve = true;
    private static boolean recent(long at) {
        return at > 0 && System.currentTimeMillis() - at < 1800;
    }
    public static boolean fxRunning() {
        return isPlaying() && overloadLevel < 2 && recent(lastFxAt)
                && fxEffect > 0.01;
    }
    public static boolean eqRunning() {
        return isPlaying() && overloadLevel < 2 && recent(lastEqAt)
                && !eqZeroCurve;
    }
    public static boolean neuralRunning() {
        return isPlaying() && overloadLevel == 0
                && recent(lastNeuralAppliedAt)
                && !recent(lastNeuralDropAt);
    }
    // Status wording (3.0.130): off states read 未启用,
    // model-not-downloaded reads 未下载 (by real pack
    // presence, klneural.packClean), never the old off wording.
    // Requested/running/degraded keep their real
    // dynamic labels; nothing shows enabled on intent.
    public static String liveFxState() {
        android.content.Context c = klaudio.context();
        if (c == null || !klaudio.fxOn(c)) return "未启用";
        if (!klaudio.master(c) && !klaudio.eqOn(c))
            return "已请求·未选音效/均衡器";
        if (overloadLevel >= 2) return "已降级·过载直通";
        if (!isPlaying()) return "已请求·未播放";
        if (klaudio.eqOn(c)) return eqRunning()
                ? "运行中·有效果" : (eqZeroCurve
                ? "无效果·曲线全零" : "已请求·等待处理");
        if (fxEffect <= 0.01) return "无效果·参数全零";
        return fxRunning() ? "运行中·有效果" : "已请求·等待处理";
    }
    public static String liveEqState() {
        android.content.Context c = klaudio.context();
        if (c == null || !klaudio.eqOn(c) || !klaudio.fxOn(c))
            return "未启用";
        if (overloadLevel >= 2) return "已降级·过载直通";
        if (!isPlaying()) return "已请求·未播放";
        if (eqZeroCurve) return "无效果·曲线全零";
        return eqRunning() ? "运行中·有效果（峰值预衰减"
                + String.format("%.1f", eqPeakDb) + "dB）"
                : "已请求·等待处理";
    }
    public static String liveMasterState() {
        android.content.Context c = klaudio.context();
        if (c == null || !klaudio.master(c) || !klaudio.fxOn(c))
            return "未启用";
        if (overloadLevel >= 2) return "已降级·过载直通";
        if (!isPlaying()) return "已请求·未播放";
        if (fxEffect <= 0.01) return "无效果·参数全零";
        return fxRunning() ? "运行中·有效果" : "已请求·等待处理";
    }
    public static String liveNeuralState() {
        android.content.Context c = klaudio.context();
        if (c == null || !klaudio.extreme(c))
            return klneural.packClean(c) ? "未启用" : "未下载";
        if (klaudio.procMode(c) == 0) return "已降级·省电模式停用";
        if (klneural.slowBypass()) return "已降级·处理过慢已停用";
        if (overloadLevel >= 1) return "已降级·过载停用";
        if (!klneural.ready())
            return klneural.packClean(c) ? "未启用" : "未下载";
        if (!isPlaying()) return "已请求·未播放";
        if (klneural.fullbandBypass())
            return "已请求·源已全频自动旁路";
        if (recent(lastNeuralDropAt))
            return "降级运行·跳块保流畅";
        return neuralRunning() ? "运行中·有效果"
                : "已请求·等待首块";
    }
    // 3.0.135 realtime stem (task154): silence emitted
    // while separating is not song progress
    static volatile long stemSilenceMs = 0;
    public static String liveStemState() {
        android.content.Context c = klaudio.context();
        if (c == null || !klaudio.stemOn(c)) return "未启用";
        String nr = klstem.notReadyReason(c);
        if (nr != null) return "已请求·" + nr;
        if (overloadLevel >= 2) return "已降级·过载直通";
        if (!isPlaying()) return "已请求·未播放";
        if (klstem.emitting())
            return "运行中·有效果（" + klstem.provider()
                    + "，" + klstem.lastChunkMs() + "ms/段）";
        return klstem.state();
    }
    public static String liveStatus() {
        android.content.Context c = klaudio.context();
        return "音效 " + liveFxState() + "｜均衡器 "
                + liveEqState() + "｜音质提升 " + liveNeuralState()
                + (c != null && klaudio.stemOn(c)
                        ? "｜分轨 " + liveStemState() : "")
                + (isPlaying() ? "" : "｜" + status);
    }
    public static int appliedSpeedX100() { return appliedSpeed; }
    public static boolean isPlaying() { return playing && !paused; }
    public static int getDuration() { return durationMs; }
    public static int getCurrentPosition() {
        try {
            AudioTrack t = track;
            if (t == null) return (int) seekBaseMs;
            long head = t.getPlaybackHeadPosition() & 0xffffffffL;
            int tsr = trackSampleRate > 0 ? trackSampleRate
                    : sampleRate;
            // S2 progress: clamp to duration only AFTER
            // subtracting stem silence; clamping first
            // made pos stick at duration-silence at the
            // tail (endWait never satisfied, and >8s of
            // silence could fake a premature EOS).
            long pos = positionMs(seekBaseMs, head, headBase,
                    tsr, 0) - stemSilenceMs;
            if (durationMs > 0 && pos > durationMs)
                pos = durationMs;
            return (int) Math.max(seekBaseMs, pos);
        } catch (Throwable e) { return (int) seekBaseMs; }
    }
    public static void setVolume(float v) {
        volume = v;
        try { if (track != null) track.setVolume(v); } catch (Throwable ignored) {}
    }
    public static void setPrepared(Object cb) { preparedCb = cb; }
    public static void setError(Object cb) { errorCb = cb; }
    public static void setCompletion(Object cb) { completionCb = cb; }

    private static void fire(Object cb, String name, Class<?>[] sig, Object[] args) {
        if (cb == null) return;
        try {
            Method m = cb.getClass().getMethod(name, sig);
            m.invoke(cb, args);
        } catch (Throwable ignored) {}
    }

    public static void prepare(final String url, boolean loggedIn) {
        releaseInternal();
        final int myGen;
        synchronized (LOCK) { myGen = ++gen; }
        volume = loggedIn ? 1f : 0f;
        released = false; paused = false; playing = false;
        // 3.0.106: overloadLevel retained across songs;
        // reset only when user re-enables model (retry).
        durationMs = 0; seekBaseMs = 0; headBase = 0; seekRequestMs = -1;
        trackSampleRate = 0;
        stemSilenceMs = 0;
        status = "解码中";
        final Object pCb = preparedCb, eCb = errorCb, cCb = completionCb;
        thread = new Thread(new Runnable() {
            public void run() { runLoop(myGen, url, pCb, eCb, cCb); }
        }, "kl-dsp-player");
        thread.setDaemon(true);
        thread.start();
    }

    public static void start() {
        paused = false;
        try { if (track != null) track.play(); } catch (Throwable ignored) {}
        synchronized (LOCK) { LOCK.notifyAll(); }
    }
    public static void pause() {
        paused = true;
        try { if (track != null) track.pause(); } catch (Throwable ignored) {}
    }
    public static void seekTo(int ms) { seekRequestMs = Math.max(0, ms); }
    public static void release() { releaseInternal(); }
    public static void setCurrent(Object o) { current = o; }
    public static void releaseIf(Object o) {
        if (o != null && o == current) releaseInternal();
    }
    private static void releaseInternal() {
        synchronized (LOCK) { gen++; LOCK.notifyAll(); }
        released = true; playing = false; paused = false;
        AudioTrack t = track; track = null;
        try { if (t != null) { t.pause(); t.flush(); t.stop(); t.release(); } }
        catch (Throwable ignored) {}
    }

    // ---------- DSP ----------
    static final class Biquad {
        double b0,b1,b2,a1,a2,x1,x2,y1,y2;
        void set(double[] c) { b0=c[0];b1=c[1];b2=c[2];a1=c[3];a2=c[4]; }
        double run(double x) {
            double y = b0*x + b1*x1 + b2*x2 - a1*y1 - a2*y2;
            x2=x1; x1=x; y2=y1; y1=y; return y;
        }
        void reset() { x1=x2=y1=y2=0; }
    }
    static double[] shelf(double sr, double f, double gainDb, boolean low) {
        double A = Math.pow(10, gainDb/40.0);
        double w = 2*Math.PI*f/sr, cw = Math.cos(w), sw = Math.sin(w);
        double alpha = sw/2*Math.sqrt(2)*0.7; // gentler shelf slope
        double t = 2*Math.sqrt(A)*alpha;
        double b0,b1,b2,a0,a1,a2;
        if (low) {
            b0=A*((A+1)-(A-1)*cw+t); b1=2*A*((A-1)-(A+1)*cw); b2=A*((A+1)-(A-1)*cw-t);
            a0=(A+1)+(A-1)*cw+t; a1=-2*((A-1)+(A+1)*cw); a2=(A+1)+(A-1)*cw-t;
        } else {
            b0=A*((A+1)+(A-1)*cw+t); b1=-2*A*((A-1)+(A+1)*cw); b2=A*((A+1)+(A-1)*cw-t);
            a0=(A+1)-(A-1)*cw+t; a1=2*((A-1)-(A+1)*cw); a2=(A+1)-(A-1)*cw-t;
        }
        return new double[]{b0/a0,b1/a0,b2/a0,a1/a0,a2/a0};
    }
    static double[] peaking(double sr, double f, double gainDb, double q) {
        double A = Math.pow(10, gainDb/40.0);
        double w = 2*Math.PI*f/sr, cw = Math.cos(w), sw = Math.sin(w);
        double alpha = sw/(2*q);
        double b0=1+alpha*A, b1=-2*cw, b2=1-alpha*A;
        double a0=1+alpha/A, a1=-2*cw, a2=1-alpha/A;
        return new double[]{b0/a0,b1/a0,b2/a0,a1/a0,a2/a0};
    }

    static double[] highpass(double sr, double f, double q) {
        double w = 2*Math.PI*f/sr, cw = Math.cos(w), sw = Math.sin(w);
        double alpha = sw/(2*q);
        double b0=(1+cw)/2, b1=-(1+cw), b2=(1+cw)/2;
        double a0=1+alpha, a1=-2*cw, a2=1-alpha;
        return new double[]{b0/a0,b1/a0,b2/a0,a1/a0,a2/a0};
    }
    static double[] lowpass(double sr, double f, double q) {
        double w = 2*Math.PI*f/sr, cw = Math.cos(w), sw = Math.sin(w);
        double alpha = sw/(2*q);
        double b0=(1-cw)/2, b1=1-cw, b2=(1-cw)/2;
        double a0=1+alpha, a1=-2*cw, a2=1-alpha;
        return new double[]{b0/a0,b1/a0,b2/a0,a1/a0,a2/a0};
    }
    /** DSP v5 (3.0.75): multiband dynamics + 4x oversampled
     *  exciter + psychoacoustic bass harmonics + crossfeed,
     *  ideas evaluated from JamesDSP/DSRE/MyPlayer (see
     *  THIRD_PARTY_NOTICES); neural BWE (UniverSR/Overtone)
     *  assessed not realtime-feasible on Android yet.
     *  Enhancement and 10-band EQ are mutually exclusive. */
    static final class Dsp {
        final Biquad[] low = {new Biquad(), new Biquad()};
        final Biquad[] bassF = {new Biquad(), new Biquad()};
        final Biquad[] mid = {new Biquad(), new Biquad()};
        final Biquad[] high = {new Biquad(), new Biquad()};
        final Biquad[] excHp = {new Biquad(), new Biquad()};
        final Biquad[] excLp = {new Biquad(), new Biquad()};
        final Biquad[] mbLow = {new Biquad(), new Biquad()};
        final Biquad[] mbHigh = {new Biquad(), new Biquad()};
        final Biquad[] bassLp = {new Biquad(), new Biquad()};
        final Biquad[] bassHp = {new Biquad(), new Biquad()};
        final Biquad[] cfLp = {new Biquad(), new Biquad()};
        final double[][] mbEnv = new double[2][3];
        final double[] trFast = new double[2], trSlow = new double[2];
        final double[] excPrev = new double[2];
        final double[][] cfDelay = new double[2][64];
        final int[] cfIdx = new int[2];
        final Biquad[][] bandF = new Biquad[2][10];
        static final double[] BAND_FREQ = {31,62,125,250,500,1000,2000,4000,8000,16000};
        boolean eqMode;
        // 3.0.107 EQ: smoothed band gains + auto preamp +
        // dry/wet blend so toggling/dragging never clicks
        // and boosted curves never feed the tanh limiter.
        final double[] eqTgtDb = new double[10];
        final double[] eqCurDb = new double[10];
        double eqPreampTgt = 0.95, eqPreampCur = 0.95;
        double eqBlend = 0;
        int eqSr = 0;
        Dsp() { for (int c=0;c<2;c++) for (int i=0;i<10;i++) bandF[c][i]=new Biquad(); }
        static double biquadMagDb(double[] c, double sr, double f) {
            double w = 2 * Math.PI * f / sr;
            double cw = Math.cos(w), c2 = Math.cos(2 * w);
            double sw = Math.sin(w), s2 = Math.sin(2 * w);
            double nr = c[0] + c[1] * cw + c[2] * c2;
            double ni = -(c[1] * sw + c[2] * s2);
            double dr = 1 + c[3] * cw + c[4] * c2;
            double di = -(c[3] * sw + c[4] * s2);
            double m = Math.sqrt((nr*nr + ni*ni)
                    / Math.max(1e-12, dr*dr + di*di));
            return 20 * Math.log10(Math.max(1e-9, m));
        }
        long sig = Long.MIN_VALUE;
        double excMix, widen, gain, revMix, revFb, bassMix, cfMix;
        final double[][][] combBuf=new double[2][8][2200];
        final int[] combIdx=new int[16]; final double[] combLp=new double[16];
        final double[][][] apBuf=new double[2][4][800];
        final int[] apIdx=new int[8];
        static final int[] COMB_TUNE={1116,1188,1277,1356,1422,1491,1557,1617};
        static final int[] AP_TUNE={556,441,341,225};
        boolean on;
        final double[] inArr = new double[2], outArr = new double[2];
        final double[] bandArr = new double[3], cfArr = new double[2];
        static final double[] THR = {0.45, 0.55, 0.35};
        long lcg = 88172645463325252L;
        void update(int sr) {
            long vs = klaudio.version() * 1000003L + sr;
            if (vs == sig) return;
            android.content.Context c = klaudio.context();
            if (c == null) { on = false; eqMode = false; return; }
            boolean fx = klaudio.fxOn(c);
            eqMode = fx && klaudio.eqOn(c);
            on = fx && klaudio.master(c);
            int eq = klaudio.get(c, "eq", 70);
            int exc = klaudio.get(c, "exciter", 40);
            int bass = klaudio.get(c, "bass", 50);
            int virt = klaudio.get(c, "virt", 20);
            int loud = klaudio.get(c, "loud", 30);
            int rev = klaudio.get(c, "reverb", 15);
            sig = vs;
            for (int ch = 0; ch < 2; ch++) {
                low[ch].set(shelf(sr, 110, eq*0.05, true));
                bassF[ch].set(shelf(sr, 75, bass*0.05, true));
                mid[ch].set(peaking(sr, 1000, -eq*0.02, 0.7));
                high[ch].set(shelf(sr, 7500, eq*0.06, false));
                excHp[ch].set(highpass(sr, 5500, 0.707));
                excLp[ch].set(lowpass(sr, Math.min(18000, sr*0.42), 0.707));
                mbLow[ch].set(lowpass(sr, 200, 0.707));
                mbHigh[ch].set(highpass(sr, 4000, 0.707));
                bassLp[ch].set(lowpass(sr, 120, 0.707));
                bassHp[ch].set(highpass(sr, 120, 0.707));
                cfLp[ch].set(lowpass(sr, 700, 0.707));
            }
            // band -60..60 = +/-6dB (was /5 = +/-12dB/band,
            // 10 cascaded = +18dB peak into tanh = 碎音)
            eqSr = sr;
            double maxAbs = 0;
            for (int i = 0; i < 10; i++) {
                eqTgtDb[i] = Math.max(-6, Math.min(6,
                        klaudio.band(c, i) / 10.0));
                maxAbs = Math.max(maxAbs, Math.abs(eqTgtDb[i]));
            }
            eqMaxAbsDb = maxAbs;
            eqZeroCurve = maxAbs < 0.05;
            // auto preamp from true cascaded peak response
            double peak = 0;
            for (int fi = 0; fi < 10; fi++) {
                double f = Math.min(BAND_FREQ[fi], sr * 0.45);
                double sum = 0;
                for (int i = 0; i < 10; i++)
                    sum += biquadMagDb(peaking(sr,
                            Math.min(BAND_FREQ[i], sr * 0.45),
                            eqTgtDb[i], 1.41), sr, f);
                peak = Math.max(peak, sum);
            }
            eqPeakDb = Math.max(0, peak);
            eqPreampTgt = 0.95 * Math.pow(10,
                    -eqPeakDb / 20.0);
            fxEffect = Math.abs(eq) + Math.abs(exc)
                    + Math.abs(bass) + Math.abs(virt)
                    + Math.abs(loud) + Math.abs(rev);
            excMix = exc / 100.0 * 0.12;
            widen = 1.0 + virt / 100.0 * 0.4;
            cfMix = virt / 100.0 * 0.18;
            bassMix = bass / 100.0 * 0.25;
            revMix = rev / 100.0 * 0.28;
            revFb = 0.62 + rev / 100.0 * 0.18;
            gain = 0.92 * Math.pow(10, Math.min(loud * 0.03, 2.5) / 20.0);
        }
        void reset() {
            Biquad[][] all = {low,bassF,mid,high,excHp,excLp,mbLow,mbHigh,bassLp,bassHp,cfLp};
            for (Biquad[] a : all) for (Biquad b : a) b.reset();
            for (int ch = 0; ch < 2; ch++) {
                for (int i = 0; i < 10; i++) bandF[ch][i].reset();
                for (int k=0;k<8;k++) java.util.Arrays.fill(combBuf[ch][k],0);
                for (int k=0;k<4;k++) java.util.Arrays.fill(apBuf[ch][k],0);
                java.util.Arrays.fill(cfDelay[ch],0);
                java.util.Arrays.fill(mbEnv[ch],0);
            }
            pend = null; pendOut = null; pendFill = 0; outPos = 0;
            java.util.Arrays.fill(combLp,0);
            java.util.Arrays.fill(trFast,0); java.util.Arrays.fill(trSlow,0);
            // seek: stem pipeline restarts from new position
            if (stem != null) stem.reset();
            stemFramesSeen = 0;
            stemSilenceMs = 0;
        }
        // 3.0.135 realtime stem state per Dsp (song/seek)
        klstem stem;
        boolean stemReqPrev = false;
        boolean stemActive = false;
        long stemFramesSeen = 0;
        short[] stemOrig;
        // S2 EOS drain: runOnce feeds silence through
        // process() until the delayed tail is emitted
        boolean stemDrainNeeded() {
            return stemActive && stem != null && !stem.failed();
        }
        void stemBeginDrain() {
            if (stem != null) stem.beginDrain();
        }
        boolean stemDrainDone() {
            return stem == null || !stemActive
                    || stem.drainDone();
        }
        double mbGain(double env, double thr) {
            if (env <= thr) return 1.0;
            double over = env / thr;
            return Math.pow(over, -0.35); // gentle ~1.5:1 above thr
        }
        // 音质提升模型 block pipeline: accumulate 0.25s,
        // neural-enhance, then DSP; output delayed one
        // block. Any sr/channels/source adapts in klneural.
        short[] pend, pendOut;
        int pendFill, outPos, blockFrames, blockCh;
        // 3.0.106 async NovaSR: inference on worker thread,
        // audio thread never waits; late block = emit raw.
        java.util.concurrent.ExecutorService neuralExec;
        volatile short[] neuralReady;
        volatile long neuralReadySeq = -1;
        volatile boolean neuralReadyApplied = false;
        int neuralHold = 0;
        volatile boolean neuralBusy = false;
        volatile int neuralGen = 0;
        long neuralSeq = 0;
        int neuralDrops = 0;
        long winProcNs = 0, winAudioNs = 0;
        void process(short[] buf, int frames, int channels, int sr) {
            long t0 = System.nanoTime();
            processTimed(buf, frames, channels, sr);
            winProcNs += System.nanoTime() - t0;
            if (sr > 0) winAudioNs += frames * 1000000000L / sr;
            android.content.Context pc = klaudio.context();
            int next = overloadNext(winProcNs, winAudioNs,
                    overloadLevel,
                    pc != null ? klaudio.procMode(pc) : 1);
            if (next != overloadLevel) {
                overloadLevel = next;
                status = next >= 2 ? "处理过载，已直通播放"
                        : "处理过载，已停用音质提升模型";
                winProcNs = 0; winAudioNs = 0;
                pend = null; pendOut = null;
                pendFill = 0; outPos = 0;
            } else if (winAudioNs >= 500000000L) {
                winProcNs = 0; winAudioNs = 0;
            }
        }
        void processTimed(short[] buf, int frames, int channels, int sr) {
            android.content.Context c = klaudio.context();
            // 3.0.135 realtime stem: arms at song/seek start
            // or on the toggle edge, never auto-starts
            // mid-song when a download finishes (that
            // would insert a buffering gap unasked).
            // While active it owns the buffer (NovaSR
            // stands down: two models would fight for
            // the same accelerator/CPU), DSP still runs
            // on the mixed stems. Failure = passthrough.
            boolean stemReq = c != null && klaudio.stemOn(c);
            // G5: stem obeys the overload ladder; at
            // level 2 everything is clean passthrough,
            // stem included (re-toggling stem on resets
            // overload, see klaudiopage)
            if (stemReq && overloadLevel >= 2) {
                if (stemActive) {
                    stemActive = false;
                    if (stem != null) stem.reset();
                    stemSilenceMs = 0;
                }
                status = "分轨已降级·过载直通";
            } else if (stemReq && !stemActive
                    && (stemFramesSeen < sr || !stemReqPrev)) {
                if (klstem.notReadyReason(c) == null) {
                    if (stem == null) stem = new klstem(c);
                    else stem.reset();
                    stemActive = true;
                    status = "分轨缓冲中（首段约6秒+推理）";
                }
            }
            if (!stemReq && stemActive) {
                stemActive = false;
                if (stem != null) stem.reset();
                stemSilenceMs = 0;
            }
            stemReqPrev = stemReq;
            stemFramesSeen += frames;
            if (stemActive && stem != null) {
                // G3: stem.process rewrites buf in place
                // (delayed stems / silence) even on the
                // block where it fails; keep the original
                // PCM so failover plays this block as-is
                // instead of a half-rewritten buffer.
                if (stemOrig == null
                        || stemOrig.length < frames * channels)
                    stemOrig = new short[frames * channels];
                System.arraycopy(buf, 0, stemOrig, 0,
                        frames * channels);
                boolean ok = stem.process(buf, frames, channels, sr,
                        klaudio.get(c, "stemVocalPct", 100),
                        klaudio.get(c, "stemAccompPct", 100));
                stemSilenceMs = klstem.silenceMs();
                if (ok) {
                    if (klstem.emitting())
                        status = "分轨运行中（" + klstem.provider()
                                + "，" + klstem.lastChunkMs()
                                + "ms/段）";
                    processInner(buf, frames, channels, sr);
                    return;
                }
                System.arraycopy(stemOrig, 0, buf, 0,
                        frames * channels);
                stemActive = false;
                stemSilenceMs = 0;
                status = klstem.state();
                // fall through with restored original PCM;
                // the ~6s of buffered stem audio is skipped
                // (position jumps to current), this block
                // itself is not lost
            }
            // decoupled: model runs on extreme alone,
            // 音效增强 master/fxOn neither gates nor revives it
            boolean ext = overloadLevel == 0 && c != null
                    && klaudio.procMode(c) != 0
                    && klaudio.extreme(c)
                    && !klneural.slowBypass();
            if (ext && !klneural.ready()) klneural.ensure(c);
            if (!ext || !klneural.ready()) {
                if (pend != null) neuralGen++;
                pend = null; pendOut = null; pendFill = 0; outPos = 0;
                neuralReady = null; neuralReadySeq = -1;
                neuralSeq = 0; neuralDrops = 0;
                processInner(buf, frames, channels, sr);
                return;
            }
            int bf = Math.max(2048, sr / 4);
            if (pend == null || blockFrames != bf || blockCh != channels) {
                blockFrames = bf; blockCh = channels;
                pend = new short[bf * channels];
                pendOut = new short[bf * channels];
                pendFill = 0; outPos = blockFrames;
            }
            short[] in = new short[frames * channels];
            System.arraycopy(buf, 0, in, 0, frames * channels);
            int done = 0;
            while (done < frames) {
                int take = Math.min(frames - done,
                        blockFrames - pendFill);
                System.arraycopy(in, done * channels,
                        pend, pendFill * channels, take * channels);
                pendFill += take;
                if (pendFill >= blockFrames) {
                    final short[] work = pend;
                    pend = new short[blockFrames * channels];
                    pendFill = 0;
                    final long seq = neuralSeq++;
                    short[] ready = neuralReady;
                    boolean submit = false;
                    if (neuralHold > 0) {
                        // consistent raw stretch instead of
                        // enhanced/raw alternating every block
                        neuralHold--;
                        neuralReady = null; neuralReadySeq = -1;
                        pendOut = work;
                    } else if (ready != null
                            && neuralReadySeq == seq - 1) {
                        pendOut = ready; neuralReady = null;
                        neuralReadySeq = -1;
                        if (neuralReadyApplied) {
                            lastNeuralAppliedAt =
                                    System.currentTimeMillis();
                            neuralAppliedBlocks++;
                        }
                        submit = true;
                    } else {
                        // first block / worker late: emit raw
                        // now (never silence), drop any stale
                        // ready block so seq can resync, and
                        // still submit a copy for next block
                        if (ready != null) {
                            neuralReady = null;
                            neuralReadySeq = -1;
                        }
                        pendOut = work;
                        // already emitted raw: submitting it
                        // would replay this block enhanced
                        // next round (repeat stutter)
                        submit = seq == 0;
                        if (seq > 0) {
                            lastNeuralDropAt =
                                    System.currentTimeMillis();
                            neuralDroppedBlocks++;
                            if (++neuralDrops >= 2) {
                                neuralDrops = 0;
                                neuralHold = 8;
                                neuralGen++;
                                status = "音质提升跟不上，已跳过部分块保流畅";
                            }
                        }
                    }
                    processInner(pendOut, blockFrames, channels, sr);
                    outPos = 0;
                    if (submit && !neuralBusy) {
                        if (neuralExec == null)
                            neuralExec = java.util.concurrent
                                .Executors.newSingleThreadExecutor();
                        neuralBusy = true;
                        final int gen = neuralGen;
                        final int bf2 = blockFrames, ch2 = channels,
                                sr2 = sr;
                        // copy: pendOut may be this same array
                        // and is being emitted/mutated by DSP
                        final short[] job = work.clone();
                        neuralExec.execute(new Runnable() {
                            public void run() {
                                try {
                                    boolean applied =
                                        klneural.enhanceBlock(job, bf2,
                                            ch2, sr2);
                                    if (gen == neuralGen) {
                                        neuralReadyApplied = applied;
                                        neuralReady = job;
                                        neuralReadySeq = seq;
                                    }
                                } finally { neuralBusy = false; }
                            }
                        });
                    }
                }
                int emit = Math.min(take, blockFrames - outPos);
                if (emit > 0) {
                    System.arraycopy(pendOut, outPos * channels,
                            buf, done * channels, emit * channels);
                    outPos += emit;
                }
                if (emit < take) {
                    java.util.Arrays.fill(buf,
                            (done + emit) * channels,
                            (done + take) * channels, (short) 0);
                }
                done += take;
            }
        }
        void processInner(short[] buf, int frames, int channels, int sr) {
            if (overloadLevel >= 2) return; // clean PCM passthrough
            update(sr);
            // coefficient smoothing per block (~5 blocks to
            // settle) + preamp smoothing: no zipper clicks
            boolean eqDirty = false;
            for (int i = 0; i < 10; i++) {
                double d = eqTgtDb[i] - eqCurDb[i];
                if (Math.abs(d) > 0.02) {
                    eqCurDb[i] += d * 0.25; eqDirty = true;
                } else eqCurDb[i] = eqTgtDb[i];
            }
            eqPreampCur += (eqPreampTgt - eqPreampCur) * 0.25;
            if (eqDirty || eqSr != sr) {
                eqSr = sr;
                for (int ch = 0; ch < 2; ch++)
                    for (int i = 0; i < 10; i++)
                        bandF[ch][i].set(peaking(sr,
                                Math.min(BAND_FREQ[i], sr * 0.45),
                                eqCurDb[i], 1.41));
            }
            boolean eqActive = eqMode && !eqZeroCurve;
            if (!on && !eqActive && eqBlend <= 0) {
                // all-zero EQ / everything off: true bypass
                return;
            }
            long nowMs = System.currentTimeMillis();
            if (on && fxEffect > 0.01) { lastFxAt = nowMs; fxBlocks++; }
            if (eqActive) { lastEqAt = nowMs; eqBlocks++; }
            int cfLen = Math.max(4, Math.min(63, sr / 4000)); // ~0.25ms
            double[] in = inArr, out = outArr;
            double blendStep = 1.0 / Math.max(1, sr / 20); // 50ms
            for (int i = 0; i < frames; i++) {
                double l = buf[i*channels] / 32768.0;
                double r = channels > 1 ? buf[i*channels+1] / 32768.0 : l;
                in[0] = l; in[1] = r;
                eqBlend += eqActive ? blendStep : -blendStep;
                if (eqBlend > 1) eqBlend = 1;
                if (eqBlend < 0) eqBlend = 0;
                for (int ch = 0; ch < 2; ch++) {
                    double x = in[ch];
                    if (eqMode || eqBlend > 0) {
                        double wet = x * eqPreampCur;
                        for (int bi = 0; bi < 10; bi++)
                            wet = bandF[ch][bi].run(wet);
                        if (Double.isNaN(wet) || Double.isInfinite(wet)) {
                            bandF[ch][0].reset(); wet = x;
                        }
                        out[ch] = x * (1 - eqBlend) + wet * eqBlend;
                        continue;
                    }
                    x = low[ch].run(x); x = bassF[ch].run(x);
                    x = mid[ch].run(x); x = high[ch].run(x);
                    // multiband dynamics (complementary split)
                    double lo = mbLow[ch].run(x);
                    double hi = mbHigh[ch].run(x);
                    double md = x - lo - hi;
                    double[] bands = bandArr;
                    bands[0] = lo; bands[1] = md; bands[2] = hi;
                    double[] thr = THR;
                    double sum = 0;
                    for (int b = 0; b < 3; b++) {
                        double a = Math.abs(bands[b]);
                        mbEnv[ch][b] += (a > mbEnv[ch][b] ? 0.02 : 0.002)
                                * (a - mbEnv[ch][b]);
                        sum += bands[b] * mbGain(mbEnv[ch][b], thr[b]);
                    }
                    x = sum;
                    // psychoacoustic bass: harmonics of <120Hz
                    if (bassMix > 0) {
                        double bl = bassLp[ch].run(x);
                        double harm = Math.tanh(bl * 2.5) - bl * 0.8;
                        x += bassHp[ch].run(harm) * bassMix;
                    }
                    // transient shaper
                    double ax = Math.abs(x);
                    trFast[ch] += 0.05 * (ax - trFast[ch]);
                    trSlow[ch] += 0.002 * (ax - trSlow[ch]);
                    double tr = (trFast[ch] - trSlow[ch]) * 0.6;
                    x *= 1.0 + Math.max(-0.15, Math.min(0.25, tr));
                    // 4x oversampled harmonic exciter
                    if (excMix > 0) {
                        double hp = excHp[ch].run(x);
                        double acc = 0;
                        for (int k = 1; k <= 4; k++) {
                            double sub = excPrev[ch]
                                    + (hp - excPrev[ch]) * k / 4.0;
                            acc += Math.tanh(sub * 2.0);
                        }
                        excPrev[ch] = hp;
                        x += excLp[ch].run(acc / 4.0) * excMix;
                    }
                    out[ch] = x;
                }
                if (!eqMode && channels > 1) {
                    if (widen != 1.0) {
                        double m = (out[0]+out[1])/2;
                        double side = (out[0]-out[1])/2 * widen;
                        out[0] = m + side; out[1] = m - side;
                    }
                    if (cfMix > 0) { // crossfeed, delayed+lowpassed opposite
                        double[] cf = cfArr;
                        for (int ch = 0; ch < 2; ch++) {
                            int idx = cfIdx[ch] % cfLen;
                            cf[ch] = cfDelay[ch][idx];
                            cfDelay[ch][idx] = cfLp[ch].run(out[1-ch]);
                            cfIdx[ch] = idx + 1;
                        }
                        out[0] += cf[0] * cfMix;
                        out[1] += cf[1] * cfMix;
                    }
                    if (revMix > 0) {
                        double scale = sr / 44100.0;
                        for (int ch = 0; ch < 2; ch++) {
                            double wet = 0;
                            for (int k = 0; k < 8; k++) {
                                int len = Math.min(2199, (int)(COMB_TUNE[k] * scale) + ch * 23);
                                int idx = combIdx[ch*8+k] % len;
                                double y = combBuf[ch][k][idx];
                                combLp[ch*8+k] = y * 0.6 + combLp[ch*8+k] * 0.4;
                                combBuf[ch][k][idx] = out[ch] * 0.12 + combLp[ch*8+k] * revFb;
                                combIdx[ch*8+k] = idx + 1;
                                wet += y;
                            }
                            wet *= 0.25;
                            for (int k = 0; k < 4; k++) {
                                int len = Math.min(799, (int)(AP_TUNE[k] * scale) + ch * 23);
                                int idx = apIdx[ch*4+k] % len;
                                double bufv = apBuf[ch][k][idx];
                                double y = -wet + bufv;
                                apBuf[ch][k][idx] = wet + bufv * 0.5;
                                apIdx[ch*4+k] = idx + 1;
                                wet = y;
                            }
                            out[ch] += wet * revMix;
                        }
                    }
                }
                for (int ch = 0; ch < channels; ch++) {
                    double v = out[ch] * ((eqMode || eqBlend > 0)
                            ? 1.0 : gain);
                    double av = Math.abs(v);
                    if (av > 0.89)
                        v = Math.signum(v) * (0.89 + 0.08 *
                                Math.tanh((av - 0.89) / 0.08));
                    lcg = lcg * 6364136223846793005L + 1442695040888963407L;
                    double dither = ((lcg >>> 40) / 16777216.0 - 0.5) / 32768.0;
                    buf[i*channels+ch] = (short) Math.max(-32768,
                            Math.min(32767, Math.round((v + dither) * 32767)));
                }
            }
        }
    }

    private static volatile int appliedSpeed = 100;
    static void applySpeed(AudioTrack t) {
        try {
            android.content.Context c = klaudio.context();
            int sp = c != null ? klaudio.speed(c) : 100;
            if (sp == appliedSpeed && t == track) return;
            appliedSpeed = sp;
            t.setPlaybackParams(new android.media.PlaybackParams()
                    .setSpeed(sp / 100f).setPitch(1f)
                    .setAudioFallbackMode(
                        android.media.PlaybackParams
                            .AUDIO_FALLBACK_MODE_DEFAULT));
        } catch (Throwable ignored) {}
    }
    private static AudioTrack makeTrack(int sr, int ch) {
        int chMask = ch > 1 ? AudioFormat.CHANNEL_OUT_STEREO
                            : AudioFormat.CHANNEL_OUT_MONO;
        int minBuf = AudioTrack.getMinBufferSize(sr, chMask,
                AudioFormat.ENCODING_PCM_16BIT);
        return new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(sr).setChannelMask(chMask)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                // Cold-start: was max(minBuf*8, sr*ch*8) = 4s of
                // PCM; start threshold scales with buffer, so
                // first sound waited on a huge buffer. 1s still
                // absorbs network jitter (write loop paces).
                .setBufferSizeInBytes(Math.max(minBuf * 4, sr * ch * 2))
                .setTransferMode(AudioTrack.MODE_STREAM).build();
    }

    private static boolean runOnce(int myGen, String url, Object pCb,
            int resumeMs, boolean[] preparedFlag) throws Exception {
        MediaExtractor ex = null; MediaCodec codec = null;
        // AudioTrack is created lazily from the decoder's
        // actual output format (job11-task23). It used to be
        // built upfront from the container format and never
        // rebuilt when INFO_OUTPUT_FORMAT_CHANGED reported a
        // different rate, so e.g. HE-AAC SBR output at
        // 44.1kHz played through a 22.05kHz track: uniform
        // half-speed slow playback on every such song.
        final AudioTrack[] th = {null};
        final int[] trackSr = {0};
        final int[] trackCh = {0};
        long tCold = System.currentTimeMillis();
        try {
            ex = new MediaExtractor();
            HashMap<String,String> headers = new HashMap<String,String>();
            headers.put("User-Agent", "Mozilla/5.0 (Linux; Android 14; PJZ110) AppleWebKit/537.36");
            headers.put("Accept", "*/*");
            try { ex.setDataSource(url, headers); }
            catch (Throwable t2) { ex.setDataSource(url); }
            try {
                Class.forName("com.klmusic.app.data.klplaylog")
                    .getMethod("log", String.class).invoke(null,
                    "klplayer timing extractor="
                    + (System.currentTimeMillis() - tCold) + "ms");
            } catch (Throwable ignored) {}
            int trackIdx = -1; MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { trackIdx = i; fmt = f; break; }
            }
            if (trackIdx < 0) throw new IllegalStateException("no audio track");
            ex.selectTrack(trackIdx);
            if (resumeMs > 0) {
                try { ex.seekTo(resumeMs * 1000L,
                        MediaExtractor.SEEK_TO_CLOSEST_SYNC); }
                catch (Throwable ignored) {}
            }
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            // Decoder input channels vs output channels:
            // clamping the count without downmixing misaligned
            // every frame of >2ch sources and crashed the DSP
            // stage. Keep both; conversion below downmixes.
            final int[] srcCh = {fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2};
            if (srcCh[0] < 1) srcCh[0] = 2;
            final int[] outCh = {Math.min(2, srcCh[0])};
            final boolean[] pcmFloat = {false};
            if (fmt.containsKey(MediaFormat.KEY_DURATION))
                durationMs = (int) (fmt.getLong(MediaFormat.KEY_DURATION) / 1000);
            try { fmt.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT); } catch (Throwable ignored) {}
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();
            seekBaseMs = resumeMs;
            headBase = 0;
            Dsp dsp = new Dsp();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            boolean draining = false;
            long drainFedFrames = 0;
            short[] pcm = new short[16384];
            while (true) {
                synchronized (LOCK) { if (myGen != gen) return true; }
                if (seekRequestMs >= 0) {
                    int ms = seekRequestMs; seekRequestMs = -1;
                    ex.seekTo(ms * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                    codec.flush();
                    if (th[0] != null) {
                        try { th[0].pause(); th[0].flush(); th[0].play(); }
                        catch (Throwable ignored) {}
                    }
                    dsp.reset();
                    outputDone = false;
                    draining = false;
                    drainFedFrames = 0;
                    seekBaseMs = ms;
                    headBase = th[0] == null ? 0
                            : th[0].getPlaybackHeadPosition() & 0xffffffffL;
                    inputDone = false;
                    if (paused && th[0] != null) {
                        try { th[0].pause(); } catch (Throwable ignored) {}
                    }
                }
                // While paused before the first buffer, still
                // decode once so the track is created and
                // onPrepared fires; the write loop below holds.
                if (paused && th[0] != null) {
                    synchronized (LOCK) { LOCK.wait(200); }
                    continue;
                }
                // S2 EOS drain: decoder is done but the
                // stem output lags ~6s behind; feed
                // silence (paced by the blocking track
                // write, like real audio) until the tail
                // has been emitted, instead of closing
                // the track and truncating every song.
                // Seek above cancels drain and resumes
                // decoding; failure/overload disarms stem
                // and ends drain; 20s of fed silence caps
                // a hung separator.
                if (outputDone) {
                    if (!draining) {
                        if (!dsp.stemDrainNeeded()
                                || th[0] == null) break;
                        dsp.stemBeginDrain();
                        draining = true;
                        drainFedFrames = 0;
                        status = "分轨排空曲尾中";
                    }
                    if (dsp.stemDrainDone()) break;
                    if (drainFedFrames > (long) sampleRate * 20) {
                        status = "分轨曲尾排空超时，已结束";
                        break;
                    }
                    int df = 4096;
                    if (pcm.length < df * outCh[0])
                        pcm = new short[df * outCh[0]];
                    java.util.Arrays.fill(pcm, 0,
                            df * outCh[0], (short) 0);
                    dsp.process(pcm, df, outCh[0], sampleRate);
                    drainFedFrames += df;
                    int written = 0;
                    while (written < df * outCh[0]) {
                        synchronized (LOCK) {
                            if (myGen != gen) return true;
                        }
                        if (paused) {
                            synchronized (LOCK) {
                                LOCK.wait(200);
                            }
                            continue;
                        }
                        int w = th[0].write(pcm, written,
                                df * outCh[0] - written);
                        if (w <= 0) { Thread.sleep(5); continue; }
                        written += w;
                    }
                    continue;
                }
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(2000);
                    if (inIdx >= 0) {
                        ByteBuffer in = codec.getInputBuffer(inIdx);
                        int size = ex.readSampleData(in, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size,
                                    ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 2000);
                if (outIdx >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0)
                        outputDone = true;
                    ByteBuffer out = codec.getOutputBuffer(outIdx);
                    if (out != null && info.size > 0) {
                        out.position(info.offset);
                        out.limit(info.offset + info.size);
                        out.order(ByteOrder.LITTLE_ENDIAN);
                        // Some decoders output float PCM despite
                        // the PCM16 request; reading it as short
                        // is garbage. Convert + downmix to the
                        // AudioTrack channel count here, before
                        // any DSP/model processing.
                        int bytesPer = pcmFloat[0] ? 4 : 2;
                        int frames = info.size / (bytesPer * srcCh[0]);
                        if (pcm.length < frames * outCh[0])
                            pcm = new short[frames * outCh[0]];
                        if (pcmFloat[0]) {
                            java.nio.FloatBuffer fb = out.asFloatBuffer();
                            for (int i = 0; i < frames; i++)
                                for (int ch = 0; ch < outCh[0]; ch++) {
                                    float v = fb.get(i * srcCh[0] + ch);
                                    pcm[i * outCh[0] + ch] = (short) Math.max(-32768,
                                            Math.min(32767, Math.round(v * 32767f)));
                                }
                        } else if (srcCh[0] == outCh[0]) {
                            out.asShortBuffer().get(pcm, 0, frames * outCh[0]);
                        } else {
                            java.nio.ShortBuffer sb = out.asShortBuffer();
                            for (int i = 0; i < frames; i++)
                                for (int ch = 0; ch < outCh[0]; ch++)
                                    pcm[i * outCh[0] + ch] = sb.get(i * srcCh[0] + ch);
                        }
                        if (th[0] == null || trackNeedsRecreate(
                                trackSr[0], trackCh[0],
                                sampleRate, outCh[0])) {
                            if (th[0] != null) {
                                // Old head counts frames at the
                                // OLD track rate trackSr[0];
                                // sampleRate may already be the
                                // new decoder rate, so
                                // getCurrentPosition() here would
                                // halve/inflate progress.
                                try {
                                    long oldHead = th[0]
                                        .getPlaybackHeadPosition()
                                        & 0xffffffffL;
                                    seekBaseMs = positionMs(
                                        seekBaseMs, oldHead,
                                        headBase, trackSr[0],
                                        durationMs);
                                } catch (Throwable ignored) {}
                                synchronized (LOCK) {
                                    if (track == th[0]) {
                                        track = null;
                                        trackSampleRate = 0;
                                    }
                                }
                                try { th[0].pause(); th[0].flush();
                                      th[0].stop(); th[0].release(); }
                                catch (Throwable ignored) {}
                                th[0] = null;
                            }
                            AudioTrack nt = makeTrack(sampleRate, outCh[0]);
                            synchronized (LOCK) {
                                if (myGen != gen) {
                                    nt.release(); return true;
                                }
                                trackSampleRate = sampleRate;
                                track = nt;
                            }
                            th[0] = nt;
                            trackSr[0] = sampleRate;
                            trackCh[0] = outCh[0];
                            nt.setVolume(volume);
                            applySpeed(nt);
                            headBase = nt.getPlaybackHeadPosition()
                                    & 0xffffffffL;
                            if (paused) {
                                try { nt.pause(); }
                                catch (Throwable ignored) {}
                            } else nt.play();
                            playing = true;
                            if (overloadLevel == 0) status = "DSP处理中";
                            if (!preparedFlag[0]) {
                                preparedFlag[0] = true;
                                try {
                                    Class.forName(
                                        "com.klmusic.app.data.klplaylog")
                                        .getMethod("log", String.class)
                                        .invoke(null,
                                        "klplayer timing first-frame="
                                        + (System.currentTimeMillis()
                                                - tCold) + "ms");
                                } catch (Throwable ignored) {}
                                fire(pCb, "onPrepared",
                                    new Class<?>[]{android.media.MediaPlayer.class},
                                    new Object[]{null});
                            }
                        }
                        if (th[0] != null) applySpeed(th[0]);
                        dsp.process(pcm, frames, outCh[0], sampleRate);
                        int written = 0;
                        while (written < frames * outCh[0]) {
                            synchronized (LOCK) { if (myGen != gen) return true; }
                            if (paused) {
                                synchronized (LOCK) { LOCK.wait(200); }
                                continue;
                            }
                            int w = th[0].write(pcm, written, frames * outCh[0] - written);
                            if (w <= 0) { Thread.sleep(5); continue; }
                            written += w;
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                        sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        srcCh[0] = Math.max(1,
                                of.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                        outCh[0] = Math.min(2, srcCh[0]);
                    }
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING))
                        pcmFloat[0] = of.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                == AudioFormat.ENCODING_PCM_FLOAT;
                }
            }
            // let buffered audio play out
            long endWait = System.currentTimeMillis() + 3000;
            while (System.currentTimeMillis() < endWait) {
                synchronized (LOCK) { if (myGen != gen) return true; }
                if (getCurrentPosition() >= durationMs - 300) break;
                Thread.sleep(100);
            }
            // Premature EOS = network dropped mid-song (extractor
            // returns -1 instead of throwing on switch). Retry
            // from current position instead of skipping track.
            int pos = getCurrentPosition();
            if (durationMs > 15000 && pos < durationMs - 8000
                    && pos < durationMs * 0.92) {
                throw new java.io.IOException(
                        "premature eos pos=" + pos);
            }
            playing = false;
            status = "播放完成";
            return true;
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Throwable ignored) {}
            try { if (ex != null) ex.release(); } catch (Throwable ignored) {}
            if (th[0] != null) {
                synchronized (LOCK) { if (track == th[0]) track = null; }
                try { th[0].pause(); th[0].flush(); th[0].stop();
                      th[0].release(); }
                catch (Throwable ignored) {}
            }
        }
    }

    /** 3.0.83 network-switch retry: reopen stream at current
     *  position with backoff (1/2/4/8/15/30s) instead of
     *  erroring/skipping when WiFi<->mobile changes mid-song.
     *  Local files do not retry. */
    private static void runLoop(int myGen, String url, Object pCb,
            Object eCb, Object cCb) {
        try { android.os.Process.setThreadPriority(
                android.os.Process.THREAD_PRIORITY_URGENT_AUDIO); }
        catch (Throwable ignored) {}
        boolean[] preparedFlag = new boolean[1];
        int resumeMs = 0;
        boolean remote = url != null
                && (url.startsWith("http://")
                    || url.startsWith("https://"));
        long[] backoff = {1000, 2000, 4000, 8000, 15000, 30000};
        for (int attempt = 0; ; attempt++) {
            try {
                boolean done = runOnce(myGen, url, pCb,
                        resumeMs, preparedFlag);
                synchronized (LOCK) { if (myGen != gen) return; }
                if (done && preparedFlag[0]
                        && "播放完成".equals(status)) {
                    fire(cCb, "onCompletion",
                            new Class<?>[]{android.media.MediaPlayer.class},
                            new Object[]{null});
                }
                return;
            } catch (Throwable e) {
                synchronized (LOCK) { if (myGen != gen) return; }
                if (!remote || attempt >= backoff.length) {
                    playing = false;
                    status = "解码失败";
                    if (!preparedFlag[0]) {
                        fire(eCb, "onError",
                                new Class<?>[]{android.media.MediaPlayer.class, int.class, int.class},
                                new Object[]{null, 1, 0});
                    } else {
                        fire(cCb, "onCompletion",
                                new Class<?>[]{android.media.MediaPlayer.class},
                                new Object[]{null});
                    }
                    return;
                }
                resumeMs = Math.max(resumeMs, getCurrentPosition());
                status = "网络切换，重连中…";
                long end = System.currentTimeMillis()
                        + backoff[attempt];
                while (System.currentTimeMillis() < end) {
                    synchronized (LOCK) {
                        if (myGen != gen) return;
                        try { LOCK.wait(200); }
                        catch (InterruptedException ie) { return; }
                    }
                }
            }
        }
    }
}
