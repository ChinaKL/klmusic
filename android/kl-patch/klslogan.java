import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Rotating warm line under the KL Music title.
 *
 * Soft-fix A (小字 tick): current() used to derive the line purely
 * from the wall clock, but the host (c70) only reads it during
 * composition -- with no snapshot state changing, an idle home
 * screen never recomposed, so the line never rotated until some
 * unrelated state change happened to recompose the title, then it
 * jumped. Now a daemon ticker aligned to the 20s bucket boundary
 * bumps a snapshot tick (same td1 mechanism as klpoll); the host
 * reads tick() in composition next to current(), so rotation
 * recomposes exactly the title. The ticker sleeps to the next
 * boundary (one wakeup per 20s, no busy polling) and is started
 * lazily exactly once. current() still derives from the clock, so
 * it is correct even before the ticker's first bump and after the
 * process was frozen in the background. */
public final class klslogan {
    private klslogan() {}
    private static final String[] LINES = {
        "今天有好好吃饭吗",
        "来听点音乐放松吧",
        "累了就歇一会儿",
        "今天也要开开心心的",
        "喝口水，慢慢来",
        "愿你今天顺顺利利",
        "把烦恼先放一放",
        "听首歌，充充电",
        "记得早点休息哦",
        "生活明朗，万物可爱",
        "慢慢走，沿途有风景",
        "你已经很努力啦"
    };
    private static final long BUCKET_MS = 20000L;
    private static final td1 tickState = new td1(0L);
    private static final AtomicLong tickCount = new AtomicLong(0L);
    private static final AtomicBoolean tickerStarted = new AtomicBoolean(false);
    private static volatile long lastReadMs = 0L;

    /** Snapshot tick for the host to read in composition; changes
     *  once per bucket so the title recomposes and re-reads
     *  current(). */
    public static long tick() {
        lastReadMs = System.currentTimeMillis();
        ensureTicker();
        return tickState.g();
    }

    public static String current() {
        lastReadMs = System.currentTimeMillis();
        ensureTicker();
        long bucket = System.currentTimeMillis() / BUCKET_MS;
        int idx = (int) (bucket % LINES.length);
        if (idx < 0) idx += LINES.length;
        return LINES[idx];
    }

    private static void ensureTicker() {
        if (!tickerStarted.compareAndSet(false, true)) return;
        Thread t = new Thread(new Runnable() {
            public void run() {
                long lastBucket = System.currentTimeMillis() / BUCKET_MS;
                while (true) {
                    long now = System.currentTimeMillis();
                    long nextBoundary = (now / BUCKET_MS + 1L) * BUCKET_MS;
                    long sleep = nextBoundary - now + 50L;
                    if (sleep < 50L) sleep = 50L;
                    try { Thread.sleep(sleep); }
                    catch (InterruptedException e) { return; }
                    long bucket = System.currentTimeMillis() / BUCKET_MS;
                    if (bucket != lastBucket) {
                        lastBucket = bucket;
                        tickState.h(tickCount.incrementAndGet());
                    }
                    // 3.0.3 item 39: title off-screen (no read
                    // for 60s) -> stop waking every 20s; next
                    // tick()/current() restarts the ticker.
                    if (System.currentTimeMillis() - lastReadMs
                            > 60000L) {
                        tickerStarted.set(false);
                        return;
                    }
                }
            }
        }, "klslogan");
        t.setDaemon(true);
        t.start();
    }
}
