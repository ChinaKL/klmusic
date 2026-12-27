// NOTE: no package decl on purpose -- compiled in root package
// (needs bp/klcompose/klcoubtn root classes), smali descriptor
// renamed to com.klmusic.app.klavatar at injection (patch_3003).

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Avatar circular crop + 2-minute change cooldown (2.9.135).
 * Picker result (l9) is diverted here: crop first, confirm then
 * launches the original upload coroutine (tk1) with the cropped
 * file Uri; cancel uploads nothing. Cooldown gate is checked in
 * the settings avatar click handler (hm0) before the picker opens;
 * only a successful upload (tk1 success toast point) stamps it. */
public final class klavatar extends bp {
    private static final long COOLDOWN_MS = 120000L;
    private static volatile Object pendToken, pendStore, pendScope, pendState;
    private static volatile Uri pendUri;

    private static Context appCtx() {
        try {
            Class<?> c = Class.forName("com.klmusic.app.data.AuthStore");
            Field f = c.getDeclaredField("appContext");
            f.setAccessible(true);
            return (Context) f.get(null);
        } catch (Throwable t) { return null; }
    }
    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("klavatarcd", Context.MODE_PRIVATE);
    }
    /** Gate before opening picker. False = cooling, toast shown. */
    public static boolean gate() {
        try {
            Context ctx = appCtx();
            if (ctx == null) return true;
            long last = prefs(ctx).getLong("lastSuccess", 0L);
            long remain = COOLDOWN_MS - (System.currentTimeMillis() - last);
            if (last > 0 && remain > 0) {
                long sec = (remain + 999) / 1000;
                Toast.makeText(ctx, "头像更换冷却中，还剩 " + sec + " 秒",
                        Toast.LENGTH_SHORT).show();
                return false;
            }
        } catch (Throwable ignored) {}
        return true;
    }
    /** Called at tk1 upload-success point. */
    public static void markSuccess() {
        try {
            Context ctx = appCtx();
            if (ctx != null) prefs(ctx).edit()
                    .putLong("lastSuccess", System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
    }
    private static void setUploading(Object state, boolean v) {
        try {
            if (state == null) return;
            Class<?> uk1 = Class.forName("uk1");
            Class<?> o41 = Class.forName("o41");
            Method d = uk1.getMethod("d", o41, boolean.class);
            d.setAccessible(true);
            d.invoke(null, state, v);
        } catch (Throwable ignored) {}
    }
    /** Picker result divert: store continuation, open crop UI. */
    public static void begin(Context ctx, Uri uri, Object token,
                             Object store, Object scope, Object state) {
        pendToken = token; pendStore = store; pendScope = scope;
        pendState = state; pendUri = uri;
        setUploading(state, true);
        try {
            Intent i = new Intent(ctx, klavatar.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable t) {
            // Hand-off failed: clear only our own pend slots.
            if (pendToken == token) {
                pendToken = pendStore = pendScope = pendState = null;
                pendUri = null;
            }
            setUploading(state, false);
            Toast.makeText(ctx, "裁切打开失败，请重试", Toast.LENGTH_SHORT).show();
        }
    }
    private void launchUpload(Uri fileUri) {
        if (consumed) return;
        consumed = true;
        try {
            Class<?> tk1 = Class.forName("tk1");
            Class<?> store = Class.forName("com.klmusic.app.data.AuthStore");
            Class<?> o41 = Class.forName("o41");
            Class<?> xs = Class.forName("xs");
            Constructor<?> ctor = tk1.getConstructor(String.class, store,
                    Context.class, Uri.class, o41, xs);
            ctor.setAccessible(true);
            Object job = ctor.newInstance(myToken, myStore,
                    getApplicationContext(), fileUri, myState, null);
            Class<?> do0 = Class.forName("do0");
            Class<?> hu = Class.forName("hu");
            Class<?> vt = Class.forName("vt");
            Class<?> te0 = Class.forName("te0");
            Method c = do0.getMethod("C", hu, vt, te0, int.class);
            c.setAccessible(true);
            c.invoke(null, myScope, null, job, 3);
            // 3.0.46: server audits + re-encodes before release;
            // tell the waiting user instead of silent upload.
            Toast.makeText(this, "头像审核中，审核成功后将放行显示",
                    Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            setUploading(myState, false);
            Toast.makeText(this, "头像上传启动失败，请重试",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private Bitmap bmp;
    private CropView cropView;
    // 3.0.3 item 22: continuation bound to THIS activity instance,
    // captured once in onCreate and consumed once. The static pend*
    // slots are only the hand-off from begin(); a second picker
    // result overwriting them must not retarget an already-open
    // crop page's upload to the new token/state (or leak the old
    // continuation forever if the page is abandoned).
    private Object myToken, myStore, myScope, myState;
    private Uri myUri;
    private boolean consumed = false;
    private boolean destroyed = false;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Crop page is always dark (#101014 root, white
        // text): window bg + light status-bar icons to
        // match, whatever the app/system theme. See kltheme.
        com.klmusic.app.kltheme.applyWindow(this, true);
        // Capture the hand-off into this instance exactly once and
        // clear the static slots if they still hold ours, so the
        // continuation cannot leak or be retargeted (item 22).
        myToken = pendToken; myStore = pendStore; myScope = pendScope;
        myState = pendState; myUri = pendUri;
        if (pendToken == myToken) {
            pendToken = pendStore = pendScope = pendState = null;
            pendUri = null;
        }
        // Item 22: decode off the main thread (a 16MB photo decoded
        // synchronously in onCreate froze the UI), sampled to
        // <=1024px on the long side (crop output is 512px), with
        // EXIF orientation applied (camera photos were sideways).
        final android.os.Handler main = new android.os.Handler(
                android.os.Looper.getMainLooper());
        new Thread(new Runnable() {
            public void run() {
                final Bitmap b = decode(myUri);
                main.post(new Runnable() {
                    public void run() {
                        if (destroyed) {
                            if (b != null) b.recycle();
                            return;
                        }
                        if (b == null) {
                            Toast.makeText(klavatar.this,
                                    "图片读取失败，请换一张试试",
                                    Toast.LENGTH_SHORT).show();
                            setUploading(myState, false);
                            finish();
                            com.klmusic.app.kltheme
                                .applyExitTransition(klavatar.this);
                            return;
                        }
                        bmp = b;
                        buildUi();
                    }
                });
            }
        }, "klavatar-decode").start();
    }
    private void buildUi() {
        float dp = getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(klcouiui.bg(true));
        cropView = new CropView(this, bmp);
        root.addView(cropView, new FrameLayout.LayoutParams(-1, -1));
        // Job21: shared COUI feather (凝光羽化) over the photo
        // edges; title/hint/buttons added after stay crisp.
        klcouiui.addFeather(root, true, dp);

        TextView title = new TextView(this);
        title.setText("圆形裁切");
        title.setTextColor(klcouiui.title(true));
        title.setTextSize(18);
        title.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-1, -2);
        tp.topMargin = (int) (48 * dp);
        root.addView(title, tp);

        TextView hint = new TextView(this);
        hint.setText("拖动移动 · 双指缩放");
        hint.setTextColor(klcouiui.sub(true));
        hint.setTextSize(13);
        hint.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-1, -2);
        hp.topMargin = (int) (80 * dp);
        root.addView(hint, hp);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding((int) (24 * dp), 0, (int) (24 * dp), (int) (36 * dp));
        // 3.0.3 item 19: A版真COUI DialogButton (primary/secondary,
        // material凝光 on SDK33+, COUI press/drag motion built in),
        // hosted in klcompose (ComposeView) under this bp
        // (ComponentActivity). The old hand-drawn AButton Canvas
        // imitation is deleted, not renamed.
        klcompose cancel = new klcompose(this);
        cancel.setParentCompositionContext(null);
        cancel.setContent(new klcoubtn("取消", false, true, new ee0() {
            public Object invoke() {
                setUploading(myState, false);
                finish();
                com.klmusic.app.kltheme
                    .applyExitTransition(klavatar.this);
                return tf2.a;
            }
        }));
        klcompose ok = new klcompose(this);
        ok.setParentCompositionContext(null);
        ok.setContent(new klcoubtn("使用头像", true, true, new ee0() {
            public Object invoke() { confirm(); return tf2.a; }
        }));
        LinearLayout.LayoutParams bp1 = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bp1.rightMargin = (int) (12 * dp);
        bar.addView(cancel, bp1);
        bar.addView(ok, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(-1, -2);
        barLp.gravity = Gravity.BOTTOM;
        root.addView(bar, barLp);
        setContentView(root);
    }
    @Override public void onBackPressed() {
        setUploading(myState, false);
        super.onBackPressed();
        com.klmusic.app.kltheme.applyExitTransition(this);
    }
    @Override protected void onDestroy() {
        destroyed = true;
        if (bmp != null) { bmp.recycle(); bmp = null; }
        super.onDestroy();
    }
    private Bitmap decode(Uri uri) {
        if (uri == null) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            InputStream in = getContentResolver().openInputStream(uri);
            BitmapFactory.decodeStream(in, null, o);
            if (in != null) in.close();
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > 1024)
                sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            o2.inPreferredConfig = Bitmap.Config.ARGB_8888;
            in = getContentResolver().openInputStream(uri);
            Bitmap b = BitmapFactory.decodeStream(in, null, o2);
            if (in != null) in.close();
            if (b == null) return null;
            return applyExif(uri, b);
        } catch (Throwable t) { return null; }
    }
    private Bitmap applyExif(Uri uri, Bitmap b) {
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return b;
            android.media.ExifInterface ex =
                    new android.media.ExifInterface(in);
            in.close();
            int ori = ex.getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION,
                    android.media.ExifInterface.ORIENTATION_NORMAL);
            Matrix m = new Matrix();
            switch (ori) {
                case android.media.ExifInterface.ORIENTATION_ROTATE_90:
                    m.postRotate(90); break;
                case android.media.ExifInterface.ORIENTATION_ROTATE_180:
                    m.postRotate(180); break;
                case android.media.ExifInterface.ORIENTATION_ROTATE_270:
                    m.postRotate(270); break;
                case android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    m.postScale(-1, 1); break;
                case android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    m.postScale(1, -1); break;
                case android.media.ExifInterface.ORIENTATION_TRANSPOSE:
                    m.postRotate(90); m.postScale(-1, 1); break;
                case android.media.ExifInterface.ORIENTATION_TRANSVERSE:
                    m.postRotate(270); m.postScale(-1, 1); break;
                default: return b;
            }
            Bitmap r = Bitmap.createBitmap(b, 0, 0,
                    b.getWidth(), b.getHeight(), m, true);
            if (r != b) b.recycle();
            return r;
        } catch (Throwable t) { return b; }
    }
    private void confirm() {
        if (consumed || cropView == null) return;
        // Crop + PNG compress off the main thread too.
        final Bitmap out;
        try {
            out = cropView.cropToBitmap(640);
        } catch (Throwable t) {
            Toast.makeText(this, "裁切失败，请重试", Toast.LENGTH_SHORT).show();
            return;
        }
        final android.os.Handler main = new android.os.Handler(
                android.os.Looper.getMainLooper());
        new Thread(new Runnable() {
            public void run() {
                try {
                    File f = new File(getCacheDir(), "avatar_crop.jpg");
                    FileOutputStream fos = new FileOutputStream(f);
                    out.compress(Bitmap.CompressFormat.JPEG, 92, fos);
                    fos.close();
                    out.recycle();
                    final Uri u = Uri.fromFile(f);
                    main.post(new Runnable() {
                        public void run() {
                            launchUpload(u);
                            finish();
                            com.klmusic.app.kltheme
                                .applyExitTransition(klavatar.this);
                        }
                    });
                } catch (Throwable t) {
                    main.post(new Runnable() {
                        public void run() {
                            Toast.makeText(klavatar.this,
                                    "裁切失败，请重试",
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }, "klavatar-crop").start();
    }

    static final class CropView extends View {
        private final Bitmap bmp;
        private float scale = 1f, minScale = 1f, tx = 0f, ty = 0f;
        private float lastX, lastY;
        private boolean init = false;
        private final ScaleGestureDetector scaler;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG
                | Paint.FILTER_BITMAP_FLAG);
        private final Paint dim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);

        CropView(Context ctx, Bitmap bmp) {
            super(ctx);
            this.bmp = bmp;
            dim.setColor(0xB3000000);
            ring.setColor(Color.WHITE);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(2.5f * ctx.getResources()
                    .getDisplayMetrics().density);
            scaler = new ScaleGestureDetector(ctx,
                    new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    float ns = Math.max(minScale,
                            Math.min(minScale * 6f, scale * d.getScaleFactor()));
                    float cx = getWidth() / 2f, cy = getHeight() / 2f;
                    float k = ns / scale;
                    tx = cx - (cx - tx) * k;
                    ty = cy - (cy - ty) * k;
                    scale = ns;
                    clamp();
                    invalidate();
                    return true;
                }
            });
        }
        private float radius() {
            return Math.min(getWidth(), getHeight()) * 0.40f;
        }
        private void ensureInit() {
            if (init || getWidth() == 0) return;
            float d = radius() * 2f;
            minScale = Math.max(d / bmp.getWidth(), d / bmp.getHeight());
            scale = minScale;
            tx = getWidth() / 2f - bmp.getWidth() * scale / 2f;
            ty = getHeight() / 2f - bmp.getHeight() * scale / 2f;
            init = true;
        }
        private void clamp() {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = radius();
            float w = bmp.getWidth() * scale, h = bmp.getHeight() * scale;
            tx = Math.min(cx - r, Math.max(cx + r - w, tx));
            ty = Math.min(cy - r, Math.max(cy + r - h, ty));
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            ensureInit();
            Matrix m = new Matrix();
            m.setScale(scale, scale);
            m.postTranslate(tx, ty);
            canvas.drawBitmap(bmp, m, paint);
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = radius();
            Path p = new Path();
            p.setFillType(Path.FillType.EVEN_ODD);
            p.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
            p.addCircle(cx, cy, r, Path.Direction.CW);
            canvas.drawPath(p, dim);
            canvas.drawCircle(cx, cy, r, ring);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            scaler.onTouchEvent(e);
            if (e.getPointerCount() == 1) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    lastX = e.getX(); lastY = e.getY();
                } else if (e.getAction() == MotionEvent.ACTION_MOVE
                        && !scaler.isInProgress()) {
                    tx += e.getX() - lastX;
                    ty += e.getY() - lastY;
                    lastX = e.getX(); lastY = e.getY();
                    clamp();
                    invalidate();
                }
            }
            return true;
        }
        Bitmap cropToBitmap(int size) {
            ensureInit();
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = radius();
            float srcX = (cx - r - tx) / scale;
            float srcY = (cy - r - ty) / scale;
            float srcSize = (r * 2f) / scale;
            Bitmap square = Bitmap.createBitmap(size, size,
                    Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(square);
            Matrix m = new Matrix();
            float k = size / srcSize;
            m.setScale(k, k);
            m.postTranslate(-srcX * k, -srcY * k);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG
                    | Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(bmp, m, p);
            // 3.0.3 item 39: no transparent circular mask. The
            // uploaded PNG had transparent corners that showed as
            // see-through edges wherever the avatar is drawn
            // square; display-side circular clipping already
            // exists, so upload the full square.
            return square;
        }
    }

}
