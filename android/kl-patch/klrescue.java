import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.*;

public class klrescue extends Activity {
    TextView status;
    // Dark-theme adaptation (same palette as klemerg / the
    // adapted third-level pages). kltheme honours the
    // in-app 黑色 choice, not only system night.
    boolean dark;
    Handler h = new Handler(Looper.getMainLooper());
    void setStatus(final String s) { h.post(new Runnable() { public void run() { if (status != null) status.setText(s); } }); }

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { dark = kltheme.isDark(this); } catch (Throwable t) {}
        try { kltheme.applyWindow(this, dark); } catch (Throwable t) {}
        // Rescue box keeps its most-compatible minimal
        // UI (user exception): only the symmetric
        // page enter/exit transition is added, no
        // COUI components, rescue logic untouched.
        try { klcouimotion.enterTransition(this); } catch (Throwable t) {}
        try { setTitle("KL急救箱"); } catch (Throwable t) {}
        try { klguard.pageStarted(this, "rescue"); } catch (Throwable t) {}
        try { build(); } catch (Throwable t) {
            try {
                TextView tv = new TextView(this);
                tv.setText("\n\n\n\nKL急救箱\n\nKL急救箱用于在程序崩溃时使用。\n\n软件无法正常启动。请复制网址 chinakl.qzz.io 到浏览器粘贴打开，下载最新版覆盖安装；如果已经是最新版，请等待管理员修复。\n错误：" + t);
                tv.setTextSize(18); tv.setPadding(48, 240, 48, 48);
                tv.setBackgroundColor(dark ? 0xFF121214 : 0xFFF2F3F5);
                tv.setTextColor(dark ? 0xFFFFFFFF : 0xFF1A1A1A);
                setContentView(tv);
            } catch (Throwable ignored) {}
        }
    }
    void build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 240, 48, 48);
        root.setBackgroundColor(dark ? 0xFF121214 : 0xFFF2F3F5);
        TextView title = new TextView(this);
        title.setText("\n\n\n\nKL急救箱");
        title.setTextSize(24);
        title.setTextColor(dark ? 0xFFFFFFFF : 0xFF1A1A1A);
        root.addView(title);
        status = new TextView(this);
        status.setTextSize(16);
        status.setTextColor(dark ? 0xFFC8C8C8 : 0xFF333333);
        status.setText("KL急救箱用于在程序崩溃时使用。\n\n软件连续崩溃、无法正常启动时，点击下方按钮复制下载网址，再到浏览器粘贴打开，下载最新版覆盖安装，恢复使用。\n\n如果已经是最新版、覆盖安装后仍然崩溃，请等待管理员修复后再更新。\n\n下载网址：chinakl.qzz.io");
        root.addView(status);
        Button btn = new Button(this);
        btn.setText("复制下载网址");
        btn.setTextColor(dark ? 0xFFFFFFFF : 0xFF1A1A1A);
        btn.setBackgroundColor(dark ? 0xFF1C1C20 : 0xFFFFFFFF);
        root.addView(btn);
        Button bTry = new Button(this);
        bTry.setText("尝试正常启动");
        bTry.setTextColor(dark ? 0xFFFFFFFF : 0xFF1A1A1A);
        bTry.setBackgroundColor(dark ? 0xFF1C1C20 : 0xFFFFFFFF);
        root.addView(bTry);
        setContentView(root);
        final Activity self = this;
        btn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            try {
                ClipboardManager cm = (ClipboardManager) self.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm == null) throw new IllegalStateException("no clipboard");
                cm.setPrimaryClip(ClipData.newPlainText("KL急救箱", "chinakl.qzz.io"));
                klguard.clearPending(self);
                Toast.makeText(self, "已复制 chinakl.qzz.io，请到浏览器粘贴打开下载", Toast.LENGTH_LONG).show();
                setStatus("已复制 chinakl.qzz.io，请到浏览器粘贴打开下载最新版覆盖安装。");
            } catch (Throwable t) {
                Toast.makeText(self, "复制失败，请手动输入 chinakl.qzz.io", Toast.LENGTH_LONG).show();
            }
        }});
        bTry.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            klguard.reset(self);
            try {
                android.content.Intent i = new android.content.Intent(self,
                    Class.forName("com.klmusic.app.MainActivity"));
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                    | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                self.startActivity(i);
            } catch (Throwable t) {}
            self.finish();
            try { klcouimotion.exitTransition(self); }
            catch (Throwable t) {}
        }});
    }
    protected void onDestroy() {
        if (isFinishing()) klguard.pageExited(this);
        super.onDestroy();
    }
}
