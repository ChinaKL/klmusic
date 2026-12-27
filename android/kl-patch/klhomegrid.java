// NOTE: no package decl -- compiled in root package,
// injected at smali root like klplaylistpage/kldlpage.
import android.util.Log;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

/** KL home file-manager replica (job107 task478).
 *
 *  Owner spec (screenshot
 *  workspace/user/files/1000072553_122_k9zq.jpg):
 *  the file-manager "all files" big card becomes
 *  "my favourites", the right block becomes the
 *  first playlist, below it two playlist small
 *  cards with "add playlist" on the right, the
 *  list below becomes recommended playlists, and
 *  the my-playlists list uses no vertical button
 *  list, only small-card style. COUI native.
 *
 *  Host seams (patch_job107_task478.py):
 *   - th0 case1 (my-playlists group content, the
 *     only caller is qh0 via bz.c): the stacked
 *     COUI Item rows (favourites / each playlist /
 *     new) plus the dead name-only vertical list
 *     are replaced by myPlaylists() below. th0
 *     case0 no longer wraps the content in an
 *     outer COUI Group, so the cards sit on the
 *     page background like the screenshot instead
 *     of white-on-white. Data and clicks are the
 *     host's own: favourites list + fav click,
 *     LocalPlaylist list + playlist click (pe0
 *     receives the playlist id, same as host u3
 *     byte25), add click. notePlaylists() create
 *     animation tracking is still called by th0.
 *   - qh0: recommended playlists are one LazyColumn
 *     item carrying the whole list instead of
 *     klresponsive.chunk() card rows.
 *   - pa case5 (recommended row): recList() emits
 *     one COUI Group of COUI Item list rows
 *     (cover leading, name title, count summary,
 *     divider between), click through
 *     klplaylistanim.wrapPlaylistClick + playlist
 *     id, same as the old card row (u3 byte26).
 *     Loading / error-retry / empty states stay
 *     in qh0/do0/uh0 untouched.
 *
 *  Layout: row1 = favourites big card weight 1.5
 *  + first playlist right block weight 1, equal
 *  height 132dp; row2 = playlist 2, playlist 3
 *  and add-playlist, three equal small cards
 *  116dp (44 cover + title + summary + COUI
 *  contentPadding 10x2 fits without clipping).
 *  Playlists beyond the third (quota is
 *  favourites + at most 3 self-built, but the
 *  list is not assumed) continue in rows of
 *  three small cards -- never a vertical button
 *  list. Missing slots (fewer than 3 playlists)
 *  are invisible spacers of the same weight and
 *  height, so the add card stays at the right
 *  of row2 and the grid geometry does not jump
 *  when a playlist is created; with zero
 *  playlists row1 right block is a spacer and
 *  row2 is spacer/spacer/add. Recommended empty
 *  is the host empty item, unchanged.
 *
 *  COUI: cards are COUI Group + COUI Text
 *  (ItemTitle/ItemSummary) with the host cover
 *  composable (q32.a, same call the host leading
 *  lambdas jx/q make) and the host COUI Add icon
 *  lambda (c70 byte6) for the add card; the
 *  recommended list is COUI Group/Item/Divider.
 *  Row boilerplate and the reflective Group/Item/
 *  Text helpers follow kldlpage (job91/95/103),
 *  which is the shipped precedent for emitting
 *  COUI from hand-written Java. No new component,
 *  no imitation control, no new dependency.
 *  Every reflective leaf degrades to skipping
 *  that leaf instead of crashing composition. */
public final class klhomegrid {
    private klhomegrid() {}

    static final float BIG_H = 132f;
    static final float SMALL_H = 116f;
    static final float GAP = 10f;
    // Same translucent accent tints klplaylistpage
    // uses for fav / playlist / new cards.
    private static final long TINT_FAV =
            0xffffffff00000000L;
    private static final long TINT_CARD =
            0xffffffff00000000L;
    private static final long TINT_NEW =
            0xffffffff00000000L;

