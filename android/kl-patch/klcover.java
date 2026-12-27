import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/** 3.0.23 cover disk cache + direct-first fetch.
 *  Root cause of ~10s placeholder after update: CoverLoader
 *  had memory-only cache (cold start refetched every cover),
 *  all covers proxied through the small Altare server first
 *  (serial fallback to direct), 3s UI timeout x3 retries
 *  while blocking fetch could not be cancelled, no in-flight
 *  dedupe, and the auth gate passively failed covers when
 *  the 30min token had expired.
 *  Fix: filesDir/klcover disk cache (survives update, hit
 *  before auth gate), direct CDN first, proxy fallback,
 *  in-flight merge per URL, max 8 concurrent fetches,
 *  silent token refresh wait before network. */
public final class klcover {
    private klcover() {}
    private static final ConcurrentHashMap<String, Object>
            INFLIGHT = new ConcurrentHashMap<String, Object>();
    private static final Semaphore SEM = new Semaphore(8);
    private static final long MAX_DISK = 96L * 1024 * 1024;

    private static Context appCtx() {
        try {
            Class<?> c = Class.forName(
                    "com.klmusic.app.data.AuthStore");
            Field f = c.getDeclaredField("appContext");
            f.setAccessible(true);
            return (Context) f.get(null);
        } catch (Throwable t) { return null; }
    }
    private static File dir() {
        Context c = appCtx();
        if (c == null) return null;
        File d = new File(c.getFilesDir(), "klcover");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    private static String key(String url) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(url.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (byte x : h) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Throwable t) {
            return Integer.toHexString(url.hashCode());
        }
    }
    private static byte[] readFile(File f) {
        try {
            if (f == null || !f.exists() || f.length() == 0
                    || f.length() > 3145728L) return null;
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            f.setLastModified(System.currentTimeMillis());
            return out.toByteArray();
        } catch (Throwable t) { return null; }
    }
    private static void writeFile(File f, byte[] data) {
        try {
            File tmp = new File(f.getParentFile(),
                    f.getName() + ".tmp"
                            + Thread.currentThread().getId());
            FileOutputStream o = new FileOutputStream(tmp);
            o.write(data);
            o.flush(); o.close();
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
            trim(f.getParentFile());
        } catch (Throwable ignored) {}
    }
    private static void trim(File d) {
        try {
            File[] fs = d.listFiles();
            if (fs == null) return;
            long total = 0;
            for (File f : fs) total += f.length();
            if (total <= MAX_DISK) return;
            Arrays.sort(fs, new Comparator<File>() {
                public int compare(File a, File b) {
                    return Long.compare(a.lastModified(),
                            b.lastModified());
                }
            });
            for (File f : fs) {
                if (total <= MAX_DISK) break;
                long len = f.length();
                if (f.delete()) total -= len;
            }
        } catch (Throwable ignored) {}
    }
    private static byte[] fetch(String url) {
        HttpURLConnection c = null;
        try {
            // silent token refresh wait (single-flight inside
            // klauth); disk hits never reach here.
            try { if (!klauth.ensureCover()) return null; }
            catch (Throwable ig) { return null; }
            String cur = url;
            for (int hop = 0; hop < 5; hop++) {
                c = (HttpURLConnection) new URL(cur)
                        .openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(8000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Linux; Android 14) "
                                + "AppleWebKit/537.36");
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect(); c = null;
                    if (loc == null) return null;
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) return null;
                InputStream in = c.getInputStream();
                ByteArrayOutputStream out =
                        new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 3145728) return null;
                }
                in.close();
                return out.size() == 0 ? null : out.toByteArray();
            }
            return null;
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) try { c.disconnect(); }
                    catch (Throwable ignored) {}
        }
    }
    private static String proxyUrl(String url) {
        try {
            Class<?> c = Class.forName(
                    "com.klmusic.app.data.CdnProxy");
            Object inst = c.getField("INSTANCE").get(null);
            Object v = c.getMethod("img", String.class)
                    .invoke(inst, url);
            return v == null ? null : v.toString();
        } catch (Throwable t) { return null; }
    }
    private static Bitmap decode(byte[] data, int targetPx) {
        if (data == null) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (o.outWidth <= 0) return null;
            int sample = 1;
            int target = targetPx <= 0 ? 320 : targetPx;
            while (o.outWidth / sample > target * 2) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            o2.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeByteArray(
                    data, 0, data.length, o2);
        } catch (Throwable t) { return null; }
    }
    /** CoverLoader.invalidate delegate: drop disk copy. */
    public static void invalidate(String url) {
        try {
            if (url == null || url.isEmpty()) return;
            File d = dir();
            if (d != null) new File(d, key(url)).delete();
        } catch (Throwable ignored) {}
    }
    /** Entry from CoverLoader.load delegate. */
    public static Bitmap load(String url, int targetPx) {
        if (url == null || url.isEmpty()) return null;
        File d = dir();
        File f = d == null ? null : new File(d, key(url));
        byte[] disk = readFile(f);
        if (disk != null) {
            Bitmap b = decode(disk, targetPx);
            if (b != null) return b;
            try { f.delete(); } catch (Throwable ignored) {}
        }
        Object lock = new Object();
        Object prev = INFLIGHT.putIfAbsent(url, lock);
        if (prev != null) {
            synchronized (prev) {
                try { prev.wait(12000L); }
                        catch (Throwable ignored) {}
            }
            byte[] again = readFile(f);
            Bitmap b = decode(again, targetPx);
            if (b != null) return b;
        }
        boolean acquired = false;
        try {
            SEM.acquire();
            acquired = true;
            // another waiter may have filled disk meanwhile
            byte[] disk2 = readFile(f);
            Bitmap b2 = decode(disk2, targetPx);
            if (b2 != null) return b2;
            byte[] data = fetch(url); // direct CDN first
            if (data == null) {
                String p = proxyUrl(url);
                if (p != null && !p.equals(url)) data = fetch(p);
            }
            if (data == null) return null;
            Bitmap b = decode(data, targetPx);
            if (b == null) return null;
            if (f != null) writeFile(f, data);
            return b;
        } catch (Throwable t) {
            return null;
        } finally {
            if (acquired) SEM.release();
            INFLIGHT.remove(url, lock);
            synchronized (lock) { lock.notifyAll(); }
        }
    }
}
