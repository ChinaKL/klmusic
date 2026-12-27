import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Gravity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.Date;

public class klemerg extends Activity {
    TextView status;
    Handler h = new Handler(Looper.getMainLooper());
    String latestUrl, latestSha, latestName; int latestCode;
    String prevUrl, prevSha, prevName; int prevCode;
    int curCode; String curName;
    Button bUpdate, bPrev, bRescue;
    // Dark-theme adaptation: same palette as the adapted
    // third-level pages (bg 18,18,20 / card 28,28,32 /
    // white title / 200 body). Decision via kltheme so the
    // in-app 黑色 choice is honoured, not only system night.
    boolean dark;
    android.animation.ValueAnimator logAnim;

    // History backfilled by filename has versionCode=0 (pre-deploy-236
    // packages, e.g. 2.5.3). Infer from the project's x.y.z -> x*10000+y*100+z
    // convention so old stable builds can still be ordered/compared.
    static int effCode(JSONObject e) {
        int code = e.optInt("versionCode");
        if (code > 0) return code;
        try {
            String[] v = e.optString("versionName").trim().split("-")[0].split("\\.");
            if (v.length == 3)
                return Integer.parseInt(v[0]) * 10000
                     + Integer.parseInt(v[1]) * 100
                     + Integer.parseInt(v[2]);
        } catch (Throwable t) {}
        return 0;
    }

