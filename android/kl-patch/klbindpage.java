// NOTE: no package decl on purpose -- compiled in root package
// (needs bp/klcompose/klbinddlg root classes), smali descriptor
// renamed to com.klmusic.app.klbindpage at injection.
//
// Compile stub needed (in /tmp, not in tree): klbinddlg.java
//   public class klbinddlg implements te0 {
//     public klbinddlg(boolean dark, vd1 pwState, vd1 errState,
//         pe0 onChange, ee0 onClear, ee0 confirm, ee0 cancel,
//         pe0 imeAction) {}
//     public Object invoke(Object a, Object b) { return null; } }
// plus existing stubs3003 (bp/klcompose/cw/vd1/ee0/pe0/tf2/te0).
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Toast;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

/** Bind-email original-password prompt page (3.0.4 item B).
 *
 * Full COUI A版: the page hosts one klcompose whose content is
 * the hand-written klbinddlg lambda chain (/tmp klbinddlg*.smali):
 * CouiTheme -> rememberCouiBackdrop + background spacer captured
 * as backdrop source -> real COUI Dialog (material凝光 on
 * SDK>=33 via CouiDialogDefaults.material(dark), backdrop,
 * Primary/Secondary CouiDialogActions, Bottom placement) whose
 * content is the real COUI DialogInput chrome (focus border
 * animation, placeholder, clear button, counter error) reached
 * through InputDialogKt's public synthetic accessor c (the
 * InputDialog content lambda), with our own editor lambda
 * calling foundation BasicTextField exactly like COUI's own
 * editor, plus PasswordVisualTransformation (zd1) and
 * KeyboardOptions(keyboardType=Password) copied from the host
 * login password field (ux0). DialogInput autoFocus requests
 * focus and shows the keyboard itself.
 *
 * Why not InputDialog-D6bLnnU directly: decoded from Kotlin
 * metadata + smali, neither overload has a password/visual
 * transformation parameter; the D6 editor hard-codes
 * visualTransformation=null and keyboardOptions=null (plaintext),
 * and the Kfg (TextFieldState) overload body is a throw-null
 * stub. There is no COUI TextField component in the tree.
 *
 * The retry handler + email + account are captured into this
 * instance once; confirm arms the password bound to that
 * email+account (klbind armed/60s/one-shot unchanged) and
 * re-invokes the original bind click. Password lives only in
 * the snapshot state + this instance, cleared on confirm/
 * cancel/destroy, never logged or persisted. */
public final class klbindpage extends bp {
    private Object retry;
    private String email;
    private String account;
    private vd1 pwState;   // s92 TextFieldValue, read in composition
    private vd1 errState;  // Boolean, empty-password counter error
    private Object emptyValue;
    private Object currentValue;
    private boolean done = false;

    /** Empty s92 TextFieldValue via its public ctor
     *  (String, selection J, mask I); mask 3 = both defaults. */
    private static Object emptyTextFieldValue() {
        try {
            Class<?> c = Class.forName("s92");
            Constructor<?> ctor = c.getConstructor(
                    String.class, long.class, int.class);
            return ctor.newInstance("", Long.valueOf(0L),
                    Integer.valueOf(3));
        } catch (Throwable t) {
            return null;
        }
    }
    /** s92.a (AnnotatedString nb) .f (String text). */
    private static String textOf(Object value) {
        try {
            if (value == null) return "";
            Field a = value.getClass().getField("a");
            Object annotated = a.get(value);
            if (annotated == null) return "";
            Field f = annotated.getClass().getField("f");
            Object text = f.get(annotated);
            return text == null ? "" : text.toString();
        } catch (Throwable t) {
            return "";
        }
    }
    private void clearPassword() {
        currentValue = null;
        if (pwState != null && emptyValue != null)
            pwState.setValue(emptyValue);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        retry = klbind.pendRetry;
        email = klbind.pendEmail;
        account = klbind.pendAccount;
        final boolean dark = com.klmusic.app.kltheme.isDark(this);
        com.klmusic.app.kltheme.applyWindow(this, dark);
        try {
            getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        } catch (Throwable ignored) {}
        emptyValue = emptyTextFieldValue();
        if (emptyValue == null) {
            // Cannot build the COUI input state: fail closed,
            // never fall back to a plaintext field.
            Toast.makeText(this, "绑定邮箱需要输入原密码，请重试",
                    Toast.LENGTH_LONG).show();
            done = true;
            klbind.pageDone();
            finish();
            com.klmusic.app.kltheme.applyExitTransition(this);
            return;
        }
        pwState = cw.V(emptyValue);
        errState = cw.V(Boolean.FALSE);
        klcompose root = new klcompose(this);
        root.setParentCompositionContext(null);
        root.setContent(new klbinddlg(dark, pwState, errState,
                new pe0() {
                    public Object invoke(Object o) {
                        currentValue = o;
                        if (pwState != null) pwState.setValue(o);
                        if (errState != null
                                && Boolean.TRUE.equals(errState.getValue())
                                && textOf(o).length() > 0)
                            errState.setValue(Boolean.FALSE);
                        return tf2.a;
                    }
                },
                new ee0() {
                    public Object invoke() {
                        clearPassword();
                        return tf2.a;
                    }
                },
                new ee0() {
                    public Object invoke() { confirm(); return tf2.a; }
                },
                new ee0() {
                    public Object invoke() { cancel(); return tf2.a; }
                },
                new pe0() {
                    public Object invoke(Object o) {
                        confirm();
                        return tf2.a;
                    }
                }));
        setContentView(root);
    }
    private void confirm() {
        if (done) return;
        Object value = pwState != null ? pwState.getValue()
                : currentValue;
        String pw = textOf(value);
        if (pw.length() == 0) {
            if (errState != null) errState.setValue(Boolean.TRUE);
            Toast.makeText(this, "请输入原密码",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        done = true;
        clearPassword();
        klbind.arm(pw, email, account);
        Object r = retry;
        klbind.pageDone();
        finish();
        com.klmusic.app.kltheme.applyExitTransition(this);
        klbind.reinvoke(r);
    }
    private void cancel() {
        if (done) return;
        done = true;
        clearPassword();
        klbind.pageDone();
        finish();
        com.klmusic.app.kltheme.applyExitTransition(this);
    }
    @Override public void onBackPressed() {
        cancel();
    }
    @Override protected void onDestroy() {
        clearPassword();
        if (!done) klbind.pageDone();
        super.onDestroy();
    }
}
