import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Paint;
import android.os.BatteryManager;
import android.view.Choreographer;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Word-level karaoke highlight + alignment scheduling (2.9.140).
 *
 * Highlight: current lyric line gets a modifier whose draw block
 * paints a faint blue background, draws the text (accent color),
 * then recolors the not-yet-sung tail to the ordinary
 * non-highlight lyric color (host onSurfaceVariant, fed via
 * setUnsung; 3.0.11 -- the old pale blue #9DB8D2 sat too close
 * to the accent blue, so the whole line read as highlighted)
 * with a SrcIn
 * rect inside an offscreen layer, so the sung part sweeps across
 * like a progress bar, fractional per character. Timing comes
 * from the cached real per-character alignment when present,
 * otherwise pseudo timing: line duration split by character
 * weights (CJK 1, latin/digit .55, space .35, punctuation pause).
 *
 * Alignment model: sherpa-onnx forced alignment, Chinese
 * GMM-HMM (zh-aishell3-pinyin). Measured on the build machine:
 * model pack 32,169,727 bytes, load ~2.1s, RTF 0.011 on speech
 * (4.76s wav aligned in 0.053s). Model + arm64 runtime are NOT
 * in the APK; they download on first priority-mode use into
 * filesDir/klfa with SHA-256 verification. The native engine
 * call itself is not wired in this build (sherpa Kotlin API
 * classes still need dex injection + on-device load test), so
 * 3.0.14: engine wired. Runtime .so + model zip download
 * separately (SHA-256 pinned), extracted to filesDir/klfa,
 * System.load by path, per-line forced alignment over
 * decoded 16kHz mono audio, cached by rid+lyric-text hash,
 * hot-swapped over pseudo timing; any failure keeps pseudo
 * timing and negative-caches 30min. Nothing fakes real
 * alignment results. */
public final class klword {
    private klword() {}
    private static final td1 tick = new td1(0L);
    // 3.0.32 single-writer: exactly one Choreographer ticker.
    // The old check-then-set boolean let setPos (composition)
    // and drawBlock both spawn tickers; each bumped the tick,
    // causing several recompositions/draws per vsync and the
    // sweep state advancing multiple times per frame (user:
    // several processes fighting, double shadow at switches).
    private static final java.util.concurrent.atomic.AtomicBoolean
            ticking = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final Object DRAW_LOCK = new Object();
    private static final Object CACHE_LOCK = new Object();
    private static volatile long lastAdvanceNs = 0L;
    private static volatile long lastPosCall = 0L;
    private static volatile List lines = null;
    private static volatile long posMs = 0L;
    private static volatile String curRid = "";
    private static volatile long[] charTimes = null; // per line cache
    private static volatile int charTimesLine = -1;
    // 3.0.3 item 31: cache key includes the lyric text hash --
    // same rid with corrected/replaced lyrics must not hit the
    // old alignment. Whole file parsed once into memory with
    // negative caching (miss/bad file no longer re-reads the
    // file every frame).
    private static volatile String curTextHash = "";
    private static volatile java.util.Map<Integer, long[]> memCache = null;
    private static volatile String memCacheKey = null;
    private static volatile long lastDrawPos = -1L;
    // 3.0.11 karaoke state: unsung color = non-highlight line
    // color; position interpolation between host updates;
    // held fraction keeps sung highlight on the current line
    // until the next line takes over (no flicker/extinguish).
    private static volatile long unsungColor = 0L;
    private static volatile long anchorPos = -1L;
    private static volatile long anchorAtNs = 0L;
    // 3.0.29 smooth clock (PLL): host pos arrives quantized
    // (~1s steps); old anchor+600ms-cap extrapolation burst
    // ahead then froze 400ms each second (sweep stall in
    // user video) and ran ahead of the singing.
    private static volatile long smoothPos = -1L;
    private static volatile long smoothAtNs = 0L;
    private static volatile boolean playing = false;
    private static volatile long samePosSinceNs = 0L;
    private static volatile int heldLine = -1;
    private static volatile float heldFrac = 0f;
    public static void setUnsung(long color) { unsungColor = color; }
    private static volatile long posChangedAt = 0L;
    private static y11 modCache = null;
    private static final Paint measure = new Paint();

    // Pack constants live in the engine section below.

    private static Context appCtx() {
        try {
            Class<?> c = Class.forName("com.klmusic.app.data.AuthStore");
            Field f = c.getDeclaredField("appContext");
            f.setAccessible(true);
            return (Context) f.get(null);
        } catch (Throwable t) { return null; }
    }
    private static String lyricsStr(String name) {
        try {
            Class<?> c = Class.forName("com.klmusic.app.data.kllyrics");
            Method m = c.getMethod(name);
            m.setAccessible(true);
            Object v = m.invoke(null);
            return v == null ? "" : v.toString();
        } catch (Throwable t) { return ""; }
    }
    private static long lineTime(Object line) {
        try {
            Method m = line.getClass().getMethod("getTimeMs");
            return ((Number) m.invoke(line)).longValue();
        } catch (Throwable t) { return 0L; }
    }
    private static String lineText(Object line) {
        try {
            Method m = line.getClass().getMethod("getText");
            Object v = m.invoke(line);
            return v == null ? "" : v.toString();
        } catch (Throwable t) { return ""; }
    }

    /** Called from di1.c composition entry: store only, never
     *  write snapshot state here (composition is running). */
    public static void setPos(List ls, long pos) {
        long now = System.nanoTime();
        if (ls != lines) { heldLine = -1; heldFrac = 0f; heldLine2 = -1; heldFrac2 = 0f; }
        lines = ls;
        long prev = posMs;
        posMs = pos;
        lastPosCall = now;
        // Seek (jump either way): drop held highlight and
        // interpolation at once so the boundary recomputes
        // from the new position on the next frame, paused
        // or not. Normal advance: mark playing and anchor
        // for smooth per-frame interpolation. Same position
        // repeated: paused, freeze (no extrapolation).
        boolean seekBack = anchorPos >= 0 && pos < prev - 400L;
        if (anchorPos >= 0 && (pos < prev - 400L
                || pos > prev + 5000L)) {
            playing = false;
            heldLine = -1; heldFrac = 0f; heldLine2 = -1; heldFrac2 = 0f;
            effFloor = -1L;
            smoothPos = pos; smoothAtNs = now;
            dispText = "";
            dispLineIdx = -2;
            samePosSinceNs = now;
        } else if (anchorPos >= 0 && pos > prev
                && pos - prev <= 2000L) {
            playing = true;
            samePosSinceNs = 0L;
        } else if (pos == prev) {
            if (samePosSinceNs == 0L) samePosSinceNs = now;
            else if (now - samePosSinceNs > 900000000L)
                playing = false;
        }
        anchorPos = pos;
        // 3.0.36: anchor = when this pos SAMPLE arrived.
        // Same-pos repeats (recomposition between the host's
        // 500ms samples) must not refresh it, or the sample
        // age in effectivePos() would always read ~0 and
        // the clock would lag up to a full sample interval.
        if (pos != prev || anchorAtNs == 0L) anchorAtNs = now;
        ensureTicker();
        String rid = lyricsStr("currentRid");
        String hash = textHash(ls);
        if (!rid.equals(curRid) || !hash.equals(curTextHash)) {
            curRid = rid;
            curTextHash = hash;
            charTimes = null;
            charTimesLine = -1;
            memCache = null;
            memCacheKey = null;
            heldLine = -1; heldFrac = 0f; heldLine2 = -1; heldFrac2 = 0f;
            dispLineIdx = -2; dispText = ""; dispFrac = 0f;
            smoothPos = pos; smoothAtNs = now;
            anchorAtNs = now; // new song: sample age restarts
            lastFracPct = -1;
            maybeSchedule(rid);
        } else if (seekBack && !rid.isEmpty()) {
            // 3.0.35 no result cache: replay / seek back is a
            // fresh realtime run. Drop this song's in-memory
            // results and compute again from the new position,
            //边算边读; nothing is read from disk.
            charTimes = null; charTimesLine = -1;
            memCache = null; memCacheKey = null;
            scheduledKey = "";
            failKey = "";
            alignGen++;
            maybeSchedule(rid);
        } else if (now - lastScheduleCheckNs > 15000000000L) {
            // 3.0.15: re-evaluate every 15s while lyrics page is
            // open. 3.0.14 only scheduled on rid/hash change, so
            // a song first seen before the model was ready (or
            // before priority/charging/token) never aligned.
            lastScheduleCheckNs = now;
            if (!curRid.isEmpty()) maybeSchedule(curRid);
        }
    }
    private static volatile long lastScheduleCheckNs = 0L;
    /** External kick (mode switch / model ready / page open):
     *  clear the one-shot guard + negative cache for the
     *  current song and schedule again right away. */
    public static void kick() {
        // Model page opens / mode switch kick repeatedly;
        // with no cache a blind kick recomputes the whole
        // song and rolls lines back to pseudo. Skip when
        // this song is already scheduled with results in
        // memory; a fresh song / seek-back reschedules via
        // setPos instead.
        String key = curRid + "|" + curTextHash;
        if (key.equals(scheduledKey) && memCache != null
                && key.equals(memCacheKey)
                && !memCache.isEmpty()) {
            int total = 0;
            List ls = lines;
            if (ls != null) for (Object l : ls) {
                String t = lineText(l).trim();
                if (!t.isEmpty() && !isCredit(t)) total++;
            }
            // Complete enough: skip. Partial: allow one
            // throttled recompute (merge keeps done lines).
            if (total == 0
                    || memCache.size() * 10 >= total * 9)
                return;
        }
        scheduledKey = "";
        failKey = "";
        if (!curRid.isEmpty()) maybeSchedule(curRid);
        else if (modelReady()) verifyEngineAsync();
    }
    private static String textHash(List ls) {
        if (ls == null) return "";
        StringBuilder b = new StringBuilder();
        for (Object l : ls) b.append(lineText(l)).append('\n');
        return Integer.toHexString(b.toString().hashCode());
    }
    private static void ensureTicker() {
        if (!ticking.compareAndSet(false, true)) return;
        Choreographer.getInstance().postFrameCallback(
                new Choreographer.FrameCallback() {
            public void doFrame(long t) {
                if (System.nanoTime() - lastPosCall > 3000000000L) {
                    ticking.set(false);
                    return;
                }
                tick.h(t);
                Choreographer.getInstance().postFrameCallback(this);
            }
        });
    }

