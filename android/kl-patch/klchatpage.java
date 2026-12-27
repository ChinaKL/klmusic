// NOTE: no package decl on purpose -- compiled in root
// package (needs klcompose root class), smali descriptor
// renamed to com.klmusic.app.klchatpage at injection
// (same as klmodelpage/klbindpage). Independent page:
// bottom-nav chat entry and settings entry both open
// klchatpagehost (embedded=false).
// No settings friend row (user correction).
// Compile stubs needed (build dir): klchatbtn, klchatdlg.
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.content.res.ColorStateList;
import android.text.SpannableString;
import android.text.TextUtils;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.PopupWindow;
import android.widget.EditText;
import android.widget.ProgressBar;
import java.util.ArrayList;
import java.util.Calendar;
import org.json.JSONArray;
import org.json.JSONObject;

/** Chatroom page (3.0.37): public room / friends+private /
 *  temp chat. Only nickname/avatar/userId are ever shown,
 *  never email.
 *  Style落点:
 *  A版 (COUI+凝光+拖动, klchatbtn material=true): top bar
 *    close/back/more balls, input-bar send button.
 *  B版 (COUI+拖动无凝光, klchatbtn material=false):
 *    segment switch, friend/temp/request row buttons.
 *  C版 (COUI静态, klchatdlg real COUI Dialog, material
 *    off): add-friend/block/report/remove-friend and
 *    recall confirmations.
 *  COUI Menu (user screenshot 3.0.44): avatar tap,
 *    bubble long-press, top-right ⋯ (section switch /
 *    chat manage) and admin/sanction pickers -- white
 *    24dp card popped at the anchor button position,
 *    vertical rows, selected light-blue + check.
 *    Native Views only inside the PopupWindow.
 *  Input (3.0.44): C版 static COUI search-box capsule
 *    (rounded, container fill, no 凝光/拖动); send
 *    ball in an unclipped overflow frame so its drag/
 *    glow is never cut by the input capsule.
 *  Chat is an independent page (klchatpagehost); the
 *    bottom-nav chat entry opens it, no in-page
 *    overlay. The three section buttons live in the
 *    top-right ⋯ expanded menu.
 *  D版 (极简兼容静态): offline/load-failed/empty states,
 *    temp-chat 24h notice bar, quote-reply bar.
 *  Message bubbles/list text are plain Views (not claimed
 *  as COUI), same honesty rule as klmodelpage.
 *  Polling: 1.2s incremental (after=lastId) for the
 *  visible conversation, 2.5s for the list tabs;
 *  callbacks land on the main thread. */
public final class klchatpage extends FrameLayout {
    private final boolean embedded;
    private final Runnable onClose;
    private klcompose closeBall;
    private klcompose manageBall;
    private boolean loginShown = false;
    private boolean everAttached = false;
    private boolean dark;
    private float dp;
    private FrameLayout root;
    private TextView titleView;
    private LinearLayout segmentRow;
    private FrameLayout content;
    // Floating frosted bars (job35-task92): the top bar
    // (title + 公开/私聊/临时 switch) and the bottom
    // input bar float over the message list; content
    // shows through blurred (klchatblur), no opaque
    // white block and no feather gradient.
    private LinearLayout topBar;
    private klchatblur topBlur;
    private klchatblur bottomBlur;
    private LinearLayout bottomStack;
    private LinearLayout topStack;
    private boolean messageViewActive = false;
    private int topBarH = 0;
    private int bottomStackH = 0;
    // Pull-down history trigger state (job35-task92).
    private float pullStartY = 0f;
    private boolean pullAtTop = false;
    private boolean pullTriggered = false;
    private klcompose dialogOverlay;
    private FrameLayout profileOverlay;
    private FrameLayout linkOverlay;
    private FrameLayout renameOverlay;
    private vd1 renameState;
    private vd1 renameEnabledState;
    private TextView renameErr;
    private boolean renameSubmitting = false;
    private klcompose renameLater;
    private klcompose renameConfirm;
    private Handler handler;
    private Runnable poll;
    // 3.0.44 realtime config: admin changed chat
    // config in backend -> refresh what is on screen
    // (pinned/slow/room state + messages/list) at
    // once, no manual reopen.
    private final Runnable configListener = new Runnable() {
        public void run() {
            if (destroyed) return;
            applyCooldownUi();
            if (chatKind != null || tab == 0)
                fetchMessages(false);
            else refreshConversations(false);
        }
    };
    private int pollTicks = 0;

    private int tab = 0; // 0 public, 1 friends, 2 temp
    private String chatKind = null; // "private" / "temp"
    private String chatWith = "";
    private Object chatWithRaw = "";
    private String chatNick = "";
    private String meId = "";
    private boolean accountReloading = false;
    private String lastMsgId = "";
    private final Set<String> seenMsgIds = new HashSet<String>();
    /** Shown bubbles by message id, so a later poll can
     *  flip an already-displayed message to the recall
     *  placeholder (own / other's / admin-forced alike). */
    private static final class MsgHolder {
        TextView bubble; String nickname; boolean recalled;
        View row; int bubbleColor; int highlightToken;
    }
    private final Map<String, MsgHolder> msgHolders =
            new HashMap<String, MsgHolder>();
    private LinearLayout msgBox;
    private ScrollView msgScroll;
    private vd1 inputState;
    private EditText inputEdit;
    private TextView inputClear;
    private boolean inputSyncing = false;
    private TextView inputCountBar;
    private long inputLimitToastAtMs = 0L;
    private vd1 inputEnabledState;
    private TextView warnBar;
    private TextView pinnedBar;
    private String pinnedFullText = "";
    // Quote-reply state: bar above the input (nickname +
    // summary, cancellable) + pending quote sent with
    // the next message (quoteText/quoteNickname/
    // quoteMessageId). Cleared on view switch and after
    // a successful send; kept after a failed send.
    private LinearLayout quoteBar;
    private TextView quoteBarText;
    private String quoteNickname = "";
    private String quoteText = "";
    private Object quoteMsgRaw = "";
    private String quoteMsgId = "";
    private String warnShownKey = "";
    private long warnShownUntilMs = 0L;
    private Runnable cooldownTick;
    private boolean sending = false;
    private FrameLayout sendSpinner;
    private View sendWarnOverlay;
    private boolean sendWarnOn = false;
    private long sendWarnStartMs = 0L;
    private Runnable sendWarnTick;
    private long bubbleMenuAtMs = 0L;
    private boolean fetching = false;
    // Manual history pagination (job13-task27): first
    // screen is the latest 50; the header row at the top
    // of msgBox loads 50 earlier per tap (before=firstId)
    // with no total cap. State machine in klchathist.
    private final klchathist hist = new klchathist();
    private TextView histHeader;
    private int histGen = 0;
    private int prependIndex = -1;
    private long prependLastMs = 0L;
    private boolean prependCooldown = false;
    // 3.0.84 bot typing indicator
    private TextView botTypingView;
    private Runnable botTypingTick;
    private long botTypingSinceMs = 0L;
    private int botTypingDots = 0;
    private boolean fetchingRecall = false;
    private boolean destroyed = false;
    // QQ-style time grouping state (see shouldShowTime).
    private long lastMsgMs = 0L;
    private boolean timeCooldown = false;

    private int bgColor() {
        return dark ? Color.rgb(18, 18, 20)
                    : Color.rgb(242, 243, 245);
    }
    private int cardColor() {
        return dark ? Color.rgb(28, 28, 32) : Color.WHITE;
    }
    private int titleColor() {
        return dark ? Color.WHITE : Color.rgb(20, 20, 20);
    }
    private int bodyColor() {
        return dark ? Color.rgb(200, 200, 200)
                    : Color.rgb(60, 60, 60);
    }
    private int subColor() {
        return dark ? Color.rgb(150, 150, 155)
                    : Color.rgb(130, 130, 135);
    }
    private int dpI(float v) { return (int) (v * dp); }
    /** Theme this page was built with; the embedded-page
     *  cache in klchat compares it on mount and rebuilds
     *  the page after an in-app theme switch. */
    public boolean isDarkTheme() { return dark; }

    public klchatpage(Context ctx, boolean embedded,
            int initialTab, Runnable onClose) {
        super(ctx);
        this.embedded = embedded;
        this.onClose = onClose;
        init(initialTab);
    }

