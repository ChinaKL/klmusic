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
import android.widget.TextView;
import java.lang.reflect.Method;

/** KLUI landscape shell (job30 task83): left rail
 *  navigation + content mount + bottom transport mount.
 *
 *  Layout follows the KLUI spec (KLUI定版方案 §3/§4/§7):
 *  72dp left rail (60dp on the S tier), content area,
 *  64dp full-width transport bar at the bottom (56dp when
 *  height < 360dp). Pure-black matte, hairlines, mint
 *  accent for the selected rail item -- no COUI capsule,
 *  blur or grouped cards.
 *
 *  Core routes playback/lyrics/search/chat are mounted
 *  from the page workers' classes (kluiplayback /
 *  kluilyrics / kluisearch / kluichat, root package,
 *  public static View createView(Activity)). Playback may
 *  also supply createTransport(Activity) for the bottom
 *  mount. A missing page shows an honest not-wired
 *  placeholder with a fallback to the existing COUI page
 *  (chat -> klchatpagehost, others -> back to COUI main);
 *  non-core pages (settings/audio/model/notice/...) are
 *  not rebuilt this round and keep using COUI.
 *
 *  Orientation: KLUI defaults to sensor landscape via
 *  kluistyle.applyOrientation. Returning to COUI restores
 *  UNSPECIFIED on MainActivity (its original behaviour);
 *  this shell never forces landscape on COUI. */
public class kluishell extends Activity {

    private FrameLayout contentMount;
    private FrameLayout transportMount;
    private LinearLayout rail;
    private String route = kluistyle.ROUTE_PLAYBACK;
    private View currentPage;
    private final java.util.Map<String, TextView> railItems =
            new java.util.HashMap<String, TextView>();

    /** Content mount for page workers that need it. */
    public FrameLayout contentMount() { return contentMount; }

    /** Bottom transport mount (playback worker). */
    public FrameLayout transportMount() { return transportMount; }

