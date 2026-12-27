import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Song sharing (3.0.63).
 * Link format (server /share page, deploy-306):
 *   https://klmusic.go.altare.global/share
 *     ?title=&artist=&cover=&rid=&source=&album=&d=
 * (d = duration seconds, server ignores it; the chat
 * bubble parser uses it to rebuild the Song.)
 * Entry points: song long-press menu (gq0, ee0Menu) and
 * the player bottom row (gh1, ee0 + shareIcon). The
 * dialog offers: send to the public chat room (same
 * login / room-disabled / slow-mode / mute-cooldown /
 * banned-word gates as the chat page send path), copy
 * link, or the system share sheet (ACTION_SEND text,
 * reaches QQ/WeChat/etc). Chat bubbles recognise own
 * /share links in klchatpage.applyLinks and play them
 * via playShare (reflective Song + ki1.c). Deep link
 * klmusic://song?title=&artist=&rid=&source= (server
 * /share page button) is handled by handleIntent from
 * MainActivity onCreate/onNewIntent (3.0.64). */
public final class klshare {
    // COUI one-shot dialog entry (2026-12-23): decor
    // scales 0.92->1, rises 24dp, blur deep->shallow,
    // decelerate 1.6; mirrors CouiGradientBlur feather
    // and profile-card entry. Failure leaves dialog as-is.
    static void couiDialogIn(android.app.AlertDialog d) {
        // Feather blur over the dialog's internal
        // sliding list/message area (job54 task135
        // rework, severe 3): blur only, no white
        // base, transparent at the very top/bottom,
        // resident title/buttons outside band bounds.
        klcouiui.addFeatherToDialog(d, false);
        try {
            if (d == null || d.getWindow() == null) return;
            final android.view.View v =
                    d.getWindow().getDecorView();
            float dp = v.getResources()
                    .getDisplayMetrics().density;
            v.setAlpha(0f); v.setScaleX(0.92f);
            v.setScaleY(0.92f); v.setTranslationY(24f * dp);
            v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .translationY(0f).setDuration(300L)
                    .setInterpolator(new android.view.animation
                            .DecelerateInterpolator(1.6f))
                    .setUpdateListener(new android.animation
                            .ValueAnimator
                            .AnimatorUpdateListener() {
                        public void onAnimationUpdate(
                                android.animation.ValueAnimator a) {
                            try {
                                float blur = 20f * (1f - v.getAlpha());
                                if (blur > 0.5f)
                                    v.setRenderEffect(android.graphics
                                        .RenderEffect.createBlurEffect(
                                            blur, blur,
                                            android.graphics.Shader
                                                .TileMode.CLAMP));
                                else v.setRenderEffect(null);
                            } catch (Throwable ignored) {}
                        }
                    })
                    .withEndAction(new Runnable() {
                        public void run() {
                            try { v.setRenderEffect(null); }
                            catch (Throwable ignored) {}
                        }
                    }).start();
        } catch (Throwable ignored) {}
    }

    private klshare() {}

