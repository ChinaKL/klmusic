// NOTE: no package decl on purpose -- compiled in root package,
// smali descriptor renamed to com.klmusic.app.klmailhelppage
// at injection (same as klbindpage).
// Compile stub needed (in build dir, not in tree):
//   klmailhelpdlg implements te0 { (boolean, ee0) }
import android.os.Bundle;

/** Email-register tutorial page (3.0.33).
 *  Hosts one klcompose whose content is the hand-written
 *  klmailhelpdlg lambda chain: CouiTheme -> backdrop source
 *  -> real COUI Dialog (material凝光 on SDK>=33, A版 same
 *  spec as bind-email dialog) with the tutorial as message
 *  and a single Primary action. Confirm / dismiss / back
 *  all finish back to the register form. */
public final class klmailhelppage extends bp {
    private boolean done = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final boolean dark = com.klmusic.app.kltheme.isDark(this);
        com.klmusic.app.kltheme.applyWindow(this, dark);
        klcompose root = new klcompose(this);
        root.setParentCompositionContext(null);
        root.setContent(new klmailhelpdlg(dark, new ee0() {
            public Object invoke() { close(); return tf2.a; }
        }));
        setContentView(root);
    }
    private void close() {
        if (done) return;
        done = true;
        finish();
        // Job21: symmetric COUI close transition (enter was
        // already wired via kltheme.applyWindow in onCreate).
        com.klmusic.app.kltheme.applyExitTransition(this);
    }
    @Override public void onBackPressed() {
        close();
    }
}
