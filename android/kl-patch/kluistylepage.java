// Root package (like klresponsive/kllyrmenu): named
// packages cannot reference root-package kluistyle/
// kluibase, and the Compose tick (td1) is root too.
// Manifest registers the bare class name, same as
// the existing klchatreply receiver.

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Interface-style picker (job30 task83), opened from the
 *  COUI settings 外观 group 「界面风格」 row and from the
 *  KLUI shell rail. Two choices only: COUI (existing,
 *  default) and KLUI (new black landscape interface).
 *  Choosing KLUI persists the style and opens the shell
 *  in landscape; choosing COUI persists, restores the
 *  original UNSPECIFIED orientation behaviour and returns
 *  to the COUI interface. The page itself follows the
 *  current style's palette so it does not clash with
 *  whichever interface opened it. */
public class kluistylepage extends Activity {

    private boolean klui;
    private TextView couiCard;
    private TextView kluiCard;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        kluistyle.setActivity(this);
        klui = kluistyle.isKlui(this);
        // Picker follows the style that opened it: KLUI
        // picker is landscape like the shell; from COUI it
        // keeps COUI's original direction behaviour.
        kluistyle.applyOrientation(this);
        setContentView(buildRoot());
    }

    private int bg() { return klui ? kluibase.BG0 : 0xFFF2F3F5; }
    private int card() { return klui ? kluibase.SURFACE : 0xFFFFFFFF; }
    private int fg() { return klui ? kluibase.TEXT : 0xFF111111; }
    private int fg2() { return klui ? kluibase.TEXT2 : 0xFF666666; }

    private View buildRoot() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bg());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = kluibase.dp(this, 20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView back = kluibase.text(this, "‹ 返回", 15, fg2());
        back.setMinHeight(kluibase.dp(this, kluibase.ROW_H));
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        root.addView(back);

        TextView title = kluibase.text(this, "界面风格", 22, fg());
        title.setPadding(0, kluibase.dp(this, 4), 0,
                kluibase.dp(this, 4));
        root.addView(title);

        TextView sub = kluibase.text(this,
                "COUI 为现有界面；KLUI 为新的黑色横屏界面（播放/歌词/搜索/聊天先行，其余页面沿用 COUI）。切换后立即生效，重进应用保持选择。",
                13, fg2());
        sub.setPadding(0, 0, 0, kluibase.dp(this, 16));
        root.addView(sub);

        couiCard = optionCard("COUI",
                "现有界面，方向跟随原有行为（不强制横屏）。",
                !klui, new View.OnClickListener() {
                    public void onClick(View v) { choose(false); }
                });
        root.addView(couiCard);

        kluiCard = optionCard("KLUI（横屏）",
                "黑色横屏工作台：左轨导航 + 底部传输台，默认横屏。",
                klui, new View.OnClickListener() {
                    public void onClick(View v) { choose(true); }
                });
        LinearLayout.LayoutParams lp =
                (LinearLayout.LayoutParams) kluiCard.getLayoutParams();
        lp.topMargin = kluibase.dp(this, 12);
        root.addView(kluiCard);
        // Shared feather blur over the sliding area
        // (job54 task135): blur only, no white base,
        // transparent at the very top/bottom. The back
        // row and cards are inside the scroll content,
        // so no resident button sits under the band.
        FrameLayout host = new FrameLayout(this);
        host.setBackgroundColor(bg());
        host.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        klcouiui.addFeather(host, klui,
                getResources().getDisplayMetrics().density);
        return host;
    }

    private TextView optionCard(String name, String desc,
            boolean selected, View.OnClickListener click) {
        TextView t = kluibase.text(this,
                (selected ? "● " : "○ ") + name + "\n" + desc,
                15, fg());
        t.setLineSpacing(0, 1.35f);
        int pad = kluibase.dp(this, 16);
        t.setPadding(pad, pad, pad, pad);
        t.setMinHeight(kluibase.dp(this, 72));
        t.setGravity(Gravity.CENTER_VERTICAL);
        int stroke = selected
                ? (klui ? kluibase.ACCENT : 0xFF0A84FF)
                : (klui ? kluibase.LINE : 0xFFE3E5E8);
        t.setBackground(kluibase.rounded(card(), stroke,
                klui ? 8 : 16, this));
        t.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        t.setOnClickListener(click);
        return t;
    }

    private void choose(boolean toKlui) {
        String style = toKlui ? kluistyle.KLUI : kluistyle.COUI;
        boolean ok = kluistyle.set(this, style);
        if (!ok) {
            Toast.makeText(this, "界面风格保存失败，未切换",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (toKlui) {
            Toast.makeText(this, "已切换到 KLUI（横屏）",
                    Toast.LENGTH_SHORT).show();
            if (kluistyle.isShellOpen()) {
                // Opened from the shell: it is already
                // underneath, do not stack a second one.
                finish();
                return;
            }
            try {
                Intent i = new Intent();
                i.setClassName(this, "kluishell");
                startActivity(i);
            } catch (Throwable t) {
                Toast.makeText(this, "KLUI 外壳打开失败",
                        Toast.LENGTH_SHORT).show();
                return;
            }
            finish();
        } else {
            // Restore COUI's original direction behaviour
            // and finish the KLUI shell underneath too, so
            // choosing COUI lands straight on COUI instead
            // of back on the landscape shell.
            kluistyle.applyOrientation(this);
            Toast.makeText(this, "已切换到 COUI",
                    Toast.LENGTH_SHORT).show();
            kluistyle.finishShell();
            finish();
        }
    }
}
