import android.content.Context;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import org.json.JSONObject;
/** 3.0.58 update check: stable channel checks stable only;
 *  beta channel checks max(stable,beta) so a stable release
 *  overtaking beta is not missed. Returns UpdateInfo or null. */
public class klupdcheck {
    static JSONObject fetch(String channel) {
        HttpURLConnection c = null;
        try {
            URL u = new URL("https://klmusic.go.altare.global"
                    + "/api/update/latest?channel=" + channel);
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            try {
                // 3.0.60: klnet lives in com.klmusic.app; bare "klnet"
                // threw ClassNotFound, swallowed below, so 3.0.58/59
                // update checks sent no X-App-Key and got 403 under
                // the VPN guard / app-key gate, silently missing
                // update broadcasts.
                Field f = Class.forName("com.klmusic.app.klnet")
                        .getField("KEY");
                Object k = f.get(null);
                if (k != null) c.setRequestProperty("X-App-Key",
                        String.valueOf(k));
            } catch (Throwable t) {}
            if (c.getResponseCode() != 200) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            JSONObject o = new JSONObject(sb.toString());
            if (!o.optBoolean("ok")) return null;
            return o.optJSONObject("latest");
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
    public static Object check(int currentCode) {
        try {
            String channel = klchan.channel(null);
            JSONObject best = fetch(channel);
            String bestChannel = channel;
            if ("beta".equals(channel)) {
                JSONObject stable = fetch("stable");
                if (stable != null && (best == null
                        || stable.optInt("versionCode")
                           > best.optInt("versionCode"))) {
                    best = stable;
                    bestChannel = "stable";
                }
            }
            if (best == null) return null;
            int code = best.optInt("versionCode");
            if (code <= currentCode) return null;
            // job92 fail-closed: versionName 进落盘文件名、size/md5/
            // sha256 是完整性锚点，任一不合格式整条更新不用。
            String versionName = best.optString("versionName");
            long size = best.optLong("size");
            String sha256 = best.optString("sha256");
            if (!versionName.matches("\\d+(\\.\\d+){1,3}([.-][A-Za-z0-9]+)?")
                    || size <= 0
                    || !sha256.matches("[0-9a-fA-F]{64}"))
                return null;
            String url = best.optString("url");
            try {
                Class<?> ak = Class.forName(
                        "com.klmusic.app.data.AuthKt");
                Object resolved = ak.getMethod("resolveMediaUrl",
                        String.class).invoke(null, url);
                url = resolved == null ? "" : String.valueOf(resolved);
            } catch (Throwable t) {}
            if (url == null || !url.startsWith("https://")) return null;
            try {
                Context ctx = klchan.ctx();
                if (ctx != null) ctx.getSharedPreferences("klupdcheck", 0)
                        .edit().putString("lastChannel", bestChannel)
                        .putInt("lastCode", code).commit();
            } catch (Throwable t) {}
            Class<?> ui = Class.forName("com.klmusic.app.data.UpdateInfo");
            return ui.getConstructor(String.class, int.class, long.class,
                    String.class, String.class, String.class)
                    // UpdateInfo 无 sha256 字段，哈希位改放 sha256；
                    // kldownload/klupd 按长度识别算法(64=SHA-256)。
                    .newInstance(versionName, code, size, sha256,
                            best.optString("notes"), url);
        } catch (Throwable t) {
            return null;
        }
    }
    public static String lastChannel() {
        try {
            Context ctx = klchan.ctx();
            if (ctx == null) return klchan.channel(null);
            return ctx.getSharedPreferences("klupdcheck", 0)
                    .getString("lastChannel", klchan.channel(null));
        } catch (Throwable t) { return "stable"; }
    }
}
