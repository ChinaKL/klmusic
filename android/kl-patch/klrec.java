import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;

/** Recommend-playlist entry + page (exclusive to the
 *  playlist trio). COUI overhaul:
 *  - Chip: COUI blue pill, press-spring scale
 *    (motion/CouiPressMotion feel), 48dp touch target.
 *  - Page: one-shot container transform from the chip
 *    rect to a responsive settled card (klplaylistanim),
 *    progressive blur decay + caustic sweep + top/bottom
 *    feather, staggered row entrance, reverse morph on
 *    close/back, interruptible mid-flight, repeat-tap
 *    safe, rotation keeps progress and re-targets.
 *  - COUI demo details补齐: grouped white/dark cards
 *    20dp radius on #F2F3F5 page, grey section labels,
 *    round close button, source tag chips, retry on
 *    failure, content descriptions.
 *  - 2026-12-23 job21 slice: colours/feather/sheen/
 *    press/stagger from shared klcouiui+klcouimotion
 *    (used, not redefined); playlist rows expand AND
 *    collapse in place (klcouimotion toggle, chevron
 *    rotates, no duplicate append, no Toast); close is
 *    the exact reverse morph, reduced-motion snaps.
 *  Data sources/logic unchanged from the previous klrec
 *  (Kuwo/Netease/Kugou/Qishui public list endpoints,
 *  play via klshare). No privileged interface touched.
 *  COUI prototype: com.itos.coui (ItosEO/COUI-Kit,
 *  MPL-2.0), demo com.itos.coui.demo; see klplaylistanim
 *  header for which prototype each effect follows. */
public class klrec {
    static Activity act;
    static boolean added;
    static int pageNo;
    static boolean loading;
    static java.util.Set<String> seen = new java.util.HashSet<String>();
    static TextView chipView;
    static FrameLayout overlay;
    static FrameLayout card;
    static View scrim;
    static SweepView sweep;
    static float[] srcRectPx;
    static boolean pageOpen;
    static TextView statusView;
    static ScrollView pageSv;

    public static void init(Context c) {
        if (!(c instanceof Activity)) return;
        act = (Activity) c;
        act.getWindow().getDecorView().postDelayed(new Runnable() {
            public void run() { chip(); }
        }, 1200);
    }

    static float dp() {
        return act.getResources().getDisplayMetrics().density;
    }
    static boolean dark() {
        int m = act.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return m == Configuration.UI_MODE_NIGHT_YES;
    }
    // Shared COUI baseline colours/geometry (klcouiui,
    // worker1-owned, used not redefined) so this page
    // cannot drift from home/settings/notice.
    static int pageBg() { return klcouiui.bg(dark()); }
    static int cardBg() { return klcouiui.card(dark()); }
    static int titleC() { return klcouiui.title(dark()); }
    static int subC() { return klcouiui.sub(dark()); }
    static GradientDrawable rounded(int color, float radiusDp) {
        return klcouiui.rounded(color, radiusDp, dp());
    }

    /** Caustic sweep: diagonal凝光 band whose position and
     *  strength follow klplaylistanim progress
     *  (CouiCausticShader phase = progress). */
    static class SweepView extends View {
        SweepView(Context c) { super(c); setClickable(false); }
        protected void onDraw(Canvas cv) {
            float p = klplaylistanim.progress();
            float strength = klplaylistanim.caustic(p);
            if (strength <= 0.01f) return;
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w * (-0.3f + 1.6f * p);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            int a = (int) (70 * strength);
            LinearGradient grad = new LinearGradient(
                    cx - w * 0.35f, 0, cx + w * 0.35f, h,
                    new int[]{0, Color.argb(a, 160, 210, 255),
                            Color.argb(a / 2, 255, 255, 255), 0},
                    new float[]{0f, 0.45f, 0.6f, 1f},
                    Shader.TileMode.CLAMP);
            paint.setShader(grad);
            cv.drawRect(0, 0, w, h, paint);
        }
    }

    static void pressSpring(final View v) {
        // Shared COUI press feedback (CouiPressMotion
        // analogue in klcouimotion), not a hand-rolled curve.
        klcouimotion.attachPressFeedback(v);
    }

