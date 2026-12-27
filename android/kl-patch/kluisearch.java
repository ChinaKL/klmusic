// NOTE: no package decl on purpose -- compiled in root
// package, smali descriptor renamed to
// com.klmusic.app.kluisearch at injection (same
// convention as klchatpage/klsearchanim).
//
// KLUI search page (job30 task85, search/chat slice).
// KLUI is the landscape-first black theme from
// ~/workspace/klmusic/KLUI定版/KLUI定版方案.md §4.2/§5/§6/§7:
// pure-black matte surfaces, 1dp hairlines, small radii
// (6-10dp), mint accent #2CE8A6 only for playing /
// primary action / focus. No COUI components, fixed black theme (does
// not follow the COUI light/dark uiTheme). The
// KLUI定版方案 is unapproved (待老大确认), so it
// does not exempt sliding lists from the shared
// feather blur (job54 task135 rework).
//
// This page is presentation only. Search business logic
// stays with the existing host (the obfuscated Compose
// search in cw.smali + klsearchanim, gated by
// klauth.gate()): there is no non-Compose search entry
// to reuse, so the base (#83) registers a host Callback
// via setHostCallback() wired to the existing search
// state and feeds results back through setState() /
// setSharedState(). createView() delegates to that host
// at query time (registration may happen after the page
// is created); only with no host registered does a query
// honestly report not-wired. No fake results are shown.
// Palette/metrics come from kluibase (shared KLUI theme);
// this file keeps no second hardcoded palette.
// Interface style (COUI vs KLUI) is decided by the base
// (com.klmusic.app.kluibase.isKlui(Context)); being
// instantiated means KLUI, so no style check lives here.
//
// Landscape contract: header + input row are fixed at
// the top, the result list is the only weighted (flex)
// region between input and page bottom, so the input
// never overlays list content and the list stays
// scrollable/reachable with the IME up (host uses
// adjustResize). Portrait does not crash: same column,
// list simply gets taller.
import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;

public final class kluisearch extends FrameLayout {
    // KLUI palette: aliases into the shared kluibase
    // theme (single source, no second hardcoded palette).
    // kluibase has no FOCUS (#7FF0C8 in the spec) yet, so
    // the focus ring uses ACCENT until the base adds it.
    static final int BG0 = kluibase.BG0;
    static final int BG1 = kluibase.BG1;
    static final int SURFACE = kluibase.SURFACE;
    static final int SURFACE2 = kluibase.SURFACE2;
    static final int LINE = kluibase.LINE;
    static final int TEXT = kluibase.TEXT;
    static final int TEXT2 = kluibase.TEXT2;
    static final int TEXT3 = kluibase.TEXT3;
    static final int ACCENT = kluibase.ACCENT;
    static final int ACCENT_DIM = kluibase.ACCENT_DIM;
    static final int ON_ACCENT = kluibase.ON_ACCENT;
    static final int WARNING = kluibase.WARNING;
    static final int ERROR = kluibase.ERROR;
    static final int FOCUS = kluibase.ACCENT;
    static final int DISABLED = kluibase.DISABLED;

    public static final int STATE_EMPTY = 0;
    public static final int STATE_LOADING = 1;
    public static final int STATE_RESULTS = 2;
    public static final int STATE_ERROR = 3;

    /** Base wiring: onQuery fires on submit (IME search
     *  action or the 搜索 button) with the trimmed text;
     *  onSelect fires with the row index in the last
     *  setState() rows; onCancel fires from 取消 (the base
     *  then unmounts / returns, same as COUI onCancel). */
    public interface Callback {
        void onQuery(String q);
        void onSelect(int index);
        void onCancel();
    }

    private final Runnable onClose;
    private final Callback cb;
    private final float dp;
    private EditText input;
    private TextView clearBtn;
    private TextView noticeBar;
    private LinearLayout listBox;
    private ScrollView listScroll;
    private int state = STATE_EMPTY;
    private String lastQuery = "";

    public kluisearch(Context ctx, Runnable onClose,
            Callback cb) {
        super(ctx);
        this.onClose = onClose;
        this.cb = cb;
        this.dp = getResources().getDisplayMetrics().density;
        build();
    }

