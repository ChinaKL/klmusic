// ============================================================
// 作废源码，禁止编译注入（3.0.2 清单11，见 src260/SOURCE-DRIFT.md）
// 这是旧原生 Activity 版公告页，X-App-Key 还是占位符 __APP_KEY__。
// 现树 com.klmusic.app.klnotice 是手写 COUI 页（.super Lbp; +
// klnoticeroot/klnoticepage 等无 Java 源的 smali 类）。编译注入
// 本文件会回退公告页且公告拉取必失败。保留仅作历史参考。
// 羽化漂移登记（job54 task135 整改）：现树 klnotice.smali
// 调用 klcouiui.addFeather，本作废源码没有——已知漂移，
// 见 src260/SOURCE-DRIFT.md，禁止重注入同步。
// ============================================================
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;

public class klnotice extends Activity {
    Handler h = new Handler(Looper.getMainLooper());
    LinearLayout btnBox;
    TextView statusTv, titleTv, bodyTv;
    JSONObject notice;
    boolean dark;
    // Soft-fix A (leaks): fetch generation + destroyed flag so a
    // late response cannot render into a finished activity, and
    // onDestroy drops queued handler work.
    volatile boolean destroyed = false;
    int fetchGen = 0;

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    TextView tv(String s, float size, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.25f);
        return t;
    }
    LinearLayout.LayoutParams lp(int w, int hh, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, hh);
        p.setMargins(0, dp(top), 0, 0); return p;
    }

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("公告");
        dark = (getResources().getConfiguration().uiMode & 0x30) == 0x20;
        int bg = dark ? 0xFF141416 : 0xFFF2F3F5;
        int card = dark ? 0xFF1F1F22 : 0xFFFFFFFF;
        int fg = dark ? 0xFFF2F2F2 : 0xFF1A1A1A;
        int sub = dark ? 0xFF9A9AA0 : 0xFF8A8A8E;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        // 顶部留足状态栏+标题间距，避免贴顶不可读
        root.setPadding(dp(16), dp(72), dp(16), dp(32));

        TextView back = tv("‹ 返回", 17, false, 0xFF0A84FF);
        back.setPadding(0, dp(8), dp(16), dp(8));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        root.addView(back, lp(-2, -2, 0));
        root.addView(tv("公告", 32, true, fg), lp(-1, -2, 8));

        LinearLayout cardBox = new LinearLayout(this);
        cardBox.setOrientation(LinearLayout.VERTICAL);
        cardBox.setBackground(round(card, 16));
        cardBox.setPadding(dp(18), dp(18), dp(18), dp(18));
        statusTv = tv("正在加载公告…", 16, false, sub);
        cardBox.addView(statusTv, lp(-1, -2, 0));
        titleTv = tv("", 20, true, fg);
        titleTv.setVisibility(View.GONE);
        cardBox.addView(titleTv, lp(-1, -2, 4));
        bodyTv = tv("", 16, false, fg);
        bodyTv.setVisibility(View.GONE);
        cardBox.addView(bodyTv, lp(-1, -2, 12));
        root.addView(cardBox, lp(-1, -2, 16));

        btnBox = new LinearLayout(this);
        btnBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(btnBox, lp(-1, -2, 16));

        scroll.addView(root);
        setContentView(scroll);
        final int gen = ++fetchGen;
        new Thread(new Runnable() { public void run() { fetch(gen); } }).start();
    }

    protected void onDestroy() {
        destroyed = true;
        fetchGen++;
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    void fetch(final int gen) {
        JSONObject result = null;
        HttpURLConnection c = null;
        InputStream in = null;
        try {
            c = (HttpURLConnection) new URL(
                "https://klmusic.go.altare.global/api/notice").openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(10000);
            c.setRequestProperty("X-App-Key", "__APP_KEY__");
            if (c.getResponseCode() != 200) throw new java.io.IOException(
                "HTTP " + c.getResponseCode());
            in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096]; int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 1048576) throw new java.io.IOException(
                    "notice too large");
            }
            JSONObject root = new JSONObject(out.toString("UTF-8"));
            if (root.optBoolean("ok")) result = root.optJSONObject("notice");
        } catch (Throwable t) { result = null; }
        finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
            if (c != null) c.disconnect();
        }
        if (destroyed || gen != fetchGen) return;
        notice = result;
        h.post(new Runnable() { public void run() {
            if (destroyed || isFinishing() || gen != fetchGen) return;
            render();
        } });
    }

    void addBtn(String label, final JSONObject btn, boolean primary) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextSize(17);
        b.setTextColor(primary ? 0xFFFFFFFF : (dark ? 0xFFF2F2F2 : 0xFF1A1A1A));
        b.setBackground(round(primary ? 0xFF0A84FF : (dark ? 0xFF1F1F22 : 0xFFFFFFFF), 14));
        b.setGravity(Gravity.CENTER);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { onBtn(btn); }
        });
        btnBox.addView(b, lp(-1, dp(52), 10));
    }

    void render() {
        btnBox.removeAllViews(); // re-render must not stack buttons
        if (notice == null) { statusTv.setText("暂无公告"); return; }
        statusTv.setVisibility(View.GONE);
        titleTv.setText(notice.optString("title"));
        titleTv.setVisibility(View.VISIBLE);
        bodyTv.setText(notice.optString("content"));
        bodyTv.setVisibility(View.VISIBLE);
        JSONArray arr = notice.optJSONArray("buttons");
        int count = 0;
        if (arr != null) {
            for (int i = 0; i < arr.length() && count < 3; i++) {
                JSONObject btn = arr.optJSONObject(i);
                if (btn == null) continue;
                addBtn(btn.optString("label"), btn, count == 0);
                count++;
            }
        }
        if (notice.optBoolean("showClose") || count == 0) {
            String label = notice.optString("closeLabel");
            if (label.length() == 0) label = "关闭";
            addBtn(label, null, count == 0);
        }
    }

    void markShown() {
        try {
            SharedPreferences sp = getSharedPreferences("klmusic_notice", 0);
            sp.edit().putInt("shown_id", notice == null ? 0 : notice.optInt("id")).apply();
        } catch (Throwable t) {}
    }
    boolean openUri(String u) {
        try {
            Intent i = new Intent("android.intent.action.VIEW", Uri.parse(u));
            i.addFlags(0x10000000);
            startActivity(i); return true;
        } catch (Throwable t) { return false; }
    }
    void onBtn(JSONObject btn) {
        if (btn != null) {
            String action = btn.optString("action");
            String value = btn.optString("value").trim();
            if ("browser".equals(action) && value.length() > 0) {
                openUri(value);
            } else if ("uri".equals(action) && value.length() > 0) {
                String digits = value.replaceAll("[^0-9]", "");
                String target = value;
                if (digits.length() >= 5 && digits.length() < 13
                        && digits.length() == value.length())
                    target = "mqqwpa://im/chat?chat_type=wpa&uin=" + digits
                        + "&version=1&src_type=web";
                if (!openUri(target) && !value.toLowerCase().startsWith("http"))
                    Toast.makeText(this, "没有找到能打开该链接的应用", 0).show();
            }
        }
        markShown();
        finish();
    }
}
