// NOTE: no package decl on purpose -- compiled in root
// package, smali descriptor renamed to
// com.klmusic.app.klchatadminpage at injection (same as
// klchatpage). Compile stubs: klchatbtn, klchatdlg,
// klchatinput.
//
// Hot-loaded management page (3.0.38). This class is a
// generic renderer only: it contains no management
// labels, sections, presets or endpoint paths. The
// title, every section/button/field/chip/list and every
// action (method/path/body template) arrive in the
// server config that klchat fetches encrypted and
// decrypts in memory. Without a config the page is
// blank apart from the decoy line, so decompiling or
// capturing traffic reveals nothing of the surface.
//
// Config schema (all strings server-supplied):
// { entryLabel, entryValue, title, subtitle,
//   sections: [ { title, description, items: [
//     {type:"text", text},
//     {type:"field", key, label, placeholder, initial},
//     {type:"presets", key, label,
//        options:[{label, value}]},
//     {type:"toggle", key, label, initial,
//        onText, offText, action},
//     {type:"button", label, primary, action},
//     {type:"list", source:{method,path,itemsKey},
//        emptyText,
//        item:{title, subtitle, body,
//              actions:[{label, primary, action}]}},
//     {type:"divider"} ] } ] }
// action = { method, path, body, confirm:{title, body,
//   confirmLabel, cancelLabel}, successText,
//   refresh, refreshConfig }
// Templates in path/body/title/etc:
//   {{field:key}} {{field:key|number}}
//   {{preset:key}} {{toggle:key}} {{item:field}}
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

public final class klchatadminpage extends bp {
    private boolean dark;
    private float dp;
    private FrameLayout root;
    private LinearLayout main;
    private klcompose dialogOverlay;
    private boolean destroyed = false;
    private JSONObject config;
    private final Map<String, vd1> fields =
            new HashMap<String, vd1>();
    private final Map<String, Object> presets =
            new HashMap<String, Object>();
    private final Map<String, Boolean> toggles =
            new HashMap<String, Boolean>();
    // 3.0.40: typing must never be interrupted by a
    // refresh. Field text lives in vd1 states (kept
    // across renders), preset/toggle taps update only
    // their own buttons in place, config re-fetch only
    // re-renders when the config actually changed and
    // no field has text, and any full render restores
    // the scroll position.
    private ScrollView scrollView;
    private int dialogGen = 0;
    // Collapsed section keys (title#index) survive
    // config re-renders within this page instance.
    private final java.util.Set<String>
            collapsedSections =
            new java.util.HashSet<String>();
    // 3.0.44 realtime config: server configVersion
    // change (admin changed chat config in backend)
    // re-fetches and re-renders here automatically,
    // unless the admin is mid-typing in a field.
    private final Runnable configListener = new Runnable() {
        public void run() {
            if (destroyed) return;
            klchat.refreshAdminConfig(new klchat.Cb() {
                public void onOk(JSONObject r) {
                    if (destroyed) return;
                    JSONObject fresh =
                            klchat.cachedAdminConfig();
                    boolean changed = (config == null)
                            != (fresh == null)
                            || (config != null && fresh != null
                                && !config.toString().equals(
                                        fresh.toString()));
                    config = fresh;
                    if (changed && !anyFieldHasText())
                        render();
                }
                public void onErr(String msg) {}
            });
        }
    };
    private final Map<String, java.util.List<Object[]>>
            presetChips =
            new HashMap<String, java.util.List<Object[]>>();