    // ---- pure layout decisions (JVM-testable) ----
    /** Slot kind for grid position: row1 right is
     *  playlist index 0, row2 left/mid are indexes
     *  1/2, row2 right is add. Returns playlist
     *  index, -1 for add, -2 for spacer. */
    public static int slotPlaylist(int row, int col,
            int playlistCount) {
        if (row == 0 && col == 1)
            return playlistCount > 0 ? 0 : -2;
        if (row == 1 && col == 2) return -1;
        int idx = row == 1 ? col + 1
                : 3 + (row - 2) * 3 + col;
        return idx < playlistCount ? idx : -2;
    }
    /** Grid rows needed: always the two screenshot
     *  rows, plus one row per three extra
     *  playlists beyond the third. */
    public static int gridRows(int playlistCount) {
        if (playlistCount <= 3) return 2;
        return 2 + (playlistCount - 3 + 2) / 3;
    }
    public static String countLabel(int n) {
        return n + " 首";
    }

    // ---------- reflective COUI helpers ----------
    interface Body { void compose(nq c); }

    private static Method mGroup, mItem, mDivider,
            mText, mCover;
    private static final java.util.Set<String>
            failLogged = java.util.Collections
            .synchronizedSet(
                    new java.util.HashSet<String>());
    static void logFail(String where, Throwable t) {
        if (!failLogged.add(where)) return;
        Throwable cause = t;
        if (t instanceof InvocationTargetException
                && ((InvocationTargetException) t)
                        .getTargetException() != null)
            cause = ((InvocationTargetException) t)
                    .getTargetException();
        try {
            Log.e("KLHOME143", where
                    + " reflective compose failed,"
                    + " degraded: " + cause, cause);
        } catch (Throwable ignored) {}
    }
    private static Method groupMethod()
            throws Exception {
        if (mGroup == null) mGroup = Class.forName(
                "com.itos.coui.layout"
                        + ".CouiPageComponentsKt")
                .getMethod("Group", y11.class,
                        String.class, String.class,
                        ue0.class, Class.forName(
                        "com.itos.coui.layout"
                                + ".CouiPageColors"),
                        ue0.class, nq.class, int.class,
                        int.class);
        return mGroup;
    }
    private static Method itemMethod()
            throws Exception {
        if (mItem == null) mItem = Class.forName(
                "com.itos.coui.layout"
                        + ".CouiPageComponentsKt")
                .getMethod("Item-yBXNGS4", y11.class,
                        te0.class, float.class,
                        te0.class, te0.class, ee0.class,
                        boolean.class, boolean.class,
                        Class.forName("cc1"), te0.class,
                        nq.class, int.class, int.class);
        return mItem;
    }
    private static Method dividerMethod()
            throws Exception {
        if (mDivider == null) mDivider = Class.forName(
                "com.itos.coui.layout"
                        + ".CouiPageComponentsKt")
                .getMethod("Divider-Zi-j2fk", y11.class,
                        float.class, float.class,
                        long.class, nq.class, int.class,
                        int.class);
        return mDivider;
    }
    private static Method textMethod()
            throws Exception {
        if (mText == null) mText = Class.forName(
                "com.itos.coui.text.TextKt")
                .getMethod("Text-egLN_18", y11.class,
                        String.class, Class.forName(
                        "com.itos.coui.text"
                                + ".CouiTextKind"),
                        long.class, pe0.class,
                        Class.forName("f52"), int.class,
                        int.class, nq.class, int.class,
                        int.class);
        return mText;
    }
    static Object colorScheme(nq c) {
        try {
            Class<?> t = Class.forName(
                    "com.itos.coui.theme.CouiTheme");
            Object inst = t.getField("INSTANCE")
                    .get(null);
            return t.getMethod("getColorScheme",
                    nq.class, int.class)
                    .invoke(inst, c, 6);
        } catch (Throwable e) {
            return null;
        }
    }
    static long schemeColor(Object s, String name,
            long fallback) {
        try {
            Object v = s.getClass().getMethod(name)
                    .invoke(s);
            return ((Number) v).longValue();
        } catch (Throwable t) {
            return fallback;
        }
    }
    private static final java.util.Map<String, Object>
            kinds = new java.util.HashMap<String,
                    Object>();
    static Object textKind(String name)
            throws Exception {
        Object v = kinds.get(name);
        if (v == null) {
            Class<?> k = Class.forName(
                    "com.itos.coui.text.CouiTextKind");
            v = Enum.valueOf((Class) k, name);
            kinds.put(name, v);
        }
        return v;
    }
    static void text(nq c, y11 mod, String s,
            String kind, long color) {
        try {
            textMethod().invoke(null, mod, s,
                    textKind(kind), color, null, null,
                    1, 0, c, 1573248,
                    mod == null ? 177 : 176);
        } catch (Throwable t) {
            logFail("text", t);
        }
    }
    static te0 textLambda(final String s,
            final String kind, final long color) {
        return new te0() {
            public Object invoke(Object a, Object b) {
                nf0 c = (nf0) a;
                int changed = ((Number) b).intValue();
                if (c.V(changed & 1,
                        (changed & 3) != 2)) {
                    text(c, null, s, kind, color);
                } else {
                    c.Y();
                }
                return tf2.a;
            }
        };
    }
    static void group(nq c, y11 mod, ue0 content) {
        if (content == null) return;
        if (mod == null) mod = cw.w(v11.e);
        Method m;
        try {
            m = groupMethod();
        } catch (Throwable t) {
            logFail("group-lookup", t);
            try {
                content.b(null, c, Integer.valueOf(6));
            } catch (Throwable t2) {
                logFail("group-fallback", t2);
            }
            return;
        }
        try {
            m.invoke(null, mod, null, null, null, null,
                    content, c, 196608, 30);
        } catch (Throwable t) {
            logFail("group", t);
        }
    }
    static void item(nq c, te0 leading,
            float leadingSize, te0 summary,
            ee0 onClick, te0 title) {
        try {
            itemMethod().invoke(null,
                    yy1.b(v11.e, 1f), leading,
                    leadingSize, summary, null, onClick,
                    false, false, null, title, c,
                    805334454, 448);
        } catch (Throwable t) {
            logFail("item", t);
        }
    }
    static void divider(nq c) {
        try {
            // Start indent aligns to the text column
            // (16 padding + 44 cover + 16 spacing),
            // end 12: same values the playlist cards
            // use since job103 task453.
            dividerMethod().invoke(null, null, 76f,
                    12f, 0L, c, 0, 9);
        } catch (Throwable t) {
            logFail("divider", t);
        }
    }
    /** Row layout, boilerplate copied from host
     *  via kldlpage.row. */
    static void row(nq composer, y11 modifier,
            final Body body) {
        nf0 c = (nf0) composer;
        rp1 measure = qp1.a(gh.c, y1.q, c, 48);
        int hash = Long.hashCode(c.U);
        ff1 locals = c.l();
        y11 mod = do0.E(c, modifier == null ? v11.e
                : modifier);
        gq.b.getClass();
        c.h0();
        if (c.T) {
            c.k(qr0.U);
        } else {
            c.q0();
        }
        n62.h(c, y1.B, measure);
        n62.h(c, y1.A, locals);
        n62.h(c, y1.C, Integer.valueOf(hash));
        n62.g(c);
        n62.h(c, y1.z, mod);
        body.compose(c);
        c.q(true);
    }
    /** Column layout, boilerplate copied from host
     *  ff2 playlist-card content. The grid is one
     *  LazyColumn item, so its rows need a single
     *  Column root instead of several roots. */
    static void column(nq composer, y11 modifier,
            final Body body) {
        nf0 c = (nf0) composer;
        wn measure = un.a(gh.e, y1.r, c, 0);
        int hash = Long.hashCode(c.U);
        ff1 locals = c.l();
        y11 mod = do0.E(c, modifier == null ? v11.e
                : modifier);
        gq.b.getClass();
        c.h0();
        if (c.T) {
            c.k(qr0.U);
        } else {
            c.q0();
        }
        n62.h(c, y1.B, measure);
        n62.h(c, y1.A, locals);
        n62.h(c, y1.C, Integer.valueOf(hash));
        n62.g(c);
        n62.h(c, y1.z, mod);
        body.compose(c);
        c.q(true);
    }
    static void spacerH(nq c, float dp) {
        ty.f(c, yy1.d(v11.e, dp));
    }
    static void spacerSlot(nq c, float weight,
            float height) {
        // Invisible grid slot: empty text carrying
        // weight + height, same trick kldlpage
        // spacerWeight uses inside a Row.
        y11 m = new fs0(weight, true);
        m = yy1.d(m, height);
        ty.f(c, m);
    }

