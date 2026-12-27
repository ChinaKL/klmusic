import android.content.Context;
import android.content.SharedPreferences;
import android.app.Activity;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import android.os.Looper;

/** Audio enhancement v4 (3.0.68): own DSP in
 * klplayer (extractor/codec/AudioTrack chain).
 * No system audiofx classes at all. This class
 * only holds prefs + lyrics badge. */
public final class klaudio {
    private static Context app;
    private static Handler handler;
    private static boolean polling = false;
    private static WeakReference<Activity> actRef;
    private static TextView badgeView;
    private static long badgeTickAt = 0;
    private static boolean shimmerRunning = false;

    private klaudio() {}

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("klaudio", Context.MODE_PRIVATE);
    }
    private static volatile int version = 0;
    public static int version() { return version; }
    public static boolean master(Context c) {
        return prefs(c).getBoolean("master", true)
                && !prefs(c).getBoolean("eqOn", false);
    }
    /** Equalizer and enhancement are mutually exclusive:
     *  turning one on turns the other off. */
    public static boolean eqOn(Context c) {
        return prefs(c).getBoolean("eqOn", false);
    }
    public static int get(Context c, String k, int d) {
        return prefs(c).getInt(k, d);
    }
    public static void put(Context c, String k, int v) {
        prefs(c).edit().putInt(k, v).apply(); version++; apply();
    }
    public static void putMaster(Context c, boolean v) {
        android.content.SharedPreferences.Editor e = prefs(c).edit()
                .putBoolean("master", v);
        if (v) e.putBoolean("eqOn", false);
        e.apply(); version++; apply();
    }
    public static void putEqOn(Context c, boolean v) {
        android.content.SharedPreferences.Editor e = prefs(c).edit()
                .putBoolean("eqOn", v);
        if (v) e.putBoolean("master", false);
        e.apply(); version++;
        if (v) hideBadge();
        apply();
    }
    public static String status() { return klplayer.status(); }
    /** 3.0.105: audio entry/page failures must not be silent.
     *  Append stack to Download/KL音乐崩溃日志/ + filesDir. */
    public static void logAudioEntryError(Context c, Throwable t) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            t.printStackTrace(new java.io.PrintWriter(sw));
            String body = new java.util.Date() + " audio-entry\n"
                    + sw + "\n";
            try {
                java.io.File d = new java.io.File(
                        android.os.Environment
                            .getExternalStoragePublicDirectory(
                                android.os.Environment.DIRECTORY_DOWNLOADS),
                        "KL音乐崩溃日志");
                d.mkdirs();
                java.io.FileWriter w = new java.io.FileWriter(
                        new java.io.File(d, "audio-entry-error.txt"), true);
                w.write(body); w.close();
            } catch (Throwable ignored) {}
            if (c != null) {
                java.io.FileWriter w = new java.io.FileWriter(
                        new java.io.File(c.getFilesDir(),
                                "audio-entry-error.txt"), true);
                w.write(body); w.close();
            }
        } catch (Throwable ignored) {}
    }
    public static Context context() {
        Activity a = actRef == null ? null : actRef.get();
        return a != null ? a : app;
    }
    public static String preset(Context c) {
        return prefs(c).getString("preset", "smart");
    }
    public static void putPreset(Context c, String v) {
        prefs(c).edit().putString("preset", v).apply(); version++;
    }
    public static int band(Context c, int i) {
        return prefs(c).getInt("band" + i, 0);
    }
    public static void putBand(Context c, int i, int v) {
        prefs(c).edit().putInt("band" + i, v).apply(); version++;
    }
    /** 音质提升模型 (neural BWE): independent switch,
     *  decoupled from 音效增强 master/EQ (3.0.106). */
    public static boolean extreme(Context c) {
        return prefs(c).getBoolean("extreme", false);
    }
    public static void putExtreme(Context c, boolean v) {
        prefs(c).edit().putBoolean("extreme", v).apply(); version++;
        if (v) klneural.ensure(c);
    }
    /** 3.0.135 realtime stem separation (task154):
     *  independent switch, decoupled from 音效/均衡/
     *  音质提升. vocalPct/accompPct are emit gains. */
    public static boolean stemOn(Context c) {
        return prefs(c).getBoolean("stemOn", false);
    }
    public static void putStemOn(Context c, boolean v) {
        prefs(c).edit().putBoolean("stemOn", v).apply(); version++;
        if (v) klneural.ensure(c);
    }
    /** 3.0.104 音效与倍速 / 音质设置 (B版). */
    public static boolean fxOn(Context c) {
        return prefs(c).getBoolean("fxOn", true);
    }
    public static void putFxOn(Context c, boolean v) {
        prefs(c).edit().putBoolean("fxOn", v).apply(); version++;
    }
    /** 0=省电 1=均衡 2=高音质 */
    public static int procMode(Context c) {
        return prefs(c).getInt("procMode", 1);
    }
    public static void putProcMode(Context c, int v) {
        prefs(c).edit().putInt("procMode", v).apply(); version++;
    }
    public static boolean perDevice(Context c) {
        return prefs(c).getBoolean("perDevice", false);
    }
    public static void putPerDevice(Context c, boolean v) {
        prefs(c).edit().putBoolean("perDevice", v).apply(); version++;
    }
    /** speed x100, 50..200 */
    public static int speed(Context c) {
        int s = prefs(c).getInt("speed", 100);
        return s < 50 ? 50 : (s > 200 ? 200 : s);
    }
    public static void putSpeed(Context c, int v) {
        prefs(c).edit().putInt("speed", v).apply(); version++;
    }
    /** per-source quality ordinal, -1 = follow global */
    public static int srcQuality(Context c, String src) {
        return prefs(c).getInt("q_" + src, -1);
    }
    public static void putSrcQuality(Context c, String src, int v) {
        prefs(c).edit().putInt("q_" + src, v).apply(); version++;
    }
    public static boolean meteredFollow(Context c) {
        return prefs(c).getBoolean("meteredFollow", true);
    }
    public static void putMeteredFollow(Context c, boolean v) {
        prefs(c).edit().putBoolean("meteredFollow", v).apply(); version++;
    }
    /** Effective ordinal for a source: per-source choice,
     *  else global; on metered network with follow off,
     *  drop one tier (floor 0). */
    public static int effQuality(Context c, String src, int globalOrd) {
        int q = srcQuality(c, src);
        if (q < 0) q = globalOrd;
        if (!meteredFollow(c) && isMetered(c) && q > 0) q--;
        return q;
    }
    public static boolean isMetered(Context c) {
        try {
            android.net.ConnectivityManager cm =
                (android.net.ConnectivityManager) c.getSystemService(
                    Context.CONNECTIVITY_SERVICE);
            return cm != null && cm.isActiveNetworkMetered();
        } catch (Throwable t) { return false; }
    }
    /** Current output device label, realtime. */
    public static String outputLabel(Context c) {
        try {
            android.media.AudioManager am =
                (android.media.AudioManager) c.getSystemService(
                    Context.AUDIO_SERVICE);
            if (am == null) return "未知";
            android.media.AudioDeviceInfo[] devs =
                am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS);
            String best = null; int bestPri = -1;
            for (android.media.AudioDeviceInfo d : devs) {
                int t = d.getType(); int pri; String name;
                switch (t) {
                    case android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                    case android.media.AudioDeviceInfo.TYPE_BLE_HEADSET:
                        pri = 5; name = "蓝牙"; break;
                    case android.media.AudioDeviceInfo.TYPE_USB_HEADSET:
                    case android.media.AudioDeviceInfo.TYPE_USB_DEVICE:
                        pri = 4; name = "USB"; break;
                    case android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                    case android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET:
                        pri = 3; name = "有线耳机"; break;
                    case android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
                        pri = 1; name = "手机扬声器"; break;
                    default: continue;
                }
                CharSequence pn = d.getProductName();
                String label = name + (pn != null && pn.length() > 0
                        && pri > 1 ? " · " + pn : "");
                if (pri > bestPri) { bestPri = pri; best = label; }
            }
            return best != null ? best : "手机扬声器";
        } catch (Throwable t) { return "未知"; }
    }
    /** Global playback quality ordinal, realtime from
     *  LibraryRepo store file (playbackQuality name). */
    public static int globalQuality(Context c) {
        try {
            java.io.File[] fs = c.getFilesDir().listFiles();
            if (fs != null) for (java.io.File f : fs) {
                if (!f.getName().startsWith("library")) continue;
                String t = new String(java.nio.file.Files
                        .readAllBytes(f.toPath()), "UTF-8");
                org.json.JSONObject o = new org.json.JSONObject(t);
                String q = o.optString("playbackQuality", "");
                if ("SMOOTH".equals(q)) return 0;
                if ("LOSSLESS".equals(q)) return 2;
                if ("STANDARD".equals(q)) return 1;
            }
        } catch (Throwable ignored) {}
        return 1;
    }
    /** AudioQuality labels realtime via reflection. */
    public static String[] qualityLabels() {
        try {
            Class<?> cls = Class.forName(
                    "com.klmusic.app.data.AudioQuality");
            Object[] vals = (Object[]) cls.getMethod("values")
                    .invoke(null);
            String[] out = new String[vals.length];
            for (int i = 0; i < vals.length; i++)
                out[i] = (String) cls.getMethod("getLabel")
                        .invoke(vals[i]);
            return out;
        } catch (Throwable t) {
            return new String[]{"流畅", "标准", "无损"};
        }
    }
    private static final String[] DEV_KEYS =
        {"eq","exciter","bass","virt","loud","reverb"};
    public static void saveDeviceProfile(Context c) {
        String dev = outputLabel(c);
        SharedPreferences.Editor e = prefs(c).edit();
        for (String k : DEV_KEYS)
            e.putInt("dev_" + dev + "_" + k, get(c, k, 0));
        for (int i = 0; i < 10; i++)
            e.putInt("dev_" + dev + "_band" + i, band(c, i));
        e.apply();
    }
    public static void applyDeviceProfile(Context c) {
        if (!perDevice(c)) return;
        String dev = outputLabel(c);
        if (!prefs(c).contains("dev_" + dev + "_eq")) return;
        SharedPreferences.Editor e = prefs(c).edit();
        for (String k : DEV_KEYS)
            e.putInt(k, prefs(c).getInt("dev_" + dev + "_" + k, 0));
        for (int i = 0; i < 10; i++)
            e.putInt("band" + i,
                    prefs(c).getInt("dev_" + dev + "_band" + i, 0));
        e.apply(); version++;
    }
    public static boolean badge(Context c) {
        return prefs(c).getBoolean("badge", false);
    }
    public static void putBadge(Context c, boolean v) {
        prefs(c).edit().putBoolean("badge", v).apply();
        if (!v) hideBadge();
    }

    /** Called from lyrics page composition (di1). Shows
     *  the gold shimmer badge while enhancement is on
     *  and the badge switch is enabled (default off). */
    public static synchronized void badgeTick() {
        // Badge is composed on the lyrics page now
        // (klhomegrid.proBadge); no overlay window.
        hideBadge();
        return;
    }
    private static synchronized void badgeTickOld() {
        badgeTickAt = System.currentTimeMillis();
        if (app == null || !master(app) || !badge(app)) {
            hideBadge(); return;
        }
        Activity a = actRef == null ? null : actRef.get();
        if (a == null || a.isFinishing()) return;
        FrameLayout decor0 = (FrameLayout)
                a.getWindow().getDecorView();
        if (badgeView != null && badgeView.getParent() == decor0) {
            badgeView.setVisibility(View.VISIBLE);
            badgeView.bringToFront();
            startShimmer();
            return;
        }
        if (badgeView != null && badgeView.getParent() != null) {
            ((android.view.ViewGroup) badgeView.getParent())
                    .removeView(badgeView);
            badgeView = null;
        }
        try {
            float dp = a.getResources().getDisplayMetrics().density;
            TextView t = new TextView(a);
            t.setText("Pro sound quality");
            t.setTextSize(11);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            t.setTextColor(Color.rgb(212, 175, 55));
            t.setGravity(Gravity.CENTER);
            t.setPadding((int) (12 * dp), (int) (4 * dp),
                    (int) (12 * dp), (int) (4 * dp));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(200, 30, 24, 8));
            bg.setCornerRadius(999f);
            bg.setStroke(Math.max(1, (int) dp),
                    Color.rgb(212, 175, 55));
            t.setBackground(bg);
            FrameLayout.LayoutParams lp =
                new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = (int) (148 * dp);
            FrameLayout decor = (FrameLayout)
                    a.getWindow().getDecorView();
            t.setElevation(24 * dp);
            decor.addView(t, lp);
            t.bringToFront();
            badgeView = t;
            startShimmer();
        } catch (Throwable ignored) {}
    }


    private static synchronized void hideBadge() {
        try {
            if (badgeView != null)
                badgeView.setVisibility(View.GONE);
        } catch (Throwable ignored) {}
    }

    private static void startShimmer() {
        if (shimmerRunning || handler == null) return;
        shimmerRunning = true;
        handler.post(new Runnable() {
            public void run() {
                boolean alive = false;
                try {
                    if (badgeView != null
                            && badgeView.getVisibility() == View.VISIBLE
                            && System.currentTimeMillis() - badgeTickAt < 1500
                            && app != null && master(app) && badge(app)) {
                        alive = true;
                        int w = badgeView.getWidth();
                        if (w > 0) {
                            float phase = (System.currentTimeMillis()
                                    % 1800) / 1800f;
                            LinearGradient g = new LinearGradient(
                                0, 0, w, 0,
                                new int[]{Color.rgb(146, 110, 20),
                                    Color.rgb(212, 175, 55),
                                    Color.rgb(255, 244, 190),
                                    Color.rgb(212, 175, 55),
                                    Color.rgb(146, 110, 20)},
                                new float[]{0f, 0.35f, 0.5f, 0.65f, 1f},
                                Shader.TileMode.CLAMP);
                            Matrix m = new Matrix();
                            m.setTranslate((phase * 2f - 1f) * w, 0);
                            g.setLocalMatrix(m);
                            badgeView.getPaint().setShader(g);
                            badgeView.invalidate();
                        }
                    } else {
                        hideBadge();
                    }
                } catch (Throwable ignored) {}
                if (alive) {
                    handler.postDelayed(this, 50);
                } else {
                    shimmerRunning = false;
                }
            }
        });
    }

    private static void migrate(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getInt("ver", 1) < 4) {
            p.edit().putInt("ver", 4)
                    .putInt("eq", 70)
                    .putInt("exciter", 40)
                    .putInt("bass", 50)
                    .putInt("virt", 20)
                    .putInt("loud", 30).putInt("reverb", 15).apply();
        }
    }

    public static synchronized void init(Context c) {
        if (c == null) return;
        app = c.getApplicationContext();
        if (c instanceof Activity)
            actRef = new WeakReference<Activity>((Activity) c);
        migrate(app);
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        restoreModels(app);
    }

    /** job12-task25: an app update (or any process death)
     *  resets the process-local engine flags both model
     *  rows read for 已启用 (klword.engineVerified,
     *  klneural.ready), while the user's persisted choice
     *  survives in prefs/filesDir. Nothing restored the
     *  engines at startup, so both rows showed 未启用
     *  after every update until each model page was
     *  opened by hand. Restore exactly what the user
     *  left on, nothing more: 音质提升 only when
     *  extreme is persisted on (manual off /
     *  EQ mode stays off), 逐字 only via
     *  verifyEngineAsync, which self-guards on the model
     *  pack being downloaded (deleted/not-downloaded
     *  stays off, never triggers a download). Both
     *  starters are async and self-guard busy/verified/
     *  failure-cooldown, so repeated init() is cheap. */
    private static void restoreModels(Context c) {
        try {
            if (extreme(c)) klneural.ensure(c);
        } catch (Throwable ignored) {}
        try {
            Class.forName("klword")
                    .getMethod("verifyEngineAsync")
                    .invoke(null);
        } catch (Throwable ignored) {}
    }

    public static synchronized void apply() {
        // DSP reads prefs every buffer in klplayer.
    }
}
