import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;

/**
 * Song long-press menu (cw.a wrapper) close/substate animation gate.
 *
 * COUI Dialog already implements a visible-driven enter/exit motion
 * (CouiDialogWindowKt: visible=true snaps scale .8 / opacity 0 /
 * translation=window height, then animates in; visible=false animates
 * back out over 250ms translation / 150ms opacity and only then flips
 * its internal retained flag so the window leaves composition).
 * cw.a used to pass visible=null (default-mask bit 15 set), so the
 * host state going null unmounted the dialog in the same frame and
 * no exit motion ever played -- the recording's "close has no
 * animation" case.
 *
 * This gate sits only in the cw.a wrapper layer:
 *  - wrapDismiss intercepts every close path that funnels through
 *    cw.a's onDismiss (Dialog onDismissRequest = back/outside tap,
 *    the "关闭" confirm action, and menu item clicks, which invoke
 *    onDismiss before the item action). First close flips the
 *    visible snapshot state to false so the COUI exit plays, and
 *    the host onDismiss (which nulls the host menu state) is
 *    delivered EXIT_MS later, after the exit has finished.
 *  - visible() is read during cw.a composition, subscribing its
 *    restart scope to the flip.
 *  - Menu item actions are wrapped with a once-guard: during the
 *    exit window the content is still composed/clickable, and a
 *    double tap must not run e.g. favourite-toggle twice (before,
 *    the menu unmounted instantly so a second tap was impossible).
 *  - Substate items (加入歌单 / 返回 / 新建歌单并加入) switch the
 *    host menu state to another dialog instead of closing. Their
 *    action is delayed until the current dialog's exit finishes,
 *    then the next dialog mounts with its own COUI entrance:
 *    a sequential container transition with no hard cut, and the
 *    pending host dismiss is cancelled so it cannot null the
 *    substate dialog that replaces this one. Labels are the only
 *    substate signal available inside the cw.a wrapper; the three
 *    labels are exactly the gq0 song-menu substate entries, and no
 *    other cw.a menu (do0 playlist-detail menu) uses them.
 *
 * Only one cw.a menu is composed at a time (gq0 main/substate are
 * mutually exclusive branches, do0 has a single menu), so a single
 * static session is kept; composing cw.a with a different host
 * onDismiss identity supersedes and cancels any pending close of
 * the previous session. wrapDismiss is idempotent because cw.a's
 * restart lambda re-invokes cw.a with the (already wrapped)
 * onDismiss it captured.
 *
 * EXIT_MS basis: COUI internal exit is 250ms (translation tween
 * 0xfa) / 150ms (opacity tween 0x96) in
 * CouiDialogWindowKt$CouiDialogWindow$1$1$4; the window-level
 * exit resources (coui_dialog_bottom_exit 250ms /
 * coui_dialog_center_exit 150ms) are not applied when visible is
 * non-null (configureWindow skips setWindowAnimations then), so
 * there is no second window animation to wait for. 280ms =
 * 250ms exit + 30ms margin for the retained-flag recomposition.
 * SUBSTATE_MS 270ms = exit done + frame margin before the next
 * dialog mounts.
 */
public final class klsongmenu {
    public static final int EXIT_MS = 280;
    public static final int SUBSTATE_MS = 270;

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    private static Session cur;
    private static Session lastSession;
    private static List lastIn;
    private static List lastOut;

    private klsongmenu() {}

    static final class Session {
        final ee0 host;
        final vd1 visible;
        final ee0 wrapper;
        boolean closing;
        boolean actionDone;
        boolean substateScheduled;
        Runnable pending;

        Session(ee0 host) {
            this.host = host;
            this.visible = cw.V(Boolean.TRUE);
            this.wrapper = new Dismiss(this);
        }
    }

    static final class Dismiss implements ee0 {
        final Session session;
        Dismiss(Session session) { this.session = session; }
        public Object invoke() {
            beginClose(session);
            return null;
        }
    }