    // ---------- host data, read reflectively ----------
    private static Object call(Object o, String name) {
        try {
            return o.getClass().getMethod(name)
                    .invoke(o);
        } catch (Throwable t) {
            return null;
        }
    }
    private static String str(Object o, String name) {
        Object v = call(o, name);
        return v == null ? null : v.toString();
    }
    private static int songCount(Object playlist) {
        Object songs = call(playlist, "getSongs");
        if (songs instanceof List)
            return ((List) songs).size();
        Object n = call(playlist, "getSongCount");
        return n instanceof Number
                ? ((Number) n).intValue() : 0;
    }
    private static String favCover(List favSongs) {
        if (favSongs == null || favSongs.isEmpty())
            return null;
        // Host jx picks the first favourite's cover.
        return str(favSongs.get(0), "getCoverUrl");
    }

    // ---------- card pieces ----------
    private static y11 cardMod(float weight,
            float height, long tint, ee0 onClick) {
        y11 m = new fs0(weight, true);
        m = yy1.d(m, height);
        m = bz.r(m, jp1.a(20f));
        m = eo0.j(m, tint, jp1.a(20f));
        if (onClick != null)
            m = bz.q(m, true, null, null, onClick, 15);
        m = eo0.y(m, 14f, 12f);
        return m;
    }
    private static void cover(nq c, String url,
            float size, String desc) {
        try {
            if (mCover == null) mCover = Class.forName(
                    "q32").getMethod("a", String.class,
                    y11.class, float.class, float.class,
                    boolean.class, String.class,
                    ee0.class, nq.class, int.class,
                    int.class);
            // Same argument shape as host jx/q
            // leading covers: size, 10dp corner.
            mCover.invoke(null, url, null, size, 10f,
                    false, desc, null, c, 0x30d80,
                    0x52);
        } catch (Throwable t) {
            logFail("cover", t);
        }
    }
    private static void addIcon(nq c, Object scheme) {
        try {
            // Host c70 byte6 = COUI Filled.Add icon
            // lambda, the exact leading the old
            // new-playlist Item used.
            Object lambda = Class.forName("c70")
                    .getConstructor(Class.forName(
                            "com.itos.coui.theme"
                                    + ".CouiColorScheme"),
                            byte.class)
                    .newInstance(scheme, (byte) 6);
            ((te0) lambda).invoke(c,
                    Integer.valueOf(6));
        } catch (Throwable t) {
            logFail("addIcon", t);
            text(c, null, "+", "ItemTitle",
                    schemeColor(scheme,
                            "getAccent-0d7_KjU",
                            0xff0a84ff00000000L));
        }
    }
    private static ee0 clickId(final pe0 pe,
            final Object playlist) {
        return new ee0() {
            public Object invoke() {
                if (pe != null)
                    pe.invoke(str(playlist, "getId"));
                return tf2.a;
            }
        };
    }
    /** One grid card: COUI Group, cover/icon on
     *  top, title, summary -- the screenshot small
     *  card shape (icon, name, count). */
    private static void card(nq c, float weight,
            float height, long tint, ee0 onClick,
            final String coverUrl,
            final float coverSize,
            final boolean add,
            final String title, final String summary,
            final Object scheme) {
        final long onSurface = schemeColor(scheme,
                "getOnSurface-0d7_KjU",
                0xff14141400000000L);
        final long variant = schemeColor(scheme,
                "getOnSurfaceVariant-0d7_KjU",
                0xff82828700000000L);
        column(c, cardMod(weight, height, tint, onClick),
                new Body() {
            public void compose(nq cc) {
                    if (add) {
                        addIcon(cc, scheme);
                    } else {
                        cover(cc, coverUrl, coverSize,
                                title);
                    }
                    spacerH(cc, 6f);
                    text(cc, null, title, "ItemTitle",
                            onSurface);
                    if (summary != null) {
                        spacerH(cc, 2f);
                        text(cc, null, summary,
                                "ItemSummary", variant);
                    }
            }
        });
    }
    private static void gapW(nq c) {
        ty.f(c, eo0.y(v11.e, GAP / 2, 0f));
    }

