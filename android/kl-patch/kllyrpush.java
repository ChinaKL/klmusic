import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.os.Handler;
import android.os.Looper;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/** Lock-screen / desktop / Bluetooth (AVRCP) lyric push:
 *  current lyric line goes into MediaSession metadata
 *  (DISPLAY_TITLE + ALBUM + DISPLAY_DESCRIPTION, so lock
 *  screen, notification and BT devices show it) while
 *  TITLE/ARTIST keep song identity. */
public final class kllyrpush {
    private static Handler handler;
    private static Object service;
    private static Object song;
    private static List lines;
    private static String lastLine = null;
    private static boolean running = false;

    private kllyrpush() {}

    private static String str(Object o, String m) {
        try {
            Object v = o.getClass().getMethod(m).invoke(o);
            return v == null ? "" : v.toString();
        } catch (Throwable t) { return ""; }
    }
    private static Object field(Object o, String n) {
        try {
            Field f = o.getClass().getDeclaredField(n);
            f.setAccessible(true);
            return f.get(o);
        } catch (Throwable t) { return null; }
    }

    public static synchronized void attach(Context svc, Object s) {
        if (svc == null || s == null) return;
        if (s != song) { lines = null; lastLine = null; }
        service = svc; song = s;
        if (handler == null)
            handler = new Handler(Looper.getMainLooper());
        if (!running) {
            running = true;
            handler.postDelayed(new Runnable() {
                public void run() {
                    try { tick(); } catch (Throwable ignored) {}
                    handler.postDelayed(this, 500);
                }
            }, 500);
        }
        // load lyrics off-thread once per song
        if (lines == null) {
            final Object cur = s;
            new Thread(new Runnable() {
                public void run() {
                    try {
                        Class<?> c = Class.forName(
                            "com.klmusic.app.data.kllyrics");
                        Method m = c.getMethod("load", Object.class);
                        Object r = m.invoke(null, cur);
                        if (cur == song && r instanceof List)
                            lines = (List) r;
                    } catch (Throwable ignored) {}
                }
            }).start();
        }
    }

    private static void tick() {
        if (service == null || song == null || lines == null
                || lines.isEmpty()) return;
        int pos = klplayer.getCurrentPosition();
        String cur = "";
        for (Object ln : lines) {
            try {
                long t = ((Number) ln.getClass()
                        .getMethod("getTimeMs").invoke(ln)).longValue();
                if (t <= pos) {
                    Object tx = ln.getClass()
                            .getMethod("getText").invoke(ln);
                    if (tx != null && tx.toString().trim().length() > 0)
                        cur = tx.toString().trim();
                } else break;
            } catch (Throwable ignored) {}
        }
        if (cur.length() == 0 || cur.equals(lastLine)) return;
        Object sessObj = field(service, "session");
        if (!(sessObj instanceof MediaSession)) return;
        MediaSession session = (MediaSession) sessObj;
        MediaMetadata.Builder b = new MediaMetadata.Builder();
        b.putString(MediaMetadata.METADATA_KEY_TITLE,
                str(song, "getTitle"));
        b.putString(MediaMetadata.METADATA_KEY_ARTIST,
                str(song, "getArtist"));
        b.putString(MediaMetadata.METADATA_KEY_MEDIA_ID,
                str(song, "getRid"));
        // lyric line: lock screen / notification / AVRCP
        b.putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, cur);
        b.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
                str(song, "getArtist"));
        b.putString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION, cur);
        b.putString(MediaMetadata.METADATA_KEY_ALBUM, cur);
        try {
            long dur = ((Number) song.getClass()
                    .getMethod("getDurationSec").invoke(song))
                    .longValue() * 1000L;
            if (dur > 0)
                b.putLong(MediaMetadata.METADATA_KEY_DURATION, dur);
        } catch (Throwable ignored) {}
        Object cover = field(service, "cover");
        if (cover instanceof Bitmap) {
            b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,
                    (Bitmap) cover);
            b.putBitmap(MediaMetadata.METADATA_KEY_ART, (Bitmap) cover);
            b.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON,
                    (Bitmap) cover);
        }
        session.setMetadata(b.build());
        lastLine = cur;
    }
}
