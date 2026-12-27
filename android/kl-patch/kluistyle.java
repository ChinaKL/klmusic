import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;

/** KLUI base: interface-style choice + orientation + routes
 *  (job30 task83, KLUI landscape shell base).
 *
 *  Style semantics are fixed: "COUI" (existing interface,
 *  default, untouched) vs "KLUI" (new black landscape
 *  interface). Persisted the same way other kl* features
 *  persist small settings (klaudio/klauth/klbackup):
 *  SharedPreferences file "klui", key "uiStyle".
 *  Page workers must NOT invent their own style field.
 *
 *  Route semantics are fixed: playback / lyrics / search /
 *  chat. Page classes (root package, provided by the page
 *  workers): kluiplayback / kluilyrics / kluisearch /
 *  kluichat, each exposing
 *    public static android.view.View createView(Activity)
 *  playback may also expose createTransport(Activity) for
 *  the shell's bottom transport mount. The shell loads them
 *  by reflection so a missing page degrades to an honest
 *  "not wired yet" placeholder with a COUI fallback, never
 *  a fake page.
 *
 *  Orientation: KLUI defaults to landscape
 *  (SENSOR_LANDSCAPE: landscape both ways, no portrait).
 *  COUI keeps its original behaviour: the manifest declares
 *  no screenOrientation, i.e. UNSPECIFIED, and switching
 *  back to COUI restores exactly that. KLUI's landscape
 *  default is never imposed on COUI. */
public final class kluistyle {
    private kluistyle() {}

    public static final String COUI = "COUI";
    public static final String KLUI = "KLUI";

    public static final String ROUTE_PLAYBACK = "playback";
    public static final String ROUTE_LYRICS = "lyrics";
    public static final String ROUTE_SEARCH = "search";
    public static final String ROUTE_CHAT = "chat";

    private static final String PREFS = "klui";
    private static final String KEY = "uiStyle";

    // Compose tick: label() reads it during composition of
    // the settings row, set() bumps it, so the row value
    // refreshes after returning from the picker page
    // (same pattern as klresponsive.windowW()).
    private static final td1 tickState = new td1(0L);
    private static volatile long tickCount = 0L;

    private static volatile WeakReference<Context> activityRef = null;

    private static volatile WeakReference<Activity> shellRef =
            null;

    public static void registerShell(Activity act) {
        shellRef = act == null ? null
                : new WeakReference<Activity>(act);
    }

    public static void unregisterShell(Activity act) {
        WeakReference<Activity> r = shellRef;
        if (r != null && r.get() == act) shellRef = null;
    }

    public static boolean isShellOpen() {
        WeakReference<Activity> r = shellRef;
        Activity a = r == null ? null : r.get();
        return a != null && !a.isFinishing();
    }