    private void init(int initialTab) {
        // Follow the in-app theme (黑色/白色/跟随系统), not
        // only the system night mode. See kltheme.
        dark = com.klmusic.app.kltheme.isDark(getContext());
        dp = getResources().getDisplayMetrics().density;
        // Host mode owns its window flags; embedded mode
        // must not touch the main activity window (the
        // scaffold already runs edge-to-edge there).
        if (!embedded
                && getContext()
                        instanceof android.app.Activity) {
            try {
                android.view.Window w =
                        ((android.app.Activity) getContext())
                                .getWindow();
                com.klmusic.app.kltheme.applyWindow(
                        (android.app.Activity) getContext(),
                        dark);
                w.setDecorFitsSystemWindows(false);
                w.setSoftInputMode(android.view
                        .WindowManager.LayoutParams
                        .SOFT_INPUT_ADJUST_RESIZE);
            } catch (Throwable ignored) {}
        }

        root = this;
        root.setBackgroundColor(bgColor());
        // Floating bars (job35-task92): content fills
        // the page, the top bar floats over it with a
        // blurred backdrop strip; no white block.
        FrameLayout main = new FrameLayout(getContext());
        main.setClipChildren(false);
        main.setClipToPadding(false);
        int pad = dpI(16);
        main.setPadding(pad, pad, pad, pad);
        root.addView(main, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        content = new FrameLayout(getContext());
        content.setClipChildren(false);
        content.setClipToPadding(false);
        main.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        topBlur = new klchatblur(getContext(), dark, true);
        // job72 task201: capture source is set per page
        // to that page's scrollable (msgScroll / list
        // scroll), never the whole content frame: the
        // frame also contains the bottom blur strip,
        // the input stack with Compose views and the
        // page-switch RenderEffect/alpha, so capturing
        // it could erase/fade the top feather (chat
        // top/bottom feather lost) and cost a full
        // subtree draw per strip.
        topBlur.setSource(null);
        FrameLayout.LayoutParams blurLp =
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dpI(120));
        blurLp.gravity = Gravity.TOP;
        blurLp.leftMargin = -pad;
        blurLp.rightMargin = -pad;
        blurLp.topMargin = -pad;
        main.addView(topBlur, blurLp);
        topBar = new LinearLayout(getContext());
        topBar.setOrientation(LinearLayout.VERTICAL);
        topBar.setClipChildren(false);
        topBar.setClipToPadding(false);
        FrameLayout.LayoutParams topLp =
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        main.addView(topBar, topLp);
        topBar.addOnLayoutChangeListener(
                new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l,
                    int t, int r, int b, int ol, int ot,
                    int orr, int ob) {
                int h = b - t;
                if (h <= 0 || h == topBarH) return;
                topBarH = h;
                // Blur strip = bar + fade tail below it.
                FrameLayout.LayoutParams lp =
                        (FrameLayout.LayoutParams)
                        topBlur.getLayoutParams();
                lp.height = h + dpI(28) + dpI(16);
                topBlur.setLayoutParams(lp);
                syncBarInsets();
            }
        });

        // A版 top bar: close ball + title + ⋯ ball.
        // ⋯ expands the COUI menu: section switch
        // （公开/好友/临时） on the lists, chat manage
        // （拉黑/删除好友/加好友） inside a conversation.
        LinearLayout topRow =
                new LinearLayout(getContext());
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        closeBall = ballButton("✕", new ee0() {
            public Object invoke() {
                if (chatKind != null) backToList();
                else if (onClose != null) onClose.run();
                return tf2.a;
            }
        });
        topRow.addView(closeBall,
                new LinearLayout.LayoutParams(dpI(52), dpI(52)));
        titleView = new TextView(getContext());
        titleView.setText(embedded ? "聊天" : "聊天室");
        titleView.setTextSize(20);
        titleView.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        titleView.setTextColor(titleColor());
        titleView.setGravity(Gravity.CENTER);
        topRow.addView(titleView, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        manageBall = ballButton("⋯", new ee0() {
            public Object invoke() {
                if (chatKind != null)
                    showChatManageMenu();
                else
                    showSectionMenu();
                return tf2.a;
            }
        });
        topRow.addView(manageBall,
                new LinearLayout.LayoutParams(dpI(52), dpI(52)));
        topBar.addView(topRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // No bottom segment buttons any more: the three
        // sections （公开/好友/临时） moved into the
        // top-right ⋯ expanded menu. segmentRow stays
        // as a permanently-GONE stub so old call sites
        // are harmless no-ops.
        segmentRow = new LinearLayout(getContext());
        segmentRow.setOrientation(LinearLayout.HORIZONTAL);
        // Direct top switch （公开/私聊/临时）, above the
        // feather layer (feather only covers content).
        LinearLayout.LayoutParams segLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        segLp.topMargin = dpI(10);
        topBar.addView(segmentRow, segLp);
        refreshSegment();

        // C版 dialog overlay (hidden until a menu/confirm).
        dialogOverlay = new klcompose(getContext());
        dialogOverlay.setParentCompositionContext(null);
        dialogOverlay.setVisibility(View.GONE);
        root.addView(dialogOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        applyInsets(main, pad);

        handler = new Handler(Looper.getMainLooper());
        poll = new Runnable() {
            public void run() {
                if (destroyed) return;
                pollTicks++;
                // 3.0.44 faster refresh, traffic-bounded:
                // the open conversation polls incremental
                // after=lastId every 1.2s (tiny when idle),
                // recall window every ~6s, the friends/
                // temp list every 2.5s. Polling only runs
                // while this page is attached; background
                // cadence lives in klchat's poller (20s).
                long nextMs;
                if (chatKind != null || tab == 0) {
                    fetchMessages(false);
                    if (pollTicks % 5 == 0)
                        fetchRecallWindow();
                    nextMs = botTypingView != null ? 600L : 1200L;
                } else {
                    refreshConversations(false);
                    nextMs = 2500L;
                }
                handler.postDelayed(this, nextMs);
            }
        };

        if (!klchat.loggedIn()) {
            refreshSegment();
            showState("请先登录后再使用聊天室", null);
            return;
        }
        loginShown = true;
        showTab(initialTab < 0 || initialTab > 2
                ? 0 : initialTab);
        // Poll + account-name re-check start on attach
        // (onAttachedToWindow), so a hidden embedded page
        // never polls and every re-open re-checks.
    }

    /** Top balls: close (back / back-to-list) left,
     *  ⋯ right -- always visible on this independent
     *  page. ⋯ = section switch on the lists, chat
     *  manage inside a private/temp conversation. */
    private void updateTopBalls() {
        if (closeBall != null)
            closeBall.setVisibility(View.VISIBLE);
        if (manageBall != null)
            manageBall.setVisibility(chatKind != null
                    ? View.VISIBLE : View.INVISIBLE);
    }
    /** Top-right ⋯ on the lists: COUI expanded menu
     *  switching 公开聊天室 / 好友与私聊 / 临时聊天
     *  (current section highlighted COUI-blue). */
    private void showSectionMenu() {
        String[] labels = {"公开聊天室", "好友与私聊",
                "临时聊天"};
        int[] icons = {IC_QUOTE, IC_PERSON, IC_TEMP};
        GridItem[] items = new GridItem[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            items[i] = gridItem(icons[i], labels[i],
                    tab == idx, new ee0() {
                public Object invoke() {
                    if (chatKind == null && tab != idx)
                        showTabAnimated(idx);
                    return tf2.a;
                }
            });
        }
        showCouiMenu(manageBall, items);
    }

    /** IME overlap with this page: full keyboard height
     *  in host mode (page bottom = screen bottom), less
     *  the bottom-nav/player strip the embedded page
     *  already leaves uncovered. */
    private int imeOverlap(View v, int ime) {
        if (ime <= 0) return 0;
        try {
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            int screenH = getResources()
                    .getDisplayMetrics().heightPixels;
            int below = screenH - (loc[1] + v.getHeight());
            if (below < 0) below = 0;
            int overlap = ime - below;
            return overlap > 0 ? overlap : 0;
        } catch (Throwable t) { return ime; }
    }

    /** Insets: status bar on top, max(IME overlap,
     *  navigation bar) at bottom, on every dispatch
     *  including keyboard animation frames. Returns the
     *  insets unconsumed so the scaffold underneath
     *  (embedded mode) still receives its own. */
    private void applyInsets(final View main,
            final int pad) {
        setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
            public android.view.WindowInsets
                    onApplyWindowInsets(View v,
                            android.view.WindowInsets insets) {
                int ime = insets.getInsets(android.view
                        .WindowInsets.Type.ime()).bottom;
                int nav = insets.getInsets(android.view
                        .WindowInsets.Type
                        .navigationBars()).bottom;
                int status = insets.getInsets(android.view
                        .WindowInsets.Type
                        .statusBars()).top;
                main.setPadding(pad, pad + status, pad,
                        pad + Math.max(
                                imeOverlap(v, ime), nav));
                if (ime > 0) scrollToBottom();
                invalidateBlurs();
                return insets;
            }
        });
        requestApplyInsets();
    }

    /** Keep list content clear of the floating bars at
     *  rest while still scrolling behind them: message
     *  list gets top/bottom padding inside the scroll
     *  area (clipToPadding off, so rows pass behind the
     *  blurred bars); list/state pages get a top inset
     *  on the content frame instead. */
    private void syncBarInsets() {
        if (content == null) return;
        if (messageViewActive) {
            content.setPadding(0, 0, 0, 0);
            if (msgBox != null)
                msgBox.setPadding(0,
                        topBarH + dpI(12), 0,
                        bottomStackH + dpI(12));
            if (topStack != null) {
                FrameLayout.LayoutParams lp =
                        (FrameLayout.LayoutParams)
                        topStack.getLayoutParams();
                lp.topMargin = topBarH + dpI(8);
                topStack.setLayoutParams(lp);
            }
        } else {
            content.setPadding(0,
                    topBarH + dpI(12), 0, 0);
        }
        invalidateBlurs();
    }
    private void invalidateBlurs() {
        if (topBlur != null) topBlur.invalidate();
        if (bottomBlur != null) bottomBlur.invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        destroyed = false;
        klchat.addConfigListener(configListener);
        klchat.setChatPageShown(this, true);
        klchat.requestNotifyPermission(getContext());
        klchat.setOpenChat(chatKind != null ? chatKind
                : tab == 0 ? "public" : "", chatWith);
        requestApplyInsets();
        if (handler == null || poll == null) return;
        handler.removeCallbacks(poll);
        if (!klchat.loggedIn()) {
            if (loginShown) {
                loginShown = false;
                refreshSegment();
                showState("请先登录后再使用聊天室", null);
            }
            return;
        }
        if (!loginShown) {
            loginShown = true;
            showTab(tab);
        } else if (everAttached) {
            // Returning to the chat tab: refresh what is
            // on screen now, then resume polling. State
            // (tab / open private chat / input) is kept.
            if (chatKind != null || tab == 0)
                fetchMessages(false);
            else refreshConversations(false);
        }
        everAttached = true;
        handler.postDelayed(poll, 1200L);
        // Every chat-page open re-checks the account-name
        // rule; nothing is hidden locally, so an account
        // that still needs renaming is prompted again on
        // the next open until it is fixed.
        checkUsernameChange();
    }

    @Override protected void onDetachedFromWindow() {
        destroyed = true;
        klchat.setChatPageShown(this, false);
        klchat.setOpenChat("", "");
        klchat.removeConfigListener(configListener);
        dismissBubblePopup(false);
        if (handler != null) {
            if (poll != null)
                handler.removeCallbacks(poll);
            if (cooldownTick != null) {
                handler.removeCallbacks(cooldownTick);
                cooldownTick = null;
            }
            sendWarnOn = false;
            if (sendWarnTick != null) {
                handler.removeCallbacks(sendWarnTick);
                sendWarnTick = null;
            }
        }
        super.onDetachedFromWindow();
    }

    // ---------- shared widgets ----------
    /** A版 round ball (real COUI DialogButton, material). */
    private klcompose ballButton(String label, ee0 click) {
        klcompose c = new klcompose(getContext());
        c.setParentCompositionContext(null);
        c.setContent(new klchatbtn(label, false, dark, true,
                52, click));
        return c;
    }
    /** B版 small row button (COUI, no material). */
    private klcompose rowButton(String label, boolean primary,
            ee0 click) {
        klcompose c = new klcompose(getContext());
        c.setParentCompositionContext(null);
        c.setContent(new klchatbtn(label, primary, dark, false,
                40, click));
        return c;
    }
    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(radiusDp * dp);
        g.setColor(color);
        return g;
    }
    private TextView text(String s, float size, int color,
            boolean bold) {
        TextView v = new TextView(getContext());
        v.setText(s == null ? "" : s);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        return v;
    }
    private void showState(String str, final Runnable runnable) {
        this.messageViewActive = false;
        this.bottomBlur = null;
        if (topBlur != null) topBlur.setSource(null);
        this.content.removeAllViews();
        LinearLayout linearLayout = new LinearLayout(getContext());
        linearLayout.setOrientation(IC_RECALL);
        linearLayout.setGravity(17);
        linearLayout.setBackground(klcouiui.rounded(cardColor(), 20, dp));
        int dpI = dpI(24.0f);
        linearLayout.setPadding(dpI, dpI, dpI, dpI);
        TextView text = text(str, 15.0f, bodyColor(), false);
        text.setGravity(17);
        linearLayout.addView(text);
        if (runnable != null) {
            TextView text2 = text("点这里重试", 15.0f, Color.rgb(IC_TRASH, 132, 255), true);
            text2.setGravity(17);
            text2.setPadding(IC_COPY, dpI(14.0f), IC_COPY, IC_COPY);
            linearLayout.addView(text2);
            linearLayout.setOnClickListener(new View.OnClickListener() { // from class: klchatpage.5
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    runnable.run();
                }
            });
        }
        LinearLayout linearLayout2 = new LinearLayout(getContext());
        linearLayout2.setOrientation(IC_RECALL);
        FrameLayout frameLayout = new FrameLayout(getContext());
        FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(-1, -2);
        layoutParams.gravity = 17;
        frameLayout.addView(linearLayout, layoutParams);
        linearLayout2.addView(frameLayout, new LinearLayout.LayoutParams(-1, IC_COPY, 1.0f));
        if (klchat.loggedIn()) {
            attachSegment(linearLayout2);
            this.refreshSegment();
        }
        this.content.addView(linearLayout2, new FrameLayout.LayoutParams(-1, -1));
        syncBarInsets();
    }

    private TextView tempNotice() {
        int rgb;
        TextView text = text("临时聊天：消息将在24小时后消失", 13.0f, dark ? Color.rgb(255, 149, 0) : Color.rgb(180, 110, IC_COPY), false);
        text.setGravity(17);
        if (this.dark) {
            rgb = Color.rgb(52, 42, 24);
        } else {
            rgb = Color.rgb(255, 244, 214);
        }
        text.setBackground(rounded(rgb, 12.0f));
        int dpI = dpI(10.0f);
        text.setPadding(dpI, dpI, dpI, dpI);
        return text;
    }

    private View avatarView(String str, String str2, int i) {
        FrameLayout frameLayout = new FrameLayout(getContext());
        String trim = str == null ? "" : str.trim();
        TextView text = text(trim.length() > 0 ? trim.substring(IC_COPY, IC_RECALL) : "?", 16.0f, -1, true);
        text.setGravity(17);
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setShape(IC_RECALL);
        int[] iArr = {-16087809, -13318311, -27392, -5287202, -53931, -10827526};
        gradientDrawable.setColor(iArr[Math.abs(trim.hashCode()) % iArr.length]);
        text.setBackground(gradientDrawable);
        frameLayout.addView(text, new FrameLayout.LayoutParams(-1, -1));
        final ImageView imageView = new ImageView(getContext());
        imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        imageView.setVisibility(IC_TEMP);
        imageView.setClipToOutline(true);
        imageView.setOutlineProvider(new ViewOutlineProvider() { // from class: klchatpage.6
            @Override // android.view.ViewOutlineProvider
            public void getOutline(View view, Outline outline) {
                outline.setOval(klchatpage.IC_COPY, klchatpage.IC_COPY, view.getWidth(), view.getHeight());
            }
        });
        frameLayout.addView(imageView, new FrameLayout.LayoutParams(-1, -1));
        klchat.loadAvatar(str2, new klchat.AvatarCb() { // from class: klchatpage.7
            public void on(Bitmap bitmap) {
                if (klchatpage.this.destroyed) {
                    return;
                }
                imageView.setImageBitmap(bitmap);
                imageView.setVisibility(klchatpage.IC_COPY);
            }
        });
        frameLayout.setLayoutParams(new LinearLayout.LayoutParams(dpI(i), dpI(i)));
        return frameLayout;
    }

    private TextView tagBadge(String str) {
        if (str == null || str.trim().length() == 0) {
            return null;
        }
        TextView text = text(str.trim(), 11.0f, -1, true);
        text.setBackground(rounded(Color.rgb(255, 149, IC_COPY), 8.0f));
        text.setPadding(dpI(6.0f), dpI(1.0f), dpI(6.0f), dpI(1.0f));
        text.setMaxWidth(dpI(90.0f));
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-2, -2);
        layoutParams.leftMargin = dpI(6.0f);
        text.setLayoutParams(layoutParams);
        return text;
    }

    private String timeText(JSONObject jSONObject) {
        Object opt = jSONObject.opt("createdAt");
        if (opt == null) {
            opt = jSONObject.opt("lastAt");
        }
        if (opt instanceof Number) {
            long longValue = ((Number) opt).longValue();
            if (longValue < 100000000000L) {
                longValue *= 1000;
            }
            return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(longValue));
        }
        String valueOf = opt == null ? "" : String.valueOf(opt);
        if (valueOf.length() > 16) {
            valueOf = valueOf.substring(IC_COPY, 16);
        }
        return valueOf.replace('T', ' ');
    }

    private void toast(String str) {
        Toast.makeText(getContext(), str, IC_COPY).show();
    }

    // COUI one-shot overlay motion (job21 task53):
    // every expand has a symmetric close on the shared
    // klcouimotion layer (enter curve 0.3,0,0.1,1 /
    // exit curve 0.3,0,1,1, DUR_POP, setBlur凝光
    // deep->shallow on entry and shallow->deep on
    // exit). Repeat show/hide cancels the running
    // animator and continues from current alpha/scale/
    // translation, so a reversal mid-flight is one
    // continuous motion, never a jump-cut. Reduced
    // motion (animator scale 0) lands instantly.
    private int dialogGen = 0;
    private int contentAnimGen = 0;
    // job73 task211: true while the page-switch slide
    // runs; blur strips stay hidden for its duration
    // (see setBlurStripsForSwitch) and a bottom strip
    // rebuilt mid-switch (async list/message build)
    // starts hidden instead of ghosting over the slide.
    private boolean contentAnimRunning = false;
    // Segment selection currently composed in
    // segmentRow (-2 = must rebuild all three).
    private int segmentShownTab = -2;
    private void couiOverlayIn(final View v) {
        if (v == null) return;
        v.animate().cancel();
        if (klcouimotion.reducedMotion(getContext())) {
            v.setAlpha(1f); v.setScaleX(1f);
            v.setScaleY(1f); v.setTranslationY(0f);
            klcouimotion.clearBlur(v);
            return;
        }
        if (v.getAlpha() >= 0.99f) {
            v.setAlpha(0f); v.setScaleX(0.92f);
            v.setScaleY(0.92f);
            v.setTranslationY(dpI(24));
        }
        v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .translationY(0f)
                .setDuration(klcouimotion.DUR_POP_MS)
                .setInterpolator(
                        klcouimotion.enterInterpolator())
                .setUpdateListener(new android.animation
                        .ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        klcouimotion.setBlur(v,
                                20f * (1f - v.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        klcouimotion.clearBlur(v);
                    }
                }).start();
    }
    /** Exact reverse of couiOverlayIn; onEnd runs at
     *  the invisible end state (caller hides/removes).
     *  If a new entry cancels this exit, onEnd of the
     *  cancelled animator still fires via
     *  ViewPropertyAnimator, so callers guard with a
     *  generation counter. */
    private void couiOverlayOut(final View v,
            final Runnable onEnd) {
        if (v == null) {
            if (onEnd != null) onEnd.run();
            return;
        }
        v.animate().cancel();
        if (klcouimotion.reducedMotion(getContext())
                || v.getAlpha() <= 0.01f) {
            v.setAlpha(0f); v.setScaleX(0.92f);
            v.setScaleY(0.92f);
            v.setTranslationY(dpI(24));
            klcouimotion.clearBlur(v);
            if (onEnd != null) onEnd.run();
            return;
        }
        v.animate().alpha(0f).scaleX(0.92f)
                .scaleY(0.92f).translationY(dpI(24))
                .setDuration(klcouimotion.DUR_POP_MS)
                .setInterpolator(
                        klcouimotion.exitInterpolator())
                .setUpdateListener(new android.animation
                        .ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        klcouimotion.setBlur(v,
                                20f * (1f - v.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        klcouimotion.clearBlur(v);
                        if (onEnd != null) onEnd.run();
                    }
                }).start();
    }
    /** Height-morph bar toggle on the shared layer.
     *  Guarded by logical state so per-poll callers
     *  (applyCooldownUi every 250ms) never restart a
     *  running expand/collapse. */
    private void barToggle(View v, boolean show) {
        if (v == null) return;
        if (klcouimotion.isExpanded(v) == show) return;
        if (show) klcouimotion.expand(v);
        else klcouimotion.collapse(v);
    }
    /** Fade+scale toggle for fixed-size chips (clear
     *  button, send spinner) where a height morph
     *  would distort the capsule/ball geometry. Same
     *  shared curves/durations, reverse on hide. */
    private void fadeToggle(final View v,
            final boolean show) {
        if (v == null) return;
        if (show && v.getVisibility() == View.VISIBLE
                && v.getAlpha() >= 0.99f) return;
        if (!show && v.getVisibility() != View.VISIBLE)
            return;
        v.animate().cancel();
        if (klcouimotion.reducedMotion(getContext())) {
            v.setAlpha(show ? 1f : 0f);
            v.setScaleX(1f); v.setScaleY(1f);
            v.setVisibility(show ? View.VISIBLE
                    : View.GONE);
            return;
        }
        if (show) {
            if (v.getVisibility() != View.VISIBLE) {
                v.setAlpha(0f);
                v.setScaleX(0.8f); v.setScaleY(0.8f);
                v.setVisibility(View.VISIBLE);
            }
            v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(klcouimotion.DUR_POP_MS)
                    .setInterpolator(
                            klcouimotion.enterInterpolator())
                    .start();
        } else {
            v.animate().alpha(0f).scaleX(0.8f)
                    .scaleY(0.8f)
                    .setDuration(klcouimotion.DUR_POP_MS)
                    .setInterpolator(
                            klcouimotion.exitInterpolator())
                    .withEndAction(new Runnable() {
                        public void run() {
                            if (v.getAlpha() <= 0.01f)
                                v.setVisibility(View.GONE);
                        }
                    }).start();
        }
    }
    private void hideDialog() {
        if (dialogOverlay.getVisibility()
                != View.VISIBLE) {
            clearDialogContent();
            return;
        }
        final int gen = ++dialogGen;
        couiOverlayOut(dialogOverlay, new Runnable() {
            public void run() {
                if (gen != dialogGen) return;
                dialogOverlay.setVisibility(View.GONE);
                clearDialogContent();
            }
        });
    }
    private void clearDialogContent() {
        this.dialogOverlay.setContent(new te0() {
            public Object invoke(Object obj, Object obj2) {
                return tf2.a;
            }
        });
    }

    private ee0 wrap(final ee0 ee0Var) {
        final boolean[] zArr = new boolean[IC_RECALL];
        return new ee0() { // from class: klchatpage.9
            public Object invoke() {
                if (zArr[klchatpage.IC_COPY]) {
                    return tf2.a;
                }
                zArr[0] = true;
                klchatpage.this.hideDialog();
                if (ee0Var != null) {
                    ee0Var.invoke();
                }
                return tf2.a;
            }
        };
    }

    private void showDialog(String str, String str2, String str3, ee0 ee0Var, String str4, ee0 ee0Var2, String str5, ee0 ee0Var3) {
        showDialogD(str, str2, str3, ee0Var, str4, ee0Var2, str5, ee0Var3, null);
    }

    private void showDialogD(String str, String str2, String str3, ee0 ee0Var, String str4, ee0 ee0Var2, String str5, ee0 ee0Var3, ee0 ee0Var4) {
        dialogGen++;
        this.dialogOverlay.setContent(new klchatdlg(this.dark, str, str2, str3, wrap(ee0Var), str4, wrap(ee0Var2), str5, wrap(ee0Var3), wrap(ee0Var4), false));
        this.dialogOverlay.setVisibility(IC_COPY);
        this.dialogOverlay.bringToFront();
        couiOverlayIn(this.dialogOverlay);
    }

    /** Direct top segment switch: 公开/私聊/临时 as
     *  A版 COUI buttons in the top bar area, normal
     *  label size, never folded into the ⋯ menu and
     *  never under the feather (feather is content-only).
     *  Hidden inside a private/temp conversation. */
    private void attachSegment(LinearLayout parent) {
        refreshSegment();
    }
    private void refreshSegment() {
        if (segmentRow == null) return;
        if (chatKind != null) {
            // Inside a private/temp chat the segment
            // row collapses away (shared height morph,
            // reverse of the expand below). This used
            // to call refreshSegment() recursively --
            // unbounded recursion on openChat.
            // Children stay during the collapse so
            // the height morph has content to shrink;
            // they are rebuilt on the next expand.
            segmentShownTab = -2;
            barToggle(segmentRow, false);
            return;
        }
        // job73 task211: a plain tab switch used to
        // tear down and recreate all three COUI segment
        // buttons (removeAllViews + three fresh
        // klcompose), so the switch row flashed blank/
        // double while Compose re-ran, on top of the
        // content slide. When the three buttons already
        // exist, only the old/new selected buttons get
        // fresh content; the row itself never empties.
        // Selected state is still tab == idx, read live.
        if (segmentShownTab >= 0
                && segmentRow.getChildCount() == 3) {
            if (segmentShownTab != tab) {
                String[] labels2 = {"公开", "私聊", "临时"};
                for (int i = 0; i < 3; i++) {
                    if (i != tab && i != segmentShownTab)
                        continue;
                    final int idx = i;
                    View child = segmentRow.getChildAt(i);
                    if (child instanceof klcompose) {
                        ((klcompose) child).setContent(
                            new klchatbtn(labels2[i],
                                tab == idx, dark, true, 48,
                                new ee0() {
                            public Object invoke() {
                                if (chatKind == null
                                        && tab != idx)
                                    showTabAnimated(idx);
                                return tf2.a;
                            }
                        }));
                    }
                }
                segmentShownTab = tab;
            }
            barToggle(segmentRow, true);
            return;
        }
        segmentRow.removeAllViews();
        String[] labels = {"公开", "私聊", "临时"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            klcompose b = new klcompose(getContext());
            b.setParentCompositionContext(null);
            b.setContent(new klchatbtn(labels[i],
                    tab == idx, dark, true, 48, new ee0() {
                public Object invoke() {
                    if (chatKind == null && tab != idx)
                        showTabAnimated(idx);
                    return tf2.a;
                }
            }));
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dpI(8);
            segmentRow.addView(b, lp);
        }
        segmentShownTab = tab;
        barToggle(segmentRow, true);
    }
    private void showTabAnimated(int i) {
        final int dir = i > this.tab ? IC_RECALL : -1;
        showTab(i);
        animateContentIn(dir);
    }
    /** Page switch one-shot (tab change, open private/
     *  temp chat, back to list): content slides from
     *  the travel direction + fades on the shared
     *  COUI enter curve; the reverse trip uses the
     *  mirrored direction, so forward/back read as
     *  one reversible motion. Width is the live
     *  content width (any aspect ratio / split
     *  window), never a fixed phone width. */
    /** job73 task211 dex seam: hide/show the feather
     *  blur strips around a page switch. The strips
     *  draw a blurred CAPTURE of the page; while the
     *  content frame slides/fades, the top strip (a
     *  sibling, not translated with content) kept
     *  drawing that capture at the final position
     *  while the sharp page slid underneath -- two
     *  copies, offset = the double shadow /串页叠影.
     *  The strip本体 (klchatblur/klfeather) is worker2's;
     *  this only toggles visibility from the switch
     *  lifecycle and recaptures on show. */
    private void setBlurStripsForSwitch(boolean hide) {
        int vis = hide ? View.INVISIBLE : View.VISIBLE;
        if (topBlur != null) {
            topBlur.setVisibility(vis);
            if (!hide) topBlur.invalidate();
        }
        if (bottomBlur != null) {
            bottomBlur.setVisibility(vis);
            if (!hide) bottomBlur.invalidate();
        }
    }
    private void animateContentIn(final int dir) {
        if (this.content == null) return;
        final int gen = ++contentAnimGen;
        this.content.animate().cancel();
        contentAnimRunning = true;
        setBlurStripsForSwitch(true);
        // job72 task201: set the animation's initial
        // state SYNCHRONOUSLY, in the same frame the
        // new page was built (showTab/openChat build
        // then call this). It used to be set inside
        // content.post(), i.e. after the new page had
        // already drawn one frame at alpha 1 /
        // translation 0 / no blur -- that one frame is
        // the flash on tapping the top three buttons.
        if (!klcouimotion.reducedMotion(getContext())) {
            float w0 = content.getWidth();
            if (w0 <= 0.0f) {
                w0 = getResources()
                        .getDisplayMetrics().widthPixels;
            }
            // job73 task211: 0.14 width slide (same as
            // klanim detail<->tab) and NO RenderEffect
            // blur on the switching page. The old
            // 0.30W + alpha 0.35 + blur14 stack, over a
            // feather strip still drawing its capture,
            // was three copies of the page at once.
            // Old page already exited (build* called
            // content.removeAllViews before this), so
            // one page slides/fades in, nothing under it.
            content.setTranslationX(dir * w0 * 0.14f);
            content.setAlpha(0.35f);
            klcouimotion.clearBlur(content);
        }
        this.content.post(new Runnable() {
            @Override // java.lang.Runnable
            public void run() {
                if (gen != contentAnimGen) return;
                if (destroyed || content == null) {
                    contentAnimRunning = false;
                    setBlurStripsForSwitch(false);
                    return;
                }
                if (klcouimotion.reducedMotion(
                        getContext())) {
                    content.setTranslationX(0f);
                    content.setAlpha(1f);
                    klcouimotion.clearBlur(content);
                    contentAnimRunning = false;
                    setBlurStripsForSwitch(false);
                    invalidateBlurs();
                    return;
                }
                float width = content.getWidth();
                if (width <= 0.0f) {
                    width = getResources()
                            .getDisplayMetrics().widthPixels;
                }
                content.setTranslationX(
                        dir * width * 0.14f);
                content.setAlpha(0.35f);
                klcouimotion.clearBlur(content);
                content.animate().translationX(0.0f)
                        .alpha(1.0f)
                        .setDuration(
                                klcouimotion.DUR_PAGE_MS)
                        .setInterpolator(klcouimotion
                                .enterInterpolator())
                        .withEndAction(new Runnable() {
                            public void run() {
                                // A newer switch owns the
                                // strips/transform now; a
                                // cancelled animator's end
                                // action must not restore
                                // them mid-slide.
                                if (gen != contentAnimGen)
                                    return;
                                klcouimotion
                                        .clearBlur(content);
                                content.setTranslationX(0f);
                                content.setAlpha(1f);
                                contentAnimRunning = false;
                                setBlurStripsForSwitch(
                                        false);
                                // Feather strips captured
                                // the moving/blurred page;
                                // recapture settled content
                                // or the top/bottom feather
                                // stays faded/lost.
                                invalidateBlurs();
                            }
                        }).start();
            }
        });
    }

    private void showTab(int idx) {
        dismissBubblePopup();
        tab = idx;
        chatKind = null;
        klchat.setOpenChat(idx == 0 ? "public" : "", "");
        updateTopBalls();
        titleView.setText(idx == 0 ? "公开聊天室"
                : idx == 1 ? "好友与私聊" : "临时聊天");
        // One rebuild only: the duplicate call tore
        // down and recreated all three COUI segment
        // buttons a second time in the same tap,
        // flashing the top switch row. Selected state
        // is tab == idx, read live at rebuild.
        refreshSegment();
        if (idx == 0) buildMessageView(false);
        else refreshConversations(true);
    }
    private void backToList() {
        showTab("temp".equals(this.chatKind) ? IC_QUOTE : IC_RECALL);
        animateContentIn(-1);
    }

    private void buildMessageView(boolean z) {
        int rgb;
        int rgb2;
        int rgb3;
        this.content.removeAllViews();
        this.seenMsgIds.clear();
        this.msgHolders.clear();
        this.lastMsgId = "";
        this.hist.reset();
        this.histGen++;
        this.histHeader = null;
        this.prependIndex = -1;
        this.lastMsgMs = 0L;
        this.timeCooldown = false;
        this.quoteNickname = "";
        this.quoteText = "";
        this.quoteMsgRaw = "";
        this.quoteMsgId = "";
        this.quoteBar = null;
        this.quoteBarText = null;
        this.messageViewActive = true;
        this.bottomBlur = null;
        this.bottomStack = null;
        this.topStack = null;
        this.bottomStackH = 0;
        // Floating bars (job35-task92): message list is
        // full-height; pinned/temp notices float below
        // the top bar, warn/quote/count/input float at
        // the bottom over a blurred backdrop strip.
        FrameLayout linearLayout = new FrameLayout(getContext());
        linearLayout.setClipChildren(false);
        linearLayout.setClipToPadding(false);
        this.msgScroll = new ScrollView(getContext()) {
            @Override public boolean dispatchTouchEvent(
                    MotionEvent ev) {
                onPullTouch(ev);
                return super.dispatchTouchEvent(ev);
            }
        };
        this.msgScroll.setClipToPadding(false);
        this.msgScroll.setOnScrollChangeListener(
                new View.OnScrollChangeListener() {
            public void onScrollChange(View v, int x,
                    int y, int ox, int oy) {
                invalidateBlurs();
            }
        });
        this.msgBox = new LinearLayout(getContext());
        this.msgBox.setOrientation(IC_RECALL);
        this.msgScroll.addView(this.msgBox);
        linearLayout.addView(this.msgScroll,
                new FrameLayout.LayoutParams(-1, -1));
        if (topBlur != null)
            topBlur.setSource(this.msgScroll);
        this.topStack = new LinearLayout(getContext());
        this.topStack.setOrientation(IC_RECALL);
        FrameLayout.LayoutParams topStackLp =
                new FrameLayout.LayoutParams(-1, -2);
        topStackLp.gravity = Gravity.TOP;
        topStackLp.topMargin = topBarH + dpI(8);
        linearLayout.addView(this.topStack, topStackLp);
        if (z && "temp".equals(this.chatKind)) {
            LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
            layoutParams.bottomMargin = dpI(10.0f);
            this.topStack.addView(tempNotice(), layoutParams);
        }
        this.bottomBlur = new klchatblur(
                getContext(), dark, false);
        this.bottomBlur.setSource(this.msgScroll);
        FrameLayout.LayoutParams botBlurLp =
                new FrameLayout.LayoutParams(-1, dpI(96));
        botBlurLp.gravity = Gravity.BOTTOM;
        botBlurLp.leftMargin = -dpI(16);
        botBlurLp.rightMargin = -dpI(16);
        botBlurLp.bottomMargin = -dpI(16);
        linearLayout.addView(this.bottomBlur, botBlurLp);
        if (contentAnimRunning)
            this.bottomBlur.setVisibility(View.INVISIBLE);
        this.bottomStack = new LinearLayout(getContext());
        this.bottomStack.setOrientation(IC_RECALL);
        this.bottomStack.setClipChildren(false);
        this.bottomStack.setClipToPadding(false);
        FrameLayout.LayoutParams botStackLp =
                new FrameLayout.LayoutParams(-1, -2);
        botStackLp.gravity = Gravity.BOTTOM;
        linearLayout.addView(this.bottomStack, botStackLp);
        this.bottomStack.addOnLayoutChangeListener(
                new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l,
                    int t, int r, int b, int ol, int ot,
                    int orr, int ob) {
                int h = b - t;
                if (h <= 0 || h == bottomStackH) return;
                bottomStackH = h;
                if (bottomBlur != null) {
                    FrameLayout.LayoutParams lp =
                            (FrameLayout.LayoutParams)
                            bottomBlur.getLayoutParams();
                    lp.height = h + dpI(28) + dpI(16);
                    bottomBlur.setLayoutParams(lp);
                }
                syncBarInsets();
            }
        });
        this.pinnedBar = text("", 13.0f, titleColor(), false);
        // One line only, ellipsized when long; tapping
        // opens the full notice in a dialog (3.0.48).
        this.pinnedBar.setSingleLine(true);
        this.pinnedBar.setMaxLines(1);
        this.pinnedBar.setEllipsize(TextUtils.TruncateAt.END);
        this.pinnedBar.setClickable(true);
        this.pinnedBar.setFocusable(true);
        this.pinnedBar.setContentDescription(
                "通知，点击查看完整内容");
        this.pinnedBar.setOnClickListener(
                new View.OnClickListener() {
            public void onClick(View view) {
                showPinnedDialog();
            }
        });
        TextView textView = this.pinnedBar;
        if (this.dark) {
            rgb = Color.argb(255, 38, 44, 58);
        } else {
            rgb = Color.argb(255, 230, 240, 255);
        }
        // Solid opaque background on the topmost layer
        // (3.0.49): message time/text must never show
        // through or draw over the notice bar.
        textView.setBackground(rounded(rgb, 12.0f));
        this.pinnedBar.setAlpha(1.0f);
        this.pinnedBar.setElevation(dpI(24.0f));
        this.pinnedBar.setTranslationZ(dpI(24.0f));
        this.pinnedBar.setPadding(dpI(10.0f), dpI(8.0f), dpI(10.0f), dpI(8.0f));
        this.pinnedBar.setVisibility(IC_TEMP);
        LinearLayout.LayoutParams layoutParams2 = new LinearLayout.LayoutParams(-1, -2);
        layoutParams2.bottomMargin = dpI(10.0f);
        // Pinned announcement belongs at the TOP of the
        // chat page (above the message list), not below
        // it above the input -- that is why admins set
        // a pin and never saw it. Insert before msgScroll
        // (index 1 when the temp notice is present).
        this.topStack.addView(this.pinnedBar,
                layoutParams2);
        this.warnBar = text("系统提示：你近期发送的文本已被系统标记并警告", 13.0f, dark ? Color.rgb(255, 107, 107) : Color.rgb(160, 0, 0), true);
        this.warnBar.setGravity(17);
        TextView textView2 = this.warnBar;
        if (this.dark) {
            rgb2 = Color.rgb(56, 28, 28);
        } else {
            rgb2 = Color.rgb(255, 228, 228);
        }
        textView2.setBackground(rounded(rgb2, 12.0f));
        this.warnBar.setPadding(dpI(10.0f), dpI(8.0f), dpI(10.0f), dpI(8.0f));
        this.warnBar.setVisibility(IC_TEMP);
        LinearLayout.LayoutParams layoutParams3 = new LinearLayout.LayoutParams(-1, -2);
        layoutParams3.topMargin = dpI(10.0f);
        this.bottomStack.addView(this.warnBar, layoutParams3);
        this.quoteBar = new LinearLayout(getContext());
        this.quoteBar.setOrientation(IC_COPY);
        this.quoteBar.setGravity(16);
        LinearLayout linearLayout2 = this.quoteBar;
        if (this.dark) {
            rgb3 = Color.rgb(40, 40, 44);
        } else {
            rgb3 = Color.rgb(232, 233, 236);
        }
        linearLayout2.setBackground(rounded(rgb3, 12.0f));
        this.quoteBar.setPadding(dpI(10.0f), dpI(8.0f), dpI(10.0f), dpI(8.0f));
        this.quoteBar.setVisibility(IC_TEMP);
        this.quoteBarText = text("", 13.0f, subColor(), false);
        this.quoteBarText.setMaxLines(IC_QUOTE);
        this.quoteBarText.setEllipsize(TextUtils.TruncateAt.END);
        this.quoteBar.addView(this.quoteBarText, new LinearLayout.LayoutParams(IC_COPY, -2, 1.0f));
        TextView text = text("✕", 16.0f, subColor(), true);
        text.setPadding(dpI(12.0f), IC_COPY, dpI(2.0f), IC_COPY);
        text.setOnClickListener(new View.OnClickListener() { // from class: klchatpage.12
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                klchatpage.this.clearQuote();
            }
        });
        this.quoteBar.addView(text);
        LinearLayout.LayoutParams layoutParams4 = new LinearLayout.LayoutParams(-1, -2);
        layoutParams4.topMargin = dpI(10.0f);
        this.bottomStack.addView(this.quoteBar, layoutParams4);
        // Realtime 256-char counter above the input:
        // appears from 200 chars, red at the cap.
        this.inputCountBar = text("", 12.0f, subColor(), false);
        this.inputCountBar.setGravity(Gravity.END);
        this.inputCountBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams countLp =
                new LinearLayout.LayoutParams(-1, -2);
        countLp.topMargin = dpI(6.0f);
        this.bottomStack.addView(this.inputCountBar, countLp);
        LinearLayout linearLayout3 = new LinearLayout(getContext());
        linearLayout3.setOrientation(IC_COPY);
        linearLayout3.setGravity(16);
        // Send ball drag/凝光 must never be clipped by
        // the input row: no clipping anywhere up the
        // chain, ball frame gets overflow room below.
        linearLayout3.setClipChildren(false);
        linearLayout3.setClipToPadding(false);
        linearLayout.setClipChildren(false);
        linearLayout.setClipToPadding(false);
        this.inputState = klchat.newTextState("");
        this.inputEnabledState = cw.V(Boolean.TRUE);
        // C版 static COUI search-box style input
        // (3.0.44, user: copy the search box, smooth
        // rounded corners, no 凝光/拖动): capsule
        // container (CouiSearchBarDefaults shape =
        // capsule, surface 40dp in a 52dp row, container
        // fill, onSurface text / onSurfaceVariant hint)
        // with a plain editor + clear button inside.
        // Static only -- no backdrop, no press/drag
        // motion. Text still syncs into inputState so
        // send/counter/cooldown logic is unchanged.
        FrameLayout inputCapsule = new FrameLayout(
                getContext());
        GradientDrawable capsuleBg = new GradientDrawable();
        capsuleBg.setCornerRadius(dpI(26.0f));
        // Frosted capsule (job35-task92): translucent
        // over the blurred backdrop, no solid white.
        capsuleBg.setColor(this.dark
                ? Color.argb(178, 44, 44, 48)
                : Color.argb(178, 255, 255, 255));
        inputCapsule.setBackground(capsuleBg);
        inputCapsule.setClipChildren(true);
        this.inputEdit = new EditText(getContext());
        this.inputEdit.setBackgroundColor(
                Color.TRANSPARENT);
        this.inputEdit.setHint(z ? "发消息…"
                : "在公开聊天室发消息…");
        this.inputEdit.setHintTextColor(subColor());
        this.inputEdit.setTextColor(titleColor());
        this.inputEdit.setTextSize(16.0f);
        this.inputEdit.setGravity(Gravity.CENTER_VERTICAL);
        this.inputEdit.setPadding(dpI(16.0f), dpI(10.0f),
                dpI(36.0f), dpI(10.0f));
        this.inputEdit.setMinHeight(dpI(52.0f));
        this.inputEdit.setMaxLines(3);
        this.inputEdit.setInputType(
                android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType
                        .TYPE_TEXT_FLAG_CAP_SENTENCES
                | android.text.InputType
                        .TYPE_TEXT_FLAG_MULTI_LINE);
        this.inputEdit.setImeOptions(
                android.view.inputmethod.EditorInfo
                        .IME_ACTION_SEND);
        this.inputEdit.setOnEditorActionListener(
                new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v,
                    int actionId,
                    android.view.KeyEvent event) {
                if (actionId == android.view.inputmethod
                        .EditorInfo.IME_ACTION_SEND) {
                    sendMessage();
                    return true;
                }
                return false;
            }
        });
        this.inputEdit.addTextChangedListener(
                new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence cs,
                    int a, int b, int c) {}
            public void onTextChanged(CharSequence cs,
                    int a, int b, int c) {}
            public void afterTextChanged(
                    android.text.Editable e) {
                if (inputSyncing) return;
                klchat.setStateText(inputState,
                        e == null ? "" : e.toString());
                enforceInputLimit();
                String now = klchat.stateText(inputState);
                if (!now.equals(e == null ? ""
                        : e.toString()))
                    syncInputEdit(now);
                updateInputClear();
                updateSendWarn();
            }
        });
        inputCapsule.addView(this.inputEdit,
                new FrameLayout.LayoutParams(-1, -2));
        this.inputClear = text("\u2715", 14.0f,
                subColor(), false);
        this.inputClear.setGravity(Gravity.CENTER);
        this.inputClear.setVisibility(View.GONE);
        this.inputClear.setOnClickListener(
                new OnClickListener() {
            public void onClick(View v) {
                klchat.setStateText(inputState, "");
                syncInputEdit("");
                updateInputCount(0, false);
                updateInputClear();
                updateSendWarn();
            }
        });
        FrameLayout.LayoutParams clearLp =
                new FrameLayout.LayoutParams(
                        dpI(36.0f), dpI(52.0f));
        clearLp.gravity = Gravity.END
                | Gravity.CENTER_VERTICAL;
        inputCapsule.addView(this.inputClear, clearLp);
        linearLayout3.addView(inputCapsule,
                new LinearLayout.LayoutParams(IC_COPY, -2,
                        1.0f));
        klcompose klcomposeVar2 = new klcompose(getContext());
        klcomposeVar2.setParentCompositionContext((sq) null);
        klcomposeVar2.setContent(new klchatbtn("↑", true, this.dark, true, 52, new ee0() { // from class: klchatpage.16
            public Object invoke() {
                klchatpage.this.sendMessage();
                return tf2.a;
            }
        }));
        // Overflow frame: the 52dp send ball sits
        // centred in a 64dp frame with clipping off, so
        // its drag deformation / 凝光 glow renders in
        // full and is never cut by the input capsule.
        FrameLayout frameLayout = new FrameLayout(getContext());
        frameLayout.setClipChildren(false);
        frameLayout.setClipToPadding(false);
        frameLayout.setElevation(dpI(8.0f));
        FrameLayout.LayoutParams ballLp =
                new FrameLayout.LayoutParams(
                        dpI(52.0f), dpI(52.0f));
        ballLp.gravity = Gravity.CENTER;
        frameLayout.addView(klcomposeVar2, ballLp);
        // Banned-word realtime warning overlay on the
        // send ball: red gradient, slow smooth
        // brightness pulse while the input hits the
        // local banned list. Non-clickable so taps and
        // drag still reach the ball underneath.
        this.sendWarnOverlay = new View(getContext());
        GradientDrawable warnBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(255, 107, 107),
                        Color.rgb(230, 25, 25),
                        Color.rgb(160, 0, 0)});
        warnBg.setShape(GradientDrawable.OVAL);
        this.sendWarnOverlay.setBackground(warnBg);
        this.sendWarnOverlay.setAlpha(0.0f);
        this.sendWarnOverlay.setVisibility(View.GONE);
        this.sendWarnOverlay.setClickable(false);
        this.sendWarnOverlay.setFocusable(false);
        FrameLayout.LayoutParams warnLp =
                new FrameLayout.LayoutParams(
                        dpI(52.0f), dpI(52.0f));
        warnLp.gravity = Gravity.CENTER;
        frameLayout.addView(this.sendWarnOverlay, warnLp);
        this.sendSpinner = new FrameLayout(getContext());
        GradientDrawable gradientDrawable = new GradientDrawable();
        gradientDrawable.setShape(IC_RECALL);
        gradientDrawable.setColor(Color.rgb(IC_TRASH, 132, 255));
        this.sendSpinner.setBackground(gradientDrawable);
        this.sendSpinner.setClickable(true);
        this.sendSpinner.setOnClickListener(new View.OnClickListener() { // from class: klchatpage.17
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
            }
        });
        ProgressBar progressBar = new ProgressBar(getContext());
        progressBar.setIndeterminate(true);
        progressBar.setIndeterminateTintList(ColorStateList.valueOf(-1));
        FrameLayout.LayoutParams layoutParams5 = new FrameLayout.LayoutParams(dpI(26.0f), dpI(26.0f));
        layoutParams5.gravity = 17;
        this.sendSpinner.addView(progressBar, layoutParams5);
        this.sendSpinner.setVisibility(this.sending ? IC_COPY : IC_TEMP);
        FrameLayout.LayoutParams spinLp =
                new FrameLayout.LayoutParams(
                        dpI(52.0f), dpI(52.0f));
        spinLp.gravity = Gravity.CENTER;
        frameLayout.addView(this.sendSpinner, spinLp);
        LinearLayout.LayoutParams layoutParams6 = new LinearLayout.LayoutParams(dpI(64.0f), dpI(64.0f));
        layoutParams6.leftMargin = dpI(4.0f);
        linearLayout3.addView(frameLayout, layoutParams6);
        frameLayout.bringToFront();
        LinearLayout.LayoutParams layoutParams7 = new LinearLayout.LayoutParams(-1, -2);
        layoutParams7.topMargin = dpI(4.0f);
        this.bottomStack.addView(linearLayout3, layoutParams7);
        this.refreshSegment();
        this.content.addView(linearLayout, new FrameLayout.LayoutParams(-1, -1));
        syncBarInsets();
        this.msgBox.addView(text("加载中…", 14.0f, subColor(), false));
        applyCooldownUi();
        fetchMessages(true);
        if (z) {
            markRead();
        }
    }

    private String messagesPath() {
        if (this.chatKind == null) {
            return "/api/chat/public?after=" + klchat.enc(this.lastMsgId) + "&limit=50";
        }
        return "/api/chat/" + this.chatKind + "?with=" + klchat.enc(this.chatWith) + "&after=" + klchat.enc(this.lastMsgId) + "&limit=50";
    }

    /** Top-of-list history status row (job35-task92).
     *  No button any more: pulling down at the top of
     *  the list loads the next earlier page (50 per
     *  pull, no total cap; first entry loads only the
     *  latest 50). This row only reports state:
     *  下拉加载更早消息 / 加载中… / 加载失败，下拉重试 /
     *  没有更早消息了 (only when truly exhausted).
     *  Hidden until the first page is on screen. */
    private void ensureHistHeader() {
        if (msgBox == null) return;
        if (histHeader == null) {
            histHeader = text("下拉加载更早消息", 13.0f,
                    subColor(), false);
            histHeader.setGravity(17);
            histHeader.setPadding(0, dpI(12.0f), 0,
                    dpI(12.0f));
            histHeader.setClickable(false);
            histHeader.setFocusable(false);
        }
        if (histHeader.getParent() != msgBox)
            msgBox.addView(histHeader, 0);
        updateHistHeader();
    }
    private void updateHistHeader() {
        if (histHeader == null) return;
        histHeader.setClickable(false);
        if (hist.firstId() <= 0L) {
            barToggle(histHeader, false);
            return;
        }
        barToggle(histHeader, true);
        if (hist.loading()) {
            histHeader.setText("加载中…");
        } else if (hist.exhausted()) {
            histHeader.setText("没有更早消息了");
        } else if (hist.failed()) {
            histHeader.setText("加载失败，下拉重试");
        } else {
            histHeader.setText("下拉加载更早消息");
        }
    }

    /** Pull-down at the very top loads one earlier
     *  page. Observe-only: never consumes the event,
     *  so scrolling, long-press menus and avatar taps
     *  behave exactly as before. One trigger per
     *  gesture; beginLoad() additionally gates while
     *  loading / exhausted, so repeated pulls cannot
     *  double-fetch. */
    private void onPullTouch(MotionEvent ev) {
        if (msgScroll == null) return;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            pullStartY = ev.getY();
            pullAtTop = msgScroll.getScrollY() <= 0;
            pullTriggered = false;
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (pullAtTop && !pullTriggered
                    && msgScroll.getScrollY() <= 0
                    && ev.getY() - pullStartY
                            > dpI(64.0f)) {
                pullTriggered = true;
                loadOlderMessages();
            }
        } else if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            pullAtTop = false;
            pullTriggered = false;
        }
    }

    /** Load one page (50) of earlier messages and merge
     *  it above the shown ones. De-duplication and order
     *  come from appendMessage/seenMsgIds + the server
     *  returning the page in ascending id order; the
     *  reading position is kept by compensating the
     *  scroll offset with the inserted height. A failed
     *  load changes nothing on screen and keeps the
     *  cursor, so the next pull retries the same page. */
    private void loadOlderMessages() {
        if (destroyed || msgBox == null) return;
        final long cursor = hist.beginLoad();
        if (cursor <= 0L) {
            updateHistHeader();
            return;
        }
        updateHistHeader();
        final String kind = chatKind;
        final int tabSnap = tab;
        final String withSnap = chatWith;
        final LinearLayout boxSnap = msgBox;
        final int genSnap = histGen;
        final String path = kind == null
                ? "/api/chat/public?before=" + cursor
                        + "&limit=" + klchathist.PAGE
                : "/api/chat/" + kind + "?with="
                        + klchat.enc(withSnap)
                        + "&before=" + cursor
                        + "&limit=" + klchathist.PAGE;
        klchat.request("GET", path, (JSONObject) null,
                new klchat.Cb() {
            public void onOk(JSONObject jSONObject) {
                if (destroyed || msgBox != boxSnap
                        || histGen != genSnap
                        || (kind == null
                            ? (chatKind != null
                                || tab != tabSnap)
                            : (!kind.equals(chatKind)
                                || !withSnap.equals(
                                        chatWith))))
                    return;
                JSONArray arr = jSONObject
                        .optJSONArray("messages");
                int raw = arr == null ? 0 : arr.length();
                boolean hasMoreKnown = jSONObject
                        .has("hasMoreBefore");
                boolean hasMore = jSONObject
                        .optBoolean("hasMoreBefore", false);
                final int oldScrollY = msgScroll == null
                        ? 0 : msgScroll.getScrollY();
                final int oldHeight = msgBox.getHeight();
                ensureHistHeader();
                prependIndex = histHeader != null
                        && histHeader.getParent() == msgBox
                        ? 1 : 0;
                prependLastMs = 0L;
                prependCooldown = false;
                int inserted = 0;
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject m = arr.optJSONObject(i);
                        if (m != null && appendMessage(m))
                            inserted++;
                    }
                }
                prependIndex = -1;
                hist.loadOk(raw, inserted, hasMoreKnown,
                        hasMore);
                updateHistHeader();
                if (inserted > 0 && msgScroll != null) {
                    // Keep the reading position: content
                    // grew above the viewport, so shift
                    // the scroll offset by exactly the
                    // inserted height once layout lands.
                    final boolean[] done =
                            new boolean[1];
                    msgBox.addOnLayoutChangeListener(
                            new View
                            .OnLayoutChangeListener() {
                        public void onLayoutChange(
                                View v, int l, int t,
                                int r, int b, int ol,
                                int ot, int orr,
                                int ob) {
                            if (done[0]) return;
                            int delta = msgBox.getHeight()
                                    - oldHeight;
                            if (delta == 0) return;
                            done[0] = true;
                            msgBox.removeOnLayoutChangeListener(
                                    this);
                            if (!destroyed
                                    && msgBox == boxSnap
                                    && histGen == genSnap
                                    && msgScroll != null)
                                msgScroll.scrollTo(0,
                                        oldScrollY + delta);
                        }
                    });
                }
            }
            public void onErr(String str) {
                if (destroyed || msgBox != boxSnap
                        || histGen != genSnap)
                    return;
                // Shown messages and cursor untouched;
                // header offers retry of the same page.
                hist.loadFail();
                updateHistHeader();
            }
        });
    }

    private int renderMessages(JSONObject jSONObject, boolean z) {
        Object opt = jSONObject.opt("me");
        String str = this.meId;
        if (opt instanceof JSONObject) {
            str = klchat.idString((JSONObject) opt, "userId");
        } else if (opt != null) {
            str = String.valueOf(opt);
        }
        if (!z && !this.accountReloading && this.meId.length() > 0 && str.length() > 0 && !str.equals(this.meId) && this.msgBox != null && this.msgBox.getChildCount() > 0) {
            this.accountReloading = true;
            this.meId = str;
            this.seenMsgIds.clear();
            this.msgHolders.clear();
            this.lastMsgId = "";
            this.hist.reset();
            this.histGen++;
            this.prependIndex = -1;
            this.lastMsgMs = 0L;
            this.timeCooldown = false;
            this.msgBox.removeAllViews();
            fetchMessages(true);
            this.accountReloading = false;
            return IC_COPY;
        }
        this.meId = str;
        checkWarning();
        JSONArray optJSONArray = jSONObject.optJSONArray("messages");
        if (z) {
            this.msgBox.removeAllViews();
        }
        int i = IC_COPY;
        if (optJSONArray != null) {
            for (int i2 = IC_COPY; i2 < optJSONArray.length(); i2 += IC_RECALL) {
                JSONObject optJSONObject = optJSONArray.optJSONObject(i2);
                if (optJSONObject != null && appendMessage(optJSONObject)) {
                    i += IC_RECALL;
                }
            }
        }
        if (z) {
            // First page = latest 50: record whether an
            // earlier page exists (server flag, else a
            // short page means none).
            hist.noteInitial(
                    optJSONArray == null ? 0
                            : optJSONArray.length(),
                    jSONObject.has("hasMoreBefore"),
                    jSONObject.optBoolean(
                            "hasMoreBefore", false));
        }
        ensureHistHeader();
        invalidateBlurs();
        return i;
    }

    private void fetchMessages(final boolean z) {
        JSONObject cachedPublic;
        if (this.fetching || this.destroyed) {
            return;
        }
        boolean z2 = false;
        if (z && this.chatKind == null && this.msgBox != null && (cachedPublic = klchat.cachedPublic()) != null) {
            this.msgBox.removeAllViews();
            renderMessages(cachedPublic, false);
            // Cache holds the latest page, so its
            // hasMoreBefore / short-page shape decides
            // the history header just like a first fetch.
            JSONArray cachedArr = cachedPublic
                    .optJSONArray("messages");
            hist.noteInitial(
                    cachedArr == null ? 0
                            : cachedArr.length(),
                    cachedPublic.has("hasMoreBefore"),
                    cachedPublic.optBoolean(
                            "hasMoreBefore", false));
            updateHistHeader();
            applyCooldownUi();
            z2 = hist.firstId() > 0L;
            if (z2) {
                scrollToBottom();
            }
        }
        final boolean z3 = z2;
        this.fetching = true;
        final String str = this.chatKind;
        final int i = this.tab;
        klchat.request("GET", messagesPath(), (JSONObject) null, new klchat.Cb() { // from class: klchatpage.18
            public void onOk(JSONObject jSONObject) {
                String str2;
                klchatpage.this.fetching = false;
                if (klchatpage.this.destroyed || klchatpage.this.msgBox == null) {
                    return;
                }
                if (str == null) {
                    if (klchatpage.this.chatKind != null || klchatpage.this.tab != i) {
                        return;
                    }
                } else if (!str.equals(klchatpage.this.chatKind)) {
                    return;
                }
                int renderMessages = klchatpage.this.renderMessages(jSONObject, z && !z3);
                // Pinned/slow/room state rides every response
                // (klchat.noteRoomState); repaint the top
                // announcement bar on each poll so a pin set
                // or cancelled in admin shows/disappears
                // within one poll, no reopen needed.
                klchatpage.this.applyCooldownUi();
                if (z && !z3 && klchatpage.this.hist.firstId() <= 0L) {
                    klchatpage klchatpageVar = klchatpage.this;
                    if (klchatpage.this.chatKind == null) {
                        str2 = "还没有消息，来发第一条吧";
                    } else {
                        str2 = "还没有消息，打个招呼吧";
                    }
                    TextView text = klchatpageVar.text(str2, 14.0f, klchatpage.this.subColor(), false);
                    text.setGravity(17);
                    text.setPadding(klchatpage.IC_COPY, klchatpage.this.dpI(24.0f), klchatpage.IC_COPY, klchatpage.IC_COPY);
                    klchatpage.this.msgBox.addView(text);
                }
                if (renderMessages > 0) {
                    klchatpage.this.scrollToBottom();
                    if (klchatpage.this.chatKind != null && !z) {
                        klchatpage.this.markRead();
                    }
                }
            }

            public void onErr(String str2) {
                klchatpage.this.fetching = false;
                if (klchatpage.this.destroyed || !z || klchatpage.this.msgBox == null) {
                    return;
                }
                klchatpage.this.msgBox.removeAllViews();
                TextView text = klchatpage.this.text("加载失败：" + str2 + "\n点这里重试", 14.0f, klchatpage.this.subColor(), false);
                text.setGravity(17);
                text.setPadding(klchatpage.IC_COPY, klchatpage.this.dpI(24.0f), klchatpage.IC_COPY, klchatpage.IC_COPY);
                text.setOnClickListener(new View.OnClickListener() { // from class: klchatpage.18.1
                    @Override // android.view.View.OnClickListener
                    public void onClick(View view) {
                        klchatpage.this.msgBox.removeAllViews();
                        klchatpage.this.msgBox.addView(klchatpage.this.text("加载中…", 14.0f, klchatpage.this.subColor(), false));
                        klchatpage.this.fetchMessages(true);
                    }
                });
                klchatpage.this.msgBox.addView(text);
            }
        });
    }

    private void scrollToBottom() {
        if (msgScroll == null) return;
        // Menu open: do not auto-scroll the anchor away
        // under the fixed-coordinate popup (mis-tap risk
        // on admin actions). Next poll/send scrolls.
        if (bubblePopup != null
                && bubblePopup.isShowing()) return;
        msgScroll.post(new Runnable() {
            public void run() {
                if (msgScroll != null)
                    msgScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }
    private void fetchRecallWindow() {
        String str;
        if (this.fetchingRecall || this.destroyed || this.msgBox == null) {
            return;
        }
        this.fetchingRecall = true;
        final String str2 = this.chatKind;
        final int i = this.tab;
        final String str3 = this.chatWith;
        final LinearLayout linearLayout = this.msgBox;
        if (this.chatKind == null) {
            str = "/api/chat/public?after=0&limit=50";
        } else {
            str = "/api/chat/" + this.chatKind + "?with=" + klchat.enc(this.chatWith) + "&after=0&limit=50";
        }
        klchat.request("GET", str, (JSONObject) null, new klchat.Cb() { // from class: klchatpage.20
            public void onOk(JSONObject jSONObject) {
                klchatpage.this.fetchingRecall = false;
                if (klchatpage.this.destroyed || klchatpage.this.msgBox != linearLayout) {
                    return;
                }
                if (str2 == null) {
                    if (klchatpage.this.chatKind != null || klchatpage.this.tab != i) {
                        return;
                    }
                } else if (!str2.equals(klchatpage.this.chatKind) || !str3.equals(klchatpage.this.chatWith)) {
                    return;
                }
                klchatpage.this.checkWarning();
                JSONArray optJSONArray = jSONObject.optJSONArray("messages");
                if (optJSONArray == null) {
                    return;
                }
                for (int i2 = klchatpage.IC_COPY; i2 < optJSONArray.length(); i2 += klchatpage.IC_RECALL) {
                    JSONObject optJSONObject = optJSONArray.optJSONObject(i2);
                    if (optJSONObject != null) {
                        klchatpage.this.updateRecalled(optJSONObject);
                    }
                }
            }

            public void onErr(String str4) {
                klchatpage.this.fetchingRecall = false;
            }
        });
    }

    private String recallPlaceholder(String str) {
        return "该消息已被撤回";
    }

    private boolean isRecalled(JSONObject jSONObject) {
        return jSONObject.optBoolean("recalled", false) || (jSONObject.has("recalledAt") && !jSONObject.isNull("recalledAt"));
    }

    private void applyRecalled(TextView textView, String str) {
        int rgb;
        textView.setText(recallPlaceholder(str));
        textView.setTextColor(subColor());
        if (this.dark) {
            rgb = Color.rgb(40, 40, 44);
        } else {
            rgb = Color.rgb(232, 233, 236);
        }
        textView.setBackground(rounded(rgb, 16.0f));
        textView.setOnLongClickListener(null);
        textView.setOnTouchListener(null);
    }

    private boolean updateRecalled(JSONObject jSONObject) {
        MsgHolder msgHolder;
        if (!isRecalled(jSONObject) || (msgHolder = this.msgHolders.get(klchat.idString(jSONObject, "id"))) == null || msgHolder.recalled) {
            return false;
        }
        String optString = jSONObject.optString("nickname", "");
        if (optString.trim().length() > 0) {
            msgHolder.nickname = optString;
        }
        msgHolder.recalled = true;
        applyRecalled(msgHolder.bubble, msgHolder.nickname);
        return true;
    }

    private void attachBubblePress(final TextView textView, final int i) {
        textView.setOnTouchListener(new View.OnTouchListener() { // from class: klchatpage.21
            @Override // android.view.View.OnTouchListener
            public boolean onTouch(View view, MotionEvent motionEvent) {
                int actionMasked = motionEvent.getActionMasked();
                if (actionMasked == 0) {
                    textView.setBackground(klchatpage.this.rounded(Color.rgb((int) (Color.red(i) * 0.72f), (int) (Color.green(i) * 0.72f), (int) (Color.blue(i) * 0.72f)), 16.0f));
                    return false;
                }
                if (actionMasked == klchatpage.IC_RECALL || actionMasked == klchatpage.IC_ADD) {
                    textView.setBackground(klchatpage.this.rounded(i, 16.0f));
                    return false;
                }
                return false;
            }
        });
    }

    private boolean appendMessage(final JSONObject jSONObject) {
        boolean z;
        int titleColor;
        int rgb;
        int subColor;
        JSONObject optJSONObject;
        String idString = klchat.idString(jSONObject, "id");
        if (idString.length() > 0) {
            if (this.seenMsgIds.contains(idString)) {
                updateRecalled(jSONObject);
                return false;
            }
            this.seenMsgIds.add(idString);
            // History pages insert older ids: the poll
            // cursor (lastMsgId) must only move forward,
            // the history cursor (hist.firstId) only back.
            long idNum = klchathist.parseId(idString);
            hist.noteShown(idNum);
            if (idNum > klchathist.parseId(this.lastMsgId))
                this.lastMsgId = idString;
        }
        final String idString2 = klchat.idString(jSONObject, "userId");
        final Object idValue = klchat.idValue(jSONObject, "userId");
        if ("900000001".equals(idString2)) hideBotTyping();
        final String optString = jSONObject.optString("nickname", "用户");
        final String optString2 = jSONObject.optString("avatar", "");
        final String optString3 = jSONObject.optString("text", "");
        if (jSONObject.has("mine")) {
            z = jSONObject.optBoolean("mine", false);
        } else {
            z = this.meId.length() > 0 && this.meId.equals(idString2);
        }
        boolean z2 = z;
        LinearLayout linearLayout = new LinearLayout(getContext());
        linearLayout.setOrientation(IC_COPY);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
        layoutParams.bottomMargin = dpI(12.0f);
        linearLayout.setLayoutParams(layoutParams);
        LinearLayout linearLayout2 = new LinearLayout(getContext());
        linearLayout2.setOrientation(IC_RECALL);
        TextView text = text(optString, 12.0f, subColor(), false);
        text.setMaxWidth(dpI(170.0f));
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        boolean isRecalled = isRecalled(jSONObject);
        boolean z3 = !isRecalled && (jSONObject.optBoolean("flagged", false) || jSONObject.optBoolean("banned", false) || jSONObject.optBoolean("profanity", false) || jSONObject.optBoolean("violation", false) || (jSONObject.has("flagLabel") && jSONObject.optString("flagLabel", "").length() > 0));
        // Flagged: bubble turns red only -- no warning
        // icon, no 违禁 label beside the nickname.
        if (jSONObject.optBoolean("pinned", false)) {
            text.setText(String.valueOf(text.getText()) + "  置顶");
        }
        String recallPlaceholder = isRecalled ? recallPlaceholder(optString) : optString3;
        if (isRecalled) {
            titleColor = subColor();
        } else if (z3) {
            titleColor = dark ? Color.rgb(255, 107, 107)
                    : Color.rgb(200, 30, 30);
        } else {
            titleColor = z2 ? -1 : titleColor();
        }
        final TextView text2 = text(recallPlaceholder, 16.0f, titleColor, false);
        if (isRecalled) {
            rgb = this.dark ? Color.rgb(40, 40, 44) : Color.rgb(232, 233, 236);
        } else if (z3) {
            rgb = this.dark ? Color.rgb(64, 30, 30) : Color.rgb(255, 226, 226);
        } else {
            rgb = z2 ? Color.rgb(IC_TRASH, 132, 255) : cardColor();
        }
        int i = rgb;
        text2.setBackground(rounded(i, 16.0f));
        if (!isRecalled) {
            String optString5 = jSONObject.optString("quoteText", "");
            String optString6 = jSONObject.optString("quoteNickname", "");
            String idString3 = klchat.idString(jSONObject, "quoteId");
            if (idString3.length() == 0 || "null".equals(idString3)) {
                idString3 = klchat.idString(jSONObject, "quoteMessageId");
            }
            if (optString5.trim().length() == 0 && (optJSONObject = jSONObject.optJSONObject("quote")) != null) {
                optString5 = optJSONObject.optString("text", optJSONObject.optString("quoteText", ""));
                optString6 = optJSONObject.optString("nickname", optJSONObject.optString("quoteNickname", ""));
                if (idString3.length() == 0 || "null".equals(idString3)) {
                    idString3 = klchat.idString(optJSONObject, "quoteId");
                }
            }
            if (optString5.trim().length() > 0) {
                final String str = idString3;
                String str2 = (optString6.trim().length() > 0 ? optString6.trim() : "引用") + "：" + quoteSummary(optString5, 16);
                SpannableString spannableString = new SpannableString(str2 + "\n" + optString3);
                spannableString.setSpan(new RelativeSizeSpan(0.82f), IC_COPY, str2.length(), 33);
                if (z2) {
                    subColor = Color.argb(205, 255, 255, 255);
                } else {
                    subColor = subColor();
                }
                spannableString.setSpan(new ForegroundColorSpan(subColor), IC_COPY, str2.length(), 33);
                if (str.length() > 0 && !"null".equals(str)) {
                    spannableString.setSpan(new ClickableSpan() { // from class: klchatpage.22
                        @Override // android.text.style.ClickableSpan
                        public void onClick(View view) {
                            if (System.currentTimeMillis() - klchatpage.this.bubbleMenuAtMs < 700) {
                                return;
                            }
                            klchatpage.this.jumpToQuote(str);
                        }

                        @Override // android.text.style.ClickableSpan, android.text.style.CharacterStyle
                        public void updateDrawState(TextPaint textPaint) {
                        }
                    }, IC_COPY, str2.length(), 33);
                    text2.setMovementMethod(LinkMovementMethod.getInstance());
                    text2.setHighlightColor(IC_COPY);
                }
                text2.setText(spannableString);
            }
        }
        if (!isRecalled) {
            applyLinks(text2, optString3, z2, z3);
            attachBubblePress(text2, i);
        }
        text2.setPadding(dpI(14.0f), dpI(10.0f), dpI(14.0f), dpI(10.0f));
        text2.setMaxWidth(dpI(260.0f));
        LinearLayout linearLayout3 = new LinearLayout(getContext());
        linearLayout3.setOrientation(IC_COPY);
        linearLayout3.setGravity(16);
        final String optString7 = jSONObject.optString("tag", "");
        // Server-derived (verified bound email only): target
        // is the admin -> no mute entry in the user menu.
        final boolean targetAdmin =
                jSONObject.optBoolean("isAdmin", false);
        TextView tagBadge = tagBadge(optString7);
        if (z2) {
            text.setGravity(8388613);
            linearLayout2.setGravity(8388613);
            linearLayout3.setGravity(8388629);
            if (tagBadge != null) {
                LinearLayout.LayoutParams layoutParams2 = (LinearLayout.LayoutParams) tagBadge.getLayoutParams();
                layoutParams2.leftMargin = IC_COPY;
                layoutParams2.rightMargin = dpI(6.0f);
                linearLayout3.addView(tagBadge);
            }
            linearLayout3.addView(text);
            LinearLayout.LayoutParams layoutParams3 = new LinearLayout.LayoutParams(-2, -2);
            layoutParams3.gravity = 8388613;
            linearLayout2.addView(linearLayout3, layoutParams3);
            LinearLayout.LayoutParams layoutParams4 = new LinearLayout.LayoutParams(-2, -2);
            layoutParams4.topMargin = dpI(4.0f);
            layoutParams4.gravity = 8388613;
            linearLayout2.addView(text2, layoutParams4);
            linearLayout.addView(new View(getContext()), new LinearLayout.LayoutParams(IC_COPY, IC_RECALL, 1.0f));
            linearLayout.addView(linearLayout2);
            View avatarView = avatarView(optString, optString2, 40);
            LinearLayout.LayoutParams layoutParams5 = new LinearLayout.LayoutParams(dpI(40.0f), dpI(40.0f));
            layoutParams5.leftMargin = dpI(10.0f);
            linearLayout.addView(avatarView, layoutParams5);
            avatarView.setOnClickListener(new View.OnClickListener() { // from class: klchatpage.23
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    klchatpage.this.showProfile(optString, optString2, optString7, idString2, true);
                }
            });
            if (!isRecalled) {
                final Object idValue2 = klchat.idValue(jSONObject, "id");
                final long createdMs = createdMs(jSONObject);
                final String idString4 = klchat.idString(jSONObject, "id");
                View.OnLongClickListener onLongClickListener = new View.OnLongClickListener() { // from class: klchatpage.24
                    @Override // android.view.View.OnLongClickListener
                    public boolean onLongClick(View view) {
                        klchatpage.this.showBubbleMenu(optString, optString3, true, idValue2, createdMs, text2, idString4);
                        return true;
                    }
                };
                text2.setLongClickable(true);
                text2.setOnLongClickListener(onLongClickListener);
                // Avatar long-press stays profile-card
                // territory (tap opens it); only the
                // bubble long-press opens the COUI Menu.
            }
        } else {
            View avatarView2 = avatarView(optString, optString2, 40);
            LinearLayout.LayoutParams layoutParams6 = new LinearLayout.LayoutParams(dpI(40.0f), dpI(40.0f));
            layoutParams6.rightMargin = dpI(10.0f);
            linearLayout.addView(avatarView2, layoutParams6);
            linearLayout3.setGravity(8388627);
            linearLayout3.addView(text);
            if (tagBadge != null) {
                linearLayout3.addView(tagBadge);
            }
            LinearLayout.LayoutParams layoutParams7 = new LinearLayout.LayoutParams(-2, -2);
            layoutParams7.gravity = 8388611;
            linearLayout2.addView(linearLayout3, layoutParams7);
            LinearLayout.LayoutParams layoutParams8 = new LinearLayout.LayoutParams(-2, -2);
            layoutParams8.topMargin = dpI(4.0f);
            layoutParams8.gravity = 8388611;
            linearLayout2.addView(text2, layoutParams8);
            linearLayout.addView(linearLayout2);
            View.OnClickListener onClickListener = new View.OnClickListener() { // from class: klchatpage.25
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    klchatpage.this.showProfile(optString, optString2, optString7, idString2, false, idValue, klchat.idValue(jSONObject, "id"), targetAdmin);
                }
            };
            avatarView2.setOnClickListener(onClickListener);
            text.setOnClickListener(onClickListener);
            if (!isRecalled) {
                final Object idValue3 = klchat.idValue(jSONObject, "id");
                final long createdMs2 = createdMs(jSONObject);
                final String idString5 = klchat.idString(jSONObject, "id");
                text2.setLongClickable(true);
                text2.setOnLongClickListener(new View.OnLongClickListener() { // from class: klchatpage.26
                    @Override // android.view.View.OnLongClickListener
                    public boolean onLongClick(View view) {
                        klchatpage.this.showBubbleMenu(optString, optString3, false, idValue3, createdMs2, text2, idString5);
                        return true;
                    }
                });
            }
        }
        if (idString.length() > 0) {
            MsgHolder msgHolder = new MsgHolder();
            msgHolder.bubble = text2;
            msgHolder.nickname = optString;
            msgHolder.recalled = isRecalled;
            msgHolder.row = linearLayout;
            msgHolder.bubbleColor = i;
            this.msgHolders.put(idString, msgHolder);
        }
        long createdMs3 = createdMs(jSONObject);
        if (prependIndex >= 0) {
            // Older page: insert below the history
            // header, above everything already shown,
            // in the page's ascending order. Time
            // grouping uses its own state so the newest
            // end's grouping (lastMsgMs) is untouched.
            if (shouldShowTimePrepend(createdMs3)) {
                this.msgBox.addView(
                        groupTimeView(createdMs3),
                        prependIndex++);
            }
            this.msgBox.addView(linearLayout,
                    prependIndex++);
        } else {
            if (shouldShowTime(createdMs3)) {
                this.msgBox.addView(groupTimeView(createdMs3));
            }
            this.msgBox.addView(linearLayout);
        }
        return true;
    }

    /** shouldShowTime twin for a prepended older page
     *  (same gaps/cooldown, separate state). */
    private boolean shouldShowTimePrepend(long j) {
        if (j <= 0) return false;
        if (prependLastMs <= 0) {
            prependLastMs = j;
            prependCooldown = false;
            return true;
        }
        long gap = j - prependLastMs;
        if (gap < 0) gap = 0;
        boolean show;
        if (gap > 900000) show = true;
        else if (gap > 600000) show = !prependCooldown;
        else show = false;
        if (gap <= 480000) prependCooldown = true;
        else if (show || gap > 600000)
            prependCooldown = false;
        prependLastMs = j;
        return show;
    }

    private long createdMs(JSONObject jSONObject) {
        Object opt = jSONObject.opt("createdAt");
        if (opt == null) {
            opt = jSONObject.opt("created_at");
        }
        if (opt == null) {
            opt = jSONObject.opt("time");
        }
        if (opt instanceof Number) {
            long longValue = ((Number) opt).longValue();
            return longValue < 100000000000L ? longValue * 1000 : longValue;
        }
        if (opt != null) {
            String replace = String.valueOf(opt).trim().replace('T', ' ');
            if (replace.length() > 19) {
                replace = replace.substring(IC_COPY, 19);
            }
            String[] strArr = {"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm:ss"};
            int length = strArr.length;
            for (int i = IC_COPY; i < length; i += IC_RECALL) {
                try {
                    return new SimpleDateFormat(strArr[i], Locale.CHINA).parse(replace).getTime();
                } catch (Throwable th) {
                }
            }
            return 0L;
        }
        return 0L;
    }

    private boolean shouldShowTime(long j) {
        boolean z;
        if (j <= 0) {
            return false;
        }
        if (this.lastMsgMs <= 0) {
            this.lastMsgMs = j;
            this.timeCooldown = false;
            return true;
        }
        long j2 = j - this.lastMsgMs;
        if (j2 < 0) {
            j2 = 0;
        }
        if (j2 > 900000) {
            z = true;
        } else if (j2 > 600000) {
            z = !this.timeCooldown;
        } else {
            z = false;
        }
        if (j2 <= 480000) {
            this.timeCooldown = true;
        } else if (z || j2 > 600000) {
            this.timeCooldown = false;
        }
        this.lastMsgMs = j;
        return z;
    }

    private String groupTimeText(long j) {
        Calendar calendar = Calendar.getInstance(Locale.CHINA);
        calendar.setTimeInMillis(j);
        Calendar calendar2 = Calendar.getInstance(Locale.CHINA);
        String format = new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(j));
        if (calendar.get(IC_RECALL) == calendar2.get(IC_RECALL) && calendar.get(IC_WARN) == calendar2.get(IC_WARN)) {
            return format;
        }
        calendar2.add(IC_WARN, -1);
        if (calendar.get(IC_RECALL) == calendar2.get(IC_RECALL) && calendar.get(IC_WARN) == calendar2.get(IC_WARN)) {
            return "昨天 " + format;
        }
        if (calendar.get(IC_RECALL) == Calendar.getInstance(Locale.CHINA).get(IC_RECALL)) {
            return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(j));
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(j));
    }

    private TextView groupTimeView(long j) {
        TextView text = text(groupTimeText(j), 12.0f, subColor(), false);
        text.setGravity(17);
        LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(-1, -2);
        layoutParams.topMargin = dpI(6.0f);
        layoutParams.bottomMargin = dpI(10.0f);
        text.setLayoutParams(layoutParams);
        return text;
    }

    /** COUI Menu popup (see showCouiMenu): anchored
     *  at the button/bubble/avatar position, vertical
     *  rows, selected row light-blue + check. Native
     *  Views only inside the PopupWindow: its decor
     *  has no ViewTree owners and Compose content
     *  crashed on attach twice. */
    private android.widget.PopupWindow bubblePopup;
    private View bubblePopupBox;
    private void dismissBubblePopup() {
        dismissBubblePopup(true);
    }
    /** Menu close is the exact reverse of its entry
     *  (scale back to 0.85 at the anchor pivot, fade,
     *  blur shallow->deep, shared exit curve), then
     *  the PopupWindow actually dismisses. Instant
     *  path is only for detach, where no window is
     *  left to animate in. */
    private void dismissBubblePopup(boolean animated) {
        final android.widget.PopupWindow pop =
                bubblePopup;
        if (pop == null) return;
        bubblePopup = null;
        final View box = bubblePopupBox;
        bubblePopupBox = null;
        if (!animated || box == null
                || klcouimotion.reducedMotion(
                        getContext())) {
            try { pop.dismiss(); }
            catch (Throwable ignored) {}
            return;
        }
        box.animate().cancel();
        box.animate().alpha(0f).scaleX(0.85f)
                .scaleY(0.85f)
                .setDuration(klcouimotion.DUR_POP_MS)
                .setInterpolator(
                        klcouimotion.exitInterpolator())
                .setUpdateListener(new android.animation
                        .ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        klcouimotion.setBlur(box,
                                12f * (1f - box.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        klcouimotion.clearBlur(box);
                        try { pop.dismiss(); }
                        catch (Throwable ignored) {}
                    }
                }).start();
        // Safety net: if the animator is cancelled by
        // a detach, still release the popup window.
        box.postDelayed(new Runnable() {
            public void run() {
                try {
                    if (pop.isShowing()) pop.dismiss();
                } catch (Throwable ignored) {}
            }
        }, klcouimotion.DUR_POP_MS + 200L);
    }
    private static final class GridItem {
        final int icon; final String label;
        final boolean selected;
        final ee0 action;
        GridItem(int icon, String label,
                boolean selected, ee0 action) {
            this.icon = icon; this.label = label;
            this.selected = selected;
            this.action = action;
        }
    }
    // Dark-menu icon ids (drawn by MenuIconView).
    private static final int IC_COPY = 0, IC_RECALL = 1,
            IC_QUOTE = 2, IC_ADD = 3, IC_REPORT = 4,
            IC_MUTE = 5, IC_WARN = 6, IC_BAN = 7,
            IC_TEMP = 8, IC_BLOCK = 9, IC_TRASH = 10,
            IC_PERSON = 11, IC_ID = 12, IC_OK = 13,
            IC_CLOCK = 14, IC_REMOVE = 15;
    /** Line icon for the COUI menu, drawn on a
     *  24-unit grid (QQ menu look). Plain Canvas, no
     *  font glyphs (tofu risk) and no Compose. */
    private static final class MenuIconView extends View {
        private final int type;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(
                        android.graphics.Paint
                                .ANTI_ALIAS_FLAG);
        MenuIconView(Context c, int type, int color) {
            super(c); this.type = type;
            paint.setColor(color);
            paint.setStyle(android.graphics.Paint
                    .Style.STROKE);
            paint.setStrokeCap(android.graphics.Paint
                    .Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint
                    .Join.ROUND);
        }
        private void line(android.graphics.Canvas cv,
                float x1, float y1, float x2, float y2) {
            cv.drawLine(x1, y1, x2, y2, paint);
        }
        private void person(android.graphics.Canvas cv,
                float cx) {
            cv.drawCircle(cx, 8f, 3.4f, paint);
            android.graphics.Path p =
                    new android.graphics.Path();
            p.moveTo(cx - 5.5f, 20f);
            p.cubicTo(cx - 5.5f, 15.5f, cx - 2.5f,
                    13.8f, cx, 13.8f);
            p.cubicTo(cx + 2.5f, 13.8f, cx + 5.5f,
                    15.5f, cx + 5.5f, 20f);
            cv.drawPath(p, paint);
        }
        @Override protected void onDraw(
                android.graphics.Canvas cv) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            cv.save();
            cv.scale(w / 24f, h / 24f);
            paint.setStrokeWidth(1.6f);
            android.graphics.Path p =
                    new android.graphics.Path();
            switch (type) {
            case IC_COPY:
                cv.drawRoundRect(8f, 8f, 19.5f, 19.5f,
                        2f, 2f, paint);
                p.moveTo(16f, 8f); p.lineTo(16f, 6f);
                p.quadTo(16f, 4.5f, 14.5f, 4.5f);
                p.lineTo(6f, 4.5f);
                p.quadTo(4.5f, 4.5f, 4.5f, 6f);
                p.lineTo(4.5f, 14.5f);
                p.quadTo(4.5f, 16f, 6f, 16f);
                p.lineTo(8f, 16f);
                cv.drawPath(p, paint);
                break;
            case IC_RECALL:
                p.moveTo(9.5f, 4.5f);
                p.lineTo(5f, 9f); p.lineTo(9.5f, 13.5f);
                cv.drawPath(p, paint);
                p.reset();
                p.moveTo(5.5f, 9f); p.lineTo(13f, 9f);
                p.cubicTo(17f, 9f, 19.5f, 11.5f,
                        19.5f, 15f);
                p.cubicTo(19.5f, 18.5f, 17f, 20f,
                        13.5f, 20f);
                p.lineTo(9f, 20f);
                cv.drawPath(p, paint);
                break;
            case IC_QUOTE:
                paint.setStyle(android.graphics.Paint
                        .Style.FILL);
                for (int i = 0; i < 2; i++) {
                    float x = i == 0 ? 4.5f : 13.5f;
                    p.reset();
                    p.moveTo(x, 17f);
                    p.cubicTo(x, 12f, x + 1.5f, 8f,
                            x + 6f, 5.5f);
                    p.lineTo(x + 7f, 8f);
                    p.cubicTo(x + 4.5f, 9.5f, x + 3.5f,
                            11f, x + 3.5f, 12.5f);
                    p.lineTo(x + 6.5f, 12.5f);
                    p.lineTo(x + 6.5f, 17f);
                    p.close();
                    cv.drawPath(p, paint);
                }
                break;
            case IC_ADD:
                person(cv, 10f);
                line(cv, 18.5f, 14f, 18.5f, 20f);
                line(cv, 15.5f, 17f, 21.5f, 17f);
                break;
            case IC_REPORT:
                line(cv, 6f, 3.5f, 6f, 20.5f);
                p.moveTo(6f, 5f);
                p.cubicTo(9.5f, 3.5f, 13f, 6.5f,
                        18f, 5f);
                p.cubicTo(13f, 9f, 9.5f, 8f, 6f, 10f);
                cv.drawPath(p, paint);
                break;
            case IC_MUTE:
                p.moveTo(4f, 9.5f); p.lineTo(8f, 9.5f);
                p.lineTo(14f, 5f); p.lineTo(14f, 19f);
                p.lineTo(8f, 14.5f); p.lineTo(4f, 14.5f);
                p.close();
                cv.drawPath(p, paint);
                line(cv, 17f, 9.5f, 21f, 14.5f);
                line(cv, 21f, 9.5f, 17f, 14.5f);
                break;
            case IC_WARN:
                p.moveTo(12f, 4.5f);
                p.lineTo(20.5f, 19f); p.lineTo(3.5f, 19f);
                p.close();
                cv.drawPath(p, paint);
                line(cv, 12f, 10f, 12f, 14.5f);
                paint.setStyle(android.graphics.Paint
                        .Style.FILL);
                cv.drawCircle(12f, 16.8f, 1f, paint);
                break;
            case IC_BAN:
                cv.drawCircle(12f, 12f, 8.5f, paint);
                line(cv, 6f, 6f, 18f, 18f);
                break;
            case IC_TEMP:
            case IC_CLOCK:
                cv.drawCircle(12f, 12f, 8.5f, paint);
                line(cv, 12f, 7.5f, 12f, 12f);
                line(cv, 12f, 12f, 15.5f, 14f);
                break;
            case IC_BLOCK:
                person(cv, 12f);
                line(cv, 5f, 19f, 19f, 5f);
                break;
            case IC_TRASH:
                line(cv, 4.5f, 6.5f, 19.5f, 6.5f);
                p.moveTo(9f, 6.5f); p.lineTo(9.5f, 4f);
                p.lineTo(14.5f, 4f); p.lineTo(15f, 6.5f);
                cv.drawPath(p, paint);
                p.reset();
                p.moveTo(6.5f, 6.5f); p.lineTo(7.5f, 19f);
                p.quadTo(7.6f, 20.5f, 9.2f, 20.5f);
                p.lineTo(14.8f, 20.5f);
                p.quadTo(16.4f, 20.5f, 16.5f, 19f);
                p.lineTo(17.5f, 6.5f);
                cv.drawPath(p, paint);
                line(cv, 10f, 10.5f, 10.4f, 16.5f);
                line(cv, 14f, 10.5f, 13.6f, 16.5f);
                break;
            case IC_PERSON:
                person(cv, 12f);
                break;
            case IC_ID:
                cv.drawRoundRect(3.5f, 5.5f, 20.5f,
                        18.5f, 2f, 2f, paint);
                cv.drawCircle(8.5f, 10.5f, 2f, paint);
                p.moveTo(5.5f, 16.5f);
                p.cubicTo(6f, 14f, 11f, 14f,
                        11.5f, 16.5f);
                cv.drawPath(p, paint);
                line(cv, 14.5f, 10f, 18f, 10f);
                line(cv, 14.5f, 13.5f, 18f, 13.5f);
                break;
            case IC_OK:
                p.moveTo(5f, 12.5f); p.lineTo(10f, 17.5f);
                p.lineTo(19f, 6.5f);
                cv.drawPath(p, paint);
                break;
            case IC_REMOVE:
                person(cv, 10f);
                line(cv, 15.5f, 17f, 21.5f, 17f);
                break;
            default:
                cv.drawCircle(12f, 12f, 8.5f, paint);
                break;
            }
            cv.restore();
        }
    }
    private GridItem gridItem(int icon, String label,
            ee0 action) {
        return new GridItem(icon, label, false, action);
    }
    private GridItem gridItem(int icon, String label,
            boolean selected, ee0 action) {
        return new GridItem(icon, label, selected,
                action);
    }
    private void showCouiMenu(View anchor,
            GridItem[] items) {
        // COUI Menu (coui.md demo, user screenshot
        // 3.0.44): white 24dp rounded card popped at the
        // anchor button's position -- right-aligned
        // under the top-right dots, left-aligned for a
        // left-side anchor, above the anchor when there
        // is no room below. Vertical rows: line icon
        // left, label, check on the selected row, the
        // selected row light-blue (#E3F0FF) with blue
        // text. Same menu for dots / bubble long-press
        // / avatar so every popup is consistent.
        // Native Views only inside the PopupWindow
        // (Compose decor has no ViewTree owners).
        if (items == null || items.length == 0) return;
        if (anchor == null
                || !anchor.isAttachedToWindow())
            anchor = this;
        dismissBubblePopup();
        int n = items.length;
        int screenW = getResources().getDisplayMetrics()
                .widthPixels;
        int screenH = getResources().getDisplayMetrics()
                .heightPixels;
        // Menu width follows the shared responsive
        // layer: 216dp on phones, never wider than
        // the content cap / window on split-screen.
        int popupW = Math.min(dpI(216),
                Math.min(screenW - dpI(16),
                        dpI(klresponsive
                                .expandWidthDp(0.72f))));
        int rowH = dpI(46);
        int pad = dpI(6);
        int cardH = n * rowH + pad * 2
                + (n - 1) * Math.max(1, dpI(1));
        int popupH = Math.min(cardH, screenH - dpI(16));
        int[] loc = new int[2];
        anchor.getLocationInWindow(loc);
        int anchorCx = loc[0] + anchor.getWidth() / 2;
        // Anchor-aligned horizontally (button position),
        // never centred on screen.
        boolean alignRight = anchorCx > screenW / 2;
        int x = alignRight
                ? loc[0] + anchor.getWidth() - popupW
                : loc[0];
        if (x < dpI(8)) x = dpI(8);
        if (x + popupW > screenW - dpI(8))
            x = screenW - dpI(8) - popupW;
        boolean below = loc[1] + anchor.getHeight()
                + dpI(6) + popupH <= screenH - dpI(8);
        int y = below
                ? loc[1] + anchor.getHeight() + dpI(6)
                : loc[1] - popupH - dpI(6);
        if (y < dpI(8)) y = dpI(8);
        if (y + popupH > screenH - dpI(8))
            y = screenH - dpI(8) - popupH;

        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(cardColor(), 24));
        card.setPadding(pad, pad, pad, pad);
        card.setElevation(dpI(10));
        final boolean[] consumed = new boolean[1];
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                View div = new View(getContext());
                div.setBackgroundColor(dark
                        ? Color.argb(40, 255, 255, 255)
                        : Color.argb(24, 0, 0, 0));
                LinearLayout.LayoutParams dlp =
                        new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams
                                .MATCH_PARENT,
                        Math.max(1, dpI(1)));
                dlp.leftMargin = dpI(46);
                dlp.rightMargin = dpI(10);
                card.addView(div, dlp);
            }
            final GridItem item = items[i];
            LinearLayout row = new LinearLayout(
                    getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setClickable(true);
            row.setPadding(dpI(12), 0, dpI(12), 0);
            android.graphics.drawable
                    .StateListDrawable bg =
                    new android.graphics.drawable
                            .StateListDrawable();
            bg.addState(new int[]{android.R.attr
                    .state_pressed},
                    rounded(dark
                            ? Color.rgb(58, 58, 62)
                            : Color.rgb(232, 238, 248),
                            16));
            bg.addState(new int[]{},
                    rounded(item.selected
                            ? (dark ? Color.rgb(30, 50, 80)
                                    : Color.rgb(227, 240,
                                            255))
                            : Color.TRANSPARENT, 16));
            row.setBackground(bg);
            int fg = item.selected
                    ? Color.rgb(10, 132, 255)
                    : titleColor();
            MenuIconView icon = new MenuIconView(
                    getContext(), item.icon, fg);
            row.addView(icon,
                    new LinearLayout.LayoutParams(
                            dpI(20), dpI(20)));
            TextView label = text(item.label, 15, fg,
                    item.selected);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils
                    .TruncateAt.END);
            LinearLayout.LayoutParams llp =
                    new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams
                            .WRAP_CONTENT, 1f);
            llp.leftMargin = dpI(12);
            row.addView(label, llp);
            if (item.selected) {
                TextView check = text("\u2713", 16,
                        Color.rgb(10, 132, 255), true);
                row.addView(check);
            }
            row.setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    if (consumed[0]) return;
                    consumed[0] = true;
                    dismissBubblePopup();
                    hideProfile();
                    if (item.action != null)
                        item.action.invoke();
                }
            });
            klcouimotion.attachPressFeedback(row);
            card.addView(row, new LinearLayout
                    .LayoutParams(popupW - pad * 2,
                            rowH));
        }
        android.widget.ScrollView scroll =
                new android.widget.ScrollView(
                        getContext());
        scroll.setFillViewport(true);
        scroll.addView(card,
                new android.widget.FrameLayout
                        .LayoutParams(popupW, cardH));
        android.widget.FrameLayout box =
                new android.widget.FrameLayout(
                        getContext());
        box.addView(scroll,
                new android.widget.FrameLayout
                        .LayoutParams(popupW, popupH));
        klcouiui.addFeather(box, dark, dp);
        final android.widget.PopupWindow pop =
                new android.widget.PopupWindow(box,
                        popupW, popupH, true);
        pop.setBackgroundDrawable(new android.graphics
                .drawable.ColorDrawable(
                        android.graphics.Color.TRANSPARENT));
        pop.setOutsideTouchable(true);
        pop.setElevation(dpI(10));
        pop.setInputMethodMode(android.widget
                .PopupWindow.INPUT_METHOD_NOT_NEEDED);
        pop.setOnDismissListener(
                new android.widget.PopupWindow
                        .OnDismissListener() {
            public void onDismiss() {
                if (bubblePopup == pop)
                    bubblePopup = null;
            }
        });
        bubblePopup = pop;
        bubblePopupBox = box;
        // Outside tap closes with the same reverse
        // animation instead of the system's instant
        // PopupWindow dismiss.
        pop.setTouchInterceptor(new View
                .OnTouchListener() {
            public boolean onTouch(View v,
                    MotionEvent e) {
                if (e.getActionMasked()
                        == MotionEvent.ACTION_OUTSIDE) {
                    dismissBubblePopup();
                    return true;
                }
                return false;
            }
        });
        // Expand from the anchor corner (button
        // position), COUI Menu style.
        box.setPivotX(alignRight ? popupW - dpI(26)
                : dpI(26));
        box.setPivotY(below ? 0 : popupH);
        box.setAlpha(0f);
        box.setScaleX(0.85f);
        box.setScaleY(0.85f);
        try {
            pop.showAtLocation(anchor,
                    android.view.Gravity.NO_GRAVITY, x, y);
            if (klcouimotion.reducedMotion(
                    getContext())) {
                box.setAlpha(1f);
                box.setScaleX(1f);
                box.setScaleY(1f);
            } else {
                box.animate().alpha(1f).scaleX(1f)
                        .scaleY(1f)
                        .setDuration(
                                klcouimotion.DUR_POP_MS)
                        .setInterpolator(klcouimotion
                                .enterInterpolator())
                        .setUpdateListener(
                            new android.animation
                            .ValueAnimator
                            .AnimatorUpdateListener() {
                            public void onAnimationUpdate(
                                    android.animation
                                    .ValueAnimator a) {
                                klcouimotion.setBlur(box,
                                        12f * (1f - box
                                                .getAlpha()));
                            }
                        })
                        .withEndAction(new Runnable() {
                            public void run() {
                                klcouimotion
                                        .clearBlur(box);
                            }
                        }).start();
            }
        } catch (Throwable t) {
            bubblePopup = null;
            bubblePopupBox = null;
        }
    }
    /** Bubble long-press: COUI expanded menu beside
     *  the bubble -- 复制 / 撤回 / 引用回复. 撤回 only
     *  shows when it can actually run (own message
     *  within 2 minutes, or admin); recall still asks
     *  a second confirmation. */
    private void showBubbleMenu(final String nickname,
            final String body, final boolean mine,
            final Object msgRaw, final long createdMs,
            final TextView bubble, final String msgId) {
        MsgHolder shown = msgHolders.get(msgId);
        if (shown != null && shown.recalled) return;
        bubbleMenuAtMs = System.currentTimeMillis();
        try {
            bubble.performHapticFeedback(
                android.view.HapticFeedbackConstants
                        .LONG_PRESS);
        } catch (Throwable ignored) {}
        java.util.ArrayList<GridItem> items =
                new java.util.ArrayList<GridItem>();
        items.add(gridItem(IC_COPY, "复制", new ee0() {
            public Object invoke() {
                copyText("消息", body);
                return tf2.a;
            }
        }));
        boolean canRecall = klchat.isAdminCached()
                || (mine && (createdMs <= 0
                        || System.currentTimeMillis()
                                - createdMs <= 120000L));
        if (canRecall)
            items.add(gridItem(IC_RECALL, "撤回",
                    new ee0() {
                public Object invoke() {
                    if (mine && !(klchat.isAdminCached()
                            && createdMs > 0
                            && System.currentTimeMillis()
                                    - createdMs
                                    > 120000L))
                        confirmRecall(msgRaw, createdMs,
                                bubble, nickname, msgId);
                    else
                        confirmAdminRecall(nickname,
                                msgRaw);
                    return tf2.a;
                }
            }));
        items.add(gridItem(IC_QUOTE, "引用回复",
                new ee0() {
            public Object invoke() {
                setQuote(nickname, body, msgRaw, msgId);
                return tf2.a;
            }
        }));
        showCouiMenu(bubble, items.toArray(
                new GridItem[items.size()]));
    }
    /** Admin forced recall, always with a second
     *  confirmation (撤回需二次确认). */
    private void confirmAdminRecall(final String nickname,
            final Object messageRaw) {
        showDialog("撤回消息", "撤回「" + nickname
                + "」的这条消息？撤回后显示「该消息已被撤回」。",
            "撤回", new ee0() {
                public Object invoke() {
                    klchat.request("POST",
                        "/api/chat/admin/message/recall",
                        klchat.body("messageId",
                                messageRaw),
                        simpleCb("已撤回"));
                    return tf2.a;
                }
            },
            "取消", null, null, null);
    }
    /** Tap a bubble's quote line: scroll to the
     *  original message in the loaded list and flash
     *  its bubble briefly. Not loaded (older than the
     *  fetched window / another view) = prompt only. */
    private void jumpToQuote(String quoteId) {
        final MsgHolder h = msgHolders.get(quoteId);
        if (h == null || h.row == null || msgScroll == null) {
            toast("原消息不在已加载列表中");
            return;
        }
        msgScroll.post(new Runnable() {
            public void run() {
                if (destroyed || msgScroll == null
                        || h.row == null) return;
                int y = h.row.getTop() - dpI(60);
                msgScroll.smoothScrollTo(0, y > 0 ? y : 0);
                final int token = ++h.highlightToken;
                final int base = h.bubbleColor;
                h.bubble.setBackground(rounded(dark
                        ? Color.rgb(92, 76, 32)
                        : Color.rgb(255, 236, 170), 16));
                if (handler != null)
                    handler.postDelayed(new Runnable() {
                        public void run() {
                            // Restore unless a newer jump
                            // or a recall took over.
                            if (h.highlightToken == token
                                    && !h.recalled)
                                h.bubble.setBackground(
                                        rounded(base, 16));
                        }
                    }, 1100L);
            }
        });
    }
    /** One-line summary: whitespace collapsed, capped
     *  by code points with an ellipsis. */
    private String quoteSummary(String s, int maxCp) {
        if (s == null) return "";
        String flat = s.replaceAll("\\s+", " ").trim();
        if (flat.codePointCount(0, flat.length()) <= maxCp)
            return flat;
        return flat.substring(0,
                flat.offsetByCodePoints(0, maxCp)) + "…";
    }
    private String truncateCp(String s, int maxCp) {
        if (s == null) return "";
        String t = s.trim();
        if (t.codePointCount(0, t.length()) <= maxCp)
            return t;
        return t.substring(0,
                t.offsetByCodePoints(0, maxCp));
    }
    /** Pick a quote: bar above the input shows nickname
     *  + summary with a cancel ✕; the next send carries
     *  quoteText/quoteNickname/quoteMessageId. */
    private void setQuote(String nickname, String body,
            Object msgRaw, String msgId) {
        quoteNickname = truncateCp(nickname, 64);
        quoteText = truncateCp(body, 100);
        quoteMsgRaw = msgRaw == null ? "" : msgRaw;
        quoteMsgId = msgId == null ? "" : msgId;
        if (quoteBar != null && quoteBarText != null) {
            quoteBarText.setText("引用 "
                    + (quoteNickname.length() > 0
                            ? quoteNickname : "用户")
                    + "：" + quoteSummary(quoteText, 16));
            barToggle(quoteBar, true);
        }
    }
    private void clearQuote() {
        quoteNickname = "";
        quoteText = "";
        quoteMsgRaw = "";
        quoteMsgId = "";
        if (quoteBar != null)
            barToggle(quoteBar, false);
    }
    /** Recall own message within 2 minutes. */
    private void confirmRecall(final Object messageRaw,
            long createdMs, final TextView bubble,
            final String nickname, final String msgId) {
        MsgHolder shown = msgHolders.get(msgId);
        if (shown != null && shown.recalled) return;
        if (createdMs > 0 && System.currentTimeMillis()
                - createdMs > 120000L) {
            toast("超过2分钟，不能撤回了");
            return;
        }
        showDialog("撤回消息", "撤回这条消息？撤回后显示「"
                + recallPlaceholder(nickname) + "」。",
            "撤回", new ee0() {
                public Object invoke() {
                    klchat.request("POST", "/api/chat/recall",
                        klchat.body("messageId", messageRaw),
                        new klchat.Cb() {
                        public void onOk(JSONObject r) {
                            applyRecalled(bubble, nickname);
                            MsgHolder h = msgHolders.get(msgId);
                            if (h != null) h.recalled = true;
                            toast("已撤回");
                        }
                        public void onErr(String msg) {
                            toast("撤回失败：" + msg);
                        }
                    });
                    return tf2.a;
                }
            },
            "取消", null, null, null);
    }
    private void copyText(String label, String value) {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager)
                    getContext().getSystemService(
                            Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData
                    .newPlainText(label, value));
            toast("已复制" + label);
        } catch (Throwable t) {
            toast("复制失败");
        }
    }
    /** Local fallback wordlist (zh/en/ja/ko profanity +
     *  spam bait), used only when /api/chat/check is
     *  unreachable. Server check is authoritative. */
    private static final String[] LOCAL_BANNED = {
        "傻逼", "煞笔", "操你", "操你妈", "草泥马", "妈的",
        "他妈的", "尼玛", "卧槽", "我操", "装逼", "牛逼",
        "废物", "滚蛋", "王八蛋", "脑残", "智障", "畜生",
        "混蛋", "人渣", "贱人", "婊子", "去死", "死全家",
        "fuck", "fucking", "shit", "bullshit", "bitch",
        "asshole", "bastard", "motherfucker", "cunt",
        "whore", "slut", "nigger", "nigga", "faggot",
        "くそ", "クソ", "バカ", "ばか", "あほ", "死ね",
        "씨발", "시발", "개새끼", "병신", "존나",
        "блядь", "хуй", "пизда", "mierda", "puta",
        "merde", "putain", "scheisse", "arschloch",
        "加微信", "刷单", "博彩", "网赌", "赌场",
        "兼职赚钱", "日赚", "月入过万", "贷款秒批",
        "办证", "代开发票", "出售账号", "卖号",
        "约炮", "裸聊", "成人视频", "扫码领取",
        "代理加盟", "关注公众号", "私聊我领取"};
    /** Realtime banned-word warning on the send ball:
     *  input hits the local list -> red gradient
     *  overlay slow-pulses with smooth (sine)
     *  brightness, ~1.8s per breath, alpha 0.45..0.95;
     *  text clean again -> stops and hides at once.
     *  Server-only words still confirm at send time. */
    /** Realtime banned-word highlight INSIDE the input:
     *  the banned words themselves breathe light-red ->
     *  paler-red (sine, ~1.6s, smooth); the send button
     *  never changes colour. Clean text clears spans. */
    private void applyBannedSpans(int color) {
        if (inputEdit == null) return;
        android.text.Spannable e = inputEdit.getText();
        if (e == null) return;
        for (android.text.style.ForegroundColorSpan s :
                e.getSpans(0, e.length(),
                    android.text.style.ForegroundColorSpan.class))
            e.removeSpan(s);
        String body = e.toString();
        String low = body.toLowerCase(java.util.Locale.ROOT);
        for (String w : LOCAL_BANNED) {
            String lw = w.toLowerCase(java.util.Locale.ROOT);
            int i = 0;
            while ((i = low.indexOf(lw, i)) >= 0) {
                e.setSpan(new android.text.style
                        .ForegroundColorSpan(color),
                        i, i + lw.length(),
                        android.text.Spannable
                            .SPAN_EXCLUSIVE_EXCLUSIVE);
                i += lw.length();
            }
        }
    }
    private void updateSendWarn() {
        if (inputState == null) return;
        if (sendWarnOverlay != null) {
            sendWarnOverlay.setAlpha(0.0f);
            sendWarnOverlay.setVisibility(View.GONE);
        }
        boolean hit = localBannedHit(
                klchat.stateText(inputState));
        if (!hit) {
            if (sendWarnOn) {
                sendWarnOn = false;
                if (handler != null && sendWarnTick != null)
                    handler.removeCallbacks(sendWarnTick);
                sendWarnTick = null;
                applyBannedSpans(0);
            }
            return;
        }
        if (sendWarnOn) { applyBannedSpans(
                Color.rgb(255, 120, 120)); return; }
        sendWarnOn = true;
        sendWarnStartMs = System.currentTimeMillis();
        if (sendWarnTick == null) {
            sendWarnTick = new Runnable() {
                public void run() {
                    if (destroyed || !sendWarnOn) return;
                    double phase = ((System
                            .currentTimeMillis()
                            - sendWarnStartMs) % 1600L)
                            / 1600.0;
                    double wave = 0.5 - 0.5 * Math.cos(
                            phase * 2.0 * Math.PI);
                    int r = 255;
                    int g = (int) (90 + 90 * wave);
                    int b = (int) (90 + 90 * wave);
                    applyBannedSpans(Color.rgb(r, g, b));
                    if (handler != null)
                        handler.postDelayed(this, 50L);
                }
            };
        }
        if (handler != null) {
            handler.removeCallbacks(sendWarnTick);
            handler.post(sendWarnTick);
        }
    }
    private boolean localBannedHit(String body) {
        return shareBannedHit(body);
    }
    /** 3.0.63: same local banned-word list for the
     *  share-to-chat gate in klshare (no second copy
     *  of the list to drift). */
    public static boolean shareBannedHit(String body) {
        if (body == null) return false;
        String norm = body.toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", "");
        for (String w : LOCAL_BANNED)
            if (norm.contains(w)) return true;
        return false;
    }
    private boolean checkHit(JSONObject root) {
        if (root.optBoolean("hit", false)
                || root.optBoolean("flagged", false)
                || root.optBoolean("blocked", false)
                || root.optBoolean("matched", false)
                || root.optBoolean("banned", false))
            return true;
        JSONArray words = root.optJSONArray("words");
        if (words == null) words = root.optJSONArray("matches");
        return words != null && words.length() > 0;
    }
    /** Admin warning receiver: the top drop-down
     *  banner (light red / dark red) is fired globally
     *  by klchat.noteWarning on any response, in or out
     *  of the chat page; here we only keep the red bar
     *  above the input + disabled input with the live
     *  server countdown. */
    private void checkWarning() {
        applyCooldownUi();
    }
    /** Full pinned notice (the bar itself is one
     *  ellipsized line). Plain text only, C版 dialog. */
    private void showPinnedDialog() {
        String pin = pinnedFullText;
        if (pin == null || pin.length() == 0)
            pin = klchat.pinnedText;
        if (pin == null || pin.length() == 0) return;
        showDialog("通知", pin, "知道了", null,
                null, null, null, null);
    }
    private void setInputEnabled(boolean enabled) {
        if (inputEnabledState != null
                && !Boolean.valueOf(enabled).equals(
                        inputEnabledState.getValue()))
            inputEnabledState.setValue(
                    Boolean.valueOf(enabled));
        if (inputEdit != null
                && inputEdit.isEnabled() != enabled)
            inputEdit.setEnabled(enabled);
    }
    /** Push state text into the capsule editor without
     *  re-firing the watcher (clear / truncation /
     *  send-success paths). */
    private void syncInputEdit(String t) {
        updateSendWarn();
        if (inputEdit == null) return;
        String cur = inputEdit.getText() == null ? ""
                : inputEdit.getText().toString();
        if (cur.equals(t == null ? "" : t)) return;
        inputSyncing = true;
        try {
            inputEdit.setText(t == null ? "" : t);
            inputEdit.setSelection(
                    t == null ? 0 : t.length());
        } finally {
            inputSyncing = false;
        }
    }
    private void updateInputClear() {
        if (inputClear == null) return;
        boolean has = inputEdit != null
                && inputEdit.getText() != null
                && inputEdit.getText().toString().length() > 0;
        fadeToggle(inputClear, has);
    }
    private void applyCooldownUi() {
        if (pinnedBar != null) {
            String pin = klchat.pinnedText;
            if (pin != null && pin.length() > 0
                    && chatKind == null) {
                pinnedFullText = pin;
                pinnedBar.setText("通知：" + pin);
                barToggle(pinnedBar, true);
                // No bringToFront(): in a LinearLayout it
                // reorders the child to the end, which
                // moved the notice below the input
                // (3.0.49 bug). Elevation/translationZ
                // already keep it on the top layer while
                // it stays fixed above the message list.
            } else {
                pinnedFullText = "";
                barToggle(pinnedBar, false);
            }
        }
        if (warnBar == null) return;
        // Timed room closure wins over personal cooldown:
        // red strip above the input, input disabled.
        if (chatKind == null && klchat.roomDisabledNow()) {
            long rem = klchat.roomDisabledRemainingMs();
            barToggle(warnBar, true);
            warnBar.setText("聊天页暂时被禁用"
                    + (rem > 0 ? "（剩余 "
                            + klchat.formatRemaining(rem)
                            + "）" : ""));
            setInputEnabled(false);
            scheduleCooldownTick();
            return;
        }
        long rem = klchat.cooldownRemainingMs();
        if (rem <= 0) {
            long slow = klchat.slowRemainingMs();
            if (slow > 0 && chatKind == null) {
                barToggle(warnBar, true);
                warnBar.setText("慢速模式：还需等待 "
                        + klchat.formatRemaining(slow));
                setInputEnabled(false);
                scheduleCooldownTick();
                return;
            }
            barToggle(warnBar, false);
            setInputEnabled(true);
            return;
        }
        barToggle(warnBar, true);
        String level = klchat.cooldownLevelText();
        warnBar.setText("系统提示：" + klchat.cooldownLabel()
                + (level.length() > 0
                        ? "（" + level + "）" : "")
                + "（剩余 " + klchat.formatRemaining(rem)
                + "）");
        setInputEnabled(false);
        scheduleCooldownTick();
    }
    private void scheduleCooldownTick() {
        if (cooldownTick != null || handler == null) return;
        cooldownTick = new Runnable() {
            public void run() {
                if (destroyed) return;
                if (klchat.cooldownRemainingMs() > 0
                        || klchat.roomDisabledNow()
                        || klchat.slowRemainingMs() > 0) {
                    applyCooldownUi();
                    handler.postDelayed(this, 250L);
                } else {
                    cooldownTick = null;
                    applyCooldownUi();
                }
            }
        };
        handler.postDelayed(cooldownTick, 250L);
    }
    /** Sending flag + send-ball spinner, always
     *  together: spinner visible while a send (incl.
     *  the banned-word check / confirm) is in flight,
     *  arrow back afterwards. */
    private void setSending(boolean v) {
        sending = v;
        if (sendSpinner != null)
            fadeToggle(sendSpinner, v);
    }
    /** Hard cap 256 code points while typing/pasting,
     *  with a realtime counter + reminder at the cap
     *  (not only when send is tapped). */
    private void enforceInputLimit() {
        if (inputState == null) return;
        String t = klchat.stateText(inputState);
        int count = t.codePointCount(0, t.length());
        boolean over = count > 256;
        if (over) {
            String cut = t.substring(0,
                    t.offsetByCodePoints(0, 256));
            klchat.setStateText(inputState, cut);
            count = 256;
            long now = System.currentTimeMillis();
            if (now - inputLimitToastAtMs >= 1000L) {
                inputLimitToastAtMs = now;
                toast("最多输入256字，已达上限");
            }
        }
        updateInputCount(count, over);
    }
    private void updateInputCount(int count,
            boolean over) {
        if (inputCountBar == null) return;
        if (count < 200 && !over) {
            barToggle(inputCountBar, false);
            return;
        }
        barToggle(inputCountBar, true);
        if (count >= 256) {
            inputCountBar.setText(
                    "已达上限 " + count + "/256");
            inputCountBar.setTextColor(dark
                    ? Color.rgb(255, 107, 107)
                    : Color.rgb(200, 30, 30));
        } else {
            inputCountBar.setText(count + "/256");
            inputCountBar.setTextColor(subColor());
        }
    }

    private boolean isBotTarget(String body) {
        if (chatKind != null) return "900000001".equals(chatWith);
        if (body == null) return false;
        String b = body.trim();
        return b.contains("@莉莉丝") || b.contains("@莉莉")
            || b.toLowerCase().contains("@muse")
            || b.toLowerCase().contains("@gemini")
            || b.contains("@谷歌") || b.startsWith("嘿谷歌")
            || "莉莉丝".equals(quoteNickname);
    }
    private void showBotTyping() {
        if (msgBox == null || destroyed) return;
        hideBotTyping();
        botTypingSinceMs = System.currentTimeMillis();
        botTypingDots = 0;
        botTypingView = text("莉莉丝正在思考…", 14.0f, subColor(), false);
        botTypingView.setPadding(dpI(14.0f), dpI(10.0f), dpI(14.0f), dpI(10.0f));
        android.graphics.drawable.GradientDrawable bg =
            new android.graphics.drawable.GradientDrawable();
        bg.setColor(cardColor());
        bg.setCornerRadius(dpI(16.0f));
        botTypingView.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.bottomMargin = dpI(12.0f);
        lp.gravity = android.view.Gravity.START;
        msgBox.addView(botTypingView, lp);
        // Thinking bubble expands in (height morph);
        // hideBotTyping collapses it back out.
        botTypingView.setVisibility(View.GONE);
        klcouimotion.expand(botTypingView);
        scrollToBottom();
        botTypingTick = new Runnable() {
            public void run() {
                if (destroyed || botTypingView == null) return;
                long elapsed = System.currentTimeMillis() - botTypingSinceMs;
                if (elapsed > 90000L) {
                    botTypingView.setText("莉莉丝还在想…好像卡住了，再发一次试试");
                    return;
                }
                botTypingDots = (botTypingDots + 1) % 4;
                StringBuilder sb = new StringBuilder("莉莉丝正在思考");
                for (int i = 0; i < botTypingDots; i++) sb.append("·");
                if (botTypingDots == 0) sb.append("…");
                botTypingView.setText(sb.toString());
                if (handler != null) handler.postDelayed(this, 500L);
            }
        };
        if (handler != null) handler.postDelayed(botTypingTick, 500L);
    }
    private void hideBotTyping() {
        if (handler != null && botTypingTick != null)
            handler.removeCallbacks(botTypingTick);
        botTypingTick = null;
        final TextView gone = botTypingView;
        botTypingView = null;
        if (gone != null && gone.getParent()
                instanceof android.view.ViewGroup) {
            // Collapse out on the shared layer, then
            // detach; a fresh thinking bubble can
            // expand below it meanwhile.
            klcouimotion.collapse(gone, new Runnable() {
                public void run() {
                    if (gone.getParent() instanceof
                            android.view.ViewGroup)
                        ((android.view.ViewGroup)
                                gone.getParent())
                                .removeView(gone);
                }
            });
        }
    }
    private void sendMessage() {
        if (sending || inputState == null) return;
        if (chatKind == null && klchat.roomDisabledNow()) {
            applyCooldownUi();
            toast("聊天页暂时被禁用");
            return;
        }
        long slow = klchat.slowRemainingMs();
        if (chatKind == null && slow > 0) {
            applyCooldownUi();
            toast("慢速模式：还需等待 "
                    + klchat.formatRemaining(slow));
            return;
        }
        long rem = klchat.cooldownRemainingMs();
        if (rem > 0) {
            checkWarning();
            toast(klchat.cooldownLabel() + "，剩余 "
                    + klchat.formatRemaining(rem));
            return;
        }
        final String body = klchat.stateText(inputState).trim();
        if (body.length() == 0) { toast("先输入内容"); return; }
        int charCount = body.codePointCount(0, body.length());
        if (charCount > 256) {
            toast("消息最多256字，当前" + charCount + "字");
            return;
        }
        setSending(true);
        // Capture the target now: confirming later (or a
        // slow check) must not send into a conversation
        // the user switched to meanwhile.
        pendingKind = chatKind;
        pendingWithRaw = chatWithRaw;
        // 3.0.40: local pre-check FIRST, synchronously,
        // so the confirm dialog always appears before
        // anything is sent (user: no notification was
        // shown and the message went straight through).
        // Server check below stays authoritative for
        // words the local list does not know.
        if (localBannedHit(body)) {
            confirmBannedSend(body);
            return;
        }
        // Banned-word check (all languages, server
        // side); hit = warn only, user may still send.
        klchat.request("POST", "/api/chat/check",
                klchat.body("text", body), new klchat.Cb() {
            public void onOk(JSONObject root) {
                if (destroyed) { setSending(false); return; }
                if (checkHit(root)) confirmBannedSend(body);
                else doSend(body);
            }
            public void onErr(String msg) {
                if (destroyed) { setSending(false); return; }
                // Check endpoint unreachable: local fallback.
                if (localBannedHit(body))
                    confirmBannedSend(body);
                else doSend(body);
            }
        });
    }
    private String bannedConfirmBody = null;
    private void confirmBannedSend(final String body) {
        // Only once per pending send: a duplicate check
        // callback must not stack a second confirm.
        if (body.equals(bannedConfirmBody)) return;
        bannedConfirmBody = body;
        showDialogD("提醒",
            "可能含有违禁词，发送可能导致封号，仍要发送吗？",
            "仍要发送", new ee0() {
                public Object invoke() {
                    bannedConfirmBody = null;
                    doSend(body);
                    return tf2.a;
                }
            },
            "取消", new ee0() {
                public Object invoke() {
                    bannedConfirmBody = null;
                    setSending(false);
                    return tf2.a;
                }
            }, null, null, new ee0() {
                public Object invoke() {
                    bannedConfirmBody = null;
                    setSending(false);
                    return tf2.a;
                }
            });
    }
    private boolean sendInFlight = false;
    private String pendingKind = null;
    private Object pendingWithRaw = null;
    private void doSend(final String body) {
        // Hard anti-duplicate: one in-flight send max,
        // however the confirm dialog was tapped.
        if (sendInFlight) return;
        sendInFlight = true;
        if (isBotTarget(body)) showBotTyping();
        String path;
        JSONObject payload;
        if (pendingKind == null) {
            path = "/api/chat/public";
            payload = klchat.body("text", body);
        } else {
            path = "/api/chat/" + pendingKind;
            payload = klchat.body("with", pendingWithRaw,
                    "text", body);
        }
        // Pending quote rides along (Bot stores/delivers
        // quoteText/quoteNickname; quoteMessageId lets it
        // re-derive both from the original message).
        final String sentQuoteText = quoteText;
        final String sentQuoteId = quoteMsgId;
        if (sentQuoteText.length() > 0) {
            try {
                payload.put("quoteText", sentQuoteText);
                payload.put("quoteNickname", quoteNickname);
                if (quoteMsgRaw != null
                        && String.valueOf(quoteMsgRaw)
                                .length() > 0)
                    payload.put("quoteId", quoteMsgRaw);
                    payload.put("quoteMessageId",
                            quoteMsgRaw);
            } catch (Throwable ignored) {}
        }
        klchat.request("POST", path, payload, new klchat.Cb() {
            public void onOk(JSONObject root) {
                sendInFlight = false;
                setSending(false);
                if (destroyed) return;
                checkWarning();
                if (body.equals(klchat.stateText(
                        inputState).trim())) {
                    klchat.setStateText(inputState, "");
                    syncInputEdit("");
                    updateInputClear();
                }
                updateInputCount(0, false);
                // Quote consumed only on success, and only
                // if it is still the pending one.
                if (sentQuoteText.length() > 0
                        && sentQuoteText.equals(quoteText)
                        && sentQuoteId.equals(quoteMsgId))
                    clearQuote();
                JSONObject m = root.optJSONObject("message");
                if (m != null && msgBox != null
                        && appendMessage(m))
                    scrollToBottom();
                else fetchMessages(false);
                if (isBotTarget(body)) showBotTyping();
            }
            public void onErr(String msg) {
                sendInFlight = false;
                setSending(false);
                if (destroyed) return;
                if (klchat.cooldownRemainingMs() > 0)
                    checkWarning();
                else { hideBotTyping(); toast("发送失败：" + msg); }
            }
        });
    }
    private void markRead() {
        if (chatKind == null) return;
        klchat.request("POST", "/api/chat/read",
                klchat.body("with", chatWithRaw,
                        "kind", chatKind), null);
    }

    // ---------- conversations (friends / temp lists) ----------
    private void refreshConversations(final boolean initial) {
        if (destroyed || chatKind != null) return;
        if (initial) {
            JSONObject cache = klchat.cachedConversations();
            if (cache != null) {
                if (tab == 1) buildFriendsView(cache);
                else if (tab == 2) buildTempView(cache);
            } else {
                showState("加载中…", null);
            }
        }
        final int tabAtStart = tab;
        klchat.request("GET", "/api/chat/conversations", null,
                new klchat.Cb() {
            public void onOk(JSONObject root) {
                if (destroyed || chatKind != null
                        || tab != tabAtStart) return;
                klchat.setUnread(root.optInt("unreadTotal", 0));
                checkWarning();
                Object me = root.opt("me");
                if (me instanceof JSONObject)
                    meId = klchat.idString(
                            (JSONObject) me, "userId");
                else if (me != null && meId.length() == 0)
                    meId = String.valueOf(me);
                if (tab == 1) buildFriendsView(root);
                else if (tab == 2) buildTempView(root);
            }
            public void onErr(String msg) {
                // Late error must not clobber an opened
                // conversation (e.g. private chat with the
                // bot): its retry would hit the chatKind
                // guard in refreshConversations and do
                // nothing, looking dead to the user.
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
    /** Friends/temp list: scrolling list on top, segment
     *  row pinned to the page bottom (same position as
     *  below the public room's input bar), outside the
     *  ScrollView so it never scrolls away. Returns the
     *  list column callers add rows to. */
    private LinearLayout listScroll() {
        messageViewActive = false;
        bottomBlur = null;
        content.removeAllViews();
        LinearLayout outer = new LinearLayout(getContext());
        outer.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(getContext());
        LinearLayout col = new LinearLayout(getContext());
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col);
        if (topBlur != null) topBlur.setSource(scroll);
        // Bottom feather over the list (job54 task135):
        // the top edge already has the topBlur bar
        // strip; the bottom edge gets the shared
        // klfeather band, transparent at the very
        // bottom, above the list and below the resident
        // segment row (which sits outside this wrap).
        FrameLayout scrollWrap = new FrameLayout(getContext());
        scrollWrap.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        klcouiui.addFeather(scrollWrap, dark, dp,
                klcouiui.EDGE_BOTTOM);
        outer.addView(scrollWrap, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        attachSegment(outer);
        refreshSegment();
        content.addView(outer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        scroll.setOnScrollChangeListener(
                new View.OnScrollChangeListener() {
            public void onScrollChange(View v, int x,
                    int y, int ox, int oy) {
                invalidateBlurs();
            }
        });
        syncBarInsets();
        return col;
    }
    private TextView sectionTitle(String s) {
        return klcouiui.section(getContext(), s, dark, dp);
    }
    private LinearLayout personRow(JSONObject p,
            boolean showUnread) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(klcouiui.rounded(cardColor(), 20, dp));
        int p12 = dpI(12);
        row.setPadding(p12, p12, p12, p12);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dpI(10);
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
        LinearLayout nameRow = new LinearLayout(getContext());
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView nameView = text(
                p.optString("nickname", "用户"),
                16, titleColor(), true);
        nameView.setSingleLine(true);
        nameView.setEllipsize(
                android.text.TextUtils.TruncateAt.END);
        nameRow.addView(nameView);
        TextView pb = tagBadge(p.optString("tag", ""));
        if (pb != null) nameRow.addView(pb);
        col.addView(nameRow);
        String last = p.optString("lastText", "");
        if (p.optBoolean("lastRecalled", false))
            last = "该消息已被撤回";
        // Friend/temp rows always carry the 最近消息
        // line (placeholder when never chatted); friend
        // request rows (showUnread=false) have none.
        if (last.length() == 0 && showUnread)
            last = "暂无消息";
        if (last.length() > 0) {
            TextView lv = text(last, 13, subColor(), false);
            lv.setMaxLines(1);
            lv.setEllipsize(android.text.TextUtils
                    .TruncateAt.END);
            lv.setPadding(0, dpI(3), 0, 0);
            col.addView(lv);
        }
        row.addView(col);
        // Right column, QQ-style: 最近消息时间 on top
        // (server conversations lastAt, epoch seconds;
        // 0/absent = never chatted, no time), unread
        // badge below it -- stacked, never overlapping.
        int unread = showUnread ? p.optInt("unread", 0) : 0;
        String lastTime = showUnread ? convTimeText(p) : "";
        if (lastTime.length() > 0 || unread > 0) {
            LinearLayout rightCol =
                    new LinearLayout(getContext());
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.setGravity(Gravity.END);
            if (lastTime.length() > 0) {
                TextView tv = text(lastTime, 12,
                        subColor(), false);
                tv.setSingleLine(true);
                tv.setGravity(Gravity.END);
                rightCol.addView(tv);
            }
            if (unread > 0) {
                TextView badge = text(
                        String.valueOf(unread), 12,
                        Color.WHITE, true);
                badge.setGravity(Gravity.CENTER);
                badge.setBackground(rounded(
                        Color.rgb(255, 59, 48), 10));
                badge.setPadding(dpI(7), dpI(2),
                        dpI(7), dpI(2));
                LinearLayout.LayoutParams blp =
                        new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                blp.gravity = Gravity.END;
                if (lastTime.length() > 0)
                    blp.topMargin = dpI(6);
                rightCol.addView(badge, blp);
            }
            LinearLayout.LayoutParams rlp =
                    new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.leftMargin = dpI(10);
            rlp.gravity = Gravity.TOP;
            row.addView(rightCol, rlp);
        }
        klcouimotion.attachPressFeedback(row);
        return row;
    }
    /** Conversations lastAt -> QQ-style list time:
     *  today HH:mm, yesterday 昨天, same year M月d日,
     *  earlier yyyy年M月d日. Server field is lastAt
     *  (epoch seconds, main + backup both); lastTime /
     *  updatedAt tolerated, ms values tolerated.
     *  0/absent/unparseable = "" (no time shown). */
    private String convTimeText(JSONObject p) {
        Object v = p.opt("lastAt");
        if (v == null || v == JSONObject.NULL)
            v = p.opt("lastTime");
        if (v == null || v == JSONObject.NULL)
            v = p.opt("updatedAt");
        long t = 0L;
        if (v instanceof Number)
            t = ((Number) v).longValue();
        else if (v != null) {
            try {
                t = Long.parseLong(
                        String.valueOf(v).trim());
            } catch (Throwable ignored) { return ""; }
        }
        if (t <= 0L) return "";
        if (t < 100000000000L) t *= 1000L; // seconds
        java.util.Calendar c = java.util.Calendar
                .getInstance(Locale.CHINA);
        c.setTimeInMillis(t);
        java.util.Calendar now = java.util.Calendar
                .getInstance(Locale.CHINA);
        if (c.get(java.util.Calendar.YEAR)
                == now.get(java.util.Calendar.YEAR)
                && c.get(java.util.Calendar.DAY_OF_YEAR)
                        == now.get(
                            java.util.Calendar.DAY_OF_YEAR))
            return new SimpleDateFormat("HH:mm",
                    Locale.CHINA).format(new Date(t));
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (c.get(java.util.Calendar.YEAR)
                == now.get(java.util.Calendar.YEAR)
                && c.get(java.util.Calendar.DAY_OF_YEAR)
                        == now.get(
                            java.util.Calendar.DAY_OF_YEAR))
            return "昨天";
        if (c.get(java.util.Calendar.YEAR)
                == java.util.Calendar.getInstance(Locale.CHINA)
                        .get(java.util.Calendar.YEAR))
            return new SimpleDateFormat("M月d日",
                    Locale.CHINA).format(new Date(t));
        return new SimpleDateFormat("yyyy年M月d日",
                Locale.CHINA).format(new Date(t));
    }
    private void buildFriendsView(JSONObject root) {
        LinearLayout col = listScroll();
        JSONArray requests = root.optJSONArray("requests");
        if (requests != null && requests.length() > 0) {
            col.addView(sectionTitle("好友申请"));
            for (int i = 0; i < requests.length(); i++) {
                final JSONObject r = requests.optJSONObject(i);
                if (r == null) continue;
                LinearLayout row = personRow(r, false);
                LinearLayout.LayoutParams agreeLp =
                        new LinearLayout.LayoutParams(dpI(72),
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                row.addView(rowButton("同意", true, new ee0() {
                    public Object invoke() {
                        respondRequest(r, true);
                        return tf2.a;
                    }
                }), agreeLp);
                LinearLayout.LayoutParams rejectLp =
                        new LinearLayout.LayoutParams(dpI(72),
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                rejectLp.leftMargin = dpI(8);
                row.addView(rowButton("拒绝", false, new ee0() {
                    public Object invoke() {
                        respondRequest(r, false);
                        return tf2.a;
                    }
                }), rejectLp);
                col.addView(row);
            }
        }
        col.addView(sectionTitle("好友"));
        JSONArray friends = root.optJSONArray("friends");
        if (friends == null || friends.length() == 0) {
            col.addView(text("还没有好友。在公开聊天室点对方"
                    + "头像，就可以加好友或临时聊天。",
                    14, subColor(), false));
            return;
        }
        for (int i = 0; i < friends.length(); i++) {
            final JSONObject f = friends.optJSONObject(i);
            if (f == null) continue;
            LinearLayout row = personRow(f, true);
            LinearLayout.LayoutParams chatLp =
                    new LinearLayout.LayoutParams(dpI(72),
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            chatLp.leftMargin = dpI(10);
            row.addView(rowButton("私聊", true, new ee0() {
                public Object invoke() {
                    openChat("private", f);
                    return tf2.a;
                }
            }), chatLp);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    openChat("private", f);
                }
            });
            col.addView(row);
        }
    }
    private void buildTempView(JSONObject root) {
        LinearLayout col = listScroll();
        LinearLayout.LayoutParams nlp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.bottomMargin = dpI(12);
        col.addView(tempNotice(), nlp);
        JSONArray temp = root.optJSONArray("temp");
        if (temp == null || temp.length() == 0) {
            col.addView(text("还没有临时聊天。在公开聊天室点"
                    + "对方头像，选择「临时聊天」即可开始，"
                    + "不用先加好友。", 14, subColor(), false));
            return;
        }
        for (int i = 0; i < temp.length(); i++) {
            final JSONObject t = temp.optJSONObject(i);
            if (t == null) continue;
            LinearLayout row = personRow(t, true);
            LinearLayout.LayoutParams chatLp =
                    new LinearLayout.LayoutParams(dpI(72),
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            chatLp.leftMargin = dpI(10);
            row.addView(rowButton("聊天", true, new ee0() {
                public Object invoke() {
                    openChat("temp", t);
                    return tf2.a;
                }
            }), chatLp);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    openChat("temp", t);
                }
            });
            col.addView(row);
        }
    }
    private void openChat(String kind, JSONObject person) {
        dismissBubblePopup();
        chatKind = kind;
        chatWith = klchat.idString(person, "userId");
        chatWithRaw = klchat.idValue(person, "userId");
        chatNick = person.optString("nickname", "用户");
        klchat.setOpenChat(kind, chatWith);
        titleView.setText(chatNick
                + ("temp".equals(kind) ? "（临时聊天）" : ""));
        refreshSegment();
        updateTopBalls();
        buildMessageView(true);
        animateContentIn(1);
    }

    /** Notification / top-banner tap: jump straight to
     *  the matching conversation (public room, private
     *  or temp with that peer). */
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
                person.put("userId",
                        Long.parseLong(peer));
            } catch (Throwable t) {
                person.put("userId", peer);
            }
            person.put("nickname",
                    nick == null || nick.length() == 0
                            ? "用户" : nick);
            openChat(kind, person);
        } catch (Throwable ignored) {}
    }

    // ---------- user actions (C版 dialogs) ----------
    /** Profile card (own avatar tap; also reusable for
     *  others): avatar, nickname, tag, ID with copy.
     *  Never shows email. A版 buttons, dark/light aware. */

    // ---- Hyperlinks (3.0.46): web links in bubbles are
    // tappable; trusted hosts open directly (3.0.62,
    // isTrustedLink), all others never do. Tap -> full-page
    // unknown-webpage warning showing the complete link;
    // only the red confirm button at the bottom hands the
    // URL to the system browser. Only http/https (www.
    // upgraded to https); every other scheme stays plain
    // text, so javascript:/file:/intent: can never fire.
    private static final java.util.regex.Pattern LINK_RE =
        java.util.regex.Pattern.compile(
            "(?i)(https?://|www\\.)[^\\s<>]+");


    /** 3.0.61 link boundary: the host must end in an
     *  English TLD (.io/.com/...); a Chinese label with
     *  an English TLD is a site, a Chinese TLD is not
     *  recognised. Chinese sentence text glued after
     *  the TLD (full-width punctuation or bare) is cut
     *  off; a path/query keeps its Chinese (encoded
     *  later) until whitespace or full-width punct.
     *  Returns the consumed length, or -1 for no link. */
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
    /** IDN-encode a Chinese host label and percent-
     *  encode non-ASCII path/query so the browser gets
     *  a valid URL instead of a punycode-mangled one. */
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
            // 3.0.63: own /share song links render as
            // 🎵 title - artist and tap-to-play in app;
            // every other link keeps 网页链接 + warning.
            final String[] share = klshare.parseShare(url);
            String seg = msg.substring(pos, m.start());
            if (share != null) {
                // Drop the duplicated "🎵 title - artist"
                // prefix klshare puts before the link (old
                // versions without this rendering still
                // show it as plain text).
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
            final int linkColor = flagged ? (dark ? Color.rgb(255, 107, 107) : Color.rgb(200, 30, 30))
                : mine ? Color.rgb(255, 214, 64)
                : Color.rgb(10, 132, 255);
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
                        klshare.playShare(url);
                    }
                    @Override public void updateDrawState(
                            TextPaint tp) {
                        tp.setColor(linkColor);
                        tp.setUnderlineText(false);
                        tp.setFakeBoldText(true);
                    }
                }, ls, sb.length(), 33);
            } else {
                sb.append("\u7f51\u9875\u94fe\u63a5");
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
            tv.setMovementMethod(LinkMovementMethod.getInstance());
            tv.setHighlightColor(0);
        }
    }

    private void hideLinkWarning() {
        final FrameLayout ov = linkOverlay;
        if (ov == null) return;
        linkOverlay = null;
        // Reverse of the entry slide/fade/blur.
        couiOverlayOut(ov, new Runnable() {
            public void run() { root.removeView(ov); }
        });
    }

    /** 3.0.62 trusted destinations open directly, no
     *  unknown-webpage warning: the official site hosts
     *  (exact host only) and github.com/ChinaKL (account
     *  path, case-insensitive). Parsed as a real URI --
     *  never substring matching -- so lookalikes such as
     *  github.com.evil.com, chinakl.qzz.io.evil.com and
     *  userinfo tricks (chinakl.qzz.io@evil.com) fail:
     *  the host must match exactly, userinfo is refused,
     *  and only the scheme's default port is trusted.
     *  Anything unparseable stays untrusted. */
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
                String p = path.toLowerCase(java.util.Locale.ROOT);
                return p.equals("/chinakl")
                        || p.startsWith("/chinakl/");
            }
            return false;
        } catch (Throwable t) { return false; }
    }

    private void openLink(String url) {
        try {
            android.content.Intent i = new android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(url));
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
        } catch (Throwable t) {
            toast("\u6253\u4e0d\u5f00\u8fd9\u4e2a\u94fe\u63a5");
        }
    }

    /** Full-page unknown-webpage warning: consequences +
     *  complete link, red confirm at the bottom.
     *  Trusted links (isTrustedLink) skip it entirely. */
    private void showLinkWarning(final String url) {
        hideLinkWarning();
        if (isTrustedLink(url)) { openLink(url); return; }
        linkOverlay = new FrameLayout(getContext());
        linkOverlay.setBackgroundColor(bgColor());
        LinearLayout page = new LinearLayout(getContext());
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = dpI(20);
        page.setPadding(pad, dpI(16), pad, dpI(20));
        // Top bar: close X + title
        LinearLayout top = new LinearLayout(getContext());
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView close = text("\u2715", 20, titleColor(), false);
        close.setPadding(dpI(4), dpI(4), dpI(16), dpI(4));
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { hideLinkWarning(); }
        });
        top.addView(close);
        top.addView(text("\u672a\u77e5\u7f51\u9875", 19, titleColor(), true));
        page.addView(top);
        TextView warn = text("\u26a0\ufe0f \u5373\u5c06\u79bb\u5f00 KL\u97f3\u4e50\uff0c\u524d\u5f80\u672a\u77e5\u7f51\u9875",
                18, dark ? Color.rgb(255, 107, 107) : Color.rgb(200, 30, 30), true);
        warn.setPadding(0, dpI(28), 0, 0);
        page.addView(warn);
        TextView body = text(
            "\u8fd9\u4e2a\u94fe\u63a5\u6765\u81ea\u804a\u5929\u6d88\u606f\uff0cKL\u97f3\u4e50\u65e0\u6cd5\u9a8c\u8bc1\u5b83\u7684\u5b89\u5168\u6027\u3002\u524d\u5f80\u540e\u53ef\u80fd\u9047\u5230\uff1a\n"
            + "\u00b7 \u9493\u9c7c\u7f51\u7ad9\uff1a\u5047\u5192\u5b98\u65b9\u9a97\u53d6\u8d26\u53f7\u3001\u5bc6\u7801\u6216\u9a8c\u8bc1\u7801\n"
            + "\u00b7 \u8d22\u4ea7\u635f\u5931\uff1a\u8bf1\u5bfc\u5145\u503c\u3001\u8f6c\u8d26\u6216\u626b\u7801\u652f\u4ed8\n"
            + "\u00b7 \u6076\u610f\u8f6f\u4ef6\uff1a\u8bf1\u5bfc\u4e0b\u8f7d\u5b89\u88c5\u4e0d\u660e\u5e94\u7528\n"
            + "\u00b7 \u9690\u79c1\u6cc4\u9732\uff1a\u7f51\u7ad9\u53ef\u80fd\u6536\u96c6\u4f60\u7684 IP\u3001\u8bbe\u5907\u4fe1\u606f\n\n"
            + "\u8bf7\u4ed4\u7ec6\u6838\u5bf9\u4e0b\u9762\u7684\u5b8c\u6574\u94fe\u63a5\uff0c\u786e\u8ba4\u65e0\u8bef\u540e\u518d\u524d\u5f80\u3002\u4e0d\u8981\u5728\u8be5\u9875\u9762\u8f93\u5165\u8d26\u53f7\u5bc6\u7801\u6216\u9a8c\u8bc1\u7801\u3002",
            15, titleColor(), false);
        body.setLineSpacing(0, 1.35f);
        body.setPadding(0, dpI(16), 0, 0);
        page.addView(body);
        // Complete link card (selectable, copyable)
        TextView link = text(url, 14, Color.rgb(10, 132, 255), false);
        link.setTextIsSelectable(true);
        link.setBackground(rounded(cardColor(), 14));
        link.setPadding(dpI(14), dpI(12), dpI(14), dpI(12));
        LinearLayout.LayoutParams linkLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        linkLp.topMargin = dpI(18);
        page.addView(link, linkLp);
        klcouimotion.attachPressFeedback(close);
        TextView copy = text("\u590d\u5236\u94fe\u63a5", 14, subColor(), false);
        copy.setGravity(Gravity.CENTER);
        copy.setPadding(0, dpI(12), 0, dpI(4));
        copy.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { copyText("\u94fe\u63a5", url); }
        });
        page.addView(copy);
        page.addView(new View(getContext()),
            new LinearLayout.LayoutParams(1, 0, 1f));
        // Bottom: red confirm + back
        TextView go = text("\u786e\u8ba4\u524d\u5f80", 17, -1, true);
        go.setGravity(Gravity.CENTER);
        go.setBackground(rounded(Color.rgb(220, 38, 38), 26));
        go.setPadding(0, dpI(15), 0, dpI(15));
        go.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                hideLinkWarning();
                openLink(url);
            }
        });
        page.addView(go, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView back = text("\u8fd4\u56de", 16, titleColor(), false);
        back.setGravity(Gravity.CENTER);
        back.setPadding(0, dpI(16), 0, dpI(4));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { hideLinkWarning(); }
        });
        page.addView(back);
        linkOverlay.addView(page, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        linkOverlay.setClickable(true);
        root.addView(linkOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        couiOverlayIn(linkOverlay);
    }

    private void showProfile(final String nickname,
            String avatar, String tag, final String userId,
            boolean mine) {
        showProfile(nickname, avatar, tag, userId, mine,
                null, null, mine);
    }
    /** Profile intro popup for own AND others' avatars.
     *  Others additionally get 加好友 / 举报 (and admin
     *  更多操作) under the intro card. */
    private void showProfile(final String nickname,
            String avatar, String tag, final String userId,
            final boolean mine, final Object userRaw,
            final Object messageRaw,
            final boolean targetAdmin) {
        if (profileOverlay != null)
            root.removeView(profileOverlay);
        profileOverlay = new FrameLayout(getContext());
        profileOverlay.setBackgroundColor(dark
                ? Color.argb(160, 0, 0, 0)
                : Color.argb(120, 0, 0, 0));
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(klcouiui.rounded(cardColor(), 24, dp));
        int p = dpI(20);
        card.setPadding(p, p, p, p);
        card.addView(avatarView(nickname, avatar, 72),
                new LinearLayout.LayoutParams(dpI(72),
                        dpI(72)));
        TextView name = text(nickname, 19, titleColor(),
                true);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dpI(12), 0, 0);
        card.addView(name);
        TextView badge = tagBadge(tag);
        if (badge != null) {
            LinearLayout.LayoutParams blp =
                    new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.topMargin = dpI(6);
            card.addView(badge, blp);
        }
        TextView id = text("ID：" + userId, 13, subColor(),
                false);
        id.setGravity(Gravity.CENTER);
        id.setPadding(0, dpI(8), 0, 0);
        card.addView(id);
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dpI(16);
        klcompose copyName = new klcompose(getContext());
        copyName.setParentCompositionContext(null);
        copyName.setContent(new klchatbtn("复制昵称", false,
                dark, true, 44, new ee0() {
            public Object invoke() {
                copyText("昵称", nickname);
                return tf2.a;
            }
        }));
        row.addView(copyName, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT,
                1f));
        klcompose copyId = new klcompose(getContext());
        copyId.setParentCompositionContext(null);
        copyId.setContent(new klchatbtn("复制ID", false,
                dark, true, 44, new ee0() {
            public Object invoke() {
                copyText("ID", userId);
                return tf2.a;
            }
        }));
        LinearLayout.LayoutParams cidLp =
                new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cidLp.leftMargin = dpI(8);
        row.addView(copyId, cidLp);
        klcompose close = new klcompose(getContext());
        close.setParentCompositionContext(null);
        close.setContent(new klchatbtn("关闭", true, dark,
                true, 44, new ee0() {
            public Object invoke() {
                hideProfile();
                return tf2.a;
            }
        }));
        LinearLayout.LayoutParams closeLp =
                new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        closeLp.leftMargin = dpI(8);
        row.addView(close, closeLp);
        card.addView(row, rowLp);
        card.addView(klcouiui.divider(getContext(), dark, dp));
        if (!mine && userRaw != null) {
            LinearLayout actRow = new LinearLayout(
                    getContext());
            actRow.setOrientation(
                    LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams actLp =
                    new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams
                            .MATCH_PARENT,
                    LinearLayout.LayoutParams
                            .WRAP_CONTENT);
            actLp.topMargin = dpI(8);
            boolean first = true;
            if (!"private".equals(chatKind)) {
                klcompose add = new klcompose(
                        getContext());
                add.setParentCompositionContext(null);
                add.setContent(new klchatbtn("加好友",
                        true, dark, true, 44,
                        new ee0() {
                    public Object invoke() {
                        hideProfile();
                        confirmAddFriend(nickname,
                                userRaw);
                        return tf2.a;
                    }
                }));
                actRow.addView(add,
                        new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams
                                .WRAP_CONTENT, 1f));
                first = false;
            }
            klcompose report = new klcompose(
                    getContext());
            report.setParentCompositionContext(null);
            report.setContent(new klchatbtn("举报",
                    false, dark, true, 44, new ee0() {
                public Object invoke() {
                    hideProfile();
                    confirmReport(messageRaw);
                    return tf2.a;
                }
            }));
            LinearLayout.LayoutParams repLp =
                    new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams
                            .WRAP_CONTENT, 1f);
            if (!first) repLp.leftMargin = dpI(8);
            actRow.addView(report, repLp);
            if (klchat.isAdminCached()) {
                final klcompose more = new klcompose(
                        getContext());
                more.setParentCompositionContext(null);
                more.setContent(new klchatbtn("更多操作",
                        false, dark, true, 44,
                        new ee0() {
                    public Object invoke() {
                        // COUI Menu anchored at the
                        // 更多操作 button itself (not the
                        // top dots); profile card stays
                        // under the menu until a row is
                        // picked.
                        showUserMenu(nickname, userId,
                                userRaw, messageRaw,
                                targetAdmin, more);
                        return tf2.a;
                    }
                }));
                LinearLayout.LayoutParams moreLp =
                        new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams
                                .WRAP_CONTENT, 1f);
                moreLp.leftMargin = dpI(8);
                actRow.addView(more, moreLp);
            }
            card.addView(actRow, actLp);
        }
        FrameLayout.LayoutParams cardLp =
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        // Card width from the shared responsive layer
        // (86% of window, capped on tablet/foldable,
        // floored on narrow split-screen) instead of
        // fixed 28dp margins at every ratio.
        int cardMargin = Math.max(dpI(16),
                (int) ((klresponsive.windowW()
                        - klresponsive
                                .expandWidthDp(0.86f))
                        * dp / 2f));
        cardLp.leftMargin = cardMargin;
        cardLp.rightMargin = cardMargin;
        profileOverlay.addView(card, cardLp);
        profileOverlay.setOnClickListener(
                new View.OnClickListener() {
            public void onClick(View v) { hideProfile(); }
        });
        card.setOnClickListener(
                new View.OnClickListener() {
            public void onClick(View v) {}
        });
        root.addView(profileOverlay,
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // A版凝光入场：底部上弹 + 模糊由深到浅 + 渐显
        card.setAlpha(0f);
        card.setTranslationY(dpI(120));
        final android.animation.ValueAnimator anim =
                android.animation.ValueAnimator
                        .ofFloat(0f, 1f);
        anim.setDuration(klcouimotion.DUR_PAGE_MS);
        anim.setInterpolator(
                klcouimotion.enterInterpolator());
        anim.addUpdateListener(new android.animation
                .ValueAnimator.AnimatorUpdateListener() {
            public void onAnimationUpdate(
                    android.animation.ValueAnimator a) {
                float f = ((Float) a.getAnimatedValue())
                        .floatValue();
                card.setAlpha(f);
                card.setTranslationY(dpI(120) * (1f - f));
                klcouimotion.setBlur(card,
                        24f * (1f - f));
            }
        });
        anim.start();
    }
    private void hideProfile() {
        if (profileOverlay == null) return;
        // Reverse of the entry one-shot: card sinks,
        // fades and blurs shallow->deep, then removes.
        // A second tap during exit is a no-op because
        // profileOverlay is cleared up front.
        final FrameLayout ov = profileOverlay;
        profileOverlay = null;
        final View card = ov.getChildCount() > 0
                ? ov.getChildAt(0) : ov;
        card.animate().cancel();
        if (klcouimotion.reducedMotion(getContext())) {
            root.removeView(ov);
            return;
        }
        card.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f)
                .translationY(dpI(80))
                .setDuration(klcouimotion.DUR_POP_MS)
                .setInterpolator(
                        klcouimotion.exitInterpolator())
                .setUpdateListener(new android.animation
                        .ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        klcouimotion.setBlur(card,
                                20f * (1f - card.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        klcouimotion.clearBlur(card);
                        root.removeView(ov);
                    }
                }).start();
        ov.animate().alpha(0f)
                .setDuration(klcouimotion.DUR_POP_MS)
                .setInterpolator(
                        klcouimotion.exitInterpolator())
                .start();
    }

    // ---------- account rename prompt ----------
    /** Account-name rule check on every chat-page open.
     *  Only an explicit needsUsernameChange +
     *  canChangeUsername from the server prompts; a
     *  compliant account (or a failed check) never
     *  sees it. No local "don't show again" state: an
     *  unrenamed account is prompted on each open. */
    private void checkUsernameChange() {
        if (destroyed || !klchat.loggedIn()) return;
        klchat.request("GET", "/api/me", null,
                new klchat.Cb() {
            public void onOk(JSONObject root) {
                if (destroyed) return;
                JSONObject user =
                        root.optJSONObject("user");
                if (user == null)
                    user = root.optJSONObject("me");
                if (user == null) user = root;
                if (user.optBoolean(
                            "needsUsernameChange", false)
                        && user.optBoolean(
                            "canChangeUsername", false))
                    showRenameDialog(
                            user.optString("username", ""));
            }
            public void onErr(String msg) {
                // Silent: chat stays usable and the next
                // open re-checks.
            }
        });
    }
    /** Rename prompt, profile-overlay card style with a
     *  real COUI DialogInput (klchatinput) and A版
     *  material buttons. Dismissing is only "稍后再说":
     *  the next chat-page open prompts again. */
    private void showRenameDialog(String currentUsername) {
        if (renameOverlay != null || destroyed) return;
        renameOverlay = new FrameLayout(getContext());
        renameOverlay.setBackgroundColor(dark
                ? Color.argb(160, 0, 0, 0)
                : Color.argb(120, 0, 0, 0));
        // Lift the centered card above the keyboard:
        // the page IME insets only pad the main column,
        // this overlay owns its own bottom inset.
        renameOverlay.setOnApplyWindowInsetsListener(
                new View.OnApplyWindowInsetsListener() {
            public android.view.WindowInsets
                    onApplyWindowInsets(View v,
                            android.view.WindowInsets insets) {
                int ime = insets.getInsets(android.view
                        .WindowInsets.Type.ime()).bottom;
                v.setPadding(0, 0, 0, imeOverlap(v, ime));
                return insets;
            }
        });
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(klcouiui.rounded(cardColor(), 24, dp));
        int p = dpI(20);
        card.setPadding(p, p, p, p);
        card.addView(text("请修改账号", 19, titleColor(),
                true));
        TextView body = text("账号规则已更新，你现在的账号"
                + "不符合新规则，需要修改后继续使用。\n\n"
                + "新账号只能使用英文和数字，长度3到12位，"
                + "不能和别人重名。\n"
                + "账号只能修改一次，请慎重填写，"
                + "确认无误后再提交。",
                14, bodyColor(), false);
        body.setPadding(0, dpI(10), 0, 0);
        body.setLineSpacing(0f, 1.25f);
        card.addView(body);
        if (currentUsername != null
                && currentUsername.trim().length() > 0) {
            TextView cur = text("当前账号："
                    + currentUsername.trim(),
                    13, subColor(), false);
            cur.setPadding(0, dpI(10), 0, 0);
            card.addView(cur);
        }
        renameState = klchat.newTextState("");
        renameEnabledState = cw.V(Boolean.TRUE);
        klcompose inputBox = new klcompose(getContext());
        inputBox.setParentCompositionContext(null);
        inputBox.setContent(new klchatinput(dark,
                "输入新账号（英文和数字）",
                renameState, renameEnabledState,
                new pe0() {
                    public Object invoke(Object o) {
                        if (renameState != null)
                            renameState.setValue(o);
                        return tf2.a;
                    }
                },
                new ee0() {
                    public Object invoke() {
                        klchat.setStateText(renameState, "");
                        return tf2.a;
                    }
                },
                new pe0() {
                    public Object invoke(Object o) {
                        submitRename();
                        return tf2.a;
                    }
                }));
        LinearLayout.LayoutParams inputLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = dpI(14);
        card.addView(inputBox, inputLp);
        renameErr = text("", 13,
                Color.rgb(255, 59, 48), false);
        renameErr.setPadding(0, dpI(8), 0, 0);
        renameErr.setVisibility(View.GONE);
        card.addView(renameErr);
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dpI(16);
        renameLater = new klcompose(getContext());
        renameLater.setParentCompositionContext(null);
        renameLater.setContent(new klchatbtn("稍后再说",
                false, dark, true, 44, new ee0() {
            public Object invoke() {
                // Inert while submitting: closing here
                // would swallow the server result/error.
                if (!renameSubmitting) hideRename();
                return tf2.a;
            }
        }));
        row.addView(renameLater,
                new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT,
                1f));
        renameConfirm = new klcompose(getContext());
        renameConfirm.setParentCompositionContext(null);
        renameConfirm.setContent(new klchatbtn("确认修改",
                true,
                dark, true, 44, new ee0() {
            public Object invoke() {
                submitRename();
                return tf2.a;
            }
        }));
        LinearLayout.LayoutParams confirmLp =
                new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        confirmLp.leftMargin = dpI(8);
        row.addView(renameConfirm, confirmLp);
        card.addView(row, rowLp);
        card.setOnClickListener(
                new View.OnClickListener() {
            public void onClick(View v) {}
        });
        FrameLayout.LayoutParams cardLp =
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        // Card width from the shared responsive layer
        // (86% of window, capped on tablet/foldable,
        // floored on narrow split-screen) instead of
        // fixed 28dp margins at every ratio.
        int cardMargin = Math.max(dpI(16),
                (int) ((klresponsive.windowW()
                        - klresponsive
                                .expandWidthDp(0.86f))
                        * dp / 2f));
        cardLp.leftMargin = cardMargin;
        cardLp.rightMargin = cardMargin;
        renameOverlay.addView(card, cardLp);
        root.addView(renameOverlay,
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        renameOverlay.requestApplyInsets();
        couiOverlayIn(renameOverlay);
    }
    private void showRenameErr(String msg) {
        if (renameErr == null) return;
        renameErr.setText(msg == null || msg.length() == 0
                ? "修改失败，请稍后重试" : msg);
        barToggle(renameErr, true);
    }
    private void hideRename() {
        // Never close mid-submit (稍后再说 / back): the
        // pending result or server error must land in
        // this dialog, not be swallowed.
        if (renameSubmitting) return;
        renameLater = null;
        renameConfirm = null;
        final FrameLayout ov = renameOverlay;
        renameOverlay = null;
        if (ov != null) {
            // Reverse of the entry one-shot.
            couiOverlayOut(ov, new Runnable() {
                public void run() {
                    root.removeView(ov);
                }
            });
        }
        renameState = null;
        renameEnabledState = null;
        renameErr = null;
    }
    private void submitRename() {
        if (renameSubmitting || renameState == null)
            return;
        final String name =
                klchat.stateText(renameState).trim();
        // Local pre-check mirrors the server rule; an
        // invalid name never leaves the device. (This
        // is the account name only -- nicknames have
        // no such limit.)
        if (!name.matches("^[A-Za-z0-9]{3,12}$")) {
            showRenameErr("账号只能是3到12位英文和数字，"
                    + "请重新填写");
            return;
        }
        renameSubmitting = true;
        if (renameEnabledState != null)
            renameEnabledState.setValue(Boolean.FALSE);
        if (renameLater != null)
            renameLater.setAlpha(0.5f);
        if (renameConfirm != null)
            renameConfirm.setAlpha(0.5f);
        if (renameErr != null)
            barToggle(renameErr, false);
        klchat.request("POST", "/api/account/username",
                klchat.body("username", name),
                new klchat.Cb() {
            public void onOk(JSONObject root) {
                renameSubmitting = false;
                // Rename takes effect immediately and the
                // existing login token stays valid: no
                // re-login. Land the result even if the
                // embedded page is currently detached
                // (tab switched away mid-submit).
                hideRename();
                toast("账号修改成功");
            }
            public void onErr(String msg) {
                renameSubmitting = false;
                if (renameOverlay == null) return;
                if (renameEnabledState != null)
                    renameEnabledState.setValue(
                            Boolean.TRUE);
                if (renameLater != null)
                    renameLater.setAlpha(1f);
                if (renameConfirm != null)
                    renameConfirm.setAlpha(1f);
                // Server error (e.g. name taken): show
                // it in place, keep the dialog open.
                showRenameErr(msg);
            }
        });
    }

    /** Top-right manage ball inside a private/temp
     *  chat: COUI Menu anchored under the ⋯ ball.
     *  Private: 拉黑 / 删除好友. Temp: 加好友 / 拉黑.
     *  Confirm dialogs reused; success returns to the
     *  list and refreshes it. */
    private void showChatManageMenu() {
        if (chatKind == null) return;
        final String nickname = chatNick;
        final Object userRaw = chatWithRaw;
        if ("private".equals(chatKind)) {
            showCouiMenu(manageBall, new GridItem[]{
                gridItem(IC_BLOCK, "拉黑", new ee0() {
                    public Object invoke() {
                        confirmBlock(nickname, userRaw);
                        return tf2.a;
                    }
                }),
                gridItem(IC_REMOVE, "删除好友", new ee0() {
                    public Object invoke() {
                        confirmRemoveFriend(nickname,
                                userRaw);
                        return tf2.a;
                    }
                })});
        } else {
            showCouiMenu(manageBall, new GridItem[]{
                gridItem(IC_ADD, "加好友", new ee0() {
                    public Object invoke() {
                        confirmAddFriend(nickname, userRaw);
                        return tf2.a;
                    }
                }),
                gridItem(IC_BLOCK, "拉黑", new ee0() {
                    public Object invoke() {
                        confirmBlock(nickname, userRaw);
                        return tf2.a;
                    }
                })});
        }
    }
    /** User actions menu (更多操作 / admin): COUI
     *  Menu anchored at the invoking button. Default:
     *  only 加好友 + 举报 (private chat is already a
     *  friend: 举报 only). Admin gets every action in
     *  one menu -- 禁言 / 警告 / 撤回 / 封禁 / 临时聊天 /
     *  拉黑 / 复制昵称 / 复制ID. */
    private void showUserMenu(final String nickname,
            final String userId, final Object userRaw,
            final Object messageRaw,
            final boolean targetAdmin, final View anchor) {
        final boolean admin = klchat.isAdminCached();
        final boolean isPrivate =
                "private".equals(chatKind);
        java.util.ArrayList<GridItem> items =
                new java.util.ArrayList<GridItem>();
        if (!isPrivate)
            items.add(gridItem(IC_ADD, "加好友",
                    new ee0() {
                public Object invoke() {
                    confirmAddFriend(nickname, userRaw);
                    return tf2.a;
                }
            }));
        items.add(gridItem(IC_REPORT, "举报", new ee0() {
            public Object invoke() {
                confirmReport(messageRaw);
                return tf2.a;
            }
        }));
        if (admin) {
            // 不能禁言管理员：目标是管理员或自己时不给禁言
            // 入口（后端同样拦截，见 applySanction）。
            boolean selfTarget = meId != null
                    && meId.length() > 0
                    && meId.equals(userId);
            if (!targetAdmin && !selfTarget)
            items.add(gridItem(IC_MUTE, "禁言",
                    new ee0() {
                public Object invoke() {
                    showSanctionMenu(nickname, userRaw,
                            "mute", anchor);
                    return tf2.a;
                }
            }));
            items.add(gridItem(IC_WARN, "警告",
                    new ee0() {
                public Object invoke() {
                    klchat.request("POST",
                        "/api/chat/admin/warn",
                        klchat.body("userId", userRaw,
                                "messageId", messageRaw),
                        simpleCb("已警告"));
                    return tf2.a;
                }
            }));
            items.add(gridItem(IC_RECALL, "撤回",
                    new ee0() {
                public Object invoke() {
                    confirmAdminRecall(nickname,
                            messageRaw);
                    return tf2.a;
                }
            }));
            items.add(gridItem(IC_BAN, "封禁",
                    new ee0() {
                public Object invoke() {
                    showSanctionMenu(nickname, userRaw,
                            "ban", anchor);
                    return tf2.a;
                }
            }));
            items.add(gridItem(IC_TEMP, "临时聊天",
                    new ee0() {
                public Object invoke() {
                    JSONObject p = klchat.body(
                            "userId", userRaw,
                            "nickname", nickname);
                    openChat("temp", p);
                    return tf2.a;
                }
            }));
            items.add(gridItem(IC_BLOCK, "拉黑",
                    new ee0() {
                public Object invoke() {
                    confirmBlock(nickname, userRaw);
                    return tf2.a;
                }
            }));
            items.add(gridItem(IC_PERSON, "复制昵称",
                    new ee0() {
                public Object invoke() {
                    copyText("昵称", nickname);
                    return tf2.a;
                }
            }));
            items.add(gridItem(IC_ID, "复制ID",
                    new ee0() {
                public Object invoke() {
                    copyText("ID", userId);
                    return tf2.a;
                }
            }));
        }
        showCouiMenu(anchor, items.toArray(
                new GridItem[items.size()]));
    }
    /** Mute/ban duration picker (admin menu):
     *  same COUI Menu at the same anchor. Presets match
     *  the server sanction parser. */
    private void showSanctionMenu(final String nickname,
            final Object userRaw, final String kind,
            final View anchor) {
        final String verb = "mute".equals(kind)
                ? "禁言" : "封禁";
        showCouiMenu(anchor, new GridItem[]{
            gridItem(IC_CLOCK, "10秒", sanctionEe0(
                    nickname, userRaw, kind, "10s",
                    "10秒")),
            gridItem(IC_CLOCK, "1分钟", sanctionEe0(
                    nickname, userRaw, kind, "1m",
                    "1分钟")),
            gridItem(IC_CLOCK, "10分钟", sanctionEe0(
                    nickname, userRaw, kind, "10m",
                    "10分钟")),
            gridItem(IC_CLOCK, "1小时", sanctionEe0(
                    nickname, userRaw, kind, "1h",
                    "1小时")),
            gridItem(IC_CLOCK, "次日零点", sanctionEe0(
                    nickname, userRaw, kind,
                    "next_midnight", "次日0:00")),
            gridItem(IC_BAN, "永久", sanctionEe0(
                    nickname, userRaw, kind,
                    "permanent", "永久")),
            gridItem(IC_OK, "解除" + verb, sanctionEe0(
                    nickname, userRaw, kind, "cancel",
                    "解除"))});
    }
    private ee0 sanctionEe0(final String nickname,
            final Object userRaw, final String kind,
            final String preset, final String label) {
        return new ee0() {
            public Object invoke() {
                final String verb = "mute".equals(kind)
                        ? "禁言" : "封禁";
                final String path = "mute".equals(kind)
                        ? "/api/chat/admin/mute"
                        : "/api/chat/admin/ban";
                final boolean heavy = "permanent".equals(
                        preset) || "ban".equals(kind);
                ee0 go = new ee0() {
                    public Object invoke() {
                        klchat.request("POST", path,
                            klchat.body("userId", userRaw,
                                    "preset", preset),
                            simpleCb("cancel".equals(preset)
                                    ? "已解除" + verb
                                    : "已" + verb + "（"
                                            + label + "）"));
                        return tf2.a;
                    }
                };
                if (heavy && !"cancel".equals(preset)) {
                    showDialog(verb + "确认",
                        "确定" + verb + "「" + nickname
                                + "」（" + label + "）？",
                        "确定" + verb, go,
                        "取消", null, null, null);
                } else {
                    go.invoke();
                }
                return tf2.a;
            }
        };
    }
    private void confirmAddFriend(final String nickname,
            final Object userRaw) {
        showDialog("加好友", "向「" + nickname
                + "」发送好友申请？对方同意后才能私聊。",
            "发送申请", new ee0() {
                public Object invoke() {
                    klchat.request("POST",
                        "/api/chat/friend/request",
                        klchat.body("userId", userRaw),
                        simpleCb("好友申请已发送"));
                    return tf2.a;
                }
            },
            "取消", null, null, null);
    }
    private void confirmRemoveFriend(final String nickname,
            final Object userRaw) {
        showDialog("删除好友", "删除好友「" + nickname
                + "」？删除后不能再私聊，可重新加好友。",
            "删除", new ee0() {
                public Object invoke() {
                    final String kindAtStart = chatKind;
                    final String withAtStart = chatWith;
                    klchat.request("POST",
                        "/api/chat/friend/remove",
                        klchat.body("userId", userRaw),
                        new klchat.Cb() {
                        public void onOk(JSONObject r) {
                            toast("已删除好友");
                            // Still in that private chat:
                            // back to the friends list
                            // (showTab refreshes it). If
                            // the user already left while
                            // the request was in flight,
                            // only refresh a visible list,
                            // never yank them elsewhere.
                            if (kindAtStart != null
                                    && kindAtStart.equals(
                                            chatKind)
                                    && withAtStart.equals(
                                            chatWith))
                                backToList();
                            else if (chatKind == null
                                    && tab == 1)
                                refreshConversations(false);
                        }
                        public void onErr(String m) {
                            toast("删除失败：" + m);
                        }
                    });
                    return tf2.a;
                }
            },
            "取消", null, null, null);
    }
    private void confirmBlock(final String nickname,
            final Object userRaw) {
        showDialog("拉黑", "拉黑「" + nickname
                + "」？拉黑后将不再收到 TA 的消息。",
            "拉黑", new ee0() {
                public Object invoke() {
                    final String kindAtStart = chatKind;
                    final String withAtStart = chatWith;
                    klchat.request("POST", "/api/chat/block",
                        klchat.body("userId", userRaw),
                        new klchat.Cb() {
                        public void onOk(JSONObject r) {
                            toast("已拉黑");
                            // Blocked from inside the
                            // private/temp chat: back to
                            // its list, refreshed. From
                            // the public room: stay put.
                            if (kindAtStart != null
                                    && kindAtStart.equals(
                                            chatKind)
                                    && withAtStart.equals(
                                            chatWith))
                                backToList();
                            else if (chatKind == null
                                    && (tab == 1 || tab == 2))
                                refreshConversations(false);
                        }
                        public void onErr(String m) {
                            toast("失败：" + m);
                        }
                    });
                    return tf2.a;
                }
            },
            "取消", null, null, null);
    }
    private void confirmReport(final Object messageRaw) {
        showDialog("举报", "举报这条消息？我们会核查处理。",
            "举报", new ee0() {
                public Object invoke() {
                    klchat.request("POST", "/api/chat/report",
                        klchat.body("messageId", messageRaw,
                                "reason", "用户举报"),
                        simpleCb("举报已提交"));
                    return tf2.a;
                }
            },
            "取消", null, null, null);
    }
    private klchat.Cb simpleCb(final String okText) {
        return new klchat.Cb() {
            public void onOk(JSONObject r) {
                if (!destroyed) toast(okText);
            }
            public void onErr(String m) {
                if (!destroyed) toast("失败：" + m);
            }
        };
    }
    private void respondRequest(JSONObject r,
            final boolean accept) {
        klchat.request("POST", "/api/chat/friend/respond",
                klchat.body("requestId",
                        klchat.idValue(r, "requestId"),
                        "accept", Boolean.valueOf(accept)),
                new klchat.Cb() {
            public void onOk(JSONObject root) {
                toast(accept ? "已同意好友申请"
                        : "已拒绝好友申请");
                refreshConversations(false);
            }
            public void onErr(String m) {
                toast("操作失败：" + m);
            }
        });
    }

    /** Back handling for the host activity. Returns
     *  true when consumed (overlay dismissed, private/
     *  temp chat back to its list, host closed). In
     *  embedded mode the tab lists return false: the
     *  bottom nav is the way out there. */
    public boolean handleBack() {
        if (bubblePopup != null
                && bubblePopup.isShowing()) {
            dismissBubblePopup();
            return true;
        }
        if (renameOverlay != null) {
            hideRename();
            return true;
        }
        if (profileOverlay != null) {
            hideProfile();
            return true;
        }
        if (dialogOverlay.getVisibility() == View.VISIBLE) {
            hideDialog();
            if (bannedConfirmBody != null) {
                bannedConfirmBody = null;
                setSending(false);
            }
            return true;
        }
        if (chatKind != null) { backToList(); return true; }
        if (!embedded && onClose != null) {
            onClose.run();
            return true;
        }
        return false;
    }
}
