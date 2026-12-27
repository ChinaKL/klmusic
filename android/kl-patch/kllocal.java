package com.klmusic.app.data;
import android.content.Context;
import android.media.MediaMetadataRetriever;
import java.io.File;
import java.lang.reflect.*;
import java.util.List;
/** 3.0.58 local downloaded playback: hit returns PlaybackSource
 *  for the local file, bypassing online resolve + klauth gate. */
public class kllocal {
    static Object call(Object o, String m) throws Exception {
        return o.getClass().getMethod(m).invoke(o);
    }
    public static Object localSource(Object song) {
        try {
            if (song == null) return null;
            String rid = (String) call(song, "getRid");
            String title = (String) call(song, "getTitle");
            String artist = (String) call(song, "getArtist");
            int dur = (Integer) call(song, "getDurationSec");
            Class<?> as = Class.forName("com.klmusic.app.data.AuthStore");
            Field f = as.getDeclaredField("appContext");
            f.setAccessible(true);
            Context ctx = (Context) f.get(null);
            if (ctx == null) return null;
            Class<?> lr = Class.forName("com.klmusic.app.data.LibraryRepo");
            Object comp = lr.getField("Companion").get(null);
            Object repo = comp.getClass().getMethod("get", Context.class)
                    .invoke(comp, ctx.getApplicationContext());
            Object state = call(repo, "getDownloads");
            List<?> list = (List<?>) call(state, "getValue");
            if (list == null) return null;
            // 3.0.99 plan A: pass 0 = rid-exact or cover-consistent
            // title+artist; pass 1 = cover-mismatched title+artist
            // (cover mismatch only demotes, never vetoes). Both
            // passes still require tight duration below, so a
            // 204s old recording cannot override a 227s entry.
            for (int pass = 0; pass < 2; pass++)
            for (Object r : list) {
                try {
                    if (!(Boolean) call(r, "isDone")) continue;
                    String rrid = (String) call(r, "getRid");
                    boolean ridExact = rid != null && rid.length() > 0
                            && rid.equals(rrid);
                    boolean match = ridExact;
                    boolean coverOk = true;
                    if (!match && dur > 0) {
                        // Title+artist alone cannot tell old/new
                        // recordings apart; only as a candidate,
                        // the tight duration check below decides.
                        String rt = (String) call(r, "getTitle");
                        String ra = (String) call(r, "getArtist");
                        String sc = "", rc = "";
                        try { sc = (String) call(song, "getCoverUrl"); } catch (Throwable ignored) {}
                        try { rc = (String) call(r, "getCoverUrl"); } catch (Throwable ignored) {}
                        coverOk = sc == null || sc.length() == 0
                                || rc == null || rc.length() == 0 || sc.equals(rc);
                        match = title != null && title.equals(rt)
                                && artist != null && artist.equals(ra);
                    }
                    if (!match) continue;
                    if ((pass == 0) != coverOk) continue;
                    String path = (String) call(r, "getFilePath");
                    if (path == null || path.length() == 0) continue;
                    File file = new File(path);
                    if (!file.isFile() || file.length() <= 100000) continue;
                    if (dur > 30) {
                        MediaMetadataRetriever mmr =
                                new MediaMetadataRetriever();
                        boolean durOk = false;
                        try {
                            mmr.setDataSource(path);
                            String d = mmr.extractMetadata(
                                MediaMetadataRetriever.METADATA_KEY_DURATION);
                            long ms = d == null ? 0 : Long.parseLong(d);
                            // Non-rid title+artist match must match
                            // duration tightly; 204s vs 227s is a
                            // different recording, not a preview
                            // difference. Rejecting local falls
                            // back to online exact-rid resolve.
                            // Rid-exact downloads are that exact
                            // recording by identity, so metadata
                            // duration drift (>2s is common) must
                            // not reject them -- 3.0.99 did, and
                            // when online resolve then failed the
                            // downloaded song could not play at
                            // all. Rid-exact still rejects a
                            // preview-length file (<60% of dur).
                            durOk = ms > 0 && (ridExact
                                    ? ms >= dur * 600L
                                    : Math.abs(ms - dur * 1000L) <= 2000L);
                        } catch (Throwable t) {
                        } finally {
                            try { mmr.release(); } catch (Throwable t) {}
                        }
                        if (!durOk) continue;
                    }
                    String ext = "";
                    int dot = path.lastIndexOf('.');
                    if (dot >= 0) ext = path.substring(dot + 1);
                    Class<?> ps = Class.forName(
                            "com.klmusic.app.data.PlaybackSource");
                    Object src = ps.getConstructor(String.class,
                            String.class, long.class, String.class,
                            boolean.class, String.class)
                            .newInstance(path, "本地下载", file.length(),
                                    "", false, ext);
                    try {
                        Class<?> log = Class.forName(
                                "com.klmusic.app.data.klplaylog");
                        log.getMethod("log", String.class)
                           .invoke(null, "local-hit rid=" + rid);
                    } catch (Throwable t) {}
                    return src;
                } catch (Throwable t) {}
            }
        } catch (Throwable t) {}
        return null;
    }
}
