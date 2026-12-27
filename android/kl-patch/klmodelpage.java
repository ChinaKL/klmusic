// NOTE: no package decl on purpose -- compiled in root package
// (needs bp/klcompose/klcoubtn root classes), smali descriptor
// renamed to com.klmusic.app.klmodelpage at injection (patch_3003).
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Word-alignment model page (3.0.3 item 37, 3.0.11 rework).
 *  Buttons are real COUI DialogButtons (A版 via klcoubtn),
 *  pinned to the page bottom; intro scrolls on top. Title/
 *  message/status are plain TextViews -- COUI Dialog has no
 *  proven standalone call shape in this tree (stated blocker,
 *  not claimed as COUI). Status/space poll klword realtime;
 *  download/delete/redownload act on the model+runtime
 *  packs. 3.0.14: engine wired; status shows real state
 *  (not downloaded / downloading / computing / cached). */
public final class klmodelpage extends bp {
    private boolean done = false;
    private TextView status;
    private TextView detail;
    private long lastBytes = -1L;
    private long lastBytesAt = 0L;
    private int lastState = -1;
    private LinearLayout rootView;
    private boolean darkMode;
    private float density;
    private android.view.View progView;
    private android.view.View cancelDlView;
    private klcompose primaryView;
    private int primaryState = -1;
    private int revealState = -1;
    private android.os.Handler handler;
    private Runnable poll;
    private boolean morphing = false;

