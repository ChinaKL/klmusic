import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** 3.0.13 source authorization + realtime config (root package).
 *
 * Flow: a logged-in client asks the main server for a short-lived
 * sourceToken (GET /api/source/auth, X-App-Key + Bearer login).
 * Before expiry (<=120s left) it refreshes: main auth first, then
 * POST /api/source/refresh on the two backup hosts with the old
 * sourceToken (server grants a 600s post-expiry grace there).
 * Every success also caches the server config (features, lyrics
 * tolerance/variant words, model url) in SharedPreferences
 * "klauth" for hot updates without an app release.
 *
 * Gate policy (user, 3.0.13): when main+backups are all
 * unreachable and no unexpired sourceToken remains, online
 * search / playback resolve / lyrics fetch / playlist cloud sync
 * are refused with a Chinese toast; only locally downloaded
 * music keeps playing (that path never touches these gates).
 * An expired token is never reused locally: the only grace is
 * the token's own remaining validity while a refresh is failing.
 *
 * ensure() runs the network sequence on a worker thread and the
 * caller waits on a latch (<=8s), so a main-thread caller cannot
 * hit NetworkOnMainThread; concurrent callers share one flight.
 * Every public entry is fail-closed and never throws: a gate
 * exception must not fall into host catch-all fallbacks.
 */
public final class klauth {
    private klauth() {}

    private static final String MAIN = "https://klmusic.go.altare.global";
    private static final String BACKUP1 =
        "https://node-production-b495f45b.up.railway.app";
    private static final String BACKUP2 =
        "https://4cv4fnuc28.apps.bot-hosting.cloud";
    private static final String PREFS = "klauth";
    private static final long REFRESH_AHEAD_MS = 120000L;
    private static final int MAX_RESP = 256 * 1024;

    private static final Object LOCK = new Object();
    private static CountDownLatch flight = null;
    private static volatile int flightCode = 2; // 0 ok 1 no-login 2 fail
    private static volatile long lastToastAt = 0L;
    private static volatile String lastToastMsg = "";
    private static String cachedConfigJson = null;
    private static JSONObject cachedConfig = null;
    private static List<String> cachedVariantWords = null;

