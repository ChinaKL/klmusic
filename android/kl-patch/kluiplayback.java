// NOTE: no package decl on purpose -- root package,
// same convention as kluisearch/kluichat/kluishell.
// KLUI playback page + bottom transport (job30 task84).
// Presentation only, built on kluibase palette/metrics
// (no second palette). Play/pause/seek/progress read
// and drive the real klplayer static API -- the single
// source of truth shared with kluilyrics, so switching
// pages keeps state/progress identical. Song/artist/
// cover/queue/mode have no root-page host yet: the base
// injects them via Callback/setState/setCover; until
// then controls honestly show not-wired, never fake data.
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class kluiplayback extends FrameLayout {

    /** Base wiring for queue/mode (no host yet). */
    public interface Callback {
        void onNext();
        void onPrev();
        void onCycleMode();
    }

    // Shared injected state: page + transport + lyrics
    // progress all observe the same values.
    private static volatile String sTitle = null;
    private static volatile String sArtist = null;
    private static volatile String sMode = null;
    private static volatile boolean sWired = false;
    private static volatile boolean sHasSong = false;
    private static volatile boolean sHasPrev = true;
    private static volatile boolean sHasNext = true;
    private static volatile boolean sModeAvail = true;
    private static volatile String sQueueLabel = null;
    private static volatile Callback sCallback = null;
    private static volatile Bitmap sCover = null;
    private static final List<WeakReference<kluiplayback>>
            LIVE = new ArrayList<WeakReference<kluiplayback>>();

    private final boolean transport;
    private final Handler handler =
            new Handler(Looper.getMainLooper());
    private TextView titleView, artistView, statusView;
    private TextView playBtn, prevBtn, nextBtn, modeBtn;
    private TextView coverLabel, curTime, totTime, queueView;
    private ImageView coverView;
    private SeekBar seek;
    private boolean dragging = false;
    private boolean ticking = false;

    private final Runnable tick = new Runnable() {
        public void run() {
            refreshFromPlayer();
            if (ticking) handler.postDelayed(this, 500);
        }
    };

    public kluiplayback(Context ctx, boolean transport) {
        super(ctx);
        this.transport = transport;
        if (transport) buildTransport(); else buildPage();
        synchronized (LIVE) {
            LIVE.add(new WeakReference<kluiplayback>(this));
        }
        refreshInjected();
        refreshFromPlayer();
    }

    /** Shell mount: playback route page. */
    public static View createView(Activity act) {
        return new kluiplayback(act, false);
    }

    /** Shell mount: bottom transport bar. */
    public static View createTransport(Activity act) {
        return new kluiplayback(act, true);
    }

    /** Inject queue/mode callback (base wiring). */
    public void setCallback(Callback cb) {
        setSharedCallback(cb);
    }

    /** Static form for base wiring: shell creates views
     *  by reflection and may not keep an instance. */
    public static void setSharedCallback(Callback cb) {
        sCallback = cb;
        refreshAllInjected();
    }

    /** Inject song display state. wired=false (default)
     *  shows honest not-wired placeholders. */
    public void setState(String title, String artist,
            String modeLabel, boolean wired) {
        setSharedState(title, artist, modeLabel, wired);
    }

    public static void setSharedState(String title,
            String artist, String modeLabel, boolean wired) {
        sTitle = title; sArtist = artist;
        sMode = modeLabel; sWired = wired;
        sHasSong = wired && title != null
                && title.length() > 0;
        if (wired) {
            sHasPrev = true; sHasNext = true;
            sModeAvail = true; sQueueLabel = null;
        }
        refreshAllInjected();
    }

    /** Full drive form for base wiring (implies wired).
     *  Call on every song/mode/queue change; hasSong=false
     *  is the honest empty-queue state, hasPrev/hasNext/
     *  modeAvailable gate each button. queueLabel e.g.
     *  "3 / 12", may be null. Any thread. */
    public static void setSharedState(String title,
            String artist, String modeLabel,
            String queueLabel, boolean hasSong,
            boolean hasPrev, boolean hasNext,
            boolean modeAvailable) {
        sTitle = title; sArtist = artist;
        sMode = modeLabel; sQueueLabel = queueLabel;
        sWired = true; sHasSong = hasSong;
        sHasPrev = hasPrev; sHasNext = hasNext;
        sModeAvail = modeAvailable;
        refreshAllInjected();
    }

    /** Instance form of the full drive state. */
    public void setState(String title, String artist,
            String modeLabel, String queueLabel,
            boolean hasSong, boolean hasPrev,
            boolean hasNext, boolean modeAvailable) {
        setSharedState(title, artist, modeLabel,
                queueLabel, hasSong, hasPrev, hasNext,
                modeAvailable);
    }

    /** Back to honest not-wired (base teardown). */
    public static void resetSharedState() {
        sTitle = null; sArtist = null; sMode = null;
        sQueueLabel = null; sWired = false;
        sHasSong = false; sCover = null;
        refreshAllInjected();
    }

    public void setCover(Bitmap cover) {
        setSharedCover(cover);
    }

    /** Static cover injection; null clears (song change
     *  with no cover yet must clear, never show stale). */
    public static void setSharedCover(Bitmap cover) {
        sCover = cover;
        refreshAllInjected();
    }

    private static void refreshAllInjected() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(
                    new Runnable() {
                public void run() { refreshAllInjected(); }
            });
            return;
        }
        List<kluiplayback> copy = new ArrayList<kluiplayback>();
        synchronized (LIVE) {
            for (int i = LIVE.size() - 1; i >= 0; i--) {
                kluiplayback v = LIVE.get(i).get();
                if (v == null) LIVE.remove(i); else copy.add(v);
            }
        }
        for (kluiplayback v : copy) v.refreshInjected();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!ticking) {
            ticking = true;
            handler.post(tick);
        }
    }

    @Override protected void onDetachedFromWindow() {
        ticking = false;
        handler.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    private TextView btn(String s, boolean primary,
            OnClickListener click) {
        Context c = getContext();
        TextView b = primary
                ? kluibase.primaryButton(c, s, click)
                : kluibase.secondaryButton(c, s, click);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private OnClickListener playClick() {
        return new OnClickListener() {
            public void onClick(View v) {
                // Drive real player; label re-reads
                // isPlaying() on next tick, never intent.
                if (sWired && !sHasSong) {
                    Toast.makeText(getContext(),
                            "队列为空，暂无可播放歌曲",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    if (klplayer.isPlaying()) klplayer.pause();
                    else klplayer.start();
                } catch (Throwable ignored) {}
                handler.postDelayed(new Runnable() {
                    public void run() { refreshFromPlayer(); }
                }, 120);
            }
        };
    }

    private OnClickListener wiredClick(final int which) {
        return new OnClickListener() {
            public void onClick(View v) {
                if (sWired && ((which == 0 && !sHasPrev)
                        || (which == 1 && !sHasNext)
                        || (which == 2 && !sModeAvail))) {
                    Toast.makeText(getContext(),
                            which == 2 ? "当前无可切换的播放模式"
                            : "队列中没有"
                            + (which == 0 ? "上一曲" : "下一曲"),
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                Callback cb = sCallback;
                if (cb == null) {
                    Toast.makeText(getContext(),
                            "尚未接线：等待基座注入队列/播放模式",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                try {
                    if (which == 0) cb.onPrev();
                    else if (which == 1) cb.onNext();
                    else cb.onCycleMode();
                } catch (Throwable ignored) {}
            }
        };
    }

    private SeekBar buildSeek() {
        SeekBar sb = new SeekBar(getContext());
        sb.setMax(1000);
        sb.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s,
                    int p, boolean fromUser) {
                if (fromUser && dragging) {
                    int dur = safeDuration();
                    if (dur > 0 && curTime != null)
                        curTime.setText(fmt(dur * p / 1000));
                }
            }
            public void onStartTrackingTouch(SeekBar s) {
                dragging = true;
            }
            public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                int dur = safeDuration();
                if (dur > 0) {
                    try {
                        klplayer.seekTo(dur * s.getProgress()
                                / 1000);
                    } catch (Throwable ignored) {}
                }
            }
        });
        return sb;
    }

    private void buildPage() {
        Context c = getContext();
        setBackgroundColor(kluibase.BG0);
        int pad = kluibase.dp(c, kluibase.PAGE_PAD);
        // Landscape: left cover/meta column, right
        // controls column; weighted, never overlapping.
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setPadding(pad, pad, pad, pad);
        addView(root, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT));

        LinearLayout left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(left, new LinearLayout.LayoutParams(
                0, LayoutParams.MATCH_PARENT, 2f));

        FrameLayout coverBox = new FrameLayout(c);
        coverBox.setBackground(kluibase.rounded(
                kluibase.SURFACE3, kluibase.LINE, 10, c));
        coverView = new ImageView(c);
        coverView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverBox.addView(coverView, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT));
        coverLabel = kluibase.text(c, "封面待接线", 13,
                kluibase.TEXT3);
        coverLabel.setGravity(Gravity.CENTER);
        coverBox.addView(coverLabel, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT));
        int cover = kluibase.dp(c, 220);
        left.addView(coverBox, new LinearLayout.LayoutParams(
                cover, cover));

        titleView = kluibase.text(c, "", 22, kluibase.TEXT);
        titleView.setGravity(Gravity.CENTER);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp =
                new LinearLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT,
                        LayoutParams.WRAP_CONTENT);
        tlp.topMargin = kluibase.dp(c, 16);
        left.addView(titleView, tlp);

        artistView = kluibase.text(c, "", 14, kluibase.TEXT2);
        artistView.setGravity(Gravity.CENTER);
        artistView.setSingleLine(true);
        artistView.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(artistView, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));
        queueView = kluibase.text(c, "", 12, kluibase.TEXT3);
        queueView.setGravity(Gravity.CENTER);
        left.addView(queueView, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));

        LinearLayout right = new LinearLayout(c);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp =
                new LinearLayout.LayoutParams(
                        0, LayoutParams.MATCH_PARENT, 3f);
        rlp.leftMargin = kluibase.dp(c, 32);
        root.addView(right, rlp);

        TextView head = kluibase.text(c, "播放", 20,
                kluibase.TEXT);
        right.addView(head);
        statusView = kluibase.text(c, "", 12, kluibase.TEXT3);
        LinearLayout.LayoutParams slp =
                new LinearLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT,
                        LayoutParams.WRAP_CONTENT);
        slp.topMargin = kluibase.dp(c, 8);
        slp.bottomMargin = kluibase.dp(c, 16);
        right.addView(statusView, slp);

        LinearLayout timeRow = new LinearLayout(c);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        curTime = kluibase.text(c, "0:00", 12, kluibase.TEXT2);
        totTime = kluibase.text(c, "0:00", 12, kluibase.TEXT3);
        seek = buildSeek();
        timeRow.addView(curTime);
        timeRow.addView(seek, new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f));
        timeRow.addView(totTime);
        right.addView(timeRow, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));

        LinearLayout controls = new LinearLayout(c);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams clp =
                new LinearLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT,
                        LayoutParams.WRAP_CONTENT);
        clp.topMargin = kluibase.dp(c, 20);
        prevBtn = btn("上一曲", false, wiredClick(0));
        playBtn = btn("播放", true, playClick());
        nextBtn = btn("下一曲", false, wiredClick(1));
        modeBtn = btn("模式", false, wiredClick(2));
        controls.addView(prevBtn, weighted(c, 0));
        controls.addView(playBtn, weighted(c, 12));
        controls.addView(nextBtn, weighted(c, 12));
        controls.addView(modeBtn, weighted(c, 12));
        right.addView(controls, clp);
    }

    private LinearLayout.LayoutParams weighted(Context c,
            int leftMarginDp) {
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                        0, kluibase.dp(c, kluibase.ROW_H), 1f);
        lp.leftMargin = kluibase.dp(c, leftMarginDp);
        return lp;
    }

    private void buildTransport() {
        Context c = getContext();
        setBackgroundColor(kluibase.BG1);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        int pad = kluibase.dp(c, 16);
        root.setPadding(pad, 0, pad, 0);
        addView(root, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT));

        LinearLayout meta = new LinearLayout(c);
        meta.setOrientation(LinearLayout.VERTICAL);
        titleView = kluibase.text(c, "", 14, kluibase.TEXT);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        artistView = kluibase.text(c, "", 11, kluibase.TEXT3);
        artistView.setSingleLine(true);
        artistView.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(titleView);
        meta.addView(artistView);
        root.addView(meta, new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 2f));

        prevBtn = btn("上一曲", false, wiredClick(0));
        playBtn = btn("播放", true, playClick());
        nextBtn = btn("下一曲", false, wiredClick(1));
        root.addView(prevBtn, fixedBtn(c));
        root.addView(playBtn, fixedBtn(c));
        root.addView(nextBtn, fixedBtn(c));

        curTime = kluibase.text(c, "0:00", 11, kluibase.TEXT2);
        totTime = kluibase.text(c, "0:00", 11, kluibase.TEXT3);
        seek = buildSeek();
        LinearLayout.LayoutParams curLp =
                new LinearLayout.LayoutParams(
                        LayoutParams.WRAP_CONTENT,
                        LayoutParams.WRAP_CONTENT);
        curLp.leftMargin = kluibase.dp(c, 12);
        root.addView(curTime, curLp);
        root.addView(seek, new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 3f));
        root.addView(totTime);
        // status/mode/cover not shown in transport
        statusView = null; modeBtn = null; queueView = null;
        coverView = null; coverLabel = null;
    }

    private LinearLayout.LayoutParams fixedBtn(Context c) {
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                        kluibase.dp(c, 84),
                        kluibase.dp(c, kluibase.ROW_H));
        lp.leftMargin = kluibase.dp(c, 8);
        return lp;
    }

    private void refreshInjected() {
        boolean wired = sWired;
        boolean hasSong = wired && sHasSong;
        if (titleView != null) titleView.setText(
                hasSong && sTitle != null ? sTitle
                : wired ? "队列为空" : "尚未接线");
        String artist = hasSong && sArtist != null
                ? sArtist
                : wired ? "暂无歌曲" : "歌名/歌手等待基座注入";
        if (transport && sQueueLabel != null
                && sQueueLabel.length() > 0)
            artist = artist + " · " + sQueueLabel;
        if (artistView != null) artistView.setText(artist);
        if (queueView != null) queueView.setText(
                sQueueLabel == null ? "" : sQueueLabel);
        if (modeBtn != null) modeBtn.setText(
                sMode != null && sMode.length() > 0
                        ? sMode : "模式");
        boolean noCb = sCallback == null;
        gate(prevBtn, !noCb && (!wired || sHasPrev));
        gate(nextBtn, !noCb && (!wired || sHasNext));
        gate(modeBtn, !noCb && (!wired || sModeAvail));
        if (coverView != null) {
            coverView.setImageBitmap(sCover);
            if (coverLabel != null) {
                coverLabel.setText(wired
                        ? (hasSong ? "暂无封面" : "队列为空")
                        : "封面待接线");
                coverLabel.setVisibility(sCover == null
                        ? View.VISIBLE : View.GONE);
            }
        }
    }

    private void gate(TextView b, boolean enabled) {
        if (b == null) return;
        // Keep clickable so a tap explains why (toast in
        // wiredClick); alpha carries the disabled look.
        b.setAlpha(enabled ? 1f : 0.45f);
    }

    private int safeDuration() {
        try { return Math.max(0, klplayer.getDuration()); }
        catch (Throwable t) { return 0; }
    }

    private int safePosition() {
        try {
            return Math.max(0, klplayer.getCurrentPosition());
        } catch (Throwable t) { return 0; }
    }

    private void refreshFromPlayer() {
        boolean playing = false;
        try { playing = klplayer.isPlaying(); }
        catch (Throwable ignored) {}
        if (playBtn != null)
            playBtn.setText(playing ? "暂停" : "播放");
        int dur = safeDuration();
        int pos = safePosition();
        if (dur > 0 && pos > dur) pos = dur;
        if (seek != null && !dragging)
            seek.setProgress(dur > 0 ? pos * 1000 / dur : 0);
        if (seek != null) seek.setEnabled(dur > 0);
        if (!dragging && curTime != null)
            curTime.setText(fmt(pos));
        if (totTime != null) totTime.setText(fmt(dur));
        if (statusView != null) {
            String st = "";
            try { st = klplayer.status(); }
            catch (Throwable ignored) {}
            statusView.setText((playing ? "播放中" : "未播放")
                    + (st != null && st.length() > 0
                            ? " · " + st : ""));
        }
    }

    static String fmt(int ms) {
        int s = Math.max(0, ms) / 1000;
        return String.format(Locale.US, "%d:%02d",
                s / 60, s % 60);
    }
}