    // ---- base (#83) search wiring, playback-page style:
    // the base registers ONE host Callback backed by the
    // existing cw search state; createView() delegates to
    // it at event time, and the host pushes rows back via
    // setSharedState() (or the instance setState()).
    // Signatures are unchanged from the agreed contract:
    // Callback{onQuery(String),onSelect(int),onCancel()},
    // setState(int,List<String[]>,String) 0空/1加载/
    // 2结果/3错误, rows={歌名,歌手/专辑,时长,状态标记}.
    private static volatile Callback hostCallback;
    private static volatile java.lang.ref.WeakReference<
            kluisearch> livePage;

    /** Base wiring entry: register (or clear with null)
     *  the real search host. Safe before or after the
     *  page is created; delegation reads it per event. */
    public static void setHostCallback(Callback cb) {
        hostCallback = cb;
    }

    /** True once the base has registered a search host. */
    public static boolean hostWired() {
        return hostCallback != null;
    }

    /** Host push entry: render on the live page, if any.
     *  Callable from any thread (posts to main). */
    public static void setSharedState(final int state,
            final List<String[]> rows,
            final String message) {
        java.lang.ref.WeakReference<kluisearch> r = livePage;
        final kluisearch page = r == null ? null : r.get();
        if (page == null) return;
        if (android.os.Looper.myLooper()
                == android.os.Looper.getMainLooper()) {
            page.setState(state, rows, message);
        } else {
            page.post(new Runnable() {
                public void run() {
                    page.setState(state, rows, message);
                }
            });
        }
    }

    /** Shell mount entry (kluishell reflection):
     *  public static View createView(Activity).
     *  Delegates query/select/cancel to the registered
     *  host Callback (real cw search state, wired by
     *  #83). With no host registered a query reports
     *  not-wired instead of faking results -- that is a
     *  conditional fallback, not a constant error: as
     *  soon as setHostCallback() registers a host, the
     *  same page instance queries through it. */
    public static View createView(final Activity act) {
        final kluisearch[] self = new kluisearch[1];
        kluisearch page = new kluisearch(act,
                new Runnable() {
            public void run() { act.onBackPressed(); }
        }, new Callback() {
            public void onQuery(String q) {
                Callback host = hostCallback;
                if (host != null) { host.onQuery(q); return; }
                if (self[0] != null) self[0].setState(
                        STATE_ERROR, null,
                        "搜索尚未接线：基座未注册搜索宿主");
            }
            public void onSelect(int index) {
                Callback host = hostCallback;
                if (host != null) host.onSelect(index);
            }
            public void onCancel() {
                Callback host = hostCallback;
                if (host != null) host.onCancel();
                else act.onBackPressed();
            }
        });
        self[0] = page;
        return page;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        livePage = new java.lang.ref.WeakReference<
                kluisearch>(this);
    }

    @Override protected void onDetachedFromWindow() {
        java.lang.ref.WeakReference<kluisearch> r = livePage;
        if (r != null && r.get() == this) livePage = null;
        super.onDetachedFromWindow();
    }

    /** Existing COUI search gate (klauth.gate(): login +
     *  search feature switch, toasts its own reason).
     *  Reflection keeps this page compilable in the base
     *  wire build, whose stubs cover klchat/klplayer
     *  only; the real klauth lives in the smali tree.
     *  Returns TRUE pass / FALSE blocked / null unknown
     *  (class absent: the host remains responsible). */
    private static Boolean searchGate() {
        try {
            Class<?> c;
            try { c = Class.forName("klauth"); }
            catch (Throwable t) {
                c = Class.forName("com.klmusic.app.klauth");
            }
            Object v = c.getMethod("gate").invoke(null);
            return v instanceof Boolean ? (Boolean) v : null;
        } catch (Throwable t) { return null; }
    }

    private int dpI(float v) { return Math.round(v * dp); }

