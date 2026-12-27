import android.app.Activity;
import android.content.Context;
import android.widget.Toast;
import java.lang.reflect.Field;

/** Update-channel state (stable/beta).
 *
 * Soft-fix B: this source had drifted from the shipped smali -- it
 * still described the old native-Dialog menu (showMenu/hookTouch),
 * while the APK uses the COUI menu host (klchanmenu) plus a
 * snapshot labelState. Recompiling the old source would have
 * silently regressed the channel menu. This file now matches
 * apktool-out/smali/klchan.smali method for method.
 *
 * Also: channel() is called from composition (klchanmenu.host,
 * klchanv label) and used to hit SharedPreferences on every
 * recomposition. The value only ever changes through setChannel()
 * in this process, so it is cached after the first read and
 * updated there. */
public class klchan {
    // 3.0.3 item 39: dead native-menu leftovers (touchX/touchY/
    // touchHooked/dp/round) removed; COUI menu is klchanmenu.
    static vd1 labelState;
    private static volatile String cachedChannel = null;
    private static volatile long cachedAtMs = 0L;

    public static Context ctx() {
        try {
            Class<?> c = Class.forName("com.klmusic.app.data.AuthStore");
            Field f = c.getDeclaredField("appContext");
            f.setAccessible(true);
            return (Context) f.get(null);
        } catch (Throwable t) { return null; }
    }

    public static String channel(Context c) {
        String cached = cachedChannel;
        // 3.0.3 item 36: 1s TTL re-read. The channel can be
        // changed from another process (rescue/emergency);
        // SharedPreferences is not cross-process safe, so this
        // only bounds staleness -- it does not make prefs a
        // cross-process channel. setChannel updates the cache
        // immediately in-process.
        if (cached != null
                && System.currentTimeMillis() - cachedAtMs < 1000L)
            return cached;
        try {
            if (c == null) c = ctx();
            if (c == null) return cached != null ? cached : "stable";
            String v = c.getSharedPreferences("klchan", 0)
                    .getString("channel", "stable");
            cached = "beta".equals(v) ? "beta" : "stable";
            cachedChannel = cached;
            cachedAtMs = System.currentTimeMillis();
            return cached;
        } catch (Throwable t) {
            return cached != null ? cached : "stable";
        }
    }

    public static String url() {
        return "https://klmusic.go.altare.global/api/update/latest?channel="
                + channel(null);
    }

    public static vd1 labelState() {
        if (labelState == null) labelState = cw.V(null);
        return labelState;
    }

    public static String label(Context c) {
        return "beta".equals(channel(c)) ? "测试版" : "正式版";
    }

    public static void setChannel(Context c, String next) {
        try {
            String value = "beta".equals(next) ? "beta" : "stable";
            c.getSharedPreferences("klchan", 0).edit()
                    .putString("channel", value).commit();
            cachedChannel = value;
            cachedAtMs = System.currentTimeMillis();
            labelState().setValue(label(c));
            Toast.makeText(c, "已切换到"
                    + ("beta".equals(value) ? "测试版" : "正式版") + "通道",
                    Toast.LENGTH_LONG).show();
            if (c instanceof Activity) {
                ((Activity) c).getWindow().getDecorView().invalidate();
            }
        } catch (Throwable t) {}
    }

    public static void toggle(Context c) {
        klchanmenu.open(c);
    }
}