    // ---------- my playlists grid ----------
    public static void myPlaylists(final ee0 favClick,
            final List playlists,
            final ee0 addClick, final List favSongs,
            final Object scheme,
            final pe0 playlistClick, nq composer) {
        final nf0 c = (nf0) composer;
        final int count = playlists == null ? 0
                : playlists.size();
        final int favCount = favSongs == null ? 0
                : favSongs.size();
        column(c, eo0.y(cw.w(v11.e), 16f, 0f), new Body() {
            public void compose(nq cc) {
        // Row1: favourites big card + first playlist.
        row(cc, cw.w(v11.e), new Body() {
            public void compose(nq rc) {
                card(rc, 1.5f, BIG_H, TINT_FAV,
                        favClick, favCover(favSongs),
                        56f, false, "我的喜欢",
                        countLabel(favCount), scheme);
                gapW(rc);
                int idx = slotPlaylist(0, 1, count);
                if (idx >= 0) {
                    Object pl = playlists.get(idx);
                    card(rc, 1f, BIG_H, TINT_CARD,
                            clickId(playlistClick, pl),
                            str(pl, "getCover"), 56f,
                            false, str(pl, "getName"),
                            countLabel(songCount(pl)),
                            scheme);
                } else {
                    spacerSlot(rc, 1f, BIG_H);
                }
            }
        });
        // Row2 and any extra rows: small cards only.
        int rows = gridRows(count);
        for (int r = 1; r < rows; r++) {
            final int rowIdx = r;
            spacerH(cc, GAP);
            row(cc, cw.w(v11.e), new Body() {
                public void compose(nq rc) {
                    boolean first = true;
                    for (int col = 0; col < 3; col++) {
                        int idx = slotPlaylist(rowIdx,
                                col, count);
                        if (idx == -2) continue;
                        if (!first) gapW(rc);
                        first = false;
                        if (idx == -1) {
                            card(rc, 1f, SMALL_H,
                                    TINT_NEW, addClick,
                                    null, 44f, true,
                                    "添加歌单",
                                    "创建你的歌单",
                                    scheme);
                        } else if (idx >= 0) {
                            Object pl =
                                    playlists.get(idx);
                            card(rc, 1f, SMALL_H,
                                    TINT_CARD,
                                    clickId(playlistClick,
                                            pl),
                                    str(pl, "getCover"),
                                    44f, false,
                                    str(pl, "getName"),
                                    countLabel(
                                            songCount(pl)),
                                    scheme);
                        }
                    }
                }
            });
        }
            }
        });
    }


