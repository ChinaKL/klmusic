// NOTE: no package decl on purpose -- compiled in root package
// (needs bp/klcompose/klcoubtn root classes), smali descriptor
// renamed to com.klmusic.app.kloffset at injection (patch_3003).

import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.reflect.Method;

/** Lyric offset page: -1.0..+1.0s in 0.1s steps (21 positions).
 *  3.0.3 item 20: the hand-drawn Canvas BarView + native
 *  Button/TextView with hard-coded light colours are retired.
 *  The bar is the real COUI Slider (A版: native COUI component +
 *  its built-in press/drag motion; material凝光 where the
 *  component supports it) and reset/done are real COUI
 *  DialogButtons, hosted in klcompose (ComposeView) under this
 *  bp (ComponentActivity), same proven call shapes as
 *  klnoticebottom (DialogButton) and gh1 (Slider). Title/value/
 *  scale labels are plain TextViews with explicit dark-mode
 *  colours (no COUI Text state lambda is proven for a live
 *  value here; the value label updates from the slider
 *  callback). Dragging snaps to 0.1s segments and saves per rid
 *  via kllyrics immediately; reset returns to 0.
 *  Item 25: every save bumps kllyrmenu's offset tick so the
 *  lyrics-menu header (offsetLabel) is not stale on return. */
public final class kloffset extends bp {
    private int seg = 10; // 0..20, 10 = 0.0s
    private TextView valueTv;
    private vd1 sliderState; // Float 0..1, read by klcouslider

    private Object lyricsCall(String name, Class<?>[] sig, Object[] args) {
        try {
            Class<?> c = Class.forName("com.klmusic.app.data.kllyrics");
            Method m = c.getMethod(name, sig);
            m.setAccessible(true);
            return m.invoke(null, args);
        } catch (Throwable t) { return null; }
    }
    private long currentMs() {
        Object r = lyricsCall("currentOffsetMs", new Class<?>[0], new Object[0]);
        return r instanceof Number ? ((Number) r).longValue() : 0L;
    }
    private void bumpMenuTick() {
        try {
            Class<?> c = Class.forName("kllyrmenu");
            Method m = c.getMethod("bumpOffsetTick");
            m.setAccessible(true);
            m.invoke(null);
        } catch (Throwable ignored) {}
    }
    private void applySeg(int s, boolean toast) {
        if (s < 0) s = 0;
        if (s > 20) s = 20;
        seg = s;
        long target = (s - 10) * 100L;
        long delta = target - currentMs();
        if (delta != 0) {
            lyricsCall("adjustOffsetMs", new Class<?>[]{long.class},
                    new Object[]{Long.valueOf(delta)});
            bumpMenuTick(); // item 25
        }
        double sec = target / 1000.0;
        if (valueTv != null)
            valueTv.setText("歌词偏移 " + (sec >= 0 ? "+" : "") + sec + " 秒");
        if (sliderState != null)
            sliderState.setValue(Float.valueOf(s / 20f));
        if (toast) Toast.makeText(this,
                "歌词偏移 " + (sec >= 0 ? "+" : "") + sec + " 秒，重进歌词页生效",
                Toast.LENGTH_SHORT).show();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final boolean dark = com.klmusic.app.kltheme.isDark(this);
        com.klmusic.app.kltheme.applyWindow(this, dark);
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(dark ? Color.rgb(18, 18, 20)
                                     : Color.rgb(242, 243, 245));
        int pad = (int) (24 * dp);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView title = new TextView(this);
        title.setText("歌词偏移");
        title.setTextSize(20);
        title.setTextColor(dark ? Color.WHITE : Color.rgb(20, 20, 20));
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        valueTv = new TextView(this);
        valueTv.setTextSize(16);
        valueTv.setTextColor(Color.rgb(10, 132, 255));
        valueTv.setGravity(Gravity.CENTER);
        valueTv.setPadding(0, pad / 2, 0, 0);
        root.addView(valueTv);

        long ms = currentMs();
        seg = (int) Math.round(ms / 100.0) + 10;
        if (seg < 0) seg = 0;
        if (seg > 20) seg = 20;
        sliderState = cw.V(Float.valueOf(seg / 20f));
        klcompose slider = new klcompose(this);
        slider.setParentCompositionContext(null);
        slider.setContent(new klcouslider(sliderState, new pe0() {
            public Object invoke(Object o) {
                float v = o instanceof Number
                        ? ((Number) o).floatValue() : seg / 20f;
                applySeg(Math.round(v * 20f), false);
                return tf2.a;
            }
        }, new ee0() {
            public Object invoke() {
                applySeg(seg, true);
                return tf2.a;
            }
        }, dark));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (int) (72 * dp));
        root.addView(slider, sp);

        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.HORIZONTAL);
        String[] ls = {"-1.0秒", "0", "+1.0秒"};
        for (int i = 0; i < 3; i++) {
            TextView t = new TextView(this);
            t.setText(ls[i]);
            t.setTextSize(13);
            t.setTextColor(dark ? Color.rgb(170, 170, 170)
                                : Color.rgb(120, 120, 120));
            t.setGravity(i == 0 ? Gravity.START
                    : i == 1 ? Gravity.CENTER : Gravity.END);
            labels.addView(t, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(labels);

        klcompose reset = new klcompose(this);
        reset.setParentCompositionContext(null);
        reset.setContent(new klcoubtn("重置偏移", false, dark, new ee0() {
            public Object invoke() { applySeg(10, true); return tf2.a; }
        }));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.topMargin = pad;
        root.addView(reset, rp);

        klcompose done = new klcompose(this);
        done.setParentCompositionContext(null);
        done.setContent(new klcoubtn("完成", true, dark, new ee0() {
            public Object invoke() { finish(); return tf2.a; }
        }));
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dp2.topMargin = (int) (12 * dp);
        root.addView(done, dp2);

        setContentView(root);
        applySeg(seg, false);
    }
}
