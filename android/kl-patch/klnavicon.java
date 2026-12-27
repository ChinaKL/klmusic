/** Bottom-nav icons (3.0.120, job49 task125):
 *  Yunyang 1.20.7 (com.zuyqa.launchermodule) filled
 *  tab icons, taken from its drawable resources
 *  ic_ui_home / ic_ui_modules / ic_ui_settings
 *  (Google Material Symbols Rounded, Apache-2.0,
 *  per Yunyang assets/OPEN_SOURCE_LICENSES.txt).
 *  Path geometry is the original 960-viewport
 *  pathData converted segment-for-segment to
 *  absolute move/line/quad/close on a 24 viewport
 *  (x/40, y=(960+y)/40); no redraw, no approximation.
 *  Mapping: ordinal 0 home -> ic_ui_home,
 *  2 downloads -> ic_ui_modules (Yunyang "features"
 *  tab), 3 settings -> ic_ui_settings. Ordinal 1
 *  chat keeps its original Filled.Chat geometry
 *  (copied segment-for-segment from h42, dots
 *  included). Single filled icon per tab, same as
 *  the existing bar; Yunyang outline variants are
 *  not wired. Fill black so the COUI tint recolours
 *  it like the old icons.
 *
 *  job73 task209 root-cause fix (136 real-device
 *  recording: all four tab icons torn into shards
 *  for the whole clip): eh0.i is NOT absolute
 *  QuadTo. The obfuscated PathBuilder subset in
 *  eh0 is a=Close, b=CurveTo(abs cubic),
 *  c=RelativeCurveTo, d=HorizontalTo,
 *  e=RelativeHorizontalTo, f=LineTo,
 *  g=RelativeLineTo, h=MoveTo,
 *  i=RelativeReflectiveCurveTo(dx1,dy1,dx2,dy2),
 *  k=VerticalTo, l=RelativeVerticalTo -- there is
 *  no eh0 method that adds an absolute QuadTo
 *  (ke1). This class (since 3.0.120) and the h42
 *  chat icon both fed absolute quad coordinates
 *  to eh0.i, so every quad segment was drawn as a
 *  relative reflective cubic with deltas up to
 *  ~20 viewport units: the torn-shard icons.
 *  Local simulation of the wrong semantics
 *  reproduces the recording; absolute QuadTo
 *  renders all four icons whole. Fix: quad()
 *  below adds ke1 QuadTo nodes directly to the
 *  path list (same seam the original
 *  Filled.Settings uses for its le1 node).
 *  job72 task200 only changed the gear fill type
 *  and never touched this, so 136 stayed torn. */
public final class klnavicon {
    private klnavicon() {}

    private static final zj0[] CACHE = new zj0[4];
    private static final long BLACK =
            -72057594037927936L;

    public static zj0 navIcon(int ordinal, zj0 orig) {
        if (ordinal < 0 || ordinal > 3) {
            return orig;
        }
        zj0 v = CACHE[ordinal];
        if (v != null) return v;
        eh0 p = new eh0((byte) 1);
        String name;
        // job72 task200 (item 5 icon fix): the settings
        // gear centre hole is a second subpath wound
        // the same way as the outline, so the default
        // NonZero fill (0) painted the hole solid and
        // the gear rendered as a blob ("icon broken"
        // in the 135 screenshot). EvenOdd (1) cuts the
        // hole regardless of winding; home/modules are
        // single subpaths and keep NonZero untouched.
        int fillType = 0;
        switch (ordinal) {
            case 0: home(p); name = "Yunyang.Home"; break;
            case 1:
                // Chat dots are subpaths inside the
                // bubble wound the same way; EvenOdd
                // cuts them out as holes (h42 used
                // NonZero, so even untorn the dots
                // would have filled solid/invisible).
                chat(p); name = "Filled.Chat";
                fillType = 1;
                break;
            case 2: modules(p); name = "Yunyang.Modules"; break;
            default:
                settings(p); name = "Yunyang.Settings";
                fillType = 1;
                break;
        }
        yj0 b = new yj0(name, 24f, 24f, 24f,
                24f, 0L, 0, false, 96);
        yj0.a(b, p.a, fillType, new s02(BLACK), null,
                1f, 0, 2, 1f, 14336);
        v = b.b();
        CACHE[ordinal] = v;
        return v;
    }

    /** Absolute quadratic segment. ke1 is
     *  PathNode.QuadTo(x1,y1,x2,y2); eh0 has no
     *  builder method for it (eh0.i is relative
     *  reflective cubic -- see class doc), so the
     *  node goes straight onto the path list. */
    private static void quad(eh0 p, float cx, float cy,
                             float x, float y) {
        p.a.add(new ke1(cx, cy, x, y));
    }

