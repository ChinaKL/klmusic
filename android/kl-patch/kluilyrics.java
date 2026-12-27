// NOTE: no package decl on purpose -- root package,
// same convention as kluisearch/kluichat/kluishell.
// KLUI lyrics page (job30 task84). Presentation only,
// built on kluibase palette/metrics (no second
// palette). Lyric lines are injected by the base via
// setState() (existing kllyrics.load / klword sync
// logic is NOT rewritten here); the highlighted line
// follows klplayer.getCurrentPosition() -- the same
// source kluiplayback reads -- so page switches keep
// progress and lyric position consistent. Default
// state honestly shows not-wired / no-lyrics, never
// fake lyric lines.
import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public final class kluilyrics extends FrameLayout {

    public static final int STATE_EMPTY = 0;
    public static final int STATE_LOADING = 1;
    public static final int STATE_READY = 2;
    public static final int STATE_ERROR = 3;
    public static final int STATE_NO_LYRICS = 4;

    /** Base wiring: retry after error / no-lyrics. */
    public interface Callback {
        void onRetry();
    }

    private static volatile int sState = STATE_EMPTY;
    private static volatile List<String[]> sLines = null;
    private static volatile String sMessage = null;
    private static volatile Callback sCallback = null;
    private static final List<WeakReference<kluilyrics>>
            LIVE = new ArrayList<WeakReference<kluilyrics>>();

    private final Handler handler =
            new Handler(Looper.getMainLooper());
    private LinearLayout listBox;
    private ScrollView scroll;
    private TextView playBtn, curTime, totTime, notice;
    private SeekBar seek;
    private boolean dragging = false;
    private boolean ticking = false;
    private int currentLine = -1;
    private final List<TextView> lineViews =
            new ArrayList<TextView>();
    private final List<Long> lineStarts =
            new ArrayList<Long>();
    private final List<Long> lineEnds =
            new ArrayList<Long>();
    private final List<String> lineTexts =
            new ArrayList<String>();
    // Per-line word times (ms), one per non-space char,
    // or null when base supplied none.
    private final List<long[]> lineWordTimes =
            new ArrayList<long[]>();

    private final Runnable tick = new Runnable() {
        public void run() {
            refreshFromPlayer();
            if (ticking) handler.postDelayed(this, 100);
        }
    };

    public kluilyrics(Context ctx) {
        super(ctx);
        build();
        synchronized (LIVE) {
            LIVE.add(new WeakReference<kluilyrics>(this));
        }
        render();
        refreshFromPlayer();
    }

    /** Shell mount: lyrics route page. */
    public static View createView(Activity act) {
        return new kluilyrics(act);
    }

    public void setCallback(Callback cb) {
        setSharedCallback(cb);
    }

    /** Static form for base wiring (shell reflection
     *  may not keep an instance). */
    public static void setSharedCallback(Callback cb) {
        sCallback = cb;
    }

    /** Inject lyric state. Row forms (decimal ms):
     *  {startMs, text} line-level;
     *  {startMs, text, endMs} adds in-line sweep
     *  interpolated over non-space chars (spaces take
     *  no time) -- an approximation, not alignment;
     *  {startMs, text, endMs, wordTimesCsv} true word
     *  sweep: csv of ms, one per non-space char.
     *  message is error/notice detail, may be null.
     *  Any thread; rendering hops to main. Rows are
     *  defensively copied and sorted by startMs. */
    public void setState(int state, List<String[]> lines,
            String message) {
        setSharedState(state, lines, message);
    }

    public static void setSharedState(int state,
            List<String[]> lines, String message) {
        List<String[]> copyLines = null;
        if (lines != null) {
            copyLines = new ArrayList<String[]>();
            for (String[] r : lines)
                if (r != null) copyLines.add(r.clone());
            Collections.sort(copyLines,
                    new Comparator<String[]>() {
                public int compare(String[] a, String[] b) {
                    return Long.compare(parseMs(a, 0),
                            parseMs(b, 0));
                }
            });
        }
        sState = state; sLines = copyLines;
        sMessage = message;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(
                    new Runnable() {
                public void run() { renderAll(); }
            });
            return;
        }
        renderAll();
    }

    private static long parseMs(String[] row, int i) {
        if (row == null || i >= row.length
                || row[i] == null) return 0L;
        try { return Long.parseLong(row[i].trim()); }
        catch (Throwable t) { return 0L; }
    }

    private static void renderAll() {
        List<kluilyrics> copy = new ArrayList<kluilyrics>();
        synchronized (LIVE) {
            for (int i = LIVE.size() - 1; i >= 0; i--) {
                kluilyrics v = LIVE.get(i).get();
                if (v == null) LIVE.remove(i); else copy.add(v);
            }
        }
        for (kluilyrics v : copy) v.render();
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

    private void build() {
        Context c = getContext();
        setBackgroundColor(kluibase.BG0);
        int pad = kluibase.dp(c, kluibase.PAGE_PAD);
        // Landscape column: fixed header, flex lyric
        // scroll, fixed progress row -- no overlap.
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, kluibase.dp(c, 12), pad,
                kluibase.dp(c, 12));
        addView(root, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT));

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(kluibase.text(c, "歌词", 20,
                kluibase.TEXT));
        notice = kluibase.text(c, "", 11, kluibase.WARNING);
        LinearLayout.LayoutParams nlp =
                new LinearLayout.LayoutParams(
                        0, LayoutParams.WRAP_CONTENT, 1f);
        nlp.leftMargin = kluibase.dp(c, 12);
        head.addView(notice, nlp);
        root.addView(head, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                kluibase.dp(c, 32)));

        scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        listBox = new LinearLayout(c);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, kluibase.dp(c, 12), 0,
                kluibase.dp(c, 12));
        scroll.addView(listBox, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(kluibase.hairline(c));

        LinearLayout prog = new LinearLayout(c);
        prog.setOrientation(LinearLayout.HORIZONTAL);
        prog.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams plp =
                new LinearLayout.LayoutParams(
                        LayoutParams.MATCH_PARENT,
                        LayoutParams.WRAP_CONTENT);
        plp.topMargin = kluibase.dp(c, 8);
        playBtn = kluibase.primaryButton(c, "播放",
                new OnClickListener() {
            public void onClick(View v) {
                try {
                    if (klplayer.isPlaying())
                        klplayer.pause();
                    else klplayer.start();
                } catch (Throwable ignored) {}
                handler.postDelayed(new Runnable() {
                    public void run() {
                        refreshFromPlayer();
                    }
                }, 120);
            }
        });
        LinearLayout.LayoutParams blp =
                new LinearLayout.LayoutParams(
                        kluibase.dp(c, 84),
                        kluibase.dp(c, kluibase.ROW_H));
        prog.addView(playBtn, blp);
        curTime = kluibase.text(c, "0:00", 12,
                kluibase.TEXT2);
        totTime = kluibase.text(c, "0:00", 12,
                kluibase.TEXT3);
        seek = new SeekBar(c);
        seek.setMax(1000);
        seek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s,
                    int p, boolean fromUser) {}
            public void onStartTrackingTouch(SeekBar s) {
                dragging = true;
            }
            public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                int dur = safeDuration();
                if (dur > 0) {
                    try {
                        klplayer.seekTo(dur
                                * s.getProgress() / 1000);
                    } catch (Throwable ignored) {}
                }
            }
        });
        LinearLayout.LayoutParams curLp =
                new LinearLayout.LayoutParams(
                        LayoutParams.WRAP_CONTENT,
                        LayoutParams.WRAP_CONTENT);
        curLp.leftMargin = kluibase.dp(c, 12);
        prog.addView(curTime, curLp);
        prog.addView(seek, new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f));
        prog.addView(totTime);
        root.addView(prog, plp);
    }

    private void render() {
        if (listBox == null) return;
        lineViews.clear();
        lineStarts.clear();
        lineEnds.clear();
        lineTexts.clear();
        lineWordTimes.clear();
        currentLine = -1;
        listBox.removeAllViews();
        Context c = getContext();
        int state = sState;
        List<String[]> lines = sLines;
        if (notice != null) {
            String m = sMessage;
            notice.setText(state == STATE_READY
                    && m != null ? m : "");
        }
        if (state == STATE_LOADING) {
            stateBlock("歌词加载中…",
                    "正在按现有歌词逻辑加载", null);
        } else if (state == STATE_ERROR) {
            stateBlock("歌词加载失败",
                    sMessage != null ? sMessage
                            : "请稍后重试", "重试");
        } else if (state == STATE_NO_LYRICS) {
            stateBlock("暂无歌词",
                    sMessage != null ? sMessage
                            : "这首歌没有可用歌词", "重试");
        } else if (state == STATE_READY
                && lines != null && !lines.isEmpty()) {
            for (String[] row : lines) {
                if (row == null || row.length < 2) continue;
                long start = parseMs(row, 0);
                long end = row.length > 2
                        ? parseMs(row, 2) : 0L;
                String text = row[1] == null ? "" : row[1];
                TextView t = kluibase.text(c, text,
                        17, kluibase.TEXT3);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, kluibase.dp(c, 8), 0,
                        kluibase.dp(c, 8));
                listBox.addView(t,
                        new LinearLayout.LayoutParams(
                                LayoutParams.MATCH_PARENT,
                                LayoutParams.WRAP_CONTENT));
                lineViews.add(t);
                lineStarts.add(start);
                lineEnds.add(end > start ? end : 0L);
                lineTexts.add(text);
                lineWordTimes.add(row.length > 3
                        ? parseWordTimes(row[3]) : null);
            }
            if (lineViews.isEmpty())
                stateBlock("暂无歌词", "歌词数据为空", "重试");
        } else {
            // EMPTY / READY-without-lines: honest
            // not-wired state, never fake lines.
            stateBlock("歌词尚未接线",
                    "等待基座注入现有歌词数据", null);
        }
        refreshFromPlayer();
    }

    private void stateBlock(String title, String detail,
            String actionLabel) {
        Context c = getContext();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(0, kluibase.dp(c, 48), 0,
                kluibase.dp(c, 48));
        TextView t = kluibase.text(c, title, 18,
                kluibase.TEXT);
        t.setGravity(Gravity.CENTER);
        col.addView(t);
        TextView d = kluibase.text(c, detail, 13,
                kluibase.TEXT2);
        d.setGravity(Gravity.CENTER);
        d.setPadding(0, kluibase.dp(c, 8), 0,
                kluibase.dp(c, 16));
        col.addView(d);
        if (actionLabel != null) {
            TextView b = kluibase.secondaryButton(c,
                    actionLabel, new OnClickListener() {
                public void onClick(View v) {
                    Callback cb = sCallback;
                    if (cb != null) {
                        try { cb.onRetry(); }
                        catch (Throwable ignored) {}
                    }
                }
            });
            b.setAlpha(sCallback == null ? 0.45f : 1f);
            col.addView(b, new LinearLayout.LayoutParams(
                    kluibase.dp(c, 120),
                    kluibase.dp(c, kluibase.ROW_H)));
        }
        listBox.addView(col, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));
    }

    private int safeDuration() {
        try { return Math.max(0, klplayer.getDuration()); }
        catch (Throwable t) { return 0; }
    }

    private void refreshFromPlayer() {
        boolean playing = false;
        int pos = 0;
        try {
            playing = klplayer.isPlaying();
            pos = Math.max(0, klplayer.getCurrentPosition());
        } catch (Throwable ignored) {}
        int dur = safeDuration();
        if (dur > 0 && pos > dur) pos = dur;
        if (playBtn != null)
            playBtn.setText(playing ? "暂停" : "播放");
        if (seek != null) {
            seek.setEnabled(dur > 0);
            if (!dragging)
                seek.setProgress(dur > 0
                        ? pos * 1000 / dur : 0);
        }
        if (curTime != null)
            curTime.setText(kluiplayback.fmt(pos));
        if (totTime != null)
            totTime.setText(kluiplayback.fmt(dur));
        highlight(pos);
    }

    private void highlight(int posMs) {
        if (lineViews.isEmpty()) return;
        int idx = -1;
        for (int i = 0; i < lineStarts.size(); i++) {
            if (lineStarts.get(i) <= posMs) idx = i;
            else break;
        }
        boolean changed = idx != currentLine;
        if (changed) {
            currentLine = idx;
            for (int i = 0; i < lineViews.size(); i++) {
                TextView t = lineViews.get(i);
                boolean cur = i == idx;
                if (!cur) t.setText(lineTexts.get(i));
                t.setTextColor(cur ? kluibase.TEXT2
                        : kluibase.TEXT3);
                t.setTypeface(cur ? Typeface.DEFAULT_BOLD
                        : Typeface.DEFAULT);
                t.setTextSize(cur ? 20 : 17);
            }
        }
        if (idx >= 0) applyWordSweep(idx, posMs);
        if (!changed) return;
        if (idx >= 0 && scroll != null) {
            final TextView target = lineViews.get(idx);
            scroll.post(new Runnable() {
                public void run() {
                    int y = target.getTop()
                            - scroll.getHeight() / 2
                            + target.getHeight() / 2;
                    scroll.smoothScrollTo(0, Math.max(0, y));
                }
            });
        }
    }

    private static long[] parseWordTimes(String csv) {
        if (csv == null || csv.trim().isEmpty())
            return null;
        String[] parts = csv.split(",");
        long[] out = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            try { out[i] = Long.parseLong(parts[i].trim()); }
            catch (Throwable t) { return null; }
        }
        return out;
    }

    /** Word sweep on the current line. True word times
     *  when base injected them; else endMs interpolation
     *  over non-space chars (spaces take no time); else
     *  whole line accent (line-level only). klword's
     *  aligned charTimes are private with only a Compose
     *  modifier outlet, so a View page cannot read them --
     *  base must inject wordTimesCsv for true逐字. */
    private void applyWordSweep(int idx, int posMs) {
        String text = lineTexts.get(idx);
        long[] wt = lineWordTimes.get(idx);
        long start = lineStarts.get(idx);
        long end = lineEnds.get(idx);
        if (wt == null && end <= start) {
            lineViews.get(idx).setTextColor(kluibase.ACCENT);
            return;
        }
        int nonSpace = 0;
        for (int i = 0; i < text.length(); i++)
            if (!Character.isWhitespace(text.charAt(i)))
                nonSpace++;
        int sungByInterp = -1;
        if (wt == null) {
            float frac = (float) (posMs - start)
                    / (float) (end - start);
            if (frac < 0f) frac = 0f;
            if (frac > 1f) frac = 1f;
            sungByInterp = (int) (frac * nonSpace);
        }
        SpannableString sp = new SpannableString(text);
        int seen = 0;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i)))
                continue;
            boolean sung = wt != null
                    ? (seen < wt.length && wt[seen] <= posMs)
                    : seen < sungByInterp;
            sp.setSpan(new ForegroundColorSpan(sung
                    ? kluibase.ACCENT : kluibase.TEXT2),
                    i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            seen++;
        }
        lineViews.get(idx).setText(sp);
    }
}
