import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONObject;

/** Bind-email original-password gate.
 *
 * Server requires the account's current password in
 * POST /api/email/bind ("password" field). Host wiring:
 * 1. e70.invoke() case 0 (bind click), after email/code
 *    validation and the token check:
 *      if (klbind.gate2(context, this, email)) return;
 *    gate2() opens klbindpage and returns true (abort click);
 *    on confirm it re-invokes the same click handler, gate2()
 *    then returns false and the original flow proceeds.
 * 2. AuthApi.bindEmail(), after the "code" put:
 *      body = klbind.putPassword(body);
 *
 * 3.0.4: prompt page is full COUI A版 (real Dialog +
 * DialogInput chrome + material/backdrop, password-masked
 * editor; COUI InputDialog itself has no masking parameter,
 * decoded -- see klbindpage). Armed binding unchanged.
 * 3.0.3 item 21: the armed password is bound to the email AND
 * the account id it was entered for. Previously any armed
 * password within 60s was consumed by whatever bind request
 * came next -- change the email (or switch account) after
 * entering the password and it was sent for the wrong target.
 * putPassword() re-checks body email + current account and
 * drops the password on mismatch. The prompt page's buttons
 * are real COUI DialogButtons (A版, klcoubtn); the password
 * field itself stays a native EditText -- COUI InputDialog
 * (InputDialogKt) has no proven standalone call shape in this
 * tree (host dm0 is a login/bind-specific lambda capturing
 * 20+ fields, password-masking parameter unverified), and
 * hand-writing its 28-parameter composition blind risks
 * crashing the bind flow. That is the stated blocker, not a
 * claim of full COUI. Password held in memory only, <=60s,
 * one-shot, never logged/persisted. */
public final class klbind {
    private klbind() {}

    private static final long ARM_TTL_MS = 60000L;
    private static final AtomicBoolean showing = new AtomicBoolean(false);
    private static volatile String armedPassword = null;
    private static volatile String armedEmail = null;
    private static volatile String armedAccount = null;
    private static volatile long armedAtMs = 0L;
    private static volatile Context appCtx = null;
    // Pending prompt hand-off, captured by klbindpage instance.
    public static volatile Object pendRetry = null;
    public static volatile String pendEmail = null;
    public static volatile String pendAccount = null;

    static String normEmail(String e) {
        return e == null ? "" : e.trim().toLowerCase(java.util.Locale.ROOT);
    }
    /** Current account identity (AuthUser id, else username,
     *  else token hash). Empty when logged out/unreadable. */
    static String accountId() {
        try {
            Context ctx = appCtx;
            if (ctx == null) {
                Class<?> as = Class.forName(
                        "com.klmusic.app.data.AuthStore");
                Field f = as.getDeclaredField("appContext");
                f.setAccessible(true);
                ctx = (Context) f.get(null);
            }
            if (ctx == null) return "";
            Class<?> as = Class.forName("com.klmusic.app.data.AuthStore");
            Object inst = as.getField("INSTANCE").get(null);
            Object store = as.getMethod("get", Context.class)
                    .invoke(inst, ctx);
            Object user = store.getClass().getMethod("getCurrentUser")
                    .invoke(store);
            if (user != null) {
                Object id = user.getClass().getMethod("getId").invoke(user);
                if (id != null && id.toString().length() > 0)
                    return "id:" + id;
                Object un = user.getClass().getMethod("getUsername")
                        .invoke(user);
                if (un != null && un.toString().length() > 0)
                    return "un:" + un;
            }
            Object tok = store.getClass().getMethod("getToken")
                    .invoke(store);
            if (tok != null && tok.toString().length() > 0)
                return "tok:" + tok.toString().hashCode();
        } catch (Throwable ignored) {}
        return "";
    }