    /** Original Filled.Chat geometry from h42
     *  (bubble + three dots), with its four quad
     *  corners as absolute QuadTo instead of the
     *  eh0.i calls that tore it. Dot circles are
     *  the original absolute cubic (eh0.b) segments. */
    private static void chat(eh0 p) {
        p.h(8.5f, 4f);
        p.f(15.5f, 4f);
        quad(p, 20.5f, 4f, 20.5f, 9f);
        p.f(20.5f, 10.5f);
        quad(p, 20.5f, 15.5f, 15.5f, 15.5f);
        p.f(11f, 15.5f);
        p.f(5.2f, 20.5f);
        p.f(6.8f, 15.5f);
        p.f(8.5f, 15.5f);
        quad(p, 3.5f, 15.5f, 3.5f, 10.5f);
        p.f(3.5f, 9f);
        quad(p, 3.5f, 4f, 8.5f, 4f);
        p.a();
        dot(p, 8.5f);
        dot(p, 12f);
        dot(p, 15.5f);
    }

    private static void dot(eh0 p, float cx) {
        // r=1.15 circle at (cx, 9.75), cubic segments
        // copied from h42 (kappa offsets as built).
        float l = cx - 1.15f, r = cx + 1.15f;
        float k = 0.6351452f;
        p.h(l, 9.75f);
        p.b(l, 10.3851452f, cx - k, 10.9f, cx, 10.9f);
        p.b(cx + k, 10.9f, r, 10.3851452f, r, 9.75f);
        p.b(r, 9.1148548f, cx + k, 8.6f, cx, 8.6f);
        p.b(cx - k, 8.6f, l, 9.1148548f, l, 9.75f);
        p.a();
    }

    private static void home(eh0 p) {
        p.h(4f, 19f);
        p.f(4f, 10f);
        quad(p, 4f, 9.525f, 4.2125f, 9.1f);
        quad(p, 4.425f, 8.675f, 4.8f, 8.4f);
        p.f(10.8f, 3.9f);
        quad(p, 11.325f, 3.5f, 12f, 3.5f);
        quad(p, 12.675f, 3.5f, 13.2f, 3.9f);
        p.f(19.2f, 8.4f);
        quad(p, 19.575f, 8.675f, 19.7875f, 9.1f);
        quad(p, 20f, 9.525f, 20f, 10f);
        p.f(20f, 19f);
        quad(p, 20f, 19.825f, 19.4125f, 20.4125f);
        quad(p, 18.825f, 21f, 18f, 21f);
        p.f(15f, 21f);
        quad(p, 14.575f, 21f, 14.2875f, 20.7125f);
        quad(p, 14f, 20.425f, 14f, 20f);
        p.f(14f, 15f);
        quad(p, 14f, 14.575f, 13.7125f, 14.2875f);
        quad(p, 13.425f, 14f, 13f, 14f);
        p.f(11f, 14f);
        quad(p, 10.575f, 14f, 10.2875f, 14.2875f);
        quad(p, 10f, 14.575f, 10f, 15f);
        p.f(10f, 20f);
        quad(p, 10f, 20.425f, 9.7125f, 20.7125f);
        quad(p, 9.425f, 21f, 9f, 21f);
        p.f(6f, 21f);
        quad(p, 5.175f, 21f, 4.5875f, 20.4125f);
        quad(p, 4f, 19.825f, 4f, 19f);
        p.a();
    }

    private static void modules(eh0 p) {
        p.h(8.8f, 21f);
        p.f(5f, 21f);
        quad(p, 4.175f, 21f, 3.5875f, 20.4125f);
        quad(p, 3f, 19.825f, 3f, 19f);
        p.f(3f, 15.2f);
        quad(p, 4.2f, 15.2f, 5.1f, 14.4375f);
        quad(p, 6f, 13.675f, 6f, 12.5f);
        quad(p, 6f, 11.325f, 5.1f, 10.5625f);
        quad(p, 4.2f, 9.8f, 3f, 9.8f);
        p.f(3f, 6f);
        quad(p, 3f, 5.175f, 3.5875f, 4.5875f);
        quad(p, 4.175f, 4f, 5f, 4f);
        p.f(9f, 4f);
        quad(p, 9f, 2.95f, 9.725f, 2.225f);
        quad(p, 10.45f, 1.5f, 11.5f, 1.5f);
        quad(p, 12.55f, 1.5f, 13.275f, 2.225f);
        quad(p, 14f, 2.95f, 14f, 4f);
        p.f(18f, 4f);
        quad(p, 18.825f, 4f, 19.4125f, 4.5875f);
        quad(p, 20f, 5.175f, 20f, 6f);
        p.f(20f, 10f);
        quad(p, 21.05f, 10f, 21.775f, 10.725f);
        quad(p, 22.5f, 11.45f, 22.5f, 12.5f);
        quad(p, 22.5f, 13.55f, 21.775f, 14.275f);
        quad(p, 21.05f, 15f, 20f, 15f);
        p.f(20f, 19f);
        quad(p, 20f, 19.825f, 19.4125f, 20.4125f);
        quad(p, 18.825f, 21f, 18f, 21f);
        p.f(14.2f, 21f);
        quad(p, 14.2f, 19.75f, 13.4125f, 18.875f);
        quad(p, 12.625f, 18f, 11.5f, 18f);
        quad(p, 10.375f, 18f, 9.5875f, 18.875f);
        quad(p, 8.8f, 19.75f, 8.8f, 21f);
        p.a();
    }

