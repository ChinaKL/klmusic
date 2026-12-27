import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

public class klguard {
    static final long WINDOW = 10 * 60 * 1000L;
    static final AtomicBoolean handlerInstalled = new AtomicBoolean(false);
    static final AtomicBoolean handlingCrash = new AtomicBoolean(false);
    // 3.0.3 item 34: first crash handler signals completion so a
    // second crashing thread waits for log/alarm/launch instead
    // of killing the process after a fixed 800ms guess.
    static final AtomicBoolean handlingDone = new AtomicBoolean(false);
    // Soft-fix A (count races): every load-modify-save of the state
    // file is one critical section, in-process (ReentrantLock, so
    // loadState/saveState can re-enter) AND cross-process (file lock,
    // main vs :klrescue). Previously loadState/saveState were each
    // synchronized but the sequence between them was not: the 30s
    // stable thread, markClean, reset() in the rescue process and the
    // crash handler could each load, then overwrite each other's
    // count/pendingEmergency with stale values (lost crash count, or
    // a cleared latch resurrected). The file lock is best-effort with
    // a bounded wait: the crash path must never hang on it, and a
    // dead holder releases it automatically.
    static final ReentrantLock STATE_LOCK = new ReentrantLock();
    static final ThreadLocal<Object[]> HELD_FILE_LOCK =
        new ThreadLocal<Object[]>();

