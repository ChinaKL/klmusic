import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.Rating;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** OPPO 流体云/媒体控件收藏按钮: PlaybackState CustomAction + SET_RATING + 通知动作. */
public class klfav {
    public static final String ACTION_FAV = "com.klmusic.app.action.FAVORITE";
    private static WeakReference<MediaSession> sessionRef;
    private static WeakReference<Context> ctxRef;
    private static WeakReference<Context> serviceRef;
    private static int lastState; private static long lastPos;
    private static float lastSpeed; private static long lastPosAtMs;
    public static final String EXTRA_RID = "klfav_rid";

    static Object currentState() {
        try {
            Class<?> ki1 = Class.forName("ki1");
            Object d = ki1.getField("d").get(null);
            try {
                Object state = d.getClass().getMethod("getValue").invoke(d);
                if (state != null
                        && state.getClass().getName().equals("ni1"))
                    return state;
            } catch (Throwable t) {}
            for (Field f : d.getClass().getFields()) {
                try { Object v = f.get(d); if (v == null) continue;
                    Object s = v.getClass().getMethod("getValue").invoke(v);
                    if (s != null && s.getClass().getName().equals("ni1"))
                        return s;
                } catch (Throwable t) {}
            }
        } catch (Throwable t) {}
        return null;
    }
    static String currentRid() {
        try {
            Object song = currentSong();
            if (song == null) return "";
            Object rid = song.getClass().getMethod("getRid").invoke(song);
            return rid == null ? "" : rid.toString();
        } catch (Throwable t) { return ""; }
    }
    /** 3.0.3 item 35: onPlay/onPause were both ki1.k() toggle;
     *  a duplicate onPlay (system re-send) paused playback.
     *  Idempotent: only toggle when state actually differs. */
    public static void play() { setPlaying(true); }
    public static void pause() { setPlaying(false); }
    private static void setPlaying(boolean want) {
        try {
            Object st = currentState();
            if (st == null) return;
            boolean playing = st.getClass().getField("d").getBoolean(st);
            if (playing == want) return;
            Class.forName("ki1").getMethod("k").invoke(null);
        } catch (Throwable ignored) {}
    }
    static Object currentSong() {
        try {
            Class<?> ki1 = Class.forName("ki1");
            Object d = ki1.getField("d").get(null);
            Object state = null;
            // nl1.e -> w12.getValue() or direct getValue
            try { Method gv = d.getClass().getMethod("getValue"); state = gv.invoke(d); } catch (Throwable t) {}
            if (state == null) {
                for (Field f : d.getClass().getFields()) {
                    try { Object v = f.get(d); if (v == null) continue;
                        Method gv = v.getClass().getMethod("getValue"); Object s = gv.invoke(v);
                        if (s != null && s.getClass().getName().equals("ni1")) { state = s; break; }
                    } catch (Throwable t) {}
                }
            }
            if (state == null) return null;
            return state.getClass().getField("c").get(state);
        } catch (Throwable t) { return null; }
    }
    static Object repo(Context ctx) {
        try {
            Class<?> lr = Class.forName("com.klmusic.app.data.LibraryRepo");
            Object comp = lr.getField("Companion").get(null);
            return comp.getClass().getMethod("get", Context.class).invoke(comp, ctx.getApplicationContext());
        } catch (Throwable t) { return null; }
    }
    public static boolean isFav(Context ctx) {
        try {
            Object song = currentSong(); if (song == null) return false;
            String rid = (String) song.getClass().getMethod("getRid").invoke(song);
            Object r = repo(ctx); if (r == null) return false;
            return (Boolean) r.getClass().getMethod("isFavorite", String.class).invoke(r, rid);
        } catch (Throwable t) { return false; }
    }
    static int iconId(Context ctx, boolean fav) {
        int id = ctx.getResources().getIdentifier(fav ? "ic_fav_on" : "ic_fav_off", "drawable", ctx.getPackageName());
        return id != 0 ? id : android.R.drawable.btn_star_big_off;
    }
    /** Called from PlaybackService.updateSession instead of plain builder. */
    public static PlaybackState state(Context ctx, MediaSession session, int state, long pos, float speed) {
        sessionRef = new WeakReference<MediaSession>(session);
        ctxRef = new WeakReference<Context>(ctx.getApplicationContext());
        serviceRef = new WeakReference<Context>(ctx);
        lastState = state; lastPos = pos; lastSpeed = speed;
        lastPosAtMs = System.currentTimeMillis();
        boolean fav = isFav(ctx);
        PlaybackState.Builder b = new PlaybackState.Builder()
            .setActions(823L | PlaybackState.ACTION_SET_RATING)
            .setState(state, pos, speed);
        try {
            // Action carries the rid it was rendered for; a
            // stale action after a track change must not
            // favorite the new song (item 35).
            Bundle extras = new Bundle();
            extras.putString(EXTRA_RID, currentRid());
            b.addCustomAction(new PlaybackState.CustomAction.Builder(
                ACTION_FAV, fav ? "取消收藏" : "收藏", iconId(ctx, fav))
                .setExtras(extras).build());
        } catch (Throwable t) {}
        return b.build();
    }
    public static void toggle(Context ctx) {
        try {
            Object song = currentSong();
            if (song == null) return;
            Object r = repo(ctx); if (r == null) return;
            Class<?> songCls = Class.forName("com.klmusic.app.data.Song");
            boolean now = (Boolean) r.getClass().getMethod("toggleFavorite", songCls).invoke(r, song);
            Toast.makeText(ctx, now ? "已加入我喜欢的音乐" : "已取消收藏", Toast.LENGTH_SHORT).show();
            refresh();
        } catch (Throwable t) {}
    }
    static void refresh() {
        try {
            MediaSession s = sessionRef != null ? sessionRef.get() : null;
            Context c = ctxRef != null ? ctxRef.get() : null;
            if (s != null && c != null) {
                // Advance the position while playing instead of
                // republishing the stale lastPos (position jump
                // backwards on every fav toggle).
                long pos = lastPos;
                if (lastState == PlaybackState.STATE_PLAYING
                        && lastSpeed > 0f) {
                    pos += (long) ((System.currentTimeMillis()
                            - lastPosAtMs) * lastSpeed);
                }
                s.setPlaybackState(state(c, s, lastState, pos, lastSpeed));
            }
            // Notification icon must refresh too, not just the
            // session (stale heart in the shade).
            Context svc = serviceRef != null ? serviceRef.get() : null;
            Object st = currentState();
            if (svc != null && st != null) {
                Method bn = svc.getClass().getDeclaredMethod(
                        "buildNotification", st.getClass());
                bn.setAccessible(true);
                Object notif = bn.invoke(svc, st);
                if (notif instanceof Notification) {
                    svc.getClass().getMethod("startForeground",
                            int.class, Notification.class)
                       .invoke(svc, Integer.valueOf(1001), notif);
                }
            }
        } catch (Throwable t) {}
    }
    public static void onCustomAction(Context ctx, String action, Bundle extras) {
        if (!ACTION_FAV.equals(action)) return;
        String rid = extras == null ? null : extras.getString(EXTRA_RID);
        if (rid != null && rid.length() > 0
                && !rid.equals(currentRid())) return; // stale action
        toggle(ctx);
    }
    public static void onSetRating(Context ctx, Rating rating) {
        // heart rating from system/流体云: toggle only if differs
        try {
            // Unrated/null is "no opinion", not "unfavorite";
            // errors never toggle (item 35).
            if (rating == null || !rating.isRated()) return;
            boolean want = rating.hasHeart();
            if (want != isFav(ctx)) toggle(ctx);
        } catch (Throwable ignored) {}
    }
    /** Notification expanded action (compact stays prev/play/next). */
    public static void addNotifAction(Notification.Builder style) {
        try {
            Context ctx = ctxRef != null ? ctxRef.get() : null;
            if (ctx == null) return;
            boolean fav = isFav(ctx);
            Intent i = new Intent(ctx, Class.forName("com.klmusic.app.player.PlaybackService")).setAction(ACTION_FAV);
            i.putExtra(EXTRA_RID, currentRid());
            PendingIntent pi = PendingIntent.getService(ctx, 14, i, 201326592);
            style.addAction(new Notification.Action.Builder(
                Icon.createWithResource(ctx, iconId(ctx, fav)), fav ? "取消收藏" : "收藏", pi).build());
        } catch (Throwable t) {}
    }
    /** @return true if handled (favorite intent). */
    public static boolean handleIntent(Context ctx, Intent intent) {
        if (intent == null || !ACTION_FAV.equals(intent.getAction()))
            return false;
        String rid = intent.getStringExtra(EXTRA_RID);
        if (currentSong() == null) {
            // Stale fav intent reviving a dead service: do not
            // toggle, do not stay foreground -- stop again.
            try {
                ctx.getClass().getMethod("stopSelf").invoke(ctx);
            } catch (Throwable ignored) {}
            return true;
        }
        if (rid != null && rid.length() > 0
                && !rid.equals(currentRid())) return true;
        toggle(ctx);
        return true;
    }
}