    private static void settings(eh0 p) {
        p.h(10.825f, 22f);
        quad(p, 10.15f, 22f, 9.6625f, 21.55f);
        quad(p, 9.175f, 21.1f, 9.075f, 20.45f);
        p.f(8.85f, 18.8f);
        quad(p, 8.525f, 18.675f, 8.2375f, 18.5f);
        quad(p, 7.95f, 18.325f, 7.675f, 18.125f);
        p.f(6.125f, 18.775f);
        quad(p, 5.5f, 19.05f, 4.875f, 18.825f);
        quad(p, 4.25f, 18.6f, 3.9f, 18.025f);
        p.f(2.725f, 15.975f);
        quad(p, 2.375f, 15.4f, 2.525f, 14.75f);
        quad(p, 2.675f, 14.1f, 3.2f, 13.675f);
        p.f(4.525f, 12.675f);
        quad(p, 4.5f, 12.5f, 4.5f, 12.3375f);
        p.f(4.5f, 11.6625f);
        quad(p, 4.5f, 11.5f, 4.525f, 11.325f);
        p.f(3.2f, 10.325f);
        quad(p, 2.675f, 9.9f, 2.525f, 9.25f);
        quad(p, 2.375f, 8.6f, 2.725f, 8.025f);
        p.f(3.9f, 5.975f);
        quad(p, 4.25f, 5.4f, 4.875f, 5.175f);
        quad(p, 5.5f, 4.95f, 6.125f, 5.225f);
        p.f(7.675f, 5.875f);
        quad(p, 7.95f, 5.675f, 8.25f, 5.5f);
        quad(p, 8.55f, 5.325f, 8.85f, 5.2f);
        p.f(9.075f, 3.55f);
        quad(p, 9.175f, 2.9f, 9.6625f, 2.45f);
        quad(p, 10.15f, 2f, 10.825f, 2f);
        p.f(13.175f, 2f);
        quad(p, 13.85f, 2f, 14.3375f, 2.45f);
        quad(p, 14.825f, 2.9f, 14.925f, 3.55f);
        p.f(15.15f, 5.2f);
        quad(p, 15.475f, 5.325f, 15.7625f, 5.5f);
        quad(p, 16.05f, 5.675f, 16.325f, 5.875f);
        p.f(17.875f, 5.225f);
        quad(p, 18.5f, 4.95f, 19.125f, 5.175f);
        quad(p, 19.75f, 5.4f, 20.1f, 5.975f);
        p.f(21.275f, 8.025f);
        quad(p, 21.625f, 8.6f, 21.475f, 9.25f);
        quad(p, 21.325f, 9.9f, 20.8f, 10.325f);
        p.f(19.475f, 11.325f);
        quad(p, 19.5f, 11.5f, 19.5f, 11.6625f);
        p.f(19.5f, 12.3375f);
        quad(p, 19.5f, 12.5f, 19.45f, 12.675f);
        p.f(20.775f, 13.675f);
        quad(p, 21.3f, 14.1f, 21.45f, 14.75f);
        quad(p, 21.6f, 15.4f, 21.25f, 15.975f);
        p.f(20.05f, 18.025f);
        quad(p, 19.7f, 18.6f, 19.075f, 18.825f);
        quad(p, 18.45f, 19.05f, 17.825f, 18.775f);
        p.f(16.325f, 18.125f);
        quad(p, 16.05f, 18.325f, 15.75f, 18.5f);
        quad(p, 15.45f, 18.675f, 15.15f, 18.8f);
        p.f(14.925f, 20.45f);
        quad(p, 14.825f, 21.1f, 14.3375f, 21.55f);
        quad(p, 13.85f, 22f, 13.175f, 22f);
        p.f(10.825f, 22f);
        p.a();
        p.h(12.05f, 15.5f);
        quad(p, 13.5f, 15.5f, 14.525f, 14.475f);
        quad(p, 15.55f, 13.45f, 15.55f, 12f);
        quad(p, 15.55f, 10.55f, 14.525f, 9.525f);
        quad(p, 13.5f, 8.5f, 12.05f, 8.5f);
        quad(p, 10.575f, 8.5f, 9.5625f, 9.525f);
        quad(p, 8.55f, 10.55f, 8.55f, 12f);
        quad(p, 8.55f, 13.45f, 9.5625f, 14.475f);
        quad(p, 10.575f, 15.5f, 12.05f, 15.5f);
        p.a();
    }
}
