// NOTE: no package decl on purpose -- root package like
// klchat (smali Lklchathist;), used by klchatpage.
/** Chat history manual pagination state (job13-task27).
 *
 *  Pure logic, no Android deps, so it can be unit-tested
 *  on the JVM. The page owns the views/requests; this
 *  class owns the cursor and the load state machine:
 *   - firstId = smallest loaded message id = the
 *     `before=` cursor for the next older page;
 *   - lastId = largest loaded id (poll cursor mirror);
 *   - beginLoad() is the double-tap / concurrency gate:
 *     it returns the cursor exactly once per load and 0
 *     while loading, exhausted, or nothing is loaded;
 *   - loadFail() keeps the cursor untouched so a retry
 *     re-requests the same page;
 *   - loadOk()/noteInitial() decide exhaustion from the
 *     server hasMoreBefore flag when present, else from
 *     a short page (< PAGE), else from an all-duplicate
 *     page (old server ignoring before=) so the client
 *     never loops requesting the same page forever.
 *  Message ids are server-issued monotonic integers, so
 *  id order is time order and before=<firstId> can
 *  neither repeat nor skip a visible message. */
public final class klchathist {
    public static final int PAGE = 50;

    private long firstId = 0L;
    private long lastId = 0L;
    private boolean loading = false;
    private boolean exhausted = false;
    private boolean failed = false;

    public void reset() {
        firstId = 0L;
        lastId = 0L;
        loading = false;
        exhausted = false;
        failed = false;
    }

    /** Record a message now shown on screen (any page,
     *  any direction). Only widens [firstId, lastId]. */
    public void noteShown(long id) {
        if (id <= 0L) return;
        if (firstId == 0L || id < firstId) firstId = id;
        if (id > lastId) lastId = id;
    }

    public long firstId() { return firstId; }
    public long lastId() { return lastId; }
    public boolean loading() { return loading; }
    public boolean exhausted() { return exhausted; }
    public boolean failed() { return failed; }

    public boolean canLoad() {
        return firstId > 0L && !loading && !exhausted;
    }

    /** Start one older-page load. Returns the before=
     *  cursor, or 0 when the tap must be ignored
     *  (already loading / exhausted / nothing loaded). */
    public long beginLoad() {
        if (!canLoad()) return 0L;
        loading = true;
        failed = false;
        return firstId;
    }

    /** Older page arrived. rawCount = messages in the
     *  response, insertedCount = newly shown after
     *  de-duplication. Cursor advance happens through
     *  noteShown() while inserting, before this call. */
    public void loadOk(int rawCount, int insertedCount,
            boolean hasMoreKnown, boolean hasMore) {
        loading = false;
        failed = false;
        if (rawCount <= 0) {
            // Empty page: truly no earlier messages.
            exhausted = true;
        } else if (insertedCount <= 0) {
            // All-duplicate page (job35-task92): the
            // server did not honour before= (old build
            // still deployed) and returned the latest
            // page again. That is NOT the end of
            // history -- marking exhausted here is what
            // showed 没有更早消息了 with only the
            // latest 50 on screen. Treat it as a failed
            // load: cursor untouched, next pull retries
            // the same page once the server is updated.
            failed = true;
        } else if (hasMoreKnown) {
            exhausted = !hasMore;
        } else if (rawCount < PAGE) {
            exhausted = true;
        }
    }

    /** Older page failed: keep every shown message and
     *  the exact same cursor; the next tap retries the
     *  same page. */
    public void loadFail() {
        loading = false;
        failed = true;
    }

    /** First page (latest PAGE) arrived: decide whether
     *  an older page can exist at all. */
    public void noteInitial(int rawCount,
            boolean hasMoreKnown, boolean hasMore) {
        if (rawCount <= 0) {
            exhausted = true;
        } else if (hasMoreKnown) {
            exhausted = !hasMore;
        } else if (rawCount < PAGE) {
            exhausted = true;
        }
    }

    public static long parseId(String s) {
        if (s == null) return 0L;
        try {
            long v = Long.parseLong(s.trim());
            return v > 0L ? v : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }
}