    private int bgColor() {
        return dark ? Color.rgb(18, 18, 20)
                    : Color.rgb(242, 243, 245);
    }
    private int cardColor() {
        return dark ? Color.rgb(28, 28, 32) : Color.WHITE;
    }
    private int titleColor() {
        return dark ? Color.WHITE : Color.rgb(20, 20, 20);
    }
    private int bodyColor() {
        return dark ? Color.rgb(200, 200, 200)
                    : Color.rgb(60, 60, 60);
    }
    private int subColor() {
        return dark ? Color.rgb(150, 150, 155)
                    : Color.rgb(130, 130, 135);
    }
    private int dpI(float v) { return (int) (v * dp); }
    private GradientDrawable rounded(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(r * dp);
        g.setColor(color);
        return g;
    }
    private TextView text(String s, float size, int color,
            boolean bold) {
        TextView v = new TextView(this);
        v.setText(s == null ? "" : s);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(
                android.graphics.Typeface.DEFAULT_BOLD);
        return v;
    }
    private void toast(String s) {
        if (s != null && s.length() > 0)
            Toast.makeText(this, s, Toast.LENGTH_SHORT)
                    .show();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        dark = com.klmusic.app.kltheme.isDark(this);
        com.klmusic.app.kltheme.applyWindow(this, dark);
        dp = getResources().getDisplayMetrics().density;
        try {
            getWindow().setSoftInputMode(android.view
                    .WindowManager.LayoutParams
                    .SOFT_INPUT_ADJUST_RESIZE);
        } catch (Throwable ignored) {}
        root = new FrameLayout(this);
        root.setBackgroundColor(bgColor());
        main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        int pad = dpI(16);
        main.setPadding(pad, pad, pad, pad);
        FrameLayout.LayoutParams mainLp =
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        // Full-ratio: content capped/centred on
        // foldable/tablet/landscape via the shared
        // responsive layer; phones unchanged (16dp).
        float extraSide = Math.max(0f,
                (klresponsive.windowW()
                        - klresponsive
                                .contentMaxWidthDp()
                        - 32f) / 2f);
        mainLp.leftMargin = dpI(extraSide);
        mainLp.rightMargin = dpI(extraSide);
        root.addView(main, mainLp);
        dialogOverlay = new klcompose(this);
        dialogOverlay.setParentCompositionContext(null);
        dialogOverlay.setVisibility(View.GONE);
        klcouiui.addFeather(root, dark, dp);
        root.addView(dialogOverlay,
                new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        klcouimotion.enterTransition(this);
        klchat.addConfigListener(configListener);
        klchat.applyImeInsets(this, root, main, pad, null);
        config = klchat.cachedAdminConfig();
        render();
        // Always re-fetch fresh: config may have rotated
        // since the settings-row probe.
        klchat.refreshAdminConfig(new klchat.Cb() {
            public void onOk(JSONObject r) {
                if (destroyed) return;
                JSONObject fresh =
                        klchat.cachedAdminConfig();
                boolean changed = (config == null)
                        != (fresh == null)
                        || (config != null && fresh != null
                            && !config.toString().equals(
                                    fresh.toString()));
                config = fresh;
                // Never rebuild the page under the
                // user's fingers: if they already typed
                // something, keep this render and apply
                // the new config on next entry/refresh.
                if (changed && !anyFieldHasText())
                    render();
            }
            public void onErr(String msg) {
                if (destroyed) return;
                if (config == null) render();
            }
        });
    }

    // ---------- A版 widgets ----------
    private klcompose ball(String label, ee0 click) {
        klcompose c = new klcompose(this);
        c.setParentCompositionContext(null);
        c.setContent(new klchatbtn(label, false, dark, true,
                52, click));
        return c;
    }
    private klcompose aButton(String label, boolean primary,
            int heightDp, ee0 click) {
        klcompose c = new klcompose(this);
        c.setParentCompositionContext(null);
        c.setContent(new klchatbtn(label, primary, dark, true,
                heightDp, click));
        return c;
    }
    private void clearDialogContent() {
        dialogOverlay.setContent(new te0() {
            public Object invoke(Object a, Object b) {
                return tf2.a;
            }
        });
    }
    // Confirm dialog expand/close pair on the shared
    // COUI motion layer: entry scale/fade/blur
    // deep->shallow, exit exact reverse, reversal
    // mid-flight continues from current values.
    private void dialogOverlayIn() {
        final View v = dialogOverlay;
        v.animate().cancel();
        if (klcouimotion.reducedMotion(this)) {
            v.setAlpha(1f); v.setScaleX(1f);
            v.setScaleY(1f); v.setTranslationY(0f);
            klcouimotion.clearBlur(v);
            return;
        }
        if (v.getAlpha() >= 0.99f) {
            v.setAlpha(0f); v.setScaleX(0.92f);
            v.setScaleY(0.92f);
            v.setTranslationY(dpI(24));
        }
        v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .translationY(0f)
                .setDuration(klcouimotion.DUR_POP_MS)
                .setInterpolator(
                        klcouimotion.enterInterpolator())
                .setUpdateListener(new android.animation
                        .ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        klcouimotion.setBlur(v,
                                20f * (1f - v.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        klcouimotion.clearBlur(v);
                    }
                }).start();
    }
    private void hideDialog() {
        if (dialogOverlay.getVisibility()
                != View.VISIBLE) {
            clearDialogContent();
            return;
        }
        final int gen = ++dialogGen;
        final View v = dialogOverlay;
        v.animate().cancel();
        if (klcouimotion.reducedMotion(this)
                || v.getAlpha() <= 0.01f) {
            v.setVisibility(View.GONE);
            clearDialogContent();
            return;
        }
        v.animate().alpha(0f).scaleX(0.92f)
                .scaleY(0.92f).translationY(dpI(24))
                .setDuration(klcouimotion.DUR_POP_MS)
                .setInterpolator(
                        klcouimotion.exitInterpolator())
                .setUpdateListener(new android.animation
                        .ValueAnimator.AnimatorUpdateListener() {
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        klcouimotion.setBlur(v,
                                20f * (1f - v.getAlpha()));
                    }
                })
                .withEndAction(new Runnable() {
                    public void run() {
                        if (gen != dialogGen) return;
                        klcouimotion.clearBlur(v);
                        v.setVisibility(View.GONE);
                        clearDialogContent();
                    }
                }).start();
    }
    private void finishWithTransition() {
        finish();
        klcouimotion.exitTransition(this);
    }
    private ee0 wrap(final ee0 action) {
        final boolean[] consumed = new boolean[1];
        return new ee0() {
            public Object invoke() {
                if (consumed[0]) return tf2.a;
                consumed[0] = true;
                hideDialog();
                if (action != null) action.invoke();
                return tf2.a;
            }
        };
    }
    private void showConfirm(JSONObject confirm,
            final Runnable run) {
        showConfirm(confirm, run, null);
    }
    private void showConfirm(JSONObject confirm,
            final Runnable run, final Runnable onCancel) {
        String title = confirm.optString("title", "");
        String body = confirm.optString("body", "");
        String ok = confirm.optString("confirmLabel", "");
        String cancel = confirm.optString("cancelLabel", "");
        dialogOverlay.setContent(new klchatdlg(dark, title,
                body, ok, wrap(new ee0() {
                    public Object invoke() {
                        run.run();
                        return tf2.a;
                    }
                }), cancel.length() > 0 ? cancel : null,
                wrap(new ee0() {
                    public Object invoke() {
                        if (onCancel != null)
                            onCancel.run();
                        return tf2.a;
                    }
                }), null, null, wrap(new ee0() {
                    public Object invoke() {
                        if (onCancel != null)
                            onCancel.run();
                        return tf2.a;
                    }
                }), true));
        dialogGen++;
        dialogOverlay.setVisibility(View.VISIBLE);
        dialogOverlay.bringToFront();
        dialogOverlayIn();
    }