    /** Pro sound quality pill, written directly on
     *  the lyrics page below the progress bar (gh1
     *  calls this after the time row), so it moves
     *  and leaves with the page. No overlay. */
    private static final td1 badgeFrame =
            new td1(0L);
    private static volatile long badgeSeenMs = 0L;
    private static volatile boolean badgeLoop =
            false;
    private static void badgeTickLoop() {
        if (badgeLoop) return;
        badgeLoop = true;
        final android.os.Handler h =
                new android.os.Handler(
                        android.os.Looper
                                .getMainLooper());
        h.post(new Runnable() {
            public void run() {
                if (System.currentTimeMillis()
                        - badgeSeenMs > 600L) {
                    badgeLoop = false;
                    return;
                }
                badgeFrame.h(System.nanoTime());
                h.postDelayed(this, 16L);
            }
        });
    }

    public static void proBadge(nq composer) {
        nf0 c = (nf0) composer;
        try {
            Class<?> ka = Class.forName("klaudio");
            java.lang.reflect.Field f =
                    ka.getDeclaredField("app");
            f.setAccessible(true);
            Object app = f.get(null);
            if (app == null) return;
            Class<?> ctx = Class.forName(
                    "android.content.Context");
            boolean on = (Boolean) ka.getMethod(
                    "master", ctx).invoke(null, app)
                    && (Boolean) ka.getMethod(
                    "badge", ctx).invoke(null, app);
            if (!on) return;
            badgeSeenMs =
                    System.currentTimeMillis();
            badgeFrame.g();
            badgeTickLoop();
        } catch (Throwable t) {
            return;
        }
        row(c, cw.w(v11.e), new Body() {
            public void compose(nq rc) {
                ty.f(rc, new fs0(1f, true));
                // Gold border: outer pill gold, 1dp
                // inset, inner pill dark.
                y11 outer = bz.r(v11.e, jp1.a(999f));
                outer = eo0.j(outer,
                        0xffd4af3700000000L,
                        jp1.a(999f));
                outer = eo0.y(outer, 1f, 1f);
                column(rc, outer, new Body() {
                    public void compose(nq oc) {
                        y11 m = bz.r(v11.e,
                                jp1.a(999f));
                        m = eo0.j(m,
                                0xc81e180800000000L,
                                jp1.a(999f));
                        m = eo0.y(m, 12f, 4f);
                        row(oc, m, new Body() {
                            public void compose(
                                    nq cc) {
                        // Sweep light left to right:
                        // bright band moves across
                        // the characters, 1.8s cycle.
                        String label =
                                "Pro sound quality";
                        float ph = (System
                                .currentTimeMillis()
                                % 1800) / 1800f;
                        for (int i = 0;
                                i < label.length();
                                i++) {
                            float pos = (float) i
                                    / label.length();
                            float d = Math.abs(
                                    pos - ph * 1.4f
                                    + 0.2f);
                            float k = Math.max(0f,
                                    1f - d * 3.5f);
                            int r = (int) (146
                                    + (255 - 146) * k);
                            int g = (int) (110
                                    + (244 - 110) * k);
                            int b = (int) (20
                                    + (190 - 20) * k);
                            long col = ((0xffL << 24)
                                    | ((long) r << 16)
                                    | ((long) g << 8)
                                    | b) << 32;
                            text(cc, null,
                                    label.substring(
                                            i, i + 1),
                                    "ItemSummary", col);
                        }
                            }
                        });
                    }
                });
                ty.f(rc, new fs0(1f, true));
            }
        });
        // Clearance so the badge sits outside the
        // play button's max stretch border.
        spacerH(c, 30f);
    }