    static final class ItemAction implements ee0 {
        final Session session;
        final ee0 action;
        final boolean substate;
        ItemAction(Session session, ee0 action, boolean substate) {
            this.session = session;
            this.action = action;
            this.substate = substate;
        }
        public Object invoke() {
            if (substate) {
                scheduleSubstate(session, action);
            } else {
                runOnce(session, action);
            }
            return null;
        }
    }

    private static synchronized Session ensure(ee0 host) {
        if (host instanceof Dismiss) {
            return ((Dismiss) host).session;
        }
        if (cur != null && cur.host == host) {
            return cur;
        }
        if (cur != null && cur.pending != null) {
            HANDLER.removeCallbacks(cur.pending);
            cur.pending = null;
        }
        cur = new Session(host);
        lastSession = null;
        lastIn = null;
        lastOut = null;
        return cur;
    }

    /** Idempotent: restart lambda passes the wrapped dismiss back in. */
    public static ee0 wrapDismiss(ee0 host) {
        if (host == null) return null;
        return ensure(host).wrapper;
    }

    /** Read during cw.a composition; subscribes to the close flip. */
    public static Boolean visible(ee0 host) {
        Session s = ensure(host);
        Object v = s.visible.getValue();
        return v instanceof Boolean ? (Boolean) v : Boolean.TRUE;
    }

    public static synchronized List wrapItems(ee0 host, List items) {
        if (items == null) return null;
        Session s = ensure(host);
        if (lastSession == s && lastIn == items && lastOut != null) {
            return lastOut;
        }
        ArrayList out = new ArrayList(items.size());
        for (Object o : items) {
            if (o instanceof id1) {
                id1 pair = (id1) o;
                String label = pair.e instanceof String ? (String) pair.e : null;
                ee0 action = pair.f instanceof ee0 ? (ee0) pair.f : null;
                if (action != null) {
                    out.add(new id1(pair.e,
                            new ItemAction(s, action, isSubstate(label))));
                    continue;
                }
            }
            out.add(o);
        }
        lastSession = s;
        lastIn = items;
        lastOut = out;
        return out;
    }

    static boolean isSubstate(String label) {
        return "加入歌单".equals(label)
                || "返回".equals(label)
                || "新建歌单并加入".equals(label);
    }

    private static synchronized void beginClose(Session s) {
        if (cur != s || s.closing) return;
        s.closing = true;
        s.visible.setValue(Boolean.FALSE);
        final Session fs = s;
        s.pending = new Runnable() {
            public void run() {
                synchronized (klsongmenu.class) {
                    if (cur == fs) {
                        cur = null;
                        lastSession = null;
                        lastIn = null;
                        lastOut = null;
                    }
                    fs.pending = null;
                }
                fs.host.invoke();
            }
        };
        HANDLER.postDelayed(s.pending, EXIT_MS);
    }

    private static synchronized void runOnce(Session s, ee0 action) {
        if (s.actionDone) return;
        s.actionDone = true;
        action.invoke();
    }

    private static synchronized void scheduleSubstate(Session s, final ee0 action) {
        if (s.actionDone || s.substateScheduled) return;
        s.actionDone = true;
        s.substateScheduled = true;
        // Item click order is onDismiss() then action(), so the exit
        // is normally already running; start it here too in case a
        // future caller invokes the action without onDismiss.
        if (!s.closing) {
            s.closing = true;
            s.visible.setValue(Boolean.FALSE);
        }
        if (s.pending != null) {
            HANDLER.removeCallbacks(s.pending);
            s.pending = null;
        }
        final Session fs = s;
        s.pending = new Runnable() {
            public void run() {
                synchronized (klsongmenu.class) {
                    if (cur == fs) {
                        cur = null;
                        lastSession = null;
                        lastIn = null;
                        lastOut = null;
                    }
                    fs.pending = null;
                }
                action.invoke();
            }
        };
        HANDLER.postDelayed(s.pending, SUBSTATE_MS);
    }
}