    // ---------- timing ----------
    /** Intro/credit lines (\u4f5c\u8bcd/\u4f5c\u66f2/\u7f16\u66f2/\u5236\u4f5c/\u6df7\u97f3/\u6bcd\u5e26...):
     *  user wants them swept past quickly, not karaoke-paced,
     *  and the aligner should not waste time on them. */
    private static boolean isCredit(String t) {
        if (t == null) return false;
        String x = t.trim();
        if (x.startsWith("\u300e") || x.contains("\u661f\u66dc\u8ba1\u5212")
                || x.contains("\u542c\u6b4c\u5c31\u5728")) return true;
        String[] kw = {"\u4f5c\u8bcd", "\u4f5c\u66f2", "\u7f16\u66f2",
            "\u5236\u4f5c", "\u6df7\u97f3", "\u6bcd\u5e26",
            "\u548c\u58f0", "\u5408\u6210\u5668", "\u76d1\u5236",
            "\u51fa\u54c1", "\u53d1\u884c", "\u5f55\u97f3",
            "\u540e\u671f", "\u7b56\u5212", "\u7edf\u7b79",
            "\u6f14\u5531", "\u63a8\u5e7f", "\u8425\u9500"};
        for (String k : kw) if (x.contains(k)) return true;
        // 3.0.28: short credit prefixes "word: name" forms
        // (\u8bcd\uff1a / \u66f2\uff1a / OP\uff1a ...) missed by keywords above;
        // user video credits swept for seconds each.
        int colon = x.indexOf('\uff1a');
        if (colon < 0) colon = x.indexOf(':');
        if (colon > 0 && colon <= 6) {
            String pre = x.substring(0, colon).trim();
            String[] pres = {"\u8bcd", "\u66f2", "\u8bcd\u66f2", "OP", "SP",
                "\u6f14\u5531", "\u6b4c\u624b", "\u539f\u5531",
                "\u7f16\u66f2", "\u5236\u4f5c\u4eba", "\u5236\u4f5c",
                "\u63a8\u5e7f\u7b56\u5212", "\u8425\u9500\u63a8\u5e7f"};
            for (String k : pres) if (pre.equals(k)) return true;
        }
        return false;
    }
    private static float weight(char c) {
        // 3.0.26 user: spaces are skipped outright -- they
        // take no sung time, otherwise the boundary drifts
        // out of alignment with the singing.
        if (c == ' ' || c == '\t' || c == '\u3000' || c == '\u00a0') return 0f;
        if (c < 128) {
            if (Character.isLetterOrDigit(c)) return 0.55f;
            return 0.9f; // punctuation pause
        }
        if ("，。！？、；：·…—「」『』（）《》".indexOf(c) >= 0) return 0.9f;
        return 1.0f;
    }
    /** Playback position for this frame: host posMs only
     *  refreshes on recomposition, so while playing
     *  extrapolate from the last anchor (capped 1.2s) for a
     *  smooth per-character sweep; paused/seeked positions
     *  stay frozen exactly where the host put them. */
    private static long effectivePos() {
        long now = System.nanoTime();
        if (!playing || smoothPos < 0L) {
            smoothPos = posMs; smoothAtNs = now;
            return posMs;
        }
        long dt = (now - smoothAtNs) / 1000000L;
        smoothAtNs = now;
        if (dt < 0L) dt = 0L;
        if (dt > 100L) dt = 100L;
        smoothPos += dt;
        // 3.0.36: host samples position every 500ms (o71
        // getCurrentPosition -> state -> setPos), so posMs
        // is FRESH when it changes and then ages 0-500ms.
        // Old target posMs+250 (mid-sample) was behind the
        // real position for the whole second half of every
        // interval, and the asymmetric deadband let a
        // persistent offset survive (desktop sim: steady
        // ~110ms ahead, or up to 120ms behind depending on
        // history -- never actually centred). Aim at
        // posMs + sample age instead: that IS the real
        // position while playing at 1x. Age clamped 600ms
        // so a stalled host feed cannot extrapolate away;
        // paused never reaches here (playing=false returns
        // posMs exactly, no extrapolation).
        long age = anchorAtNs == 0L ? 0L
                : (now - anchorAtNs) / 1000000L;
        if (age < 0L) age = 0L;
        if (age > 600L) age = 600L;
        long target = posMs + age;
        long err = target - smoothPos;
        if (err > 900L || err < -900L) {
            smoothPos = target; // seek / stall resync
        } else if (err > 70L || err < -70L) {
            // dt-normalized catch-up (per-frame err/12 ran
            // 2x faster on 120Hz panels, review P2).
            long step = err * dt / 200L;
            if (step == 0L) step = err > 0 ? 1L : -1L;
            smoothPos += step;
        }
        return smoothPos;
    }
    /** Sung fraction 0..1 of the current line, width-weighted.
     *  Held monotonic within the line: sung characters stay
     *  highlighted (through timing jitter and the gap after
     *  the line finishes) until the next line becomes
     *  current, a seek, or a lyrics reload clears it. */
    static float fraction() {
        List ls = lines;
        if (ls == null || ls.isEmpty()) return 0f;
        long pos = effectivePos();
        int idx = -1;
        // 3.0.24: host marks current line at pos+200ms;
        // select same line here or first ~200ms of each line
        // target stays previous line ~1 (whole-line blue flash
        // now that drawBlock actually runs).
        for (int i = 0; i < ls.size(); i++) {
            if (lineTime(ls.get(i)) <= pos + 200L) {
                // Empty spacer lines must not steal current:
                // they reset held/disp and the sung line then
                // re-sweeps (user: read again after finishing).
                if (!lineText(ls.get(i)).trim().isEmpty())
                    idx = i;
            } else break;
        }
        curLineIdx = idx;
        if (idx < 0) return 0f;
        long start = lineTime(ls.get(idx));
        long end = idx + 1 < ls.size() ? lineTime(ls.get(idx + 1))
                                       : start + 4000L;
        if (end <= start) end = start + 1000L;
        String text = lineText(ls.get(idx));
        curLineText = text;
        curLineDurMs = Math.max(800L, end - start);
        if (text.length() == 0) return 0f;
        float timeFrac;
        // 3.0.28: credits sweep past in 600ms even if a stale
        // real ct exists for the line (ct check used to win).
        boolean preIntro = false;
        for (int i = 0; i < idx; i++) {
            String lt = lineText(ls.get(i)).trim();
            if (!lt.isEmpty() && !isCredit(lt)
                    && !(lt.contains(" - ") && lt.length() <= 40)) {
                preIntro = false; break;
            }
            preIntro = true;
        }
        boolean titleLike = text.contains(" - ")
                && text.length() <= 40;
        if (idx == 0) preIntro = isCredit(text) || titleLike;
        else preIntro = preIntro && titleLike;
        if (isCredit(text) || preIntro) {
            curLineDurMs = 600L;
            float cf = (pos - start) / 600f;
            if (cf < 0f) cf = 0f;
            if (cf > 1f) cf = 1f;
            float rf = held(idx, cf);
            lastFracReal = false;
            lastFracPct = (int) (rf * 100f);
            return rf;
        }
        if (pos >= end - 400L) {
            // Sung line fully lit before the switch, never
            // left partly grey at line end (user report).
            float rf = held(idx, 1f);
            lastFracPct = 100;
            return rf;
        }
        long[] ct = cachedCharTimes(idx, text.length());
        if (ct != null && ct.length > 0
                && !degenerateCt(ct, start, end, text.length())) {
            lastFracReal = true;
            // real alignment: interpolate inside current char
            float chars = 0f;
            // 3.0.29: aligner dumps first chars into the
            // pre-roll/line head (user video: 5 chars lit at
            // 00:00, then stall). Lower-bound each char by a
            // plausible singing schedule so the boundary
            // cannot run ahead of the singing; ct later
            // than the bound (real pauses) is trusted.
            // 3.0.36 lag trim (user: near half the lines
            // lag): onset 250->150 so the first char's
            // bound is exactly start (was start+100, a flat
            // 100ms delay on every accurate line; sim:
            // clustered dump still 0 chars at start, ~2 at
            // +500ms, no pre-light), pace cap 340->260
            // (cap 340 on a line sung at 220ms/char with a
            // trailing gap pushed chars late progressively:
            // sim mean +450ms, last +980ms; cap 260 mean
            // +98ms, and an accurate slow ballad at
            // 340ms/char is untouched since its ct already
            // sits later than the bound).
            long[] adj = new long[ct.length];
            float wTot = 0f;
            for (int i = 0; i < ct.length; i++) {
                int ti3 = i * text.length() / ct.length;
                if (ti3 < text.length())
                    wTot += weight(text.charAt(ti3));
            }
            // pace scales with line speed: fixed pace/char
            // lagged fast/chorus lines and end-400 jumped
            // the remainder lit in one frame (review P1).
            float pace = wTot > 0f
                    ? (end - start - 650L) / wTot : 260f;
            if (pace > 260f) pace = 260f;
            if (pace < 50f) pace = 50f;
            float cumW = 0f;
            for (int i = 0; i < ct.length; i++) {
                int ti2 = i * text.length() / ct.length;
                if (ti2 < text.length())
                    cumW += weight(text.charAt(ti2));
                long bound = start + 150L
                        + (long) ((cumW - 1f) * pace) - 150L;
                adj[i] = Math.max(ct[i], bound);
                if (i > 0 && adj[i] < adj[i - 1])
                    adj[i] = adj[i - 1];
            }
            // 3.0.31 ct tail smoothing: aligner clusters chars
            // then leaves a long gap, so the boundary stalls
            // mid-line and jumps full at the end. Clamp each
            // char duration and rescale the whole line into
            // [adj0, end-400] so progress is monotonic and
            // continuous, no stall/jump. 3.0.36: lo
            // 0.35->0.22x pace (min 60->40ms): the bound
            // above already spreads a head dump at pace
            // slope, so lo mainly stretched genuine fast
            // runs after a pause (sim: 8 chars at 70ms,
            // run-end +185ms old, +87ms new). hi 2.2x kept:
            // it pulls the char after a pause earlier,
            // i.e. anti-lag; raising it would stall the
            // boundary inside pauses.
            if (ct.length > 1) {
                long lo = Math.max(40L, (long) (pace * 0.22f));
                long hi = Math.max(lo + 40L, (long) (pace * 2.2f));
                for (int i = 1; i < adj.length; i++) {
                    long d = adj[i] - adj[i - 1];
                    if (d < lo) adj[i] = adj[i - 1] + lo;
                    else if (d > hi) adj[i] = adj[i - 1] + hi;
                }
                long span = adj[adj.length - 1] + (long) pace - adj[0];
                long avail = Math.max(400L, end - 400L - adj[0]);
                if (span > avail && span > 0) {
                    for (int i = 1; i < adj.length; i++)
                        adj[i] = adj[0]
                                + (adj[i] - adj[0]) * avail / span;
                }
            }
            for (int i = 0; i < ct.length; i++) {
                long cs = adj[i];
                long ce = i + 1 < ct.length ? adj[i + 1] : end;
                // 3.0.26: cap one char's sung span. The last
                // char otherwise stretches to the next line
                // start, so the line never quite finishes and
                // the boundary crawls/re-sweeps during the gap
                // instead of staying fully lit (user report).
                if (ce > cs + 900L) ce = cs + 900L;
                // Space in real alignment: no sung time.
                int ti = ct.length > 0
                        ? i * text.length() / ct.length : i;
                if (ti < text.length()
                        && (text.charAt(ti) == ' '
                            || text.charAt(ti) == '\t'
                            || text.charAt(ti) == '\u3000'
                            || text.charAt(ti) == '\u00a0'))
                    ce = cs;
                if (pos >= ce) chars = i + 1;
                else if (pos > cs && ce > cs)
                    chars = i + (pos - cs) / (float) (ce - cs);
                else break;
            }
            float scaled = chars * text.length()
                    / (float) ct.length;
            float rf = held(idx, widthFraction(text, scaled));
            lastFracPct = (int) (rf * 100f);
            return rf;
        }
        lastFracReal = false;
        // 3.0.3 item 31: cap pseudo-timing line duration. A
        // line followed by a 30s interlude crawled uniformly
        // across the whole gap; sung text finishes at a
        // plausible singing rate (~450ms/char, 2..12s) and holds.
        // 3.0.28: 520ms/char spread pseudo sweep over the
        // whole LRC interval (6s+ lines in user video) so
        // the boundary lagged the singing and only finished
        // at the switch. 3.0.36: cap 420->390ms/char (gap
        // lines: sweep done 390*w instead of 420*w, closer
        // to a plausible sung pace; interval-bound lines
        // unchanged since effEnd=end-400 wins there).
        float wtotal = 0f;
        for (int i = 0; i < text.length(); i++)
            wtotal += weight(text.charAt(i));
        long capMs = Math.max(1400L,
                Math.min(12000L, (long) (wtotal * 390f)));
        long effEnd = Math.min(end - 400L, start + capMs);
        // 3.0.29 onset delay: LRC timestamps sit at/before
        // the vocal onset, pseudo sweep starting exactly at
        // start runs ahead of the singing (user report).
        // 3.0.36: 200-600ms (dur/10) was oversized -- a 6s
        // line waited 600ms then compressed; sim mid-line
        // lag vs uniform sweep 300ms. Now 120-320ms
        // (dur/14): 3s line 214, 4s 285, 6s 320; mid-line
        // lag roughly halves, still never starts at start.
        long onset = start + Math.max(120L,
                Math.min(320L, (end - start) / 14L));
        if (effEnd <= onset + 400L) onset = start;
        curLineDurMs = Math.max(600L, effEnd - onset);
        if (effEnd <= onset) effEnd = end;
        timeFrac = (pos - onset) / (float) (effEnd - onset);
        if (timeFrac < 0f) timeFrac = 0f;
        if (timeFrac > 1f) timeFrac = 1f;
        // map time fraction through character weights
        float total = 0f;
        for (int i = 0; i < text.length(); i++) total += weight(text.charAt(i));
        float target = timeFrac * total;
        float acc = 0f, chars = 0f;
        for (int i = 0; i < text.length(); i++) {
            float w = weight(text.charAt(i));
            if (w == 0f) { chars = i + 1; continue; } // space: skip
            if (acc + w >= target) {
                chars = i + (w > 0 ? (target - acc) / w : 0f);
                break;
            }
            acc += w;
            chars = i + 1;
        }
        float pf = held(idx, widthFraction(text, chars));
        lastFracPct = (int) (pf * 100f);
        return pf;
    }
    private static int heldLine2 = -1;
    private static float heldFrac2 = 0f;
    private static float held(int idx, float frac) {
        // 3.0.26 two-slot hold: line selection can flip-flop
        // at a boundary (host pos quantization); a single
        // slot reset made the finished line re-sweep from
        // zero. Returning to either recent line restores its
        // held fraction, so a sung line stays fully lit
        // until the next line truly takes over.
        if (idx == heldLine) {
            if (frac > heldFrac) heldFrac = frac;
            return heldFrac;
        }
        if (idx == heldLine2) {
            int tl = heldLine; float tf = heldFrac;
            heldLine = heldLine2; heldFrac = heldFrac2;
            heldLine2 = tl; heldFrac2 = tf;
            if (frac > heldFrac) heldFrac = frac;
            return heldFrac;
        }
        heldLine2 = heldLine; heldFrac2 = heldFrac;
        heldLine = idx; heldFrac = frac;
        return heldFrac;
    }
    // 3.0.19: live render state for the model-page diag.
    // 3.0.18 user evidence: cache hit + priority, yet no
    // visible sweep. Degenerate ct (aligner squeezes every
    // char into the first ~1s of a slow line, singing +
    // accompaniment) makes fraction() jump to ~0.92 almost
    // at line start: whole line blue, boundary invisible.
    private static volatile int lastFracPct = -1;
    private static volatile String curLineText = "";
    private static volatile long effFloor = -1L;
    private static volatile float dispFrac = 0f;
    private static volatile long dispAtNs = 0L;
    private static volatile String dispText = "";
    private static volatile int curLineIdx = -1;
    private static volatile int dispLineIdx = -2;
    private static volatile long curLineDurMs = 4000L;
    private static volatile boolean lastFracReal = false;
    /** 3.0.27: trust real ct as-is. The old normalizeCt
     *  stretched any ct spanning <70% of the expected sung
     *  duration out to 85% of it; desktop alignment of the
     *  user video (\u6545\u4e8b) shows healthy lines finish
     *  well before the next line (span 0.6-1.5s on 2.6-3.5s
     *  lines), so stretching lagged the boundary by 1-2s.
     *  Only truly degenerate ct (all chars crushed into
     *  <30% of expected, aligner boundary dump) falls back
     *  to pseudo timing for that line. */
    private static boolean degenerateCt(long[] ct, long start,
                                      long end, int textLen) {
        if (ct.length < 4) return false;
        long expected = Math.min(end - start,
                Math.max(1500L, textLen * 520L));
        long span = ct[ct.length - 1] - ct[0] + 900L; // + last char held
        return expected > 0 && span < expected * 3L / 10L;
    }
    private static float widthFraction(String text, float chars) {
        if (chars <= 0f) return 0f;
        if (chars >= text.length()) return 1f;
        int whole = (int) chars;
        float part = chars - whole;
        measure.setTextSize(48f);
        float total = measure.measureText(text);
        if (total <= 0f) return chars / text.length();
        float sung = measure.measureText(text.substring(0, whole));
        if (whole < text.length()) {
            char c = text.charAt(whole);
            // Space: boundary jumps across the gap at once,
            // never crawls through it (user: skip spaces).
            float cw = measure.measureText(
                    text.substring(whole, whole + 1));
            sung += (c == ' ' || c == '\t' || c == '\u3000'
                        || c == '\u00a0') ? cw : part * cw;
        }
        float f = sung / total;
        return f < 0f ? 0f : (f > 1f ? 1f : f);
    }

    // ---------- realtime results (3.0.35: NO cache) ----------
    // User: engine results are not cached any more, realtime
    // only. Nothing is written to or read from disk: computed
    // lines live only in this in-memory map for the current
    // playback (hot-swap as each line finishes, 边算边读) and
    // are dropped on song change / replay / process death.
    // The model + runtime packs (filesDir/klfa) are untouched.
    public static boolean hasCache(String rid) { return false; }
    private static boolean cacheComplete(String rid) {
        return false;
    }
    /** In-memory only: char times computed this playback. */
    private static long[] cachedCharTimes(int idx, int len) {
        if (charTimesLine == idx && charTimes != null)
            return charTimes;
        String key = curRid + "|" + curTextHash;
        java.util.Map<Integer, long[]> mem = memCache;
        if (mem == null || !key.equals(memCacheKey))
            return null;
        long[] out = mem.get(idx);
        if (out != null) {
            charTimes = out;
            charTimesLine = idx;
        }
        return out;
    }
    public static void saveCache(String rid, String content) {
        saveCacheFor(rid, rid != null && rid.equals(curRid)
                ? curTextHash : "", content);
    }
    /** Publish computed lines to memory only (never disk).
     *  Results for a song no longer current are discarded. */
    public static void saveCacheFor(String rid, String hash,
                                    String content) {
        if (rid == null || !rid.equals(curRid)
                || (hash != null && !hash.isEmpty()
                    && !hash.equals(curTextHash)))
            return;
        java.util.Map<Integer, long[]> mem =
                new java.util.HashMap<Integer, long[]>();
        for (String ln : content.split("\n")) {
            try {
                int colon = ln.indexOf(':');
                if (colon < 0) continue;
                int li = Integer.parseInt(
                        ln.substring(0, colon).trim());
                String[] parts = ln.substring(colon + 1)
                        .split(",");
                long[] out = new long[parts.length];
                for (int i = 0; i < parts.length; i++)
                    out[i] = Long.parseLong(parts[i].trim());
                if (out.length > 0) mem.put(li, out);
            } catch (Throwable ignored) {}
        }
        synchronized (CACHE_LOCK) {
            if (rid.equals(curRid)
                    && (hash == null || hash.isEmpty()
                        || hash.equals(curTextHash))) {
                // Merge into existing results for this song
                // (a re-run publishing its first line must
                // not drop every other line back to pseudo)
                // and key by the caller's rid/hash, never by
                // cur* read inside the lock (song-switch race
                // could label old results with the new key).
                String key = rid + "|"
                        + (hash == null || hash.isEmpty()
                                ? curTextHash : hash);
                if (memCache != null
                        && key.equals(memCacheKey)) {
                    java.util.Map<Integer, long[]> merged =
                            new java.util.HashMap<Integer, long[]>(
                                    memCache);
                    merged.putAll(mem);
                    mem = merged;
                }
                memCache = mem;
                memCacheKey = key;
                charTimes = null;
                charTimesLine = -1;
            }
        }
    }
    /** Delete legacy on-disk word results (pre-3.0.35 cache
     *  dir filesDir/klword). Model files in klfa untouched. */
    private static void purgeLegacyWordCache() {
        try {
            Context c = appCtx();
            if (c == null) return;
            File d = new File(c.getFilesDir(), "klword");
            File[] fs = d.listFiles();
            if (fs != null) for (File f : fs) f.delete();
        } catch (Throwable ignored) {}
    }

