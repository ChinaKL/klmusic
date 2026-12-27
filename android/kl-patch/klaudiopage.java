// NOTE: no package decl on purpose -- compiled in root
// package (needs bp/klcompose/klcoubtn/klcouslider root
// classes), descriptor renamed to
// com.klmusic.app.klaudiopage at injection.
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Audio enhancement settings page, COUI B版 (3.0.104, 无凝光):
 *  sliders are the real COUI Slider (native COUI +
 *  built-in press/drag motion) and toggles are real
 *  COUI DialogButtons (material凝光) via klcoubtn,
 *  hosted in klcompose under this bp, same proven
 *  call shapes as kloffset. Labels are plain
 *  TextViews with explicit dark-mode colours. */
public final class klaudiopage extends bp {
    private TextView statusView;
    private EqView eqView;
    private LinearLayout presetBox;
    private boolean dark;
    private float dp;
    private boolean modelOnly;
    private boolean errorShown;
    private LinearLayout modelRoot;
    private boolean modelMorphing = false;
    private boolean modelRecreated = false;
    private String page; // fx | quality
    private String tab = "均衡";

    private TextView label(String s, int color, float size) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextColor(color); t.setTextSize(size);
        return t;
    }

    private void slider(LinearLayout root, final String name,
            final String key, int def, int color) {
        final TextView t = label(name + "：" + klaudio.get(this, key, def),
                color, 15);
        root.addView(t);
        final vd1 state = cw.V(Float.valueOf(
                klaudio.get(this, key, def) / 100f));
        klcompose slider = new klcompose(this);
        slider.setParentCompositionContext(null);
        slider.setContent(new klcouslider(state, new pe0() {
            public Object invoke(Object o) {
                if (!klaudio.master(klaudiopage.this)) return tf2.a;
                float v = o instanceof Number
                        ? ((Number) o).floatValue() : 0f;
                int p = Math.round(v * 100f);
                if (p < 0) p = 0;
                if (p > 100) p = 100;
                t.setText(name + "：" + p);
                klaudio.put(klaudiopage.this, key, p);
                return tf2.a;
            }
        }, new ee0() {
            public Object invoke() { return tf2.a; }
        }, dark));
        root.addView(slider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (int) (56 * dp)));
    }

    private klcompose toggleBtn(String text, boolean primary,
            final ee0 action) {
        // 3.0.105 fix (104 音效增强按钮点不了): klcoubtnb was
        // never device-proven; use klchatbtn B版 (material=false,
        // same DialogButton shape, device-proven in chat).
        // Host gets explicit height + clickable fallback with
        // 400ms dedupe so a tap can neither fall through a
        // zero-height compose host nor double-fire a toggle.
        final long[] last = {0L};
        final ee0 guarded = new ee0() {
            public Object invoke() {
                long now = System.currentTimeMillis();
                if (now - last[0] < 400L) return tf2.a;
                last[0] = now;
                return action.invoke();
            }
        };
        klcompose c = new klcompose(this);
        c.setParentCompositionContext(null);
        c.setContent(new klchatbtn(text, primary, dark, false, 52,
                guarded));
        c.setClickable(true);
        c.setFocusable(true);
        c.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { guarded.invoke(); }
        });
        float d = getResources().getDisplayMetrics().density;
        c.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (int) (56 * d)));
        return c;
    }

    /** Top bar shared by 音效/音质 pages, same chrome
     *  as klmodelpage and the modelOnly page: circular
     *  COUI close ball left, centred bold 20sp title,
     *  equal spacer right (file-manager example page
     *  hierarchy). Close finishes this page. */
    private LinearLayout topBar(String titleText,
            int titleColor) {
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        klcompose closeBall = new klcompose(this);
        closeBall.setParentCompositionContext(null);
        closeBall.setContent(new klchatbtn("\u2715", false,
                dark, false, 52, new ee0() {
            public Object invoke() { finish(); return tf2.a; }
        }));
        int ball = (int) (52 * dp);
        topRow.addView(closeBall, new LinearLayout.LayoutParams(
                ball, ball));
        TextView title = label(titleText, titleColor, 20);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        topRow.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        android.view.View spacer = new android.view.View(this);
        topRow.addView(spacer, new LinearLayout.LayoutParams(
                ball, ball));
        return topRow;
    }
    /** Assemble a page: fixed top bar over a scrolling
     *  content column, page padding from the shared
     *  responsive breakpoints, feather wrap on top.
     *  Same geometry as klmodelpage/modelOnly. */
    private void showPage(String titleText,
            LinearLayout content, int titleColor) {
        LinearLayout pageRoot = new LinearLayout(this);
        pageRoot.setOrientation(LinearLayout.VERTICAL);
        pageRoot.setBackgroundColor(dark
                ? Color.rgb(18, 18, 20)
                : Color.rgb(242, 243, 245));
        int padH = (int) (klresponsive.pagePadH() * dp);
        int padV = (int) ((klresponsive.isShortWindow()
                ? 12 : 20) * dp);
        int gap = (int) (12 * dp);
        pageRoot.setPadding(padH, padV, padH, padV);
        pageRoot.addView(topBar(titleText, titleColor));
        content.setPadding(0, gap, 0, gap);
        ScrollView sv = new ScrollView(this);
        sv.addView(content);
        pageRoot.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        android.widget.FrameLayout host =
                new android.widget.FrameLayout(this);
        android.widget.FrameLayout.LayoutParams rootLp =
                new android.widget.FrameLayout.LayoutParams(-1, -1);
        if (klresponsive.breakpoint() > 0) {
            rootLp.width = (int) (klresponsive
                    .contentMaxWidthDp() * dp);
            rootLp.gravity = Gravity.CENTER_HORIZONTAL;
        }
        host.addView(pageRoot, rootLp);
        klcouiui.addFeather(host, dark, dp);
        setContentView(host);
    }

    @Override protected void onCreate(Bundle b) {
        try {
            onCreateInner(b);
        } catch (Throwable t) {
            // 3.0.105: never die silently on entry; log + native
            // fallback page with working enhancement toggle.
            try { klaudio.logAudioEntryError(this, t); }
            catch (Throwable ignored) {}
            try {
                LinearLayout root = new LinearLayout(this);
                root.setOrientation(LinearLayout.VERTICAL);
                int pad = (int) (20 * getResources()
                        .getDisplayMetrics().density);
                root.setPadding(pad, pad, pad, pad);
                TextView title = new TextView(this);
                title.setText("音效页打开异常（已记录日志）");
                title.setTextSize(20);
                root.addView(title);
                TextView err = new TextView(this);
                err.setText(String.valueOf(t));
                root.addView(err);
                root.addView(toggleBtn("智能音效增强："
                        + (klaudio.master(this) ? "已启用" : "未启用"),
                        klaudio.master(this), new ee0() {
                    public Object invoke() {
                        klaudio.putMaster(klaudiopage.this,
                                !klaudio.master(klaudiopage.this));
                        recreate(); return tf2.a;
                    }
                }));
                root.addView(toggleBtn("关闭", false, new ee0() {
                    public Object invoke() {
                        finish(); return tf2.a;
                    }
                }));
                setContentView(klcouiui.featherWrap(root,
                        dark, getResources()
                        .getDisplayMetrics().density));
            } catch (Throwable ignored2) {}
        }
    }

    private void onCreateInner(Bundle b) {
        super.onCreate(b);
        klaudio.init(this);
        klaudio.applyDeviceProfile(this);
        modelOnly = getIntent() != null
                && getIntent().getBooleanExtra("modelOnly", false);
        modelRecreated = b != null;
        page = getIntent() != null
                ? getIntent().getStringExtra("page") : null;
        if (page == null) page = "fx";
        if (getIntent() != null && getIntent().getStringExtra("tab") != null)
            tab = getIntent().getStringExtra("tab");
        // Follow the in-app theme (黑色/白色/跟随系统), not
        // only the system night mode. See kltheme.
        dark = com.klmusic.app.kltheme.isDark(this);
        com.klmusic.app.kltheme.applyWindow(this, dark);
        dp = getResources().getDisplayMetrics().density;
        int titleColor = dark ? Color.WHITE : Color.rgb(20, 20, 20);
        int bodyColor = dark ? Color.rgb(200, 200, 200)
                             : Color.rgb(60, 60, 60);
        if (modelOnly) { buildModelPage(dark, dp, titleColor, bodyColor); return; }
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        if ("quality".equals(page)) {
            buildQualityPage(root, titleColor, bodyColor);
            showPage("音质设置", root, titleColor);
            return;
        }
        if ("vocal".equals(page)) {
            root.setBackgroundColor(dark
                    ? Color.rgb(18, 18, 20)
                    : Color.rgb(242, 243, 245));
            int pad = (int) (20 * dp);
            root.setPadding(pad, pad, pad, pad);
            buildVocalPage(root, titleColor, bodyColor); return;
        }
        // 音效页 (3.0.130 file-manager re-layout): tinted
        // status card first, then grouped sections/cards
        // like klmodelpage; title lives in the top bar.
        LinearLayout statusCard =
                klcouiui.statusCard(this, dark, dp);
        statusView = label("状态：" + klaudio.status(),
                Color.rgb(10, 132, 255), 16);
        statusView.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        statusView.setGravity(Gravity.CENTER);
        statusCard.addView(statusView);
        root.addView(statusCard);
        root.addView(klcouiui.section(this, "说明", dark, dp));
        root.addView(klcouiui.expandCard(this, dark, dp,
                "音效说明",
                "开源DSP实时处理：自写滤波/谐波激励/声场拓宽，"
                + "混响借鉴JamesDSP/Freeverb结构自写实现，"
                + "不用系统音效，轻微软限幅防爆音不压音量。"
                + "第三方出处：JamesDSP(GPL)/Freeverb、Equalizer、"
                + "DSRE-Mobile(MIT)、MyPlayer_Android(MIT)、"
                + "audiophile-music-player(MIT)，详见仓库README/LICENSE。"));

        // fx header card (3.0.130): master switch, then
        // file-manager nav rows with native arrows.
        root.addView(klcouiui.section(this, "音效", dark, dp));
        final LinearLayout fxHead = modelCard(dark, dp);
        boolean fx = klaudio.fxOn(this);
        fxHead.addView(toggleBtn("启用音效：" + klplayer.liveFxState(), klplayer.fxRunning() || klplayer.eqRunning(), new ee0() {
            public Object invoke() {
                klaudio.putFxOn(klaudiopage.this,
                        !klaudio.fxOn(klaudiopage.this));
                recreate(); return tf2.a;
            }
        }));
        TextView outLbl = label("当前输出：" + klaudio.outputLabel(this)
                + (fx ? "" : "\n音效未启用，系统可以使用硬件低功耗播放"),
                bodyColor, 13);
        outLbl.setPadding(0, (int)(8*dp), 0, (int)(8*dp));
        fxHead.addView(outLbl);
        fxHead.addView(klcouiui.divider(this, dark, dp));
        String[] qLabels = klaudio.qualityLabels();
        int qGlobal = klaudio.globalQuality(this);
        fxHead.addView(klcouiui.navRow(this, dark, dp,
                "音质设置",
                "全局播放音质：" + qLabels[Math.min(qGlobal,
                        qLabels.length - 1)],
                new View.OnClickListener() {
            public void onClick(View v) {
                android.content.Intent i = new android.content.Intent(
                        klaudiopage.this, klaudiopage.class);
                i.putExtra("page", "quality");
                startActivity(i);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            }
        }));
        fxHead.addView(klcouiui.divider(this, dark, dp));
        fxHead.addView(klcouiui.navRow(this, dark, dp,
                "卡拉OK · 人声分离", "人声分离在本机完成，不上传",
                new View.OnClickListener() {
            public void onClick(View v) {
                android.content.Intent i = new android.content.Intent(
                        klaudiopage.this, klaudiopage.class);
                i.putExtra("page", "vocal");
                startActivity(i);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            }
        }));
        fxHead.addView(klcouiui.divider(this, dark, dp));
        fxHead.addView(klcouiui.navRow(this, dark, dp,
                "音质提升模型", klplayer.liveNeuralState(),
                new View.OnClickListener() {
            public void onClick(View v) {
                android.content.Intent i = new android.content.Intent(
                        klaudiopage.this, klaudiopage.class);
                i.putExtra("modelOnly", true);
                startActivity(i);
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            }
        }));
        android.widget.HorizontalScrollView tabScroll =
                new android.widget.HorizontalScrollView(this);
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] tabs = {"均衡", "空间", "动态", "扬声器", "倍速", "高级"};
        for (final String tb : tabs) {
            klcompose chip = toggleBtn(tb, tb.equals(tab), new ee0() {
                public Object invoke() {
                    android.content.Intent i =
                            new android.content.Intent(
                                    klaudiopage.this, klaudiopage.class);
                    i.putExtra("page", "fx"); i.putExtra("tab", tb);
                    i.addFlags(android.content.Intent
                            .FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(i); finish(); return tf2.a;
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    (int)(92*dp), LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.setMargins((int)(4*dp), (int)(10*dp), (int)(4*dp), (int)(10*dp));
            tabRow.addView(chip, clp);
        }
        tabScroll.addView(tabRow);
        root.addView(fxHead);
        root.addView(tabScroll);
        root.addView(klcouiui.section(this, "增强与均衡",
                dark, dp));
        final LinearLayout btnBox = new LinearLayout(this);
        btnBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(btnBox);
        rebuildToggles(btnBox);
        // Mutual-exclusion UI: enhancement controls (presets +
        // sliders) only exist while enhancement is on; the
        // 10-band EQ below only while EQ is on. Neither is
        // adjustable in the other mode.
        final LinearLayout enhBox = modelCard(dark, dp);
        enhBox.setVisibility(!modelOnly && klaudio.fxOn(this) && klaudio.master(this) && ("均衡".equals(tab) || "空间".equals(tab))
                ? View.VISIBLE : View.GONE);
        root.addView(enhBox);
        TextView presetTitle = label("音效预设", titleColor, 16);
        presetTitle.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        enhBox.addView(presetTitle);
        presetBox = new LinearLayout(this);
        presetBox.setOrientation(LinearLayout.HORIZONTAL);
        enhBox.addView(presetBox);
        rebuildPresets();
        boolean eqShown = !modelOnly && klaudio.fxOn(this)
                && klaudio.eqOn(this) && "均衡".equals(tab);
        LinearLayout eqCard = modelCard(dark, dp);
        eqCard.setVisibility(eqShown
                ? View.VISIBLE : View.GONE);
        TextView eqTitle = label("十段均衡器", titleColor, 16);
        eqTitle.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        eqCard.addView(eqTitle);
        eqView = new EqView();
        eqCard.addView(eqView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (280 * dp)));
        root.addView(eqCard);
        klcompose reset = toggleBtn("恢复默认", false, new ee0() {
            public Object invoke() {
                for (int i = 0; i < 10; i++) klaudio.putBand(klaudiopage.this, i, 0);
                if (eqView != null) eqView.invalidate();
                return tf2.a;
            }
        });
        reset.setVisibility(eqShown
                ? View.VISIBLE : View.GONE);
        root.addView(reset);

        // Simplified controls: EQ / surround / reverb only.
        // Exciter/bass/loudness stay at preset values inside.
        slider(enhBox, "均衡器强度", "eq", 70, bodyColor);
        slider(enhBox, "虚拟环绕", "virt", 20, bodyColor);
        slider(enhBox, "混响", "reverb", 15, bodyColor);
        // Tab sections in their own card; 均衡/空间 are
        // served by enhBox/eqCard above, so no empty card.
        LinearLayout tabBox = modelCard(dark, dp);
        boolean tabCardShown = "动态".equals(tab)
                || "扬声器".equals(tab) || "倍速".equals(tab)
                || "高级".equals(tab);
        tabBox.setVisibility(tabCardShown
                ? View.VISIBLE : View.GONE);
        root.addView(tabBox);
        if (tabCardShown) {
            TextView tabTitle = label(tab, titleColor, 16);
            tabTitle.setTypeface(
                    android.graphics.Typeface.DEFAULT_BOLD);
            tabBox.addView(tabTitle);
        }
        if ("动态".equals(tab)) {
            slider(tabBox, "响度", "loud", 30, bodyColor);
            slider(tabBox, "谐波激励", "exciter", 40, bodyColor);
        } else if ("扬声器".equals(tab)) {
            slider(tabBox, "低频", "bass", 50, bodyColor);
            tabBox.addView(label("按当前输出设备调低频；开启高级里的"
                    + "「按设备分别保存」后切换设备自动套用。",
                    bodyColor, 13));
        } else if ("倍速".equals(tab)) {
            final TextView spLbl = label("播放速度："
                    + (klaudio.speed(this) / 100f) + "x", bodyColor, 15);
            tabBox.addView(spLbl);
            final vd1 spState = cw.V(Float.valueOf(
                    (klaudio.speed(this) - 50) / 150f));
            klcompose spSlider = new klcompose(this);
            spSlider.setParentCompositionContext(null);
            spSlider.setContent(new klcouslider(spState, new pe0() {
                public Object invoke(Object o) {
                    float v = o instanceof Number
                            ? ((Number) o).floatValue() : 0f;
                    int sp = 50 + Math.round(v * 150f);
                    sp = Math.round(sp / 5f) * 5;
                    klaudio.putSpeed(klaudiopage.this, sp);
                    spLbl.setText("播放速度：" + (sp / 100f) + "x");
                    return tf2.a;
                }
            }, new ee0() {
                public Object invoke() { return tf2.a; }
            }, dark));
            tabBox.addView(spSlider, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (int) (56 * dp)));
            int[] speeds = {50, 75, 100, 125, 150, 200};
            LinearLayout spRow = new LinearLayout(this);
            spRow.setOrientation(LinearLayout.HORIZONTAL);
            for (final int sp : speeds) {
                klcompose sb = toggleBtn((sp / 100f) + "x",
                        klaudio.speed(this) == sp, new ee0() {
                    public Object invoke() {
                        klaudio.putSpeed(klaudiopage.this, sp);
                        recreate(); return tf2.a;
                    }
                });
                spRow.addView(sb, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }
            tabBox.addView(spRow);
            tabBox.addView(label("变速不变调，播放中实时生效。",
                    bodyColor, 13));
        } else if ("高级".equals(tab)) {
            // heading is the card title above (高级)
            tabBox.addView(label("音效全部关闭或等于原声时会自动跳过处理，"
                    + "系统可以改用硬件解码，最省电。", bodyColor, 13));
            tabBox.addView(label("处理模式", bodyColor, 14));
            String[] modes = {"省电", "均衡", "高音质"};
            LinearLayout mRow = new LinearLayout(this);
            mRow.setOrientation(LinearLayout.HORIZONTAL);
            for (int mi = 0; mi < 3; mi++) {
                final int m = mi;
                klcompose mb = toggleBtn(modes[mi],
                        klaudio.procMode(this) == mi, new ee0() {
                    public Object invoke() {
                        klaudio.putProcMode(klaudiopage.this, m);
                        recreate(); return tf2.a;
                    }
                });
                mRow.addView(mb, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }
            tabBox.addView(mRow);
            tabBox.addView(label(klaudio.procMode(this) == 0
                    ? "省电：停用音质提升模型，过载更早降级"
                    : klaudio.procMode(this) == 2
                    ? "高音质：处理全开，过载更晚降级"
                    : "音质和耗电平衡，推荐使用", bodyColor, 13));
            boolean pd = klaudio.perDevice(this);
            tabBox.addView(toggleBtn("按设备分别保存：" + (pd ? "已启用" : "未启用"),
                    pd, new ee0() {
                public Object invoke() {
                    boolean now = !klaudio.perDevice(klaudiopage.this);
                    klaudio.putPerDevice(klaudiopage.this, now);
                    if (now) klaudio.saveDeviceProfile(klaudiopage.this);
                    recreate(); return tf2.a;
                }
            }));
            tabBox.addView(label("USB 独占：本机暂无 USB 独占输出实现，"
                    + "不提供假开关；接 USB 时音效照常处理。",
                    bodyColor, 13));
        }
        TextView footNote = label(
                "播放中调节实时生效；挂载失败自动"
                + "降级原声不影响播放。", bodyColor, 13);
        footNote.setPadding((int) (4 * dp), (int) (4 * dp),
                (int) (4 * dp), (int) (4 * dp));
        root.addView(footNote);

        showPage("音效与倍速", root, titleColor);
        final android.os.Handler h =
                new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            public void run() {
                if (statusView != null && !isFinishing()) {
                    statusView.setText(modelOnly
                            ? klplayer.liveNeuralState() + "｜" + klneural.state()
                            : "状态：" + klaudio.status());
                    if (modelOnly && klneural.failed() && !errorShown) {
                        errorShown = true;
                        showModelError();
                    }
                    h.postDelayed(this, 1000);
                }
            }
        }, 1000);
    }


    // Same chrome as klmodelpage: close ball + centered
    // title, tinted status card, expandable intro cards
    // (klcouiui.expandCard), bottom primary button.
    private void buildModelPage(boolean dark, float dp,
            int titleColor, int bodyColor) {
        LinearLayout root = new LinearLayout(this);
        modelRoot = root;
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(dark ? Color.rgb(18,18,20)
                                     : Color.rgb(242,243,245));
        // Full-ratio: shared breakpoints drive padding;
        // short landscape windows shrink vertical chrome.
        int padH = (int)(klresponsive.pagePadH()*dp);
        int padV = (int)((klresponsive.isShortWindow()
                ? 12 : 20)*dp);
        int gap = (int)(12*dp);
        root.setPadding(padH, padV, padH, padV);
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        klcompose closeBall = new klcompose(this);
        closeBall.setParentCompositionContext(null);
        closeBall.setContent(new klchatbtn("✕", false, dark, false, 52, new ee0() {
            public Object invoke() { closeModelPage(); return tf2.a; }
        }));
        int ball = (int)(52*dp);
        topRow.addView(closeBall, new LinearLayout.LayoutParams(ball, ball));
        TextView title = label("音质提升模型", titleColor, 20);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        topRow.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        android.view.View spacer = new android.view.View(this);
        topRow.addView(spacer, new LinearLayout.LayoutParams(ball, ball));
        root.addView(topRow);
        ScrollView scroll = new ScrollView(this);
        LinearLayout intro = new LinearLayout(this);
        intro.setOrientation(LinearLayout.VERTICAL);
        intro.setPadding(0, gap, 0, gap);
        LinearLayout statusCard =
                klcouiui.statusCard(this, dark, dp);
        statusView = label(klplayer.liveNeuralState(), Color.rgb(10,132,255), 16);
        statusView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        statusView.setGravity(Gravity.CENTER);
        statusCard.addView(statusView);
        intro.addView(statusCard);
        intro.addView(modelSection("音质提升模型介绍", titleColor, dp));
        intro.addView(klcouiui.expandCard(this, dark, dp, "这是什么",
            "本地神经补频模型（NovaSR，Apache-2.0；ONNX Runtime，MIT），"
            + "单独下载约6.6MB，只下一次，存在手机里、不占安装包，"
            + "下载后校验完整性。"));
        intro.addView(klcouiui.expandCard(this, dark, dp, "能做什么",
            "在手机本地为所有歌曲补回7.5kHz以上高频，任意采样率、"
            + "单双声道、任意码率都适用；只混回生成的高频，"
            + "原音频低频部分不动。"));
        intro.addView(klcouiui.expandCard(this, dark, dp, "流量与电量",
            "极限性能模式，本地推理耗电发热增加；失败自动降级原DSP，"
            + "不影响播放。建议在 WiFi 下下载。"));
        scroll.addView(intro);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        // Heal legacy state: model switched on while 音效增强
        // master was off / EQ was on. Playback gate and the
        // settings outer row both require master&&extreme, so
        // that state never processed audio and always showed
        // 未启用. Opening this page with the model on means
        // the user wants it running: turn master on (clears
        // EQ) and start the engine (process restart leaves
        // ready=false until something calls ensure).
        if (klaudio.extreme(this)) {
            if (!klneural.ready() && !klneural.failed())
                klneural.ensure(this);
        }
        final boolean ext = klaudio.extreme(this);
        klcompose primary = toggleBtn(ext ? "关闭音质提升模型" : "下载并启用",
                true, new ee0() {
            public Object invoke() {
                boolean now = !klaudio.extreme(klaudiopage.this);
                if (now) {
                    // 3.0.106 decoupled: model switch alone,
                    // never touches 音效增强 master/EQ
                    klaudio.putExtreme(klaudiopage.this, true);
                    klplayer.resetOverload();
                    if (klneural.failed())
                        klneural.retry(klaudiopage.this);
                    else klneural.ensure(klaudiopage.this);
                } else {
                    klaudio.putExtreme(klaudiopage.this, false);
                }
                morphOutModelThenRecreate(); return tf2.a;
            }
        });
        root.addView(primary, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        if (klneural.failed()) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = gap;
            root.addView(toggleBtn("重试下载/加载", false, new ee0() {
                public Object invoke() {
                    errorShown = false;
                    klneural.retry(klaudiopage.this);
                    morphOutModelThenRecreate(); return tf2.a;
                }
            }), lp);
        }
        android.widget.FrameLayout host = new android.widget.FrameLayout(this);
        android.widget.FrameLayout.LayoutParams rootLp =
                new android.widget.FrameLayout.LayoutParams(-1,-1);
        if (klresponsive.breakpoint() > 0) {
            rootLp.width = (int)(klresponsive
                    .contentMaxWidthDp()*dp);
            rootLp.gravity = Gravity.CENTER_HORIZONTAL;
        }
        host.addView(root, rootLp);
        klcouiui.addFeather(host, dark, dp);
        setContentView(host);
        if (modelRecreated) morphInModel(root);
        final android.os.Handler h =
            new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(new Runnable() { public void run() {
            if (statusView != null && !isFinishing()) {
                statusView.setText(klplayer.liveNeuralState() + "｜" + klneural.state());
                if (klneural.failed() && !errorShown) {
                    errorShown = true; showModelError();
                }
                h.postDelayed(this, 1000);
            }
        } }, 1000);
    }
    private LinearLayout modelCard(boolean dark, float dp) {
        return klcouiui.cardView(this, dark, dp);
    }
    private TextView modelSection(String t, int color, float dp) {
        return klcouiui.section(this, t, dark, dp);
    }
    private void morphInModel(final View v) {
        if (v == null) return;
        if (klcouimotion.reducedMotion(this)) {
            v.setAlpha(1f); v.setTranslationY(0f);
            v.setScaleX(1f); v.setScaleY(1f);
            klcouimotion.clearBlur(v);
            return;
        }
        v.setAlpha(0f);
        v.setTranslationY(18f * dp);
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
                                16f * dp * (1f - v.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        klcouimotion.clearBlur(v);
                    }
                }).start();
    }
    private void morphOutModelThen(final Runnable next) {
        if (modelMorphing) return;
        if (modelRoot == null
                || klcouimotion.reducedMotion(this)) {
            next.run();
            return;
        }
        modelMorphing = true;
        final View v = modelRoot;
        v.animate().alpha(0f).translationY(12f * dp)
                .scaleX(0.99f).scaleY(0.99f)
                .setDuration(klcouimotion.DUR_POP_MS)
                .setInterpolator(klcouimotion
                        .exitInterpolator())
                .setUpdateListener(new android.animation
                        .ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        klcouimotion.setBlur(v,
                                16f * dp * (1f - v.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        modelMorphing = false;
                        klcouimotion.clearBlur(v);
                        next.run();
                    }
                }).start();
    }
    private void morphOutModelThenRecreate() {
        morphOutModelThen(new Runnable() {
            public void run() { recreate(); }
        });
    }
    private void closeModelPage() {
        klcouimotion.exitTransition(this);
        finish();
    }
    @Override public void onBackPressed() {
        // Only the modelOnly page gets the COUI exit
        // transition; fx/quality/vocal keep stock back.
        if (modelOnly) closeModelPage();
        else super.onBackPressed();
    }
    /** Error page for every model failure scenario
     *  (download / load / smoke / runtime): friendly
     *  reason + detail + retry. Page-internal COUI
     *  buttons (toggleBtn = real COUI DialogButtons)
     *  with morph out/in both ways; replaces the old
     *  native AlertDialog (non-COUI, enter-only anim). */
    private void showModelError() {
        if (modelRoot == null || isFinishing()) return;
        morphOutModelThen(new Runnable() {
            public void run() { buildModelError(); }
        });
    }
    private void buildModelError() {
        try {
            int titleColor = dark ? Color.WHITE
                    : Color.rgb(20, 20, 20);
            int bodyColor = dark ? Color.rgb(200, 200, 200)
                    : Color.rgb(60, 60, 60);
            int gap = (int)(12*dp);
            modelRoot.removeAllViews();
            TextView title = label("音质提升模型加载失败",
                    titleColor, 20);
            title.setTypeface(
                    android.graphics.Typeface.DEFAULT_BOLD);
            title.setGravity(Gravity.CENTER);
            modelRoot.addView(title);
            LinearLayout card = modelCard(dark, dp);
            LinearLayout.LayoutParams cardLp =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams
                                    .MATCH_PARENT,
                            LinearLayout.LayoutParams
                                    .WRAP_CONTENT);
            cardLp.topMargin = gap;
            TextView msg = label(
                    "模型没能启动，已自动降级原音质，"
                    + "播放不受影响。\n\n原因："
                    + klneural.lastError()
                    + "\n\n可点重试重新下载/加载，"
                    + "切到稳定网络成功率更高。",
                    bodyColor, 15);
            msg.setLineSpacing(0, 1.25f);
            card.addView(msg);
            modelRoot.addView(card, cardLp);
            android.view.View spacer = new View(this);
            modelRoot.addView(spacer,
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams
                                    .MATCH_PARENT, 0, 1f));
            modelRoot.addView(toggleBtn("重试", true,
                    new ee0() {
                public Object invoke() {
                    errorShown = false;
                    klneural.retry(klaudiopage.this);
                    morphOutModelThenRecreate();
                    return tf2.a;
                }
            }));
            LinearLayout.LayoutParams backLp =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams
                                    .MATCH_PARENT,
                            LinearLayout.LayoutParams
                                    .WRAP_CONTENT);
            backLp.topMargin = gap;
            modelRoot.addView(toggleBtn("关闭", false,
                    new ee0() {
                public Object invoke() {
                    closeModelPage();
                    return tf2.a;
                }
            }), backLp);
            morphInModel(modelRoot);
        } catch (Throwable ignored) {}
    }

    /** 3.0.104 音质设置: all KL sources, realtime labels
     *  from AudioQuality enum + saved per-source choice. */
    private void buildQualityPage(LinearLayout root,
            int titleColor, int bodyColor) {
        // 音质页 (3.0.130 file-manager re-layout): tinted
        // status card, section + grouped source card,
        // section +流量 toggle; title in the top bar.
        String[] labels = klaudio.qualityLabels();
        int global = klaudio.globalQuality(this);
        LinearLayout statusCard =
                klcouiui.statusCard(this, dark, dp);
        TextView status = label("全局播放音质："
                + labels[Math.min(global, labels.length - 1)],
                Color.rgb(10, 132, 255), 16);
        status.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        status.setGravity(Gravity.CENTER);
        statusCard.addView(status);
        TextView statusSub = label("全局档位在设置里改；"
                + "下面每源可单独定，选「跟随全局」则用全局。",
                bodyColor, 13);
        statusSub.setGravity(Gravity.CENTER);
        statusSub.setPadding(0, (int) (6 * dp), 0, 0);
        statusCard.addView(statusSub);
        root.addView(statusCard);
        root.addView(klcouiui.section(this, "各音源默认音质",
                dark, dp));
        String[][] srcs = {
            {"kuwo", "酷我音乐", "三档真生效（取链音质参数）"},
            {"kugou", "酷狗音乐", "流畅=128k，标准与无损同效=高品质取链（两档行为）"},
            {"netease", "网易云音乐", "接口决定（外链固定音质，不可调）"},
            {"qs", "汽水音乐", "按档位请求最高/320k/128k"},
            {"qq", "QQ音乐", "最高=M800(320k非无损)，标准=M500，流畅=C400"},
            {"migu", "咪咕音乐", "标准与无损同效=HQ优先，流畅=PQ优先（两档行为）"},
            {"bili", "哔哩哔哩", "按档位封顶音频码率选流"},
            {"yt", "YouTube", "备用机决定（代理流固定音质，不可调）"},
            {"local", "本地音乐", "文件本身音质，不可调"},
        };
        LinearLayout card = modelCard(dark, dp);
        for (int si = 0; si < srcs.length; si++) {
            final String[] src = srcs[si];
            int cur = klaudio.srcQuality(this, src[0]);
            String curLabel = cur < 0 ? "跟随全局"
                    : labels[Math.min(cur, labels.length - 1)];
            boolean adjustable = !"netease".equals(src[0])
                    && !"yt".equals(src[0]) && !"local".equals(src[0]);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, (int) (10 * dp), 0,
                    (int) (6 * dp));
            TextView rowTitle = label(src[1] + "默认音质",
                    titleColor, 16);
            row.addView(rowTitle);
            TextView rowSub = label(
                    (adjustable ? curLabel + " · " : "") + src[2],
                    klcouiui.sub(dark), 13);
            rowSub.setPadding(0, (int) (3 * dp), 0, 0);
            row.addView(rowSub);
            card.addView(row);
            if (adjustable) {
                LinearLayout opts = new LinearLayout(this);
                opts.setOrientation(LinearLayout.HORIZONTAL);
                klcompose follow = toggleBtn("跟随全局", cur < 0,
                        new ee0() {
                    public Object invoke() {
                        klaudio.putSrcQuality(klaudiopage.this,
                                src[0], -1);
                        recreate(); return tf2.a;
                    }
                });
                opts.addView(follow, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                for (int qi = 0; qi < labels.length; qi++) {
                    final int q = qi;
                    klcompose b = toggleBtn(labels[qi], cur == qi,
                            new ee0() {
                        public Object invoke() {
                            klaudio.putSrcQuality(klaudiopage.this,
                                    src[0], q);
                            recreate(); return tf2.a;
                        }
                    });
                    opts.addView(b, new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                }
                card.addView(opts);
            }
            if (si < srcs.length - 1)
                card.addView(klcouiui.divider(this, dark, dp));
        }
        root.addView(card);
        root.addView(klcouiui.section(this, "流量", dark, dp));
        boolean mf = klaudio.meteredFollow(this);
        root.addView(toggleBtn("使用流量时遵循现有音质设置："
                + (mf ? "已启用" : "未启用"), mf, new ee0() {
            public Object invoke() {
                klaudio.putMeteredFollow(klaudiopage.this,
                        !klaudio.meteredFollow(klaudiopage.this));
                recreate(); return tf2.a;
            }
        }));
        TextView meteredNote = label("启用后，移动流量和漫游下继续使用上方各平台音质；"
                + "未启用则流量下自动降一档。当前网络："
                + (klaudio.isMetered(this) ? "流量（计费）" : "WiFi/不计费"),
                bodyColor, 13);
        meteredNote.setPadding((int) (4 * dp),
                (int) (8 * dp), (int) (4 * dp), (int) (4 * dp));
        root.addView(meteredNote);
        // Back/close is the top-bar close ball (showPage).
    }

    private void pickFile(int code) {
        android.content.Intent i = new android.content.Intent(
                android.content.Intent.ACTION_OPEN_DOCUMENT);
        i.setType("*/*");
        i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        startActivityForResult(i, code);
    }
    @Override protected void onActivityResult(int req, int res,
            android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null)
            return;
        try {
            java.io.InputStream in = getContentResolver()
                    .openInputStream(data.getData());
            if (req == 71) {
                klvocal.importModel(this, in);
            } else if (req == 72) {
                java.io.File f = new java.io.File(
                        klvocal.dir(this), "song-input");
                java.io.OutputStream out =
                        new java.io.FileOutputStream(f);
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.close(); in.close();
                klvocal.processSong(this, f);
            }
        } catch (Throwable ignored) {}
        recreate();
    }
    /** Realtime stem gain slider (not gated by 音效). */
    private void stemSlider(LinearLayout root, final String name,
            final String key, int color) {
        final int cur = klaudio.get(this, key, 100);
        final TextView t = label(name + "：" + cur + "%", color, 15);
        root.addView(t);
        final vd1 state = cw.V(Float.valueOf(cur / 100f));
        klcompose slider = new klcompose(this);
        slider.setParentCompositionContext(null);
        slider.setContent(new klcouslider(state, new pe0() {
            public Object invoke(Object o) {
                float v = o instanceof Number
                        ? ((Number) o).floatValue() : 0f;
                int p = Math.max(0, Math.min(100,
                        Math.round(v * 100f)));
                klaudio.put(klaudiopage.this, key, p);
                t.setText(name + "：" + p + "%");
                return tf2.a;
            }
        }, new ee0() {
            public Object invoke() { return tf2.a; }
        }, dark));
        root.addView(slider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (int) (56 * dp)));
    }
    /** 3.0.104 卡拉OK人声分离页 B版. */
    private void buildVocalPage(LinearLayout root,
            int titleColor, int bodyColor) {
        TextView title = label("卡拉OK", titleColor, 28);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(label("人声分离在本机完成，不上传。实时分轨"
                + "边播边分；整首预处理后缓存作兜底。", bodyColor, 13));
        final TextView st = label(klvocal.stateLabel(this)
                + "\n" + klvocal.status()
                + "\n实时分轨：" + klplayer.liveStemState(),
                bodyColor, 14);
        root.addView(st);
        final android.os.Handler h = new android.os.Handler(
                android.os.Looper.getMainLooper());
        h.postDelayed(new Runnable() { public void run() {
            if (!isFinishing()) {
                st.setText(klvocal.stateLabel(klaudiopage.this)
                        + "\n" + klvocal.status()
                        + "\n实时分轨："
                        + klplayer.liveStemState());
                h.postDelayed(this, 1000);
            }
        } }, 1000);
        // 3.0.135 realtime stem (task154): NNAPI-first,
        // first chunk buffers ~6s+inference (counted
        // out of progress), gains apply at emit time,
        // EOS drains the delayed tail. Mid-song toggle
        // jumps are stated in the label below (G5):
        // on inserts ~6s silence, off/failover skips
        // the ~6s buffered stretch. Provider label is
        // neutral + measured ms/chunk only (G2).
        final boolean stemOn = klaudio.stemOn(this);
        root.addView(label("实时分轨（边播边分）", titleColor, 15));
        root.addView(label("开启后每首歌开头先缓冲约6秒+推理，"
                + "之后人声/伴奏可随时开关调音量，曲尾会排空"
                + "延迟再结束。播放中途开启会插入约6秒静音"
                + "缓冲，中途关闭或失败直通会跳过约6秒缓冲段。"
                + "跟不上或失败会自动直通原唱，不影响正常"
                + "播放。状态只报实际provider与实测ms/段，"
                + "不代表一定在NPU上运行。",
                bodyColor, 12));
        root.addView(toggleBtn(stemOn
                ? "关闭实时分轨" : "开启实时分轨",
                !stemOn, new ee0() {
            public Object invoke() {
                boolean now = !klaudio.stemOn(klaudiopage.this);
                klaudio.putStemOn(klaudiopage.this, now);
                // re-enabling stem is the retry path out
                // of overload passthrough (G5), same as
                // the neural model toggle
                if (now) klplayer.resetOverload();
                recreate();
                return tf2.a;
            }
        }));
        stemSlider(root, "实时人声音量", "stemVocalPct", bodyColor);
        stemSlider(root, "实时伴奏音量", "stemAccompPct", bodyColor);
        root.addView(label("标准（推荐）28.3MB · 运行时约115MB内存",
                titleColor, 15));
        root.addView(toggleBtn(klvocal.stdReady(this)
                ? "标准模型已下载" : "下载标准模型（28.3MB）",
                !klvocal.stdReady(this), new ee0() {
            public Object invoke() {
                klvocal.downloadStd(klaudiopage.this);
                return tf2.a;
            }
        }));
        root.addView(label("极致 208.7MB · 运行时约315MB内存"
                + "（模型下载后引擎接入中，暂不可用）", titleColor, 15));
        root.addView(toggleBtn("从文件导入模型", false, new ee0() {
            public Object invoke() { pickFile(71); return tf2.a; }
        }));
        root.addView(toggleBtn("选一首歌分离（整首预处理）",
                klvocal.stdReady(this), new ee0() {
            public Object invoke() {
                if (klvocal.stdReady(klaudiopage.this)) pickFile(72);
                return tf2.a;
            }
        }));
        final int vocalPct = klaudio.get(this, "vocalPct", 0);
        final TextView vLbl = label("人声音量：" + vocalPct
                + "%（0=纯伴奏，100=原唱）", bodyColor, 15);
        root.addView(vLbl);
        final vd1 vState = cw.V(Float.valueOf(vocalPct / 100f));
        klcompose vSlider = new klcompose(this);
        vSlider.setParentCompositionContext(null);
        vSlider.setContent(new klcouslider(vState, new pe0() {
            public Object invoke(Object o) {
                float v = o instanceof Number
                        ? ((Number) o).floatValue() : 0f;
                int pct = Math.round(v * 100f);
                klaudio.put(klaudiopage.this, "vocalPct", pct);
                vLbl.setText("人声音量：" + pct
                        + "%（0=纯伴奏，100=原唱）");
                return tf2.a;
            }
        }, new ee0() {
            public Object invoke() { return tf2.a; }
        }, dark));
        root.addView(vSlider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int)(56*dp)));
        root.addView(toggleBtn("按人声音量混音并播放", true, new ee0() {
            public Object invoke() {
                new Thread(new Runnable() { public void run() {
                    try {
                        java.io.File f = klvocal.mixStems(
                                klaudiopage.this,
                                klaudio.get(klaudiopage.this,
                                        "vocalPct", 0));
                        klplayer.prepare(f.getAbsolutePath(), true);
                    } catch (Throwable ignored) {}
                } }).start();
                return tf2.a;
            }
        }));
        root.addView(label("模型出处：UVR MDX-Net（Anjok07/aufr33/"
                + "kuielab）；极致档 musetric Duality student"
                + "（Apache-2.0）。详见开源许可。", bodyColor, 12));
        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(klcouiui.featherWrap(sv, dark, dp));
    }
    private void rebuildPresets() {
        presetBox.removeAllViews();
        String[][] presets = {{"smart", "智能"}, {"immersive", "沉浸"},
                {"fidelity", "保真"}};
        String cur = klaudio.preset(this);
        for (final String[] pr : presets) {
            klcompose card = toggleBtn(pr[1],
                    pr[0].equals(cur), new ee0() {
                public Object invoke() {
                    applyPreset(pr[0]); return tf2.a;
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins((int)(4*dp), (int)(10*dp), (int)(4*dp), (int)(10*dp));
            presetBox.addView(card, lp);
        }
    }
    private void applyPreset(String name) {
        klaudio.putPreset(this, name);
        klaudio.putMaster(this, true); // mutual exclusion: EQ off
        if ("smart".equals(name)) {
            klaudio.put(this,"eq",70); klaudio.put(this,"exciter",40);
            klaudio.put(this,"bass",50); klaudio.put(this,"virt",20);
            klaudio.put(this,"loud",30); klaudio.put(this,"reverb",15);
        } else if ("immersive".equals(name)) {
            klaudio.put(this,"eq",80); klaudio.put(this,"exciter",50);
            klaudio.put(this,"bass",70); klaudio.put(this,"virt",70);
            klaudio.put(this,"loud",40); klaudio.put(this,"reverb",45);
        } else if ("fidelity".equals(name)) {
            klaudio.put(this,"eq",0); klaudio.put(this,"exciter",0);
            klaudio.put(this,"bass",0); klaudio.put(this,"virt",0);
            klaudio.put(this,"loud",0); klaudio.put(this,"reverb",0);
        }
        recreate();
    }
    /** 10-band vertical EQ, 31Hz-16kHz, +/-6dB. */
    final class EqView extends View {
        final String[] freq = {"31","62","125","250","500","1K","2K","4K","8K","16K"};
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        EqView() { super(klaudiopage.this); }
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            float colW = w / 10f;
            float top = 34 * dp, bottom = h - 44 * dp, midY = (top + bottom) / 2;
            paint.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i < 10; i++) {
                float cx = colW * i + colW / 2;
                int v = klaudio.band(klaudiopage.this, i); // -60..60
                float y = midY - (v / 60f) * ((bottom - top) / 2);
                paint.setColor(dark ? Color.rgb(70,70,78) : Color.rgb(215,220,230));
                paint.setStrokeWidth(6 * dp); paint.setStrokeCap(Paint.Cap.ROUND);
                cv.drawLine(cx, top, cx, bottom, paint);
                paint.setColor(Color.rgb(47,123,255));
                cv.drawLine(cx, midY, cx, y, paint);
                paint.setStyle(Paint.Style.FILL);
                cv.drawCircle(cx, y, 11 * dp, paint);
                paint.setColor(Color.WHITE);
                cv.drawCircle(cx, y, 5 * dp, paint);
                paint.setColor(dark ? Color.WHITE : Color.rgb(40,40,40));
                paint.setTextSize(11 * dp);
                cv.drawText(freq[i], cx, h - 24 * dp, paint);
                cv.drawText(String.format("%+.1f", v / 10f), cx, 20 * dp, paint);
            }
            paint.setColor(dark ? Color.rgb(120,120,130) : Color.rgb(160,165,175));
            paint.setStrokeWidth(dp);
            cv.drawLine(0, midY, w, midY, paint);
        }
        public boolean onTouchEvent(MotionEvent e) {
            if (!klaudio.eqOn(klaudiopage.this)) return false;
            // ScrollView was stealing vertical drags: EQ looked dead.
            if (getParent() != null)
                getParent().requestDisallowInterceptTouchEvent(true);
            int w = getWidth(), h = getHeight();
            float colW = w / 10f;
            float top = 34 * dp, bottom = h - 44 * dp, midY = (top + bottom) / 2;
            int i = Math.max(0, Math.min(9, (int) (e.getX() / colW)));
            float frac = (midY - e.getY()) / ((bottom - top) / 2);
            int v = Math.round(Math.max(-1f, Math.min(1f, frac)) * 60);
            klaudio.putBand(klaudiopage.this, i, v);
            invalidate();
            return true;
        }
    }
    private void rebuildToggles(final LinearLayout box) {
        box.removeAllViews();
        boolean on = klaudio.master(this);
        boolean badge = klaudio.badge(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (12 * dp);
        if (!modelOnly) box.addView(toggleBtn("智能音效增强：" + klplayer.liveMasterState(),
                klplayer.fxRunning(), new ee0() {
            public Object invoke() {
                klaudio.putMaster(klaudiopage.this,
                        !klaudio.master(klaudiopage.this));
                recreate();
                return tf2.a;
            }
        }), lp);
        boolean ext = klaudio.extreme(this);
        LinearLayout.LayoutParams lpExt = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lpExt.topMargin = (int) (12 * dp);
        if (modelOnly) box.addView(toggleBtn("音质提升模型（极限性能）：" + klplayer.liveNeuralState(),
                klplayer.neuralRunning(), new ee0() {
            public Object invoke() {
                boolean now = !klaudio.extreme(klaudiopage.this);
                if (now) {
                    klaudio.putExtreme(klaudiopage.this, true);
                    klplayer.resetOverload();
                    if (klneural.failed())
                        klneural.retry(klaudiopage.this);
                    else klneural.ensure(klaudiopage.this);
                } else {
                    klaudio.putExtreme(klaudiopage.this, false);
                }
                recreate();
                return tf2.a;
            }
        }), lpExt);
        if (modelOnly) box.addView(label(klneural.state()
                + "；首次开启下载约6.6MB模型包，本地推理补高频，"
                + "所有歌曲适用，耗电发热增加。"
                + "出处：NovaSR(Apache-2.0)+ONNX Runtime(MIT)。", dark ? Color.rgb(200,200,200) : Color.rgb(60,60,60), 13));
        boolean eq = klaudio.eqOn(this);
        LinearLayout.LayoutParams lpEq = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lpEq.topMargin = (int) (12 * dp);
        if (!modelOnly) box.addView(toggleBtn("均衡器（与音效增强二选一）：" + klplayer.liveEqState(),
                klplayer.eqRunning(), new ee0() {
            public Object invoke() {
                klaudio.putEqOn(klaudiopage.this,
                        !klaudio.eqOn(klaudiopage.this));
                recreate();
                return tf2.a;
            }
        }), lpEq);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp2.topMargin = (int) (12 * dp);
        if (!modelOnly) box.addView(toggleBtn("歌词页 Pro 徽标：" + (badge ? "已启用" : "未启用"),
                badge, new ee0() {
            public Object invoke() {
                klaudio.putBadge(klaudiopage.this,
                        !klaudio.badge(klaudiopage.this));
                rebuildToggles(box);
                return tf2.a;
            }
        }), lp2);
    }
}
