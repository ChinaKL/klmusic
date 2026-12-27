import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.*;
import ai.onnxruntime.*;

/** 3.0.104 vocal separation (MDX-Net UVR_MDXNET_9482,
 *  standard tier; extreme tier model download only,
 *  engine for RoFormer pending). Whole-song preprocess
 *  + cache, progress in status. Model NOT bundled:
 *  user downloads from official release or imports.
 *  Attribution: UVR team (Anjok07/aufr33/kuielab),
 *  MDX-Net; extreme: musetric Duality student
 *  Apache-2.0. See THIRD_PARTY_NOTICES. */
public final class klvocal {
    public static final String STD_URL =
        "https://github.com/TRvlvr/model_repo/releases/download/"
        + "all_public_uvr_models/UVR_MDXNET_9482.onnx";
    public static final long STD_SIZE = 29704436L;
    public static final String STD_SHA256 =
        "f4f365207c56deb115bceedff3ad8fe98a751c745f9e370cecec6226b8b47184";
    private static volatile String verifiedKey = "";
    public static final String EXT_URL =
        "https://huggingface.co/musetric/"
        + "mel-band-roformer-duality-student-onnx/resolve/main/"
        + "duality_student_core_t1100.onnx";
    public static final long EXT_SIZE = 218784435L;
    private static volatile String status = "未下载模型";
    private static volatile boolean busy = false;
    private klvocal() {}
    public static String status() { return status; }
    public static boolean busy() { return busy; }
    public static File dir(Context c) {
        File d = new File(c.getFilesDir(), "vocal");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    public static File stdModel(Context c) {
        return new File(dir(c), "UVR_MDXNET_9482.onnx");
    }
    public static String sha256(File f) {
        try {
            java.security.MessageDigest md =
                    java.security.MessageDigest.getInstance("SHA-256");
            InputStream in = new FileInputStream(f);
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            in.close();
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest())
                sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Throwable t) { return ""; }
    }
    public static boolean stdReady(Context c) {
        File f = stdModel(c);
        if (f.length() != STD_SIZE) return false;
        String key = f.length() + ":" + f.lastModified();
        if (key.equals(verifiedKey)) return true;
        boolean ok = STD_SHA256.equals(sha256(f));
        if (ok) verifiedKey = key;
        return ok;
    }
    public static String stateLabel(Context c) {
        if (busy) return status;
        if (stdReady(c)) return "标准模型已就绪（"
                + (stdModel(c).length() / 1048576) + "MB）";
        return "标准模型未下载（约28.3MB）";
    }
    /** Download with Range resume. */
    public static void downloadStd(final Context c) {
        if (busy) return; busy = true;
        new Thread(new Runnable() { public void run() {
            try {
                File f = stdModel(c);
                long have = f.exists() ? f.length() : 0;
                HttpURLConnection conn = (HttpURLConnection)
                        new URL(STD_URL).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                if (have > 0) conn.setRequestProperty(
                        "Range", "bytes=" + have + "-");
                int code = conn.getResponseCode();
                if (code != 200 && code != 206)
                    throw new IOException("HTTP " + code);
                if (code == 200) have = 0;
                InputStream in = conn.getInputStream();
                OutputStream out = new FileOutputStream(f, have > 0);
                byte[] buf = new byte[65536]; int n; long got = have;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n); got += n;
                    status = "下载模型 " + (got * 100 / STD_SIZE)
                            + "%（" + (got / 1048576) + "/28MB）";
                }
                out.close(); in.close();
                if (f.length() == STD_SIZE && !stdReady(c)) {
                    f.delete(); verifiedKey = "";
                    status = "模型校验失败（SHA-256不符）已删除，点重试下载";
                } else {
                    status = stdReady(c) ? "标准模型已就绪（校验通过）"
                            : "下载不完整，点重试续传";
                }
            } catch (Throwable t) {
                status = "下载失败：" + t.getMessage() + "，点重试续传";
            } finally { busy = false; }
        } }, "kl-vocal-dl").start();
    }
    public static void importModel(Context c, InputStream in)
            throws Exception {
        File f = stdModel(c);
        OutputStream out = new FileOutputStream(f);
        byte[] buf = new byte[65536]; int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.close(); in.close();
        if (stdReady(c)) {
            status = "标准模型已导入（校验通过）";
        } else {
            f.delete(); verifiedKey = "";
            status = "导入校验失败：不是官方标准模型（SHA-256不符）已删除";
        }
    }
    // ---- FFT / STFT (n_fft=4096 hop=1024 dim_f=2048 dim_t=256)
    static final int NFFT = 4096, HOP = 1024, DIMF = 2048, DIMT = 256;
    static final int CHUNK = HOP * (DIMT - 1);
    static final double[] WIN = new double[NFFT];
    static { for (int i = 0; i < NFFT; i++)
        WIN[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / NFFT); }
    static void fft(double[] re, double[] im, boolean inv) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = 2 * Math.PI / len * (inv ? 1 : -1);
            double wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cwr = 1, cwi = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = i + k + len / 2;
                    double vr = re[b] * cwr - im[b] * cwi;
                    double vi = re[b] * cwi + im[b] * cwr;
                    re[b] = re[a] - vr; im[b] = im[a] - vi;
                    re[a] += vr; im[a] += vi;
                    double nwr = cwr * wr - cwi * wi;
                    cwi = cwr * wi + cwi * wr; cwr = nwr;
                }
            }
        }
        if (inv) for (int i = 0; i < n; i++) {
            re[i] /= n; im[i] /= n;
        }
    }
    /** Separate stereo float[2][N] at 44100. Returns vocals. */
    public static float[][] separate(Context c, float[][] mix)
            throws Exception {
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions so = new OrtSession.SessionOptions();
        so.setIntraOpNumThreads(4);
        OrtSession sess = env.createSession(
                stdModel(c).getAbsolutePath(), so);
        int n = mix[0].length, pad = CHUNK;
        int total = n + pad * 2;
        float[][] padded = new float[2][total];
        for (int ch = 0; ch < 2; ch++)
            for (int i = 0; i < total; i++) {
                int idx = i - pad;
                if (idx < 0) idx = -idx;
                if (idx >= n) idx = 2 * n - 2 - idx;
                padded[ch][i] = mix[ch][Math.max(0,
                        Math.min(n - 1, idx))];
            }
        double[][] voc = new double[2][total];
        double[] wacc = new double[total];
        double[] fade = new double[CHUNK];
        for (int i = 0; i < CHUNK; i++)
            fade[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / CHUNK)
                    + 1e-3;
        int step = CHUNK * 3 / 4;
        int chunks = Math.max(1, (total - CHUNK) / step + 1);
        int done = 0;
        double[] re = new double[NFFT], im = new double[NFFT];
        for (int st = 0; st + CHUNK <= total; st += step) {
            float[] inp = new float[4 * DIMF * DIMT];
            for (int ch = 0; ch < 2; ch++) {
                for (int t = 0; t < DIMT; t++) {
                    for (int i = 0; i < NFFT; i++) {
                        int idx = st + t * HOP + i - NFFT / 2;
                        double v = (idx >= 0 && idx < total)
                                ? padded[ch][idx] : 0;
                        re[i] = v * WIN[i]; im[i] = 0;
                    }
                    fft(re, im, false);
                    for (int f = 0; f < DIMF; f++) {
                        inp[(ch * 2) * DIMF * DIMT + f * DIMT + t]
                                = (float) re[f];
                        inp[(ch * 2 + 1) * DIMF * DIMT + f * DIMT + t]
                                = (float) im[f];
                    }
                }
            }
            long[] shape = {1, 4, DIMF, DIMT};
            OnnxTensor tensor = OnnxTensor.createTensor(env,
                    FloatBuffer.wrap(inp), shape);
            OrtSession.Result res = sess.run(
                    java.util.Collections.singletonMap("input", tensor));
            float[][][][] out = (float[][][][]) res.get(0).getValue();
            tensor.close(); res.close();
            for (int ch = 0; ch < 2; ch++) {
                double[] acc = new double[NFFT + HOP * (DIMT - 1)];
                double[] ws = new double[acc.length];
                for (int t = 0; t < DIMT; t++) {
                    java.util.Arrays.fill(re, 0);
                    java.util.Arrays.fill(im, 0);
                    for (int f = 0; f < DIMF; f++) {
                        re[f] = out[0][ch * 2][f][t];
                        im[f] = out[0][ch * 2 + 1][f][t];
                        if (f > 0) {
                            re[NFFT - f] = re[f];
                            im[NFFT - f] = -im[f];
                        }
                    }
                    fft(re, im, true);
                    for (int i = 0; i < NFFT; i++) {
                        acc[t * HOP + i] += re[i] * WIN[i];
                        ws[t * HOP + i] += WIN[i] * WIN[i];
                    }
                }
                for (int i = 0; i < CHUNK; i++) {
                    int idx = NFFT / 2 + i;
                    double v = acc[idx] / Math.max(ws[idx], 1e-10);
                    voc[ch][st + i] += v * fade[i];
                }
            }
            for (int i = 0; i < CHUNK; i++) wacc[st + i] += fade[i];
            done++;
            status = "分离中 " + (done * 100 / chunks) + "%（"
                    + done + "/" + chunks + " 段）";
            if (st + step + CHUNK > total && st != total - CHUNK
                    && total - CHUNK > st) st = total - CHUNK - step;
        }
        sess.close();
        float[][] result = new float[2][n];
        for (int ch = 0; ch < 2; ch++)
            for (int i = 0; i < n; i++)
                result[ch][i] = (float) (voc[ch][pad + i]
                        / Math.max(wacc[pad + i], 1e-10));
        return result;
    }
    public static void writeWav(File f, float[][] x) throws Exception {
        int n = x[0].length;
        DataOutputStream o = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(f)));
        int data = n * 4;
        o.writeBytes("RIFF"); le32(o, 36 + data);
        o.writeBytes("WAVEfmt "); le32(o, 16);
        le16(o, 1); le16(o, 2); le32(o, 44100); le32(o, 44100 * 4);
        le16(o, 4); le16(o, 16);
        o.writeBytes("data"); le32(o, data);
        for (int i = 0; i < n; i++) for (int ch = 0; ch < 2; ch++) {
            int v = Math.round(Math.max(-1f, Math.min(1f, x[ch][i]))
                    * 32767);
            o.write(v & 0xff); o.write((v >> 8) & 0xff);
        }
        o.close();
    }
    private static void le32(DataOutputStream o, int v)
            throws Exception {
        o.write(v & 0xff); o.write((v >> 8) & 0xff);
        o.write((v >> 16) & 0xff); o.write((v >> 24) & 0xff);
    }
    private static void le16(DataOutputStream o, int v)
            throws Exception {
        o.write(v & 0xff); o.write((v >> 8) & 0xff);
    }
    /** Decode audio file to stereo float at 44100 (linear resample). */
    public static float[][] decode(File f) throws Exception {
        android.media.MediaExtractor ex =
                new android.media.MediaExtractor();
        ex.setDataSource(f.getAbsolutePath());
        int track = -1; android.media.MediaFormat fmt = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            android.media.MediaFormat mf = ex.getTrackFormat(i);
            if (mf.getString(android.media.MediaFormat.KEY_MIME)
                    .startsWith("audio/")) {
                track = i; fmt = mf; break;
            }
        }
        if (track < 0) throw new IOException("没有音频轨");
        ex.selectTrack(track);
        int sr = fmt.getInteger(
                android.media.MediaFormat.KEY_SAMPLE_RATE);
        int ch = fmt.getInteger(
                android.media.MediaFormat.KEY_CHANNEL_COUNT);
        android.media.MediaCodec codec =
                android.media.MediaCodec.createDecoderByType(
                        fmt.getString(
                            android.media.MediaFormat.KEY_MIME));
        codec.configure(fmt, null, null, 0); codec.start();
        java.io.ByteArrayOutputStream pcm =
                new java.io.ByteArrayOutputStream();
        android.media.MediaCodec.BufferInfo info =
                new android.media.MediaCodec.BufferInfo();
        boolean eos = false;
        while (!eos) {
            int inIdx = codec.dequeueInputBuffer(10000);
            if (inIdx >= 0) {
                ByteBuffer ib = codec.getInputBuffer(inIdx);
                int sz = ex.readSampleData(ib, 0);
                if (sz < 0) {
                    codec.queueInputBuffer(inIdx, 0, 0, 0,
                            android.media.MediaCodec
                                    .BUFFER_FLAG_END_OF_STREAM);
                } else {
                    codec.queueInputBuffer(inIdx, 0, sz,
                            ex.getSampleTime(), 0);
                    ex.advance();
                }
            }
            int outIdx = codec.dequeueOutputBuffer(info, 10000);
            if (outIdx >= 0) {
                ByteBuffer ob = codec.getOutputBuffer(outIdx);
                byte[] b = new byte[info.size];
                ob.get(b); pcm.write(b);
                codec.releaseOutputBuffer(outIdx, false);
                if ((info.flags & android.media.MediaCodec
                        .BUFFER_FLAG_END_OF_STREAM) != 0) eos = true;
            }
        }
        codec.stop(); codec.release(); ex.release();
        byte[] raw = pcm.toByteArray();
        int frames = raw.length / (2 * ch);
        int outFrames = (int) ((long) frames * 44100 / sr);
        float[][] out = new float[2][outFrames];
        for (int i = 0; i < outFrames; i++) {
            double srcPos = (double) i * sr / 44100;
            int j = Math.min(frames - 1, (int) srcPos);
            for (int c = 0; c < 2; c++) {
                int cc = Math.min(c, ch - 1);
                int off = (j * ch + cc) * 2;
                int v = (raw[off] & 0xff) | (raw[off + 1] << 8);
                out[c][i] = v / 32768f;
            }
        }
        return out;
    }
    /** Full preprocess: song file -> vocals/instrumental wav cache. */
    public static void processSong(final Context c, final File song) {
        if (busy) return; busy = true;
        new Thread(new Runnable() { public void run() {
            try {
                status = "解码歌曲中";
                float[][] mix = decode(song);
                float[][] voc = separate(c, mix);
                float[][] inst = new float[2][mix[0].length];
                for (int ch = 0; ch < 2; ch++)
                    for (int i = 0; i < mix[0].length; i++)
                        inst[ch][i] = mix[ch][i] - voc[ch][i] * 1.007f;
                writeWav(new File(dir(c), "vocals.wav"), voc);
                writeWav(new File(dir(c), "instrumental.wav"), inst);
                writeWav(new File(dir(c), "mix.wav"), mix);
                status = "分离完成，可调人声音量播放";
            } catch (Throwable t) {
                status = "分离失败：" + t.getMessage();
            } finally { busy = false; }
        } }, "kl-vocal").start();
    }
    /** Mix stems with vocal gain 0..100, write karaoke.wav. */
    public static File mixStems(Context c, int vocalPct)
            throws Exception {
        float[][] voc = decode(new File(dir(c), "vocals.wav"));
        float[][] inst = decode(new File(dir(c), "instrumental.wav"));
        int n = Math.min(voc[0].length, inst[0].length);
        float[][] out = new float[2][n];
        float g = vocalPct / 100f;
        for (int ch = 0; ch < 2; ch++)
            for (int i = 0; i < n; i++)
                out[ch][i] = inst[ch][i] + voc[ch][i] * g;
        File f = new File(dir(c), "karaoke.wav");
        writeWav(f, out);
        return f;
    }
}