    public static void arm(String password, String email, String account) {
        armedPassword = password;
        armedEmail = normEmail(email);
        armedAccount = account == null ? "" : account;
        armedAtMs = System.currentTimeMillis();
    }
    /** Legacy unbound arm: no longer accepted by gate2/putPassword
     *  (binding is the point); kept only so old callers compile. */
    public static void arm(String password) {
        arm(password, null, null);
    }
    private static void clearArmed() {
        armedPassword = null;
        armedEmail = null;
        armedAccount = null;
        armedAtMs = 0L;
    }
    private static boolean armedFor(String email) {
        String p = armedPassword;
        if (p == null || p.length() == 0) return false;
        if (System.currentTimeMillis() - armedAtMs > ARM_TTL_MS) {
            clearArmed();
            return false;
        }
        if (!normEmail(email).equals(armedEmail)) return false;
        String acct = accountId();
        // Account must be readable and identical; an unreadable
        // account never consumes a bound password.
        return acct.length() > 0 && acct.equals(armedAccount);
    }

    /** One-shot, bound: returns password only for the exact
     *  email+account it was armed for, and clears it either way
     *  when a bind body is presented. */
    public static JSONObject putPassword(JSONObject body) {
        try {
            if (body != null) {
                String email = body.optString("email", "");
                String pw = armedFor(email) ? armedPassword : "";
                clearArmed();
                body.put("password", pw == null ? "" : pw);
            }
        } catch (Throwable ignored) {}
        return body;
    }

    /** Legacy entry (no email): read it from the retry handler's
     *  email state field if possible, else prompt unbound-email
     *  (page still binds to whatever email is then current --
     *  e70 now calls gate2 with the validated email). */
    public static boolean gate(Context ctx, Object retry) {
        return gate2(ctx, retry, emailOfRetry(retry));
    }
    private static String emailOfRetry(Object retry) {
        try {
            Field g = retry.getClass().getDeclaredField("g");
            g.setAccessible(true);
            Object state = g.get(retry);
            Object v = state.getClass().getMethod("getValue").invoke(state);
            return v == null ? "" : v.toString().trim();
        } catch (Throwable t) { return ""; }
    }

    /** Returns true if this click must abort (prompt shown);
     *  false if a password bound to this email+account is armed. */
    public static boolean gate2(final Context ctx, final Object retry,
                                final String email) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        if (armedFor(email)) return false;
        clearArmed();
        final Activity act = unwrap(ctx);
        if (act == null || act.isFinishing()) {
            try {
                Toast.makeText(ctx, "绑定邮箱需要输入原密码，请重试",
                        Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) {}
            return true;
        }
        if (!showing.compareAndSet(false, true)) return true;
        pendRetry = retry;
        pendEmail = normEmail(email);
        pendAccount = accountId();
        Runnable show = new Runnable() {
            public void run() {
                try {
                    Intent i = new Intent(act,
                            Class.forName("com.klmusic.app.klbindpage"));
                    act.startActivity(i);
                } catch (Throwable t) {
                    showing.set(false);
                    pendRetry = null;
                    Toast.makeText(act, "绑定邮箱需要输入原密码，请重试",
                            Toast.LENGTH_LONG).show();
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) show.run();
        else new Handler(Looper.getMainLooper()).post(show);
        return true;
    }

    public static void pageDone() {
        showing.set(false);
        pendRetry = null;
        pendEmail = null;
        pendAccount = null;
    }

    private static Activity unwrap(Context ctx) {
        Context c = ctx;
        while (c != null) {
            if (c instanceof Activity) return (Activity) c;
            if (c instanceof ContextWrapper) {
                Context base = ((ContextWrapper) c).getBaseContext();
                if (base == c) return null;
                c = base;
            } else {
                return null;
            }
        }
        return null;
    }

    /** Re-run the original bind click handler (e70.invoke()). */
    public static void reinvoke(final Object retry) {
        if (retry == null) return;
        Runnable r = new Runnable() {
            public void run() {
                try {
                    Method m = retry.getClass().getMethod("invoke");
                    m.setAccessible(true);
                    m.invoke(retry);
                } catch (Throwable ignored) {}
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else new Handler(Looper.getMainLooper()).post(r);
    }
}