    // ---------- context / prefs ----------
    private static Context appCtx() {
        try {
            Class<?> c = Class.forName("com.klmusic.app.data.AuthStore");
            Field f = c.getDeclaredField("appContext");
            f.setAccessible(true);
            Context ctx = (Context) f.get(null);
            if (ctx != null) return ctx;
        } catch (Throwable ignored) {}
        try {
            Class<?> c = Class.forName("android.app.ActivityThread");
            Method m = c.getMethod("currentApplication");
            m.setAccessible(true);
            return (Context) m.invoke(null);
        } catch (Throwable ignored) { return null; }
    }
    private static SharedPreferences prefs() {
        Context ctx = appCtx();
        if (ctx == null) return null;
        try { return ctx.getSharedPreferences(PREFS, 0); }
        catch (Throwable t) { return null; }
    }
    private static String loginToken() {
        Context ctx = appCtx();
        if (ctx == null) return "";
        try {
            String t = ctx.getSharedPreferences("klmusic_auth", 0)
                    .getString("token", "");
            return t == null ? "" : t.trim();
        } catch (Throwable t) { return ""; }
    }
    private static String ownerHash(String login) {
        if (login == null || login.isEmpty()) return "";
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest(login.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8 && i < d.length; i++)
                sb.append(String.format("%02x", d[i] & 0xff));
            return sb.toString();
        } catch (Throwable t) { return ""; }
    }
    private static String appKey() {
        try { return com.klmusic.app.klnet.KEY; }
        catch (Throwable t) { return ""; }
    }

    private static void toast(final String msg) {
        if (msg == null || msg.isEmpty()) return; // ensureModel silent path
        try {
            long now = System.currentTimeMillis();
            synchronized (LOCK) {
                if (msg.equals(lastToastMsg) && now - lastToastAt < 8000L)
                    return;
                if (now - lastToastAt < 2000L) return;
                lastToastAt = now; lastToastMsg = msg;
            }
            final Context ctx = appCtx();
            if (ctx == null) return;
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                public void run() {
                    try {
                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show();
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    // ---------- cached state ----------
    private static long expiresAtMs(SharedPreferences p) {
        try { return p == null ? 0L : p.getLong("expiresAt", 0L); }
        catch (Throwable t) { return 0L; }
    }
    private static String sourceToken(SharedPreferences p) {
        try {
            String t = p == null ? "" : p.getString("sourceToken", "");
            return t == null ? "" : t.trim();
        } catch (Throwable t) { return ""; }
    }
    /** True only while the cached token is unexpired AND belongs to
     *  the currently logged-in account (or no login is present and
     *  the token was not cleared by logout). No network. */
    public static boolean hasValidToken() {
        try {
            SharedPreferences p = prefs();
            if (p == null || sourceToken(p).isEmpty()) return false;
            if (expiresAtMs(p) <= System.currentTimeMillis()) return false;
            String login = loginToken();
            if (!login.isEmpty()) {
                String owner = p.getString("ownerHash", "");
                if (owner == null || !owner.equals(ownerHash(login)))
                    return false;
            }
            return true;
        } catch (Throwable t) { return false; }
    }
    /** Logout hook: a logged-out client must not keep searching on
     *  the previous account's sourceToken. Config is kept (it is
     *  not a credential) so model/variant hot config survives. */
    public static void clear() {
        try {
            SharedPreferences p = prefs();
            if (p != null) p.edit().remove("sourceToken")
                    .remove("expiresAt").remove("lastOkAt")
                    .remove("ownerHash").commit();
        } catch (Throwable ignored) {}
    }

    private static volatile boolean refreshScheduled = false;
    /** After (re-)login refresh the whole program (user):
     *  account switch left stale chat/library state, so
     *  clear the old source token and relaunch the process
     *  cleanly. Called once from AuthStore.login. */
    public static void refreshAfterLogin() {
        try {
            if (refreshScheduled) return;
            refreshScheduled = true;
            clear();
            final Context ctx = appCtx();
            if (ctx == null) return;
            toast("登录成功，正在刷新程序…");
            new Handler(Looper.getMainLooper()).postDelayed(
                    new Runnable() {
                public void run() {
                    try {
                        android.content.Intent it = ctx
                            .getPackageManager()
                            .getLaunchIntentForPackage(
                                ctx.getPackageName());
                        if (it != null) {
                            it.addFlags(android.content.Intent
                                .FLAG_ACTIVITY_NEW_TASK
                                | android.content.Intent
                                .FLAG_ACTIVITY_CLEAR_TASK);
                            android.app.PendingIntent pi =
                                android.app.PendingIntent
                                .getActivity(ctx, 0, it,
                                    android.app.PendingIntent
                                    .FLAG_IMMUTABLE
                                    | android.app.PendingIntent
                                    .FLAG_CANCEL_CURRENT);
                            android.app.AlarmManager am =
                                (android.app.AlarmManager) ctx
                                .getSystemService(
                                    Context.ALARM_SERVICE);
                            if (am != null) am.set(
                                android.app.AlarmManager
                                    .RTC,
                                System.currentTimeMillis()
                                    + 350L, pi);
                        }
                    } catch (Throwable ignored) {}
                    try {
                        android.os.Process.killProcess(
                            android.os.Process.myPid());
                    } catch (Throwable ignored) {}
                }
            }, 700L);
        } catch (Throwable ignored) {}
    }

    // ---------- config ----------
    private static JSONObject config() {
        try {
            SharedPreferences p = prefs();
            String json = p == null ? "" : p.getString("configJson", "");
            if (json == null) json = "";
            synchronized (LOCK) {
                if (json.equals(cachedConfigJson)) return cachedConfig;
                JSONObject cfg = null;
                if (!json.isEmpty()) {
                    try { cfg = new JSONObject(json); }
                    catch (Throwable t) { cfg = null; }
                }
                cachedConfigJson = json;
                cachedConfig = cfg;
                cachedVariantWords = null;
                return cfg;
            }
        } catch (Throwable t) { return null; }
    }
    private static JSONObject dig(JSONObject root, String dotted) {
        JSONObject cur = root;
        String[] parts = dotted.split("\\.");
        for (int i = 0; i < parts.length - 1 && cur != null; i++)
            cur = cur.optJSONObject(parts[i]);
        return cur;
    }
    private static String leaf(String dotted) {
        int i = dotted.lastIndexOf('.');
        return i < 0 ? dotted : dotted.substring(i + 1);
    }
    /** Cached-config string, dotted path (e.g. "model.url").
     *  Never touches the network, never throws. */
    public static String configString(String key, String def) {
        try {
            if (key == null) return def;
            JSONObject parent = dig(config(), key);
            if (parent == null) return def;
            String v = parent.optString(leaf(key), "");
            if (v == null || v.trim().isEmpty() || v.length() > 2048)
                return def;
            v = v.trim();
            if ("model.url".equals(key) && !v.startsWith("https://"))
                return def;
            return v;
        } catch (Throwable t) { return def; }
    }
    public static boolean featureEnabled(String name) {
        try {
            JSONObject cfg = config();
            JSONObject f = cfg == null ? null : cfg.optJSONObject("features");
            if (f == null || !f.has(name)) return true;
            return f.optBoolean(name, true);
        } catch (Throwable t) { return true; }
    }
    /** Lyrics duration tolerance from config, default 15s (the
     *  long-standing hard-coded value), clamped to 0..60. */
    public static int lyricsToleranceSec() {
        try {
            JSONObject cfg = config();
            JSONObject l = cfg == null ? null : cfg.optJSONObject("lyrics");
            if (l == null || !l.has("durationToleranceSec")) return 15;
            int v = l.optInt("durationToleranceSec", 15);
            if (v < 0) v = 0;
            if (v > 60) v = 60;
            return v;
        } catch (Throwable t) { return 15; }
    }
    private static String normWord(String s) {
        if (s == null) return "";
        String n = s.toLowerCase(Locale.ROOT)
                .replace('\uFF08', '(').replace('\uFF09', ')')
                .replace('\u3010', '(').replace('\u3011', ')')
                .replace('[', '(').replace(']', ')')
                .replace('{', '(').replace('}', ')');
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if (Character.isLetterOrDigit(ch) || ch == '(' || ch == ')')
                b.append(ch);
        }
        return b.toString();
    }
    /** Extra variant words pushed by server config, checked against
     *  an already-normalised title (kllyrics.normTitle output).
     *  Additive only: the built-in list in kllyrics still runs, so
     *  a bad/empty config can never unblock a known variant. */
    public static boolean isVariantWord(String normalizedTitle) {
        try {
            if (normalizedTitle == null || normalizedTitle.isEmpty())
                return false;
            List<String> words;
            synchronized (LOCK) {
                config(); // refresh cache keys under the same lock
                if (cachedVariantWords == null) {
                    List<String> out = new ArrayList<String>();
                    JSONObject cfg = cachedConfig;
                    JSONObject l = cfg == null ? null
                            : cfg.optJSONObject("lyrics");
                    JSONArray arr = l == null ? null
                            : l.optJSONArray("variantWords");
                    if (arr != null) {
                        for (int i = 0; i < arr.length() && i < 200; i++) {
                            String w = normWord(arr.optString(i, ""));
                            if (w.length() >= 2 && !out.contains(w))
                                out.add(w);
                        }
                    }
                    cachedVariantWords = out;
                }
                words = cachedVariantWords;
            }
            for (String w : words)
                if (normalizedTitle.contains(w)) return true;
            return false;
        } catch (Throwable t) { return false; }
    }

    // ---------- network ----------
    private static String http(String method, String url, String bearer,
                               String jsonBody) throws Exception {
        HttpURLConnection c =
            (HttpURLConnection) new URL(url).openConnection();
        InputStream in = null;
        try {
            c.setConnectTimeout(3000);
            c.setReadTimeout(5000);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(method);
            c.setRequestProperty("X-App-Key", appKey());
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", "KLmusic-Android");
            if (bearer != null && !bearer.isEmpty())
                c.setRequestProperty("Authorization", "Bearer " + bearer);
            if (jsonBody != null) {
                byte[] body = jsonBody.getBytes("UTF-8");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type",
                        "application/json; charset=utf-8");
                c.setFixedLengthStreamingMode(body.length);
                OutputStream os = c.getOutputStream();
                try { os.write(body); os.flush(); }
                finally { try { os.close(); } catch (Throwable ignored) {} }
            }
            if (c.getResponseCode() != 200) return null;
            in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_RESP) return null;
            }
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            c.disconnect();
        }
    }
    private static boolean store(String body, String login) {
        try {
            if (body == null) return false;
            JSONObject root = new JSONObject(body);
            if (!root.optBoolean("ok", false)) return false;
            String token = root.optString("sourceToken", "").trim();
            if (token.isEmpty() || token.length() > 4096) return false;
            long now = System.currentTimeMillis();
            long exp = root.optLong("expiresAt", 0L);
            if (exp > 0L && exp < 100000000000L) exp = exp * 1000L; // sec
            if (exp <= now) {
                long ttl = root.optLong("ttl", 0L);
                if (ttl <= 0L) ttl = root.optLong("tokenTtlSec", 0L);
                JSONObject cfg0 = root.optJSONObject("config");
                if (ttl <= 0L && cfg0 != null)
                    ttl = cfg0.optLong("tokenTtlSec", 0L);
                if (ttl <= 0L) return false;
                if (ttl > 7L * 24L * 3600L) ttl = 7L * 24L * 3600L;
                exp = now + ttl * 1000L;
            }
            SharedPreferences p = prefs();
            if (p == null) return false;
            SharedPreferences.Editor e = p.edit()
                    .putString("sourceToken", token)
                    .putLong("expiresAt", exp)
                    .putLong("lastOkAt", now)
                    .putString("ownerHash", ownerHash(login));
            JSONObject cfg = root.optJSONObject("config");
            if (cfg != null) e.putString("configJson", cfg.toString());
            e.commit();
            synchronized (LOCK) {
                cachedConfigJson = null;
                cachedConfig = null;
                cachedVariantWords = null;
            }
            return true;
        } catch (Throwable t) { return false; }
    }
    /** 0 ok, 1 no login and nothing to refresh, 2 all failed. */
    private static int refreshSequence() {
        String login = loginToken();
        SharedPreferences p = prefs();
        String old = sourceToken(p);
        String owner = "";
        try { owner = p == null ? "" : p.getString("ownerHash", ""); }
        catch (Throwable ignored) {}
        boolean ownOld = !old.isEmpty()
                && (login.isEmpty()
                    || (owner != null && owner.equals(ownerHash(login))));
        if (!login.isEmpty()) {
            try {
                if (store(http("GET", MAIN + "/api/source/auth",
                        login, null), login)) return 0;
            } catch (Throwable ignored) {}
        }
        if (ownOld) {
            String body;
            try {
                body = new JSONObject().put("sourceToken", old).toString();
            } catch (Throwable t) { body = null; }
            if (body != null) {
                String[] backups = { BACKUP1, BACKUP2 };
                for (String host : backups) {
                    try {
                        if (store(http("POST", host + "/api/source/refresh",
                                null, body), login)) return 0;
                    } catch (Throwable ignored) {}
                }
            }
        }
        if (login.isEmpty() && !ownOld) return 1;
        return 2;
    }

    // ---------- gates ----------
    private static boolean ensureInternal(String noLoginMsg,
                                          String failMsg) {
        try {
            SharedPreferences p = prefs();
            long remain = expiresAtMs(p) - System.currentTimeMillis();
            if (remain > REFRESH_AHEAD_MS && hasValidToken()) return true;
            CountDownLatch latch;
            boolean mine;
            synchronized (LOCK) {
                if (flight != null) { latch = flight; mine = false; }
                else {
                    latch = new CountDownLatch(1);
                    flight = latch; mine = true; flightCode = 2;
                }
            }
            if (mine) {
                final CountDownLatch fl = latch;
                Thread t = new Thread(new Runnable() {
                    public void run() {
                        int code;
                        try { code = refreshSequence(); }
                        catch (Throwable e) { code = 2; }
                        flightCode = code;
                        synchronized (LOCK) {
                            if (flight == fl) flight = null;
                        }
                        fl.countDown();
                    }
                }, "klauth-refresh");
                t.setDaemon(true);
                t.start();
            }
            latch.await(8L, TimeUnit.SECONDS);
            // Also covers refresh-failed-but-not-yet-expired: the
            // old token keeps its remaining validity, no more.
            if (hasValidToken()) return true;
            toast(flightCode == 1 ? noLoginMsg : failMsg);
            return false;
        } catch (Throwable t) {
            try { toast(failMsg); } catch (Throwable ignored) {}
            return false;
        }
    }
    public static boolean ensure() {
        return ensureInternal("请先登录后再搜索",
                "服务器无法连接，搜索已拒绝，请检查网络后重试");
    }
    public static boolean gate() {
        try {
            if (!ensure()) return false;
            if (!featureEnabled("search")) {
                toast("搜索功能暂时关闭");
                return false;
            }
            return true;
        } catch (Throwable t) { return false; }
    }
    public static boolean gateLyrics() {
        try {
            if (!ensureInternal("请先登录后再获取歌词",
                    "服务器无法连接，歌词已拒绝，请检查网络后重试"))
                return false;
            if (!featureEnabled("lyrics")) {
                toast("歌词功能暂时关闭");
                return false;
            }
            return true;
        } catch (Throwable t) { return false; }
    }
    public static boolean gateSync() {
        try {
            return ensureInternal("请先登录后再同步歌单",
                    "服务器无法连接，歌单云同步已拒绝，请检查网络后重试");
        } catch (Throwable t) { return false; }
    }
    /** Model download runs off the UI entry, so it never blocks:
     *  a still-valid cached token passes at once; otherwise a
     *  background refresh is kicked and this attempt is refused
     *  with a toast (retry once authorization is back). */
    /** Blocking model-download authorization for the klword
     *  waiter thread: refresh (main, then backups) and report
     *  whether a valid token is now held. Never toasts. */
    public static boolean ensureModel() {
        try {
            if (!featureEnabled("modelDownload")) return false;
            if (hasValidToken()) return true;
            ensureInternal("", "");
            return hasValidToken();
        } catch (Throwable t) { return false; }
    }
    /** 3.0.23 cover authorization: silent refresh wait,
     *  no feature flag, no toast. Disk-cached covers never
     *  reach here; network cover fetch requires a valid
     *  source token (same gate as 3.0.13 CoverLoader). */
    public static boolean ensureCover() {
        try {
            if (hasValidToken()) return true;
            ensureInternal("", "");
            return hasValidToken();
        } catch (Throwable t) { return false; }
    }
    public static boolean gateModel() {
        try {
            if (!featureEnabled("modelDownload")) {
                toast("逐字模型下载暂时关闭");
                return false;
            }
            if (hasValidToken()) return true;
            new Thread(new Runnable() {
                public void run() {
                    ensureInternal("请先登录后再下载逐字模型",
                        "服务器无法连接，逐字模型下载已拒绝，请检查网络后重试");
                }
            }, "klauth-model").start();
            toast("服务器无法连接，逐字模型下载已拒绝，请检查网络后重试");
            return false;
        } catch (Throwable t) { return false; }
    }
}