    static void lockState(Context ctx) {
        STATE_LOCK.lock();
        if (STATE_LOCK.getHoldCount() > 1) return; // re-entrant
        try {
            Context app = ctx.getApplicationContext();
            File lf = new File(app.getFilesDir(), "klguard.state.lock");
            RandomAccessFile raf = new RandomAccessFile(lf, "rw");
            FileChannel ch = raf.getChannel();
            FileLock lock = null;
            long deadline = System.currentTimeMillis() + 2000L;
            while (lock == null) {
                try { lock = ch.tryLock(); }
                catch (Throwable t) { break; }
                if (lock == null) {
                    if (System.currentTimeMillis() >= deadline) break;
                    try { Thread.sleep(20L); }
                    catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            HELD_FILE_LOCK.set(new Object[]{raf, ch, lock});
        } catch (Throwable t) {
            HELD_FILE_LOCK.set(null);
        }
    }

    static void unlockState() {
        if (STATE_LOCK.getHoldCount() == 1) {
            Object[] held = HELD_FILE_LOCK.get();
            HELD_FILE_LOCK.set(null);
            if (held != null) {
                try {
                    if (held[2] != null) ((FileLock) held[2]).release();
                } catch (Throwable ignored) {}
                try { ((FileChannel) held[1]).close(); }
                catch (Throwable ignored) {}
                try { ((RandomAccessFile) held[0]).close(); }
                catch (Throwable ignored) {}
            }
        }
        STATE_LOCK.unlock();
    }
    // Current page in THIS process only. Persisted prefs "mode" is sticky
    // across versions/processes (and SharedPreferences is unsafe across
    // :klrescue process): a stale mode=rescue made handler next=null and
    // silently kill with no page launched (crashlog count=17..43).
    static volatile String currentMode = "main";
    public static void pageStarted(Context c, String mode) {
        currentMode = mode;
        installCrashHandler(c);
        cancelAlarm(c);
        logStep(c.getApplicationContext(), "page-reached mode=" + mode);
    }

    // Capture full stack of any uncaught exception to file + prefs (sync
    // commit), then jump straight to emergency/rescue page instead of
    // exiting to launcher. Rescue-page crash is the only exit path.

    // Soft-fix B (main-thread IO): logStep did two append+fsync
    // writes (internal + external crashlog) on the calling thread.
    // Normal callers are all main-thread (check/pageStarted/
    // cancelAlarm/markClean path/reset), so startup and every
    // emergency-page entry paid several fsyncs on the UI thread.
    // Now: main-thread, non-crash calls are queued to one daemon
    // writer thread (order preserved); the crash handler sets
    // crashing first and keeps writing synchronously, because the
    // process is about to be killed and the log must land.
    static volatile boolean crashing = false;
    private static java.util.concurrent.ExecutorService logExec = null;

    static void logStep(final Context app, final String step) {
        if (!crashing
                && android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            try {
                synchronized (klguard.class) {
                    if (logExec == null) {
                        logExec = new java.util.concurrent.ThreadPoolExecutor(
                            1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
                            new java.util.concurrent.ArrayBlockingQueue<Runnable>(256),
                            new java.util.concurrent.ThreadFactory() {
                                public Thread newThread(Runnable r) {
                                    Thread t = new Thread(r, "klguard-log");
                                    t.setDaemon(true);
                                    return t;
                                }
                            },
                            new java.util.concurrent.ThreadPoolExecutor.DiscardPolicy());
                    }
                }
                logExec.execute(new Runnable() {
                    public void run() { writeStep(app, step); }
                });
                return;
            } catch (Throwable ignored) {}
        }
        writeStep(app, step);
    }

    static synchronized void writeStep(Context app, String step) {
        FileOutputStream fos = null;
        try {
            String line = System.currentTimeMillis() + " pid=" + android.os.Process.myPid() + " " + step + "\n";
            File f = new File(app.getFilesDir(), "crashlog.txt");
            if (f.length() > 262144) { try { f.delete(); } catch (Throwable ignored) {} }
            fos = new FileOutputStream(f, true);
            fos.write(line.getBytes("UTF-8")); fos.flush(); fos.getFD().sync();
            try {
                File ext = app.getExternalFilesDir(null);
                if (ext != null) {
                    FileOutputStream e = new FileOutputStream(new File(ext, "crashlog.txt"), true);
                    try {
                        e.write(line.getBytes("UTF-8")); e.flush(); e.getFD().sync();
                    } finally { e.close(); }
                }
            } catch (Throwable ignored) {}
            // Public copy for KL急救箱: Android 11+ blocks other apps
            // from Android/data even with all-files access, so mirror
            // to Download/KL音乐崩溃日志/崩溃日志.txt via MediaStore
            // (no storage permission needed for own Downloads item).
            writePublic(app, "\u5d29\u6e83\u65e5\u5fd7.txt",
                line.getBytes("UTF-8"), true);
        } catch (Throwable ignored) {}
        finally {
            if (fos != null) try { fos.close(); } catch (Throwable ignored) {}
        }
    }


    // ---- Public crash-log mirror (Download/KL音乐崩溃日志/) ----------
    static Uri publicLogUri = null;
    static Uri publicStackUri = null;

    static synchronized void writePublic(Context app, String name,
            byte[] data, boolean append) {
        try {
            ContentResolver resolver = app.getContentResolver();
            Uri uri = name.endsWith("\u65e5\u5fd7.txt")
                ? publicLogUri : publicStackUri;
            if (uri == null) uri = findPublic(resolver, name);
            if (uri != null && append) {
                long size = publicSize(resolver, uri);
                if (size > 262144) {
                    try { resolver.delete(uri, null, null); }
                    catch (Throwable ignored) {}
                    uri = null;
                }
            }
            if (uri == null) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    "Download/KL\u97f3\u4e50\u5d29\u6e83\u65e5\u5fd7");
                uri = resolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return;
            }
            java.io.OutputStream out = null;
            try {
                out = resolver.openOutputStream(uri, append ? "wa" : "wt");
            } catch (Throwable t) {
                if (!append) throw t;
                // Append unsupported: read back and rewrite combined.
                byte[] old = readPublic(resolver, uri);
                out = resolver.openOutputStream(uri, "wt");
                if (out != null && old != null) out.write(old);
            }
            if (out == null) return;
            try { out.write(data); out.flush(); }
            finally { out.close(); }
            if (name.endsWith("\u65e5\u5fd7.txt")) publicLogUri = uri;
            else publicStackUri = uri;
        } catch (Throwable ignored) {
            publicLogUri = null; publicStackUri = null;
        }
    }

