// NOTE: no package decl on purpose -- compiled in root
// package (needs klchat root class), smali descriptor
// renamed to com.klmusic.app.kluichat at injection (same
// convention as klchatpage/klchatpagehost).
//
// KLUI chat page (job30 task85, search/chat slice).
// Landscape-first black theme from
// ~/workspace/klmusic/KLUI定版/KLUI定版方案.md §4.5/§5/§6/§7:
// pure-black matte, hairlines, small radii, mint accent
// only for own bubbles / primary action / selected tab.
// No COUI components, fixed black theme. The
// KLUI定版方案 is unapproved (待老大确认), so it
// does not exempt sliding lists from the shared
// feather blur (job54 task135 rework).
//
// Business logic is NOT rewritten: this page reuses the
// existing klchat public API exactly as klchatpage does
// (klchat.request/body/Cb, enc, idString/idValue,
// loggedIn, cachedPublic/cachedConversations,
// loadAvatar, pinnedText, roomDisabledNow/slow/cooldown
// helpers, setOpenChat, setUnread). Protocol paths are
// the existing ones: /api/chat/public, /api/chat/private,
// /api/chat/temp, /api/chat/conversations,
// /api/chat/check, /api/chat/read, /api/chat/recall.
// Existing rules kept, only re-skinned: public/friends/
// temp tabs, only nickname/avatar shown (never email),
// long-press copy/quote/recall/report, avatar tap
// profile card (私聊/临时聊天/加好友/举报 entry), links
// renamed 网页链接 in bubbles (share-song links render
// as 🎵 title - artist), trusted hosts open directly,
// other links warn before opening (same口径 as
// klchatpage), report via POST /api/chat/report,
// banned-word check + confirm before send, 256-char cap,
// mute/slow/room-disabled input disabling with reason,
// opaque pinned notice bar above the list.
// Interface style (COUI vs KLUI) is decided by the base
// (com.klmusic.app.kluibase.isKlui(Context)); being
// instantiated means KLUI. Constructor/handleBack/
// openFromNotify mirror klchatpage so the base can swap
// pages without changing host code.
//
// Landscape contract: header, segment, pinned/warn bars,
// quote bar and input row are fixed bands; the message
// list is the only weighted region between them, so the
// input never overlays messages and the list stays
// scrollable with the IME up (host adjustResize).
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public final class kluichat extends FrameLayout {
    // KLUI palette: aliases into the shared kluibase
    // theme (single source, no second hardcoded palette;
    // same aliases as kluisearch). kluibase has no FOCUS
    // (#7FF0C8 in the spec) yet, so the focus ring uses
    // ACCENT until the base adds it.
    static final int BG0 = kluibase.BG0;
    static final int BG1 = kluibase.BG1;
    static final int SURFACE = kluibase.SURFACE;
    static final int SURFACE2 = kluibase.SURFACE2;
    static final int SURFACE3 = kluibase.SURFACE3;
    static final int LINE = kluibase.LINE;
    static final int TEXT = kluibase.TEXT;
    static final int TEXT2 = kluibase.TEXT2;
    static final int TEXT3 = kluibase.TEXT3;
    static final int ACCENT = kluibase.ACCENT;
    static final int ACCENT_DIM = kluibase.ACCENT_DIM;
    static final int ON_ACCENT = kluibase.ON_ACCENT;
    static final int INFO = kluibase.INFO;
    static final int WARNING = kluibase.WARNING;
    static final int ERROR = kluibase.ERROR;
    static final int FOCUS = kluibase.ACCENT;
    static final int DISABLED = kluibase.DISABLED;

    private final boolean embedded;
    private final Runnable onClose;
    private final float dp;
    private final Handler handler =
            new Handler(Looper.getMainLooper());

    private TextView titleView;
    private TextView[] segBtns = new TextView[3];
    private TextView pinnedBar;
    private TextView warnBar;
    private FrameLayout content;
    private ScrollView msgScroll;
    private LinearLayout msgBox;
    private LinearLayout inputBand;
    private EditText input;
    private TextView clearBtn;
    private TextView sendBtn;
    private TextView countBar;
    private LinearLayout quoteBar;
    private TextView quoteLabel;
    private FrameLayout overlay;

    private int tab;               // 0 public 1 friends 2 temp
    private String chatKind = null; // null=public/list,
                                    // "private"/"temp"
    private String chatWith = "";
    private Object chatWithRaw = "";
    private String chatNick = "";
    private String meId = "";
    private String lastMsgId = "0";
    private final Set<String> seenMsgIds =
            new HashSet<String>();
    private boolean fetching = false;
    private boolean sending = false;
    private boolean destroyed = false;
    private long bubbleMenuAtMs = 0L;
    private String quoteText = "";
    private String quoteNickname = "";
    private Object quoteMsgRaw = null;

    private final Runnable poll = new Runnable() {
        public void run() {
            if (destroyed) return;
            if (chatKind != null || tab == 0) {
                if (msgBox != null) fetchMessages(false);
            } else {
                refreshConversations(false);
            }
            applyCooldownUi();
            handler.postDelayed(this, 2500L);
        }
    };

    public kluichat(Context ctx, boolean embedded,
            int initialTab, Runnable onClose) {
        super(ctx);
        this.embedded = embedded;
        this.onClose = onClose;
        this.dp = getResources().getDisplayMetrics().density;
        this.tab = initialTab >= 0 && initialTab <= 2
                ? initialTab : 0;
        build();
        showTab(tab);
        handler.postDelayed(poll, 2500L);
    }

    /** Shell mount entry (kluishell reflection):
     *  public static View createView(Activity). Chat is
     *  fully wired through klchat, no placeholder. */
    public static View createView(final Activity act) {
        return new kluichat(act, true, 0, new Runnable() {
            public void run() { act.onBackPressed(); }
        });
    }

    @Override protected void onDetachedFromWindow() {
        destroyed = true;
        handler.removeCallbacks(poll);
        try { klchat.setOpenChat("", ""); }
        catch (Throwable ignored) {}
        super.onDetachedFromWindow();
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

    private void toast(String s) {
        Toast.makeText(getContext(), s,
                Toast.LENGTH_SHORT).show();
    }

    // ---------- chrome ----------
    private void build() {
        setBackgroundColor(BG0);
        LinearLayout main = new LinearLayout(getContext());
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dpI(24), dpI(12), dpI(24), dpI(12));
        addView(main, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Header: back/close (44 touch) + title + segment.
        // Landscape: segment lives in the header row so the
        // short height goes to messages (§4.5 segment 32).
        LinearLayout topRow = new LinearLayout(getContext());
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = text("✕", 16, TEXT2, false);
        back.setGravity(Gravity.CENTER);
        back.setBackground(rounded(SURFACE2, 8, LINE, 1));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (chatKind != null) backToList();
                else if (onClose != null) onClose.run();
            }
        });
        topRow.addView(back, new LinearLayout.LayoutParams(
                dpI(44), dpI(44)));
        titleView = text(embedded ? "聊天" : "聊天室", 20, TEXT, true);
        LinearLayout.LayoutParams titleLp =
                new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.leftMargin = dpI(12);
        topRow.addView(titleView, titleLp);

        String[] labels = {"公开", "私聊", "临时"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView seg = text(labels[i], 13, TEXT3, false);
            seg.setGravity(Gravity.CENTER);
            seg.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (chatKind == null && tab != idx)
                        showTab(idx);
                }
            });
            segBtns[i] = seg;
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(dpI(72), dpI(36));
            lp.leftMargin = dpI(8);
            topRow.addView(seg, lp);
        }
        main.addView(topRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // Pinned notice: opaque band above the list, in
        // normal layout flow (never overlays messages).
        pinnedBar = text("", 12, TEXT2, false);
        pinnedBar.setBackground(rounded(SURFACE2, 6, LINE, 1));
        pinnedBar.setPadding(dpI(12), dpI(6), dpI(12), dpI(6));
        pinnedBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams pinLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        pinLp.topMargin = dpI(8);
        main.addView(pinnedBar, pinLp);

        warnBar = text("", 12, WARNING, false);
        warnBar.setBackground(rounded(SURFACE, 6, WARNING, 1));
        warnBar.setPadding(dpI(12), dpI(6), dpI(12), dpI(6));
        warnBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams warnLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        warnLp.topMargin = dpI(8);
        main.addView(warnBar, warnLp);

        content = new FrameLayout(getContext());
        main.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Input band (message views only; hidden on lists).
        inputBand = new LinearLayout(getContext());
        inputBand.setOrientation(LinearLayout.VERTICAL);
        countBar = text("", 11, TEXT3, false);
        countBar.setGravity(Gravity.END);
        countBar.setVisibility(View.GONE);
        inputBand.addView(countBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        quoteBar = new LinearLayout(getContext());
        quoteBar.setOrientation(LinearLayout.HORIZONTAL);
        quoteBar.setGravity(Gravity.CENTER_VERTICAL);
        quoteBar.setBackground(rounded(SURFACE, 6, LINE, 1));
        quoteBar.setPadding(dpI(12), dpI(4), dpI(4), dpI(4));
        quoteBar.setVisibility(View.GONE);
        quoteLabel = text("", 11, TEXT3, false);
        quoteLabel.setSingleLine(true);
        quoteLabel.setEllipsize(TextUtils.TruncateAt.END);
        quoteBar.addView(quoteLabel, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView quoteCancel = text("✕", 13, TEXT2, false);
        quoteCancel.setGravity(Gravity.CENTER);
        quoteCancel.setOnClickListener(
                new View.OnClickListener() {
            public void onClick(View v) { clearQuote(); }
        });
        quoteBar.addView(quoteCancel,
                new LinearLayout.LayoutParams(dpI(44), dpI(36)));
        LinearLayout.LayoutParams quoteLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        quoteLp.bottomMargin = dpI(8);
        inputBand.addView(quoteBar, quoteLp);

        // Input row: same capsule language as kluisearch.
        LinearLayout inputRow = new LinearLayout(getContext());
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        final FrameLayout capsule = new FrameLayout(getContext());
        capsule.setBackground(rounded(SURFACE, 8, LINE, 1));
        input = new EditText(getContext());
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setHint("发消息…");
        input.setHintTextColor(TEXT3);
        input.setTextColor(TEXT);
        input.setTextSize(14);
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setPadding(dpI(14), dpI(6), dpI(44), dpI(6));
        input.setMinHeight(dpI(44));
        input.setMaxLines(3);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v,
                    int actionId, android.view.KeyEvent e) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendMessage();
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
                int count = s.toString().codePointCount(
                        0, ((CharSequence)s).length());
                if (count >= 200) {
                    countBar.setVisibility(View.VISIBLE);
                    countBar.setText(count >= 256
                            ? "已达上限 " + count + "/256"
                            : count + "/256");
                    countBar.setTextColor(count >= 256
                            ? ERROR : TEXT3);
                } else {
                    countBar.setVisibility(View.GONE);
                }
            }
        });
        capsule.addView(input, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        clearBtn = text("✕", 14, TEXT2, false);
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setVisibility(View.GONE);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { input.setText(""); }
        });
        FrameLayout.LayoutParams clearLp =
                new FrameLayout.LayoutParams(dpI(44), dpI(44));
        clearLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        capsule.addView(clearBtn, clearLp);
        inputRow.addView(capsule, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        sendBtn = text("发送", 14, ON_ACCENT, true);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setBackground(rounded(ACCENT, 8, 0, 0));
        sendBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { sendMessage(); }
        });
        LinearLayout.LayoutParams sendLp =
                new LinearLayout.LayoutParams(dpI(80), dpI(44));
        sendLp.leftMargin = dpI(12);
        inputRow.addView(sendBtn, sendLp);
        inputBand.addView(inputRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        main.addView(inputBand, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // Overlay host for menus/dialogs/profile (KLUI
        // skin, scrim rgba(0,0,0,0.64), no blur).
        overlay = new FrameLayout(getContext());
        overlay.setVisibility(View.GONE);
        addView(overlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        refreshSegment();
    }

    private void refreshSegment() {
        for (int i = 0; i < 3; i++) {
            boolean sel = chatKind == null && tab == i;
            segBtns[i].setTextColor(sel ? ON_ACCENT : TEXT3);
            segBtns[i].setBackground(sel
                    ? rounded(ACCENT, 8, 0, 0)
                    : rounded(SURFACE, 8, LINE, 1));
        }
    }

    // ---------- navigation (mirrors klchatpage) ----------
    public boolean handleBack() {
        if (overlay != null
                && overlay.getVisibility() == View.VISIBLE) {
            hideOverlay();
            return true;
        }
        if (input != null && input.hasFocus()) {
            hideKeyboard();
            return true;
        }
        if (chatKind != null) {
            backToList();
            return true;
        }
        return false;
    }

    public void openFromNotify(String kind, String peer,
            String nick) {
        try {
            if (kind == null || "public".equals(kind)
                    || peer == null || peer.length() == 0) {
                showTab(0);
                return;
            }
            tab = "temp".equals(kind) ? 2 : 1;
            JSONObject person = new JSONObject();
            try {
                person.put("userId", Long.parseLong(peer));
            } catch (Throwable t) {
                person.put("userId", peer);
            }
            person.put("nickname",
                    nick == null || nick.length() == 0
                            ? "用户" : nick);
            openChat("temp".equals(kind) ? "temp" : "private",
                    person);
        } catch (Throwable ignored) {}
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

    private void showTab(int idx) {
        tab = idx;
        chatKind = null;
        chatWith = "";
        clearQuote();
        titleView.setText(idx == 0 ? "公开聊天室"
                : idx == 1 ? "好友与私聊" : "临时聊天");
        refreshSegment();
        try {
            klchat.setOpenChat(idx == 0 ? "public" : "", "");
        } catch (Throwable ignored) {}
        if (!klchat.loggedIn()) {
            inputBand.setVisibility(View.GONE);
            showState("请先登录后再使用聊天室", null);
            return;
        }
        if (idx == 0) {
            buildMessageView();
            fetchMessages(true);
        } else {
            inputBand.setVisibility(View.GONE);
            refreshConversations(true);
        }
        applyCooldownUi();
    }

    private void backToList() {
        int back = "temp".equals(chatKind) ? 2 : 1;
        showTab(back);
    }

    private void openChat(String kind, JSONObject person) {
        chatKind = kind;
        chatWith = klchat.idString(person, "userId");
        chatWithRaw = klchat.idValue(person, "userId");
        chatNick = person.optString("nickname", "用户");
        tab = "temp".equals(kind) ? 2 : 1;
        try { klchat.setOpenChat(kind, chatWith); }
        catch (Throwable ignored) {}
        titleView.setText(chatNick
                + ("temp".equals(kind) ? "（临时聊天）" : ""));
        refreshSegment();
        buildMessageView();
        fetchMessages(true);
        markRead();
        applyCooldownUi();
    }

    // ---------- states / lists ----------
    private void showState(String msg,
            final Runnable retry) {
        content.removeAllViews();
        msgBox = null;
        msgScroll = null;
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dpI(24), dpI(32), dpI(24), dpI(32));
        TextView t = text(msg, 15, TEXT, true);
        t.setGravity(Gravity.CENTER);
        col.addView(t);
        if (retry != null) {
            TextView btn = text("重试", 13, ON_ACCENT, true);
            btn.setGravity(Gravity.CENTER);
            btn.setBackground(rounded(ACCENT, 8, 0, 0));
            btn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { retry.run(); }
            });
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(dpI(120), dpI(44));
            lp.topMargin = dpI(16);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            col.addView(btn, lp);
        }
        content.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private LinearLayout listScroll() {
        content.removeAllViews();
        msgBox = null;
        msgScroll = null;
        ScrollView scroll = new ScrollView(getContext());
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dpI(8), 0, dpI(8));
        scroll.addView(col, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        // Feather blur top/bottom over the
        // conversation list (job54 task135 rework,
        // severe 2): blur only, no white base,
        // transparent at the very top/bottom,
        // non-clickable; header/segment/input bands
        // sit outside this wrap.
        FrameLayout scrollWrap =
                new FrameLayout(getContext());
        scrollWrap.addView(scroll,
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        klcouiui.addFeather(scrollWrap, true, dp);
        content.addView(scrollWrap,
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        return col;
    }

    private View avatarView(String nickname, String avatar,
            int sizeDp) {
        final FrameLayout holder = new FrameLayout(getContext());
        TextView initial = text(
                nickname != null && nickname.length() > 0
                        ? nickname.substring(0, 1) : "用",
                14, TEXT2, true);
        initial.setGravity(Gravity.CENTER);
        initial.setBackground(rounded(SURFACE3, 8, 0, 0));
        holder.addView(initial, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        final ImageView img = new ImageView(getContext());
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        holder.addView(img, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        if (avatar != null && avatar.length() > 0) {
            try {
                klchat.loadAvatar(avatar,
                        new klchat.AvatarCb() {
                    public void on(final Bitmap bmp) {
                        holder.post(new Runnable() {
                            public void run() {
                                if (bmp != null)
                                    img.setImageBitmap(bmp);
                            }
                        });
                    }
                });
            } catch (Throwable ignored) {}
        }
        holder.setLayoutParams(new LinearLayout.LayoutParams(
                dpI(sizeDp), dpI(sizeDp)));
        return holder;
    }

    private LinearLayout personRow(final JSONObject p,
            boolean showUnread, final String openKind) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(rounded(SURFACE, 10, LINE, 1));
        row.setPadding(dpI(12), dpI(8), dpI(12), dpI(8));
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dpI(8);
        row.setLayoutParams(lp);
        row.addView(avatarView(p.optString("nickname", "用户"),
                p.optString("avatar", ""), 44));
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp =
                new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dpI(12);
        col.setLayoutParams(clp);
        TextView name = text(p.optString("nickname", "用户"),
                14, TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(name);
        String last = p.optString("lastText", "");
        if (p.optBoolean("lastRecalled", false))
            last = "该消息已被撤回";
        else last = renameLinksPlain(last);
        if (last.length() == 0 && showUnread) last = "暂无消息";
        if (last.length() > 0) {
            TextView lv = text(last, 12, TEXT3, false);
            lv.setMaxLines(1);
            lv.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(lv);
        }
        row.addView(col);
        int unread = showUnread ? p.optInt("unread", 0) : 0;
        if (unread > 0) {
            TextView badge = text(String.valueOf(unread),
                    11, ON_ACCENT, true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(rounded(ACCENT, 10, 0, 0));
            badge.setPadding(dpI(7), dpI(2), dpI(7), dpI(2));
            row.addView(badge);
        }
        if (openKind != null) {
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    openChat(openKind, p);
                }
            });
        }
        return row;
    }

    private void refreshConversations(final boolean initial) {
        if (destroyed || chatKind != null) return;
        if (initial) {
            JSONObject cache = null;
            try { cache = klchat.cachedConversations(); }
            catch (Throwable ignored) {}
            if (cache != null) buildConvView(cache);
            else showState("加载中…", null);
        }
        final int tabAtStart = tab;
        klchat.request("GET", "/api/chat/conversations", null,
                new klchat.Cb() {
            public void onOk(JSONObject root) {
                if (destroyed || chatKind != null
                        || tab != tabAtStart) return;
                try {
                    klchat.setUnread(
                            root.optInt("unreadTotal", 0));
                } catch (Throwable ignored) {}
                Object me = root.opt("me");
                if (me instanceof JSONObject)
                    meId = klchat.idString(
                            (JSONObject) me, "userId");
                else if (me != null && meId.length() == 0)
                    meId = String.valueOf(me);
                buildConvView(root);
            }
            public void onErr(String msg) {
                if (destroyed || !initial || chatKind != null
                        || tab != tabAtStart) return;
                showState("加载失败：" + msg, new Runnable() {
                    public void run() {
                        showState("加载中…", null);
                        refreshConversations(true);
                    }
                });
            }
        });
    }

    private void buildConvView(JSONObject root) {
        LinearLayout col = listScroll();
        if (tab == 2) {
            TextView notice = text(
                    "临时聊天：消息将在24小时后消失",
                    12, WARNING, false);
            notice.setBackground(rounded(SURFACE, 6, LINE, 1));
            notice.setPadding(dpI(12), dpI(8), dpI(12), dpI(8));
            LinearLayout.LayoutParams nlp =
                    new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            nlp.bottomMargin = dpI(8);
            col.addView(notice, nlp);
            JSONArray temp = root.optJSONArray("temp");
            if (temp == null || temp.length() == 0) {
                col.addView(text("还没有临时聊天。在公开聊天室点"
                        + "对方头像，选择「临时聊天」即可开始，"
                        + "不用先加好友。", 13, TEXT3, false));
                return;
            }
            for (int i = 0; i < temp.length(); i++) {
                JSONObject t = temp.optJSONObject(i);
                if (t != null) col.addView(
                        personRow(t, true, "temp"));
            }
            return;
        }
        JSONArray requests = root.optJSONArray("requests");
        if (requests != null && requests.length() > 0) {
            col.addView(text("好友申请", 13, TEXT2, true));
            for (int i = 0; i < requests.length(); i++) {
                final JSONObject r = requests.optJSONObject(i);
                if (r == null) continue;
                LinearLayout row = personRow(r, false, null);
                row.addView(smallBtn("同意", true,
                        new View.OnClickListener() {
                    public void onClick(View v) {
                        respondRequest(r, true);
                    }
                }));
                row.addView(smallBtn("拒绝", false,
                        new View.OnClickListener() {
                    public void onClick(View v) {
                        respondRequest(r, false);
                    }
                }));
                col.addView(row);
            }
        }
        TextView head = text("好友", 13, TEXT2, true);
        head.setPadding(0, dpI(8), 0, dpI(8));
        col.addView(head);
        JSONArray friends = root.optJSONArray("friends");
        if (friends == null || friends.length() == 0) {
            col.addView(text("还没有好友。在公开聊天室点对方"
                    + "头像，就可以加好友或临时聊天。",
                    13, TEXT3, false));
            return;
        }
        for (int i = 0; i < friends.length(); i++) {
            JSONObject f = friends.optJSONObject(i);
            if (f != null) col.addView(
                    personRow(f, true, "private"));
        }
    }

    private TextView smallBtn(String label, boolean primary,
            View.OnClickListener click) {
        TextView b = text(label, 13,
                primary ? ON_ACCENT : TEXT2, primary);
        b.setGravity(Gravity.CENTER);
        b.setBackground(primary
                ? rounded(ACCENT, 8, 0, 0)
                : rounded(SURFACE2, 8, LINE, 1));
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(dpI(72), dpI(44));
        lp.leftMargin = dpI(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void respondRequest(JSONObject r,
            boolean accept) {
        Object reqId = klchat.idValue(r, "requestId");
        if (String.valueOf(reqId).length() == 0)
            reqId = klchat.idValue(r, "id");
        klchat.request("POST", "/api/chat/friend/respond",
                klchat.body("requestId", reqId,
                        "accept", Boolean.valueOf(accept)),
                new klchat.Cb() {
            public void onOk(JSONObject root) {
                if (!destroyed) refreshConversations(true);
            }
            public void onErr(String msg) {
                if (!destroyed) toast("操作失败：" + msg);
            }
        });
    }

    // ---------- messages ----------
    private void buildMessageView() {
        content.removeAllViews();
        seenMsgIds.clear();
        lastMsgId = "0";
        msgScroll = new ScrollView(getContext());
        msgScroll.setFillViewport(true);
        msgBox = new LinearLayout(getContext());
        msgBox.setOrientation(LinearLayout.VERTICAL);
        msgBox.setPadding(0, dpI(8), 0, dpI(8));
        msgScroll.addView(msgBox, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        // Feather blur top/bottom over the message
        // list (job54 task135 rework, severe 2):
        // blur only, no white base, transparent at
        // the very top/bottom (first/last messages
        // clear), non-clickable; the resident input
        // band sits below this wrap, outside the
        // band bounds.
        FrameLayout msgWrap = new FrameLayout(getContext());
        msgWrap.addView(msgScroll,
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        klcouiui.addFeather(msgWrap, true, dp);
        content.addView(msgWrap, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        inputBand.setVisibility(View.VISIBLE);
        input.setHint(chatKind == null
                ? "在公开聊天室发消息…" : "发消息…");
        msgBox.addView(text("加载中…", 13, TEXT3, false));
    }

    private String messagesPath() {
        if (chatKind == null)
            return "/api/chat/public?after="
                    + klchat.enc(lastMsgId) + "&limit=50";
        return "/api/chat/" + chatKind + "?with="
                + klchat.enc(chatWith) + "&after="
                + klchat.enc(lastMsgId) + "&limit=50";
    }

    private void fetchMessages(final boolean initial) {
        if (fetching || destroyed || msgBox == null) return;
        if (initial && chatKind == null) {
            JSONObject cache = null;
            try { cache = klchat.cachedPublic(); }
            catch (Throwable ignored) {}
            if (cache != null) {
                msgBox.removeAllViews();
                if (renderMessages(cache) > 0)
                    scrollToBottom();
            }
        }
        fetching = true;
        final String kindSnap = chatKind;
        final int tabSnap = tab;
        final LinearLayout boxSnap = msgBox;
        klchat.request("GET", messagesPath(), null,
                new klchat.Cb() {
            public void onOk(JSONObject root) {
                fetching = false;
                if (destroyed || msgBox != boxSnap) return;
                if (kindSnap == null
                        ? (chatKind != null || tab != tabSnap)
                        : !kindSnap.equals(chatKind)) return;
                if (initial && seenMsgIds.isEmpty())
                    msgBox.removeAllViews();
                int added = renderMessages(root);
                applyCooldownUi();
                if (initial && seenMsgIds.isEmpty()) {
                    TextView empty = text(kindSnap == null
                            ? "还没有消息，来发第一条吧"
                            : "还没有消息，打个招呼吧",
                            13, TEXT3, false);
                    empty.setGravity(Gravity.CENTER);
                    empty.setPadding(0, dpI(24), 0, dpI(24));
                    msgBox.addView(empty);
                }
                if (added > 0) {
                    scrollToBottom();
                    if (chatKind != null && !initial)
                        markRead();
                }
            }
            public void onErr(String msg) {
                fetching = false;
                if (destroyed || !initial
                        || msgBox != boxSnap) return;
                msgBox.removeAllViews();
                TextView err = text("加载失败：" + msg
                        + "\n点这里重试", 13, ERROR, false);
                err.setGravity(Gravity.CENTER);
                err.setPadding(0, dpI(24), 0, dpI(24));
                err.setOnClickListener(
                        new View.OnClickListener() {
                    public void onClick(View v) {
                        msgBox.removeAllViews();
                        msgBox.addView(text("加载中…",
                                13, TEXT3, false));
                        fetchMessages(true);
                    }
                });
                msgBox.addView(err);
            }
        });
    }

    private int renderMessages(JSONObject root) {
        JSONArray arr = root == null ? null
                : root.optJSONArray("messages");
        if (arr == null) return 0;
        int added = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject m = arr.optJSONObject(i);
            if (m != null && appendMessage(m)) added++;
        }
        return added;
    }

    private boolean appendMessage(final JSONObject m) {
        String id = klchat.idString(m, "id");
        if (id.length() > 0) {
            if (seenMsgIds.contains(id)) return false;
            seenMsgIds.add(id);
            try {
                if (Long.parseLong(id)
                        > Long.parseLong(lastMsgId))
                    lastMsgId = id;
            } catch (Throwable ignored) {
                lastMsgId = id;
            }
        }
        final String userId = klchat.idString(m, "userId");
        final Object userIdRaw = klchat.idValue(m, "userId");
        final String nickname = m.optString("nickname", "用户");
        final String avatar = m.optString("avatar", "");
        final String body = m.optString("text", "");
        final boolean mine = m.has("mine")
                ? m.optBoolean("mine", false)
                : meId.length() > 0 && meId.equals(userId);
        boolean recalled = m.optBoolean("recalled", false)
                || (m.has("recalledAt")
                        && !m.isNull("recalledAt"));
        boolean flagged = !recalled
                && (m.optBoolean("flagged", false)
                        || m.optBoolean("banned", false)
                        || m.optBoolean("profanity", false)
                        || m.optBoolean("violation", false));

        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(mine ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams rowLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dpI(10);
        row.setLayoutParams(rowLp);

        View av = avatarView(nickname, avatar, 36);
        av.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showProfile(nickname, avatar, userId,
                        userIdRaw, mine,
                        klchat.idValue(m, "id"));
            }
        });

        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(mine ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams colLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        colLp.leftMargin = dpI(8);
        colLp.rightMargin = dpI(8);
        col.setLayoutParams(colLp);
        String nameLabel = nickname
                + (m.optBoolean("pinned", false) ? "  置顶" : "");
        TextView nameView = text(nameLabel, 11, TEXT3, false);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(nameView);

        String quote = m.optString("quoteText", "");
        String quoteNick = m.optString("quoteNickname", "");
        String shown = recalled ? "该消息已被撤回"
                : quote.length() > 0
                        ? (quoteNick.length() > 0
                                ? quoteNick : "引用")
                                + "：" + quote + "\n" + body
                        : body;
        final TextView bubble = text(shown, 14,
                recalled ? TEXT3
                        : flagged ? ERROR
                        : mine ? TEXT : TEXT, false);
        bubble.setBackground(rounded(
                recalled ? SURFACE2
                        : mine ? ACCENT_DIM : SURFACE,
                10, LINE, 1));
        bubble.setPadding(dpI(12), dpI(8), dpI(12), dpI(8));
        bubble.setMaxWidth(dpI(520));
        if (!recalled) {
            bubble.setOnLongClickListener(
                    new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    bubbleMenuAtMs =
                            System.currentTimeMillis();
                    showBubbleMenu(m, nickname, body, mine,
                            bubble);
                    return true;
                }
            });
            // URLs never show raw in the bubble: renamed
            // 网页链接 (share-song links as 🎵 title),
            // surrounding text kept -- klchatpage口径.
            applyLinks(bubble, shown, mine, flagged);
        }
        col.addView(bubble);

        if (mine) {
            row.addView(col);
            row.addView(av);
        } else {
            row.addView(av);
            row.addView(col);
        }
        msgBox.addView(row);
        return true;
    }


    private void scrollToBottom() {
        if (msgScroll == null) return;
        msgScroll.post(new Runnable() {
            public void run() {
                if (msgScroll != null)
                    msgScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void markRead() {
        if (chatKind == null) return;
        klchat.request("POST", "/api/chat/read",
                klchat.body("with", chatWithRaw,
                        "kind", chatKind), null);
    }

    // ---------- cooldown / pinned ----------
    private void applyCooldownUi() {
        String pin = "";
        try { pin = klchat.pinnedText; }
        catch (Throwable ignored) {}
        if (pin != null && pin.length() > 0
                && chatKind == null && tab == 0) {
            pinnedBar.setText("通知：" + pin);
            pinnedBar.setVisibility(View.VISIBLE);
        } else {
            pinnedBar.setVisibility(View.GONE);
        }
        if (input == null) return;
        String warn = null;
        if (chatKind == null && tab == 0
                && klchat.roomDisabledNow()) {
            long rem = klchat.roomDisabledRemainingMs();
            warn = "聊天页暂时被禁用"
                    + (rem > 0 ? "（剩余 "
                            + klchat.formatRemaining(rem)
                            + "）" : "");
        } else if (klchat.cooldownRemainingMs() > 0) {
            warn = "系统提示：" + klchat.cooldownLabel()
                    + "（剩余 " + klchat.formatRemaining(
                            klchat.cooldownRemainingMs()) + "）";
        } else if (chatKind == null && tab == 0
                && klchat.slowRemainingMs() > 0) {
            warn = "慢速模式：还需等待 "
                    + klchat.formatRemaining(
                            klchat.slowRemainingMs());
        }
        boolean enabled = warn == null;
        warnBar.setVisibility(enabled
                ? View.GONE : View.VISIBLE);
        if (!enabled) warnBar.setText(warn);
        input.setEnabled(enabled);
        sendBtn.setEnabled(enabled);
        sendBtn.setTextColor(enabled ? ON_ACCENT : DISABLED);
        sendBtn.setBackground(enabled
                ? rounded(ACCENT, 8, 0, 0)
                : rounded(SURFACE, 8, LINE, 1));
    }

    // ---------- send ----------
    private void clearQuote() {
        quoteText = "";
        quoteNickname = "";
        quoteMsgRaw = null;
        if (quoteBar != null)
            quoteBar.setVisibility(View.GONE);
    }

    private void sendMessage() {
        if (sending || input == null) return;
        applyCooldownUi();
        if (!input.isEnabled()) {
            toast(warnBar.getText() == null
                    ? "暂时不能发送"
                    : String.valueOf(warnBar.getText()));
            return;
        }
        final String body = input.getText() == null ? ""
                : input.getText().toString().trim();
        if (body.length() == 0) { toast("先输入内容"); return; }
        int count = body.codePointCount(0, body.length());
        if (count > 256) {
            toast("消息最多256字，当前" + count + "字");
            return;
        }
        sending = true;
        sendBtn.setText("发送中…");
        final String kindSnap = chatKind;
        final Object withSnap = chatWithRaw;
        // Server banned-word check first (same as COUI
        // page); hit = warn + confirm, never silent send.
        klchat.request("POST", "/api/chat/check",
                klchat.body("text", body), new klchat.Cb() {
            public void onOk(JSONObject root) {
                if (destroyed) return;
                JSONArray words = root.optJSONArray("words");
                if (words == null)
                    words = root.optJSONArray("matches");
                boolean hit = root.optBoolean("hit", false)
                        || root.optBoolean("banned", false)
                        || (words != null && words.length() > 0);
                if (hit) confirmBannedSend(body, kindSnap,
                        withSnap);
                else doSend(body, kindSnap, withSnap);
            }
            public void onErr(String msg) {
                // Check unreachable: COUI page falls back to
                // a local list; KLUI has no local list, so
                // ask instead of silently sending.
                if (destroyed) return;
                confirmBannedSend(body, kindSnap, withSnap);
            }
        });
    }

    private void confirmBannedSend(final String body,
            final String kindSnap, final Object withSnap) {
        showDialog("提醒",
                "可能含有违禁词，发送可能导致禁言，仍要发送吗？",
                "仍要发送", new Runnable() {
            public void run() {
                doSend(body, kindSnap, withSnap);
            }
        }, "取消", new Runnable() {
            public void run() { finishSend(); }
        });
    }

    private void finishSend() {
        sending = false;
        if (sendBtn != null) sendBtn.setText("发送");
    }

    private void doSend(final String body,
            final String kindSnap, final Object withSnap) {
        String path = kindSnap == null
                ? "/api/chat/public" : "/api/chat/" + kindSnap;
        JSONObject payload = kindSnap == null
                ? klchat.body("text", body)
                : klchat.body("with", withSnap, "text", body);
        final String sentQuote = quoteText;
        if (sentQuote.length() > 0) {
            try {
                payload.put("quoteText", sentQuote);
                payload.put("quoteNickname", quoteNickname);
                if (quoteMsgRaw != null) {
                    payload.put("quoteId", quoteMsgRaw);
                    payload.put("quoteMessageId", quoteMsgRaw);
                }
            } catch (Throwable ignored) {}
        }
        klchat.request("POST", path, payload, new klchat.Cb() {
            public void onOk(JSONObject root) {
                finishSend();
                if (destroyed) return;
                applyCooldownUi();
                if (input.getText() != null
                        && body.equals(input.getText()
                                .toString().trim()))
                    input.setText("");
                if (sentQuote.length() > 0
                        && sentQuote.equals(quoteText))
                    clearQuote();
                JSONObject m = root.optJSONObject("message");
                if (m != null && msgBox != null
                        && appendMessage(m))
                    scrollToBottom();
                else fetchMessages(false);
            }
            public void onErr(String msg) {
                finishSend();
                if (destroyed) return;
                applyCooldownUi();
                if (klchat.cooldownRemainingMs() <= 0)
                    toast("发送失败：" + msg);
            }
        });
    }

    // ---------- overlay: menu / dialog / profile ----------
    private void hideOverlay() {
        overlay.removeAllViews();
        overlay.setVisibility(View.GONE);
    }

    private LinearLayout overlayCard(String title) {
        overlay.removeAllViews();
        overlay.setBackgroundColor(Color.argb(163, 0, 0, 0));
        overlay.setVisibility(View.VISIBLE);
        overlay.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { hideOverlay(); }
        });
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(SURFACE2, 10, LINE, 1));
        card.setPadding(dpI(16), dpI(16), dpI(16), dpI(16));
        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {}
        });
        if (title != null) {
            TextView t = text(title, 15, TEXT, true);
            t.setPadding(0, 0, 0, dpI(8));
            card.addView(t);
        }
        FrameLayout.LayoutParams lp =
                new FrameLayout.LayoutParams(dpI(400),
                FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        overlay.addView(card, lp);
        return card;
    }

    private void menuRow(LinearLayout card, String label,
            int color, final Runnable action) {
        TextView row = text(label, 14, color, false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dpI(8), 0, dpI(8), 0);
        row.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                hideOverlay();
                if (action != null) action.run();
            }
        });
        card.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dpI(44)));
    }

    private void showDialog(String title, String detail,
            String okLabel, final Runnable ok,
            String cancelLabel, final Runnable cancel) {
        LinearLayout card = overlayCard(title);
        TextView d = text(detail, 13, TEXT2, false);
        d.setPadding(0, 0, 0, dpI(16));
        card.addView(d);
        LinearLayout btns = new LinearLayout(getContext());
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancelBtn = text(cancelLabel, 14, TEXT2, false);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setBackground(rounded(SURFACE, 8, LINE, 1));
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                hideOverlay();
                if (cancel != null) cancel.run();
            }
        });
        btns.addView(cancelBtn, new LinearLayout.LayoutParams(
                0, dpI(44), 1f));
        TextView okBtn = text(okLabel, 14, ON_ACCENT, true);
        okBtn.setGravity(Gravity.CENTER);
        okBtn.setBackground(rounded(ACCENT, 8, 0, 0));
        okBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                hideOverlay();
                if (ok != null) ok.run();
            }
        });
        LinearLayout.LayoutParams okLp =
                new LinearLayout.LayoutParams(0, dpI(44), 1f);
        okLp.leftMargin = dpI(12);
        btns.addView(okBtn, okLp);
        card.addView(btns);
    }

    private void showBubbleMenu(final JSONObject m,
            final String nickname, final String body,
            boolean mine, final TextView bubble) {
        LinearLayout card = overlayCard(null);
        menuRow(card, "复制", TEXT, new Runnable() {
            public void run() {
                try {
                    ClipboardManager cm = (ClipboardManager)
                            getContext().getSystemService(
                            Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(
                            ClipData.newPlainText("chat", body));
                    toast("已复制");
                } catch (Throwable t) {
                    toast("复制失败");
                }
            }
        });
        menuRow(card, "引用回复", TEXT, new Runnable() {
            public void run() {
                quoteText = body;
                quoteNickname = nickname;
                quoteMsgRaw = klchat.idValue(m, "id");
                quoteLabel.setText("引用 " + nickname
                        + "：" + body);
                quoteBar.setVisibility(View.VISIBLE);
                input.requestFocus();
            }
        });
        if (!mine) {
            menuRow(card, "举报", ERROR, new Runnable() {
                public void run() {
                    confirmReport(klchat.idValue(m, "id"));
                }
            });
        }
        if (mine) {
            menuRow(card, "撤回", ERROR, new Runnable() {
                public void run() {
                    klchat.request("POST", "/api/chat/recall",
                            klchat.body("messageId",
                                    klchat.idValue(m, "id")),
                            new klchat.Cb() {
                        public void onOk(JSONObject root) {
                            if (destroyed) return;
                            bubble.setText("该消息已被撤回");
                            bubble.setTextColor(TEXT3);
                            bubble.setBackground(rounded(
                                    SURFACE2, 10, LINE, 1));
                            bubble.setOnLongClickListener(null);
                            bubble.setOnClickListener(null);
                            bubble.setMovementMethod(null);
                        }
                        public void onErr(String msg) {
                            if (!destroyed)
                                toast("撤回失败：" + msg);
                        }
                    });
                }
            });
        }
        menuRow(card, "取消", TEXT3, null);
    }

    private void showProfile(final String nickname,
            String avatar, final String userId,
            final Object userIdRaw, boolean mine,
            final Object messageRaw) {
        LinearLayout card = overlayCard(null);
        LinearLayout head = new LinearLayout(getContext());
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(avatarView(nickname, avatar, 52));
        TextView name = text(nickname, 16, TEXT, true);
        LinearLayout.LayoutParams nameLp =
                new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        nameLp.leftMargin = dpI(12);
        head.addView(name, nameLp);
        card.addView(head);
        if (mine || userId.length() == 0
                || userId.equals(meId)) {
            menuRow(card, "关闭", TEXT3, null);
            return;
        }
        menuRow(card, "私聊", TEXT, new Runnable() {
            public void run() {
                openChat("private",
                        personJson(userIdRaw, nickname));
            }
        });
        menuRow(card, "临时聊天", TEXT, new Runnable() {
            public void run() {
                openChat("temp",
                        personJson(userIdRaw, nickname));
            }
        });
        menuRow(card, "举报", ERROR, new Runnable() {
            public void run() { confirmReport(messageRaw); }
        });
        menuRow(card, "加好友", TEXT, new Runnable() {
            public void run() {
                klchat.request("POST",
                        "/api/chat/friend/request",
                        klchat.body("userId", userIdRaw),
                        new klchat.Cb() {
                    public void onOk(JSONObject root) {
                        if (!destroyed) toast("好友申请已发送");
                    }
                    public void onErr(String msg) {
                        if (!destroyed)
                            toast("发送失败：" + msg);
                    }
                });
            }
        });
        menuRow(card, "取消", TEXT3, null);
    }

    private JSONObject personJson(Object userIdRaw,
            String nickname) {
        JSONObject p = new JSONObject();
        try {
            p.put("userId", userIdRaw);
            p.put("nickname", nickname);
        } catch (Throwable ignored) {}
        return p;
    }

    /** Report one message, same path as klchatpage
     *  confirmReport: POST /api/chat/report
     *  {messageId, reason:"用户举报"} (server mails the
     *  admin); only nickname/avatar ever shown, no email. */
    private void confirmReport(final Object messageRaw) {
        showDialog("举报", "举报这条消息？我们会核查处理。",
                "举报", new Runnable() {
            public void run() {
                klchat.request("POST", "/api/chat/report",
                        klchat.body("messageId", messageRaw,
                                "reason", "用户举报"),
                        new klchat.Cb() {
                    public void onOk(JSONObject root) {
                        if (!destroyed) toast("举报已提交");
                    }
                    public void onErr(String msg) {
                        if (!destroyed)
                            toast("失败：" + msg);
                    }
                });
            }
        }, "取消", null);
    }

    // ---------- hyperlinks (klchatpage口径, KLUI skin) --
    // Bubble URLs are never shown raw: each link renders
    // as 网页链接 (own /share song links as 🎵 title -
    // artist, tap-to-play), surrounding text kept. Only
    // http/https (www. upgraded to https); other schemes
    // stay plain text. Trusted hosts open directly, all
    // others warn first with the complete link.
    private static final java.util.regex.Pattern LINK_RE =
        java.util.regex.Pattern.compile(
            "(?i)(https?://|www\\.)[^\\s<>]+");

    /** Link boundary, mirrored from klchatpage
     *  trimLinkEnd: host must end in an English TLD;
     *  Chinese sentence text glued after the TLD is cut
     *  off; path/query keeps Chinese until whitespace or
     *  full-width punctuation. -1 = no link. */
    private static int trimLinkEnd(String raw) {
        int prefix = raw.toLowerCase(java.util.Locale.ROOT)
                .startsWith("www.") ? 0
                : raw.indexOf("://") + 3;
        if (prefix < 0) return -1;
        String rest = raw.substring(prefix);
        java.util.regex.Matcher h = java.util.regex.Pattern
                .compile("^(?:[A-Za-z0-9\\u4e00-\\u9fff-]+\\.)+"
                        + "[A-Za-z]{2,}(?::[0-9]+)?")
                .matcher(rest);
        if (!h.find()) return -1;
        int end = prefix + h.end();
        if (end < raw.length()) {
            char c = raw.charAt(end);
            if (c == '/' || c == '?' || c == '#') {
                int i = end;
                while (i < raw.length()) {
                    char ch = raw.charAt(i);
                    if (ch <= ' ' || ch == '<' || ch == '>'
                            || "。，！？；：、）】》〉」』"
                                    .indexOf(ch) >= 0)
                        break;
                    i++;
                }
                end = i;
                while (end > prefix && ")]}）］｝,.!?;:"
                        .indexOf(raw.charAt(end - 1)) >= 0)
                    end--;
            }
        }
        return end;
    }

    /** IDN/percent-encode, mirrored from klchatpage
     *  encodeLink so the browser gets a valid URL. */
    private static String encodeLink(String url) {
        try {
            int p = url.indexOf("://");
            if (p < 0) return url;
            int hostStart = p + 3;
            int hostEnd = url.length();
            for (int i = hostStart; i < url.length(); i++) {
                char c = url.charAt(i);
                if (c == '/' || c == '?' || c == '#'
                        || c == ':') { hostEnd = i; break; }
            }
            String host = java.net.IDN.toASCII(
                    url.substring(hostStart, hostEnd));
            String tail = url.substring(hostEnd);
            StringBuilder sb = new StringBuilder();
            sb.append(url.substring(0, hostStart)).append(host);
            for (int i = 0; i < tail.length(); i++) {
                char c = tail.charAt(i);
                if (c < 128) { sb.append(c); continue; }
                for (byte b : String.valueOf(c)
                        .getBytes("UTF-8"))
                    sb.append('%').append(String.format(
                            "%02X", b & 0xff));
            }
            return sb.toString();
        } catch (Throwable t) { return url; }
    }

    /** Trusted destinations, mirrored from klchatpage
     *  isTrustedLink: official site hosts (exact host)
     *  and github.com/ChinaKL; real URI parsing, no
     *  userinfo, default port only. Unparseable stays
     *  untrusted. */
    private static boolean isTrustedLink(String url) {
        try {
            java.net.URI u = new java.net.URI(url);
            String scheme = u.getScheme();
            if (scheme == null
                    || !(scheme.equalsIgnoreCase("https")
                         || scheme.equalsIgnoreCase("http")))
                return false;
            if (u.getUserInfo() != null) return false;
            String host = u.getHost();
            if (host == null) return false;
            int port = u.getPort();
            if (port != -1
                    && port != (scheme.equalsIgnoreCase("https")
                                ? 443 : 80))
                return false;
            if (host.equalsIgnoreCase("chinakl.qzz.io")
                    || host.equalsIgnoreCase("chinakl.github.io"))
                return true;
            if (host.equalsIgnoreCase("github.com")) {
                String path = u.getRawPath();
                if (path == null) return false;
                String p = path.toLowerCase(
                        java.util.Locale.ROOT);
                return p.equals("/chinakl")
                        || p.startsWith("/chinakl/");
            }
            return false;
        } catch (Throwable t) { return false; }
    }

    // klshare via reflection: the base wire build stubs
    // klchat/klplayer only, so a direct reference would
    // break its compile; the real klshare (root package)
    // is in the smali tree at runtime.
    private static Class<?> klshareClass() {
        try { return Class.forName("klshare"); }
        catch (Throwable t) {
            try {
                return Class.forName(
                        "com.klmusic.app.klshare");
            } catch (Throwable t2) { return null; }
        }
    }

    private static String[] parseShare(String url) {
        try {
            Class<?> c = klshareClass();
            if (c == null) return null;
            Object v = c.getMethod("parseShare",
                    String.class).invoke(null, url);
            return v instanceof String[] ? (String[]) v : null;
        } catch (Throwable t) { return null; }
    }

    private static void playShare(String url) {
        try {
            Class<?> c = klshareClass();
            if (c != null) c.getMethod("playShare",
                    String.class).invoke(null, url);
        } catch (Throwable ignored) {}
    }

    /** Plain-text rename for non-bubble previews
     *  (conversation last-message): links become
     *  网页链接, no click target. */
    private static String renameLinksPlain(String msg) {
        if (msg == null || msg.length() == 0) return msg;
        java.util.regex.Matcher m = LINK_RE.matcher(msg);
        StringBuilder sb = null;
        int pos = 0;
        while (m.find()) {
            int end = trimLinkEnd(m.group());
            if (end <= 0) continue;
            if (sb == null) sb = new StringBuilder();
            sb.append(msg.substring(pos, m.start()));
            sb.append("网页链接");
            pos = m.start() + end;
        }
        if (sb == null) return msg;
        sb.append(msg.substring(pos));
        return sb.toString();
    }

    /** Rename + linkify links inside the bubble text
     *  (msg is the tail of tv's text, as in klchatpage
     *  applyLinks; here the whole shown text incl. the
     *  quote line, so quoted URLs are renamed too). */
    private void applyLinks(TextView tv, String msg,
            boolean mine, boolean flagged) {
        if (msg == null || msg.length() == 0) return;
        CharSequence cur = tv.getText();
        int start = cur.length() - msg.length();
        if (start < 0 || !cur.toString().endsWith(msg)) return;
        java.util.regex.Matcher m = LINK_RE.matcher(msg);
        android.text.SpannableStringBuilder sb = null;
        int pos = 0;
        while (m.find()) {
            String raw = m.group();
            int end = trimLinkEnd(raw);
            if (end <= 0) continue;
            raw = raw.substring(0, end);
            final String url = encodeLink(
                    raw.toLowerCase(java.util.Locale.ROOT)
                    .startsWith("www.") ? "https://" + raw : raw);
            if (sb == null) {
                sb = new android.text.SpannableStringBuilder();
                sb.append(cur.subSequence(0, start));
            }
            final String[] share = parseShare(url);
            String seg = msg.substring(pos, m.start());
            if (share != null) {
                String full = "\uD83C\uDFB5 " + share[0]
                        + (share[1].length() > 0
                                ? " - " + share[1] : "");
                String bare = "\uD83C\uDFB5 " + share[0];
                if (seg.endsWith(full + "\n"))
                    seg = seg.substring(0,
                            seg.length() - full.length() - 1);
                else if (seg.endsWith(bare + "\n"))
                    seg = seg.substring(0,
                            seg.length() - bare.length() - 1);
            }
            sb.append(seg);
            final int linkColor = flagged ? ERROR : INFO;
            int ls = sb.length();
            if (share != null) {
                String label = "\uD83C\uDFB5 "
                        + (share[0].length() > 0
                                ? share[0] : "分享歌曲")
                        + (share[1].length() > 0
                                ? " - " + share[1] : "");
                sb.append(label);
                sb.setSpan(new ClickableSpan() {
                    @Override public void onClick(View v) {
                        if (System.currentTimeMillis()
                                - bubbleMenuAtMs < 700) return;
                        playShare(url);
                    }
                    @Override public void updateDrawState(
                            TextPaint tp) {
                        tp.setColor(linkColor);
                        tp.setUnderlineText(false);
                        tp.setFakeBoldText(true);
                    }
                }, ls, sb.length(), 33);
            } else {
                sb.append("网页链接");
                sb.setSpan(new ClickableSpan() {
                    @Override public void onClick(View v) {
                        if (System.currentTimeMillis()
                                - bubbleMenuAtMs < 700) return;
                        showLinkWarning(url);
                    }
                    @Override public void updateDrawState(
                            TextPaint tp) {
                        tp.setColor(linkColor);
                        tp.setUnderlineText(true);
                    }
                }, ls, sb.length(), 33);
            }
            pos = m.start() + end;
        }
        if (sb != null) {
            sb.append(msg.substring(pos));
            tv.setText(sb);
            tv.setMovementMethod(
                    LinkMovementMethod.getInstance());
            tv.setHighlightColor(0);
        }
    }

    private void openLink(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW,
                    Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Throwable t) {
            toast("打不开这个链接");
        }
    }

    /** Unknown-webpage warning (KLUI skin, same口径 as
     *  klchatpage showLinkWarning): consequences +
     *  complete link; only the red confirm hands the URL
     *  to the browser. Trusted links skip it. */
    private void showLinkWarning(final String url) {
        if (isTrustedLink(url)) { openLink(url); return; }
        LinearLayout card = overlayCard("未知网页");
        TextView warn = text(
                "⚠ 即将离开 KL音乐，前往未知网页",
                15, ERROR, true);
        card.addView(warn);
        TextView body = text(
                "这个链接来自聊天消息，KL音乐无法验证它的"
                + "安全性。前往后可能遇到：\n"
                + "· 钓鱼网站：假冒官方骗取账号、密码或验证码\n"
                + "· 财产损失：诱导充值、转账或扫码支付\n"
                + "· 恶意软件：诱导下载安装不明应用\n"
                + "· 隐私泄露：网站可能收集你的 IP、设备信息\n\n"
                + "请仔细核对下面的完整链接，确认无误后再"
                + "前往。不要在该页面输入账号密码或验证码。",
                13, TEXT2, false);
        body.setLineSpacing(0, 1.35f);
        body.setPadding(0, dpI(12), 0, 0);
        card.addView(body);
        TextView link = text(url, 13, INFO, false);
        link.setTextIsSelectable(true);
        link.setBackground(rounded(SURFACE, 8, LINE, 1));
        link.setPadding(dpI(12), dpI(10), dpI(12), dpI(10));
        LinearLayout.LayoutParams linkLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        linkLp.topMargin = dpI(14);
        card.addView(link, linkLp);
        LinearLayout btns = new LinearLayout(getContext());
        btns.setOrientation(LinearLayout.HORIZONTAL);
        TextView back = text("返回", 14, TEXT2, false);
        back.setGravity(Gravity.CENTER);
        back.setBackground(rounded(SURFACE, 8, LINE, 1));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { hideOverlay(); }
        });
        btns.addView(back, new LinearLayout.LayoutParams(
                0, dpI(44), 1f));
        TextView go = text("确认前往", 14, TEXT, true);
        go.setGravity(Gravity.CENTER);
        go.setBackground(rounded(ERROR, 8, 0, 0));
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                hideOverlay();
                openLink(url);
            }
        });
        LinearLayout.LayoutParams goLp =
                new LinearLayout.LayoutParams(0, dpI(44), 1f);
        goLp.leftMargin = dpI(12);
        btns.addView(go, goLp);
        LinearLayout.LayoutParams btnsLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        btnsLp.topMargin = dpI(16);
        card.addView(btns, btnsLp);
    }
}
