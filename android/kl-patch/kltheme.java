package com.klmusic.app;

import android.content.Context;
import android.content.res.Configuration;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.Comparator;

/** Shared dark-theme decision for the standalone third-level
 *  pages (klaudiopage / klmodelpage / klchatpage / ...).
 *
 *  The in-app theme choice (LibraryRepo uiTheme: SYSTEM /
 *  DARK=黑色 / LIGHT=白色) only drives the Compose UI in
 *  MainActivity; it does not flip the system uiMode. Pages
 *  that only checked uiMode therefore stayed light when the
 *  user picked 黑色 on a light system (and stayed dark when
 *  the user picked 白色 on a dark system).
 *
 *  isDark() mirrors the main UI rule:
 *    uiTheme DARK   -> true
 *    uiTheme LIGHT  -> false
 *    uiTheme SYSTEM / missing / unreadable -> system night.
 *
 *  uiTheme is persisted by LibraryRepo inside
 *  files/library_<account>.json (legacy: library.json).
 *  We stream-scan the newest such file for the uiTheme
 *  token instead of parsing the whole (potentially large)
 *  library JSON. Any failure falls back to system night,
 *  i.e. exactly the old behaviour. */
public final class kltheme {
    private kltheme() {}

    public static boolean isDark(Context ctx) {
        try {
            String theme = readUiTheme(ctx);
            if ("DARK".equals(theme)) return true;
            if ("LIGHT".equals(theme)) return false;
        } catch (Throwable ignored) {}
        try {
            return (ctx.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK)
                    == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Window chrome for a third-level page, matching its
     *  dark/light palette. The app theme (styles.xml
     *  Theme.KLMusic) is a Light theme with a white
     *  windowBackground and windowLightStatusBar=true, so
     *  with system-light + in-app 黑色 the page root is dark
     *  but the window behind it stays white (white flash on
     *  transitions / keyboard resize) and the status-bar
     *  icons stay dark-on-dark. Call from onCreate right
     *  after the dark decision: dark -> #121214 window
     *  (the adapted pages' page background) + light
     *  status/navigation icons; light -> the original
     *  white window + dark icons. Only the window
     *  background drawable and the system-bar icon
     *  appearance are touched -- no decor-fits, insets or
     *  layout behaviour changes. Any failure is ignored:
     *  the page still opens with its own root colours. */
    public static void applyWindow(android.app.Activity act,
            boolean dark) {
        try {
            if (act == null) return;
            android.view.Window w = act.getWindow();
            if (w == null) return;
            int bg = dark ? 0xFF121214 : 0xFFFFFFFF;
            w.setBackgroundDrawable(
                    new android.graphics.drawable
                            .ColorDrawable(bg));
            android.view.WindowInsetsController c =
                    w.getInsetsController();
            if (c != null) {
                int mask = android.view
                        .WindowInsetsController
                        .APPEARANCE_LIGHT_STATUS_BARS
                        | android.view
                        .WindowInsetsController
                        .APPEARANCE_LIGHT_NAVIGATION_BARS;
                // LIGHT_* set = dark icons for a light bar;
                // clear them on dark so icons turn light.
                c.setSystemBarsAppearance(dark ? 0 : mask,
                        mask);
            }
        } catch (Throwable ignored) {}
        applyEnterTransition(act);
    }

    /** Shared COUI page-enter transition (2026-12-23
     *  overhaul): every third-level page that already
     *  calls applyWindow() in onCreate gets the same
     *  rise+fade+scale enter motion (COUI enter curve
     *  0.3,0,0.1,1; res/anim/kl_coui_page_enter.xml)
     *  instead of a hard cut, with zero caller changes.
     *  Implemented here rather than via klcouimotion so
     *  kltheme keeps compiling standalone in older patch
     *  scripts. No-op until the anim resources are
     *  rebuilt into the package (id lookup returns 0),
     *  and any failure leaves the page opening normally. */
    public static void applyEnterTransition(
            android.app.Activity act) {
        try {
            if (act == null) return;
            int in = act.getResources().getIdentifier(
                    "kl_coui_page_enter", "anim",
                    act.getPackageName());
            if (in == 0) return;
            int out = act.getResources().getIdentifier(
                    "kl_coui_page_stay", "anim",
                    act.getPackageName());
            act.overridePendingTransition(in, out);
        } catch (Throwable ignored) {}
    }

    /** Matching reverse transition for back/close. Call
     *  this immediately AFTER finish() (or right after
     *  super.onBackPressed(), which finishes internally):
     *  overridePendingTransition must follow finish() to
     *  take effect, per the Android API contract. Not
     *  wired automatically because finish paths differ.
     *  (Comment corrected 2026-12-23, job21 G6: the old
     *  "right before finish()" wording was backwards;
     *  existing callers already call after finish().) */
    public static void applyExitTransition(
            android.app.Activity act) {
        try {
            if (act == null) return;
            int in = act.getResources().getIdentifier(
                    "kl_coui_page_return", "anim",
                    act.getPackageName());
            int out = act.getResources().getIdentifier(
                    "kl_coui_page_close", "anim",
                    act.getPackageName());
            if (in == 0 && out == 0) return;
            act.overridePendingTransition(in, out);
        } catch (Throwable ignored) {}
    }

    private static String readUiTheme(Context ctx) throws Exception {
        File dir = ctx.getFilesDir();
        if (dir == null) return null;
        File[] files = dir.listFiles();
        if (files == null) return null;
        File[] cand = new File[files.length];
        int n = 0;
        for (File f : files) {
            String name = f.getName();
            if (name.equals("library.json")
                    || (name.startsWith("library_")
                        && name.endsWith(".json"))) {
                cand[n++] = f;
            }
        }
        if (n == 0) return null;
        Arrays.sort(cand, 0, n, new Comparator<File>() {
            public int compare(File a, File b) {
                long d = b.lastModified() - a.lastModified();
                return d < 0 ? -1 : (d > 0 ? 1 : 0);
            }
        });
        // Only the newest file: it is the active account's
        // file (the one LibraryRepo keeps saving). If it has
        // no uiTheme token, fall back to the system night
        // mode in isDark() -- never scan older files, which
        // belong to other accounts and could report another
        // account's theme.
        return scan(cand[0]);
    }

    /** Stream-scan for "uiTheme":"VALUE" without loading the
     *  whole file. Returns null if absent. */
    private static String scan(File f) {
        InputStreamReader r = null;
        try {
            r = new InputStreamReader(new FileInputStream(f), "UTF-8");
            char[] buf = new char[8192];
            StringBuilder tail = new StringBuilder();
            int read;
            long total = 0;
            while ((read = r.read(buf)) > 0) {
                total += read;
                if (total > 16 * 1024 * 1024) break;
                tail.append(buf, 0, read);
                String s = tail.toString();
                int idx = s.indexOf("\"uiTheme\"");
                if (idx >= 0) {
                    int colon = s.indexOf(':', idx + 9);
                    if (colon >= 0) {
                        int q1 = s.indexOf('"', colon);
                        int q2 = q1 >= 0 ? s.indexOf('"', q1 + 1) : -1;
                        if (q2 > q1) return s.substring(q1 + 1, q2);
                    }
                }
                // Keep only a small overlap for a token that
                // straddles the chunk boundary.
                if (tail.length() > 64) {
                    tail.delete(0, tail.length() - 64);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignored) {}
        }
        return null;
    }
}