    private static final String BASE =
            "https://klmusic.go.altare.global/share";
    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());
    private static volatile boolean sending = false;
    private static volatile Object iconCache = null;
    private static volatile String lastDeepUrl = "";
    private static volatile long lastDeepAt = 0L;

    // ---------- song fields (reflective, Song is app data) ----------
    private static String str(Object song, String getter) {
        try {
            Object v = song.getClass().getMethod(getter)
                    .invoke(song);
            return v == null ? "" : String.valueOf(v).trim();
        } catch (Throwable t) { return ""; }
    }
    private static int duration(Object song) {
        try {
            Object v = song.getClass()
                    .getMethod("getDurationSec").invoke(song);
            return v instanceof Number
                    ? ((Number) v).intValue() : 0;
        } catch (Throwable t) { return 0; }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8")
                    .replace("+", "%20");
        } catch (Throwable t) { return s; }
    }

    /** Build the share URL. Empty params are omitted;
     *  source=kuwo only for numeric (Kuwo) rids, matching
     *  the server whitelist. cover/album can be dropped
     *  to fit the chat 256-code-point limit. */
    static String buildUrl(String title, String artist,
            String cover, String rid, String album, int dur,
            boolean withCover, boolean withAlbum) {
        StringBuilder sb = new StringBuilder(BASE);
        sb.append("?title=").append(enc(title));
        if (artist.length() > 0)
            sb.append("&artist=").append(enc(artist));
        if (withCover && cover.length() > 0)
            sb.append("&cover=").append(enc(cover));
        if (rid.length() > 0)
            sb.append("&rid=").append(enc(rid));
        if (rid.matches("[0-9]+"))
            sb.append("&source=kuwo");
        if (withAlbum && album.length() > 0)
            sb.append("&album=").append(enc(album));
        if (dur > 0) sb.append("&d=").append(dur);
        return sb.toString();
    }

    private static String display(String title, String artist) {
        return artist.length() > 0
                ? title + " - " + artist : title;
    }

    /** Full share text for copy/system: song + full link. */
    static String shareText(Object song) {
        String title = str(song, "getTitle");
        String artist = str(song, "getArtist");
        String url = buildUrl(title, artist,
                str(song, "getCoverUrl"), str(song, "getRid"),
                str(song, "getAlbum"), duration(song),
                true, true);
        return "\uD83C\uDFB5 " + display(title, artist)
                + "\n" + url;
    }
    static String shareUrl(Object song) {
        return buildUrl(str(song, "getTitle"),
                str(song, "getArtist"),
                str(song, "getCoverUrl"), str(song, "getRid"),
                str(song, "getAlbum"), duration(song),
                true, true);
    }

    /** Chat text must fit the 256-code-point message cap
     *  (client + Bot enforce it). Drop cover, then album;
     *  if a very long title/artist still overflows, drop
     *  the artist from the display prefix (it stays in
     *  the link), then truncate the title param last
     *  (rid is the playback key). */
    static String chatText(Object song) {
        String title = str(song, "getTitle");
        String artist = str(song, "getArtist");
        String cover = str(song, "getCoverUrl");
        String rid = str(song, "getRid");
        String album = str(song, "getAlbum");
        int dur = duration(song);
        String prefix = "\uD83C\uDFB5 "
                + display(title, artist) + "\n";
        String[] urls = {
            buildUrl(title, artist, cover, rid, album, dur,
                    true, true),
            buildUrl(title, artist, cover, rid, album, dur,
                    false, true),
            buildUrl(title, artist, cover, rid, album, dur,
                    false, false),
        };
        for (String u : urls) {
            String t = prefix + u;
            if (t.codePointCount(0, t.length()) <= 256)
                return t;
        }
        String shortPrefix = "\uD83C\uDFB5 " + title + "\n";
        String t = shortPrefix + urls[2];
        if (t.codePointCount(0, t.length()) <= 256) return t;
        // Last resort: shrink title/artist params to fit.
        String tt = title, aa = artist;
        while (tt.length() > 1) {
            tt = tt.substring(0, tt.length() - 1);
            if (aa.length() > 1)
                aa = aa.substring(0, aa.length() - 1);
            t = "\uD83C\uDFB5 " + tt + "\n"
                    + buildUrl(tt, aa, "", rid, "", dur,
                            false, false);
            if (t.codePointCount(0, t.length()) <= 256)
                return t;
        }
        return t;
    }

    // ---------- context ----------
    private static Context uiCtx() {
        try {
            Class<?> c = Class.forName("kllyrmenu");
            Field f = c.getDeclaredField("activityRef");
            f.setAccessible(true);
            java.lang.ref.WeakReference<?> r =
                    (java.lang.ref.WeakReference<?>) f.get(null);
            if (r != null && r.get() instanceof Activity) {
                Activity a = (Activity) r.get();
                if (!a.isFinishing() && !a.isDestroyed())
                    return a;
            }
        } catch (Throwable ignored) {}
        try {
            Class<?> c = Class.forName(
                    "com.klmusic.app.data.AuthStore");
            Field f = c.getDeclaredField("appContext");
            f.setAccessible(true);
            return (Context) f.get(null);
        } catch (Throwable t) { return null; }
    }
    private static void toast(final Context ctx,
            final String msg) {
        if (ctx == null) return;
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    Toast.makeText(ctx, msg,
                            Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
            }
        });
    }

    // ---------- entry points ----------
    /** Player bottom-row button handler (gh1). */
    public static ee0 ee0(final Object song) {
        return new ee0() {
            public Object invoke() {
                show(song);
                return tf2.a;
            }
        };
    }
    /** Long-press menu item handler (gq0): close the
     *  COUI menu dialog first (menu state -> null), then
     *  show the share dialog after it dismisses. */
    public static ee0 ee0Menu(final Object song,
            final Object menuState) {
        return new ee0() {
            public Object invoke() {
                try {
                    if (menuState != null) {
                        Method m = menuState.getClass()
                                .getMethod("setValue",
                                        Object.class);
                        m.setAccessible(true);
                        m.invoke(menuState,
                                new Object[] { null });
                    }
                } catch (Throwable ignored) {}
                MAIN.postDelayed(new Runnable() {
                    public void run() { show(song); }
                }, 300L);
                return tf2.a;
            }
        };
    }

    /** Bottom-row button size: 48dp normally, shrink on
     *  narrow windows so 6 buttons still fit (the row
     *  padding also shrinks via klresponsive.subRowPad).
     *  Reads klresponsive.windowW() so rotation/window
     *  changes recompose the row. */
    public static float shareBtnSize() {
        float w = 0f;
        try { w = klresponsive.windowW(); }
        catch (Throwable ignored) {}
        if (w > 0f && w < 300f) return 36f;
        if (w > 0f && w < 330f) return 40f;
        return 48f;
    }

    /** Material "Share" vector icon, built reflectively
     *  with the same obfuscated builder the app's own
     *  icons use (yj0/eh0/s02, cf. Filled.Shuffle in
     *  gh1) because no Share icon survived tree-shaking.
     *  Cached; returns null on any failure (caller in
     *  gh1 check-casts, so patch keeps a fallback icon
     *  path -- see patch_3063). */
    public static Object shareIcon() {
        Object cached = iconCache;
        if (cached != null) return cached;
        try {
            Class<?> yj0 = Class.forName("yj0");
            Class<?> eh0 = Class.forName("eh0");
            Class<?> s02 = Class.forName("s02");
            Object builder = yj0.getConstructor(String.class,
                    float.class, float.class, float.class,
                    float.class, long.class, int.class,
                    boolean.class, int.class)
                    .newInstance("Filled.Share", 24f, 24f,
                            24f, 24f, 0L, 0, false, 96);
            Object path = eh0.getConstructor(byte.class)
                    .newInstance((byte) 1);
            Method h = eh0.getMethod("h",
                    float.class, float.class); // moveTo
            Method f = eh0.getMethod("f",
                    float.class, float.class); // lineTo
            Method g = eh0.getMethod("g",
                    float.class, float.class); // lineToRel
            Method c = eh0.getMethod("c", float.class,
                    float.class, float.class, float.class,
                    float.class, float.class); // curveRel
            Method close = eh0.getMethod("a");
            // M18,16.08 c-.76,0-1.44,.3-1.96,.77
            // L8.91,12.7 c.05-.23.09-.46.09-.7
            // s-.04-.47-.09-.7 l7.05-4.11
            // c.54,.5 1.25,.81 2.04,.81
            // c1.66,0 3,-1.34 3,-3 s-1.34,-3-3,-3
            // s-3,1.34-3,3 c0,.24.04,.47.09,.7
            // L8.04,9.81 C7.5,9.31 6.79,9 6,9
            // c-1.66,0-3,1.34-3,3 s1.34,3 3,3
            // c.79,0 1.5,-.31 2.04,-.81 l7.12,4.16
            // c-.05,.21-.08,.43-.08,.65
            // c0,1.66 1.34,3 3,3 s3,-1.34 3,-3
            // s-1.34,-3-3,-3 z
            // (s = reflective curve, expanded to c with
            // the reflected first control point.)
            h.invoke(path, 18f, 16.08f);
            c.invoke(path, -0.76f, 0f, -1.44f, 0.3f,
                    -1.96f, 0.77f);
            f.invoke(path, 8.91f, 12.7f);
            c.invoke(path, 0.05f, -0.23f, 0.09f, -0.46f,
                    0.09f, -0.7f);
            c.invoke(path, 0f, -0.24f, -0.04f, -0.47f,
                    -0.09f, -0.7f);
            g.invoke(path, 7.05f, -4.11f);
            c.invoke(path, 0.54f, 0.5f, 1.25f, 0.81f,
                    2.04f, 0.81f);
            c.invoke(path, 1.66f, 0f, 3f, -1.34f, 3f, -3f);
            c.invoke(path, 0f, -1.66f, -1.34f, -3f,
                    -3f, -3f);
            c.invoke(path, -1.66f, 0f, -3f, 1.34f,
                    -3f, 3f);
            c.invoke(path, 0f, 0.24f, 0.04f, 0.47f,
                    0.09f, 0.7f);
            f.invoke(path, 8.04f, 9.81f);
            // C7.5,9.31 6.79,9 6,9 (absolute curve = b)
            Method b = eh0.getMethod("b", float.class,
                    float.class, float.class, float.class,
                    float.class, float.class);
            b.invoke(path, 7.5f, 9.31f, 6.79f, 9f, 6f, 9f);
            c.invoke(path, -1.66f, 0f, -3f, 1.34f,
                    -3f, 3f);
            c.invoke(path, 0f, 1.66f, 1.34f, 3f, 3f, 3f);
            c.invoke(path, 0.79f, 0f, 1.5f, -0.31f,
                    2.04f, -0.81f);
            g.invoke(path, 7.12f, 4.16f);
            c.invoke(path, -0.05f, 0.21f, -0.08f, 0.43f,
                    -0.08f, 0.65f);
            c.invoke(path, 0f, 1.66f, 1.34f, 3f, 3f, 3f);
            c.invoke(path, 1.66f, 0f, 3f, -1.34f, 3f, -3f);
            c.invoke(path, 0f, -1.66f, -1.34f, -3f,
                    -3f, -3f);
            close.invoke(path);
            Field nodes = eh0.getField("a");
            List<?> list = (List<?>) nodes.get(path);
            Object fill = s02.getConstructor(long.class)
                    .newInstance(-0x100000000L);
            Method add = yj0.getMethod("a", yj0, List.class,
                    int.class, s02, s02, float.class,
                    int.class, int.class, float.class,
                    int.class);
            add.invoke(null, builder, list, 0, fill, null,
                    1f, 0, 2, 1f, 0x3800);
            Object icon = yj0.getMethod("b").invoke(builder);
            iconCache = icon;
            return icon;
        } catch (Throwable t) { return null; }
    }

    // ---------- share dialog ----------
    public static void show(final Object song) {
        final Context ctx = uiCtx();
        if (ctx == null || song == null) return;
        final String title = str(song, "getTitle");
        if (title.length() == 0) {
            toast(ctx, "这首歌暂时无法分享");
            return;
        }
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    couiDialogIn(new AlertDialog.Builder(ctx)
                        .setTitle(display(title,
                                str(song, "getArtist")))
                        .setItems(new CharSequence[] {
                                "发到聊天室",
                                "复制链接",
                                "系统分享" },
                            new DialogInterface
                                    .OnClickListener() {
                                public void onClick(
                                        DialogInterface d,
                                        int which) {
                                    if (which == 0)
                                        sendToChat(ctx, song);
                                    else if (which == 1)
                                        copyLink(ctx, song);
                                    else
                                        systemShare(ctx, song);
                                }
                            })
                        .setNegativeButton("取消", null)
                        .show());
                } catch (Throwable t) {
                    toast(ctx, "分享打开失败，请重试");
                }
            }
        });
    }

    private static void copyLink(Context ctx, Object song) {
        try {
            ClipboardManager cm = (ClipboardManager)
                    ctx.getSystemService(
                            Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(
                    "KL音乐分享", shareUrl(song)));
            toast(ctx, "链接已复制");
        } catch (Throwable t) {
            toast(ctx, "复制失败，请重试");
        }
    }

    private static void systemShare(Context ctx,
            Object song) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT,
                    display(str(song, "getTitle"),
                            str(song, "getArtist")));
            i.putExtra(Intent.EXTRA_TEXT, shareText(song));
            Intent chooser = Intent.createChooser(i,
                    "分享歌曲");
            if (!(ctx instanceof Activity))
                chooser.addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(chooser);
            if (ctx instanceof Activity)
                ((Activity) ctx).overridePendingTransition(
                        android.R.anim.fade_in,
                        android.R.anim.fade_out);
        } catch (Throwable t) {
            toast(ctx, "没有可用的分享应用");
        }
    }

    // ---------- send to public chat room ----------
    /** Same gates as klchatpage.sendMessage for the
     *  public room. Returns a toast message when blocked,
     *  null when clear. */
    private static String gateBlock() {
        if (!klchat.loggedIn())
            return "请先登录后再分享到聊天室";
        if (klchat.roomDisabledNow())
            return "聊天页暂时被禁用";
        long slow = klchat.slowRemainingMs();
        if (slow > 0)
            return "慢速模式：还需等待 "
                    + klchat.formatRemaining(slow);
        long rem = klchat.cooldownRemainingMs();
        if (rem > 0)
            return klchat.cooldownLabel() + "，剩余 "
                    + klchat.formatRemaining(rem);
        return null;
    }

    private static void sendToChat(final Context ctx,
            Object song) {
        String block = gateBlock();
        if (block != null) { toast(ctx, block); return; }
        final String text = chatText(song);
        if (sending) {
            toast(ctx, "正在发送，请稍等");
            return;
        }
        sending = true;
        // Banned-word gate, same as chat page: local list
        // first (synchronous confirm), then server check;
        // a hit only warns, the user may still send.
        if (klchatpage.shareBannedHit(text)) {
            confirmBanned(ctx, text);
            return;
        }
        klchat.request("POST", "/api/chat/check",
                klchat.body("text", text), new klchat.Cb() {
            public void onOk(JSONObject root) {
                if (checkHit(root)) confirmBanned(ctx, text);
                else doSend(ctx, text);
            }
            public void onErr(String msg) {
                // Check unreachable: local list already ran.
                doSend(ctx, text);
            }
        });
    }

    private static boolean checkHit(JSONObject root) {
        if (root == null) return false;
        if (root.optBoolean("hit", false)
                || root.optBoolean("flagged", false)
                || root.optBoolean("blocked", false)
                || root.optBoolean("matched", false)
                || root.optBoolean("banned", false))
            return true;
        JSONArray words = root.optJSONArray("words");
        if (words == null) words = root.optJSONArray("matches");
        return words != null && words.length() > 0;
    }

    private static void confirmBanned(final Context ctx,
            final String text) {
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    couiDialogIn(new AlertDialog.Builder(ctx)
                        .setTitle("提醒")
                        .setMessage("可能含有违禁词，发送可能"
                                + "导致封号，仍要发送吗？")
                        .setPositiveButton("仍要发送",
                            new DialogInterface
                                    .OnClickListener() {
                                public void onClick(
                                        DialogInterface d,
                                        int w) {
                                    doSend(ctx, text);
                                }
                            })
                        .setNegativeButton("取消",
                            new DialogInterface
                                    .OnClickListener() {
                                public void onClick(
                                        DialogInterface d,
                                        int w) {
                                    sending = false;
                                }
                            })
                        .setOnCancelListener(
                            new DialogInterface
                                    .OnCancelListener() {
                                public void onCancel(
                                        DialogInterface d) {
                                    sending = false;
                                }
                            })
                        .show());
                } catch (Throwable t) { sending = false; }
            }
        });
    }

    private static void doSend(final Context ctx,
            String text) {
        // Re-check gates: the banned-word confirm may have
        // sat open while a mute/slow window started.
        String block = gateBlock();
        if (block != null) {
            sending = false;
            toast(ctx, block);
            return;
        }
        klchat.request("POST", "/api/chat/public",
                klchat.body("text", text), new klchat.Cb() {
            public void onOk(JSONObject root) {
                sending = false;
                toast(ctx, "已分享到聊天室");
            }
            public void onErr(String msg) {
                sending = false;
                if (klchat.cooldownRemainingMs() > 0)
                    toast(ctx, klchat.cooldownLabel()
                            + "，剩余 " + klchat
                            .formatRemaining(klchat
                                    .cooldownRemainingMs()));
                else
                    toast(ctx, "发送失败：" + msg);
            }
        });
    }

    // ---------- chat bubble link parsing / playback ----------
    /** Parse an own /share link. Returns
     *  [title, artist, cover, rid, album, durationSec]
     *  or null when the URL is not an own share link
     *  (exact host + /share path, no userinfo, default
     *  port only -- same strictness as trusted links).
     *  Short aliases t/a/c/al are also accepted. */
    public static String[] parseShare(String url) {
        try {
            URI u = new URI(url);
            String scheme = u.getScheme();
            if (scheme == null) return null;
            if (u.getUserInfo() != null) return null;
            String host = u.getHost();
            int port = u.getPort();
            if (scheme.equalsIgnoreCase("klmusic")) {
                // klmusic://song?title=&artist=&rid=&source=
                if (host == null || !host.equalsIgnoreCase(
                        "song"))
                    return null;
                if (port != -1) return null;
                String path = u.getRawPath();
                if (path != null && path.length() > 0
                        && !"/".equals(path))
                    return null;
            } else if (scheme.equalsIgnoreCase("https")
                    || scheme.equalsIgnoreCase("http")) {
                if (host == null || !host.equalsIgnoreCase(
                        "klmusic.go.altare.global"))
                    return null;
                if (port != -1
                        && port != (scheme.equalsIgnoreCase(
                                "https") ? 443 : 80))
                    return null;
                if (!"/share".equals(u.getRawPath()))
                    return null;
            } else return null;
            Map<String, String> q =
                    new HashMap<String, String>();
            String raw = u.getRawQuery();
            if (raw != null) {
                for (String pair : raw.split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) continue;
                    String k = URLDecoder.decode(
                            pair.substring(0, eq), "UTF-8");
                    String v = URLDecoder.decode(
                            pair.substring(eq + 1), "UTF-8");
                    if (!q.containsKey(k)) q.put(k, v);
                }
            }
            String title = first(q, "title", "t");
            String artist = first(q, "artist", "a");
            String cover = first(q, "cover", "c");
            String rid = first(q, "rid", "id");
            String album = first(q, "album", "al");
            String dur = first(q, "d", "duration");
            if (title.length() == 0 && rid.length() == 0)
                return null;
            if (cover.length() > 0
                    && !cover.startsWith("https://")
                    && !cover.startsWith("http://"))
                cover = "";
            return new String[] { clip(title, 120),
                    clip(artist, 80), clip(cover, 500),
                    clip(rid, 64), clip(album, 120),
                    clip(dur, 8) };
        } catch (Throwable t) { return null; }
    }
    private static String first(Map<String, String> q,
            String... keys) {
        for (String k : keys) {
            String v = q.get(k);
            if (v != null && v.trim().length() > 0)
                return v.trim();
        }
        return "";
    }
    private static String clip(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** Bubble tap: rebuild the Song and play it through
     *  the normal queue entry (ki1.c), so resolver /
     *  full-original rules apply exactly as a search
     *  result tap. */
    public static void playShare(String url) {
        final Context ctx = uiCtx();
        String[] p = parseShare(url);
        if (p == null) return;
        String title = p[0].length() > 0 ? p[0] : "分享歌曲";
        if (p[3].length() == 0) {
            toast(ctx, "这首分享缺少歌曲信息，无法播放");
            return;
        }
        int dur = 0;
        try { dur = Integer.parseInt(p[5]); }
        catch (Throwable ignored) {}
        if (dur < 0) dur = 0;
        try {
            Class<?> ki1 = Class.forName("ki1");
            Object allowed = ki1.getMethod("g").invoke(null);
            if (!Boolean.TRUE.equals(allowed)) {
                toast(ctx, "请先登录后再播放");
                return;
            }
            Class<?> songCls = Class.forName(
                    "com.klmusic.app.data.Song");
            Constructor<?> ctor = songCls.getConstructor(
                    String.class, String.class, String.class,
                    String.class, int.class, String.class,
                    List.class, boolean.class);
            Object song = ctor.newInstance(p[3], title, p[1],
                    p[4], dur,
                    p[2].length() > 0 ? p[2] : null,
                    new ArrayList<String>(), false);
            ki1.getMethod("c", int.class, List.class)
                    .invoke(null, 0,
                            Collections.singletonList(song));
            toast(ctx, "正在播放：" + display(title, p[1]));
        } catch (Throwable t) {
            toast(ctx, "播放失败，请稍后重试");
        }
    }

    /** Deep-link entry (MainActivity onCreate/onNewIntent).
     *  Only klmusic://song links are acted on; anything
     *  else (launcher intent etc.) is ignored. Playback
     *  is delayed briefly so cold-start login restore /
     *  player init finish first; the same link re-fired
     *  within 3s (onCreate + onNewIntent) plays once. */
    public static void handleIntent(final Context ctx,
            Intent intent) {
        try {
            if (intent == null || intent.getData() == null)
                return;
            final String url =
                    intent.getData().toString();
            if (!url.regionMatches(true, 0,
                    "klmusic://", 0, 10))
                return;
            if (parseShare(url) == null) {
                toast(ctx, "分享链接无效");
                return;
            }
            long now = System.currentTimeMillis();
            if (url.equals(lastDeepUrl)
                    && now - lastDeepAt < 3000L)
                return;
            lastDeepUrl = url;
            lastDeepAt = now;
            MAIN.postDelayed(new Runnable() {
                public void run() { playShare(url); }
            }, 900L);
        } catch (Throwable ignored) {}
    }
}
