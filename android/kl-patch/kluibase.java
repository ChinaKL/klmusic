import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** KLUI shared theme + landscape layout primitives
 *  (job30 task83). Colours and metrics come from the
 *  KLUI design spec (~/workspace/klmusic/KLUI定版/
 *  KLUI定版方案.md §5/§6/§7): pure-black matte surfaces,
 *  hairline dividers, small radii (6/8/10dp), one mint
 *  accent reserved for playing/selected/primary, no blur
 *  or frosted material -- deliberately unlike COUI's
 *  light grouped cards, large radii and floating capsule.
 *  Page workers build on these helpers so the four core
 *  pages share one visual system; they must not hardcode
 *  a second palette. */
public final class kluibase {
    private kluibase() {}

    // §5 palette
    public static final int BG0 = 0xFF050607;        // page
    public static final int BG1 = 0xFF0B0D0F;        // rail/transport
    public static final int SURFACE = 0xFF121518;    // card/input
    public static final int SURFACE2 = 0xFF1A1E22;   // selected/menu
    public static final int SURFACE3 = 0xFF23282E;   // placeholder/track
    public static final int LINE = 0xFF2A3036;       // hairline
    public static final int TEXT = 0xFFF2F4F3;
    public static final int TEXT2 = 0xFFB8BFC4;
    public static final int TEXT3 = 0xFF8A939B;
    public static final int ACCENT = 0xFF2CE8A6;
    public static final int ACCENT_DIM = 0xFF0E3D2E;
    public static final int ON_ACCENT = 0xFF032117;
    public static final int INFO = 0xFF5EA8FF;
    public static final int WARNING = 0xFFFFB224;
    public static final int ERROR = 0xFFFF5C5C;
    public static final int DISABLED = 0xFF5C656D;

    // §6/§7 metrics (dp)
    public static final int RAIL_W = 72;
    public static final int RAIL_W_NARROW = 60;   // S tier <800dp
    public static final int TRANSPORT_H = 64;
    public static final int TRANSPORT_H_SHORT = 56; // height<360
    public static final int TOPBAR_H = 60;
    public static final int ROW_H = 44;
    public static final int PAGE_PAD = 24;
    public static final int PAGE_PAD_NARROW = 16;

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    /** Window width tier per §7: 0=S(640-799) 1=M(800-1023)
     *  2=L(>=1024). Portrait/narrower than S also returns
     *  0; the shell is landscape by default so this is a
     *  degrade path, not the norm. */
    public static int tier(float widthDp) {
        if (widthDp >= 1024f) return 2;
        if (widthDp >= 800f) return 1;
        return 0;
    }

    public static GradientDrawable rounded(int fill,
            int stroke, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1)), stroke);
        return g;
    }

    public static TextView text(Context c, String s,
            float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Primary button: accent fill, dark label, 44dp tall,
     *  radius 8 (§6). */
    public static TextView primaryButton(Context c,
            String s, View.OnClickListener click) {
        TextView b = text(c, s, 14, ON_ACCENT);
        b.setGravity(Gravity.CENTER);
        b.setBackground(rounded(ACCENT, 0, 8, c));
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        b.setMinHeight(dp(c, ROW_H));
        if (click != null) b.setOnClickListener(click);
        return b;
    }

    /** Secondary button: surface2 fill, light label. */
    public static TextView secondaryButton(Context c,
            String s, View.OnClickListener click) {
        TextView b = text(c, s, 14, TEXT);
        b.setGravity(Gravity.CENTER);
        b.setBackground(rounded(SURFACE2, LINE, 8, c));
        b.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        b.setMinHeight(dp(c, ROW_H));
        if (click != null) b.setOnClickListener(click);
        return b;
    }

    /** 1dp hairline divider, horizontal. */
    public static View hairline(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(c, 1))));
        return v;
    }

    /** Vertical hairline for rail/content separation. */
    public static View hairlineV(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                Math.max(1, dp(c, 1)),
                LinearLayout.LayoutParams.MATCH_PARENT));
        return v;
    }
}