    // ---------- recommended list ----------
    public static void recList(final List rec,
            final pe0 recClick, nq composer) {
        final nf0 c = (nf0) composer;
        if (rec == null || rec.isEmpty()) return;
        final Object scheme = colorScheme(c);
        final long onSurface = schemeColor(scheme,
                "getOnSurface-0d7_KjU",
                0xff14141400000000L);
        final long variant = schemeColor(scheme,
                "getOnSurfaceVariant-0d7_KjU",
                0xff82828700000000L);
        group(c, cw.w(v11.e), new ue0() {
            public Object b(Object a, Object b2,
                    Object b3) {
                nf0 cc = (nf0) b2;
                int changed = ((Number) b3).intValue();
                if (!cc.V(changed & 1,
                        (changed & 17) != 16)) {
                    cc.Y();
                    return tf2.a;
                }
                for (int i = 0; i < rec.size(); i++) {
                    final Object pl = rec.get(i);
                    if (i > 0) divider(cc);
                    final String name =
                            str(pl, "getName");
                    final String coverUrl =
                            str(pl, "getCover");
                    int n = songCount(pl);
                    String summary = n > 0
                            ? countLabel(n) : "歌单";
                    te0 leading = new te0() {
                        public Object invoke(Object a2,
                                Object b4) {
                            nf0 c2 = (nf0) a2;
                            int ch = ((Number) b4)
                                    .intValue();
                            if (c2.V(ch & 1,
                                    (ch & 3) != 2)) {
                                cover(c2, coverUrl, 44f,
                                        name);
                            } else {
                                c2.Y();
                            }
                            return tf2.a;
                        }
                    };
                    ee0 click = new ee0() {
                        public Object invoke() {
                            pe0 pe = recClick;
                            try {
                                pe = klplaylistanim
                                        .wrapPlaylistClick(
                                                recClick);
                            } catch (Throwable t) {
                                logFail("wrapClick", t);
                            }
                            if (pe != null)
                                pe.invoke(str(pl,
                                        "getId"));
                            return tf2.a;
                        }
                    };
                    item(cc, leading, 44f,
                            textLambda(summary,
                                    "ItemSummary",
                                    variant),
                            click,
                            textLambda(name, "ItemTitle",
                                    onSurface));
                }
                return tf2.a;
            }
        });
    }
}