    // ---------- model + runtime packs (3.0.14 engine) ----------
    // Two separately downloaded packs, neither in the APK:
    //  - runtime: sherpa-onnx v2.0.4 arm64 static-link JNI .so
    //    (single file, no libonnxruntime dependency), zip 9.8MB
    //  - model: zh-aishell3-pinyin GMM-HMM, repacked as zip
    //    (Android has no bzip2; zip is also smaller), 31.3MB
    // Both SHA-256 pinned here; server config may override the
    // URLs (model.zipUrl / model.runtimeUrl, https only) but
    // never the hashes. Extracted under filesDir/klfa.
    public static final String MODEL_ZIP_URL =
        "https://klmusic.go.altare.global/apk/klfa-model-aishell3.zip";
    public static final long MODEL_ZIP_BYTES = 31329659L;
    public static final String MODEL_ZIP_SHA256 =
        "17364a09c3b26f2a45a020d71bad0bcd5db81a1e1b9368cc6adbada0b018d565";
    public static final String RUNTIME_ZIP_URL =
        "https://klmusic.go.altare.global/apk/klfa-runtime-arm64-v204.zip";
    public static final long RUNTIME_ZIP_BYTES = 9794065L;
    public static final String RUNTIME_ZIP_SHA256 =
        "cd7efaad5db8604c764067cd5fa1f5e4f8b9be65ca05879f4a6e8d92279f1a05";
    public static final long TOTAL_PACK_BYTES =
        MODEL_ZIP_BYTES + RUNTIME_ZIP_BYTES;
    // 3.0.35 user model choice: "zh" Chinese only (existing
    // aishell3 pack) or "all" all-language. sherpa-onnx has
    // no single multilingual FA model; all-language =
    // zh-large-pinyin (AISHELL-3+biaobei+more) + english
    // MFA v3.1.0, chosen per lyric line by language. An
    // existing aishell3 install counts as the Chinese part
    // of all-language, so switching only adds English.
    public static final String ZHLARGE_ZIP_URL =
        "https://klmusic.go.altare.global/apk/klfa-model-zhlarge.zip";
    public static final long ZHLARGE_ZIP_BYTES = 31388209L;
    public static final String ZHLARGE_ZIP_SHA256 =
        "623af8c26e0bc8b71585952478bee078699ddde71e9636fe4122e0f7d78fd46f";
    public static final String ENGLISH_ZIP_URL =
        "https://klmusic.go.altare.global/apk/klfa-model-english.zip";
    public static final long ENGLISH_ZIP_BYTES = 46278212L;
    public static final String ENGLISH_ZIP_SHA256 =
        "5c5fcfb076219d011ac6f88db563c84daa9757bcbecc92311656c5a0ebef2978";
    // 3.0.53 eight languages: zh en ja ko fr de es ru.
    // Each extra MFA pack ~50MB, downloaded on demand the
    // first time a song in that language plays (all eight
    // together ~400MB; page states this honestly).
    public static final String[] LANGS =
        {"ja","ko","fr","de","es","ru"};
    public static final String[] LANG_NAMES =
        {"日文","韩文","法文","德文","西班牙文","俄文"};
    public static final long[] LANG_ZIP_BYTES = {
        46399875L,30846377L,46473697L,
        47085570L,47751784L,49076191L};
    public static final String[] LANG_ZIP_SHA256 = {
        "896aa567a7a4643a0e6621a123cdc398aa989fc5d9f047d7bb618ef02781ae1d","73f9342a83f7352a08cae7a1c54580c56d7d002a24e3609f8585e61ed1d2ba81","1803a19d7935a18d29e0915b6085f34cbb1d1a72d2aa278e89958414befb04c9",
        "b385d2fd2b9c97aff016b1d7229c2e55a11846bb3d0a5487112eb98fb6bdd946","3ad34bf8f6e28d542ee46a40c2ef9b664b1134ef594804ec8243f62de437510c","997320c261f22aabeb6cbeb74fbc0a46dfc113860b648dbbd9b2d3e5f3e436f8"};
    public static String langDirName(String lang) {
        if ("ja".equals(lang)) return "japanese_mfa";
        if ("ko".equals(lang)) return "korean_mfa";
        if ("fr".equals(lang)) return "french_mfa";
        if ("de".equals(lang)) return "german_mfa";
        if ("es".equals(lang)) return "spanish_mfa";
        return "russian_mfa";
    }
    public static File langDir(String lang) {
        File d = modelDir();
        return d == null ? null : new File(d, langDirName(lang));
    }
    public static boolean langReady(String lang) {
        return packComplete(langDir(lang));
    }
    public static String modelChoice() {
        Context c = appCtx();
        if (c == null) return "zh";
        return "all".equals(c.getSharedPreferences(
                "kllyralign", 0).getString("modelChoice", "zh"))
                ? "all" : "zh";
    }
    public static void setModelChoice(String choice) {
        String want = "all".equals(choice) ? "all" : "zh";
        if (want.equals(modelChoice()) && modelReady())
            return; // same choice: no release/recompute
        Context c = appCtx();
        if (c != null) c.getSharedPreferences("kllyralign", 0)
                .edit().putString("modelChoice",
                        "all".equals(choice) ? "all" : "zh")
                .commit();
        // Choice change: abort running job by generation;
        // never release a native aligner mid-compute --
        // defer release until align/verify threads exit.
        alignGen++;
        if (alignBusy || verifying.get()) {
            pendingRelease = true;
        } else synchronized (ENGINE_LOCK) {
            releaseAlignerLocked();
        }
        engineVerified = false;
        charTimes = null; charTimesLine = -1;
        memCache = null; memCacheKey = null;
        scheduledKey = ""; failKey = "";
        bumpModelTick();
    }
    /** Download total for the current choice (fresh). */
    public static long modelTotalBytes() {
        return "all".equals(modelChoice())
                ? RUNTIME_ZIP_BYTES + ZHLARGE_ZIP_BYTES
                        + ENGLISH_ZIP_BYTES
                : TOTAL_PACK_BYTES;
    }