    // Soft-fix B: late fetch/download callbacks must not render
    // into a finished emergency page.
    volatile boolean destroyed = false;
    void setStatus(final String s) {
        if (destroyed) return;
        h.post(new Runnable() { public void run() {
            if (!destroyed && status != null) status.setText(s);
        } });
    }
    // Soft-fix B: both download buttons share one progress sink
    // that re-enables them on every terminal message. Previously
    // the install paths left their button disabled forever after a
    // failure (only the downgrade-download path re-enabled), so a
    // transient network error meant leaving and re-entering the
    // emergency page to retry; and the other button stayed live
    // during a download, allowing a second concurrent writer.
    klnet.Prog downloadProg() {
        return new klnet.Prog() { public void on(final String s) {
            setStatus(s);
            if (s.startsWith("失败") || s.contains("校验失败")
                    || s.startsWith("下载完成") || s.startsWith("回退包已下载")) {
                h.post(new Runnable() { public void run() {
                    if (destroyed) return;
                    if (bUpdate != null) bUpdate.setEnabled(true);
                    if (bPrev != null) bPrev.setEnabled(true);
                    if (bRescue != null) bRescue.setEnabled(true);
                } });
            }
        } };
    }
    void setDownloadButtonsEnabled(boolean en) {
        if (bUpdate != null) bUpdate.setEnabled(en);
        if (bPrev != null) bPrev.setEnabled(en);
        if (bRescue != null) bRescue.setEnabled(en);
    }

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { dark = kltheme.isDark(this); } catch (Throwable t) {}
        try { kltheme.applyWindow(this, dark); } catch (Throwable t) {}
        try { klcouimotion.enterTransition(this); } catch (Throwable t) {}
        try { setTitle("程序崩溃"); } catch (Throwable t) {}
        try { klguard.pageStarted(this, "emerg"); } catch (Throwable t) {}
        try { build(); } catch (Throwable t) {
            try {
                TextView tv = new TextView(this);
                tv.setText("程序崩溃\n软件连续异常。\n请用浏览器打开 https://klmusic.go.altare.global/update?channel=beta 下载最新测试版覆盖安装，或打开 chinakl.qzz.io 下载旧版。\n错误：" + t);
                tv.setTextSize(18); tv.setPadding(48, 64, 48, 48);
                tv.setBackgroundColor(dark ? 0xFF121214 : 0xFFF2F3F5);
                tv.setTextColor(dark ? 0xFFFFFFFF : 0xFF1A1A1A);
                setContentView(tv);
            } catch (Throwable ignored) {}
        }
    }
    int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    GradientDrawable round(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    LinearLayout.LayoutParams lp(int h, int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, h);
        l.setMargins(0, dp(top), 0, 0); return l;
    }
    // Crash page COUI style (job21 task53, user ruling:
    // crash page uses COUI style): shared View-layer COUI
    // chrome (klcouiui colours/cards/feather/sheen) +
    // klcouimotion curves/blur/press feedback. Still no
    // bp/ComposeView/COUI DialogButton dependency: this
    // page exists for when the main Compose UI is the
    // crash source, in the :klrescue process, so the
    // rescue path must not ride the stack that just
    // died. Plain Views wearing COUI style, honestly
    // named -- not claimed as any A/B/C版.
    Button emergButton(String text, boolean primary) {
        Button btn = new Button(this);
        btn.setText(text); btn.setTextSize(16);
        btn.setTextColor(primary ? 0xFFFFFFFF
                : (dark ? 0xFFFFFFFF : 0xFF1A1A1A));
        float dens = getResources()
                .getDisplayMetrics().density;
        btn.setBackground(klcouiui.rounded(primary
                ? 0xFF0B84FF : klcouiui.card(dark),
                14, dens));
        btn.setLayoutParams(lp(dp(52), 12));
        klcouimotion.attachPressFeedback(btn);
        return btn;
    }
    void build() {
        // Native emergency UI (see emergButton exception note): gray page, rounded cards,
        // large rounded buttons; dark palette when dark. No Compose (crash-safety).
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        // Full-ratio side padding from the shared
        // responsive layer (page pad + centring extra
        // on foldable/tablet/landscape).
        float sideDp = klresponsive.pagePadH()
                + Math.max(0f, (klresponsive.windowW()
                        - klresponsive
                                .contentMaxWidthDp()
                        - 32f) / 2f);
        root.setPadding(dp(sideDp), dp(24),
                dp(sideDp), dp(32));
        root.setBackgroundColor(klcouiui.bg(dark));
        TextView title = new TextView(this);
        title.setText("程序崩溃");
        title.setTextSize(28); title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(dark ? 0xFFFFFFFF : 0xFF1A1A1A);
        root.addView(title);
        TextView sub = new TextView(this);
        sub.setText("软件连续异常，已进入应急后台");
        sub.setTextSize(14); sub.setTextColor(dark ? 0xFF96969B : 0xFF8A8F98);
        sub.setLayoutParams(lp(-2, 6));
        root.addView(sub);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(klcouiui.rounded(klcouiui.card(dark), 20, getResources().getDisplayMetrics().density));
        card.setLayoutParams(lp(-2, 20));
        status = new TextView(this);
        status.setTextSize(15); status.setTextColor(dark ? 0xFFC8C8C8 : 0xFF333333);
        status.setLineSpacing(0, 1.35f);
        card.addView(status);
        root.addView(card);
        try {
            curName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            curCode = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Throwable t) { curName = "?"; }
        // Soft-fix B: one locked state read instead of two.
        java.util.Properties snap = klguard.stateSnapshot(this);
        long lc = klguard.snapLong(snap, "lastCrash", 0);
        String when = lc > 0 ? new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(lc)) : "未知";
        status.setText("当前版本：" + curName + " (" + curCode + ")"
            + "\n10分钟内异常次数：" + klguard.snapInt(snap, "count", 0)
            + "\n最近异常：" + when + "\n正在获取版本信息…");
        bUpdate = emergButton("更新到最新测试版", true);
        bPrev = emergButton("回退到旧版（2.x 稳定版/急救包）", false);
        bRescue = emergButton("立刻安装KL急救箱", true);
        Button bTry = emergButton("尝试正常启动", false);
        root.addView(bUpdate); root.addView(bPrev); root.addView(bRescue); root.addView(bTry);
        // Crash log: collapsed by default, tap header to expand; the
        // expanded area is its own ScrollView for up/down scrolling.
        LinearLayout logCard = new LinearLayout(this);
        logCard.setOrientation(LinearLayout.VERTICAL);
        logCard.setPadding(dp(16), dp(4), dp(16), dp(4));
        logCard.setBackground(klcouiui.rounded(klcouiui.card(dark), 20, getResources().getDisplayMetrics().density));
        logCard.setLayoutParams(lp(-2, 20));
        final TextView logHead = new TextView(this);
        logHead.setText("崩溃日志（点击展开）");
        logHead.setTextSize(15); logHead.setTextColor(dark ? 0xFFFFFFFF : 0xFF1A1A1A);
        logHead.setGravity(Gravity.CENTER_VERTICAL);
        logHead.setLayoutParams(lp(dp(48), 0));
        logCard.addView(logHead);
        final TextView crashView = new TextView(this);
        crashView.setTextSize(11); crashView.setTextColor(dark ? 0xFF96969B : 0xFF666666);
        crashView.setTypeface(Typeface.MONOSPACE);
        try {
            String stack = "";
            try {
                java.io.File cf = new java.io.File(getFilesDir(), "crash.txt");
                if (cf.exists()) {
                    byte[] buf = new byte[(int) Math.min(cf.length(), 60000)];
                    java.io.FileInputStream in = new java.io.FileInputStream(cf);
                    int n = 0, r;
                    while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
                    in.close();
                    if (n > 0) stack = new String(buf, 0, n, "UTF-8");
                }
            } catch (Throwable t2) {}
            if (stack != null && stack.length() > 0)
                crashView.setText(stack + "\n（点下方按钮复制崩溃日志发管理员）");
            else crashView.setText("暂无崩溃堆栈记录");
        } catch (Throwable t) { crashView.setText("崩溃堆栈读取失败：" + t); }
        final ScrollView logScroll = new ScrollView(this);
        logScroll.addView(crashView);
        // Inner crash-log sliding area gets its own
        // feather wrap (job54 task135): blur only, no
        // white base, transparent at the log's very
        // top/bottom. The expand/collapse morph drives
        // the wrap height; logScroll fills it.
        final FrameLayout logWrap = new FrameLayout(this);
        logWrap.addView(logScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        klcouiui.addFeather(logWrap, dark,
                getResources().getDisplayMetrics().density);
        logWrap.setLayoutParams(lp(dp(360), 0));
        logWrap.setVisibility(View.GONE);
        logCard.addView(logWrap);
        Button bCopyLog = emergButton("复制崩溃日志", false);
        bCopyLog.setLayoutParams(lp(dp(52), 8));
        logCard.addView(bCopyLog);
        bCopyLog.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("KL崩溃日志", crashView.getText()));
                Toast.makeText(klemerg.this, "已复制崩溃日志，请粘贴发给管理员", Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                Toast.makeText(klemerg.this, "复制失败，请展开日志长按复制", Toast.LENGTH_LONG).show();
            }
        }});
        klcouimotion.attachPressFeedback(logHead);
        logHead.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            boolean open = logWrap.getVisibility() == View.VISIBLE
                    && logWrap.getLayoutParams().height != 0;
            logHead.setText(open ? "崩溃日志（点击展开）" : "崩溃日志（点击收起）");
            // COUI one-shot expand/collapse (2026-12-23):
            // height morphs from the current height (repeat
            // taps interrupt smoothly, no jump), alpha and
            // blur go deep->shallow like CouiGradientBlur /
            // profile-card entry. Target height is capped
            // by window height so landscape/small-window/
            // tablet ratios never overflow the card.
            final int full = Math.min(dp(360),
                    (int) (getResources().getDisplayMetrics()
                            .heightPixels * 0.45f));
            final int from = logWrap.getVisibility() == View.VISIBLE
                    ? Math.max(0, logWrap.getLayoutParams().height) : 0;
            final int to = open ? 0 : full;
            if (logAnim != null) logAnim.cancel();
            logWrap.setVisibility(View.VISIBLE);
            if (klcouimotion.reducedMotion(
                    klemerg.this)) {
                android.view.ViewGroup.LayoutParams lp3 =
                        logWrap.getLayoutParams();
                lp3.height = to;
                logWrap.setLayoutParams(lp3);
                logScroll.setAlpha(1f);
                klcouimotion.clearBlur(logScroll);
                if (open)
                    logWrap.setVisibility(View.GONE);
                return;
            }
            logAnim = android.animation.ValueAnimator
                    .ofFloat(0f, 1f);
            // Shared COUI durations/curves: expand on
            // the enter curve, collapse its exact
            // reverse on the exit curve. (Height cap
            // above is why this is not klcouimotion
            // .expand(): that morphs to full wrap
            // height with no cap -- shared-layer gap
            // reported to worker 1.)
            logAnim.setDuration(open
                    ? klcouimotion.DUR_COLLAPSE_MS
                    : klcouimotion.DUR_EXPAND_MS);
            logAnim.setInterpolator(open
                    ? klcouimotion.exitInterpolator()
                    : klcouimotion.enterInterpolator());
            logAnim.addUpdateListener(new android.animation
                    .ValueAnimator.AnimatorUpdateListener() {
                public void onAnimationUpdate(
                        android.animation.ValueAnimator a) {
                    float f = ((Float) a.getAnimatedValue())
                            .floatValue();
                    android.view.ViewGroup.LayoutParams lp2 =
                            logWrap.getLayoutParams();
                    lp2.height = (int) (from + (to - from) * f);
                    logWrap.setLayoutParams(lp2);
                    logScroll.setAlpha(open ? 1f - f : f);
                    klcouimotion.setBlur(logScroll,
                            18f * (open ? f : 1f - f));
                    if (f >= 1f) {
                        klcouimotion.clearBlur(logScroll);
                        logScroll.setAlpha(1f);
                        if (open)
                            logWrap.setVisibility(View.GONE);
                    }
                }
            });
            logAnim.start();
        }});
        root.addView(logCard);
        ScrollView sv = new ScrollView(this); sv.addView(root);
        sv.setBackgroundColor(klcouiui.bg(dark));
        // Feather blur top/bottom over the scroll area
        // (job54 task135: blur only, no white base, no
        // white sheen overlay, transparent at the very
        // top/bottom, non-clickable).
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(klcouiui.bg(dark));
        frame.addView(sv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        float dens2 = getResources()
                .getDisplayMetrics().density;
        klcouiui.addFeather(frame, dark, dens2);
        setContentView(frame);
        final Activity self = this;
        bUpdate.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (latestUrl == null || latestUrl.length() == 0) { setStatus("版本信息还没获取到，请稍候或检查网络"); return; }
            if (latestCode <= curCode) { setStatus("已是最新测试版（" + latestName + "），请等待管理员修复，或回退到旧版"); return; }
            setDownloadButtonsEnabled(false);
            klguard.clearPending(self);
            klnet.downloadInstall(self, latestUrl, latestSha, downloadProg());
        }});
        bPrev.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            if (prevUrl == null || prevUrl.length() == 0) { setStatus("没有可回退的 2.x 旧版/急救包记录"); return; }
            if (prevCode <= curCode) {
                // Downgrade: warn FIRST, then allow direct download of the
                // rollback package. It lands in public Download (survives
                // uninstall); user deletes the new build, then installs
                // the old rollback package from Download. Keep
                // pendingEmergency latched until then.
                final String fileName = "KLMusic-回退包-"
                    + prevName.replaceAll("[^A-Za-z0-9._-]", "_") + ".apk";
                AlertDialog downgradeDlg = (dark
                        ? new AlertDialog.Builder(self,
                        android.R.style.Theme_Material_Dialog_Alert)
                      : new AlertDialog.Builder(self))
                    .setTitle("需要安装回退包")
                    .setMessage("当前新版 " + curName + " (" + curCode + ") 异常，"
                        + "需要安装回退包 " + prevName + " (" + prevCode + ") 恢复。\n\n"
                        + "回退包版本号低于当前版，系统不允许降级覆盖安装。\n"
                        + "回退包将直接下载到手机 Download 文件夹；下载完成后，"
                        + "请先删除（卸载）当前新版，再到 Download 文件夹安装旧版回退包。\n\n"
                        + "注意：卸载会清除本地数据，账号需重新登录，本地歌单/缓存可能丢失。")
                    .setPositiveButton("直接下载回退包", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int which) {
                            setDownloadButtonsEnabled(false);
                            klnet.downloadToDownloads(self, prevUrl, prevSha, fileName,
                                downloadProg());
                        }
                    })
                    .setNegativeButton("取消", null)
                    .create();
                // Symmetric COUI dialog window
                // animation (in-package
                // CouiDialogAnimation.Center style:
                // enter scale 0.8->1 + fade on the
                // COUI curve, exit its reverse; no
                // Compose dependency).
                try {
                    int animStyle = getResources()
                            .getIdentifier(
                            "CouiDialogAnimation.Center",
                            "style", getPackageName());
                    if (animStyle == 0)
                        animStyle = getResources()
                                .getIdentifier(
                                "CouiDialogAnimation_Center",
                                "style",
                                getPackageName());
                    if (animStyle != 0
                            && downgradeDlg.getWindow()
                                    != null)
                        downgradeDlg.getWindow()
                                .setWindowAnimations(
                                        animStyle);
                } catch (Throwable ignored) {}
                downgradeDlg.show();
                // Feather blur over the dialog message
                // scroll area (job54 task135 rework,
                // severe 3): blur only, no white base,
                // transparent at the very top/bottom,
                // resident buttons outside band bounds.
                klcouiui.addFeatherToDialog(
                        downgradeDlg, dark);
                return;
            }
            setDownloadButtonsEnabled(false);
            klguard.clearPending(self);
            klnet.downloadInstall(self, prevUrl, prevSha, downloadProg());
        }});
        bTry.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            klguard.reset(self);
            try {
                Intent i = new Intent(self, Class.forName("com.klmusic.app.MainActivity"));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                self.startActivity(i);
            } catch (Throwable t) {}
            self.finish();
            try { klcouimotion.exitTransition(self); }
            catch (Throwable t) {}
        }});
        bRescue.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            setDownloadButtonsEnabled(false);
            klnet.downloadInstall(self, "/apk/rescue-app.apk", "", downloadProg());
        }});
        new Thread(new Runnable() { public void run() {
            try {
                // Update path: beta channel (fixes land on beta first).
                JSONObject latest = new JSONObject(klnet.fetch("/api/update/latest?channel=beta"))
                    .optJSONObject("latest");
                if (latest != null) {
                    latestName = latest.optString("versionName");
                    latestCode = effCode(latest);
                    latestUrl = latest.optString("url");
                    latestSha = latest.optString("sha256");
                }
                // Rollback path: old 2.x stable builds from history.
                // Unfiltered history: rollback candidates include the
                // channel=rescue package (2.5.3-rescue/20900) as well as
                // old stable builds; filtered below.
                JSONArray hist = new JSONObject(klnet.fetch("/api/update/history"))
                    .optJSONArray("history");
                // Selection: stable channel only, 2.x, not current, skip 2.5.4
                // (known settings-crash build). Prefer an installable package
                // (code > current, e.g. an old build repacked with a higher
                // code), highest such code; otherwise the highest-code old
                // stable below current (e.g. 2.5.3) with a downgrade warning.
                int bestInstallable = 0, bestOld = 0;
                String instName = null, instUrl = null, instSha = null;
                String oldName = null, oldUrl = null, oldSha = null;
                if (hist != null) for (int i = 0; i < hist.length(); i++) {
                    JSONObject e = hist.optJSONObject(i);
                    if (e == null) continue;
                    String ch = e.optString("channel", "stable");
                    if (!"stable".equals(ch) && !"rescue".equals(ch)) continue;
                    String name = e.optString("versionName").trim();
                    if (!name.startsWith("2.")) continue;
                    if (name.equals(curName) || "2.5.4".equals(name)) continue;
                    String url = e.optString("url");
                    if (url == null || url.length() == 0) continue;
                    int code = effCode(e);
                    if (code <= 0 || code == curCode) continue;
                    if (code > curCode) {
                        if (code > bestInstallable) {
                            bestInstallable = code; instName = name;
                            instUrl = url; instSha = e.optString("sha256");
                        }
                    } else if (code > bestOld) {
                        bestOld = code; oldName = name;
                        oldUrl = url; oldSha = e.optString("sha256");
                    }
                }
                if (bestInstallable > 0) {
                    prevCode = bestInstallable; prevName = instName;
                    prevUrl = instUrl; prevSha = instSha;
                } else if (bestOld > 0) {
                    prevCode = bestOld; prevName = oldName;
                    prevUrl = oldUrl; prevSha = oldSha;
                }
                final String updLabel = latestName != null && latestName.length() > 0
                    ? "更新到最新测试版 " + latestName : "更新到最新测试版";
                final String prevLabel = prevName != null
                    ? "回退到旧版 " + prevName : "回退到旧版（2.x 稳定版/急救包）";
                h.post(new Runnable() { public void run() {
                    if (bUpdate != null) bUpdate.setText(updLabel);
                    if (bPrev != null) bPrev.setText(prevLabel);
                }});
                String msg = "当前版本：" + curName + " (" + curCode + ")"
                    + "\n最新测试版：" + (latestName == null || latestName.length() == 0
                        ? "暂无" : latestName + " (" + latestCode + ")")
                    + (latestCode > curCode ? "，可更新覆盖安装"
                        : latestName == null || latestName.length() == 0 ? ""
                        : "，已是最新测试版，请等待管理员修复或回退旧版")
                    + (prevUrl != null ? "\n可回退旧版：" + prevName + " (" + prevCode + "，稳定版)"
                        + (prevCode > curCode ? "，可覆盖安装"
                            : "\n注意：需要安装回退包恢复。回退包版本号低于当前版，"
                              + "系统不允许降级覆盖安装；点「回退到旧版」会先提醒，"
                              + "确认后直接下载回退包到 Download 文件夹，"
                              + "再删除当前新版、安装旧版回退包（卸载会清除本地数据）")
                        : "\n无可回退的 2.x 旧版/急救包记录");
                setStatus(msg);
            } catch (Throwable t) {
                setStatus("获取版本信息失败：" + t + "\n请检查网络后重开软件");
            }
        }}).start();
    }
    protected void onDestroy() {
        destroyed = true;
        h.removeCallbacksAndMessages(null);
        if (isFinishing()) klguard.pageExited(this);
        super.onDestroy();
    }
}
