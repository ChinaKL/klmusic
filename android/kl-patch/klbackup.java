import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.widget.Toast;
import java.lang.reflect.*;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;
/** 3.0.58 choose which playlists to back up (max 3 normal +
 *  favorites). Selection persisted per account; auto sync
 *  honours it; unselected synced playlists are removed from
 *  cloud by existing stale cleanup, local copies kept. */
public class klbackup {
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

    static Object call(Object o, String m) throws Exception {
        return o.getClass().getMethod(m).invoke(o);
    }
    static String accountKey(Context ctx) {
        try {
            Class<?> as = Class.forName("com.klmusic.app.data.AuthStore");
            Object inst = as.getField("INSTANCE").get(null);
            Object store = as.getMethod("get", Context.class)
                    .invoke(inst, ctx);
            Object user = call(store, "getCurrentUser");
            String name = user == null ? null
                    : (String) call(user, "getUsername");
            Class<?> lr = Class.forName("com.klmusic.app.data.LibraryRepo");
            Object comp = lr.getField("Companion").get(null);
            return (String) comp.getClass()
                    .getMethod("accountKeyOf", String.class)
                    .invoke(comp, name);
        } catch (Throwable t) { return "guest"; }
    }
    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("klmusic_playlist_sync", 0);
    }
    /** null = never chosen (legacy full sync). */
    static Set<String> selected(Context ctx) {
        try {
            String s = prefs(ctx).getString(
                    "selected_ids_" + accountKey(ctx), null);
            if (s == null) return null;
            JSONArray a = new JSONArray(s);
            Set<String> out = new HashSet<String>();
            for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
            return out;
        } catch (Throwable t) { return null; }
    }
    public static List filter(Context ctx, List list) {
        try {
            Set<String> sel = selected(ctx);
            if (sel == null || list == null) return list;
            List out = new ArrayList();
            for (Object p : list) {
                String id = (String) call(p, "getId");
                if (sel.contains(id)) out.add(p);
            }
            return out;
        } catch (Throwable t) { return list; }
    }
    public static ArrayList maybeFav(List list, Object fav) {
        try {
            Context ctx = klchan.ctx();
            if (ctx != null) {
                Set<String> sel = selected(ctx);
                if (sel != null && !sel.contains("__favorites__"))
                    return new ArrayList(list);
            }
        } catch (Throwable t) {}
        ArrayList out = new ArrayList(list);
        out.add(fav);
        return out;
    }
    public static void open(final Context ctx, final Object repo) {
        try {
            Object state = call(repo, "getPlaylists");
            final List playlists = (List) call(state, "getValue");
            Object fstate = call(repo, "getFavorites");
            List favs = (List) call(fstate, "getValue");
            final int favCount = favs == null ? 0 : favs.size();
            Set<String> sel = selected(ctx);
            JSONObject mapping = new JSONObject();
            try {
                String ms = prefs(ctx).getString(
                        "server_ids_" + accountKey(ctx), "{}");
                mapping = new JSONObject(ms == null ? "{}" : ms);
            } catch (Throwable t) {}
            final int n = (playlists == null ? 0 : playlists.size()) + 1;
            final CharSequence[] items = new CharSequence[n];
            final boolean[] checked = new boolean[n];
            items[0] = "我喜欢的音乐（" + favCount + " 首 · 不占名额）";
            checked[0] = sel == null || sel.contains("__favorites__");
            int preChecked = 0;
            for (int i = 1; i < n; i++) {
                Object p = playlists.get(i - 1);
                String id = (String) call(p, "getId");
                String name = (String) call(p, "getName");
                List songs = (List) call(p, "getSongs");
                boolean synced = mapping.has(id);
                items[i] = name + "（" + (songs == null ? 0 : songs.size())
                        + " 首" + (synced ? " · 已同步" : "") + "）";
                if (sel != null) checked[i] = sel.contains(id);
                else if (synced) checked[i] = true;
                else if (preChecked < 3 && mapping.length() == 0) {
                    checked[i] = true; preChecked++;
                }
                if (checked[i] && sel == null && synced) preChecked++;
            }
            couiDialogIn(new AlertDialog.Builder(ctx)
                .setTitle("选择备份的歌单（最多 3 个）")
                .setMultiChoiceItems(items, checked,
                    new DialogInterface.OnMultiChoiceClickListener() {
                        public void onClick(DialogInterface d, int which,
                                            boolean isChecked) {
                            checked[which] = isChecked;
                            if (isChecked && which > 0) {
                                int c = 0;
                                for (int i = 1; i < n; i++)
                                    if (checked[i]) c++;
                                if (c > 3) {
                                    checked[which] = false;
                                    ((AlertDialog) d).getListView()
                                        .setItemChecked(which, false);
                                    Toast.makeText(ctx,
                                        "最多备份 3 个歌单，先取消一个",
                                        Toast.LENGTH_SHORT).show();
                                }
                            }
                        }
                    })
                .setNegativeButton("取消", null)
                .setPositiveButton("备份所选",
                    new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            try {
                                JSONArray a = new JSONArray();
                                if (checked[0]) a.put("__favorites__");
                                for (int i = 1; i < n; i++) {
                                    if (!checked[i]) continue;
                                    Object p = playlists.get(i - 1);
                                    a.put((String) call(p, "getId"));
                                }
                                prefs(ctx).edit().putString(
                                    "selected_ids_" + accountKey(ctx),
                                    a.toString()).commit();
                                Class<?> ps = Class.forName(
                                    "com.klmusic.app.data.PlaylistSyncer");
                                Object inst = ps.getField("INSTANCE")
                                        .get(null);
                                ps.getMethod("push", Context.class,
                                        List.class)
                                  .invoke(inst, ctx, playlists);
                                Toast.makeText(ctx,
                                    "正在备份所选歌单，未勾选的将从云端删除（本地保留）",
                                    Toast.LENGTH_LONG).show();
                            } catch (Throwable t) {
                                Toast.makeText(ctx, "备份失败，请重试",
                                        Toast.LENGTH_SHORT).show();
                            }
                        }
                    })
                .show());
        } catch (Throwable t) {
            Toast.makeText(ctx, "打开备份选择失败", Toast.LENGTH_SHORT)
                    .show();
        }
    }
}