    /** Finish the KLUI shell (choosing COUI in the picker
     *  must land straight back on COUI, not on the
     *  landscape shell). Orientation is reset to
     *  UNSPECIFIED first; MainActivity underneath never
     *  had landscape imposed on it. */
    public static void finishShell() {
        WeakReference<Activity> r = shellRef;
        Activity a = r == null ? null : r.get();
        shellRef = null;
        if (a == null || a.isFinishing()) return;
        try {
            a.setRequestedOrientation(
                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        } catch (Throwable ignored) {}
        try { a.finish(); } catch (Throwable ignored) {}
    }

    public static void setActivity(Context c) {
        activityRef = c == null ? null
                : new WeakReference<Context>(c);
    }

    private static Context appCtx() {
        try {
            Class<?> c = Class.forName(
                    "com.klmusic.app.data.AuthStore");
            Field f = c.getDeclaredField("appContext");
            f.setAccessible(true);
            return (Context) f.get(null);
        } catch (Throwable t) { return null; }
    }

    private static Context uiCtx() {
        WeakReference<Context> r = activityRef;
        Context c = r == null ? null : r.get();
        return c != null ? c : appCtx();
    }

    /** Current style: "KLUI" only if explicitly chosen,
     *  anything else (missing/corrupt) is COUI. */
    public static String get(Context ctx) {
        try {
            if (ctx == null) ctx = uiCtx();
            if (ctx == null) return COUI;
            String v = ctx.getSharedPreferences(PREFS, 0)
                    .getString(KEY, COUI);
            return KLUI.equals(v) ? KLUI : COUI;
        } catch (Throwable t) { return COUI; }
    }

    public static boolean isKlui(Context ctx) {
        return KLUI.equals(get(ctx));
    }

    /** Persist a style choice. Returns true only when the
     *  value was actually written (commit), so callers do
     *  not claim a switch that did not happen. */
    public static boolean set(Context ctx, String style) {
        try {
            if (ctx == null) ctx = uiCtx();
            if (ctx == null) return false;
            String v = KLUI.equals(style) ? KLUI : COUI;
            boolean ok = ctx.getSharedPreferences(PREFS, 0)
                    .edit().putString(KEY, v).commit();
            if (ok) tickState.h(++tickCount);
            return ok;
        } catch (Throwable t) { return false; }
    }

    /** Settings-row value label; subscribes the calling
     *  composition scope to style changes. */
    public static String label() {
        tickState.g();
        return isKlui(null) ? "KLUI（横屏）" : "COUI";
    }

    /** Apply the orientation rule for the current style to
     *  an activity. KLUI -> sensor landscape; COUI ->
     *  UNSPECIFIED (the original, manifest-declared
     *  behaviour). Safe to call repeatedly. */
    public static void applyOrientation(Activity act) {
        if (act == null) return;
        try {
            if (isKlui(act)) {
                act.setRequestedOrientation(
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            } else {
                act.setRequestedOrientation(
                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            }
        } catch (Throwable ignored) {}
    }

    /** MainActivity hook (called from onCreate after the
     *  klguard emergency check). COUI: no-op beyond
     *  remembering the activity, COUI is byte-for-byte the
     *  old flow. KLUI: open the landscape shell on top;
     *  MainActivity underneath stays the COUI fallback and
     *  keeps hosting playback service bindings etc. */
    public static void onMainCreate(Activity act) {
        setActivity(act);
        if (act == null || !isKlui(act)) return;
        try {
            Intent i = new Intent();
            i.setClassName(act, "kluishell");
            act.startActivity(i);
        } catch (Throwable ignored) {}
    }

    /** ee0 for the settings 「界面风格」 row: opens the
     *  style picker page. */
    public static ee0 pickerEe0() {
        return new ee0() {
            public Object invoke() {
                try {
                    Context ctx = uiCtx();
                    if (ctx == null) return tf2.a;
                    Intent i = new Intent();
                    i.setClassName(ctx,
                            "kluistylepage");
                    if (!(ctx instanceof Activity))
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                } catch (Throwable t) {
                    try {
                        Context ctx = uiCtx();
                        if (ctx != null) Toast.makeText(ctx,
                                "界面风格页打开失败",
                                Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {}
                }
                return tf2.a;
            }
        };
    }

    /** Page class name for a core route, or null. */
    public static String pageClass(String route) {
        if (ROUTE_PLAYBACK.equals(route)) return "kluiplayback";
        if (ROUTE_LYRICS.equals(route)) return "kluilyrics";
        if (ROUTE_SEARCH.equals(route)) return "kluisearch";
        if (ROUTE_CHAT.equals(route)) return "kluichat";
        return null;
    }

    /** Non-core fallback: existing COUI page activity for a
     *  route when the KLUI page is not wired yet, or null
     *  meaning "return to the COUI main interface".
     *  Chat already has a standalone host activity; search
     *  / playback / lyrics live inside COUI MainActivity. */
    public static String fallbackActivity(String route) {
        if (ROUTE_CHAT.equals(route))
            return "com.klmusic.app.klchatpagehost";
        return null;
    }
}
