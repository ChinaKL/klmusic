import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;
import androidx.core.content.FileProvider;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;

public class klnet {
    public static final String BASE = "https://klmusic.go.altare.global";
    public static final String KEY = "KLmusicProXMaxkey";

    // Soft-fix A (leaks): every stream/connection below is closed in
    // a finally block (error paths -- HTTP != 200, oversize, read
    // failure, SHA mismatch -- previously leaked them), downloads
    // are single-flight per kind (double-tap spawned parallel
    // writers to the same emerg.apk / duplicate MediaStore items),
    // and only the application context is retained by the worker
    // thread, never the calling Activity.
    private static final java.util.concurrent.atomic.AtomicBoolean
            INSTALL_BUSY = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final java.util.concurrent.atomic.AtomicBoolean
            ROLLBACK_BUSY = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static void closeQuietly(java.io.Closeable c) {
        if (c != null) try { c.close(); } catch (Throwable ignored) {}
    }

    /** 3.0.83: retry on network switch (WiFi<->mobile) with
     *  backoff instead of failing the request outright. */
    public static String fetch(String path) throws Exception {
        Exception last = null;
        long[] backoff = {1000, 2000, 4000, 8000};
        for (int attempt = 0; attempt <= backoff.length; attempt++) {
            try { return fetchOnce(path); }
            catch (Exception e) {
                last = e;
                String m = String.valueOf(e.getMessage());
                if (m.startsWith("HTTP 4")) throw e; // definitive
                if (attempt >= backoff.length) break;
                Thread.sleep(backoff[attempt]);
            }
        }
        throw last;
    }

