import android.content.Context;

/** Click handler for the round "!" help button (ee0). */
public final class klmailhelpclick implements ee0 {
    private final Context ctx;
    public klmailhelpclick(Context ctx) { this.ctx = ctx; }
    public Object invoke() {
        klmailhelp.open(ctx);
        return tf2.a;
    }
}
