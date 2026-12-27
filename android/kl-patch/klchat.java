import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.res.Configuration;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.FrameLayout;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.MessageDigest;

/** Chatroom client core (3.0.37).
 * Backend contract (deploy-265): every call carries
 * X-App-Key + Bearer login token; responses only ever
 * contain nickname/avatar/userId -- never email, and this
 * client never renders one.
 *   GET  /api/chat/public?after=&limit=50
 *   POST /api/chat/public {text}
 *   GET  /api/chat/conversations
 *   POST /api/chat/friend/request {userId}
 *   POST /api/chat/friend/respond {requestId,accept}
 *   POST /api/chat/friend/remove {userId}
 *   GET  /api/chat/private?with=&after=
 *   POST /api/chat/private {with,text}   (friends only)
 *   GET  /api/chat/temp?with=&after=
 *   POST /api/chat/temp {with,text}      (24h temp chat)
 *   POST /api/chat/block {userId}
 *   POST /api/chat/report {messageId,reason}
 *   POST /api/chat/read {with,kind}
 * Also owns the settings-row entry: right-side blue unread
 * value (snapshot tick, realtime) + click (login gate). */
public final class klchat {
    private klchat() {}

    public interface Cb {
        void onOk(JSONObject root);
        void onErr(String msg);
    }

    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());
    private static final td1 tick = new td1(0L);
    private static volatile long tickCount = 0L;
    private static volatile int unread = -1; // -1 unknown
    private static volatile boolean pollerStarted = false;
    private static String cachedKey = null;
    /** Server-authoritative send block: admin-warning
     *  cooldown (length varies by content/level server
     *  side) and admin/auto mute. The countdown and the
     *  input disable follow ONLY the server-returned
     *  until / remaining seconds -- never a locally
     *  hardcoded duration. A later response replaces the
     *  stored value, so a shortened or lifted block takes
     *  effect on the next poll; local clock only renders
     *  the remaining time between server syncs. */
    public static volatile long cooldownUntilMs = 0L;
    private static volatile long warnUntilMs = 0L;
    private static volatile long muteUntilMs = 0L;
    private static volatile String warnLevelText = "";
    private static volatile String warnMessage = "";
    public static final String DEFAULT_WARN_MESSAGE =
            "你近期发送的文本已被系统标记并警告";
    public static final String MUTE_MESSAGE =
            "你已被禁言，暂时不能发送消息";
    /** Timed room closure (server-authoritative): while
     *  active the chat page shows the red disabled strip
     *  above the input and sending is blocked locally too;
     *  the server still rejects sends on its own. */
    public static volatile long roomDisabledUntilMs = 0L;
    private static volatile boolean roomDisabledFlag = false;
    public static volatile String pinnedText = "";
    public static volatile long slowUntilMs = 0L;
    public static boolean roomDisabledNow() {
        return roomDisabledFlag
                || roomDisabledUntilMs
                        > System.currentTimeMillis();
    }
    public static long roomDisabledRemainingMs() {
        long r = roomDisabledUntilMs
                - System.currentTimeMillis();
        return r > 0 ? r : 0L;
    }
    public static long slowRemainingMs() {
        long r = slowUntilMs - System.currentTimeMillis();
        return r > 0 ? r : 0L;
    }
    public static long cooldownRemainingMs() {
        long r = cooldownUntilMs - System.currentTimeMillis();
        return r > 0 ? r : 0L;
    }
    public static boolean mutedNow() {
        long now = System.currentTimeMillis();
        return muteUntilMs > now && muteUntilMs >= warnUntilMs;
    }
    /** Label for the active block (mute wins when later). */
    public static String cooldownLabel() {
        if (mutedNow()) return MUTE_MESSAGE;
        return warnMessage.length() > 0
                ? warnMessage : DEFAULT_WARN_MESSAGE;
    }
    /** Server level text (e.g. level/levelText), "" if none. */
    public static String cooldownLevelText() {
        return mutedNow() ? "" : warnLevelText;
    }
    /** Remaining seconds, humanised for long mutes but the
     *  exact second count always shown. */
    public static String formatRemaining(long remMs) {
        long sec = (remMs + 999L) / 1000L;
        if (sec < 120L) return sec + " 秒";
        if (sec < 7200L)
            return "约 " + ((sec + 59L) / 60L)
                    + " 分钟（" + sec + " 秒）";
        if (sec < 172800L)
            return "约 " + ((sec + 3599L) / 3600L)
                    + " 小时（" + sec + " 秒）";
        return "约 " + ((sec + 86399L) / 86400L)
                + " 天（" + sec + " 秒）";
    }
    private static void recomputeCooldown() {
        cooldownUntilMs = Math.max(warnUntilMs, muteUntilMs);
    }
    /** until-like field (sec or ms epoch) -> ms, -1 absent. */
    private static long untilField(JSONObject o, String... keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v instanceof Number) {
                long t = ((Number) v).longValue();
                if (t > 0L && t < 100000000000L) t *= 1000L;
                return t;
            }
        }
        return -1L;
    }
    /** remaining-seconds field -> until ms, -1 absent. */
    private static long remainingField(JSONObject o,
            String... keys) {
        for (String k : keys) {
            double rem = o.optDouble(k, -1);
            if (rem >= 0)
                return System.currentTimeMillis()
                        + (long) (rem * 1000.0);
        }
        return -1L;
    }
    private static String textField(JSONObject o, String... keys) {
        for (String k : keys) {
            Object v = o.opt(k);
            if (v != null && v != JSONObject.NULL
                    && String.valueOf(v).trim().length() > 0)
                return String.valueOf(v).trim();
        }
        return "";
    }
    /** Room closure / pinned / slow-mode state, tolerant
     *  to the parallel backend's field naming. A room
     *  object, when present, is authoritative (absent
     *  closed flag inside it means open again); bare
     *  top-level fields only replace what they carry. */
    private static void noteRoomState(JSONObject root) {
        try {
            JSONObject room = root.optJSONObject("room");
            if (room == null)
                room = root.optJSONObject("chatRoom");
            if (room == null)
                room = root.optJSONObject("roomState");
            if (room != null) {
                roomDisabledFlag =
                        room.optBoolean("closed", false)
                        || room.optBoolean("disabled", false)
                        || room.optBoolean("chatDisabled",
                                false);
                long until = untilField(room, "closedUntil",
                        "disabledUntil", "until", "reopenAt",
                        "closedUntilMs", "disabledUntilMs");
                if (until < 0L)
                    until = remainingField(room,
                            "closedRemainingSec",
                            "disabledRemainingSec",
                            "remainingSec");
                roomDisabledUntilMs =
                        until >= 0L ? until : 0L;
                if (room.has("pinned"))
                    notePinned(room.opt("pinned"));
                long slow = untilField(room, "slowUntil",
                        "slowModeUntil", "nextSendAt",
                        "nextAllowedAt");
                if (slow >= 0L) slowUntilMs = slow;
            }
            if (root.has("roomClosed")
                    || root.has("chatClosed")
                    || root.has("chatDisabled")
                    || root.has("roomDisabled"))
                roomDisabledFlag =
                        root.optBoolean("roomClosed", false)
                        || root.optBoolean("chatClosed", false)
                        || root.optBoolean("chatDisabled",
                                false)
                        || root.optBoolean("roomDisabled",
                                false);
            long until = untilField(root, "roomClosedUntil",
                    "chatDisabledUntil", "closedUntil",
                    "disabledUntil", "reopenAt");
            if (until < 0L)
                until = remainingField(root,
                        "roomClosedRemainingSec",
                        "chatDisabledRemainingSec");
            if (until >= 0L) roomDisabledUntilMs = until;
            if (root.has("pinned"))
                notePinned(root.opt("pinned"));
            long slow = untilField(root, "slowUntil",
                    "slowModeUntil", "nextSendAt",
                    "nextAllowedAt");
            if (slow < 0L)
                slow = remainingField(root,
                        "slowRemainingSec",
                        "slowModeRemainingSec");
            if (slow >= 0L) slowUntilMs = slow;
        } catch (Throwable ignored) {}
    }
    private static void notePinned(Object v) {
        if (v == null || v == JSONObject.NULL) {
            pinnedText = "";
            return;
        }
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v;
            // enabled=false is authoritative even when the
            // server keeps the old text (announcement
            // switched off): bar must disappear at once.
            if (o.has("enabled")
                    && !o.optBoolean("enabled", false)) {
                pinnedText = "";
                return;
            }
            String nick = o.optString("nickname", "").trim();
            String title = o.optString("title", "").trim();
            String text = o.optString("text",
                    o.optString("content", "")).trim();
            String head = title.length() > 0 ? title : nick;
            pinnedText = text.length() == 0 ? title
                    : (head.length() > 0
                            ? head + "：" + text
                            : text);
        } else {
            pinnedText = String.valueOf(v);
        }
    }
    // ---------- warning top banner ----------
    // Admin warning notification: light-red banner
    // sliding down from the top of whatever screen is
    // showing, dark-red text (user spec). Triggered by
    // a NEW warnedAt in any chat response -- not only
    // while the (as short as 10s) cooldown is active,
    // which is why warnings used to vanish unseen:
    // the old popup only fired inside the chat page
    // and only during the cooldown window, while the
    // background poll ran every 12s.
    private static java.lang.ref.WeakReference<Activity>
            resumedActivity = null;
    private static boolean trackerRegistered = false;
    private static View warnBanner = null;
    private static long lastOpenChatMs = 0L;
    private static void ensureActivityTracker() {
        if (trackerRegistered) return;
        Context ctx = appCtx();
        if (!(ctx instanceof android.app.Application))
            return;
        trackerRegistered = true;
        try {
            ((android.app.Application) ctx)
                .registerActivityLifecycleCallbacks(
                new android.app.Application
                        .ActivityLifecycleCallbacks() {
                public void onActivityCreated(Activity a,
                        android.os.Bundle b) {}
                public void onActivityStarted(Activity a) {}
                public void onActivityResumed(Activity a) {
                    resumedActivity =
                        new java.lang.ref
                                .WeakReference<Activity>(a);
                }
                public void onActivityPaused(Activity a) {
                    if (resumedActivity != null
                            && resumedActivity.get() == a)
                        resumedActivity = null;
                }
                public void onActivityStopped(Activity a) {
                    if (resumedActivity != null
                            && resumedActivity.get() == a)
                        resumedActivity = null;
                }
                public void onActivitySaveInstanceState(
                        Activity a, android.os.Bundle b) {}
                public void onActivityDestroyed(
                        Activity a) {}
            });
        } catch (Throwable ignored) {}
    }
    private static Activity currentActivity() {
        ensureActivityTracker();
        if (resumedActivity != null) {
            Activity a = resumedActivity.get();
            if (a != null && !a.isFinishing()
                    && !a.isDestroyed())
                return a;
        }
        Context ctx = uiCtx();
        if (ctx instanceof Activity) {
            Activity a = (Activity) ctx;
            // Fallback only when truly in front, else
            // the banner lands on a stopped activity
            // and the warning is consumed unseen.
            try {
                View decor = a.getWindow()
                        .getDecorView();
                if (!a.isFinishing() && !a.isDestroyed()
                        && decor.getWindowVisibility()
                                == View.VISIBLE
                        && decor.hasWindowFocus())
                    return a;
            } catch (Throwable ignored) {}
        }
        return null;
    }
    static void showWarningBanner(final String text) {
        showTopBanner(text, android.graphics.Color.rgb(255, 228, 228),
                android.graphics.Color.rgb(160, 0, 0), null);
    }
    /** Slide-down top banner on the current activity
     *  (warning red / chat blue share this mechanism).
     *  Safe to call from any thread. */
    static void showTopBanner(final String text,
            final int bgColor, final int fgColor,
            final Runnable onTap) {
        showTopBanner(text, bgColor, fgColor, onTap,
                false, null);
    }
    /** Chat banners are chat-page-only (3.0.48): the
     *  visibility check is repeated on the main thread
     *  at draw time, and leaving the chat page before
     *  the banner draws falls back to a system
     *  notification instead of dropping the message. */
    private static void showTopBanner(final String text,
            final int bgColor, final int fgColor,
            final Runnable onTap, final boolean chatOnly,
            final Runnable onHidden) {
        MAIN.post(new Runnable() {
            public void run() {
                try {
                    Activity act = currentActivity();
                    if (act == null
                            || (chatOnly
                                    && !isChatPageVisible(
                                            act))) {
                        if (onHidden != null)
                            onHidden.run();
                        return;
                    }
                    ViewGroup decor = (ViewGroup) act
                            .getWindow().getDecorView();
                    if (warnBanner != null
                            && warnBanner.getParent()
                                    instanceof ViewGroup)
                        ((ViewGroup) warnBanner
                                .getParent())
                                .removeView(warnBanner);
                    float dp = act.getResources()
                            .getDisplayMetrics().density;
                    TextView v = new TextView(act);
                    v.setText(text);
                    v.setTextSize(15f);
                    v.setTypeface(android.graphics
                            .Typeface.DEFAULT_BOLD);
                    v.setTextColor(fgColor);
                    v.setGravity(Gravity.CENTER);
                    android.graphics.drawable
                            .GradientDrawable bg =
                            new android.graphics.drawable
                                    .GradientDrawable();
                    bg.setCornerRadius(16f * dp);
                    bg.setColor(bgColor);
                    v.setBackground(bg);
                    int padH = (int) (16f * dp);
                    int padV = (int) (12f * dp);
                    v.setPadding(padH, padV, padH, padV);
                    v.setElevation(12f * dp);
                    int statusH = 0;
                    try {
                        statusH = act.getWindow()
                                .getDecorView()
                                .getRootWindowInsets()
                                .getInsets(android.view
                                        .WindowInsets.Type
                                        .statusBars()).top;
                    } catch (Throwable ignored) {}
                    FrameLayout.LayoutParams lp =
                            new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams
                                    .MATCH_PARENT,
                            FrameLayout.LayoutParams
                                    .WRAP_CONTENT);
                    // Full-ratio: banner capped/centred
                    // on wide windows via the shared
                    // responsive layer; 16dp margins on
                    // phones unchanged.
                    float sideDp = Math.max(16f,
                            (klresponsive.windowW()
                                    - klresponsive
                                            .contentMaxWidthDp())
                                    / 2f);
                    lp.leftMargin = (int) (sideDp * dp);
                    lp.rightMargin = (int) (sideDp * dp);
                    lp.topMargin = statusH
                            + (int) (12f * dp);
                    lp.gravity = Gravity.TOP;
                    decor.addView(v, lp);
                    warnBanner = v;
                    // Shared COUI motion layer: entry
                    // slide/fade/blur deep->shallow on
                    // the enter curve; dismissWarning-
                    // Banner is its exact reverse.
                    v.setTranslationY(-140f * dp);
                    v.setAlpha(0f);
                    if (klcouimotion.reducedMotion(act)) {
                        v.setTranslationY(0f);
                        v.setAlpha(1f);
                    } else {
                        final TextView bv = v;
                        v.animate().translationY(0f)
                                .alpha(1f)
                                .setDuration(klcouimotion
                                        .DUR_PAGE_MS)
                                .setInterpolator(klcouimotion
                                        .enterInterpolator())
                                .setUpdateListener(
                                    new android.animation
                                    .ValueAnimator
                                    .AnimatorUpdateListener() {
                                    public void
                                    onAnimationUpdate(
                                            android.animation
                                            .ValueAnimator a) {
                                        klcouimotion.setBlur(
                                                bv, 14f * (1f
                                                - bv.getAlpha()));
                                    }
                                })
                                .withEndAction(new Runnable() {
                                    public void run() {
                                        klcouimotion
                                                .clearBlur(bv);
                                    }
                                }).start();
                    }
                    klcouimotion.attachPressFeedback(v);
                    final View shown = v;
                    v.setOnClickListener(
                            new View.OnClickListener() {
                        public void onClick(View view) {
                            dismissWarningBanner(shown);
                            if (onTap != null) onTap.run();
                        }
                    });
                    MAIN.postDelayed(new Runnable() {
                        public void run() {
                            dismissWarningBanner(shown);
                        }
                    }, 5500L);
                } catch (Throwable ignored) {}
            }
        });
    }
    private static void dismissWarningBanner(
            final View v) {
        try {
            if (warnBanner == v) warnBanner = null;
            float dp = v.getResources()
                    .getDisplayMetrics().density;
            v.animate().cancel();
            if (klcouimotion.reducedMotion(
                    v.getContext())) {
                if (v.getParent() instanceof ViewGroup)
                    ((ViewGroup) v.getParent())
                            .removeView(v);
                return;
            }
            // Exact reverse of the entry: same travel,
            // exit curve, blur shallow->deep. Starts
            // from the current position, so a tap
            // mid-entry reverses in place.
            v.animate().translationY(-140f * dp)
                    .alpha(0f)
                    .setDuration(klcouimotion.DUR_POP_MS)
                    .setInterpolator(
                            klcouimotion.exitInterpolator())
                    .setUpdateListener(new android.animation
                            .ValueAnimator
                            .AnimatorUpdateListener() {
                        public void onAnimationUpdate(
                                android.animation
                                .ValueAnimator a) {
                            klcouimotion.setBlur(v,
                                    14f * (1f - v.getAlpha()));
                        }
                    })
                    .withEndAction(new Runnable() {
                        public void run() {
                            klcouimotion.clearBlur(v);
                            if (v.getParent()
                                    instanceof ViewGroup)
                                ((ViewGroup) v
                                        .getParent())
                                        .removeView(v);
                        }
                    }).start();
        } catch (Throwable ignored) {}
    }
    /** New-warning detection by warnedAt (persisted
     *  per account so each warning banners once, even
     *  if the cooldown already expired). */
    private static void maybeWarnBanner(JSONObject root,
            JSONObject w) {
        try {
            long warnedAt = w.optLong("warnedAt", 0L);
            if (warnedAt <= 0L) return;
            if (warnedAt < 100000000000L)
                warnedAt *= 1000L;
            Context ctx = appCtx();
            if (ctx == null) return;
            String meId = "";
            JSONObject me = root.optJSONObject("me");
            if (me != null) {
                meId = idString(me, "userId");
                if (meId.length() == 0)
                    meId = idString(me, "id");
            }
            if (meId.length() == 0)
                meId = String.valueOf(token().hashCode());
            android.content.SharedPreferences sp = ctx
                    .getSharedPreferences(
                            "klchat_warn_seen", 0);
            String key = "seen_" + meId;
            long seen = sp.getLong(key, 0L);
            int warnCount = w.optInt("warnCount", 0);
            int seenCount = sp.getInt(key + "_c", 0);
            if (warnedAt < seen) return;
            if (warnedAt == seen
                    && warnCount <= seenCount) return;
            long age = System.currentTimeMillis()
                    - warnedAt;
            if (age > 24L * 3600000L) {
                sp.edit().putLong(key, warnedAt).putInt(key + "_c", warnCount).apply();
                return;
            }
            // Do not consume the warning while no
            // activity is in front: the banner would be
            // dropped and never shown. Next poll after
            // returning to foreground shows it.
            if (currentActivity() == null) return;
            sp.edit().putLong(key, warnedAt).putInt(key + "_c", warnCount).apply();
            long rem = cooldownRemainingMs();
            String level = cooldownLevelText();
            String text = "系统提示：" + cooldownLabel()
                    + (level.length() > 0
                            ? "（" + level + "）" : "")
                    + (rem > 0
                            ? "，剩余 "
                                    + formatRemaining(rem)
                                    + "内不能发送消息"
                            : "");
            showWarningBanner(text);
        } catch (Throwable ignored) {}
    }
    // ---------- chat message notifications (3.0.47) ----------
    // New private/temp messages and public quote-replies
    // to me: chat page visible -> top banner (same
    // slide-down mechanism as the warning banner, blue,
    // tap opens the chat); app foreground elsewhere or
    // background (process alive) -> system notification
    // on its own channel, tap opens the matching chat
    // (3.0.48 user correction: the in-app banner shows
    // only on the chat page). Own messages never notify;
    // the conversation currently on screen never
    // notifies; per-account persisted baselines dedupe
    // across polls/restarts and make the first run
    // silent (no flood of old unread after upgrade).
    // Lockscreen shows only a generic public version --
    // nickname and text stay private, email is never
    // carried.
    private static final String NOTIFY_CHANNEL = "klchat_msg";
    private static volatile String openKind = "";
    private static volatile String openPeer = "";
    private static volatile String notifyMeId = "";
    /** Chat page reports what is on screen ("" = none /
     *  list), so that conversation stays silent. */
    public static void setOpenChat(String kind, String peer) {
        openKind = kind == null ? "" : kind;
        openPeer = peer == null ? "" : peer;
    }
    // Chat-page visibility is tracked separately from
    // openKind: the friends/temp lists are chat page
    // too but report openKind "". Every attached page
    // registers itself; a page counts only while it is
    // attached, shown, window-visible and hosted by
    // the currently resumed activity, so a chat page
    // paused under another activity (or sliding out
    // after a tab switch) no longer counts.
    private static final java.util.List<
            java.lang.ref.WeakReference<View>>
            chatPageViews =
            new java.util.concurrent.CopyOnWriteArrayList<
                    java.lang.ref.WeakReference<View>>();
    public static void setChatPageShown(View page,
            boolean shown) {
        if (page == null) return;
        for (java.lang.ref.WeakReference<View> r
                : chatPageViews) {
            View v = r.get();
            if (v == null || v == page)
                chatPageViews.remove(r);
        }
        if (shown)
            chatPageViews.add(
                    new java.lang.ref
                            .WeakReference<View>(page));
    }
    private static boolean isChatPageVisible(
            Activity act) {
        if (act == null) return false;
        for (java.lang.ref.WeakReference<View> r
                : chatPageViews) {
            View v = r.get();
            if (v == null) {
                chatPageViews.remove(r);
                continue;
            }
            try {
                if (v.getContext() == act
                        && v.isAttachedToWindow()
                        && v.isShown()
                        && v.getWindowVisibility()
                                == View.VISIBLE)
                    return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }
    private static void ensureNotifyChannel(Context ctx) {
        try {
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(
                            Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(
                    NOTIFY_CHANNEL, "聊天消息",
                    NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("私聊、临时聊天和回复你的消息");
            ch.setLockscreenVisibility(
                    Notification.VISIBILITY_PRIVATE);
            nm.createNotificationChannel(ch);
        } catch (Throwable ignored) {}
    }
    /** Ask once, in context (first chat-page open), on
     *  Android 13+; denial is remembered, never nagged. */
    public static void requestNotifyPermission(Context ctx) {
        try {
            ensureNotifyChannel(ctx);
            if (android.os.Build.VERSION.SDK_INT < 33) return;
            if (!(ctx instanceof Activity)) return;
            if (ctx.checkSelfPermission(
                    "android.permission.POST_NOTIFICATIONS")
                    == android.content.pm.PackageManager
                            .PERMISSION_GRANTED)
                return;
            android.content.SharedPreferences sp = ctx
                    .getSharedPreferences("klchat_notify", 0);
            if (sp.getBoolean("perm_asked", false)) return;
            sp.edit().putBoolean("perm_asked", true).apply();
            ((Activity) ctx).requestPermissions(
                    new String[]{
                        "android.permission.POST_NOTIFICATIONS"},
                    4701);
        } catch (Throwable ignored) {}
    }
    private static android.content.SharedPreferences
            notifyPrefs() {
        Context ctx = appCtx();
        return ctx == null ? null : ctx.getSharedPreferences(
                "klchat_notify", 0);
    }
    private static String notifyPrefix(JSONObject root) {
        String meId = "";
        try {
            JSONObject me = root == null ? null
                    : root.optJSONObject("me");
            if (me != null) {
                meId = idString(me, "userId");
                if (meId.length() == 0)
                    meId = idString(me, "id");
            }
        } catch (Throwable ignored) {}
        if (meId.length() == 0) meId = notifyMeId;
        if (meId.length() == 0)
            meId = "t" + token().hashCode();
        notifyMeId = meId;
        return "a_" + meId + "_";
    }
    private static String clipText(String t, int max) {
        if (t == null) return "";
        t = t.replace('\n', ' ').trim();
        return t.length() > max
                ? t.substring(0, max) + "…" : t;
    }
    private static Intent chatHostIntent(Context ctx,
            String kind, String peer, String nick) {
        Intent i = new Intent();
        i.setClassName(ctx, "com.klmusic.app.klchatpagehost");
        i.putExtra("klchat_tab", "public".equals(kind) ? 0
                : "temp".equals(kind) ? 2 : 1);
        i.putExtra("klchat_kind", kind);
        i.putExtra("klchat_peer", peer == null ? "" : peer);
        i.putExtra("klchat_nick", nick == null ? "" : nick);
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (!(ctx instanceof Activity))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }
    private static void deliverNotify(final String kind,
            final String peer, final String nick,
            String title, String text) {
        deliverNotify(kind, peer, nick, title, text, 0L);
    }
    private static void deliverNotify(final String kind,
            final String peer, final String nick,
            String title, String text, final long msgId) {
        // Robot replies (3.0.59): always a system
        // notification, even while the user sits in the
        // same conversation waiting for the answer --
        // the viewing-silence below consumed the notify
        // baseline, so the reply never surfaced at all.
        // Public quote-replies carry peer=robot userId,
        // private/temp peer=robot too. Other users keep
        // the original viewing/banner logic.
        if ("900000001".equals(peer)) {
            systemNotify(kind, peer, nick, title,
                    clipText(text, 80), msgId);
            return;
        }
        Activity act = currentActivity();
        boolean chatVisible = isChatPageVisible(act);
        boolean viewing = chatVisible
                && kind.equals(openKind)
                && ("public".equals(kind)
                        || peer.equals(openPeer));
        if (viewing) return;
        final String body = clipText(text, 80);
        // Only the chat-page banner waits behind a
        // warning banner; a system notification (app
        // foreground off the chat page, or background)
        // goes out at once. The delayed retry re-checks
        // visibility, so leaving the chat page during
        // the wait turns it into a system notification.
        if (chatVisible && warnBanner != null
                && warnBanner.getParent() != null) {
            final String k2 = kind, p2 = peer, n2 = nick;
            final String t2 = title, x2 = text;
            MAIN.postDelayed(new Runnable() {
                public void run() {
                    deliverNotify(k2, p2, n2, t2, x2);
                }
            }, 6000L);
            return;
        }
        if (chatVisible) {
            final String fTitle = title;
            showTopBanner(title + "：" + body,
                    android.graphics.Color.rgb(227, 240, 255),
                    android.graphics.Color.rgb(10, 60, 140),
                    new Runnable() {
                        public void run() {
                            try {
                                Context ctx = uiCtx();
                                if (ctx != null)
                                    ctx.startActivity(
                                            chatHostIntent(ctx,
                                                    kind, peer,
                                                    nick));
                            } catch (Throwable ignored) {}
                        }
                    }, true, new Runnable() {
                        public void run() {
                            systemNotify(kind, peer, nick,
                                    fTitle, body, msgId);
                        }
                    });
            return;
        }
        systemNotify(kind, peer, nick, title, body, msgId);
    }
    /** System notification: background, or foreground
     *  anywhere except the chat page (3.0.48). */
    private static final java.util.concurrent.atomic
            .AtomicInteger notifySeq =
            new java.util.concurrent.atomic.AtomicInteger();
    private static void systemNotify(String kind,
            String peer, String nick, String title,
            String body, long msgId) {
        try {
            Context ctx = appCtx();
            if (ctx == null) return;
            ensureNotifyChannel(ctx);
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(
                            Context.NOTIFICATION_SERVICE);
            if (nm == null || !nm.areNotificationsEnabled()) {
                // Never swallow silently (3.0.59): while
                // the app is foreground, surface the
                // message plus a prompt to enable the
                // notification permission in system
                // settings. Background with permission
                // off still cannot notify.
                if (currentActivity() != null)
                    showTopBanner(title + "：" + body
                            + "（通知权限未开启，请在系统"
                            + "设置中允许 KL音乐 通知）",
                            android.graphics.Color.rgb(
                                    255, 243, 205),
                            android.graphics.Color.rgb(
                                    133, 100, 4),
                            null);
                return;
            }
            int icon = ctx.getResources().getIdentifier(
                    "ic_launcher", "mipmap",
                    ctx.getPackageName());
            if (icon == 0)
                icon = android.R.drawable.stat_notify_chat;
            int req = (kind + "|" + peer).hashCode();
            PendingIntent pi = PendingIntent.getActivity(
                    ctx, req,
                    chatHostIntent(ctx, kind, peer, nick),
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            // 3.0.61: a fresh notification id per message.
            // Reusing one id per conversation made Android
            // treat every later message as a silent update
            // of the first notification -- no heads-up, no
            // sound, user saw "only notified once".
            int notifyId = 470000 + (notifySeq
                    .incrementAndGet() & 0x3fff)
                    + ((req & 0x3f) << 14);
            Intent replyIntent = new Intent();
            replyIntent.setClassName(ctx, "klchatreply");
            replyIntent.setAction("com.klmusic.app.CHAT_REPLY");
            replyIntent.putExtra("klchat_kind", kind);
            replyIntent.putExtra("klchat_peer",
                    peer == null ? "" : peer);
            replyIntent.putExtra("klchat_nick",
                    nick == null ? "" : nick);
            replyIntent.putExtra("klchat_notify_id", notifyId);
            replyIntent.putExtra("klchat_msg_id", msgId);
            PendingIntent replyPi = PendingIntent
                    .getBroadcast(ctx, notifyId, replyIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT
                                    | PendingIntent
                                            .FLAG_MUTABLE);
            RemoteInput remoteInput = new RemoteInput
                    .Builder("klchat_reply_text")
                    .setLabel("回复").build();
            Notification.Action replyAction =
                    new Notification.Action.Builder(
                            android.R.drawable.ic_menu_send,
                            "回复", replyPi)
                            .addRemoteInput(remoteInput)
                            .build();
            Notification pub = new Notification.Builder(
                    ctx, NOTIFY_CHANNEL)
                    .setSmallIcon(icon)
                    .setContentTitle("KL音乐")
                    .setContentText("你有新的聊天消息")
                    .build();
            Notification n = new Notification.Builder(
                    ctx, NOTIFY_CHANNEL)
                    .setSmallIcon(icon)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new Notification
                            .BigTextStyle().bigText(body))
                    .setContentIntent(pi)
                    .addAction(replyAction)
                    .setOnlyAlertOnce(false)
                    .setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_MESSAGE)
                    .setVisibility(
                            Notification.VISIBILITY_PRIVATE)
                    .setPublicVersion(pub)
                    .build();
            nm.notify(notifyId, n);
        } catch (Throwable ignored) {}
    }
    /** 3.0.61: send a reply typed in the notification
     *  shade (RemoteInput via klchatreply receiver) to
     *  the same conversation, then update that
     *  notification in place (Android keeps a spinner
     *  until the notification is re-posted). */
    public static void replyFromNotify(final Context ctx,
            final String kind, final String peer,
            final String nick, final String text,
            final int notifyId, final long msgId) {
        final String bodyText = text == null ? ""
                : text.trim();
        if (bodyText.length() == 0) return;
        new Thread(new Runnable() {
            public void run() {
                String result;
                try {
                    String path;
                    JSONObject payload;
                    if ("public".equals(kind)) {
                        path = "/api/chat/public";
                        payload = body("text", bodyText);
                        if (msgId > 0L) {
                            payload.put("quoteId",
                                    Long.valueOf(msgId));
                            payload.put("quoteMessageId",
                                    Long.valueOf(msgId));
                            payload.put("quoteNickname",
                                    nick == null ? "" : nick);
                        }
                    } else {
                        path = "/api/chat/" + kind;
                        Object with = peer;
                        try {
                            with = Long.valueOf(
                                    Long.parseLong(peer));
                        } catch (Throwable ignored) {}
                        payload = body("with", with,
                                "text", bodyText);
                    }
                    requestSync("POST", path, payload);
                    result = "已回复：" + clipText(bodyText, 60);
                } catch (Throwable t) {
                    String m = t.getMessage();
                    result = "发送失败："
                            + (m == null || m.length() == 0
                                    ? "请打开应用重试" : m);
                }
                try {
                    Context c = ctx.getApplicationContext();
                    ensureNotifyChannel(c);
                    NotificationManager nm =
                            (NotificationManager) c
                                    .getSystemService(Context
                                            .NOTIFICATION_SERVICE);
                    if (nm == null) return;
                    int icon = c.getResources()
                            .getIdentifier("ic_launcher",
                                    "mipmap",
                                    c.getPackageName());
                    if (icon == 0) icon = android.R.drawable
                            .stat_notify_chat;
                    Notification n = new Notification
                            .Builder(c, NOTIFY_CHANNEL)
                            .setSmallIcon(icon)
                            .setContentTitle(
                                    nick == null
                                            || nick.length() == 0
                                            ? "KL音乐" : nick)
                            .setContentText(result)
                            .setAutoCancel(true)
                            .setOnlyAlertOnce(true)
                            .build();
                    nm.notify(notifyId, n);
                } catch (Throwable ignored) {}
            }
        }, "klchat-notify-reply").start();
    }
    /** Private/temp: notify on a new peer last-message
     *  (server lastId/lastMine; unread-rise fallback for
     *  an old server). Called from the poller only. */
    private static void noteConversationsNotify(
            JSONObject root) {
        try {
            android.content.SharedPreferences sp =
                    notifyPrefs();
            if (sp == null || root == null) return;
            String pre = notifyPrefix(root);
            String[] kinds = {"private", "temp"};
            String[] fields = {"friends", "temp"};
            for (int k = 0; k < kinds.length; k++) {
                JSONArray arr = root.optJSONArray(fields[k]);
                if (arr == null) continue;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject it = arr.optJSONObject(i);
                    if (it == null) continue;
                    String peer = idString(it, "userId");
                    if (peer.length() == 0) continue;
                    String nick = it.optString("nickname",
                            "用户");
                    int unreadN = it.optInt("unread", 0);
                    long lastId = it.optLong("lastId", 0L);
                    String key = pre + kinds[k] + "_" + peer;
                    if (lastId > 0L) {
                        long seen = sp.getLong(key, -1L);
                        if (seen < 0L) {
                            sp.edit().putLong(key, lastId)
                                    .apply();
                            continue;
                        }
                        if (lastId <= seen) continue;
                        sp.edit().putLong(key, lastId).apply();
                        if (it.optBoolean("lastMine", false)
                                || it.optBoolean(
                                        "lastRecalled", false)
                                || unreadN <= 0)
                            continue;
                        deliverNotify(kinds[k], peer, nick,
                                nick + ("temp".equals(kinds[k])
                                        ? "（临时聊天）"
                                        : "（私聊）"),
                                it.optString("lastText", ""),
                                lastId);
                    } else {
                        long lastAt = it.optLong("lastAt", 0L);
                        long seenAt = sp.getLong(key + "_at",
                                -1L);
                        int seenUnread = sp.getInt(
                                key + "_un", -1);
                        sp.edit().putLong(key + "_at", lastAt)
                                .putInt(key + "_un", unreadN)
                                .apply();
                        if (seenAt < 0L || unreadN <= seenUnread
                                || lastAt <= seenAt)
                            continue;
                        deliverNotify(kinds[k], peer, nick,
                                nick + ("temp".equals(kinds[k])
                                        ? "（临时聊天）"
                                        : "（私聊）"),
                                it.optString("lastText", ""),
                                lastId);
                    }
                }
            }
        } catch (Throwable ignored) {}
    }
    /** Public room: notify only quote-replies to me
     *  (server quoteUserId == my id), never own or
     *  ordinary public messages. Poller only. */
    private static void pollPublicNotify() {
        try {
            android.content.SharedPreferences sp =
                    notifyPrefs();
            if (sp == null) return;
            String pre = "a_" + (notifyMeId.length() > 0
                    ? notifyMeId
                    : "t" + token().hashCode()) + "_";
            long seen = sp.getLong(pre + "pub_last", -1L);
            JSONObject root = requestSync("GET",
                    "/api/chat/public?after="
                            + (seen < 0L ? 0L : seen)
                            + "&limit=50", null);
            pre = notifyPrefix(root);
            seen = sp.getLong(pre + "pub_last", -1L);
            JSONArray msgs = root.optJSONArray("messages");
            if (msgs == null) return;
            long maxId = seen;
            for (int i = 0; i < msgs.length(); i++) {
                JSONObject m = msgs.optJSONObject(i);
                if (m == null) continue;
                long id = m.optLong("id", 0L);
                if (id > maxId) maxId = id;
                if (seen < 0L) continue; // baseline, silent
                if (m.optBoolean("mine", false)) continue;
                if (m.optBoolean("recalled", false))
                    continue;
                String qu = idString(m, "quoteUserId");
                if (qu.length() == 0
                        || !qu.equals(notifyMeId))
                    continue;
                String nick = m.optString("nickname",
                        "用户");
                deliverNotify("public",
                        idString(m, "userId"), nick,
                        nick + " 回复了你",
                        m.optString("text", ""), id);
            }
            if (maxId > seen)
                sp.edit().putLong(pre + "pub_last", maxId)
                        .apply();
            else if (seen < 0L)
                sp.edit().putLong(pre + "pub_last", 0L)
                        .apply();
        } catch (Throwable ignored) {}
    }

    // ---------- chat config realtime (3.0.44) ----------
    // Server bumps configVersion on every admin config
    // change (pin/slow/room/keywords/admin-page config)
    // and carries it in state/public/conversations and
    // admin/config responses. A change here immediately
    // re-fetches the admin config and notifies open
    // pages (chat/admin) to refresh -- no manual reopen.
    private static volatile long configVersion = -1L;
    private static final java.util.List<Runnable>
            configListeners =
            new java.util.concurrent.CopyOnWriteArrayList
                    <Runnable>();
    public static void addConfigListener(Runnable r) {
        if (r != null && !configListeners.contains(r))
            configListeners.add(r);
    }
    public static void removeConfigListener(Runnable r) {
        configListeners.remove(r);
    }
    private static void noteConfigVersion(JSONObject root) {
        try {
            long v = root.optLong("configVersion", -1L);
            if (v < 0L) {
                JSONObject room = root.optJSONObject("room");
                if (room != null)
                    v = room.optLong("configVersion", -1L);
            }
            if (v < 0L) return;
            long old = configVersion;
            if (old == v) return;
            configVersion = v;
            if (old < 0L) return; // first sight: baseline
            // Config changed server-side: pull the fresh
            // admin config right away (entry label/value
            // + admin page), then let open pages refresh
            // their room state (pinned/slow/disabled are
            // already in this response via noteRoomState).
            if (loggedIn()) {
                adminProbeAtMs = 0L;
                ensureAdminProbe(true);
            }
            bumpTick();
            for (final Runnable r : configListeners)
                MAIN.post(r);
        } catch (Throwable ignored) {}
    }
    static void noteWarning(JSONObject root, boolean is429) {
        try {
            noteRoomState(root);
            noteConfigVersion(root);
            // Mute state: top-level rejection fields, an
            // auto-mute trigger, or me.chatBannedUntil on
            // ordinary GETs. Present field replaces stored
            // value (0/past = lifted).
            long mute = untilField(root, "chatBannedUntil",
                    "mutedUntil", "bannedUntil",
                    "autoMutedUntil", "muteUntil");
            if (mute < 0L) {
                JSONObject me = root.optJSONObject("me");
                if (me != null)
                    mute = untilField(me, "chatBannedUntil",
                            "mutedUntil", "bannedUntil");
            }
            if (mute < 0L)
                mute = remainingField(root,
                        "mutedRemainingSec", "muteRemainingSec",
                        "bannedRemainingSec");
            if (mute >= 0L) muteUntilMs = mute;

            JSONObject w = root.optJSONObject("warning");
            if (w != null) {
                // Warning object is authoritative even when
                // inactive: replace, never extend locally.
                String level = textField(w, "levelText",
                        "levelLabel", "level", "warnLevel",
                        "severityText", "severity");
                if (level.length() > 0
                        && level.matches("[0-9]+"))
                    level = "等级 " + level;
                warnLevelText = level;
                String msg = textField(w, "message", "text",
                        "reason");
                // Server message may carry a 系统提示 prefix;
                // the bar/dialog add their own framing.
                if (msg.startsWith("系统提示"))
                    msg = msg.substring(4).trim();
                warnMessage = msg;
                if (w.has("active")
                        && !w.optBoolean("active", false)) {
                    warnUntilMs = 0L;
                } else {
                    long until = untilField(w, "until",
                            "untilMs", "cooldownUntil",
                            "cooldown_until");
                    if (until < 0L)
                        until = remainingField(w,
                                "remainingSec", "cooldownSec",
                                "retryAfterSec", "retryAfter",
                                "remaining", "remainingSeconds",
                                "cooldownRemainingSec");
                    // No until/remaining: no local countdown
                    // is invented; server still rejects sends.
                    warnUntilMs = until >= 0L ? until : 0L;
                }
            } else if (is429) {
                // Bare 429 (no warning object): only the
                // server-sent remaining/until counts.
                long until = untilField(root, "until",
                        "untilMs", "cooldownUntil");
                if (until < 0L)
                    until = remainingField(root,
                            "remainingSec", "cooldownSec",
                            "retryAfterSec", "retryAfter",
                            "remaining", "remainingSeconds",
                            "cooldownRemainingSec");
                if (until >= 0L) warnUntilMs = until;
                String level = textField(root, "levelText",
                        "levelLabel", "level", "warnLevel");
                if (level.length() > 0)
                    warnLevelText = level.matches("[0-9]+")
                            ? "等级 " + level : level;
            }
            recomputeCooldown();
            if (w != null) maybeWarnBanner(root, w);
        } catch (Throwable ignored) {}
    }

    // ---------- context / token / key ----------
    static Context appCtx() {
        try {
            Class<?> c = Class.forName(
                    "com.klmusic.app.data.AuthStore");
            Field f = c.getDeclaredField("appContext");
            f.setAccessible(true);
            Context ctx = (Context) f.get(null);
            if (ctx != null) return ctx;
        } catch (Throwable ignored) {}
        try {
            Class<?> c = Class.forName(
                    "android.app.ActivityThread");
            java.lang.reflect.Method m =
                    c.getMethod("currentApplication");
            m.setAccessible(true);
            return (Context) m.invoke(null);
        } catch (Throwable ignored) { return null; }
    }
    /** Prefer the live Activity captured by kllyrmenu so the
     *  chat page joins the app task instead of a new one. */
    private static Context uiCtx() {
        try {
            Class<?> c = Class.forName("kllyrmenu");
            Field f = c.getDeclaredField("activityRef");
            f.setAccessible(true);
            java.lang.ref.WeakReference<?> r =
                    (java.lang.ref.WeakReference<?>) f.get(null);
            if (r != null && r.get() instanceof Context)
                return (Context) r.get();
        } catch (Throwable ignored) {}
        return appCtx();
    }
    static String token() {
        Context ctx = appCtx();
        if (ctx == null) return "";
        try {
            String t = ctx.getSharedPreferences(
                    "klmusic_auth", 0).getString("token", "");
            return t == null ? "" : t.trim();
        } catch (Throwable t) { return ""; }
    }
    public static boolean loggedIn() { return token().length() > 0; }
    private static String appKey() {
        if (cachedKey != null) return cachedKey;
        try {
            Class<?> c = Class.forName("com.klmusic.app.klnet");
            Field f = c.getDeclaredField("KEY");
            f.setAccessible(true);
            Object v = f.get(null);
            cachedKey = v == null ? "" : v.toString();
        } catch (Throwable t) { cachedKey = ""; }
        return cachedKey;
    }
    static String base() {
        try {
            Class<?> c = Class.forName("com.klmusic.app.klnet");
            Field f = c.getDeclaredField("BASE");
            f.setAccessible(true);
            Object v = f.get(null);
            if (v != null) return v.toString();
        } catch (Throwable ignored) {}
        return "https://klmusic.go.altare.global";
    }
    /** Chat runs entirely on Bot-Hosting (512MB store);
     *  main server only validates login. Account/me
     *  calls stay on the main server. */
    static String chatBase() {
        return "https://4cv4fnuc28.apps.bot-hosting.cloud";
    }
    static String baseFor(String path) {
        return path != null && path.startsWith("/api/chat/")
                ? chatBase() : base();
    }


    // ---------- startup preload ----------
    // Fired from the app-start hook (kq0, beside
    // klpoll.start) on a background thread: never blocks
    // the first frame. Warms unread count, room/pinned/
    // slow/mute state, admin entry, and caches the
    // latest public messages + conversations so opening
    // the chat page renders instantly, then refreshes.
    private static volatile JSONObject preloadPublic = null;
    private static volatile JSONObject preloadConv = null;
    // Preload payloads are per-account (me/mine/unread):
    // bind them to the token that fetched them so an
    // in-app account switch never renders the previous
    // account's view (its messages stuck on the right).
    private static volatile String preloadToken = "";
    private static volatile boolean preloading = false;
    private static volatile long preloadAtMs = 0L;
    public static JSONObject cachedPublic() {
        return token().equals(preloadToken)
                ? preloadPublic : null;
    }
    public static JSONObject cachedConversations() {
        return token().equals(preloadToken)
                ? preloadConv : null;
    }
    public static void preload() {
        if (preloading) return;
        preloading = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    // Poller first: it idles while logged
                    // out and picks up a session login, so
                    // warning banners work on any page.
                    ensurePoller();
                    Context nctx = appCtx();
                    if (nctx != null)
                        ensureNotifyChannel(nctx);
                    if (!loggedIn()) return;
                    final String tok = token();
                    preloadToken = tok;
                    preloadAtMs = System.currentTimeMillis();
                    ensureAdminProbe(false);
                    // Parallel warm-up (3.0.44): public
                    // room, conversations/unread and room
                    // state at once instead of serially, so
                    // the cache is ready before the user
                    // can tap into chat; opening renders
                    // cache instantly, then increments.
                    Thread t1 = new Thread(new Runnable() {
                        public void run() {
                            try {
                                JSONObject conv =
                                        requestSync("GET",
                                        "/api/chat/conversations",
                                        null);
                                if (tok.equals(token())) {
                                    preloadConv = conv;
                                    setUnread(conv.optInt(
                                            "unreadTotal", 0));
                                }
                            } catch (Throwable ignored) {}
                        }
                    }, "klchat-pre-conv");
                    Thread t2 = new Thread(new Runnable() {
                        public void run() {
                            try {
                                JSONObject pub =
                                        requestSync("GET",
                                        "/api/chat/public?after=0"
                                                + "&limit=50",
                                        null);
                                if (tok.equals(token()))
                                    preloadPublic = pub;
                            } catch (Throwable ignored) {}
                        }
                    }, "klchat-pre-pub");
                    t1.start(); t2.start();
                    try {
                        requestSync("GET", "/api/chat/state",
                                null);
                    } catch (Throwable ignored) {}
                    try { t1.join(8000L); } catch (Throwable ignored) {}
                    try { t2.join(8000L); } catch (Throwable ignored) {}
                } finally {
                    preloading = false;
                }
            }
        }, "klchat-preload").start();
    }
    /** Re-warm when the cache is stale or for another
     *  account; called when chat is opened so the next
     *  open is instant too. Never blocks the open. */
    public static void preloadIfStale() {
        if (!loggedIn()) return;
        if (!token().equals(preloadToken)
                || System.currentTimeMillis() - preloadAtMs
                        > 60000L)
            preload();
    }

    // ---------- settings row ----------
    /** Right-side blue value, realtime via snapshot tick. */
    public static String valueLabel() {
        tick.g(); // snapshot read: recompose on unread change
        ensurePoller();
        if (!loggedIn()) return "未登录";
        int u = unread;
        if (u > 0) return u + "条未读";
        return "进入";
    }
    /** Settings chat row click: login gate, else open
     *  the chat host page (public room tab). There is
     *  no settings friend row (user correction): friends
     *  live inside the chat page's 好友与私聊 tab. The
     *  bottom-nav chat tab does NOT use this: it switches
     *  in-page via showEmbedded(). */
    public static ee0 entryEe0() {
        return new ee0() {
            public Object invoke() {
                try {
                    Context ctx = uiCtx();
                    if (ctx == null) return tf2.a;
                    if (!loggedIn()) {
                        Toast.makeText(ctx,
                            "请先登录后再使用聊天室",
                            Toast.LENGTH_LONG).show();
                        return tf2.a;
                    }
                    long nowMs = System
                            .currentTimeMillis();
                    if (nowMs - lastOpenChatMs < 800L)
                        return tf2.a;
                    lastOpenChatMs = nowMs;
                    Intent i = new Intent();
                    i.setClassName(ctx,
                            "com.klmusic.app.klchatpagehost");
                    i.putExtra("klchat_tab", 0);
                    i.addFlags(Intent
                            .FLAG_ACTIVITY_SINGLE_TOP);
                    if (!(ctx instanceof Activity))
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                } catch (Throwable ignored) {}
                return tf2.a;
            }
        };
    }

    // ---------- embedded chat tab (bottom nav) ----------
    // One retained klchatpage mounted on the main
    // activity decorView above the scaffold, leaving the
    // player bar + bottom nav strip uncovered and
    // clickable (bottomMargin). show/hide are called
    // from composition (zp0 ordinal dispatch), so the
    // actual view-tree write is posted to the main
    // handler and coalesced; repeat calls while already
    // in the wanted state queue nothing.
    private static klchatpage embeddedPage = null;
    private static boolean embeddedWanted = false;
    private static boolean embeddedPostPending = false;
    // 3.0.40: the embedded chat overlay must move WITH
    // the host AnimatedContent page transition instead
    // of popping in/out instantly on top of it (user
    // video: switching to/from chat showed both pages
    // overlapping as a double ghost). zp0 passes the
    // tab ordinal; direction follows ordinal order,
    // same convention as the host slide (higher ordinal
    // enters from the right, lower from the left), and
    // the overlay slides+fades the same way over the
    // same ~280ms. Leaving chat keeps the overlay
    // mounted for the exit slide, then unmounts.
    private static int embeddedFromOrdinal = -1;
    private static int embeddedToOrdinal = -1;
    private static boolean embeddedAnimating = false;
    private static boolean embeddedAnimEnter = false;
    private static int embeddedAnimGen = 0;
    private static final Runnable embeddedSync =
            new Runnable() {
        public void run() {
            embeddedPostPending = false;
            syncEmbedded();
        }
    };
    private static int embeddedBottomMarginPx(
            Context ctx) {
        boolean landscape = ctx.getResources()
                .getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE;
        float dp = ctx.getResources()
                .getDisplayMetrics().density;
        return (int) ((landscape ? 84f : 148f) * dp);
    }
    private static void queueEmbeddedSync() {
        if (embeddedPostPending) return;
        embeddedPostPending = true;
        MAIN.post(embeddedSync);
    }
    /** Bottom-nav chat tab selected: mount in-page. */
    public static void showEmbedded(int ordinal) {
        if (embeddedWanted && embeddedPage != null
                && embeddedPage.getParent() != null
                && !embeddedAnimating) {
            // already settled on chat; still refresh the
            // margin on rotation via the sync path
            try {
                Context ctx = uiCtx();
                if (ctx != null
                        && embeddedPage.getContext() == ctx) {
                    android.view.ViewGroup.LayoutParams lp =
                            embeddedPage.getLayoutParams();
                    if (lp instanceof ViewGroup
                            .MarginLayoutParams
                            && ((ViewGroup.MarginLayoutParams) lp)
                                    .bottomMargin
                            == embeddedBottomMarginPx(ctx))
                        return;
                }
            } catch (Throwable ignored) {}
        }
        if (!embeddedWanted)
            embeddedFromOrdinal = embeddedToOrdinal;
        embeddedWanted = true;
        embeddedToOrdinal = ordinal;
        queueEmbeddedSync();
    }
    public static void showEmbedded() {
        showEmbedded(1);
    }
    /** Any other bottom-nav tab: slide out with the
     *  host transition, then unmount (state kept in
     *  the retained page; polling stops on detach). */
    public static void hideEmbedded(int ordinal) {
        if (!embeddedWanted && (embeddedPage == null
                || embeddedPage.getParent() == null)) {
            embeddedToOrdinal = ordinal;
            return;
        }
        if (!embeddedWanted && embeddedAnimating) {
            embeddedToOrdinal = ordinal;
            return; // exit slide already running
        }
        if (embeddedWanted)
            embeddedFromOrdinal = 1;
        embeddedWanted = false;
        embeddedToOrdinal = ordinal;
        queueEmbeddedSync();
    }
    public static void hideEmbedded() {
        hideEmbedded(0);
    }
    private static void syncEmbedded() {
        try {
            if (!embeddedWanted) {
                if (embeddedPage == null
                        || !(embeddedPage.getParent()
                                instanceof ViewGroup))
                    return;
                final klchatpage page = embeddedPage;
                // Leaving the chat tab: banner rights end
                // now, not after the exit slide detaches.
                setChatPageShown(page, false);
                final ViewGroup parent =
                        (ViewGroup) page.getParent();
                // exit direction: chat (1) leaves opposite
                // the incoming tab
                int dir = embeddedToOrdinal > 1 ? -1 : 1;
                float w = page.getWidth();
                if (w <= 0) w = parent.getWidth();
                // Cancel first: the old animation's end
                // action runs on cancel and must not clear
                // the new animation's flag (generation
                // guard below also ignores stale ends).
                page.animate().cancel();
                final int gen = ++embeddedAnimGen;
                embeddedAnimating = true;
                embeddedAnimEnter = false;
                page.animate()
                        .translationX(dir * w * 0.30f)
                        .alpha(0f)
                        .setDuration(klcouimotion.DUR_PAGE_MS)
                        .setInterpolator(
                            klcouimotion.exitInterpolator())
                        .setUpdateListener(
                            new android.animation
                            .ValueAnimator
                            .AnimatorUpdateListener() {
                            public void onAnimationUpdate(
                                    android.animation
                                    .ValueAnimator a) {
                                klcouimotion.setBlur(page,
                                        14f * (1f - page
                                                .getAlpha()));
                            }
                        })
                        .withEndAction(new Runnable() {
                            public void run() {
                                if (gen != embeddedAnimGen)
                                    return;
                                embeddedAnimating = false;
                                if (!embeddedWanted
                                        && page.getParent()
                                                == parent)
                                    parent.removeView(page);
                                page.setAlpha(1f);
                                page.setTranslationX(0f);
                                klcouimotion.clearBlur(page);
                            }
                        })
                        .start();
                return;
            }
            Context ctx = uiCtx();
            if (!(ctx instanceof Activity)) return;
            Activity act = (Activity) ctx;
            if (act.isFinishing() || act.isDestroyed())
                return;
            ViewGroup decor = (ViewGroup) act.getWindow()
                    .getDecorView();
            // Rebuild after an in-app theme switch: the
            // cached page keeps the dark flag (and every
            // color) from first creation, so without this
            // the chat tab stays in the old theme until
            // the process restarts.
            if (embeddedPage == null
                    || embeddedPage.getContext() != act
                    || embeddedPage.isDarkTheme()
                            != com.klmusic.app.kltheme
                                    .isDark(act)) {
                if (embeddedPage != null
                        && embeddedPage.getParent()
                                instanceof ViewGroup)
                    ((ViewGroup) embeddedPage.getParent())
                            .removeView(embeddedPage);
                embeddedPage = new klchatpage(act, true, 0,
                        null);
            }
            int margin = embeddedBottomMarginPx(act);
            boolean fresh = embeddedPage.getParent()
                    != decor;
            if (fresh) {
                if (embeddedPage.getParent()
                        instanceof ViewGroup)
                    ((ViewGroup) embeddedPage.getParent())
                            .removeView(embeddedPage);
                FrameLayout.LayoutParams lp =
                        new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT);
                lp.bottomMargin = margin;
                decor.addView(embeddedPage, lp);
            } else {
                android.view.ViewGroup.LayoutParams lp =
                        embeddedPage.getLayoutParams();
                if (lp instanceof ViewGroup
                        .MarginLayoutParams
                        && ((ViewGroup.MarginLayoutParams) lp)
                                .bottomMargin != margin) {
                    ((ViewGroup.MarginLayoutParams) lp)
                            .bottomMargin = margin;
                    embeddedPage.setLayoutParams(lp);
                }
            }
            embeddedPage.bringToFront();
            setChatPageShown(embeddedPage, true);
            if (!fresh && embeddedAnimating
                    && embeddedAnimEnter) {
                // Enter slide already running (repeat
                // composition / rotation): margin above
                // is refreshed, do not restart the slide.
                return;
            }
            if (fresh || embeddedAnimating) {
                // enter from the side the host page slides
                // in from; first ever mount (no previous
                // tab known) just fades
                int from = embeddedFromOrdinal;
                int dir = from < 0 ? 0
                        : (1 > from ? 1 : -1);
                float w = decor.getWidth();
                if (w <= 0)
                    w = act.getResources()
                            .getDisplayMetrics().widthPixels;
                // Reversal mid-exit continues from the
                // current translation/alpha (one
                // continuous motion); only a fresh
                // mount starts from the side offset.
                boolean reversing = embeddedAnimating
                        && !embeddedAnimEnter;
                embeddedPage.animate().cancel();
                final int gen = ++embeddedAnimGen;
                embeddedAnimating = true;
                embeddedAnimEnter = true;
                if (!reversing) {
                    embeddedPage.setTranslationX(
                            dir * w * 0.30f);
                    embeddedPage.setAlpha(0f);
                }
                if (klcouimotion.reducedMotion(act)) {
                    embeddedPage.setTranslationX(0f);
                    embeddedPage.setAlpha(1f);
                    klcouimotion.clearBlur(embeddedPage);
                    embeddedAnimating = false;
                    return;
                }
                embeddedPage.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(klcouimotion.DUR_PAGE_MS)
                        .setInterpolator(
                            klcouimotion.enterInterpolator())
                        .setUpdateListener(
                            new android.animation
                            .ValueAnimator
                            .AnimatorUpdateListener() {
                            public void onAnimationUpdate(
                                    android.animation
                                    .ValueAnimator a) {
                                klcouimotion.setBlur(
                                        embeddedPage,
                                        14f * (1f
                                                - embeddedPage
                                                        .getAlpha()));
                            }
                        })
                        .withEndAction(new Runnable() {
                            public void run() {
                                if (gen != embeddedAnimGen)
                                    return;
                                embeddedAnimating = false;
                                klcouimotion.clearBlur(
                                        embeddedPage);
                            }
                        })
                        .start();
            }
        } catch (Throwable ignored) {}
    }
    private static void bumpTick() {
        // Snapshot writes never inline during composition:
        // valueLabel() runs inside composition and calls
        // ensurePoller; post the write to the next frame.
        MAIN.post(new Runnable() {
            public void run() { tick.h(++tickCount); }
        });
    }
    public static void setUnread(int u) {
        if (u != unread) { unread = u; bumpTick(); }
    }
    /** Background poller (3.0.44 adaptive): foreground
     *  warning state every 5s (a level-1 warning
     *  cooldown is only 10s) and unread conversations
     *  every third cycle; app backgrounded drops to
     *  20s state / 60s conversations so it does not burn
     *  traffic, and returning to foreground resumes the
     *  fast cadence on the next cycle. A fresh login /
     *  account switch also triggers a full preload so
     *  chat opens instantly without an app restart.
     *  Only while logged in; failures keep last value. */
    private static void ensurePoller() {
        ensureActivityTracker();
        if (pollerStarted) return;
        pollerStarted = true;
        new Thread(new Runnable() {
            public void run() {
                int cycle = 0;
                String seenToken = "";
                while (true) {
                    long sleepMs = 5000L;
                    try {
                        if (loggedIn()) {
                            String tok = token();
                            if (!tok.equals(seenToken)) {
                                seenToken = tok;
                                preloadIfStale();
                            }
                            boolean fg =
                                    currentActivity() != null;
                            sleepMs = fg ? 5000L : 20000L;
                            requestSync("GET",
                                    "/api/chat/state", null);
                            {
                                JSONObject r = requestSync(
                                        "GET",
                                        "/api/chat/conversations",
                                        null);
                                if (tok.equals(token())) {
                                    preloadConv = r;
                                    preloadToken = tok;
                                    setUnread(r.optInt(
                                            "unreadTotal", 0));
                                    // Chat-page banner /
                                    // else system notify,
                                    // deduped baselines.
                                    noteConversationsNotify(r);
                                    pollPublicNotify();
                                }
                            }
                            cycle++;
                        } else if (unread != -1) {
                            unread = -1;
                            seenToken = "";
                            bumpTick();
                        }
                    } catch (Throwable ignored) {}
                    try { Thread.sleep(sleepMs); }
                    catch (InterruptedException e) { return; }
                }
            }
        }, "klchat-unread").start();
    }

    // ---------- HTTP ----------
    public static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); }
        catch (Throwable t) { return s; }
    }
    /** Synchronous request; throws with a user-facing
     *  Chinese message on any failure. */
    static JSONObject requestSync(String method, String path,
            JSONObject body) throws Exception {
        String tok = token();
        if (tok.length() == 0)
            throw new Exception("请先登录后再使用聊天室");
        HttpURLConnection c = (HttpURLConnection)
                new URL(baseFor(path) + path).openConnection();
        InputStream in = null;
        try {
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestMethod(method);
            c.setRequestProperty("X-App-Key", appKey());
            c.setRequestProperty("Authorization",
                    "Bearer " + tok);
            if (body != null) {
                byte[] data = body.toString().getBytes("UTF-8");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type",
                        "application/json; charset=utf-8");
                c.setFixedLengthStreamingMode(data.length);
                OutputStream os = c.getOutputStream();
                try { os.write(data); } finally { os.close(); }
            }
            int code = c.getResponseCode();
            in = code >= 200 && code < 300
                    ? c.getInputStream() : c.getErrorStream();
            String text = "";
            if (in != null) {
                ByteArrayOutputStream out =
                        new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 1048576)
                        throw new Exception("服务器响应过大");
                }
                text = new String(out.toByteArray(), "UTF-8");
            }
            JSONObject root = null;
            try {
                if (text.length() > 0)
                    root = new JSONObject(text);
            } catch (Throwable ignored) {}
            if (root != null) noteWarning(root, code == 429);
            if (code == 429) {
                long rem = cooldownRemainingMs();
                if (rem > 0) {
                    String level = cooldownLevelText();
                    throw new Exception(cooldownLabel()
                            + (level.length() > 0
                                    ? "（" + level + "）" : "")
                            + "，剩余 " + formatRemaining(rem));
                }
                // Plain rate limit, no server cooldown:
                // surface the server text as-is.
                String err = root == null ? ""
                        : root.optString("error", "");
                throw new Exception(err.length() > 0 ? err
                        : "请求太频繁，过一会儿再试");
            }
            if (code == 401)
                throw new HttpErr(code,
                        "登录已失效，请重新登录");
            if (code == 403 && root != null) {
                // 403 is also mute / not-friend etc: surface
                // the server text, plus remaining mute time
                // when the server sent an until.
                String err = root.optString("error", "");
                long rem = cooldownRemainingMs();
                if (mutedNow() && rem > 0)
                    throw new Exception((err.length() > 0
                            ? err : MUTE_MESSAGE)
                            + "，剩余 " + formatRemaining(rem));
                if (err.length() > 0)
                    throw new HttpErr(code, err);
                throw new HttpErr(code,
                        "登录已失效，请重新登录");
            }
            if (root == null)
                throw new HttpErr(code,
                        "服务器响应异常（HTTP " + code + "）");
            if (code < 200 || code >= 300
                    || !root.optBoolean("ok", true)) {
                String err = root.optString("error", "");
                if (err.length() == 0)
                    err = root.optString("message", "");
                throw new HttpErr(code, err.length() > 0
                        ? err : "请求失败（HTTP " + code + "）");
            }
            return root;
        } catch (java.net.SocketTimeoutException e) {
            throw new Exception("网络超时，请稍后重试");
        } catch (java.io.IOException e) {
            String m = e.getMessage();
            throw new Exception("网络连接失败"
                    + (m == null ? "" : "：" + m));
        } finally {
            if (in != null) try { in.close(); }
                    catch (Throwable ignored) {}
            c.disconnect();
        }
    }
    /** Async request; callback always on the main thread. */
    public static void request(final String method, final String path,
            final JSONObject body, final Cb cb) {
        new Thread(new Runnable() {
            public void run() {
                try {
                    final JSONObject r =
                            requestSync(method, path, body);
                    if (cb != null) MAIN.post(new Runnable() {
                        public void run() { cb.onOk(r); }
                    });
                } catch (final Throwable t) {
                    if (cb != null) MAIN.post(new Runnable() {
                        public void run() {
                            String m = t.getMessage();
                            cb.onErr(m == null || m.length() == 0
                                    ? "请求失败，请稍后重试" : m);
                        }
                    });
                }
            }
        }, "klchat-req").start();
    }
    public static JSONObject body(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i + 1 < kv.length; i += 2)
                o.put(String.valueOf(kv[i]), kv[i + 1]);
        } catch (Throwable ignored) {}
        return o;
    }
    /** id fields may be numbers or strings server-side;
     *  echo them back in the same JSON type. */
    public static Object idValue(JSONObject o, String key) {
        Object v = o == null ? null : o.opt(key);
        if (v instanceof Number)
            return Long.valueOf(((Number) v).longValue());
        return v == null ? "" : String.valueOf(v);
    }
    public static String idString(JSONObject o, String key) {
        Object v = o == null ? null : o.opt(key);
        return v == null ? "" : String.valueOf(v);
    }


    /** IME insets: lift the whole column (input bar +
     *  segment buttons below it) above the keyboard.
     *  adjustResize alone is not enough on this theme
     *  (edge-to-edge decor), so own the insets: status
     *  bar on top, max(IME, navigation bar) at bottom,
     *  updated on every insets dispatch including the
     *  keyboard animation frames. */
    public static void applyImeInsets(
            android.app.Activity act,
            android.view.View root,
            final android.view.View main,
            final int pad,
            final Runnable onKeyboardShown) {
        try {
            act.getWindow().setDecorFitsSystemWindows(false);
            act.getWindow().setSoftInputMode(android.view
                    .WindowManager.LayoutParams
                    .SOFT_INPUT_ADJUST_RESIZE);
        } catch (Throwable ignored) {}
        root.setOnApplyWindowInsetsListener(
                new android.view.View
                        .OnApplyWindowInsetsListener() {
            public android.view.WindowInsets
                    onApplyWindowInsets(android.view.View v,
                            android.view.WindowInsets insets) {
                int ime = insets.getInsets(android.view
                        .WindowInsets.Type.ime()).bottom;
                int nav = insets.getInsets(android.view
                        .WindowInsets.Type
                        .navigationBars()).bottom;
                int status = insets.getInsets(android.view
                        .WindowInsets.Type
                        .statusBars()).top;
                main.setPadding(pad, pad + status, pad,
                        pad + Math.max(ime, nav));
                if (ime > 0 && onKeyboardShown != null)
                    onKeyboardShown.run();
                return insets;
            }
        });
        root.requestApplyInsets();
    }

    // ---------- COUI input state (s92 TextFieldValue) ----------
    private static Object emptyTextValue() {
        try {
            Class<?> c = Class.forName("s92");
            return c.getConstructor(String.class, long.class,
                    int.class).newInstance("", Long.valueOf(0L),
                    Integer.valueOf(3));
        } catch (Throwable t) { return null; }
    }
    /** Snapshot state holding an s92 value for klchatinput. */
    public static vd1 newTextState(String initial) {
        Object v = emptyTextValue();
        vd1 st = cw.V(v);
        if (initial != null && initial.length() > 0)
            setStateText(st, initial);
        return st;
    }
    public static String stateText(vd1 st) {
        try {
            Object v = st == null ? null : st.getValue();
            if (v == null) return "";
            Object ann = v.getClass().getField("a").get(v);
            if (ann == null) return "";
            Object text = ann.getClass().getField("f")
                    .get(ann);
            return text == null ? "" : text.toString();
        } catch (Throwable t) { return ""; }
    }
    public static void setStateText(vd1 st, String text) {
        if (st == null) return;
        try {
            Class<?> c = Class.forName("s92");
            String t = text == null ? "" : text;
            long sel = ((long) t.length() << 32)
                    | (t.length() & 0xffffffffL);
            st.setValue(c.getConstructor(String.class,
                    long.class, int.class).newInstance(t,
                    Long.valueOf(sel), Integer.valueOf(0)));
        } catch (Throwable ignored) {}
    }
    /** Bottom-nav / settings entry: open the chat page. */
    public static void openChat() {
        preloadIfStale();
        entryEe0().invoke();
    }

    // ---------- hot-loaded admin entry + config ----------
    // Nothing about the management surface is baked into
    // the APK: whether the entry exists, its label, the
    // page title and every section/button/field/list on
    // the page arrive from the server (encrypted, see
    // decryptConfig) and live only in memory. Without a
    // server config the entry is absent and the page is
    // blank apart from the decoy line. Non-admin accounts
    // get no entry at all.
    public static final String DECOY =
            "你在干嘛喵，不可以坏坏喵~";
    private static volatile boolean adminFlag = false;
    private static volatile String adminLabel = "";
    private static volatile String adminValue = "";
    private static volatile JSONObject adminConfig = null;
    private static volatile long adminProbeAtMs = 0L;
    // Admin state is per-account: bind it to the token
    // that proved it, so switching admin -> normal
    // never leaves admin menus (force-recall etc.)
    // visible on the normal account.
    private static volatile String adminToken = "";
    private static volatile boolean adminProbing = false;
    /** Settings-row visibility, snapshot-driven so the row
     *  hot-loads in when the server answer lands. */
    public static boolean adminVisible() {
        tick.g();
        ensureAdminProbe(false);
        return adminFlag && adminLabel.length() > 0;
    }
    /** Cached admin flag for in-chat menus (avatar tap):
     *  no snapshot read, safe outside composition. Kicks
     *  the throttled probe so the flag lands soon after
     *  the chat page opens; server still enforces every
     *  admin action, this only controls menu display. */
    public static boolean isAdminCached() {
        ensureAdminProbe(false);
        return adminFlag
                && token().equals(adminToken);
    }
    /** Synchronous server-verified admin check for download
     *  privileges. Server decides isAdmin from the verified
     *  bound email only; nickname never participates.
     *  Fail-closed: any error means not admin. */
    public static boolean isAdminSync() {
        if (!loggedIn()) return false;
        try {
            JSONObject root = requestSync("GET",
                    "/api/chat/admin/config", null);
            if (root == null) return false;
            boolean ok = root.optBoolean("isAdmin", false);
            JSONObject me = root.optJSONObject("me");
            if (!ok && me != null)
                ok = me.optBoolean("isAdmin", false);
            if (ok) applyAdminRoot(root);
            return ok;
        } catch (Throwable t) {
            return false;
        }
    }
    public static String adminEntryLabel() {
        tick.g();
        return adminLabel;
    }
    public static String adminValueLabel() {
        tick.g();
        return adminValue;
    }
    public static JSONObject cachedAdminConfig() {
        return adminConfig;
    }
    public static ee0 adminEntryEe0() {
        return new ee0() {
            public Object invoke() {
                try {
                    Context ctx = uiCtx();
                    if (ctx == null) return tf2.a;
                    Intent i = new Intent();
                    i.setClassName(ctx,
                            "com.klmusic.app.klchatadminpage");
                    if (!(ctx instanceof android.app.Activity))
                        i.addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                } catch (Throwable ignored) {}
                return tf2.a;
            }
        };
    }
    private static void ensureAdminProbe(boolean force) {
        long now = System.currentTimeMillis();
        if (!loggedIn()) {
            if (adminFlag || adminLabel.length() > 0) {
                adminFlag = false;
                adminLabel = "";
                adminValue = "";
                adminConfig = null;
                bumpTick();
            }
            return;
        }
        if (!token().equals(adminToken)
                && (adminFlag || adminLabel.length() > 0)) {
            adminFlag = false;
            adminLabel = "";
            adminValue = "";
            adminConfig = null;
            adminProbeAtMs = 0L;
            bumpTick();
        }
        if (adminProbing) return;
        if (!force && now - adminProbeAtMs < 60000L) return;
        adminProbing = true;
        adminProbeAtMs = now;
        final String probeToken = token();
        new Thread(new Runnable() {
            public void run() {
                try {
                    JSONObject root = requestSync("GET",
                            "/api/chat/admin/config", null);
                    if (probeToken.equals(token()))
                        applyAdminRoot(root);
                } catch (HttpErr e) {
                    // 401/403/404: not an admin (or no such
                    // surface) -- entry stays absent.
                    if ((e.code == 401 || e.code == 403
                            || e.code == 404)
                            && probeToken.equals(token())) {
                        adminFlag = false;
                        adminLabel = "";
                        adminValue = "";
                        adminConfig = null;
                        bumpTick();
                    }
                } catch (Throwable ignored) {
                    // Network blip: keep last known state,
                    // retry after the throttle window.
                } finally {
                    adminProbing = false;
                }
            }
        }, "klchat-admin").start();
    }
    /** Force a fresh config fetch (admin page open). */
    public static void refreshAdminConfig(final Cb cb) {
        adminProbeAtMs = 0L;
        final String probeToken = token();
        request("GET", "/api/chat/admin/config", null,
                new Cb() {
            public void onOk(JSONObject root) {
                if (probeToken.equals(token()))
                    applyAdminRoot(root);
                if (cb != null) cb.onOk(root);
            }
            public void onErr(String msg) {
                if (cb != null) cb.onErr(msg);
            }
        });
    }
    private static void applyAdminRoot(JSONObject root) {
        try {
            JSONObject cfg = extractConfig(root);
            boolean isAdmin = root.optBoolean("isAdmin",
                    root.optBoolean("admin", false));
            JSONObject me = root.optJSONObject("me");
            if (!isAdmin && me != null)
                isAdmin = me.optBoolean("isAdmin",
                        me.optBoolean("admin", false));
            if (!isAdmin && cfg != null)
                isAdmin = cfg.optBoolean("isAdmin",
                        cfg.optBoolean("admin", false));
            // A decryptable config is itself proof the
            // server chose to serve this account.
            if (!isAdmin && cfg != null
                    && (cfg.has("sections")
                            || cfg.has("entryLabel")))
                isAdmin = true;
            adminConfig = isAdmin ? cfg : null;
            adminFlag = isAdmin;
            adminToken = token();
            String label = "";
            String value = "";
            if (isAdmin && cfg != null) {
                label = textField(cfg, "entryLabel",
                        "entryTitle", "menuLabel", "title");
                value = textField(cfg, "entryValue",
                        "valueLabel", "value");
            }
            if (isAdmin && label.length() == 0)
                label = textField(root, "entryLabel",
                        "entryTitle", "menuLabel");
            adminLabel = label;
            adminValue = value;
            bumpTick();
        } catch (Throwable ignored) {}
    }
    /** Plain config object, or decrypt the encrypted one.
     *  Tolerant field naming for the parallel backend. */
    private static JSONObject extractConfig(JSONObject root)
            throws Exception {
        JSONObject cfg = root.optJSONObject("config");
        if (cfg != null) return cfg;
        String enc = textField(root, "encrypted",
                "ciphertext", "cipher", "payload", "data");
        if (enc.length() == 0) {
            // The root itself may be the config.
            if (root.has("sections")) return root;
            return null;
        }
        if (enc.startsWith("{")) return new JSONObject(enc);
        String iv = textField(root, "iv", "nonce");
        String alg = textField(root, "alg", "algorithm");
        String plain = decryptConfig(enc, iv, alg);
        JSONObject o = new JSONObject(plain);
        JSONObject inner = o.optJSONObject("config");
        return inner != null ? inner : o;
    }
    /** AES-GCM (default) / AES-CBC, base64 ciphertext+iv.
     *  Key = SHA-256(material || session token): the
     *  server knows the token it issued, a packet capture
     *  sees only ciphertext, and the material is not a
     *  readable string in the APK. */
    private static String decryptConfig(String encB64,
            String ivB64, String alg) throws Exception {
        byte[] mat = new byte[] {
            0x31, 0x36, 0x37, 0x2f, 0x29, 0x33, 0x39, 0x77,
            0x39, 0x32, 0x3b, 0x2e, 0x77, 0x3b, 0x3e, 0x37,
            0x33, 0x34, 0x77, 0x39, 0x35, 0x34, 0x3c, 0x33,
            0x3d, 0x77, 0x2c, 0x6b, 0x60};
        for (int i = 0; i < mat.length; i++) mat[i] ^= 0x5a;
        MessageDigest md = MessageDigest.getInstance(
                "SHA-256");
        md.update(mat);
        md.update(token().getBytes("UTF-8"));
        byte[] key = md.digest();
        byte[] cipherBytes = Base64.decode(encB64,
                Base64.DEFAULT);
        byte[] iv = ivB64.length() > 0
                ? Base64.decode(ivB64, Base64.DEFAULT)
                : new byte[12];
        Cipher cipher;
        if (alg != null && alg.toUpperCase(
                java.util.Locale.ROOT).contains("CBC")) {
            cipher = Cipher.getInstance(
                    "AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new IvParameterSpec(iv));
        } else {
            cipher = Cipher.getInstance(
                    "AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,
                    new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, iv));
        }
        return new String(cipher.doFinal(cipherBytes),
                "UTF-8");
    }
    static final class HttpErr extends Exception {
        final int code;
        HttpErr(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    // ---------- avatar ----------
    /** Same user = same /avatars/{uid}.jpg URL, so the
     *  URL is the cache key. One download per user:
     *  concurrent rows for the same avatar join the
     *  in-flight load instead of each fetching, and
     *  every later row copies the cached Bitmap
     *  synchronously (no network, no decode). LRU cap
     *  evicts only the eldest entries -- never a
     *  clear-all that would reload everyone. Failed
     *  loads cool down 60s so a broken avatar cannot
     *  be re-fetched by every re-render. */
    private static final int AVATAR_CACHE_MAX = 128;
    private static final Map<String, Bitmap> AVATAR_CACHE =
            new LinkedHashMap<String, Bitmap>(64, 0.75f, true);
    private static final Map<String, List<AvatarCb>>
            AVATAR_INFLIGHT =
            new HashMap<String, List<AvatarCb>>();
    private static final Map<String, Long> AVATAR_FAIL_UNTIL =
            new HashMap<String, Long>();
    static String avatarUrl(String avatar) {
        if (avatar == null) return "";
        String a = avatar.trim();
        if (a.length() == 0) return "";
        // Anti-injection: avatar values are user-influenced
        // text. Only ever fetch from our own main server;
        // an absolute external URL is rejected outright
        // (it would also leak App-Key/Bearer headers).
        String b = base();
        // job92: 与服务端 avatar_versioned 同款白名单，只认
        // /avatars/<uid>.<ext>[?v=数字]，相对或主服绝对形式；
        // 其余一律拒绝，防带凭据请求打到同源任意路径。
        String rel = a.startsWith(b + "/") ? a.substring(b.length()) : a;
        if (!rel.matches("/avatars/[0-9]{1,18}\\.(webp|jpg|jpeg|png|gif)(\\?v=[0-9]+)?"))
            return "";
        return b + rel;
    }
    public interface AvatarCb { void on(Bitmap bmp); }
    public static void loadAvatar(final String avatar,
            final AvatarCb cb) {
        if (cb == null) return;
        final String url = avatarUrl(avatar);
        if (url.length() == 0) return;
        Bitmap hit = null;
        synchronized (AVATAR_CACHE) {
            hit = AVATAR_CACHE.get(url);
            if (hit == null) {
                Long failUntil = AVATAR_FAIL_UNTIL.get(url);
                if (failUntil != null
                        && failUntil.longValue()
                                > System.currentTimeMillis())
                    return;
                List<AvatarCb> waiters =
                        AVATAR_INFLIGHT.get(url);
                if (waiters != null) {
                    // Same user already loading: join it,
                    // do not start a second download.
                    waiters.add(cb);
                    return;
                }
                waiters = new ArrayList<AvatarCb>();
                waiters.add(cb);
                AVATAR_INFLIGHT.put(url, waiters);
            }
        }
        if (hit != null) { cb.on(hit); return; }
        Thread avatarThread = new Thread(new Runnable() {
            public void run() {
                Bitmap bmp = null;
                HttpURLConnection c = null;
                InputStream in = null;
                try {
                    c = (HttpURLConnection)
                            new URL(url).openConnection();
                    // job92: 不跟重定向，防凭据头被带去外站
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(10000);
                    c.setRequestProperty("X-App-Key", appKey());
                    String tok = token();
                    if (tok.length() > 0)
                        c.setRequestProperty("Authorization",
                                "Bearer " + tok);
                    if (c.getResponseCode() == 200) {
                        in = c.getInputStream();
                        ByteArrayOutputStream out =
                                new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        boolean tooBig = false;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                            if (out.size() > 2097152) {
                                tooBig = true;
                                break;
                            }
                        }
                        if (!tooBig) {
                            byte[] data = out.toByteArray();
                            BitmapFactory.Options bounds =
                                    new BitmapFactory.Options();
                            bounds.inJustDecodeBounds = true;
                            BitmapFactory.decodeByteArray(
                                    data, 0, data.length, bounds);
                            int sample = 1;
                            while (bounds.outWidth / (sample * 2)
                                            >= 256
                                    || bounds.outHeight
                                            / (sample * 2) >= 256)
                                sample *= 2;
                            BitmapFactory.Options opts =
                                    new BitmapFactory.Options();
                            opts.inSampleSize = sample;
                            bmp = BitmapFactory.decodeByteArray(
                                    data, 0, data.length, opts);
                        }
                    }
                } catch (Throwable ignored) {
                    bmp = null;
                } finally {
                    if (in != null) try { in.close(); }
                            catch (Throwable ignored) {}
                    if (c != null) c.disconnect();
                }
                final Bitmap done = bmp;
                final List<AvatarCb> waiters;
                synchronized (AVATAR_CACHE) {
                    waiters = AVATAR_INFLIGHT.remove(url);
                    if (done != null) {
                        AVATAR_FAIL_UNTIL.remove(url);
                        AVATAR_CACHE.put(url, done);
                        while (AVATAR_CACHE.size()
                                > AVATAR_CACHE_MAX) {
                            Iterator<String> it =
                                    AVATAR_CACHE.keySet()
                                            .iterator();
                            if (!it.hasNext()) break;
                            it.next();
                            it.remove();
                        }
                    } else {
                        long now = System.currentTimeMillis();
                        if (AVATAR_FAIL_UNTIL.size()
                                > AVATAR_CACHE_MAX) {
                            Iterator<Map.Entry<String, Long>> it =
                                    AVATAR_FAIL_UNTIL.entrySet()
                                            .iterator();
                            while (it.hasNext()) {
                                if (it.next().getValue()
                                        .longValue() <= now)
                                    it.remove();
                            }
                        }
                        AVATAR_FAIL_UNTIL.put(url,
                                Long.valueOf(now + 60000L));
                    }
                }
                if (done != null && waiters != null) {
                    MAIN.post(new Runnable() {
                        public void run() {
                            for (AvatarCb w : waiters) {
                                try { w.on(done); }
                                catch (Throwable ignored) {}
                            }
                        }
                    });
                }
            }
        }, "klchat-avatar");
        try {
            avatarThread.start();
        } catch (Throwable startFailed) {
            synchronized (AVATAR_CACHE) {
                AVATAR_INFLIGHT.remove(url);
                AVATAR_FAIL_UNTIL.put(url, Long.valueOf(
                        System.currentTimeMillis() + 60000L));
            }
        }
    }
}