    private boolean anyFieldHasText() {
        for (vd1 st : fields.values()) {
            String t = klchat.stateText(st);
            if (t != null && t.trim().length() > 0)
                return true;
        }
        return false;
    }

    // ---------- rendering ----------
    // COUI settings layout: small grey section title
    // above a white rounded card, simple rows inside.
    // Buttons/inputs/dialogs are true COUI (klchatbtn /
    // klchatinput / klchatdlg A版); this page is native
    // Android views + COUI, not HTML/WebView.
    private void render() {
        final int keepScroll = scrollView == null ? 0
                : scrollView.getScrollY();
        presetChips.clear();
        main.removeAllViews();
        if (config == null) {
            // No server config: locally blank, decoy only.
            TextView v = text(klchat.DECOY, 15, subColor(),
                    false);
            v.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0,
                    1f);
            main.addView(v, lp);
            return;
        }
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(ball("✕", new ee0() {
            public Object invoke() {
                finishWithTransition();
                return tf2.a;
            }
        }), new LinearLayout.LayoutParams(dpI(52), dpI(52)));
        TextView title = text(config.optString("title",
                config.optString("entryLabel", "")), 20,
                titleColor(), true);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(ball("↻", new ee0() {
            public Object invoke() {
                klchat.refreshAdminConfig(new klchat.Cb() {
                    public void onOk(JSONObject r) {
                        if (destroyed) return;
                        config = klchat
                                .cachedAdminConfig();
                        render();
                    }
                    public void onErr(String msg) {
                        toast(msg);
                    }
                });
                return tf2.a;
            }
        }), new LinearLayout.LayoutParams(dpI(52), dpI(52)));
        main.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(this);
        scrollView = scroll;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col);
        LinearLayout.LayoutParams scrollLp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = dpI(12);
        main.addView(scroll, scrollLp);

        String subtitle = config.optString("subtitle", "");
        if (subtitle.length() > 0) {
            TextView st = text(subtitle, 13, subColor(),
                    false);
            st.setPadding(dpI(4), 0, dpI(4), dpI(10));
            col.addView(st);
        }
        JSONArray sections = config.optJSONArray("sections");
        if (sections != null) {
            for (int i = 0; i < sections.length(); i++) {
                JSONObject sec = sections.optJSONObject(i);
                if (sec != null)
                    col.addView(section(sec, i));
            }
        }
        if (keepScroll > 0)
            scroll.post(new Runnable() {
                public void run() {
                    if (scrollView != null)
                        scrollView.scrollTo(0, keepScroll);
                }
            });
    }

    private View section(JSONObject sec, int index) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        wlp.bottomMargin = dpI(16);
        wrap.setLayoutParams(wlp);
        String title = sec.optString("title", "");
        final String secKey = index + ":" + title;
        final boolean startCollapsed =
                collapsedSections.contains(secKey);
        TextView chevron = null;
        if (title.length() > 0) {
            // Section header is the expand/close entry:
            // tap toggles the card below with the
            // shared height morph; chevron rotates in
            // sync (0 expanded / -90 collapsed).
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView t = klcouiui.section(this, title, dark, dp);
            head.addView(t, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams
                            .WRAP_CONTENT, 1f));
            chevron = text("⌄", 16, subColor(), true);
            chevron.setPadding(dpI(8), 0, dpI(8), 0);
            chevron.setRotation(startCollapsed
                    ? -90f : 0f);
            head.addView(chevron);
            wrap.addView(head);
            final TextView chev = chevron;
            head.setOnClickListener(
                    new View.OnClickListener() {
                public void onClick(View v) {
                    // card is wrap child 1 (after head)
                    View card = ((LinearLayout) v
                            .getParent()).getChildAt(1);
                    boolean willExpand =
                            !klcouimotion.isExpanded(card);
                    if (willExpand)
                        collapsedSections.remove(secKey);
                    else
                        collapsedSections.add(secKey);
                    klcouimotion.toggle(card);
                    chev.animate()
                            .rotation(willExpand
                                    ? 0f : -90f)
                            .setDuration(klcouimotion
                                    .DUR_POP_MS)
                            .setInterpolator(willExpand
                                    ? klcouimotion
                                            .enterInterpolator()
                                    : klcouimotion
                                            .exitInterpolator())
                            .start();
                }
            });
            klcouimotion.attachPressFeedback(head);
        }
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(klcouiui.rounded(cardColor(), 20, dp));
        int p = dpI(16);
        card.setPadding(p, p, p, p);
        wrap.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        String desc = sec.optString("description", "");
        if (desc.length() > 0) {
            TextView d = text(desc, 13, subColor(), false);
            card.addView(d);
        }
        JSONArray items = sec.optJSONArray("items");
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                View v = itemView(item);
                if (v == null) continue;
                LinearLayout.LayoutParams ilp =
                        new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                ilp.topMargin = dpI(12);
                card.addView(v, ilp);
            }
        }
        if (startCollapsed) {
            card.setVisibility(View.GONE);
            // Register logical state with the shared
            // layer so the first tap expands.
            klcouimotion.collapse(card);
        }
        return wrap;
    }

    private View itemView(final JSONObject item) {
        String type = item.optString("type", "");
        if ("text".equals(type)) {
            return text(resolveText(
                    item.optString("text", ""), null),
                    14, bodyColor(), false);
        }
        if ("divider".equals(type)) {
            View v = new View(this);
            v.setBackgroundColor(dark
                    ? Color.rgb(48, 48, 54)
                    : Color.rgb(230, 231, 234));
            v.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    Math.max(1, dpI(1))));
            return v;
        }
        if ("field".equals(type)) return fieldView(item);
        if ("presets".equals(type)
                || "chips".equals(type)
                || "select".equals(type))
            return presetsView(item);
        if ("toggle".equals(type)) return toggleView(item);
        if ("button".equals(type)) {
            return aButton(item.optString("label", ""),
                    item.optBoolean("primary", false), 48,
                    new ee0() {
                public Object invoke() {
                    runAction(item.optJSONObject("action"),
                            null);
                    return tf2.a;
                }
            });
        }
        if ("list".equals(type)) return listView(item);
        return null;
    }

    private View fieldView(final JSONObject item) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        String label = item.optString("label", "");
        if (label.length() > 0) {
            TextView l = text(label, 14, titleColor(), true);
            l.setPadding(0, 0, 0, dpI(6));
            col.addView(l);
        }
        final String key = item.optString("key", "");
        vd1 state = fields.get(key);
        if (state == null) {
            state = klchat.newTextState(
                    item.optString("initial", ""));
            fields.put(key, state);
        }
        final vd1 st = state;
        klcompose input = new klcompose(this);
        input.setParentCompositionContext(null);
        input.setContent(new klchatinput(dark,
                item.optString("placeholder", label), st,
                cw.V(Boolean.TRUE),
                new pe0() {
                    public Object invoke(Object o) {
                        st.setValue(o);
                        return tf2.a;
                    }
                },
                new ee0() {
                    public Object invoke() {
                        klchat.setStateText(st, "");
                        return tf2.a;
                    }
                },
                new pe0() {
                    public Object invoke(Object o) {
                        return tf2.a;
                    }
                }));
        col.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return col;
    }

    private View presetsView(final JSONObject item) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        String label = item.optString("label", "");
        if (label.length() > 0) {
            TextView l = text(label, 14, titleColor(), true);
            l.setPadding(0, 0, 0, dpI(6));
            col.addView(l);
        }
        final String key = item.optString("key", "");
        JSONArray options = item.optJSONArray("options");
        if (options == null) return col;
        if (!presets.containsKey(key)
                && options.length() > 0) {
            JSONObject first = options.optJSONObject(0);
            if (first != null)
                presets.put(key, first.opt("value"));
        }
        LinearLayout row = null;
        for (int i = 0; i < options.length(); i++) {
            final JSONObject opt = options.optJSONObject(i);
            if (opt == null) continue;
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp =
                        new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rlp.topMargin = dpI(8);
                col.addView(row, rlp);
            }
            final Object value = opt.opt("value");
            final String chipLabel =
                    opt.optString("label", "");
            boolean selected = value != null
                    && String.valueOf(value).equals(
                            String.valueOf(presets.get(key)));
            final klcompose chip = aButton(
                    chipLabel, selected, 42,
                    new ee0() {
                public Object invoke() {
                    presets.put(key, value);
                    // update chips in place only: a full
                    // render would rebuild inputs and
                    // drop focus/keyboard/scroll
                    java.util.List<Object[]> chips =
                            presetChips.get(key);
                    if (chips != null) {
                        for (Object[] c : chips) {
                            boolean sel = c[2] != null
                                    && String.valueOf(c[2])
                                        .equals(String
                                            .valueOf(value));
                            ((klcompose) c[0]).setContent(
                                new klchatbtn(
                                    (String) c[1], sel,
                                    dark, true, 42,
                                    (ee0) c[3]));
                        }
                    }
                    return tf2.a;
                }
            });
            java.util.List<Object[]> chipList =
                    presetChips.get(key);
            if (chipList == null) {
                chipList =
                    new java.util.ArrayList<Object[]>();
                presetChips.put(key, chipList);
            }
            // click handler filled below via holder
            final Object[] holder =
                    new Object[]{chip, chipLabel, value,
                            null};
            chipList.add(holder);
            holder[3] = new ee0() {
                public Object invoke() {
                    presets.put(key, value);
                    java.util.List<Object[]> chips =
                            presetChips.get(key);
                    if (chips != null) {
                        for (Object[] c : chips) {
                            boolean sel = c[2] != null
                                    && String.valueOf(c[2])
                                        .equals(String
                                            .valueOf(value));
                            ((klcompose) c[0]).setContent(
                                new klchatbtn(
                                    (String) c[1], sel,
                                    dark, true, 42,
                                    (ee0) c[3]));
                        }
                    }
                    popState(chip);
                    return tf2.a;
                }
            };
            chip.setContent(new klchatbtn(chipLabel,
                    selected, dark, true, 42,
                    (ee0) holder[3]));
            LinearLayout.LayoutParams clp =
                    new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 3 > 0) clp.leftMargin = dpI(8);
            row.addView(chip, clp);
        }
        return col;
    }

    private View toggleView(final JSONObject item) {
        final String key = item.optString("key", "");
        if (!toggles.containsKey(key))
            toggles.put(key, Boolean.valueOf(
                    item.optBoolean("initial", false)));
        boolean on = Boolean.TRUE.equals(toggles.get(key));
        String label = item.optString("label", "");
        String state = on ? item.optString("onText", "")
                : item.optString("offText", "");
        String shown = state.length() > 0
                ? label + "：" + state : label;
        final klcompose btn = aButton(shown, on, 48,
                new ee0() {
                    public Object invoke() {
                        return tf2.a;
                    }
                });
        final ee0[] self = new ee0[1];
        self[0] = new ee0() {
            public Object invoke() {
                final boolean prev = Boolean.TRUE.equals(
                        toggles.get(key));
                final boolean next = !prev;
                toggles.put(key, Boolean.valueOf(next));
                // in place, no page rebuild
                paintToggle(btn, item, next, self[0]);
                JSONObject action =
                        item.optJSONObject("action");
                if (action != null) {
                    runAction(action, null, new Runnable() {
                        public void run() {
                            toggles.put(key,
                                    Boolean.valueOf(prev));
                            paintToggle(btn, item, prev,
                                    self[0]);
                        }
                    });
                }
                return tf2.a;
            }
        };
        btn.setContent(new klchatbtn(shown, on, dark,
                true, 48, self[0]));
        return btn;
    }

    private void popState(View v) {
        // State-change pop for toggle/chip (the COUI
        // button repaints instantly; this gives the
        // change a one-shot scale settle on the
        // shared press curve).
        if (klcouimotion.reducedMotion(this)) return;
        v.animate().cancel();
        v.setScaleX(0.96f); v.setScaleY(0.96f);
        v.animate().scaleX(1f).scaleY(1f)
                .setDuration(klcouimotion.DUR_PRESS_MS)
                .setInterpolator(
                        klcouimotion.enterInterpolator())
                .start();
    }
    private void paintToggle(klcompose btn,
            JSONObject item, boolean on, ee0 click) {
        popState(btn);
        String st = on ? item.optString("onText", "")
                : item.optString("offText", "");
        String lbl = item.optString("label", "");
        btn.setContent(new klchatbtn(
                st.length() > 0 ? lbl + "：" + st : lbl,
                on, dark, true, 48, click));
    }

    private View listView(final JSONObject item) {
        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        String label = item.optString("label", "");
        if (label.length() > 0) {
            TextView l = text(label, 14, titleColor(), true);
            l.setPadding(0, 0, 0, dpI(6));
            col.addView(l);
        }
        final TextView status = text(
                item.optString("loadingText", "…"), 13,
                subColor(), false);
        col.addView(status);
        JSONObject source = item.optJSONObject("source");
        if (source == null) return col;
        String method = source.optString("method", "GET");
        String path = resolveText(
                source.optString("path", ""), null);
        JSONObject body = source.optJSONObject("body");
        klchat.request(method, path,
                body == null ? null
                        : resolveObject(body, null),
                new klchat.Cb() {
            public void onOk(JSONObject root) {
                if (destroyed) return;
                col.removeView(status);
                JSONArray arr = null;
                String itemsKey = item.optJSONObject("source")
                        .optString("itemsKey", "");
                if (itemsKey.length() > 0)
                    arr = root.optJSONArray(itemsKey);
                if (arr == null) {
                    String[] keys = {"items", "list", "data",
                            "mutes", "bans", "reports",
                            "messages", "keywords", "logs",
                            "users", "tags"};
                    for (String k : keys) {
                        arr = root.optJSONArray(k);
                        if (arr != null) break;
                    }
                }
                if (arr == null || arr.length() == 0) {
                    String empty = item.optString(
                            "emptyText", "");
                    if (empty.length() > 0)
                        col.addView(text(empty, 13,
                                subColor(), false));
                    return;
                }
                JSONObject tpl = item.optJSONObject("item");
                for (int i = 0; i < arr.length(); i++) {
                    Object raw = arr.opt(i);
                    JSONObject entry = raw instanceof JSONObject
                            ? (JSONObject) raw
                            : klchat.body("value", raw);
                    View entryView =
                            listEntry(tpl, entry);
                    col.addView(entryView);
                    // Entries rise/fade in with a short
                    // stagger (shared enter curve);
                    // removal is via page re-render.
                    if (!klcouimotion
                            .reducedMotion(
                                    klchatadminpage.this)) {
                        entryView.setAlpha(0f);
                        entryView.setTranslationY(dpI(12));
                        entryView.animate().alpha(1f)
                                .translationY(0f)
                                .setStartDelay(Math.min(i, 8)
                                        * 45L)
                                .setDuration(klcouimotion
                                        .DUR_POP_MS)
                                .setInterpolator(klcouimotion
                                        .enterInterpolator())
                                .start();
                    }
                }
            }
            public void onErr(String msg) {
                if (destroyed) return;
                status.setText(msg);
                status.setTextColor(
                        Color.rgb(255, 59, 48));
            }
        });
        return col;
    }

    private View listEntry(JSONObject tpl,
            final JSONObject entry) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(klcouiui.rounded(dark
                ? Color.rgb(36, 36, 42)
                : Color.rgb(247, 248, 250), 16, dp));
        int p = dpI(12);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dpI(10);
        card.setLayoutParams(lp);
        if (tpl == null) tpl = new JSONObject();
        String title = resolveText(
                tpl.optString("title", ""), entry);
        if (title.length() > 0)
            card.addView(text(title, 15, titleColor(), true));
        String subtitle = resolveText(
                tpl.optString("subtitle", ""), entry);
        if (subtitle.length() > 0) {
            TextView st = text(subtitle, 13, subColor(),
                    false);
            st.setPadding(0, dpI(3), 0, 0);
            card.addView(st);
        }
        String body = resolveText(
                tpl.optString("body", ""), entry);
        if (body.length() > 0) {
            TextView bt = text(body, 14, bodyColor(), false);
            bt.setPadding(0, dpI(6), 0, 0);
            card.addView(bt);
        }
        JSONArray actions = tpl.optJSONArray("actions");
        if (actions != null && actions.length() > 0) {
            LinearLayout row = null;
            for (int i = 0; i < actions.length(); i++) {
                final JSONObject act =
                        actions.optJSONObject(i);
                if (act == null) continue;
                if (i % 3 == 0) {
                    row = new LinearLayout(this);
                    row.setOrientation(
                            LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rlp =
                            new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams
                                    .MATCH_PARENT,
                            LinearLayout.LayoutParams
                                    .WRAP_CONTENT);
                    rlp.topMargin = dpI(10);
                    card.addView(row, rlp);
                }
                klcompose btn = aButton(
                        act.optString("label", ""),
                        act.optBoolean("primary", false), 42,
                        new ee0() {
                    public Object invoke() {
                        runAction(act.optJSONObject("action"),
                                entry);
                        return tf2.a;
                    }
                });
                LinearLayout.LayoutParams blp =
                        new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams
                                .WRAP_CONTENT, 1f);
                if (i % 3 > 0) blp.leftMargin = dpI(8);
                row.addView(btn, blp);
            }
        }
        return card;
    }

    // ---------- actions + templates ----------
    private void runAction(final JSONObject action,
            final JSONObject entry) {
        runAction(action, entry, null);
    }
    private void runAction(final JSONObject action,
            final JSONObject entry,
            final Runnable onFail) {
        if (action == null) {
            if (onFail != null) onFail.run();
            return;
        }
        JSONObject confirm = action.optJSONObject("confirm");
        if (confirm != null) {
            // Confirm text may reference the list entry.
            JSONObject shown = new JSONObject();
            try {
                shown.put("title", resolveText(
                        confirm.optString("title", ""), entry));
                shown.put("body", resolveText(
                        confirm.optString("body", ""), entry));
                shown.put("confirmLabel", confirm.optString(
                        "confirmLabel", ""));
                shown.put("cancelLabel", confirm.optString(
                        "cancelLabel", ""));
            } catch (Throwable ignored) {}
            showConfirm(shown, new Runnable() {
                public void run() {
                    executeAction(action, entry, onFail);
                }
            }, onFail);
            return;
        }
        executeAction(action, entry, onFail);
    }
    private void executeAction(final JSONObject action,
            JSONObject entry, final Runnable onFail) {
        if (action.optBoolean("refresh", false)
                && action.optString("path", "").length() == 0) {
            render();
            return;
        }
        String method = action.optString("method", "POST");
        String path = resolveText(
                action.optString("path", ""), entry);
        if (path.length() == 0) return;
        JSONObject body = action.optJSONObject("body");
        klchat.request(method, path,
                body == null ? null
                        : resolveObject(body, entry),
                new klchat.Cb() {
            public void onOk(JSONObject root) {
                if (destroyed) return;
                String ok = action.optString(
                        "successText", "");
                if (ok.length() == 0)
                    ok = root.optString("message", "");
                toast(ok);
                if (anyFieldHasText()) {
                    // Keep the page (and keyboard) as-is
                    // while the admin has typed input;
                    // lists refresh on manual ↻ / re-entry.
                } else if (action.optBoolean(
                        "refreshConfig", false)) {
                    klchat.refreshAdminConfig(
                            new klchat.Cb() {
                        public void onOk(JSONObject r) {
                            if (destroyed) return;
                            config = klchat
                                    .cachedAdminConfig();
                            if (!anyFieldHasText())
                                render();
                        }
                        public void onErr(String msg) {
                            if (!anyFieldHasText())
                                render();
                        }
                    });
                } else if (action.optBoolean("refresh",
                        true)) {
                    render();
                }
            }
            public void onErr(String msg) {
                if (onFail != null) onFail.run();
                toast(msg);
            }
        });
    }
    private JSONObject resolveObject(JSONObject tpl,
            JSONObject entry) {
        JSONObject out = new JSONObject();
        Iterator<String> keys = tpl.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            Object v = tpl.opt(k);
            try {
                if (v instanceof JSONObject)
                    out.put(k, resolveObject(
                            (JSONObject) v, entry));
                else if (v instanceof JSONArray)
                    out.put(k, resolveArray(
                            (JSONArray) v, entry));
                else if (v instanceof String)
                    out.put(k, resolveValue((String) v,
                            entry));
                else
                    out.put(k, v);
            } catch (Throwable ignored) {}
        }
        return out;
    }
    private JSONArray resolveArray(JSONArray tpl,
            JSONObject entry) {
        JSONArray out = new JSONArray();
        for (int i = 0; i < tpl.length(); i++) {
            Object v = tpl.opt(i);
            if (v instanceof JSONObject)
                out.put(resolveObject((JSONObject) v, entry));
            else if (v instanceof String)
                out.put(resolveValue((String) v, entry));
            else
                out.put(v);
        }
        return out;
    }
    /** Whole-string template -> typed value; embedded
     *  templates -> string substitution. */
    private Object resolveValue(String s, JSONObject entry) {
        String t = s.trim();
        if (t.startsWith("{{") && t.endsWith("}}")
                && t.indexOf("}}") == t.length() - 2) {
            Object v = templateValue(
                    t.substring(2, t.length() - 2).trim(),
                    entry);
            return v == null ? "" : v;
        }
        return resolveText(s, entry);
    }
    private String resolveText(String s, JSONObject entry) {
        if (s == null) return "";
        String out = s;
        int guard = 0;
        while (guard++ < 32) {
            int a = out.indexOf("{{");
            int b = a < 0 ? -1 : out.indexOf("}}", a);
            if (a < 0 || b < 0) break;
            Object v = templateValue(
                    out.substring(a + 2, b).trim(), entry);
            out = out.substring(0, a)
                    + (v == null ? "" : String.valueOf(v))
                    + out.substring(b + 2);
        }
        return out;
    }
    private Object templateValue(String expr,
            JSONObject entry) {
        boolean number = false;
        if (expr.endsWith("|number")) {
            number = true;
            expr = expr.substring(0,
                    expr.length() - 7).trim();
        }
        Object v = null;
        int colon = expr.indexOf(':');
        if (colon > 0) {
            String kind = expr.substring(0, colon);
            String key = expr.substring(colon + 1);
            if ("field".equals(kind)) {
                vd1 st = fields.get(key);
                v = st == null ? "" : klchat.stateText(st);
            } else if ("preset".equals(kind)) {
                v = presets.get(key);
            } else if ("toggle".equals(kind)) {
                v = toggles.get(key);
                if (v == null) v = Boolean.FALSE;
            } else if ("item".equals(kind)
                    && entry != null) {
                v = entry.opt(key);
                if (v == JSONObject.NULL) v = null;
            }
        }
        if (number && v != null
                && !(v instanceof Number)) {
            try {
                String str = String.valueOf(v).trim();
                if (str.length() == 0) return Long.valueOf(0);
                if (str.indexOf('.') >= 0)
                    return Double.valueOf(str);
                return Long.valueOf(str);
            } catch (Throwable t) {
                return Long.valueOf(0);
            }
        }
        return v;
    }

    @Override public void onBackPressed() {
        if (dialogOverlay.getVisibility() == View.VISIBLE) {
            hideDialog();
            return;
        }
        finishWithTransition();
    }
    @Override protected void onDestroy() {
        destroyed = true;
        klchat.removeConfigListener(configListener);
        super.onDestroy();
    }
}