    static void chip() {
        if (act == null || added) return;
        try {
            FrameLayout root = (FrameLayout) act.getWindow().getDecorView();
            TextView t = new TextView(act);
            t.setText("多源推荐歌单");
            t.setTextSize(13);
            t.setTextColor(Color.WHITE);
            t.setGravity(Gravity.CENTER);
            t.setMinHeight((int) (48 * dp()));
            t.setPadding((int)(18*dp()), (int)(10*dp()),
                    (int)(18*dp()), (int)(10*dp()));
            t.setBackground(rounded(0xE62f7bff, 24));
            t.setElevation(6 * dp());
            t.setTag("klrecchip");
            t.setContentDescription("打开多源推荐歌单");
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    -2, -2, Gravity.BOTTOM | Gravity.START);
            lp.leftMargin = (int) (14 * dp());
            lp.bottomMargin = (int) (105 * dp());
            root.addView(t, lp);
            added = true;
            chipView = t;
            pressSpring(t);
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { page(); }
            });
        } catch (Throwable e) {}
    }

    static float[] chipRectPx() {
        if (chipView == null) return null;
        int[] loc = new int[2];
        chipView.getLocationInWindow(loc);
        FrameLayout root = (FrameLayout) act.getWindow().getDecorView();
        int[] rootLoc = new int[2];
        root.getLocationInWindow(rootLoc);
        float l = loc[0] - rootLoc[0], tp = loc[1] - rootLoc[1];
        return new float[]{l, tp, l + chipView.getWidth(),
                tp + chipView.getHeight()};
    }
    static float[] targetRectPx() {
        FrameLayout root = (FrameLayout) act.getWindow().getDecorView();
        float d = dp();
        float[] r = klplaylistanim.targetRectDp(
                root.getWidth() / d, root.getHeight() / d);
        return new float[]{r[0]*d, r[1]*d, r[2]*d, r[3]*d};
    }
    static void applyFrame() {
        if (card == null || srcRectPx == null) return;
        klplaylistanim.applyContainer(card, srcRectPx,
                targetRectPx(), 24 * dp(), 24 * dp(), dp());
        if (scrim != null)
            scrim.setAlpha(klplaylistanim.alpha(
                    klplaylistanim.progress()));
        if (sweep != null) sweep.invalidate();
        if (klplaylistanim.isOpen())
            klplaylistanim.clearContainerFx(card);
    }
    static final Runnable frameTick = new Runnable() {
        public void run() {
            applyFrame();
            if (klplaylistanim.isAnimating() && card != null)
                card.postOnAnimation(this);
        }
    };

    static void page() {
        if (pageOpen) return; // repeat tap: no double page
        if (overlay != null && klplaylistanim.isAnimating()) {
            // Re-open while closing: reverse from current
            // progress, same overlay, no jump cut.
            pageOpen = true;
            klplaylistanim.beginOpen(klplaylistanim.KIND_RECOMMEND);
            if (card != null) card.postOnAnimation(frameTick);
            return;
        }
        pageOpen = true;
        srcRectPx = chipRectPx();
        final FrameLayout root =
                (FrameLayout) act.getWindow().getDecorView();
        if (srcRectPx == null) {
            float d = dp();
            srcRectPx = new float[]{14*d, root.getHeight()-160*d,
                    160*d, root.getHeight()-105*d};
        }
        overlay = new FrameLayout(act);
        overlay.setTag("klrecpage");
        overlay.setFocusable(true);
        overlay.setFocusableInTouchMode(true);
        scrim = new View(act);
        scrim.setBackgroundColor(Color.argb(110, 0, 0, 0));
        scrim.setAlpha(0f);
        scrim.setContentDescription("关闭推荐歌单");
        scrim.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { closePage(); }
        });
        overlay.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        card = new FrameLayout(act);
        card.setBackground(rounded(pageBg(), 24));
        card.setElevation(12 * dp());

        final ScrollView sv = new ScrollView(act);
        pageSv = sv;
        sv.setVerticalScrollBarEnabled(false);
        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (18 * dp());
        box.setPadding(pad, (int)(14*dp()), pad, (int)(28*dp()));
        sv.addView(box);
        card.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        // Header: title + round close (COUI AppBar detail)
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(act);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView h = new TextView(act);
        h.setText("多源推荐歌单");
        h.setTextSize(24);
        h.setTypeface(null, Typeface.BOLD);
        h.setTextColor(titleC());
        h.setSingleLine(true);
        h.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(h);
        TextView sub = new TextView(act);
        sub.setText("酷我 · 网易 · 酷狗 · 汽水");
        sub.setTextSize(13);
        sub.setTextColor(subC());
        titles.addView(sub);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView close = new TextView(act);
        close.setText("✕");
        close.setTextSize(16);
        close.setTextColor(titleC());
        close.setGravity(Gravity.CENTER);
        close.setBackground(rounded(cardBg(), 20));
        close.setContentDescription("关闭");
        int cs = (int) (40 * dp());
        LinearLayout.LayoutParams clp =
                new LinearLayout.LayoutParams(cs, cs);
        clp.leftMargin = (int) (12 * dp());
        head.addView(close, clp);
        pressSpring(close);
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { closePage(); }
        });
        box.addView(head);

        final TextView st = new TextView(act);
        statusView = st;
        st.setText("加载中…");
        st.setTextSize(13);
        st.setTextColor(subC());
        st.setPadding(0, (int)(10*dp()), 0, (int)(6*dp()));
        box.addView(st);

        // Feather blur from the shared COUI kit
        // (klcouiui/klfeather, job54 task135): captured
        // -content blur only, no white base and no white
        // sheen overlay over the sliding area,
        // transparent at the very top/bottom. The close
        // button lives inside the scroll header, so no
        // resident button sits under the band.
        klcouiui.addFeather(card, dark(), dp());
        sweep = new SweepView(act);
        card.addView(sweep, new FrameLayout.LayoutParams(-1, -1));

        overlay.addView(card, new FrameLayout.LayoutParams(1, 1));
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        overlay.requestFocus();
        overlay.setOnKeyListener(new View.OnKeyListener() {
            public boolean onKey(View v, int code, KeyEvent e) {
                if (code == KeyEvent.KEYCODE_BACK
                        && e.getAction() == KeyEvent.ACTION_UP) {
                    closePage();
                    return true;
                }
                return false;
            }
        });
        // Rotation / resize / fold: keep progress, retarget.
        overlay.addOnLayoutChangeListener(
                new View.OnLayoutChangeListener() {
            public void onLayoutChange(View v, int l, int t, int r,
                    int b, int ol, int ot, int orr, int ob) {
                if (r - l != orr - ol || b - t != ob - ot) {
                    float[] cr = chipRectPx();
                    if (cr != null) srcRectPx = cr;
                    applyFrame();
                }
            }
        });

        klplaylistanim.setOnSettled(new Runnable() {
            public void run() {
                applyFrame();
                if (klplaylistanim.isClosed()) teardown();
            }
        });
        pageNo = 0;
        seen.clear();
        sv.getViewTreeObserver().addOnScrollChangedListener(
                new ViewTreeObserver.OnScrollChangedListener() {
            public void onScrollChanged() {
                View c = sv.getChildAt(0);
                if (c != null && sv.getScrollY() + sv.getHeight()
                        >= c.getHeight() - 400)
                    loadMore(box, st);
            }
        });
        loadMore(box, st);
        // job36-task94 failsafe: even if the engine clock
        // and its watchdog both somehow miss, the overlay
        // must end clear and operable, never a stuck blur
        // mask over a blank card.
        overlay.postDelayed(new Runnable() {
            public void run() {
                if (!pageOpen || overlay == null) return;
                if (!klplaylistanim.isOpen()) {
                    klplaylistanim.snapTo(true,
                            klplaylistanim.KIND_RECOMMEND);
                }
                applyFrame();
                if (card != null)
                    klplaylistanim.clearContainerFx(card);
                if (scrim != null) scrim.setAlpha(1f);
            }
        }, klplaylistanim.OPEN_MS + 600L);
        if (klcouimotion.reducedMotion(act)) {
            klplaylistanim.snapTo(true,
                    klplaylistanim.KIND_RECOMMEND);
            applyFrame();
        } else {
            klplaylistanim.beginOpen(
                    klplaylistanim.KIND_RECOMMEND);
            card.postOnAnimation(frameTick);
        }
    }

    static void closePage() {
        if (!pageOpen && !klplaylistanim.isAnimating()) return;
        pageOpen = false;
        float[] cr = chipRectPx();
        if (cr != null) srcRectPx = cr;
        // Close is the exact reverse morph (same progress,
        // chip rect re-read so rotation/resize retargets);
        // reduced motion lands closed at once.
        if (klcouimotion.reducedMotion(act)) {
            klplaylistanim.snapTo(false,
                    klplaylistanim.KIND_RECOMMEND);
            teardown();
            return;
        }
        klplaylistanim.beginClose();
        if (card != null) card.postOnAnimation(frameTick);
        if (klplaylistanim.isClosed()) teardown();
        // job36-task94: close must always remove overlay.
        if (overlay != null) overlay.postDelayed(
                new Runnable() {
            public void run() {
                if (!pageOpen && overlay != null) teardown();
            }
        }, klplaylistanim.CLOSE_MS + 600L);
    }
    static void teardown() {
        try {
            if (overlay != null && overlay.getParent() != null)
                ((ViewGroup) overlay.getParent()).removeView(overlay);
        } catch (Throwable e) {}
        overlay = null; card = null; scrim = null; sweep = null;
        statusView = null; pageSv = null;
        pageOpen = false;
    }

    static void staggerIn(final View v, int index) {
        float d = dp();
        v.setAlpha(0f);
        v.setTranslationY(18 * d);
        v.animate().alpha(1f).translationY(0f)
                .setStartDelay(Math.min(index, 10) * 24L)
                .setDuration(klcouimotion.DUR_PAGE_MS)
                .setInterpolator(klcouimotion.enterInterpolator())
                .start();
    }

    static String get(String u) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0");
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder s = new StringBuilder(); String l;
            while ((l = r.readLine()) != null) s.append(l);
            return s.toString();
        } catch (Throwable e) { return null; }
    }

    static void loadMore(final LinearLayout box, final TextView st) {
        if (loading) return;
        loading = true; pageNo++;
        final int pn = pageNo;
        st.setText("加载第" + pn + "页…");
        new Thread(new Runnable() { public void run() {
            final List<String[]> rows = new ArrayList<String[]>();
            try {
                JSONObject o = new JSONObject(get("https://wapi.kuwo.cn/api/pc/classify/playlist/getRcmPlayList?pn=" + pn + "&rn=6&order=hot"));
                JSONArray a = o.getJSONObject("data").getJSONArray("data");
                for (int i = 0; i < a.length(); i++) {
                    JSONObject p = a.getJSONObject(i);
                    rows.add(new String[]{"酷我歌单", p.optString("name"), "kuwopl", p.optString("id")});
                }
            } catch (Throwable e) {}
            try {
                JSONObject o = new JSONObject(get("https://music.163.com/api/personalized/playlist?limit=30"));
                JSONArray a = o.getJSONArray("result");
                for (int i = (pn-1)*6; i < Math.min(pn*6, a.length()); i++) {
                    JSONObject p = a.getJSONObject(i);
                    rows.add(new String[]{"网易歌单", p.optString("name"), "nepl", "" + p.optLong("id")});
                }
            } catch (Throwable e) {}
            try {
                JSONObject o = new JSONObject(get("http://mobilecdn.kugou.com/api/v3/rank/list?apiver=2&plat=0&showtype=2"));
                JSONArray a = o.getJSONObject("data").getJSONArray("info");
                for (int i = (pn-1)*6; i < Math.min(pn*6, a.length()); i++) {
                    JSONObject p = a.getJSONObject(i);
                    rows.add(new String[]{"酷狗榜单", p.optString("rankname"), "kgrank", "" + p.optInt("rankid")});
                }
            } catch (Throwable e) {}
            String[] kw = {"热歌","新歌","经典","流行","抖音热歌","伤感","治愈","摇滚","民谣","电音"};
            try {
                JSONObject o = new JSONObject(get("https://yy.kxwa.top/lx/api/qs.php?action=search&keyword=" + URLEncoder.encode(kw[(pn-1)%kw.length], "UTF-8") + "&page=" + pn + "&limit=6"));
                JSONArray a = o.getJSONArray("list");
                for (int i = 0; i < a.length(); i++) {
                    JSONObject p = a.getJSONObject(i);
                    rows.add(new String[]{"汽水热歌", p.optString("name") + " - " + p.optString("artist"), "song", p.optString("name") + "|" + p.optString("artist") + "|qs:" + p.optString("id") + "|qishui"});
                }
            } catch (Throwable e) {}
            if (act == null) { loading = false; return; }
            act.runOnUiThread(new Runnable() { public void run() {
                loading = false;
                if (overlay == null) return;
                int added = 0;
                for (final String[] r : rows) {
                    if (!seen.add(r[2] + r[3])) continue;
                    if (r[2].equals("song")) {
                        box.addView(rowCard(r[0], r[1],
                                new View.OnClickListener() {
                            public void onClick(View v) {
                                play(r[3]);
                            }
                        }), rowLp());
                    } else {
                        box.addView(playlistRow(r), rowLp());
                    }
                    staggerIn(box.getChildAt(box.getChildCount()-1), added);
                    added++;
                }
                if (added == 0 && seen.isEmpty()) {
                    st.setText("加载失败，点击重试");
                    st.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            pageNo = 0; loadMore(box, st);
                        }
                    });
                } else {
                    st.setOnClickListener(null);
                    st.setText(added == 0 ? "没有更多了"
                            : "下滑继续加载 · 已加载" + seen.size() + "条");
                }
            }});
        }}).start();
    }

    static LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = (int) (10 * dp());
        return lp;
    }
    /** COUI grouped-card row: white/dark 16dp card, blue
     *  source tag, single-line ellipsised title, chevron. */
    static View rowCard(String tag, String title,
            View.OnClickListener click) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(rounded(cardBg(), 16));
        row.setMinimumHeight((int) (56 * dp()));
        int p = (int) (14 * dp());
        row.setPadding(p, (int)(10*dp()), p, (int)(10*dp()));
        TextView tg = new TextView(act);
        tg.setText(tag);
        tg.setTextSize(11);
        tg.setTextColor(0xFF2f7bff);
        tg.setBackground(rounded(dark()
                ? Color.argb(50, 47, 123, 255)
                : Color.rgb(227, 240, 255), 8));
        tg.setPadding((int)(8*dp()), (int)(4*dp()),
                (int)(8*dp()), (int)(4*dp()));
        row.addView(tg);
        TextView t = new TextView(act);
        t.setText(title);
        t.setTextSize(16);
        t.setTextColor(titleC());
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp =
                new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = (int) (12 * dp());
        row.addView(t, tlp);
        TextView chev = new TextView(act);
        chev.setText("›");
        chev.setTextSize(20);
        chev.setTextColor(subC());
        row.addView(chev);
        row.setContentDescription(tag + " " + title);
        pressSpring(row);
        row.setOnClickListener(click);
        return row;
    }

    /** Expandable playlist row: tap expands the song list
     *  in place (shared klcouimotion.expand, one-shot
     *  height+fade+rise), tap again collapses it on the
     *  exact reverse curve -- previously songs were
     *  appended at the page bottom with no close at all
     *  and repeat taps duplicated them. Chevron rotates
     *  with the same state; mid-flight taps reverse. */
    static View playlistRow(final String[] r) {
        final LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout songsBox = new LinearLayout(act);
        songsBox.setOrientation(LinearLayout.VERTICAL);
        songsBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams slp =
                new LinearLayout.LayoutParams(-1, -2);
        slp.leftMargin = (int) (12 * dp());
        songsBox.setLayoutParams(slp);
        final boolean[] loaded = new boolean[1];
        final boolean[] busy = new boolean[1];
        final View[] headRef = new View[1];
        View head = rowCard(r[0], r[1],
                new View.OnClickListener() {
            public void onClick(View v) {
                View chev = ((ViewGroup) headRef[0])
                        .getChildAt(2);
                if (loaded[0]) {
                    boolean open = klcouimotion
                            .isExpanded(songsBox);
                    klcouimotion.toggle(songsBox, null);
                    chev.animate().rotation(open ? 0f : 90f)
                            .setDuration(
                                    klcouimotion.DUR_PAGE_MS)
                            .setInterpolator(open
                                    ? klcouimotion
                                            .exitInterpolator()
                                    : klcouimotion
                                            .enterInterpolator())
                            .start();
                    v.setContentDescription(r[0] + " " + r[1]
                            + (open ? " 已折叠" : " 已展开"));
                    return;
                }
                if (busy[0]) return;
                busy[0] = true;
                if (statusView != null)
                    statusView.setText("加载歌曲…");
                songsInto(songsBox, r, new Runnable() {
                    public void run() {
                        busy[0] = false;
                        loaded[0] = songsBox
                                .getChildCount() > 0;
                        if (loaded[0]) {
                            klcouimotion.expand(songsBox);
                            View chev2 = ((ViewGroup)
                                    headRef[0]).getChildAt(2);
                            chev2.animate().rotation(90f)
                                    .setDuration(klcouimotion
                                            .DUR_PAGE_MS)
                                    .setInterpolator(klcouimotion
                                            .enterInterpolator())
                                    .start();
                        }
                    }
                });
            }
        });
        headRef[0] = head;
        wrap.addView(head, new LinearLayout.LayoutParams(-1, -2));
        wrap.addView(songsBox);
        return wrap;
    }

    static void songsInto(final LinearLayout songsBox,
            final String[] r, final Runnable done) {
        new Thread(new Runnable() { public void run() {
            final List<String[]> ss = new ArrayList<String[]>();
            try {
                if (r[2].equals("nepl")) {
                    JSONObject o = new JSONObject(get("https://music.163.com/api/playlist/detail?id=" + r[3]));
                    JSONArray a = o.getJSONObject("result").getJSONArray("tracks");
                    for (int i = 0; i < Math.min(30, a.length()); i++) {
                        JSONObject p = a.getJSONObject(i);
                        String ar = p.getJSONArray("artists").getJSONObject(0).optString("name");
                        ss.add(new String[]{p.optString("name") + " - " + ar, p.optString("name") + "|" + ar + "|" + p.optLong("id") + "|netease"});
                    }
                } else if (r[2].equals("kuwopl")) {
                    JSONObject o = new JSONObject(get("http://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=" + r[3] + "&pn=0&rn=30&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=MUSIC_9.1.1.2_BCS2&newver=1"));
                    JSONArray a = o.optJSONArray("musiclist");
                    if (a != null) for (int i = 0; i < a.length(); i++) {
                        JSONObject p = a.getJSONObject(i);
                        ss.add(new String[]{p.optString("name") + " - " + p.optString("artist"), p.optString("name") + "|" + p.optString("artist") + "|" + p.optString("id") + "|kuwo"});
                    }
                } else if (r[2].equals("kgrank")) {
                    JSONObject o = new JSONObject(get("http://mobilecdn.kugou.com/api/v3/rank/song?version=9108&ranktype=1&plat=0&pagesize=30&area_code=1&page=1&rankid=" + r[3] + "&with_res_tag=1"));
                    JSONArray a = o.getJSONObject("data").getJSONArray("info");
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject p = a.getJSONObject(i);
                        String fn = p.optString("filename");
                        ss.add(new String[]{fn, fn + "||" + p.optString("hash") + "|kugou"});
                    }
                }
            } catch (Throwable e) {}
            if (act == null) return;
            act.runOnUiThread(new Runnable() { public void run() {
                if (overlay == null) { done.run(); return; }
                songsBox.removeAllViews();
                if (ss.isEmpty()) {
                    // Inline COUI-card retry, no Toast.
                    songsBox.addView(rowCard("重试",
                            "这源歌曲加载失败，点击重试",
                            new View.OnClickListener() {
                        public void onClick(View v) {
                            songsBox.removeAllViews();
                            songsInto(songsBox, r, done);
                        }
                    }), rowLp());
                    if (statusView != null)
                        statusView.setText("这源歌曲加载失败");
                    done.run();
                    return;
                }
                int i = 0;
                for (final String[] s : ss) {
                    songsBox.addView(rowCard("歌曲", s[0],
                            new View.OnClickListener() {
                        public void onClick(View v) { play(s[1]); }
                    }), rowLp());
                    staggerIn(songsBox.getChildAt(
                            songsBox.getChildCount() - 1), i++);
                }
                if (statusView != null)
                    statusView.setText(r[1] + " · "
                            + ss.size() + "首，再点歌单折叠");
                done.run();
            }});
        }}).start();
    }

    static void play(String spec) {
        try {
            String[] p = spec.split("\\|", -1);
            String title = p[0], artist = p.length > 1 ? p[1] : "",
                    rid = p.length > 2 ? p[2] : "",
                    src = p.length > 3 ? p[3] : "kuwo";
            if (artist.isEmpty() && title.contains(" - ")) {
                String[] x = title.split(" - ", 2);
                artist = x[0]; title = x[1];
            }
            String u = "https://klmusic.go.altare.global/share?title="
                    + URLEncoder.encode(title, "UTF-8")
                    + "&artist=" + URLEncoder.encode(artist, "UTF-8")
                    + "&rid=" + URLEncoder.encode(rid, "UTF-8")
                    + "&source=" + src;
            Class.forName("klshare").getMethod("playShare", String.class)
                    .invoke(null, u);
        } catch (Throwable e) {
            if (statusView != null)
                statusView.setText("播放失败，请重试");
        }
    }
}