    private static Object wordCall(String name) {
        try {
            return Class.forName("klword").getMethod(name).invoke(null);
        } catch (Throwable t) { return null; }
    }
    private int state() {
        Object v = wordCall("modelState");
        return v instanceof Number ? ((Number) v).intValue() : 0;
    }
    private String statusText() {
        int st = state();
        Object pct = wordCall("modelPct");
        Object bytes = wordCall("modelBytesOnDisk");
        double mb = bytes instanceof Number
                ? ((Number) bytes).longValue() / 1048576.0 : 0;
        if (st == 1) return "状态：下载中 "
                + (pct instanceof Number ? ((Number) pct).intValue() : 0)
                + "%（已占用 " + String.format("%.1f", mb) + " MB）";
        if (st == 2 && !Boolean.TRUE.equals(
                wordCall("engineVerified"))) {
            Object err0 = wordCall("lastError");
            String e0 = err0 == null ? "" : err0.toString();
            Object dg0 = wordCall("diag");
            return "状态：模型已下载，引擎启用中"
                    + (e0.isEmpty() ? "" : "：" + e0)
                    + "\n最近计算：" + (dg0 == null ? ""
                            : dg0.toString());
        }
        if (st == 2) {
            Object busy = wordCall("alignBusy");
            Object cached = wordCall("cachedCount");
            int n = cached instanceof Number
                    ? ((Number) cached).intValue() : 0;
            Object dg = wordCall("diag");
            String diagText = dg == null ? "" : dg.toString();
            if (Boolean.TRUE.equals(busy))
                return "状态：引擎已接入，正在实时计算逐字对齐"
                        + "（不缓存）\n" + diagText;
            return "状态：引擎已接入，占用 "
                    + String.format("%.1f", mb)
                    + " MB，逐字结果不缓存、每次实时计算\n最近计算："
                    + diagText;
        }
        Object err = wordCall("lastError");
        String errText = err == null ? "" : err.toString();
        if (st == 2 && !Boolean.TRUE.equals(
                wordCall("engineVerified")))
            return "状态：模型已下载，引擎启用中"
                    + (errText.isEmpty() ? "" : "：" + errText);
        if (st == 3) return "状态：下载失败，可重新下载"
                + (errText.isEmpty() ? "" : "：" + errText);
        if (!errText.isEmpty() && st != 1)
            return "状态：未启用：" + errText;
        return "状态：未下载（只中文约41MB，八大语言基础包约88MB）";
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean dark = com.klmusic.app.kltheme.isDark(this);
        com.klmusic.app.kltheme.applyWindow(this, dark);
        float dp = getResources().getDisplayMetrics().density;
        darkMode = dark;
        density = dp;
        LinearLayout root = new LinearLayout(this);
        rootView = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(dark ? Color.rgb(18, 18, 20)
                                     : Color.rgb(242, 243, 245));
        // Full-ratio: shared breakpoints drive page
        // padding (compact/medium/expanded, short
        // landscape windows shrink vertical chrome).
        int padH = (int) (klresponsive.pagePadH() * dp);
        int padV = (int) ((klresponsive.isShortWindow()
                ? 12 : 20) * dp);
        int gap = (int) (12 * dp);
        root.setPadding(padH, padV, padH, padV);
        int titleColor = dark ? Color.WHITE : Color.rgb(20, 20, 20);
        int bodyColor = dark ? Color.rgb(200, 200, 200)
                             : Color.rgb(60, 60, 60);

        // Top bar: circular COUI close ball top-left, title
        // centered, equal spacer right. No bottom close.
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        klcompose closeBall = new klcompose(this);
        closeBall.setParentCompositionContext(null);
        closeBall.setContent(new klcoubtn("✕", false, dark,
                new ee0() {
            public Object invoke() {
                closePage();
                return tf2.a;
            }
        }));
        int ball = (int) (52 * dp);
        topRow.addView(closeBall, new LinearLayout.LayoutParams(
                ball, ball));
        TextView title = new TextView(this);
        title.setText("模型管理");
        title.setTextSize(20);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setTextColor(titleColor);
        title.setGravity(Gravity.CENTER);
        topRow.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        android.view.View spacer = new android.view.View(this);
        topRow.addView(spacer, new LinearLayout.LayoutParams(
                ball, ball));
        root.addView(topRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        android.widget.ScrollView scroll =
                new android.widget.ScrollView(this);
        LinearLayout intro = new LinearLayout(this);
        intro.setOrientation(LinearLayout.VERTICAL);
        intro.setPadding(0, gap, 0, gap);

        // Status card: status line + (downloading only)
        // COUI progress bar + pct/MB/speed detail.
        LinearLayout statusCard =
                klcouiui.statusCard(this, dark, dp);
        status = new TextView(this);
        status.setText(statusText());
        status.setTextSize(16);
        status.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        status.setTextColor(Color.rgb(10, 132, 255));
        status.setGravity(Gravity.CENTER);
        statusCard.addView(status);
        klcompose prog = new klcompose(this);
        progView = prog;
        prog.setParentCompositionContext(null);
        try {
            Class<?> pc = Class.forName("klmodelprog");
            Object lambda = pc.getConstructor(boolean.class)
                    .newInstance(Boolean.valueOf(dark));
            prog.setContent((te0) lambda);
        } catch (Throwable ignored) {}
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        pp.topMargin = gap;
        statusCard.addView(prog, pp);
        detail = new TextView(this);
        detail.setTextSize(14);
        detail.setTextColor(bodyColor);
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(0, (int) (8 * dp), 0, 0);
        statusCard.addView(detail);
        intro.addView(statusCard);

        // Mode section.
        intro.addView(sectionTitle("逐字对齐模式", titleColor, dp));
        String curMode = getSharedPreferences("kllyralign", 0)
                .getString("mode", "background");
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        klcompose pri = new klcompose(this);
        pri.setParentCompositionContext(null);
        pri.setContent(new klcoubtn("优先运行",
                "priority".equals(curMode), dark, new ee0() {
            public Object invoke() { setMode("priority"); return tf2.a; }
        }));
        modeRow.addView(pri, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        klcompose bg = new klcompose(this);
        bg.setParentCompositionContext(null);
        bg.setContent(new klcoubtn("后台运行",
                !"priority".equals(curMode), dark, new ee0() {
            public Object invoke() { setMode("background"); return tf2.a; }
        }));
        LinearLayout.LayoutParams bgp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bgp.leftMargin = gap;
        modeRow.addView(bg, bgp);
        intro.addView(modeRow);

        // Model choice (3.0.35): Chinese only vs
        // all-language, same A版 button row as mode.
        intro.addView(sectionTitle("逐字模型选择", titleColor, dp));
        String curChoice = getSharedPreferences("kllyralign", 0)
                .getString("modelChoice", "zh");
        LinearLayout choiceRow = new LinearLayout(this);
        choiceRow.setOrientation(LinearLayout.HORIZONTAL);
        klcompose zhBtn = new klcompose(this);
        zhBtn.setParentCompositionContext(null);
        zhBtn.setContent(new klcoubtn("只中文模型",
                !"all".equals(curChoice), dark, new ee0() {
            public Object invoke() {
                setModelChoice("zh"); return tf2.a;
            }
        }));
        choiceRow.addView(zhBtn, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        klcompose allBtn = new klcompose(this);
        allBtn.setParentCompositionContext(null);
        allBtn.setContent(new klcoubtn("八大语言模型",
                "all".equals(curChoice), dark, new ee0() {
            public Object invoke() {
                setModelChoice("all"); return tf2.a;
            }
        }));
        LinearLayout.LayoutParams abp =
                new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        abp.leftMargin = gap;
        choiceRow.addView(allBtn, abp);
        intro.addView(choiceRow);
        TextView choiceNote = new TextView(this);
        choiceNote.setText("只中文约41MB。八大语言：中文、英文、"
                + "日文、韩文、法文、德文、西班牙文、俄文。"
                + "基础包约88MB（中文大模型+英文模型）；其余六种"
                + "每种约31-49MB，第一次听该语言的歌时才按需下载，"
                + "八种全下约360MB。日文以假名歌词为准，汉字多"
                + "的行可能先用估算高亮。逐字结果不缓存、"
                + "每次实时计算。");
        choiceNote.setTextSize(13);
        choiceNote.setTextColor(bodyColor);
        choiceNote.setPadding(0, (int) (8 * dp), 0, 0);
        intro.addView(choiceNote);

        // Intro: grouped cards with small headings.
        intro.addView(sectionTitle("逐字模型介绍", titleColor, dp));
        intro.addView(klcouiui.expandCard(this, dark, dp,
                "这是什么",
                "手机端逐字对齐模型加引擎，单独下载，只下一次，"
                + "存在手机里、不占安装包，下载后校验完整性。"));
        intro.addView(klcouiui.expandCard(this, dark, dp,
                "能做什么",
                "听歌时在手机本地把歌词和演唱进度逐字对齐，"
                + "读到哪个字就高亮哪个字；逐字结果不缓存，"
                + "每次听歌实时计算、边算边读。"));
        intro.addView(klcouiui.expandCard(this, dark, dp,
                "优先运行 / 后台运行",
                "优先运行：切到优先后立即开始下载，之后听歌优先对齐，"
                + "效果来得快，但更费电。后台运行：开播即整首限速预计算，"
                + "当前行优先、不抢播放，省电些。"));
        intro.addView(klcouiui.expandCard(this, dark, dp,
                "流量与电量",
                "下载流量较大，建议在 WiFi 下下载；"
                + "对齐计算在手机本地完成，不上传你的歌曲和歌单。"));
        intro.addView(klcouiui.expandCard(this, dark, dp,
                "当前状态说明",
                "逐字对齐引擎已接入：下载完成后自动启用，"
                + "听歌时在本地实时计算逐字时间，不缓存结果；"
                + "还没算完的歌先用估算高亮，算完无缝切换。"));
        scroll.addView(intro);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom button area, state-driven visibility.
        klcompose ok = new klcompose(this);
        primaryView = ok;
        ok.setParentCompositionContext(null);
        ok.setContent(new klcoubtn("下载", true, dark, new ee0() {
            public Object invoke() { return tf2.a; }
        }));
        root.addView(ok, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        klcompose cancelDl = new klcompose(this);
        cancelDlView = cancelDl;
        cancelDl.setParentCompositionContext(null);
        cancelDl.setContent(new klcoubtn("取消下载", false, dark,
                new ee0() {
            public Object invoke() {
                if (state() == 1) {
                    wordCall("cancelModel");
                    Toast.makeText(klmodelpage.this,
                        "正在取消下载", Toast.LENGTH_SHORT).show();
                }
                return tf2.a;
            }
        }));
        LinearLayout.LayoutParams cdp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cdp.topMargin = gap;
        root.addView(cancelDl, cdp);

        klcompose del = new klcompose(this);
        del.setParentCompositionContext(null);
        try {
            Class<?> dc = Class.forName("klmodeldelbtn");
            Object lambda = dc.getConstructor(boolean.class, ee0.class)
                    .newInstance(Boolean.valueOf(dark), new ee0() {
                public Object invoke() {
                    if (state() == 1) {
                        Toast.makeText(klmodelpage.this,
                            "模型下载中，先取消下载再删除",
                            Toast.LENGTH_SHORT).show();
                    } else if (state() != 2) {
                        Toast.makeText(klmodelpage.this,
                            "逐字模型未下载，无需删除",
                            Toast.LENGTH_SHORT).show();
                    } else {
                        showDeleteConfirm();
                    }
                    return tf2.a;
                }
            });
            del.setContent((te0) lambda);
        } catch (Throwable ignored) {}
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = gap;
        root.addView(del, dlp);

        android.widget.FrameLayout host = new android.widget.FrameLayout(this);
        android.widget.FrameLayout.LayoutParams rootLp =
                new android.widget.FrameLayout.LayoutParams(-1, -1);
        if (klresponsive.breakpoint() > 0) {
            // Medium/expanded: cap + centre the content
            // column instead of stretching cards and
            // buttons across a tablet/foldable window.
            rootLp.width = (int) (klresponsive
                    .contentMaxWidthDp() * dp);
            rootLp.gravity = Gravity.CENTER_HORIZONTAL;
        }
        host.addView(root, rootLp);
        klcouiui.addFeather(host, dark, dp);
        setContentView(host);
        // Recreate (mode/model switch, delete-cancel,
        // rotation): content morphs in on the COUI
        // enter curve with blur, never a hard cut.
        if (b != null) morphIn(root);

        handler = new android.os.Handler(android.os.Looper.getMainLooper());
        poll = new Runnable() {
            public void run() {
                int st = state();
                applyState(st);
                if (status != null) status.setText(statusText());
                if (detail != null) {
                    Object pct = wordCall("modelPct");
                    Object bytes = wordCall("modelBytesOnDisk");
                    long by = bytes instanceof Number
                            ? ((Number) bytes).longValue() : 0L;
                    long now = System.currentTimeMillis();
                    String speed = "";
                    if (st == 1 && lastBytes >= 0 && now > lastBytesAt) {
                        double bps = (by - lastBytes) * 1000.0
                                / (now - lastBytesAt);
                        if (bps < 0) bps = 0;
                        speed = " · " + String.format("%.2f", bps / 1048576.0)
                                + " MB/s";
                    }
                    lastBytes = by; lastBytesAt = now;
                    int pc = pct instanceof Number
                            ? ((Number) pct).intValue() : 0;
                    if (st == 2) pc = 100;
                    Object tot = wordCall("modelTotalBytes");
                    double totMb = tot instanceof Number
                            ? ((Number) tot).longValue() / 1048576.0
                            : 41.1;
                    detail.setText(pc + "% · "
                            + String.format("%.1f", by / 1048576.0)
                            + " / " + String.format("%.1f", totMb)
                            + " MB" + speed);
                }
                if (st == 2 && lastState == 1) {
                    Toast.makeText(klmodelpage.this,
                        "逐字模型下载完成，校验通过",
                        Toast.LENGTH_LONG).show();
                }
                lastState = st;
                handler.postDelayed(this, 500L);
            }
        };
        applyState(state());
        // Check once on open (3.0.12): complete model shows
        // no download UI; incomplete or missing starts the
        // download right away (progress + cancel appear).
        int stOpen = state();
        if (stOpen == 2) {
            // Files present is not enabled: prove it (load
            // .so + construct aligner) every open until
            // verified, and kick the current song.
            wordCall("verifyEngineAsync");
            wordCall("kick");
        }
        if (stOpen == 0 || stOpen == 3) {
            try {
                Class.forName("klword").getMethod("downloadModel",
                        android.content.Context.class)
                 .invoke(null, this);
                Toast.makeText(this,
                    "逐字模型不完整，开始下载",
                    Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {}
        }
        handler.postDelayed(poll, 500L);
    }


    private TextView sectionTitle(String t, int color, float dp) {
        return klcouiui.section(this, t, darkMode, dp);
    }
    /** State-driven visibility (3.0.12): progress bar,
     *  pct/detail line and cancel-download only while
     *  downloading; downloaded shows status/mode/intro/
     *  redownload/delete/close only; not-downloaded shows
     *  the download button. Primary label follows state. */
    private void applyState(int st) {
        if (st != revealState) {
            // Download controls expand in AND collapse
            // out on the shared COUI morph (height +
            // alpha + rise, reversible mid-flight) with
            // synced blur; the old code hard-cut to GONE
            // on close and only animated the reveal.
            // Guarded by revealState so the 500ms poll
            // never restarts a running morph.
            boolean show = st == 1;
            android.view.View[] vs = {progView, detail,
                    cancelDlView};
            for (android.view.View v : vs) {
                if (v == null) continue;
                klcouiui.blurCompanion(v, show, density);
                if (show) klcouimotion.expand(v);
                else klcouimotion.collapse(v);
            }
        }
        if (primaryView != null && st != primaryState) {
            primaryState = st;
            // Label/state swap pops on the COUI curve
            // instead of jumping between 下载/下载中/重新下载.
            primaryView.setAlpha(0.35f);
            primaryView.animate().alpha(1f)
                    .setDuration(klcouimotion.DUR_POP_MS)
                    .setInterpolator(klcouimotion
                            .enterInterpolator()).start();
            final String label = st == 2 ? "重新下载"
                    : st == 1 ? "下载中" : "下载";
            primaryView.setContent(new klcoubtn(label, true,
                    darkMode, new ee0() {
                public Object invoke() {
                    try {
                        int cur = state();
                        if (cur == 1) {
                            Toast.makeText(klmodelpage.this,
                                statusText(), Toast.LENGTH_SHORT).show();
                            return tf2.a;
                        }
                        if (cur == 2) wordCall("deleteModel");
                        Class.forName("klword").getMethod(
                                "downloadModel",
                                android.content.Context.class)
                         .invoke(null, klmodelpage.this);
                        Toast.makeText(klmodelpage.this,
                            "开始下载逐字模型",
                            Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {}
                    return tf2.a;
                }
            }));
        }
        revealState = st;
    }

    /** COUI-button confirm step (page-internal, buttons
     *  pinned bottom): delete model + cached word results. */
    /** Page-content morph-in (recreate / confirm swap):
     *  rise + fade + slight scale + blur deep->shallow
     *  on the shared COUI enter curve/duration. */
    private void morphIn(final android.view.View v) {
        if (v == null) return;
        if (klcouimotion.reducedMotion(this)) {
            v.setAlpha(1f); v.setTranslationY(0f);
            v.setScaleX(1f); v.setScaleY(1f);
            klcouimotion.clearBlur(v);
            return;
        }
        v.setAlpha(0f);
        v.setTranslationY(18f * density);
        v.setScaleX(0.985f); v.setScaleY(0.985f);
        v.animate().alpha(1f).translationY(0f)
                .scaleX(1f).scaleY(1f)
                .setDuration(klcouimotion.DUR_PAGE_MS)
                .setInterpolator(klcouimotion
                        .enterInterpolator())
                .setUpdateListener(new android.animation
                        .ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        klcouimotion.setBlur(v,
                                16f * density
                                * (1f - v.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        klcouimotion.clearBlur(v);
                    }
                }).start();
    }

    /** Reverse of morphIn, then run next (content swap
     *  or recreate): closing half of the one-shot, so
     *  no state switch is a hard cut. */
    private void morphOutThen(final Runnable next) {
        if (morphing) return;
        if (rootView == null
                || klcouimotion.reducedMotion(this)) {
            next.run();
            return;
        }
        morphing = true;
        final android.view.View v = rootView;
        v.animate().alpha(0f)
                .translationY(12f * density)
                .scaleX(0.99f).scaleY(0.99f)
                .setDuration(klcouimotion.DUR_POP_MS)
                .setInterpolator(klcouimotion
                        .exitInterpolator())
                .setUpdateListener(new android.animation
                        .ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        klcouimotion.setBlur(v,
                                16f * density
                                * (1f - v.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        morphing = false;
                        klcouimotion.clearBlur(v);
                        next.run();
                    }
                }).start();
    }

    /** Close with the shared COUI exit transition
     *  (reverse of the page enter), not a hard finish. */
    private void closePage() {
        if (done) return;
        done = true;
        klcouimotion.exitTransition(this);
        finish();
    }

    private void showDeleteConfirm() {
        if (handler != null && poll != null)
            handler.removeCallbacks(poll);
        morphOutThen(new Runnable() {
            public void run() { buildDeleteConfirm(); }
        });
    }
    private void buildDeleteConfirm() {
        int pad = (int) (24 * density);
        rootView.removeAllViews();
        TextView title = new TextView(this);
        title.setText("删除逐字模型？");
        title.setTextSize(20);
        title.setTextColor(darkMode ? Color.WHITE
                : Color.rgb(20, 20, 20));
        title.setGravity(Gravity.CENTER);
        TextView msg = new TextView(this);
        msg.setText("将删除已下载的逐字模型和引擎，"
                + "状态变为未下载。之后可重新下载。");
        msg.setTextSize(15);
        msg.setTextColor(darkMode ? Color.rgb(200, 200, 200)
                : Color.rgb(60, 60, 60));
        msg.setPadding(0, pad, 0, pad);
        android.widget.ScrollView scroll =
                new android.widget.ScrollView(this);
        LinearLayout intro = new LinearLayout(this);
        intro.setOrientation(LinearLayout.VERTICAL);
        intro.addView(title);
        intro.addView(msg);
        scroll.addView(intro);
        rootView.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        klcompose confirm = new klcompose(this);
        confirm.setParentCompositionContext(null);
        try {
            Class<?> dc = Class.forName("klmodeldelbtn");
            Object lambda = dc.getConstructor(boolean.class, ee0.class)
                    .newInstance(Boolean.valueOf(darkMode), new ee0() {
                public Object invoke() {
                    Object r = wordCall("deleteModel");
                    wordCall("clearWordCache");
                    Toast.makeText(klmodelpage.this,
                        Boolean.TRUE.equals(r)
                            ? "逐字模型已删除"
                            : "删除失败",
                        Toast.LENGTH_SHORT).show();
                    closePage();
                    return tf2.a;
                }
            });
            confirm.setContent((te0) lambda);
        } catch (Throwable ignored) {}
        rootView.addView(confirm, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        klcompose back = new klcompose(this);
        back.setParentCompositionContext(null);
        back.setContent(new klcoubtn("取消", false, darkMode, new ee0() {
            public Object invoke() {
                morphOutThen(new Runnable() {
                    public void run() { recreate(); }
                });
                return tf2.a;
            }
        }));
        LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp2.topMargin = (int) (12 * density);
        rootView.addView(back, bp2);
        morphIn(rootView);
    }

    private void setModelChoice(String choice) {
        try {
            Class.forName("klword").getMethod("setModelChoice",
                    String.class).invoke(null, choice);
        } catch (Throwable ignored) {}
        Toast.makeText(this, "逐字模型已切换："
                + ("all".equals(choice)
                        ? "八大语言模型" : "只中文模型"),
                Toast.LENGTH_SHORT).show();
        if (state() == 0 || state() == 3) {
            try {
                Class.forName("klword").getMethod("downloadModel",
                        android.content.Context.class)
                 .invoke(null, this);
            } catch (Throwable ignored) {}
        } else {
            wordCall("verifyEngineAsync");
            wordCall("kick");
        }
        morphOutThen(new Runnable() {
            public void run() { recreate(); }
        });
    }

    private void setMode(String mode) {
        getSharedPreferences("kllyralign", 0).edit()
                .putString("mode", mode).commit();
        try {
            Class.forName("kllyrmenu").getMethod("bumpModelTick")
                    .invoke(null);
        } catch (Throwable ignored) {}
        Toast.makeText(this, "逐字对齐模式已切换："
                + ("priority".equals(mode) ? "优先运行" : "后台运行"),
                Toast.LENGTH_SHORT).show();
        // First switch to priority with no model launches
        // the download right away (guide rule unchanged).
        if ("priority".equals(mode)) wordCall("kick");
        if ("priority".equals(mode) && state() == 0) {
            try {
                Class.forName("klword").getMethod("downloadModel",
                        android.content.Context.class)
                 .invoke(null, this);
            } catch (Throwable ignored) {}
        }
        morphOutThen(new Runnable() {
            public void run() { recreate(); }
        });
    }

    @Override public void onBackPressed() {
        // Closing during download keeps it running in the
        // background; settings rows show realtime progress.
        if (state() == 1) {
            Toast.makeText(this,
                "逐字模型后台下载中，设置页可看进度",
                Toast.LENGTH_LONG).show();
        }
        closePage();
    }

    @Override protected void onDestroy() {
        if (handler != null && poll != null)
            handler.removeCallbacks(poll);
        super.onDestroy();
    }
}