    private GradientDrawable rounded(int fill, float radiusDp,
            int strokeColor, float strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dpI(radiusDp));
        if (strokeDp > 0) g.setStroke(dpI(strokeDp), strokeColor);
        return g;
    }

    private TextView text(String s, float sp, int color,
            boolean bold) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    private void build() {
        setBackgroundColor(BG0);
        LinearLayout main = new LinearLayout(getContext());
        main.setOrientation(LinearLayout.VERTICAL);
        // Landscape page margin 24dp (定版 §7 M档), top 12
        // so the short landscape height goes to results.
        main.setPadding(dpI(24), dpI(12), dpI(24), dpI(12));
        addView(main, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Title row: 20sp title + 11sp subtitle (§4/§6),
        // no COUI big title.
        LinearLayout titleRow = new LinearLayout(getContext());
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("搜索", 20, TEXT, true);
        titleRow.addView(title);
        TextView sub = text("  多音源 · 完整版原唱", 11, TEXT3, false);
        titleRow.addView(sub);
        main.addView(titleRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dpI(32)));

        // Input row: search box (44 high, focus ring) +
        // 搜索 primary + 取消 secondary. Same input capsule
        // language as kluichat (surface fill, 8dp radius,
        // hairline, green focus stroke).
        LinearLayout inputRow = new LinearLayout(getContext());
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        final FrameLayout capsule = new FrameLayout(getContext());
        capsule.setBackground(rounded(SURFACE, 8, LINE, 1));
        input = new EditText(getContext());
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setHint("搜索歌曲、歌手…");
        input.setHintTextColor(TEXT3);
        input.setTextColor(TEXT);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setPadding(dpI(14), 0, dpI(44), 0);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v,
                    int actionId, android.view.KeyEvent e) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    submit();
                    return true;
                }
                return false;
            }
        });
        input.setOnFocusChangeListener(
                new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean has) {
                capsule.setBackground(rounded(SURFACE, 8,
                        has ? FOCUS : LINE, has ? 2 : 1));
            }
        });
        input.addTextChangedListener(
                new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s,
                    int a, int b, int c) {}
            public void onTextChanged(CharSequence s,
                    int a, int b, int c) {}
            public void afterTextChanged(
                    android.text.Editable s) {
                clearBtn.setVisibility(((CharSequence)s).length() > 0
                        ? View.VISIBLE : View.GONE);
            }
        });
        capsule.addView(input, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dpI(44)));
        clearBtn = text("✕", 14, TEXT2, false);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setVisibility(View.GONE);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                input.setText("");
                input.requestFocus();
            }
        });
        FrameLayout.LayoutParams clearLp =
                new FrameLayout.LayoutParams(dpI(44), dpI(44));
        clearLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        capsule.addView(clearBtn, clearLp);
        LinearLayout.LayoutParams capLp =
                new LinearLayout.LayoutParams(0, dpI(44), 1f);
        inputRow.addView(capsule, capLp);

        TextView go = text("搜索", 14, ON_ACCENT, true);
        go.setGravity(Gravity.CENTER);
        go.setBackground(rounded(ACCENT, 8, 0, 0));
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { submit(); }
        });
        LinearLayout.LayoutParams goLp =
                new LinearLayout.LayoutParams(dpI(80), dpI(44));
        goLp.leftMargin = dpI(12);
        inputRow.addView(go, goLp);

        TextView cancel = text("取消", 14, TEXT2, false);
        cancel.setGravity(Gravity.CENTER);
        cancel.setBackground(rounded(SURFACE2, 8, LINE, 1));
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                hideKeyboard();
                if (cb != null) cb.onCancel();
                else if (onClose != null) onClose.run();
            }
        });
        LinearLayout.LayoutParams cancelLp =
                new LinearLayout.LayoutParams(dpI(72), dpI(44));
        cancelLp.leftMargin = dpI(12);
        inputRow.addView(cancel, cancelLp);
        main.addView(inputRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // Notice strip: single-source failure etc. (§4.2
        // top small text). Opaque surface, never overlays
        // the list; hidden when message is null/empty.
        noticeBar = text("", 11, WARNING, false);
        noticeBar.setBackground(rounded(SURFACE, 6, LINE, 1));
        noticeBar.setPadding(dpI(12), dpI(6), dpI(12), dpI(6));
        noticeBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams noticeLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        noticeLp.topMargin = dpI(8);
        main.addView(noticeBar, noticeLp);

        // Result list: the only flex region, below the
        // input, so input/IME can never cover rows.
        listScroll = new ScrollView(getContext());
        listScroll.setFillViewport(true);
        listBox = new LinearLayout(getContext());
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dpI(8), 0, dpI(8));
        listScroll.addView(listBox, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        // Feather blur top/bottom over the result list
        // (job54 task135 rework, severe 2: the KLUI
        //定版方案 is unapproved and does not exempt
        // sliding interfaces). Blur only, no white
        // base, transparent at the very top/bottom;
        // the resident input row sits above this wrap
        // in the column, outside the band bounds, and
        // the band never intercepts touches.
        FrameLayout listWrap = new FrameLayout(getContext());
        listWrap.addView(listScroll,
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        klcouiui.addFeather(listWrap, true, dp);
        LinearLayout.LayoutParams listLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        main.addView(listWrap, listLp);

        renderEmpty();
    }

    private void submit() {
        String q = input.getText() == null ? ""
                : input.getText().toString().trim();
        if (q.length() == 0) {
            input.requestFocus();
            return;
        }
        lastQuery = q;
        // Same gate as the COUI search entry: not logged
        // in / feature off never reaches the host.
        if (Boolean.FALSE.equals(searchGate())) {
            setState(STATE_ERROR, null,
                    "请先登录后再搜索，或搜索功能暂时关闭");
            return;
        }
        // Optimistic loading only; real rows/error arrive
        // via setState() from the base. If the base never
        // answers, the loading state stays honest.
        setState(STATE_LOADING, null, null);
        if (cb != null) cb.onQuery(q);
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager)
                    getContext().getSystemService(
                    Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(
                    getWindowToken(), 0);
        } catch (Throwable ignored) {}
        if (input != null) input.clearFocus();
    }

    /** Back: first drop keyboard/focus, then let the base
     *  close the page (return false). */
    public boolean handleBack() {
        if (input != null && input.hasFocus()) {
            hideKeyboard();
            return true;
        }
        return false;
    }

    /** Render entry for the base.
     *  state: 0 empty / 1 loading / 2 results / 3 error.
     *  rows: each {歌名, 歌手/专辑, 时长, 状态标记};
     *  状态标记 ""=普通, "playing"=播放中,
     *  "unplayable"=无法播放 (row greyed, tap ignored,
     *  mirroring the no-full-version rule).
     *  message: notice strip text (single-source failure
     *  etc.) or, for STATE_ERROR, the error detail; may
     *  be null. Safe to call from the main thread only,
     *  same as the existing pages. */
    public void setState(int state, List<String[]> rows,
            String message) {
        this.state = state;
        if (noticeBar != null) {
            boolean show = message != null
                    && message.trim().length() > 0
                    && state != STATE_ERROR;
            noticeBar.setVisibility(show
                    ? View.VISIBLE : View.GONE);
            if (show) noticeBar.setText(message.trim());
        }
        if (listBox == null) return;
        listBox.removeAllViews();
        if (state == STATE_LOADING) {
            renderLoading();
        } else if (state == STATE_RESULTS
                && rows != null && rows.size() > 0) {
            renderRows(rows);
        } else if (state == STATE_ERROR) {
            renderError(message);
        } else {
            // STATE_EMPTY, or RESULTS with no rows: the
            // honest empty state, never a blank page.
            renderEmpty();
        }
        if (listScroll != null) listScroll.scrollTo(0, 0);
    }

    private void stateBlock(String title, String detail,
            String actionLabel, View.OnClickListener action) {
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dpI(24), dpI(32), dpI(24), dpI(32));
        TextView t = text(title, 15, TEXT, true);
        t.setGravity(Gravity.CENTER);
        col.addView(t);
        if (detail != null && detail.length() > 0) {
            TextView d = text(detail, 11, TEXT3, false);
            d.setGravity(Gravity.CENTER);
            d.setPadding(0, dpI(6), 0, 0);
            col.addView(d);
        }
        if (actionLabel != null && action != null) {
            TextView btn = text(actionLabel, 13, ON_ACCENT, true);
            btn.setGravity(Gravity.CENTER);
            btn.setBackground(rounded(ACCENT, 8, 0, 0));
            btn.setOnClickListener(action);
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(dpI(120), dpI(44));
            lp.topMargin = dpI(16);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            col.addView(btn, lp);
        }
        listBox.addView(col, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void renderEmpty() {
        if (lastQuery.length() == 0) {
            stateBlock("搜索第一首歌",
                    "输入歌名或歌手，多音源合并搜索", null, null);
        } else {
            stateBlock("没有找到「" + lastQuery + "」",
                    "换个关键词，或只搜歌名试试", "重新搜索",
                    new View.OnClickListener() {
                public void onClick(View v) { submit(); }
            });
        }
    }

    private void renderLoading() {
        stateBlock("多音源搜索中…",
                lastQuery.length() > 0
                        ? "「" + lastQuery + "」" : null,
                null, null);
        // Skeleton rows (§6: surface blocks, no shimmer
        // dependency) under the loading label.
        for (int i = 0; i < 5; i++) {
            View sk = new View(getContext());
            sk.setBackground(rounded(SURFACE, 8, 0, 0));
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpI(36));
            lp.bottomMargin = dpI(8);
            listBox.addView(sk, lp);
        }
    }

    private void renderError(String message) {
        stateBlock("搜索失败",
                message != null && message.trim().length() > 0
                        ? message.trim()
                        : "网络或音源暂时不可用，已有内容不受影响",
                "重试", new View.OnClickListener() {
            public void onClick(View v) { submit(); }
        });
    }

    private void renderRows(List<String[]> rows) {
        for (int i = 0; i < rows.size(); i++) {
            final int index = i;
            String[] r = rows.get(i);
            String name = r != null && r.length > 0 && r[0] != null
                    ? r[0] : "";
            String sub = r != null && r.length > 1 && r[1] != null
                    ? r[1] : "";
            String dur = r != null && r.length > 2 && r[2] != null
                    ? r[2] : "";
            String mark = r != null && r.length > 3 && r[3] != null
                    ? r[3] : "";
            boolean playing = "playing".equals(mark);
            boolean unplayable = "unplayable".equals(mark);

            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dpI(12), 0, dpI(12), 0);
            if (playing) row.setBackground(
                    rounded(ACCENT_DIM, 8, 0, 0));

            TextView no = text(playing ? "▶" : String.valueOf(i + 1),
                    11, playing ? ACCENT : TEXT3, playing);
            no.setGravity(Gravity.CENTER);
            row.addView(no, new LinearLayout.LayoutParams(
                    dpI(36), LinearLayout.LayoutParams.MATCH_PARENT));

            LinearLayout col = new LinearLayout(getContext());
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_VERTICAL);
            TextView nameView = text(name, 13,
                    unplayable ? DISABLED
                            : playing ? ACCENT : TEXT,
                    playing);
            nameView.setSingleLine(true);
            nameView.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(nameView);
            String subText = unplayable
                    ? (sub.length() > 0 ? sub + " · 无法播放"
                            : "无法播放")
                    : sub;
            if (subText.length() > 0) {
                TextView subView = text(subText, 11,
                        unplayable ? DISABLED : TEXT3, false);
                subView.setSingleLine(true);
                subView.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(subView);
            }
            row.addView(col, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            if (dur.length() > 0) {
                TextView durView = text(dur, 11, TEXT3, false);
                LinearLayout.LayoutParams dlp =
                        new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                dlp.leftMargin = dpI(12);
                row.addView(durView, dlp);
            }

            if (!unplayable) {
                row.setOnClickListener(
                        new View.OnClickListener() {
                    public void onClick(View v) {
                        if (cb != null) cb.onSelect(index);
                    }
                });
            }
            // Row height 44 (§6), hairline separator below.
            listBox.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpI(44)));
            View hair = new View(getContext());
            hair.setBackgroundColor(LINE);
            listBox.addView(hair, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpI(1)));
        }
    }
}