    public String currentRoute() { return route; }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        kluistyle.setActivity(this);
        kluistyle.applyOrientation(this);
        if (saved != null) {
            String r = saved.getString("klui_route");
            if (r != null && kluistyle.pageClass(r) != null)
                route = r;
        }
        setContentView(buildRoot());
        showRoute(route);
        mountTransport();
        kluistyle.registerShell(this);
        kluiwire.attach(this);
    }

    @Override
    protected void onDestroy() {
        kluiwire.detach(this);
        kluistyle.unregisterShell(this);
        super.onDestroy();
    }

    /** Back goes to the current page first (chat sub-page
     *  back to list, search drops keyboard/focus); only
     *  when the page does not handle it does the shell
     *  itself finish back to COUI. */
    @Override
    public void onBackPressed() {
        View page = currentPage;
        if (page != null) {
            try {
                Object r = page.getClass()
                        .getMethod("handleBack").invoke(page);
                if (Boolean.TRUE.equals(r)) return;
            } catch (Throwable ignored) {}
        }
        super.onBackPressed();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("klui_route", route);
    }

    @Override
    public void onConfigurationChanged(
            android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        // Rebuild chrome for the new tier; page views are
        // re-mounted for the same route. Playback itself
        // lives in the service, not in these views.
        setContentView(buildRoot());
        showRoute(route);
        mountTransport();
    }

    private float widthDp() {
        return getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density;
    }

    private float heightDp() {
        return getResources().getDisplayMetrics().heightPixels
                / getResources().getDisplayMetrics().density;
    }

    private View buildRoot() {
        int tier = kluibase.tier(widthDp());
        int railW = tier == 0 ? kluibase.RAIL_W_NARROW
                : kluibase.RAIL_W;
        int transportH = heightDp() < 360f
                ? kluibase.TRANSPORT_H_SHORT
                : kluibase.TRANSPORT_H;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(kluibase.BG0);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        rail = buildRail(railW, tier);
        body.addView(rail);
        body.addView(kluibase.hairlineV(this));

        contentMount = new FrameLayout(this);
        contentMount.setBackgroundColor(kluibase.BG0);
        contentMount.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        body.addView(contentMount);
        root.addView(body);

        root.addView(kluibase.hairline(this));
        transportMount = new FrameLayout(this);
        transportMount.setBackgroundColor(kluibase.BG1);
        transportMount.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                kluibase.dp(this, transportH)));
        root.addView(transportMount);
        return root;
    }

    private LinearLayout buildRail(int railW, int tier) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setBackgroundColor(kluibase.BG1);
        r.setLayoutParams(new LinearLayout.LayoutParams(
                kluibase.dp(this, railW),
                LinearLayout.LayoutParams.MATCH_PARENT));
        r.setPadding(kluibase.dp(this, 8), kluibase.dp(this, 12),
                kluibase.dp(this, 8), kluibase.dp(this, 12));

        TextView logo = kluibase.text(this, "KL", 18,
                kluibase.ACCENT);
        logo.setGravity(Gravity.CENTER);
        logo.setPadding(0, 0, 0, kluibase.dp(this, 12));
        r.addView(logo);

        railItems.clear();
        addRailItem(r, kluistyle.ROUTE_PLAYBACK, "播放");
        addRailItem(r, kluistyle.ROUTE_LYRICS, "歌词");
        addRailItem(r, kluistyle.ROUTE_SEARCH, "搜索");
        addRailItem(r, kluistyle.ROUTE_CHAT, "聊天");

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        r.addView(spacer);

        // Non-core pages stay COUI this round (reach them
        // via the COUI rail item below); this entry only
        // opens the style picker, so it is labelled
        // 界面风格, not 设置.
        TextView settings = railButton("界面风格");
        settings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    Intent i = new Intent();
                    i.setClassName(kluishell.this,
                            "kluistylepage");
                    startActivity(i);
                } catch (Throwable ignored) {}
            }
        });
        r.addView(settings);

        TextView back = railButton("COUI");
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { backToCoui(); }
        });
        r.addView(back);
        return r;
    }

    private TextView railButton(String label) {
        TextView b = kluibase.text(this, label, 13,
                kluibase.TEXT3);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(kluibase.dp(this, kluibase.ROW_H));
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = kluibase.dp(this, 4);
        b.setLayoutParams(lp);
        return b;
    }

    private void addRailItem(LinearLayout r,
            final String routeKey, String label) {
        TextView b = railButton(label);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showRoute(routeKey); }
        });
        railItems.put(routeKey, b);
        r.addView(b);
    }

    private void paintRail() {
        for (java.util.Map.Entry<String, TextView> e
                : railItems.entrySet()) {
            boolean sel = e.getKey().equals(route);
            TextView b = e.getValue();
            b.setTextColor(sel ? kluibase.ACCENT
                    : kluibase.TEXT3);
            b.setBackground(sel
                    ? kluibase.rounded(kluibase.SURFACE2, 0, 8, this)
                    : null);
        }
    }

    /** Switch the content mount to a core route. */
    public void showRoute(final String routeKey) {
        if (kluistyle.pageClass(routeKey) == null) return;
        route = routeKey;
        paintRail();
        contentMount.removeAllViews();
        View page = createPageView(routeKey);
        currentPage = page;
        if (page != null) {
            contentMount.addView(page, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        } else {
            contentMount.addView(notWiredView(routeKey));
        }
    }

    private View createPageView(String routeKey) {
        // Page workers agreed root-package class names;
        // some slices rename smali to com.klmusic.app.*
        // at injection (klchatpage convention), so try
        // both spellings of the same agreed name.
        String base = kluistyle.pageClass(routeKey);
        String[] names = {base, "com.klmusic.app." + base};
        for (String name : names) {
            try {
                Class<?> c = Class.forName(name);
                Method m = c.getMethod("createView",
                        Activity.class);
                Object v = m.invoke(null, this);
                if (v instanceof View) return (View) v;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private void mountTransport() {
        transportMount.removeAllViews();
        try {
            Class<?> c;
            try {
                c = Class.forName("kluiplayback");
            } catch (Throwable t) {
                c = Class.forName(
                        "com.klmusic.app.kluiplayback");
            }
            Method m = c.getMethod("createTransport",
                    Activity.class);
            Object v = m.invoke(null, this);
            if (v instanceof View) {
                transportMount.addView((View) v,
                        new FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT));
                return;
            }
        } catch (Throwable ignored) {}
        // Honest empty transport until the playback worker
        // supplies one; playback control stays in COUI.
        TextView hint = kluibase.text(this,
                "KLUI 传输台待播放页接入", 12, kluibase.TEXT3);
        hint.setGravity(Gravity.CENTER);
        transportMount.addView(hint, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private View notWiredView(final String routeKey) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int pad = kluibase.dp(this, kluibase.PAGE_PAD);
        box.setPadding(pad, pad, pad, pad);

        String name = kluistyle.ROUTE_PLAYBACK.equals(routeKey)
                ? "播放" : kluistyle.ROUTE_LYRICS.equals(routeKey)
                ? "歌词" : kluistyle.ROUTE_SEARCH.equals(routeKey)
                ? "搜索" : "聊天";
        TextView title = kluibase.text(this,
                name + "页（KLUI）尚未接入", 18, kluibase.TEXT);
        title.setGravity(Gravity.CENTER);
        box.addView(title);

        TextView sub = kluibase.text(this,
                "该页由页面工人交付后在此挂载；现在可回退到现有 COUI 界面使用。",
                13, kluibase.TEXT2);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, kluibase.dp(this, 8), 0,
                kluibase.dp(this, 16));
        box.addView(sub);

        final String fallback =
                kluistyle.fallbackActivity(routeKey);
        TextView btn = kluibase.primaryButton(this,
                fallback != null ? "打开现有" + name + "页"
                        : "回 COUI 使用" + name,
                new View.OnClickListener() {
                    public void onClick(View v) {
                        if (fallback != null) {
                            try {
                                Intent i = new Intent();
                                i.setClassName(kluishell.this,
                                        fallback);
                                startActivity(i);
                                return;
                            } catch (Throwable ignored) {}
                        }
                        backToCoui();
                    }
                });
        box.addView(btn);
        return box;
    }

    /** Leave KLUI shell back to COUI main. Style choice is
     *  unchanged (still KLUI until switched in settings);
     *  MainActivity orientation is untouched by the shell,
     *  so COUI keeps its original direction behaviour. */
    public void backToCoui() {
        finish();
    }
}