    public static File modelDir() {
        Context c = appCtx();
        return c == null ? null : new File(c.getFilesDir(), "klfa");
    }
    private static File runtimeSo() {
        File d = modelDir();
        return d == null ? null
                : new File(d, "libsherpa-onnx-jni.so");
    }
    private static File zhLargeDir() {
        File d = modelDir();
        return d == null ? null
                : new File(d, "zh-large-pinyin");
    }
    private static File englishDir() {
        File d = modelDir();
        return d == null ? null
                : new File(d, "english-mfa-v3.1.0");
    }
    private static boolean packComplete(File m) {
        return m != null
            && new File(m, "final.alimdl").length() > 1000000L
            && new File(m, "lexicon.txt").length() > 100000L
            && new File(m, "meta.json").exists()
            && new File(m, "tree").length() > 10000L
            && new File(m, "lda.mat").exists();
    }
    /** Chinese model dir in use: large when present. */
    private static File modelFilesDir() {
        File large = zhLargeDir();
        if (packComplete(large)) return large;
        File d = modelDir();
        return d == null ? null
                : new File(d, "zh-aishell3-pinyin");
    }
    /** Engine truly usable: runtime .so + all model files
     *  extracted. This is the honest ready state. */
    public static boolean modelReady() {
        File so = runtimeSo();
        if (so == null || !so.exists()
                || so.length() <= 1000000L) return false;
        if (!packComplete(modelFilesDir())) return false;
        if ("all".equals(modelChoice())
                && !packComplete(englishDir())) return false;
        return true;
    }
    public static boolean engineReady() { return modelReady(); }
    private static boolean modelFilesComplete() {
        return packComplete(modelFilesDir());
    }
    // 3.0.15 honest engine state: files present != engine
    // enabled. verified only after the .so actually loads
    // (from codeCacheDir, see loadSoLocked) and the native
    // aligner constructs; lastError is shown on the model
    // page instead of silently falling back to pseudo timing.
    private static volatile String lastError = "";
    private static volatile boolean engineVerified = false;
    public static String lastError() { return lastError; }
    // 3.0.17 diagnostics: last alignment stage/result, shown
    // on the model page. 3.0.16 could show "engine loaded"
    // while every song silently failed downstream (audio /
    // decode / align / cache) with no visible reason.
    private static volatile String diag = "尚未计算";
    public static String diag() {
        String d = diag;
        if (lastFracPct >= 0 && !curRid.isEmpty())
            d += "\n当前行逐字：" + (lastFracReal
                    ? "真实对齐" : "估算")
                    + "，已唱 " + lastFracPct + "%";
        return d;
    }
    private static void setDiag(String stage) {
        java.text.SimpleDateFormat f =
            new java.text.SimpleDateFormat("HH:mm:ss");
        diag = f.format(new java.util.Date()) + " " + stage;
        bumpModelTick();
    }
    public static boolean engineVerified() {
        return engineVerified && modelReady();
    }
    private static void setLastError(String stage, Throwable t) {
        String m = t == null ? "" : t.getClass().getSimpleName()
                + (t.getMessage() == null ? ""
                        : ": " + t.getMessage());
        if (m.length() > 160) m = m.substring(0, 160);
        lastError = stage + (m.isEmpty() ? "" : "（" + m + "）");
        bumpModelTick();
    }
    private static void setLastError(String msg) {
        lastError = msg == null ? "" : msg;
        bumpModelTick();
    }
    /** Compat for kllyrmenu: downloaded == engine ready now.
     *  The pre-3.0.14 tar.bz2 pack alone does not count (no
     *  bzip2 on Android); those users re-download the zip packs
     *  once from the model page. */
    public static boolean modelPackDownloaded() {
        return modelReady();
    }
    private static volatile boolean modelDownloading = false;
    // Realtime model state: 0 not downloaded, 1 downloading,
    // 2 ready (engine wired), 3 failed.
    private static volatile int modelState = -1;
    private static volatile int modelPct = 0;
    public static int modelState() {
        if (modelDownloading) return 1;
        if (modelReady()) return 2;
        return modelState == 3 ? 3 : 0;
    }
    public static int modelPct() { return modelPct; }
    private static final td1 modelTick = new td1(0L);
    private static volatile long modelTickCount = 0L;
    /** Snapshot read for the COUI progress lambda; returns pct. */
    public static int modelTickRead() {
        modelTick.g();
        return modelPct;
    }
    private static volatile java.util.concurrent.atomic.AtomicBoolean
            modelCancelFlag =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static volatile long modelDoneBytes = 0L;
    public static void cancelModel() {
        modelCancelFlag.set(true);
    }
    private static long dirSize(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        long s = 0L;
        File[] fs = f.listFiles();
        if (fs != null) for (File x : fs) s += dirSize(x);
        return s;
    }
    public static long modelBytesOnDisk() {
        if (modelDownloading) return modelDoneBytes;
        return dirSize(modelDir());
    }
    /** 3.0.35: results are never cached; always 0. */
    public static int cachedCount() { return 0; }
    private static volatile boolean alignBusy = false;
    // Job generation: bumped on seek-back / model switch /
    // delete so a running job aborts at the next line and
    // never publishes stale results; native aligner release
    // is deferred until align+verify threads are out.
    private static volatile int alignGen = 0;
    private static volatile boolean pendingRelease = false;
    private static volatile boolean modelDeleting = false;
    public static boolean alignBusy() { return alignBusy; }
    /** Drop in-memory results + legacy disk cache. */
    public static void clearWordCache() {
        purgeLegacyWordCache();
        charTimes = null; charTimesLine = -1;
        memCache = null; memCacheKey = null;
        scheduledKey = "";
        failKey = "";
        alignGen++;
    }
    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs != null) for (File x : fs) deleteTree(x);
        }
        f.delete();
    }
    public static boolean deleteModel() {
        if (modelDownloading) return false;
        if (alignBusy || verifying.get()) {
            // Abort the running job; user taps delete again
            // once it has wound down (native release must
            // never race compute).
            alignGen++;
            pendingRelease = true;
            setDiag("正在停止逐字计算，稍后再点删除");
            return false;
        }
        modelDeleting = true;
        alignGen++;
        synchronized (ENGINE_LOCK) {
            releaseAlignerLocked();
        }
        File d = modelDir();
        deleteTree(d);
        try {
            Context c = appCtx();
            if (c != null) deleteTree(
                    new File(c.getCodeCacheDir(), "klfa"));
        } catch (Throwable ignored) {}
        engineVerified = false; lastError = "";
        verifyFailedAt = 0L;
        modelDeleting = false;
        modelState = 0; modelPct = 0; modelDoneBytes = 0L;
        bumpModelTick();
        return !modelReady();
    }
    // 3.0.19 crash fix: IllegalStateException "Unsupported
    // concurrent change during composition" (lm1.z/jm1 via
    // Choreographer). setPos runs inside composition and
    // maybeSchedule->setDiag->bumpModelTick wrote snapshot
    // state mid-composition; align/verify threads wrote it
    // concurrently. All tick writes now defer to the main
    // looper next frame, coalesced.
    private static final android.os.Handler MAIN_HANDLER =
            new android.os.Handler(
                    android.os.Looper.getMainLooper());
    private static final java.util.concurrent.atomic.AtomicBoolean
            bumpPending =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static void bumpModelTick() {
        if (!bumpPending.compareAndSet(false, true)) return;
        MAIN_HANDLER.post(new Runnable() {
            public void run() {
                bumpPending.set(false);
                modelTick.h(++modelTickCount);
                try {
                    Class<?> c = Class.forName("kllyrmenu");
                    c.getMethod("bumpModelTick").invoke(null);
                } catch (Throwable ignored) {}
            }
        });
    }
    public static String mode() {
        Context c = appCtx();
        if (c == null) return "background";
        return c.getSharedPreferences("kllyralign", 0)
                .getString("mode", "background");
    }
    private static boolean charging() {
        try {
            Context c = appCtx();
            if (c == null) return false;
            IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            android.content.Intent i = c.registerReceiver(null, f);
            int st = i == null ? 0 : i.getIntExtra(
                    BatteryManager.EXTRA_STATUS, 0);
            return st == BatteryManager.BATTERY_STATUS_CHARGING
                || st == BatteryManager.BATTERY_STATUS_FULL;
        } catch (Throwable t) { return false; }
    }

    // ---------- scheduling ----------
    private static volatile String scheduledKey = "";
    private static volatile Object[] pendingJob = null;
    // 3.0.35 failure cooldown is in-memory only (the old
    // .fail disk file was part of the result cache).
    private static volatile String failKey = "";
    private static volatile long failAtMs = 0L;
    private static volatile String failStageMem = "";
    private static boolean negativeCached(String rid,
                                          String hash) {
        if (!failKey.equals(rid + "|" + hash)) return false;
        long age = System.currentTimeMillis() - failAtMs;
        long ttl = failStageMem.startsWith("align")
                ? 10L * 60L * 1000L
                : failStageMem.startsWith("engine")
                ? 5L * 60L * 1000L
                : 2L * 60L * 1000L;
        return age < ttl;
    }
    private static void writeFail(String rid, String hash,
                                  String stage) {
        failKey = rid + "|" + hash;
        failAtMs = System.currentTimeMillis();
        failStageMem = stage == null ? "" : stage;
    }
    /** Snapshot lines so alignment never reads live UI state. */
    private static Object[] snapshotJob(String rid) {
        List ls = lines;
        if (ls == null || ls.isEmpty()) return null;
        long[] times = new long[ls.size()];
        String[] texts = new String[ls.size()];
        for (int i = 0; i < ls.size(); i++) {
            times[i] = lineTime(ls.get(i));
            texts[i] = lineText(ls.get(i));
        }
        return new Object[]{rid, curTextHash, times, texts,
                Integer.valueOf(alignGen)};
    }
    private static volatile boolean cacheVerChecked = false;
    /** 3.0.35: purge pre-3.0.35 on-disk word results once
     *  per process; realtime only from now on. */
    private static void ensureCacheVersion() {
        if (cacheVerChecked) return;
        cacheVerChecked = true;
        purgeLegacyWordCache();
    }
    private static synchronized void maybeSchedule(final String rid) {
        if (rid == null || rid.isEmpty()) return;
        ensureCacheVersion();
        String key = rid + "|" + curTextHash;
        if (key.equals(scheduledKey)) return;
        if (negativeCached(rid, curTextHash)) {
            setDiag("上次计算失败，冷却中稍后重试"); return;
        }
        boolean priority = "priority".equals(mode());
        // 3.0.35 whole-song precompute on play in both
        // modes (user): background no longer waits for
        // charging; it runs throttled single-thread,
        // current line first, publishing each line, so it
        // does not抢 playback. Priority throttles less.
        if (modelDeleting || !modelReady()) {
            setDiag("模型未下载完整"); return;
        }
        Object[] job = snapshotJob(rid);
        if (job == null) return;
        scheduledKey = key;
        if (alignBusy) { pendingJob = job; return; }
        startAlign(job, priority);
    }
    private static void startAlign(final Object[] job,
                                   final boolean priority) {
        // 3.0.32: realtime + background/pending must never run
        // two alignment jobs at once (both writing cache/diag).
        synchronized (klword.class) {
            if (alignBusy) {
                if (pendingJob != null
                        && scheduledKey.equals(pendingJob[0]
                                + "|" + pendingJob[1]))
                    scheduledKey = "";
                pendingJob = job; return;
            }
            alignBusy = true;
        }
        bumpModelTick();
        Thread th = new Thread(new Runnable() {
            public void run() {
                try {
                    alignSong(job);
                } catch (Throwable ignored) {
                } finally {
                    Object[] next;
                    synchronized (klword.class) {
                        alignBusy = false;
                        next = pendingJob;
                        pendingJob = null;
                    }
                    if (pendingRelease && !verifying.get()) {
                        pendingRelease = false;
                        synchronized (ENGINE_LOCK) {
                            releaseAlignerLocked();
                        }
                    }
                    bumpModelTick();
                    if (next != null && modelReady()
                            && next[0].equals(curRid))
                        startAlign(next,
                                "priority".equals(mode()));
                }
            }
        }, "klword-align");
        th.setPriority(Thread.MAX_PRIORITY - 1); // current line realtime
        th.setDaemon(true);
        th.start();
    }

    // ---------- audio acquisition ----------
    /** Already-downloaded song file via LibraryRepo json
     *  (downloads carry rid + filePath). Null when absent. */
    private static File findDownloaded(String rid) {
        try {
            Context c = appCtx();
            if (c == null) return null;
            File[] fs = c.getFilesDir().listFiles();
            if (fs == null) return null;
            for (File f : fs) {
                if (!f.getName().startsWith("library")
                        || !f.getName().endsWith(".json"))
                    continue;
                StringBuilder sb = new StringBuilder();
                BufferedReader r = new BufferedReader(
                        new InputStreamReader(
                                new FileInputStream(f), "UTF-8"));
                char[] buf = new char[8192];
                int n;
                while ((n = r.read(buf)) > 0)
                    sb.append(buf, 0, n);
                r.close();
                org.json.JSONObject root =
                        new org.json.JSONObject(sb.toString());
                org.json.JSONArray dl =
                        root.optJSONArray("downloads");
                if (dl == null) continue;
                for (int i = 0; i < dl.length(); i++) {
                    org.json.JSONObject o = dl.optJSONObject(i);
                    if (o == null) continue;
                    if (!rid.equals(o.optString("rid")))
                        continue;
                    String path = o.optString("filePath");
                    if (path == null || path.isEmpty()) continue;
                    File af = new File(path);
                    if (af.exists() && af.length() > 100000L)
                        return af;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }
    /** Current playback URL from PlaybackResolver's cache
     *  (the exact full-original source already resolved for
     *  playback; never re-resolve, never a preview). */
    private static java.util.List<String> cachedPlayUrls(String rid) {
        java.util.List<String> fresh =
                new java.util.ArrayList<String>();
        java.util.List<String> stale =
                new java.util.ArrayList<String>();
        try {
            Class<?> c = Class.forName(
                    "com.klmusic.app.data.PlaybackResolver");
            Field f = c.getDeclaredField("cache");
            f.setAccessible(true);
            java.util.Map<?, ?> cache =
                    (java.util.Map<?, ?>) f.get(null);
            if (cache == null) return fresh;
            long now = System.currentTimeMillis();
            for (java.util.Map.Entry<?, ?> e : cache.entrySet()) {
                String key = String.valueOf(e.getKey());
                if (!key.startsWith("kw_" + rid + "|")
                        && !key.equals(rid)) continue;
                Object entry = e.getValue();
                if (entry == null) continue;
                try {
                    long exp = ((Number) entry.getClass()
                            .getMethod("getExpiresAt")
                            .invoke(entry)).longValue();
                    Object src = entry.getClass()
                            .getMethod("getSource").invoke(entry);
                    if (src == null) continue;
                    Object prev = src.getClass()
                            .getMethod("isPreview").invoke(src);
                    if (Boolean.TRUE.equals(prev)) continue;
                    Object url = src.getClass()
                            .getMethod("getUrl").invoke(src);
                    if (url != null
                            && url.toString().startsWith("http"))
                        (exp > now ? fresh : stale)
                                .add(url.toString());
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        // 3.0.15: resolver cache expires in 5min; an expired
        // entry's CDN URL often still works, try it after
        // fresh ones instead of giving up (3.0.14 dead end).
        fresh.addAll(stale);
        // Prefer smaller/faster candidates for alignment:
        // lossless FLAC is big and may be a different master.
        java.util.Collections.sort(fresh,
                new java.util.Comparator<String>() {
            public int compare(String a, String b) {
                return rank(a) - rank(b);
            }
            private int rank(String u) {
                String x = u.toLowerCase();
                if (x.contains(".flac")) return 3;
                if (x.contains(".aac") || x.contains(".m4a"))
                    return 0;
                return 1;
            }
        });
        return fresh;
    }
    private static String cachedPlayUrl(String rid) {
        try {
            Class<?> c = Class.forName(
                    "com.klmusic.app.data.PlaybackResolver");
            Field f = c.getDeclaredField("cache");
            f.setAccessible(true);
            java.util.Map<?, ?> cache =
                    (java.util.Map<?, ?>) f.get(null);
            if (cache == null) return null;
            long now = System.currentTimeMillis();
            for (java.util.Map.Entry<?, ?> e : cache.entrySet()) {
                String key = String.valueOf(e.getKey());
                if (!key.contains(rid)) continue;
                Object entry = e.getValue();
                if (entry == null) continue;
                try {
                    long exp = ((Number) entry.getClass()
                            .getMethod("getExpiresAt")
                            .invoke(entry)).longValue();
                    if (exp <= now) continue;
                    Object src = entry.getClass()
                            .getMethod("getSource").invoke(entry);
                    if (src == null) continue;
                    Object prev = src.getClass()
                            .getMethod("isPreview").invoke(src);
                    if (Boolean.TRUE.equals(prev)) continue;
                    Object url = src.getClass()
                            .getMethod("getUrl").invoke(src);
                    if (url != null
                            && url.toString().startsWith("http"))
                        return url.toString();
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return null;
    }
    private static File downloadAudio(String rid) {
        // Online fetch needs a valid source authorization;
        // silent check, no toast spam from a background job.
        try {
            if (!klauth.hasValidToken()) klauth.ensureModel();
            if (!klauth.hasValidToken()) {
                setLastError("授权未就绪，在线音频已拒绝");
                setDiag("失败：授权未就绪，在线音频已拒绝");
                return null;
            }
        } catch (Throwable ignored) {}
        java.util.List<String> urls = cachedPlayUrls(rid);
        if (urls.isEmpty()) {
            setLastError("没有可用的播放音频地址");
            setDiag("失败：播放缓存里没有这首歌的音频地址");
            return null;
        }
        setDiag("下载播放音频中（" + urls.size() + " 个候选地址）");
        for (String url : urls) {
            File got = downloadAudioFrom(rid, url);
            if (got != null) return got;
        }
        setLastError("播放音频下载失败");
        setDiag("失败：播放音频下载失败（" + lastAudioErr + "）");
        return null;
    }
    private static volatile String lastAudioErr = "";
    private static boolean looksAudio(File f) {
        try {
            java.io.FileInputStream in =
                    new java.io.FileInputStream(f);
            byte[] h = new byte[12];
            int n = in.read(h);
            in.close();
            if (n < 4) return false;
            String m = new String(h, 0, Math.min(n, 4),
                    "ISO-8859-1");
            if (m.startsWith("ID3") || m.equals("fLaC")
                    || m.equals("OggS") || m.startsWith("RIFF"))
                return true;
            if (n >= 8 && new String(h, 4, 4, "ISO-8859-1")
                    .equals("ftyp")) return true;
            // MP3/ADTS frame sync
            return (h[0] & 0xff) == 0xff
                    && (h[1] & 0xe0) == 0xe0;
        } catch (Throwable t) { return false; }
    }
    private static File downloadAudioFrom(String rid, String url) {
        Context c = appCtx();
        if (c == null) return null;
        File dir = new File(c.getCacheDir(), "klfa-audio");
        if (!dir.exists()) dir.mkdirs();
        String safe = rid.replaceAll("[^A-Za-z0-9_-]", "_");
        File out = new File(dir, safe + ".audio");
        if (out.exists() && out.length() > 100000L) {
            if (looksAudio(out)) return out;
            out.delete(); // poison cache (html/truncated)
        }
        File tmp = new File(dir, safe + ".part");
        HttpURLConnection conn = null;
        try {
            String cur = url;
            InputStream in = null;
            for (int hop = 0; hop < 6; hop++) {
                conn = (HttpURLConnection)
                        new URL(cur).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Linux; Android 13)");
                if (cur.contains("music.163.com")
                        || cur.contains("126.net"))
                    conn.setRequestProperty("Referer",
                            "https://music.163.com/");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect(); conn = null;
                    if (loc == null || loc.isEmpty()) {
                        lastAudioErr = "重定向无地址";
                        return null;
                    }
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    lastAudioErr = "HTTP " + code;
                    return null;
                }
                in = conn.getInputStream();
                break;
            }
            if (in == null) {
                lastAudioErr = "重定向次数过多";
                return null;
            }
            FileOutputStream fos = new FileOutputStream(tmp);
            byte[] buf = new byte[65536];
            long total = 0L;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > 80L * 1024L * 1024L)
                    throw new java.io.IOException("audio too big");
                fos.write(buf, 0, n);
            }
            fos.close();
            in.close();
            if (total < 100000L) {
                lastAudioErr = "音频太小 " + total + "B";
                tmp.delete(); return null;
            }
            if (!looksAudio(tmp)) {
                lastAudioErr = "下载内容不是音频";
                tmp.delete(); return null;
            }
            if (out.exists()) out.delete();
            if (!tmp.renameTo(out)) { tmp.delete(); return null; }
            // Keep only the newest alignment audio.
            File[] fs = dir.listFiles();
            if (fs != null) for (File x : fs)
                if (!x.equals(out)) x.delete();
            return out;
        } catch (Throwable t) {
            lastAudioErr = t.getClass().getSimpleName()
                    + (t.getMessage() == null ? ""
                            : ": " + t.getMessage());
            try { tmp.delete(); } catch (Throwable ignored) {}
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---------- decode to 16kHz mono float ----------
    private static float[] decode16k(File file) {
        android.media.MediaExtractor ex =
                new android.media.MediaExtractor();
        android.media.MediaCodec codec = null;
        try {
            ex.setDataSource(file.getAbsolutePath());
            int track = -1;
            android.media.MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                android.media.MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(
                        android.media.MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i; fmt = f; break;
                }
            }
            if (track < 0 || fmt == null) return null;
            ex.selectTrack(track);
            String mime = fmt.getString(
                    android.media.MediaFormat.KEY_MIME);
            codec = android.media.MediaCodec
                    .createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();
            java.io.ByteArrayOutputStream pcm =
                    new java.io.ByteArrayOutputStream();
            android.media.MediaCodec.BufferInfo info =
                    new android.media.MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            int sampleRate = fmt.containsKey(
                    android.media.MediaFormat.KEY_SAMPLE_RATE)
                    ? fmt.getInteger(android.media.MediaFormat
                            .KEY_SAMPLE_RATE) : 44100;
            int channels = fmt.containsKey(
                    android.media.MediaFormat.KEY_CHANNEL_COUNT)
                    ? fmt.getInteger(android.media.MediaFormat
                            .KEY_CHANNEL_COUNT) : 2;
            int pcmEnc = fmt.containsKey("pcm-encoding")
                    ? fmt.getInteger("pcm-encoding")
                    : android.media.AudioFormat.ENCODING_PCM_16BIT;
            long deadline = System.currentTimeMillis() + 180000L;
            while (!outputDone
                    && System.currentTimeMillis() < deadline) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000L);
                    if (inIdx >= 0) {
                        java.nio.ByteBuffer ib =
                                codec.getInputBuffer(inIdx);
                        int size = ex.readSampleData(ib, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0,
                                android.media.MediaCodec
                                        .BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size,
                                    ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000L);
                if (outIdx >= 0) {
                    java.nio.ByteBuffer ob =
                            codec.getOutputBuffer(outIdx);
                    if (info.size > 0 && ob != null) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        byte[] chunk = new byte[info.size];
                        ob.get(chunk);
                        pcm.write(chunk, 0, chunk.length);
                        if (pcm.size() > 15 * 60 * 48000 * 2 * 2)
                            return null; // >15min: refuse
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & android.media.MediaCodec
                            .BUFFER_FLAG_END_OF_STREAM) != 0)
                        outputDone = true;
                } else if (outIdx == android.media.MediaCodec
                        .INFO_OUTPUT_FORMAT_CHANGED) {
                    android.media.MediaFormat of =
                            codec.getOutputFormat();
                    if (of.containsKey(android.media.MediaFormat
                            .KEY_SAMPLE_RATE))
                        sampleRate = of.getInteger(
                            android.media.MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(android.media.MediaFormat
                            .KEY_CHANNEL_COUNT))
                        channels = of.getInteger(
                            android.media.MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey("pcm-encoding"))
                        pcmEnc = of.getInteger("pcm-encoding");
                }
            }
            byte[] raw = pcm.toByteArray();
            if (!outputDone) {
                setLastError("音频解码超时");
                return null;
            }
            boolean isFloat = pcmEnc == android.media.AudioFormat.ENCODING_PCM_FLOAT;
            int bps = isFloat ? 4
                    : pcmEnc == 21 ? 3   // PCM 24-bit packed
                    : pcmEnc == 22 ? 4   // PCM 32-bit
                    : 2;
            int frames = raw.length
                    / (bps * Math.max(1, channels));
            if (frames < sampleRate) return null; // <1s
            float[] mono = new float[frames];
            java.nio.ByteBuffer bb = java.nio.ByteBuffer
                    .wrap(raw).order(java.nio.ByteOrder
                            .LITTLE_ENDIAN);
            for (int i = 0; i < frames; i++) {
                float sum = 0f;
                for (int ch = 0; ch < channels; ch++) {
                    int p = (i * channels + ch) * bps;
                    if (isFloat) sum += bb.getFloat(p);
                    else if (bps == 3) {
                        int v = (raw[p] & 0xff)
                                | ((raw[p + 1] & 0xff) << 8)
                                | (raw[p + 2] << 16);
                        sum += v / 8388608f;
                    } else if (bps == 4)
                        sum += bb.getInt(p) / 2147483648f;
                    else sum += bb.getShort(p) / 32768f;
                }
                mono[i] = sum / channels;
            }
            if (sampleRate == 16000) return mono;
            int outLen = (int) ((long) frames * 16000L
                    / sampleRate);
            float[] out = new float[outLen];
            double step = (double) sampleRate / 16000.0;
            for (int i = 0; i < outLen; i++) {
                double pos = i * step;
                int i0 = (int) pos;
                int i1 = Math.min(i0 + 1, frames - 1);
                float frac = (float) (pos - i0);
                out[i] = mono[i0] * (1f - frac) + mono[i1] * frac;
            }
            return out;
        } catch (Throwable t) {
            setLastError("音频解码失败", t);
            return null;
        } finally {
            try { if (codec != null) { codec.stop();
                    codec.release(); } } catch (Throwable ignored) {}
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    // ---------- native engine ----------
    private static final Object ENGINE_LOCK = new Object();
    private static com.k2fsa.sherpa.onnx.ForcedAligner aligner = null;
    private static com.k2fsa.sherpa.onnx.ForcedAligner alignerEn = null;
    private static final java.util.Map<String,
        com.k2fsa.sherpa.onnx.ForcedAligner> aligners =
        new java.util.HashMap<>();
    private static boolean soLoaded = false;
    private static void releaseAlignerLocked() {
        if (aligner != null) {
            try { aligner.release(); } catch (Throwable ignored) {}
            aligner = null;
        }
        if (alignerEn != null) {
            try { alignerEn.release(); } catch (Throwable ignored) {}
            alignerEn = null;
        }
        for (com.k2fsa.sherpa.onnx.ForcedAligner a
                : aligners.values()) {
            try { a.release(); } catch (Throwable ignored) {}
        }
        aligners.clear();
        if (false) {
        }
    }
    /** 3.0.15 root-cause fix: targetSdk 37 apps cannot
     *  dlopen a .so from the writable filesDir (W^X/SELinux
     *  app_data_file execute denial on Android 10+ / ColorOS);
     *  3.0.14 System.load(filesDir/klfa/...) silently failed
     *  inside a catch-all, so the engine never enabled.
     *  Downloaded code belongs in codeCacheDir: copy the
     *  extracted .so there (size-checked, read-only) and
     *  load from that path. */
    private static File loadableSo() throws Exception {
        Context c = appCtx();
        File src = runtimeSo();
        if (c == null || src == null || !src.exists())
            throw new java.io.IOException("runtime .so missing");
        File dir = new File(c.getCodeCacheDir(), "klfa");
        if (!dir.exists()) dir.mkdirs();
        File dst = new File(dir, "libsherpa-onnx-jni.so");
        if (!dst.exists() || dst.length() != src.length()) {
            File tmp = new File(dir, "libsherpa-onnx-jni.so.tmp");
            java.io.FileInputStream in =
                    new java.io.FileInputStream(src);
            FileOutputStream out = new FileOutputStream(tmp);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.getFD().sync();
            out.close();
            in.close();
            dst.setWritable(true, true);
            if (dst.exists()) dst.delete();
            if (!tmp.renameTo(dst))
                throw new java.io.IOException("copy .so failed");
        }
        dst.setReadable(true, true);
        dst.setExecutable(true, true);
        dst.setWritable(false, false);
        return dst;
    }
    private static com.k2fsa.sherpa.onnx.ForcedAligner getAligner() {
        return getAligner(false);
    }
    private static com.k2fsa.sherpa.onnx.ForcedAligner
            getAligner(boolean english) {
        synchronized (ENGINE_LOCK) {
            if (english && alignerEn != null) return alignerEn;
            if (!english && aligner != null) return aligner;
            File dir = english ? englishDir() : modelFilesDir();
            if (!packComplete(dir)) {
                setLastError(english ? "英文模型文件不完整"
                        : "模型文件不完整");
                return null;
            }
            try {
                if (!soLoaded) {
                    System.load(loadableSo().getAbsolutePath());
                    soLoaded = true;
                }
                com.k2fsa.sherpa.onnx.ForcedAlignerConfig cfg =
                    new com.k2fsa.sherpa.onnx.ForcedAlignerConfig();
                cfg.modelDir = dir.getAbsolutePath();
                cfg.lexicon = new File(dir,
                        "lexicon.txt").getAbsolutePath();
                cfg.debug = false;
                com.k2fsa.sherpa.onnx.ForcedAligner al =
                        new com.k2fsa.sherpa.onnx
                                .ForcedAligner(cfg);
                if (english) alignerEn = al; else aligner = al;
                engineVerified = true;
                lastError = "";
                bumpModelTick();
                return al;
            } catch (Throwable t) {
                engineVerified = false;
                setLastError("引擎加载失败", t);
                return null;
            }
        }
    }
    private static com.k2fsa.sherpa.onnx.ForcedAligner
            getAlignerLang(String lang) {
        if ("zh".equals(lang)) return getAligner(false);
        if ("en".equals(lang)) return getAligner(true);
        synchronized (ENGINE_LOCK) {
            com.k2fsa.sherpa.onnx.ForcedAligner a =
                    aligners.get(lang);
            if (a != null) return a;
            File dir = langDir(lang);
            if (!packComplete(dir)) {
                setLastError(langName(lang)
                        + "模型未下载，正在按需下载");
                downloadLangAsync(lang);
                return null;
            }
            try {
                if (!soLoaded) {
                    System.load(loadableSo().getAbsolutePath());
                    soLoaded = true;
                }
                com.k2fsa.sherpa.onnx.ForcedAlignerConfig cfg =
                    new com.k2fsa.sherpa.onnx.ForcedAlignerConfig();
                cfg.modelDir = dir.getAbsolutePath();
                cfg.lexicon = new File(dir,
                        "lexicon.txt").getAbsolutePath();
                cfg.debug = false;
                a = new com.k2fsa.sherpa.onnx.ForcedAligner(cfg);
                aligners.put(lang, a);
                engineVerified = true;
                bumpModelTick();
                return a;
            } catch (Throwable t) {
                setLastError(langName(lang) + "引擎加载失败", t);
                return null;
            }
        }
    }
    public static String langName(String lang) {
        for (int i = 0; i < LANGS.length; i++)
            if (LANGS[i].equals(lang)) return LANG_NAMES[i];
        return "中文".equals(lang) ? lang
                : "en".equals(lang) ? "英文" : "中文";
    }
    private static final java.util.Set<String> langDl =
        java.util.Collections.synchronizedSet(
                new java.util.HashSet<String>());
    public static void downloadLangAsync(final String lang) {
        int idx = -1;
        for (int i = 0; i < LANGS.length; i++)
            if (LANGS[i].equals(lang)) idx = i;
        if (idx < 0 || langReady(lang) || !langDl.add(lang))
            return;
        final int fi = idx;
        new Thread(new Runnable() { public void run() {
            try {
                if (!klauth.hasValidToken()
                        && !klauth.ensureModel()) return;
                File d = modelDir();
                if (d == null) return;
                if (!d.exists()) d.mkdirs();
                downloadPack(
                    "https://klmusic.go.altare.global/apk/"
                            + "klfa-model-" + lang + ".zip",
                    "klfa-model-" + lang + ".zip",
                    LANG_ZIP_BYTES[fi], LANG_ZIP_SHA256[fi], 0L);
                if (langReady(lang)) {
                    lastError = "";
                    bumpModelTick(); kick();
                }
            } catch (Throwable t) {
                setLastError(langName(lang) + "模型下载失败", t);
            } finally { langDl.remove(lang); }
        } }, "klword-lang-" + lang).start();
    }
    /** Detect lyric line language among the eight. */
    public static String detectLang(String text) {
        int kana=0,hangul=0,cyr=0,cjk=0,latin=0;
        String low = text.toLowerCase();
        for (int i=0;i<text.length();i++) {
            char c=text.charAt(i);
            if (c>=0x3040 && c<=0x30FF) kana++;
            else if (c>=0xAC00 && c<=0xD7A3) hangul++;
            else if (c>=0x0400 && c<=0x04FF) cyr++;
            else if (c>=0x4E00 && c<=0x9FFF) cjk++;
            else if (Character.isLetter(c)) latin++;
        }
        if (kana>=2) return "ja";
        if (hangul>=2) return "ko";
        if (cyr>=3) return "ru";
        if (latin>=3 && latin>cjk*2) {
            if (low.matches(".*[äöüß].*")
                || low.matches(".*\\b(und|die|das|ich|nicht|mit|ist|ein|eine)\\b.*"))
                return "de";
            if (low.matches(".*[ñ¡¿].*")
                || low.matches(".*\\b(el|la|los|las|una|con|por|para|que|de)\\b.*")
                    && low.matches(".*[áéíóú].*"))
                return "es";
            if (low.matches(".*[àâçèêëîïôùûÿœ].*")
                || low.matches(".*\\b(je|tu|les|des|une|est|dans|que|pour|avec)\\b.*"))
                return "fr";
            if (low.matches(".*\\b(el|la|los|las|una|con|por|para)\\b.*"))
                return "es";
            return "en";
        }
        return "zh";
    }
    /** Line language: latin-dominant lines go to the English
     *  model (all-language choice), everything else Chinese.
     *  Mixed lines follow the majority script. */
    private static boolean isEnglishLine(String text) {
        int cjk = 0, latin = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) cjk++;
            else if ((c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')) latin++;
        }
        return latin >= 3 && latin > cjk * 2;
    }
    /** Transcript fed to the aligner: punctuation/brackets
     *  are not in either lexicon and poison the alignment;
     *  English lexicon is lowercase words. mapLine matches
     *  intervals back case-insensitively and spreads the
     *  removed characters between tokens. */
    private static String alignTranscriptLang(String text,
                                              String lang) {
        if ("zh".equals(lang))
            return alignTranscript(text, false);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean keep;
            if ("ja".equals(lang))
                keep = c>=0x3040 && c<=0x30FF;
            else if ("ko".equals(lang))
                keep = c>=0xAC00 && c<=0xD7A3;
            else if ("ru".equals(lang))
                keep = c>=0x0400 && c<=0x04FF;
            else keep = Character.isLetter(c) || c=='\'';
            if (keep) b.append(Character.toLowerCase(c));
            else if (b.length()>0
                    && b.charAt(b.length()-1)!=' ')
                b.append(' ');
        }
        return b.toString().trim().replaceAll(" +"," ");
    }
    private static String alignTranscript(String text,
                                          boolean english) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (english) {
                if ((c >= 'a' && c <= 'z')
                        || (c >= 'A' && c <= 'Z')
                        || c == '\'' || c == ' ')
                    b.append(Character.toLowerCase(c));
                else if (b.length() > 0
                        && b.charAt(b.length() - 1) != ' ')
                    b.append(' ');
            } else {
                if ((c >= 0x4E00 && c <= 0x9FFF)
                        || (c >= 'a' && c <= 'z')
                        || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == ' ')
                    b.append(c);
            }
        }
        return b.toString().trim().replaceAll(" +", " ");
    }

    /** Prove the engine really enables: load .so + construct
     *  the native aligner on a worker thread. Called after
     *  download and when the model page opens with files
     *  present but unverified. */
    private static final java.util.concurrent.atomic.AtomicBoolean
            verifying = new java.util.concurrent.atomic.AtomicBoolean(false);
    // job12-task25: startup/settings now kick verify on
    // every process start / settings tick; a failing
    // engine must not be reloaded every second. Same
    // 60s failure cooldown as klneural.ensure. Cleared
    // on success and on deleteModel (fresh download).
    private static volatile long verifyFailedAt = 0L;
    public static void verifyEngineAsync() {
        if (!modelReady() || engineVerified || alignBusy)
            return;
        if (verifyFailedAt > 0
                && System.currentTimeMillis() - verifyFailedAt
                        < 60000L)
            return;
        if (!verifying.compareAndSet(false, true)) return;
        Thread th = new Thread(new Runnable() {
            public void run() {
              try {
                com.k2fsa.sherpa.onnx.ForcedAligner al =
                        getAligner();
                if (al != null) {
                    // JNI smoke: one short compute must not
                    // throw UnsatisfiedLinkError/NoSuchMethod.
                    try {
                        com.k2fsa.sherpa.onnx.OfflineStream s =
                                al.createStream();
                        float[] tone = new float[16000];
                        for (int i = 0; i < tone.length; i++)
                            tone[i] = (float) (0.1 * Math.sin(
                                    2 * Math.PI * 220 * i / 16000.0));
                        s.acceptWaveform(tone, 16000);
                        al.compute(s, "\u4f60\u597d");
                        s.release();
                        if ("all".equals(modelChoice())) {
                            com.k2fsa.sherpa.onnx.ForcedAligner en =
                                    getAligner(true);
                            if (en == null) {
                                engineVerified = false;
                                verifyFailedAt =
                                        System.currentTimeMillis();
                                return;
                            }
                            com.k2fsa.sherpa.onnx.OfflineStream s2 =
                                    en.createStream();
                            s2.acceptWaveform(tone, 16000);
                            en.compute(s2, "hello");
                            s2.release();
                        }
                    } catch (Throwable t) {
                        engineVerified = false;
                        verifyFailedAt =
                                System.currentTimeMillis();
                        setLastError("引擎自检失败", t);
                        return;
                    }
                    verifyFailedAt = 0L;
                    bumpModelTick();
                    String rid = curRid;
                    if (rid != null && !rid.isEmpty()) kick();
                } else {
                    // getAligner failed (lastError already
                    // set there): start the cooldown.
                    verifyFailedAt = System.currentTimeMillis();
                }
              } finally { verifying.set(false); }
            }
        }, "klword-verify");
        th.setDaemon(true);
        th.start();
    }

    /** Map word-tier intervals onto every character of the
     *  line (hanzi = one interval per char; latin tokens and
     *  punctuation/space spread/interpolate). Returns char
     *  start ms per character, or null when unusable. */
    private static long[] mapLine(String text,
            com.k2fsa.sherpa.onnx.AlignmentInterval[] ivs,
            long segStartMs, long lineStartMs, long segEndMs) {
        int len = text.length();
        long[] out = new long[len];
        java.util.Arrays.fill(out, -1L);
        int cursor = 0;
        long prevEnd = lineStartMs;
        for (com.k2fsa.sherpa.onnx.AlignmentInterval iv : ivs) {
            if (iv.text == null || iv.text.isEmpty()) continue;
            long s = segStartMs + (long) (iv.start * 1000f);
            long e = segStartMs + (long) (iv.end * 1000f);
            if (e < s) e = s;
            int at = text.indexOf(iv.text, cursor);
            if (at < 0) {
                // English intervals are lowercase lexicon
                // words; lyric text may be capitalised.
                String low = text.toLowerCase();
                at = low.indexOf(iv.text.toLowerCase(), cursor);
            }
            if (at < 0) continue;
            // chars before this token (punct/space): spread
            // between previous token end and this start
            for (int i = cursor; i < at; i++) {
                int span = at - cursor;
                out[i] = prevEnd + (s - prevEnd)
                        * (i - cursor + 1) / (span + 1);
            }
            int tl = iv.text.length();
            for (int i = 0; i < tl && at + i < len; i++)
                out[at + i] = s + (e - s) * i / tl;
            cursor = at + tl;
            prevEnd = e;
        }
        if (cursor == 0) return null;
        for (int i = cursor; i < len; i++)
            out[i] = prevEnd + (segEndMs - prevEnd)
                    * (i - cursor + 1) / (len - cursor + 1);
        for (int i = 0; i < len; i++)
            if (out[i] < 0) out[i] = lineStartMs;
        // Squeezed-cluster smoothing: singing held notes make
        // the aligner crush following chars into <50ms slots.
        // Spread a crushed run backwards into the preceding
        // long char (at most 600ms) so highlight does not
        // flash through several chars at once.
        int i = 1;
        while (i < len) {
            if (out[i] - out[i - 1] >= 60L) { i++; continue; }
            int j = i;
            while (j < len && out[j] - out[j - 1] < 60L) j++;
            int run = j - i + 1; // chars i-1..j-1 crushed
            long end = (j < len) ? out[j] : segEndMs;
            long start = Math.max(lineStartMs,
                    Math.min(out[i - 1], end - run * 90L));
            if (end - start > run * 90L)
                start = end - run * 90L;
            for (int k = 0; k < run; k++)
                out[i - 1 + k] = start
                        + (end - start) * k / run;
            i = j;
        }
        // Pace-based floor: fixed 120ms/char pushed fast
        // chorus lines late; scale with the line window.
        long paceFloor = Math.max(45L, Math.min(120L,
                (segEndMs - lineStartMs) / Math.max(1, len) / 2L));
        for (int k = 0; k < len; k++) {
            long floor = lineStartMs + k * paceFloor;
            if (out[k] < floor) out[k] = floor;
        }
        for (int k = 1; k < len; k++)
            if (out[k] < out[k - 1]) out[k] = out[k - 1];
        if (out[0] < lineStartMs - 900L
                || out[len - 1] > segEndMs + 600L)
            return null;
        return out;
    }

    /** Real alignment job. Any failure leaves pseudo timing
     *  in place and writes a 30-minute negative cache; fake
     *  cache data is never written. */
    private static void alignSong(Object[] job) {
        String rid = (String) job[0];
        String hash = (String) job[1];
        long[] times = (long[]) job[2];
        String[] texts = (String[]) job[3];
        final int gen = job.length > 4
                ? ((Integer) job[4]).intValue() : alignGen;
        boolean ok = false;
        String failStage = "align";
        try {
            setDiag("开始计算逐字对齐");
            File audio = findDownloaded(rid);
            boolean tempAudio = false;
            if (audio == null) {
                failStage = "audio";
                audio = downloadAudio(rid);
                tempAudio = audio != null;
            }
            if (audio == null) return;
            if (gen != alignGen || !rid.equals(curRid)) {
                if (tempAudio) audio.delete();
                return;
            }
            setDiag("音频就绪（" + (tempAudio ? "在线下载"
                    : "本地已下载") + "），解码中");
            failStage = "decode";
            float[] samples = decode16k(audio);
            if (samples == null) {
                if (tempAudio) audio.delete();
                setDiag("失败：音频解码失败（" + lastError + "）");
                return;
            }
            if (gen != alignGen || !rid.equals(curRid)) {
                if (tempAudio) audio.delete();
                return;
            }
            setDiag("解码完成 " + (samples.length / 16000)
                    + " 秒，逐行对齐中");
            failStage = "engine";
            com.k2fsa.sherpa.onnx.ForcedAligner al = getAligner();
            if (al == null) return;
            failStage = "align";
            StringBuilder sb = new StringBuilder();
            int nonEmpty = 0, done = 0;
            // 3.0.35 realtime only: no resume from stored
            // results; every run computes from scratch,
            // current line first in priority mode.
            java.util.Set<Integer> already =
                    new java.util.HashSet<Integer>();
            int emptyRes = 0, mapNull = 0, lineExc = 0, skipped = 0;
            String firstExc = "";
            java.util.List<Integer> retryLines =
                    new java.util.ArrayList<Integer>();
            // 3.0.35 whole-song precompute, throttled:
            // starts on play, single align thread, current
            // line first then forward (earlier lines last),
            // every finished line hot-swaps immediately in
            // both modes. Between lines it sleeps in
            // proportion to compute time (background ~1/4
            // core, priority ~2/3 core, less when playback
            // is about to reach uncomputed lines) -- 不要
            // 太快, slight extra perf only, never抢播放.
            boolean priority = "priority".equals(mode());
            int totalNonEmpty = 0;
            for (String t : texts)
                if (t != null && !t.trim().isEmpty()
                        && !isCredit(t.trim()))
                    totalNonEmpty++;
            nonEmpty = totalNonEmpty;
            java.util.Set<Integer> finished =
                    new java.util.HashSet<Integer>();
            for (int pass = 0; pass < 2; pass++) {
            while (true) {
                if (!rid.equals(curRid) || gen != alignGen)
                    break; // song/model changed
                int curIdx = 0;
                for (int i = 0; i < times.length; i++)
                    if (times[i] <= effectivePos() + 200L) curIdx = i;
                int pick = -1;
                for (int i = curIdx; i < texts.length; i++) {
                    String t = texts[i] == null ? ""
                            : texts[i].trim();
                    if (t.isEmpty() || isCredit(t)
                            || finished.contains(i)) continue;
                    if (pass == 1 && !retryLines.contains(i))
                        continue;
                    pick = i; break;
                }
                if (pick < 0) {
                    for (int i = 0; i < curIdx; i++) {
                        String t = texts[i] == null ? ""
                                : texts[i].trim();
                        if (t.isEmpty() || isCredit(t)
                                || finished.contains(i))
                            continue;
                        if (pass == 1
                                && !retryLines.contains(i))
                            continue;
                        pick = i; break;
                    }
                }
                if (pick < 0) break;
                int i = pick;
                finished.add(i);
                String text = texts[i].trim();
                long lineT0 = System.nanoTime();
                long start = times[i];
                long next = i + 1 < times.length
                        ? times[i + 1] : start + 6000L;
                long prevT = i > 0 ? times[i - 1] : start - 2000L;
                long cap = start + Math.max(4000L,
                        text.length() * 1200L + 2000L);
                // Window: lead-in scaled by gap to previous
                // line (never swallow its tail), tail +250ms
                // past next line start so a held last char
                // is not truncated at the boundary.
                long lead = Math.max(120L, Math.min(500L,
                        (start - prevT) / 4L));
                long segStart = Math.max(0L, start - lead);
                long segEnd = Math.min(next + 250L, cap);
                if (pass == 1) {
                    segStart = Math.max(0L, start - 800L);
                    segEnd = Math.min(next + 800L,
                            start + Math.max(6000L,
                                    text.length() * 1600L));
                }
                if (segEnd - segStart >= 400L) {
                int s0 = (int) (segStart * 16L);
                int s1 = (int) Math.min(samples.length,
                        segEnd * 16L);
                if (s1 - s0 >= 6400) {
                float[] seg = new float[s1 - s0];
                System.arraycopy(samples, s0, seg, 0, seg.length);
                String lang = "all".equals(modelChoice())
                        ? detectLang(text) : "zh";
                com.k2fsa.sherpa.onnx.ForcedAligner lineAl =
                        getAlignerLang(lang);
                String transcript =
                        alignTranscriptLang(text, lang);
                com.k2fsa.sherpa.onnx.OfflineStream stream = null;
                try {
                    if (lineAl == null || transcript.isEmpty())
                        throw new IllegalStateException(
                                "no aligner/transcript");
                    stream = lineAl.createStream();
                    stream.acceptWaveform(seg, 16000);
                    com.k2fsa.sherpa.onnx.ForcedAlignmentResult r =
                            lineAl.compute(stream, transcript);
                    if (r == null || r.tiers == null
                            || r.tiers.length < 2) {
                        if (pass == 0) { emptyRes++;
                            retryLines.add(i); }
                    } else {
                    long[] ct = mapLine(text,
                            r.tiers[1].intervals,
                            segStart, start, segEnd);
                    if (ct == null || degenerateCt(ct, start,
                            next, text.length())) {
                        if (pass == 0) { mapNull++;
                            retryLines.add(i); }
                    } else {
                    sb.append(i).append(':');
                    for (int k = 0; k < ct.length; k++) {
                        if (k > 0) sb.append(',');
                        sb.append(ct[k]);
                    }
                    sb.append('\n');
                    done++;
                    if (gen == alignGen)
                        saveCacheFor(rid, hash, sb.toString());
                    setDiag((priority ? "优先" : "后台")
                            + "整首预计算：已算 " + done
                            + "/" + totalNonEmpty
                            + " 行（当前行优先，不缓存）");
                    }
                    }
                } catch (Throwable lineFail) {
                    if (pass == 0) {
                        lineExc++; retryLines.add(i);
                        if (firstExc.isEmpty()) firstExc =
                            lineFail.getClass().getSimpleName()
                            + (lineFail.getMessage() == null ? ""
                                : ": " + lineFail.getMessage());
                    }
                } finally {
                    if (stream != null) {
                        try { stream.release(); }
                        catch (Throwable ignored) {}
                    }
                }
                } else if (pass == 0) skipped++;
                } else if (pass == 0) skipped++;
                // Throttle: sleep proportional to this
                // line's compute time; ease off when the
                // next uncomputed line is imminent.
                long elapsedMs = (System.nanoTime() - lineT0)
                        / 1000000L;
                long sleepMs = priority
                        ? Math.min(40L, elapsedMs / 2L)
                        : Math.min(300L, elapsedMs * 3L + 20L);
                if (pick <= curIdx + 2) sleepMs = 0L; // current+next lines: no throttle, publish realtime
                if (sleepMs > 0L && rid.equals(curRid)) {
                    try { Thread.sleep(sleepMs); }
                    catch (InterruptedException ie) { break; }
                }
            }
            if (pass == 0) {
                if (retryLines.isEmpty()
                        || done >= nonEmpty
                        || !rid.equals(curRid)) break;
                finished.removeAll(retryLines);
            }
            }
            // 3.0.17: save any real partial alignment; lines
            // without real times keep pseudo timing per-line.
            if (done >= 1) {
                saveCacheFor(rid, hash, sb.toString());
                // hot-swap: next draw tick reads real times;
                // reset held fraction so the boundary corrects
                // within the same line instead of staying on
                // the pseudo estimate until the next line
                ok = done * 10 >= nonEmpty * 9;
                if (!ok) failStage = "partial";
                setDiag("计算完成：真实逐字 " + done + "/"
                        + nonEmpty + " 行，实时渲染中（不缓存）"
                        + (ok ? "" : "（不完整行用估算）"));
            } else {
                setDiag("失败：逐行对齐无结果（空结果 "
                        + emptyRes + "，映射失败 " + mapNull
                        + "，异常 " + lineExc
                        + "，跳过 " + skipped
                        + (firstExc.isEmpty() ? ""
                                : "，" + firstExc) + "）");
            }
        } catch (Throwable t) {
            setLastError("逐字对齐失败", t);
        } finally {
            if (!ok && !"partial".equals(failStage)
                    && rid.equals(curRid)
                    && gen == alignGen) {
                writeFail(rid, hash, failStage);
                if (scheduledKey.equals(rid + "|" + hash))
                    scheduledKey = "";
            }
        }
    }

    // ---------- pack download + extract ----------
    private static String sha256Hex(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new FileInputStream(f);
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        in.close();
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest())
            sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }
    private static void extractZip(File zip, File destDir)
            throws Exception {
        String destPath = destDir.getCanonicalPath();
        ZipInputStream zin = new ZipInputStream(
                new FileInputStream(zip));
        ZipEntry entry;
        byte[] buf = new byte[65536];
        while ((entry = zin.getNextEntry()) != null) {
            File out = new File(destDir, entry.getName());
            if (!out.getCanonicalPath().startsWith(
                    destPath + File.separator))
                throw new java.io.IOException("bad zip entry");
            if (entry.isDirectory()) {
                out.mkdirs();
            } else {
                File parent = out.getParentFile();
                if (parent != null) parent.mkdirs();
                FileOutputStream fos = new FileOutputStream(out);
                int n;
                while ((n = zin.read(buf)) > 0)
                    fos.write(buf, 0, n);
                fos.close();
            }
            zin.closeEntry();
        }
        zin.close();
    }
    /** 3.0.15: public class + public invoke. The anonymous
     *  Object subclass was package-private, so kldownload's
     *  reflective invoke threw IllegalAccessException and
     *  download progress stayed 0% forever. */
    public static final class ProgCb {
        private final long base;
        private final long pack;
        private final long total;
        public ProgCb(long base) {
            this(base, base == 0L ? RUNTIME_ZIP_BYTES
                    : MODEL_ZIP_BYTES, TOTAL_PACK_BYTES);
        }
        public ProgCb(long base, long pack, long total) {
            this.base = base; this.pack = pack;
            this.total = Math.max(1L, total);
        }
        public Object invoke(Object f) {
                float frac = f instanceof Number
                        ? ((Number) f).floatValue() : 0f;
                modelDoneBytes = base + (long) (frac * pack);
                int pct = (int) (modelDoneBytes * 100L
                        / total);
                if (pct != modelPct) {
                    modelPct = pct;
                    bumpModelTick();
                }
                return null;
        }
    }
    private static Object progressCb(final long base) {
        return new ProgCb(base);
    }
    private static long downloadTotal = TOTAL_PACK_BYTES;
    private static void downloadPack(String url, String name,
            long bytes, String sha, long base) throws Exception {
        File d = modelDir();
        Class<?> dl = Class.forName("kldownload");
        Method m = dl.getMethod("downloadGeneric",
                String.class, String.class, String.class,
                long.class, Object.class,
                java.util.concurrent.atomic.AtomicBoolean.class);
        Throwable last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                m.invoke(null, url, d.getAbsolutePath(), name,
                        Long.valueOf(bytes),
                        new ProgCb(base, bytes, downloadTotal),
                        modelCancelFlag);
                last = null;
                break;
            } catch (java.lang.reflect.InvocationTargetException e) {
                last = e.getCause() == null ? e : e.getCause();
                if (modelCancelFlag.get()) break;
                if (last instanceof IllegalStateException) break;
                try { Thread.sleep(2000L * (attempt + 1)); }
                catch (InterruptedException ie) { break; }
            }
        }
        if (modelCancelFlag.get())
            throw new java.io.IOException("cancelled");
        if (last != null) throw new Exception(last);
        File out = new File(d, name);
        if (!sha.equals(sha256Hex(out))) {
            out.delete();
            new File(d, name + ".seg").delete();
            throw new java.io.IOException("sha mismatch " + name);
        }
        extractZip(out, d);
        out.delete();
        new File(d, name + ".seg").delete();
    }
    /** Download runtime + model packs (multi-thread segmented
     *  engine, SHA-256 each), extract, enable the engine.
     *  Cancel keeps breakpoints for the next attempt. */
    public static void downloadModel(final Context ctx) {
        if (modelReady()) {
            toast(ctx, engineVerified ? "逐字对齐引擎已启用，不会重复下载"
                    : "逐字模型已下载，正在启用引擎");
            if (!engineVerified) verifyEngineAsync();
            return;
        }
        synchronized (klword.class) {
            if (modelDownloading) {
                toast(ctx, "逐字模型正在下载中");
                return;
            }
            modelDownloading = true;
        }
        // 3.0.13: model download needs source authorization.
        // 3.0.15: do not refuse-and-forget when the token is
        // momentarily expired (3.0.14 auto-download on page
        // open died here silently); wait for authorization
        // in the background, then start automatically.
        if (!klauth.hasValidToken()) {
            toast(ctx, "授权恢复后自动下载逐字模型");
            new Thread(new Runnable() {
                public void run() {
                    for (int i = 0; i < 30; i++) {
                        if (klauth.ensureModel()) break;
                        try { Thread.sleep(2000L); }
                        catch (InterruptedException e) { return; }
                    }
                    modelDownloading = false;
                    if (klauth.hasValidToken())
                        downloadModel(ctx);
                    else {
                        setLastError(
                            "服务器无法连接，逐字模型下载已拒绝");
                        bumpModelTick();
                    }
                }
            }, "klword-gate-wait").start();
            return;
        }
        if (!klauth.gateModel()) {
            modelDownloading = false;
            return;
        }
        modelCancelFlag.set(false);
        modelState = 1; modelPct = 0; modelDoneBytes = 0L;
        bumpModelTick();
        new Thread(new Runnable() {
            public void run() {
                try {
                    File d = modelDir();
                    if (d == null) return;
                    if (!d.exists()) d.mkdirs();
                    String runtimeUrl = klauth.configString(
                            "model.runtimeUrl", RUNTIME_ZIP_URL);
                    if (!runtimeUrl.startsWith("https://"))
                        runtimeUrl = RUNTIME_ZIP_URL;
                    String modelUrl = klauth.configString(
                            "model.zipUrl", MODEL_ZIP_URL);
                    if (!modelUrl.startsWith("https://"))
                        modelUrl = MODEL_ZIP_URL;
                    // 3.0.15: existence is not completeness --
                    // a truncated .so / half-extracted model
                    // used to skip its pack forever and fail
                    // "extract incomplete" on every retry.
                    // 3.0.35 choice: download only missing
                    // packs. zh = runtime + aishell3 (or large
                    // if already present); all = runtime +
                    // Chinese (large fresh, existing aishell3
                    // counts) + English MFA.
                    boolean all = "all".equals(modelChoice());
                    boolean needRuntime = runtimeSo() == null
                            || !runtimeSo().exists()
                            || runtimeSo().length() < 1000000L;
                    boolean needZh = !modelFilesComplete();
                    boolean needEn = all
                            && !packComplete(englishDir());
                    long total = (needRuntime
                                    ? RUNTIME_ZIP_BYTES : 0L)
                            + (needZh ? (all
                                    ? ZHLARGE_ZIP_BYTES
                                    : MODEL_ZIP_BYTES) : 0L)
                            + (needEn ? ENGLISH_ZIP_BYTES : 0L);
                    downloadTotal = Math.max(1L, total);
                    long base = 0L;
                    if (needRuntime) {
                        downloadPack(runtimeUrl,
                                "klfa-runtime.zip",
                                RUNTIME_ZIP_BYTES,
                                RUNTIME_ZIP_SHA256, base);
                        base += RUNTIME_ZIP_BYTES;
                    }
                    modelDoneBytes = base;
                    if (needZh) {
                        if (all) {
                            downloadPack(ZHLARGE_ZIP_URL,
                                    "klfa-model-zhlarge.zip",
                                    ZHLARGE_ZIP_BYTES,
                                    ZHLARGE_ZIP_SHA256, base);
                            base += ZHLARGE_ZIP_BYTES;
                        } else {
                            downloadPack(modelUrl,
                                    "klfa-model.zip",
                                    MODEL_ZIP_BYTES,
                                    MODEL_ZIP_SHA256, base);
                            base += MODEL_ZIP_BYTES;
                        }
                    }
                    modelDoneBytes = base;
                    if (needEn) {
                        downloadPack(ENGLISH_ZIP_URL,
                                "klfa-model-english.zip",
                                ENGLISH_ZIP_BYTES,
                                ENGLISH_ZIP_SHA256, base);
                        base += ENGLISH_ZIP_BYTES;
                    }
                    // legacy pre-3.0.14 pack no longer needed
                    new File(d, "zh-aishell3-pinyin.tar.bz2")
                            .delete();
                    new File(d, "zh-aishell3-pinyin.tar.bz2.seg")
                            .delete();
                    File so = runtimeSo();
                    if (so != null) {
                        so.setReadable(true, true);
                        so.setExecutable(true, true);
                    }
                    if (!modelReady())
                        throw new java.io.IOException(
                                "extract incomplete");
                    modelDoneBytes = downloadTotal;
                    modelState = 2; modelPct = 100;
                    bumpModelTick();
                    // Prove enablement before claiming it:
                    // load .so from codeCacheDir + construct
                    // aligner + JNI smoke, then kick current
                    // song. Failure shows on the model page.
                    verifyEngineAsync();
                    toast(ctx, "逐字模型下载完成，正在启用引擎");
                    kick();
                } catch (Throwable t) {
                    if (modelCancelFlag.get()) {
                        modelState = 0; bumpModelTick();
                        toast(ctx, "逐字模型下载已取消，断点已保留");
                        return;
                    }
                    modelState = 3; bumpModelTick();
                    setLastError("逐字模型下载失败", t);
                    toast(ctx, "逐字模型下载失败："
                            + t.getClass().getSimpleName()
                            + (t.getMessage() == null ? ""
                                    : " " + t.getMessage()));
                } finally {
                    modelDownloading = false;
                    bumpModelTick();
                }
            }
        }, "klword-model").start();
    }
    private static void toast(final Context ctx, final String s) {
        try {
            new android.os.Handler(android.os.Looper.getMainLooper())
                .post(new Runnable() {
                    public void run() {
                        Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show();
                    }
                });
        } catch (Throwable ignored) {}
    }

    // ---------- lyric scroll curve ----------
    private static volatile float scrollVel = 0f;   // signed px/s
    private static volatile float scrollLastRem = 0f;
    private static volatile boolean scrollEntry = false;
    private static volatile long scrollEntryStartNs = 0L;
    /** Two distinct animations share di1.i; do not mix them:
     *  - Playback line-by-line scroll (small step): OLD version
     *    exactly, constant speed capped by maxSpeed, no ease,
     *    no overshoot (pre-3.0.0 formula restored verbatim).
     *  - Entry scroll right after lyrics load (large distance
     *    to the current line): physical spring, stiffness /
     *    damping integrated per frame (semi-implicit Euler,
     *    substepped), so it accelerates from rest, decelerates
     *    near the target and overshoots with a naturally
     *    decaying spring-back. No fixed-duration tween.
     *    omega=16 rad/s, zeta=0.58 -> settle ~0.45s, ~10%
     *    overshoot: faster overall than the 3.0.0 curve.
     *  remaining px, max speed px/s, dt s -> step px. */
    public static float scrollStep(float remaining, float maxSpeed, float dt) {
        float rem = Math.abs(remaining);
        if (rem < 0.5f) {
            scrollVel = 0f; scrollLastRem = 0f; scrollEntry = false;
            return remaining;
        }
        boolean flip = scrollLastRem != 0f
                && Math.signum(remaining) != Math.signum(scrollLastRem);
        boolean fresh = scrollLastRem == 0f
                || rem > Math.abs(scrollLastRem) + 40f;
        // 3.0.32: an entry spring older than 800ms is stale;
        // a new playback line switch must use the constant
        // curve, not keep fighting the spring state.
        if (scrollEntry && rem <= 320f
                && scrollEntryStartNs != 0L
                && System.nanoTime() - scrollEntryStartNs
                        > 800000000L) {
            scrollEntry = false; scrollVel = 0f;
            scrollLastRem = 0f; fresh = true;
        }
        if (fresh && !flip) {
            // new scroll animation starts: classify by distance.
            // One lyric line is ~90-180px; entry after load is
            // several lines. Threshold 320px keeps playback
            // (even a two-line jump) on the old curve.
            scrollEntry = rem > 320f;
            if (scrollEntry)
                scrollEntryStartNs = System.nanoTime();
            scrollVel = 0f;
        }
        // flip with small remaining = spring overshoot crossing
        // the target: keep entry mode and velocity, spring pulls
        // it back. flip with large remaining = new direction.
        if (flip && rem > 320f) { scrollEntry = true;
            scrollEntryStartNs = System.nanoTime(); scrollVel = 0f; }
        scrollLastRem = remaining;
        if (!scrollEntry) {
            // old version, verbatim: min(maxSpeed*dt, |rem|)*sign
            float step = Math.min(maxSpeed * 2.0f * dt, rem);
            return Math.signum(remaining) * step;
        }
        // physical spring: a = k*x - c*v, x = remaining (signed)
        final float k = 256f;        // stiffness, omega^2 (16^2)
        final float c = 18.56f;      // damping, 2*zeta*omega
        float x = remaining;
        float v = scrollVel;
        int sub = Math.max(1, (int) Math.ceil(dt / 0.004f));
        float h = dt / sub;
        for (int i = 0; i < sub; i++) {
            float a = k * x - c * v;
            v += a * h;
            if (v > 3000f) v = 3000f;
            if (v < -3000f) v = -3000f;
            x -= v * h;
        }
        scrollVel = v;
        scrollLastRem = x;
        return remaining - x;
    }

    // ---------- highlight modifier ----------
    private static final pe0 offscreenBlock = new pe0() {
        public Object invoke(Object o) {
            ro1 r = (ro1) o;
            r.f(1); // compositingStrategy = Offscreen
            return null;
        }
    };
    /** Current line text without advancing any state (peek
     *  uses the same smooth clock +200ms selection as
     *  fraction(), but writes nothing). */
    // 3.0.35: no time-based peek cache. The old 8ms cache
    // could still report the previous line on the first
    // frame after the host had already composed the next
    // line in accent (current) colour, so that line drew
    // stale = no unsung overlay = one whole-line accent
    // flash, a colour no unread line has (user report:
    // next line colour inconsistent at line start). Peek
    // now recomputes every draw from cached line times
    // (reflection once per lyrics list, not per frame).
    private static volatile List peekTimesFor = null;
    private static volatile long[] peekTimes = null;
    private static volatile boolean[] peekNonEmpty = null;
    private static int peekCurrentIdx() {
        List ls = lines;
        if (ls == null || ls.isEmpty()) return -1;
        long[] times = peekTimes;
        boolean[] nonEmpty = peekNonEmpty;
        if (peekTimesFor != ls || times == null
                || times.length != ls.size()) {
            times = new long[ls.size()];
            nonEmpty = new boolean[ls.size()];
            for (int i = 0; i < ls.size(); i++) {
                times[i] = lineTime(ls.get(i));
                nonEmpty[i] = !lineText(ls.get(i)).trim().isEmpty();
            }
            peekTimes = times;
            peekNonEmpty = nonEmpty;
            peekTimesFor = ls;
        }
        long pos = playing && smoothPos >= 0L ? smoothPos : posMs;
        int idx = -1;
        for (int i = 0; i < times.length; i++) {
            if (times[i] <= pos + 200L) {
                if (nonEmpty[i]) idx = i;
            } else break;
        }
        return idx;
    }
    /** Host current line, host formula exactly: last line
     *  with time <= sampled posMs + 200 (di1, pos sampled
     *  every 500ms; empty lines not skipped). The host
     *  composes that line accent + layer alpha 1.0 and all
     *  others unsung + 0.72, so the unsung overlay must be
     *  gated on THIS index, not the smooth-clock peek:
     *  peek ahead painted 0.72 overlay under host 0.72
     *  layer = 0.518 too淡 before the switch; host ahead
     *  left the new accent line with no overlay = accent
     *  flash. Gating on hostIdx kills both windows. */
    private static int hostCurrentIdx() {
        List ls = lines;
        if (ls == null || ls.isEmpty()) return -1;
        peekCurrentIdx(); // ensure times cache built
        long[] times = peekTimes;
        if (times == null || peekTimesFor != ls) return -1;
        // Host formula (di1): last line with
        // 0 < time <= pos+200; before the first such line
        // it falls back to the first time>0 line and
        // composes THAT as current (accent) through the
        // intro. Replicate exactly or the intro line
        // shows accent / double-alpha (review P1).
        int idx = -1;
        for (int i = 0; i < times.length; i++) {
            if (times[i] > 0L && times[i] <= posMs + 200L)
                idx = i;
        }
        if (idx < 0) {
            for (int i = 0; i < times.length; i++) {
                if (times[i] > 0L) { idx = i; break; }
            }
        }
        return idx;
    }
    // 3.0.32 identity-bound draw: the old singleton modifier
    // painted the global sweep on ANY node still carrying it.
    // At a line switch the old line (scrolling/shrinking out)
    // and the new line could both draw in one frame, each
    // advancing disp/held/smooth state and both showing the
    // sweep -- old residual + new highlight together (user:
    // multiple processes fighting). Now each modifier is
    // bound to its line text; a stale bound node draws plain
    // content only and never touches sweep state. The one
    // current node is the single writer per frame.
    private static pe0 makeDrawBlock(final String boundText,
            final int boundIdx) {
      return new pe0() {
        public Object invoke(Object o) {
            sr0 scope = (sr0) o;
            tick.g(); // redraw every frame while lyrics visible
            // 3.0.2 item 13: draw renews the ticker while
            // playing. 3.0.3 item 39: when the position stops
            // advancing (paused / page left open), stop
            // renewing after 2s so the per-frame ticker sleeps
            // instead of waking every vsync forever; setPos
            // with a new position restarts it.
            long now = System.nanoTime();
            if (posMs != lastDrawPos) {
                lastDrawPos = posMs;
                posChangedAt = now;
            }
            if (now - posChangedAt < 2000000000L) {
                lastPosCall = now;
                ensureTicker();
            }
            // Pause freeze: host position unchanged in draw
            // for 600ms means paused (or host stopped
            // feeding); stop extrapolating so the boundary
            // freezes instead of running ahead.
            if (playing && now - posChangedAt > 900000000L)
                playing = false;
            long size = scope.B().s();
            float w = Float.intBitsToFloat((int) (size >> 32));
            float h = Float.intBitsToFloat((int) (size & 4294967295L));
            if (w <= 0f || h <= 0f) { scope.a(); return null; }
            // 3.0.32 single-line long lyrics: host maxLines=1,
            // overflow Visible. The karaoke progress is bound
            // to this line component: frac, horizontal scroll
            // offset, text and pale sweep are computed in this
            // one draw pass and painted under ONE canvas
            // translate, so progress can never separate from
            // the line while it scrolls (user requirement).
            // Identity = line index (duplicate chorus lines and
            // empty-note lines can never both be writers; before
            // the first line every line is stale/plain).
            int peekIdx = peekCurrentIdx();
            int hostIdx = hostCurrentIdx();
            boolean writer = boundIdx >= 0
                    && boundIdx == peekIdx;
            // Paint stale = host did not compose this line
            // as current (unsung + 0.72 layer already exact
            // unread colour, no overlay). Host-current line
            // always gets the overlay: frac 0 before the
            // smooth clock arrives, dispFrac while singing,
            // 1 after smooth clock moved on.
            boolean stale = boundIdx < 0 || boundIdx != hostIdx;
            float frac = peekIdx < boundIdx ? 0f : 1f;
            String paintText = boundText == null ? "" : boundText;
            if (writer) {
            synchronized (DRAW_LOCK) {
            long advNs = System.nanoTime();
            if (boundIdx >= 0 && boundIdx == dispLineIdx
                    && lastAdvanceNs != 0L
                    && advNs - lastAdvanceNs < 3000000L) {
                // Duplicate draw within the same vsync (extra
                // ticker/recomposition): reuse, never advance
                // the sweep twice in one frame.
                frac = dispFrac; paintText = dispText;
            } else {
            float target = fraction();
            // 3.0.22: boundary moves pixel-by-pixel inside a
            // character, never whole-char flash. Rate-limit +
            // exponential approach per frame; snap on line
            // change / seek (target far below display).
            long nowNs = System.nanoTime();
            boolean lineChanged = curLineIdx != dispLineIdx
                    || !curLineText.equals(dispText);
            if (lineChanged) {
                boolean flipBack = curLineIdx >= 0
                        && dispLineIdx > curLineIdx;
                dispLineIdx = curLineIdx;
                dispText = curLineText;
                // Boundary flip-back to the previous line must
                // not restart its sweep (reread); only a true
                // forward line change / seek snaps to target.
                if (!flipBack || target > dispFrac)
                    // New line must not appear already part-blue
                    // while the old line is still scrolling out
                    // (double-shadow at switch); catch up fast.
                    // 3.0.31 smooth: new line starts at 0 and
                    // glides up; snapping to 6% flashed blue.
                    dispFrac = flipBack ? target : 0f;
            } else if (target > dispFrac) {
                float dtMs = dispAtNs == 0L ? 16f
                        : (nowNs - dispAtNs) / 1000000f;
                if (dtMs < 1f) dtMs = 1f;
                if (dtMs > 100f) dtMs = 100f;
                // exponential glide: position quantization /
                // ct hot-swap steps are spread over several
                // frames, never a one-frame jump. 3.0.36
                // tau 45->25ms: ramp lag 28->8ms-equivalent
                // (sim, 3s line); a 0.5 step still settles
                // under the unchanged maxStep cap, so no
                // whole-char flash, and the age-anchored
                // clock target is smoother than the old
                // quantized one this glide was hiding.
                float step = (target - dispFrac)
                        * Math.min(1f, dtMs / 25f);
                float maxStep = dtMs * Math.max(0.0025f,
                        8.0f / curLineDurMs);
                if (step > maxStep) step = maxStep;
                dispFrac += step;
                if (target >= 0.995f && dispFrac > 0.99f)
                    dispFrac = 1f;
            }
            // 3.0.26: same line never moves backward. A
            // target reset (boundary flip-flop, alignment
            // arriving mid-line) used to snap dispFrac down
            // and re-sweep the same line; seeks reset via
            // setPos clearing dispLineIdx/dispText instead.
            dispAtNs = nowNs;
            lastAdvanceNs = advNs;
            frac = dispFrac;
            paintText = curLineText;
            }
            }
            }
            if (writer && curLineIdx != boundIdx) {
                // fraction crossed a boundary this frame:
                // state advanced once; paint by host gating
                // (host-current + smooth ahead = fully lit,
                // host-current + smooth behind = unsung).
                frac = curLineIdx < boundIdx ? 0f : 1f;
                paintText = boundText == null ? "" : boundText;
            }
            float density0 = 1f;
            try { density0 = scope.getDensity(); }
            catch (Throwable t) {}
            float pad = Math.min(h * 0.32f, w * 0.06f);
            measure.setTextSize(48f);
            measure.setTypeface(stale
                    ? android.graphics.Typeface.DEFAULT
                    : android.graphics.Typeface.DEFAULT_BOLD);
            float m48 = paintText.isEmpty() ? 0f
                    : measure.measureText(paintText);
            // Calibrated: h-based estimate alone under-reads by
            // ~30% (padding); kind size by density is the floor,
            // h-based (scaled) covers large font settings.
            float kindPx = (stale ? 15.5f : 20.5f) * density0;
            float hPx = Math.max(12f, (h - 2f * pad) / 1.35f) * 1.3f;
            float fontPx = Math.max(kindPx,
                    Math.min(hPx, kindPx * 1.5f));
            float textW = m48 * fontPx / 48f * 1.03f;
            float textLeft = textW > 0f ? (w - textW) / 2f : 0f;
            // 3.0.34: the line component is fillMaxWidth and
            // the lyric list has no horizontal content padding,
            // so component x=0 / x=w ARE the screen edges
            // (before, wrap-content width made the fade land
            // on the lyric ends mid-screen). Fade zone ~28dp
            // at each screen edge. A line only scrolls when
            // it truly exceeds the screen (estimate guard
            // +6dp so a near-fit/short line never scrolls or
            // fades); short lines stay centred and still.
            float fade = Math.min(28f * density0, w * 0.09f);
            boolean longLine = textW > w + 6f * density0;
            float offset = 0f;
            if (longLine && !stale && writer) {
                // Wait for the sung boundary to reach the
                // target position (75% width) before moving:
                // offset stays 0 (centred, still) until then,
                // then the line glides left keeping the
                // boundary pinned at 75%, and stops once the
                // tail is fully clear of the right fade zone
                // (no overscroll, tail never faded at line
                // end). Offset derives from the same smoothed
                // frac this frame, same canvas translate as
                // text + sweep (progress bound to the line).
                float boundary = textLeft + frac * textW;
                offset = w * 0.75f - boundary;
                float minOff = (w - fade) - (textLeft + textW);
                if (offset > 0f) offset = 0f;
                if (offset < minOff) offset = minOff;
            }
            qk canvas = null;
            try { canvas = scope.e.e.c; } catch (Throwable t) {}
            if (canvas == null) { offset = 0f; stale = true; }
            if (canvas != null) {
                canvas.l(); // save
                canvas.q(0f, 0f, w, h); // clip to line component
                if (offset != 0f) canvas.e(offset, 0f); // translate
            }
            try {
            scope.a(); // drawContent (accent text), scrolled
            // 3.0.98: paint sung part accent blue ourselves
            // (SrcIn, glyph shape only) so black theme shows
            // the same blue verbatim sweep as white, even if
            // host accent/unsung repaint would wash it out.
            if (!stale && frac > 0f && textW > 0f) {
                float sungW = Math.min(frac, 1f) * textW;
                long sTop = ((long) Float.floatToRawIntBits(textLeft) << 32)
                        | (Float.floatToRawIntBits(0f) & 4294967295L);
                long sSz = ((long) Float.floatToRawIntBits(sungW) << 32)
                        | (Float.floatToRawIntBits(h) & 4294967295L);
                scope.i(0xFF2F7BFF00000000L, sTop, sSz, 1f, sa0.e, 5);
            }
            if (!stale && frac < 1f && textW > 0f) {
                long pale = unsungColor != 0L ? unsungColor
                        : 0xFF8E8E9300000000L;
                float x = textLeft + frac * textW;
                float tailW = textLeft + textW - x;
                if (tailW > 0f) {
                    long topLeft = ((long) Float.floatToRawIntBits(x) << 32)
                            | (Float.floatToRawIntBits(0f) & 4294967295L);
                    long tail = ((long) Float.floatToRawIntBits(tailW) << 32)
                            | (Float.floatToRawIntBits(h) & 4294967295L);
                    // 3.0.35 unsung alpha = 0.72, exactly the
                    // host graphicsLayer alpha for non-current
                    // lines (th1: current 1.0, others 0.72).
                    // The current line's layer alpha is 1.0, so
                    // painting the unsung tail at alpha 1 made
                    // the whole next line at frac=0 visibly
                    // darker/stronger than every unread line
                    // (same unsung RGB, wrong alpha; user
                    // report). SrcIn with src alpha 0.72 gives
                    // glyph alpha 0.72 x glyph coverage, the
                    // identical composite unread lines get from
                    // their 0.72 layer. The next line therefore
                    // starts in the exact unread colour and only
                    // the sung sweep brightens to accent.
                    scope.i(pale, topLeft, tail, 0.72f, sa0.e, 5); // SrcIn
                    // Swept white light: OVERLAY highlight, never
                    // a covering rect. Alpha=1 premixed white-blue
                    // SrcIn strips on the swept side only lighten
                    // glyph pixels at full alpha (shape preserved,
                    // no half character hidden, unswept untouched).
                    if (x > textLeft + 2f) {
                        int shineStrips = 12;
                        float shineW = 11f * density0;
                        for (int si = 0; si < shineStrips; si++) {
                            float t = si / (float) shineStrips;
                            float sx = x - shineW + shineW * t;
                            if (sx < textLeft) continue;
                            float mix = 0.55f * t * t;
                            int rC = (int) (0x5B + (0xFF - 0x5B) * mix);
                            int gC = (int) (0xA8 + (0xFF - 0xA8) * mix);
                            int bC = (int) (0xF5 + (0xFF - 0xF5) * mix);
                            long col = ((long) ((0xFF << 24)
                                    | (rC << 16) | (gC << 8) | bC) << 32);
                            float sw = shineW / shineStrips + 0.5f;
                            long stl = ((long) Float
                                    .floatToRawIntBits(sx) << 32)
                                    | (Float.floatToRawIntBits(0f)
                                            & 4294967295L);
                            long ssz = ((long) Float
                                    .floatToRawIntBits(sw) << 32)
                                    | (Float.floatToRawIntBits(h)
                                            & 4294967295L);
                            scope.i(col, stl, ssz, 1f, sa0.e, 5);
                        }
                    }
                }
            }
            } finally {
                if (canvas != null) canvas.i(); // restore always
            }
            if (textW > 0f && fade > 0f) {
                // Screen-edge fade only (~28dp, smaller than
                // the 56dp vertical fade): DstOut strips at
                // x=0 / x=w (the screen edges, see above),
                // only where lyric content actually enters
                // the edge zone, strength scaled by how deep
                // it penetrates. A centred short line whose
                // ends stay clear of both zones gets no fade
                // at all; a near-fit line gets only a light
                // edge fade; hidden content gets the full
                // gradient. Stale long lines fade at both
                // screen edges, stale short lines not at all.
                float leftPen = fade - (textLeft + offset);
                float rightPen = (textLeft + offset + textW)
                        - (w - fade);
                float leftStr = leftPen / fade;
                if (leftStr > 1f) leftStr = 1f;
                if (leftStr > 0f)
                    leftStr = leftStr * (0.35f + 0.65f * leftStr);
                float rightStr = rightPen / fade;
                if (rightStr > 1f) rightStr = 1f;
                if (rightStr > 0f)
                    rightStr = rightStr * (0.35f + 0.65f * rightStr);
                int strips = 14;
                for (int i2 = 0; i2 < strips; i2++) {
                    float t = i2 / (float) strips;
                    float base = (1f - t) * (1f - t);
                    float sw = fade / strips + 0.5f;
                    if (leftStr > 0.01f) {
                        float x = fade * t;
                        long tl = ((long) Float.floatToRawIntBits(x) << 32)
                                | (Float.floatToRawIntBits(0f) & 4294967295L);
                        long sz = ((long) Float.floatToRawIntBits(sw) << 32)
                                | (Float.floatToRawIntBits(h) & 4294967295L);
                        scope.i(0xFF00000000000000L, tl, sz,
                                base * leftStr, sa0.e, 8); // DstOut
                    }
                    if (rightStr > 0.01f) {
                        float x = w - fade * (t + 1f / strips);
                        long tl = ((long) Float.floatToRawIntBits(x) << 32)
                                | (Float.floatToRawIntBits(0f) & 4294967295L);
                        long sz = ((long) Float.floatToRawIntBits(sw) << 32)
                                | (Float.floatToRawIntBits(h) & 4294967295L);
                        scope.i(0xFF00000000000000L, tl, sz,
                                base * rightStr, sa0.e, 8); // DstOut
                    }
                }
            }
            return null;
        }
      };
    }
    private static final java.util.Map<String, y11> modCacheByText =
            new java.util.LinkedHashMap<String, y11>(64, 0.75f, true);
    public static y11 modifierFor(String text, int idx) {
        if (text == null) text = "";
        String key = idx + "|" + text;
        synchronized (modCacheByText) {
            y11 m = modCacheByText.get(key);
            if (m == null) {
                // 3.0.34 fillMaxWidth first: component spans
                // the screen so draw x=0/w are screen edges;
                // host TextAlign is Center, text stays centred.
                m = yy1.b(v11.e, 1f);
                m = gh.m(m, offscreenBlock);
                m = yk2.p(m, makeDrawBlock(text, idx));
                modCacheByText.put(key, m);
                while (modCacheByText.size() > 128) {
                    java.util.Iterator<String> it =
                            modCacheByText.keySet().iterator();
                    it.next(); it.remove();
                }
            }
            return m;
        }
    }
    public static y11 modifier() {
        if (modCache == null) {
            y11 m = yy1.b(v11.e, 1f);
            m = gh.m(m, offscreenBlock);
            m = yk2.p(m, makeDrawBlock(null, -1));
            modCache = m;
        }
        return modCache;
    }
}