    static Uri findPublic(ContentResolver resolver, String name) {
        Cursor cursor = null;
        try {
            cursor = resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.RELATIVE_PATH},
                MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                new String[]{name}, null);
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String rel = cursor.getString(1);
                    if (rel != null && rel.contains(
                            "KL\u97f3\u4e50\u5d29\u6e83\u65e5\u5fd7")) {
                        return Uri.withAppendedPath(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            "" + cursor.getLong(0));
                    }
                }
            }
        } catch (Throwable ignored) {}
        finally { if (cursor != null) try { cursor.close(); }
            catch (Throwable ignored) {} }
        return null;
    }

    static long publicSize(ContentResolver resolver, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = resolver.query(uri,
                new String[]{MediaStore.MediaColumns.SIZE},
                null, null, null);
            if (cursor != null && cursor.moveToFirst()
                    && !cursor.isNull(0)) return cursor.getLong(0);
        } catch (Throwable ignored) {}
        finally { if (cursor != null) try { cursor.close(); }
            catch (Throwable ignored) {} }
        return 0;
    }

    static byte[] readPublic(ContentResolver resolver, Uri uri) {
        try {
            java.io.InputStream in = resolver.openInputStream(uri);
            if (in == null) return null;
            try {
                java.io.ByteArrayOutputStream buf =
                    new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192]; int n;
                while ((n = in.read(chunk)) > 0) {
                    buf.write(chunk, 0, n);
                    if (buf.size() > 262144) break;
                }
                return buf.toByteArray();
            } finally { in.close(); }
        } catch (Throwable ignored) { return null; }
    }

    static PendingIntent alarmIntent(Context app, String next) {
        Intent i = new Intent(app, "rescue".equals(next) ? klrescue.class : klemerg.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        return PendingIntent.getActivity(app, 0x4b4c, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    // Emergency/rescue page reached: cancel the fallback alarm so it does
    // not relaunch (CLEAR_TASK) the page the user is already looking at.
    static void cancelAlarm(Context ctx) {
        try {
            Context app = ctx.getApplicationContext();
            AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.cancel(alarmIntent(app, "emerg"));
                am.cancel(alarmIntent(app, "rescue"));
            }
            logStep(app, "alarm-cancelled page-reached");
        } catch (Throwable ignored) {}
    }

    static void installCrashHandler(final Context ctx) {
        if (!handlerInstalled.compareAndSet(false, true)) return;
        logStep(ctx.getApplicationContext(), "handler-installed");
        try {
            final Context app = ctx.getApplicationContext();
            final Thread.UncaughtExceptionHandler prev =
                Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                public void uncaughtException(Thread t, Throwable e) {
                    crashing = true; // logStep must stay synchronous now
                    logStep(app, "handler-enter thread=" + t.getName());
                    if (!handlingCrash.compareAndSet(false, true)) {
                        // Another thread is already counting/launching
                        // for this crash: do not double-count, and do
                        // not kill the process out from under it before
                        // the alarm is scheduled.
                        long waitUntil = System.currentTimeMillis() + 5000L;
                        while (!handlingDone.get()
                                && System.currentTimeMillis() < waitUntil) {
                            try { Thread.sleep(50L); }
                            catch (Throwable ignored) {}
                        }
                        try { android.os.Process.killProcess(android.os.Process.myPid()); }
                        catch (Throwable ignored) {}
                        System.exit(10);
                        return;
                    }
                    try {
                        StringWriter sw = new StringWriter();
                        sw.write("thread=" + t.getName() + " time="
                            + System.currentTimeMillis() + "\n");
                        e.printStackTrace(new PrintWriter(sw));
                        String stack = sw.toString();
                        try {
                            File f = new File(app.getFilesDir(), "crash.txt");
                            FileOutputStream fos = new FileOutputStream(f);
                            fos.write(stack.getBytes("UTF-8"));
                            fos.flush(); fos.getFD().sync(); fos.close();
                        } catch (Throwable ignored) {}
                        writePublic(app, "\u5d29\u6e83\u5806\u6808.txt",
                            stack.getBytes("UTF-8"), false);
                        String keep = stack.length() > 12000
                            ? stack.substring(0, 12000) : stack;
                        lockState(app);
                        Properties st;
                        try { st = loadState(app); }
                        catch (Throwable t2) { unlockState(); throw t2; }
                        String curMode = currentMode;
                        long now = System.currentTimeMillis();
                        int count = sInt(st, "count", 0);
                        long window = sLong(st, "window", 0);
                        if (now - window > WINDOW) { count = 1; window = now; }
                        else count = count + 1;
                        // Anti-loop ladder: main crash -> emergency page,
                        // emergency crash -> rescue box, rescue crash -> exit.
                        // Never null: always launch a page. Rescue crash
                        // relaunches rescue (minimal, try/catch wrapped);
                        // silent kill-to-launcher is forbidden.
                        String next = "emerg";
                        if ("emerg".equals(curMode) || "rescue".equals(curMode)) next = "rescue";
                        else if (count >= 4) next = "rescue";
                        // >=2 abnormal in window: latch pendingEmergency.
                        // Direct jump to emergency is handling-in-progress,
                        // NOT handled: flag clears only on user action there.
                        boolean pending = sBool(st, "pendingEmergency", false) || count >= 2;
                        st.setProperty("pendingEmergency", "" + pending);
                        st.setProperty("crashTime", "" + now);
                        st.setProperty("count", "" + count);
                        st.setProperty("window", "" + window);
                        st.setProperty("lastCrash", "" + now);
                        st.setProperty("mode", next);
                        st.setProperty("clean", "false");
                        st.setProperty("stable", "false");
                        saveState(app, st);
                        unlockState();
                        try { prefs(app).edit().putString("crashStack", keep).commit(); }
                        catch (Throwable ignored2) {}
                        logStep(app, "prefs-committed next=" + next + " count=" + count + " pendingEmergency=" + pending);
                        {
                            // 1) Alarm fallback FIRST: survives our death.
                            //    setAndAllowWhileIdle needs no exact-alarm
                            //    permission; page cancels it on arrival.
                            try {
                                AlarmManager am = (AlarmManager)
                                    app.getSystemService(Context.ALARM_SERVICE);
                                if (am != null) {
                                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                                        System.currentTimeMillis() + 1500,
                                        alarmIntent(app, next));
                                    logStep(app, "alarm-scheduled +1500ms next=" + next);
                                } else logStep(app, "alarm-null");
                            } catch (Throwable t2) { logStep(app, "alarm-fail " + t2); }
                            // 2) Direct launch: target runs in :klrescue
                            //    process, so killProcess below cannot
                            //    take it (or its task) down with us.
                            try {
                                Intent i = new Intent(app,
                                    "rescue".equals(next) ? klrescue.class : klemerg.class);
                                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                    | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                                app.startActivity(i);
                                logStep(app, "direct-start-ok next=" + next);
                            } catch (Throwable t2) { logStep(app, "direct-start-fail " + t2); }
                        }
                    } catch (Throwable ignored) {
                        while (STATE_LOCK.isHeldByCurrentThread()) unlockState();
                    }
                    // Never hand off to the default handler (that exits to
                    // launcher): kill this process so AMS restarts the
                    // emergency/rescue activity we just launched.
                    handlingDone.set(true);
                    logStep(app, "killing-process");
                    try { android.os.Process.killProcess(android.os.Process.myPid()); }
                    catch (Throwable ignored) {}
                    System.exit(10);
                }
            });
        } catch (Throwable ignored) {}
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("klemerg", 0); }

    // ---- Cross-process state file -------------------------------------
    // SharedPreferences caches in-process: reset() running in :klrescue
    // committed pending=false to disk, but the still-alive main process
    // kept serving its cached pending=true and check() diverted again --
    // "try normal start" could never reach the main UI, only clearing
    // app data helped. All latch state now lives in files/klguard.state,
    // re-read from disk on EVERY operation, written atomically
    // (tmp+fsync+rename). No cache, no stale cross-process values.
    static File stateFile(Context app) { return new File(app.getFilesDir(), "klguard.state"); }

    static Properties loadState(Context ctx) { // caller holds lockState
        Context app = ctx.getApplicationContext();
        Properties st = new Properties();
        File f = stateFile(app);
        if (f.exists()) {
            try { FileInputStream in = new FileInputStream(f); st.load(in); in.close(); }
            catch (Throwable t) {}
            return st;
        }
        // First run of file state: migrate latch from legacy prefs so an
        // existing pendingEmergency is not silently dropped (version-change
        // logic in check() decides whether it still applies).
        try {
            SharedPreferences p = prefs(app);
            st.setProperty("pendingEmergency", "" + p.getBoolean("pendingEmergency", false));
            st.setProperty("count", "" + p.getInt("count", 0));
            st.setProperty("window", "" + p.getLong("window", 0));
            st.setProperty("lastCrash", "" + p.getLong("lastCrash", 0));
            st.setProperty("started", "" + p.getLong("started", 0));
            st.setProperty("clean", "" + p.getBoolean("clean", true));
            st.setProperty("stable", "" + p.getBoolean("stable", p.getBoolean("clean", true)));
            st.setProperty("mode", p.getString("mode", "main"));
            st.setProperty("lastVersionCode", "" + p.getInt("lastVersionCode", 0));
        } catch (Throwable t) {}
        saveState(app, st);
        return st;
    }

    static void saveState(Context ctx, Properties st) { // caller holds lockState
        try {
            Context app = ctx.getApplicationContext();
            File tmp = new File(app.getFilesDir(), "klguard.state." + android.os.Process.myPid() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            st.store(out, "klguard");
            out.flush(); out.getFD().sync(); out.close();
            if (!tmp.renameTo(stateFile(app))) {
                FileOutputStream o2 = new FileOutputStream(stateFile(app));
                st.store(o2, "klguard"); o2.flush(); o2.getFD().sync(); o2.close();
                tmp.delete();
            }
        } catch (Throwable t) {}
    }

    static boolean sBool(Properties st, String k, boolean d) {
        String v = st.getProperty(k); return v == null ? d : "true".equals(v);
    }
    static int sInt(Properties st, String k, int d) {
        try { return Integer.parseInt(st.getProperty(k)); } catch (Throwable t) { return d; }
    }
    static long sLong(Properties st, String k, long d) {
        try { return Long.parseLong(st.getProperty(k)); } catch (Throwable t) { return d; }
    }
    public static int stateInt(Context c, String k, int d) {
        lockState(c);
        try { return sInt(loadState(c), k, d); } finally { unlockState(); }
    }
    public static long stateLong(Context c, String k, long d) {
        lockState(c);
        try { return sLong(loadState(c), k, d); } finally { unlockState(); }
    }
    // Soft-fix B: one locked disk read for callers that need several
    // fields (klemerg read count + lastCrash = two full loads and
    // two file-lock round trips on the main thread).
    public static Properties stateSnapshot(Context c) {
        lockState(c);
        try {
            Properties copy = new Properties();
            copy.putAll(loadState(c));
            return copy;
        } finally { unlockState(); }
    }
    public static int snapInt(Properties st, String k, int d) { return sInt(st, k, d); }
    public static long snapLong(Properties st, String k, long d) { return sLong(st, k, d); }

    // returns true if diverted to emergency/rescue (caller must return immediately)
    public static boolean check(final Activity a) {
        currentMode = "main";
        installCrashHandler(a);
        lockState(a);
        try {
            return checkLocked(a);
        } finally {
            unlockState();
        }
    }

    private static boolean checkLocked(final Activity a) {
        try {
            Properties st = loadState(a);
            long now = System.currentTimeMillis();
            boolean clean = sBool(st, "stable", sBool(st, "clean", true));
            long started = sLong(st, "started", 0);
            int count = sInt(st, "count", 0);
            long window = sLong(st, "window", 0);
            long lastCrash = sLong(st, "lastCrash", 0);
            boolean pending = sBool(st, "pendingEmergency", false);
            // Version changed since last launch (e.g. rescue 20900 ->
            // normal 20901, or any update): the build that crashed is
            // gone, so clear the latch/count instead of popping the
            // emergency page on a fresh build. First install (no stored
            // code) just records it.
            try {
                int curCode = a.getPackageManager()
                    .getPackageInfo(a.getPackageName(), 0).versionCode;
                int lastCode = sInt(st, "lastVersionCode", 0);
                // lastCode==0 with a latch present means the latch came
                // from a pre-state-file build (legacy prefs migration):
                // that build is gone, treat as version change and clear,
                // otherwise upgraders stay locked in emergency forever.
                if (lastCode != curCode && (lastCode != 0 || pending || count > 0)) {
                    pending = false; count = 0; window = now;
                    clean = true; started = 0;
                    logStep(a.getApplicationContext(),
                        "version-changed " + lastCode + "->" + curCode
                        + " pendingEmergency-cleared");
                }
                st.setProperty("lastVersionCode", "" + curCode);
            } catch (Throwable ignored) {}
            // Latch from an already-recorded in-window count (e.g. upgrade).
            if (count >= 2 && now - window <= WINDOW) pending = true;
            // Stale persisted mode must not escalate: only count/pending decide.
            // A crash the handler already counted has lastCrash >= the
            // started stamp of that launch; counting it again here made
            // ONE crash + relaunch reach count=2 and latch the
            // emergency page. Only uncounted abnormal exits (kill,
            // OOM, native crash -- no handler ran) increment here.
            boolean abnormal = !clean && started > 0 && lastCrash < started;
            if (abnormal) {
                if (now - window > WINDOW) { count = 1; window = now; }
                else count = count + 1;
                lastCrash = now;
            } else if (now - window > WINDOW && !pending) {
                // Window expiry must NOT wash away an unhandled pending
                // emergency: it pops on every launch until handled,
                // even if this launch would otherwise be normal/stable.
                count = 0; window = now;
            }
            if (count >= 2) pending = true;
            String mode = "main";
            if (count >= 4) mode = "rescue";
            else if (count >= 2 || pending) mode = "emerg";
            st.setProperty("pendingEmergency", "" + pending);
            st.setProperty("count", "" + count);
            st.setProperty("window", "" + window);
            st.setProperty("lastCrash", "" + lastCrash);
            st.setProperty("clean", "false");
            st.setProperty("started", "" + now);
            st.setProperty("mode", mode);
            st.setProperty("stable", "false");
            saveState(a, st);
            if ("emerg".equals(mode) || "rescue".equals(mode)) {
                logStep(a.getApplicationContext(), "check-divert mode=" + mode
                    + " count=" + count + " pendingEmergency=" + pending);
                // 3.0.3 item 34: alarm FIRST (like the crash
                // handler), then direct launch. Previously the
                // alarm was only set if startActivity threw; a
                // silent launch failure / process kill after
                // finish() dropped the user on the launcher.
                // Page arrival cancels the alarm (pageStarted).
                try {
                    AlarmManager am = (AlarmManager) a.getSystemService(Context.ALARM_SERVICE);
                    if (am != null) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                        System.currentTimeMillis() + 1500, alarmIntent(a.getApplicationContext(), mode));
                } catch (Throwable ignored) {}
                try {
                    Intent i = new Intent(a, "rescue".equals(mode) ? klrescue.class : klemerg.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    a.startActivity(i);
                    logStep(a.getApplicationContext(), "check-divert-start-ok mode=" + mode);
                } catch (Throwable t2) {
                    logStep(a.getApplicationContext(), "check-divert-start-fail " + t2);
                }
                a.finish();
                return true;
            }
            final Context app = a.getApplicationContext();
            final long startedAt = now;
            new Thread(new Runnable() { public void run() {
                try { Thread.sleep(30000); } catch (Throwable t) {}
                lockState(app);
                try {
                    // Stable run never clears pendingEmergency; and while
                    // pending, keep count as evidence for the emergency page.
                    Properties st2 = loadState(app);
                    // A newer launch superseded this one, or a crash
                    // was counted after this launch started: the state
                    // no longer describes this run, do not overwrite it.
                    if (sLong(st2, "started", 0) != startedAt) return;
                    if (sLong(st2, "lastCrash", 0) >= startedAt) return;
                    // 3.0.3 item 34: stable run does NOT clear
                    // count. Rule is 2 crashes within 10
                    // minutes; clearing after 30s stable let
                    // crash/relaunch/crash inside the window
                    // stay at count=1 forever. Count clears on
                    // window expiry (checkLocked), clearPending,
                    // reset, or version change only.
                    st2.setProperty("clean", "true");
                    st2.setProperty("stable", "true");
                    saveState(app, st2);
                } catch (Throwable t) {}
                finally { unlockState(); }
            }}).start();
            return false;
        } catch (Throwable t) {
            try { logStep(a.getApplicationContext(), "check-fail " + t); } catch (Throwable ignored) {}
            return false;
        }
    }

    // Normal backgrounding (onStop) is a clean exit: without this, two
    // quick open/close cycles within 30s counted as abnormal and latched
    // pendingEmergency on a healthy build. A foreground crash never
    // reaches onStop, so real crashes still count. Never clears pending.
    public static void markClean(Context c) {
        lockState(c);
        try { Properties st = loadState(c);
              // Soft-fix B: skip the fsync'd rewrite when already
              // clean/stable (markClean runs on every onStop).
              if (!sBool(st, "pendingEmergency", false)
                      && !(sBool(st, "clean", false)
                           && sBool(st, "stable", false))) {
                  st.setProperty("clean", "true");
                  st.setProperty("stable", "true");
                  saveState(c, st);
              } }
        catch (Throwable t) {}
        finally { unlockState(); }
    }

    // User acted on the emergency/rescue page (update/downgrade download
    // started): that is the handling, clear the latch. Arrival on the
    // page, backing out, or stable runtime do NOT clear it.
    public static void clearPending(Context c) {
        lockState(c);
        try { Properties st = loadState(c);
              // 3.0.3 item 34: handling clears count+window too,
              // else the next single crash re-latches from the
              // stale count.
              st.setProperty("pendingEmergency", "false");
              st.setProperty("count", "0");
              st.setProperty("window", "" + System.currentTimeMillis());
              saveState(c, st);
              logStep(c.getApplicationContext(), "pendingEmergency-cleared user-action"); }
        catch (Throwable t) {}
        finally { unlockState(); }
    }

    // Emergency/rescue page finished normally (back / try-normal) without
    // crashing: next launch must not count it as abnormal or escalate to
    // rescue; pendingEmergency alone decides whether it pops again.
    public static void pageExited(Context c) {
        // Fresh read-modify-write: only these fields change, a reset()
        // that just cleared pending/count is never resurrected.
        lockState(c);
        try { Properties st = loadState(c);
              if (!("main".equals(st.getProperty("mode"))
                      && sBool(st, "clean", false)
                      && sBool(st, "stable", false))) {
                  st.setProperty("mode", "main");
                  st.setProperty("clean", "true");
                  st.setProperty("stable", "true");
                  saveState(c, st);
              } }
        catch (Throwable t) {}
        finally { unlockState(); }
    }

    // "Try normal start": wipe EVERY latch field in the state file
    // (main process re-reads it from disk, so it cannot divert again),
    // clear legacy prefs too, cancel any fallback alarm.
    public static void reset(Context c) {
        lockState(c);
        try {
            Properties st = loadState(c);
            long now = System.currentTimeMillis();
            st.setProperty("pendingEmergency", "false");
            st.setProperty("count", "0");
            st.setProperty("window", "" + now);
            st.setProperty("lastCrash", "0");
            st.setProperty("crashTime", "0");
            st.setProperty("started", "0");
            st.setProperty("clean", "true");
            st.setProperty("stable", "true");
            st.setProperty("mode", "main");
            saveState(c, st);
            try { prefs(c).edit().clear().commit(); } catch (Throwable t) {}
            cancelAlarm(c);
            logStep(c.getApplicationContext(), "reset-done latch-cleared");
        } catch (Throwable t) {}
        finally { unlockState(); }
    }
}