    private static String fetchOnce(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        InputStream in = null;
        try {
            c.setConnectTimeout(8000); c.setReadTimeout(15000);
            c.setRequestProperty("X-App-Key", KEY);
            if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
            in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 1048576) throw new java.io.IOException("response too large");
            }
            return new String(out.toByteArray(), "UTF-8");
        } finally {
            closeQuietly(in);
            c.disconnect();
        }
    }

    public interface Prog { void on(String s); }

    public static void downloadInstall(Context ctx0, String url, final String sha, final Prog prog) {
        if (!INSTALL_BUSY.compareAndSet(false, true)) {
            if (prog != null) prog.on("正在下载…");
            return;
        }
        final Context ctx = ctx0.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            HttpURLConnection c = null;
            InputStream in = null;
            FileOutputStream fos = null;
            try {
                if (prog != null) prog.on("正在下载…");
                if (sha != null && sha.length() != 0 && sha.length() != 64) throw new java.io.IOException("bad sha256");
                String full = url.startsWith("http") ? url : BASE + url;
                if (!full.startsWith(BASE + "/")) throw new java.io.IOException("untrusted download host");
                c = (HttpURLConnection) new URL(full).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(30000);
                c.setRequestProperty("X-App-Key", KEY);
                if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
                long total = c.getContentLength();
                if (total > 104857600L) throw new java.io.IOException("apk too large");
                File f = new File(ctx.getFilesDir(), "emerg.apk");
                in = c.getInputStream();
                fos = new FileOutputStream(f);
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[16384]; int n; long done = 0;
                int lastPct = -1; // soft-fix B: report on % change only,
                // not every 16KB chunk (main-thread post flood)
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n); md.update(buf, 0, n); done += n;
                    if (done > 104857600L) throw new java.io.IOException("apk too large");
                    if (prog != null && total > 0) {
                        int pct = (int) (done * 100 / total);
                        if (pct != lastPct) {
                            lastPct = pct;
                            prog.on("正在下载… " + pct + "%");
                        }
                    }
                }
                fos.flush(); fos.getFD().sync();
                closeQuietly(fos); fos = null;
                closeQuietly(in); in = null;
                c.disconnect(); c = null;
                if (sha != null && sha.length() == 64) {
                    StringBuilder sb = new StringBuilder();
                    for (byte b : md.digest()) sb.append(String.format("%02x", b & 0xff));
                    if (!sb.toString().equalsIgnoreCase(sha)) {
                        f.delete();
                        if (prog != null) prog.on("下载校验失败，请重试");
                        return;
                    }
                }
                if (prog != null) prog.on("下载完成，正在打开安装…");
                Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", f);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            } catch (Throwable t) {
                if (prog != null) prog.on("失败：" + t + "\n也可浏览器打开 " + BASE + "/update 手动下载");
            } finally {
                closeQuietly(fos);
                closeQuietly(in);
                if (c != null) c.disconnect();
                INSTALL_BUSY.set(false);
            }
        }}).start();
    }

    // Rollback (downgrade) download: save into public Download via
    // MediaStore so the package survives uninstalling the new build.
    // Internal filesDir would be wiped by uninstall, which is exactly
    // the step the user must do before installing the old package.
    public static void downloadToDownloads(Context ctx0, String url,
            final String sha, final String fileName, final Prog prog) {
        if (!ROLLBACK_BUSY.compareAndSet(false, true)) {
            if (prog != null) prog.on("正在下载回退包…");
            return;
        }
        final Context ctx = ctx0.getApplicationContext();
        new Thread(new Runnable() { public void run() {
            Uri item = null;
            HttpURLConnection c = null;
            InputStream in = null;
            OutputStream fos = null;
            ContentResolver resolver = ctx.getContentResolver();
            try {
                if (prog != null) prog.on("正在下载回退包…");
                if (sha == null || sha.length() != 64) throw new java.io.IOException("missing sha256");
                String full = url.startsWith("http") ? url : BASE + url;
                if (!full.startsWith(BASE + "/")) throw new java.io.IOException("untrusted download host");
                c = (HttpURLConnection) new URL(full).openConnection();
                c.setConnectTimeout(10000); c.setReadTimeout(30000);
                c.setRequestProperty("X-App-Key", KEY);
                if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
                long total = c.getContentLength();
                if (total > 104857600L) throw new java.io.IOException("apk too large");
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                values.put(MediaStore.MediaColumns.MIME_TYPE,
                    "application/vnd.android.package-archive");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download");
                values.put(MediaStore.Downloads.IS_PENDING, Integer.valueOf(1));
                item = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (item == null) throw new java.io.IOException("cannot create Download file");
                in = c.getInputStream();
                fos = resolver.openOutputStream(item);
                if (fos == null) throw new java.io.IOException("cannot open Download file");
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[16384]; int n; long done = 0;
                int lastPct = -1; // soft-fix B: % change only, see above
                while ((n = in.read(buf)) > 0) {
                    fos.write(buf, 0, n); md.update(buf, 0, n); done += n;
                    if (done > 104857600L) throw new java.io.IOException("apk too large");
                    if (prog != null && total > 0) {
                        int pct = (int) (done * 100 / total);
                        if (pct != lastPct) {
                            lastPct = pct;
                            prog.on("正在下载回退包… " + pct + "%");
                        }
                    }
                }
                fos.flush();
                closeQuietly(fos); fos = null;
                closeQuietly(in); in = null;
                c.disconnect(); c = null;
                StringBuilder sb = new StringBuilder();
                for (byte b : md.digest()) sb.append(String.format("%02x", b & 0xff));
                if (!sb.toString().equalsIgnoreCase(sha)) {
                    if (prog != null) prog.on("失败：回退包下载校验失败，请重试");
                    return; // finally removes the pending item
                }
                ContentValues doneValues = new ContentValues();
                doneValues.put(MediaStore.Downloads.IS_PENDING, Integer.valueOf(0));
                resolver.update(item, doneValues, null, null);
                item = null; // published: finally must not delete it
                if (prog != null) prog.on("回退包已下载到 Download 文件夹："
                    + fileName + "（重名时系统会自动加序号）\n"
                    + "请先删除（卸载）当前新版，再到文件管理的 Download 文件夹"
                    + "安装这个旧版回退包。卸载会清除本地数据。");
            } catch (Throwable t) {
                if (prog != null) prog.on("失败：" + t
                    + "\n也可浏览器打开 chinakl.qzz.io 手动下载旧版");
            } finally {
                closeQuietly(fos);
                closeQuietly(in);
                if (c != null) c.disconnect();
                if (item != null) {
                    // Still pending (failed/aborted): remove the
                    // partial MediaStore entry instead of leaving a
                    // ghost pending download in Download.
                    try { resolver.delete(item, null, null); } catch (Throwable ignored) {}
                }
                ROLLBACK_BUSY.set(false);
            }
        }}).start();
    }
}
