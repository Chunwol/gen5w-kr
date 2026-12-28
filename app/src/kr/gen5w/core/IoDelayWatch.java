package kr.gen5w.core;

/**
 * Tracks jobs executed on the io thread and flags phone guidance updates that waited >= {@link #THRESHOLD_MS}
 * in the io queue before being handled, naming the io job that occupied the thread beforehand.
 * Pure Java 7, io thread only, rate-limited, never includes coordinates.
 */
public final class IoDelayWatch {
    public static final long THRESHOLD_MS = 800L;
    public static final long RATE_LIMIT_MS = 5000L;
    private static final int HISTORY = 8;

    private final String[] names = new String[HISTORY];
    private final long[] starts = new long[HISTORY];
    private final long[] ends = new long[HISTORY];
    private int count;
    private int cursor;
    private String lastFinished = "none";
    private long lastLogMs = Long.MIN_VALUE;

    /** Records one completed io job using the same monotonic clock as {@link #checkGuidanceWait}. */
    public void recordJob(String name, long startMs, long endMs) {
        String safe = (name == null || name.isEmpty()) ? "unknown" : name;
        names[cursor] = safe;
        starts[cursor] = startMs;
        ends[cursor] = Math.max(startMs, endMs);
        cursor = (cursor + 1) % HISTORY;
        if (count < HISTORY) count++;
        lastFinished = safe;
    }

    /**
     * Checks whether a phone guidance update waited too long before starting on io.
     *
     * @param queuedAtMs monotonic time when the guidance update was posted to io
     * @param handledAtMs monotonic time when io began handling it
     * @return formatted {@code GUIDELATE: ms=<wait> last=<name>} line, or null if below threshold or rate-limited
     */
    public String checkGuidanceWait(long queuedAtMs, long handledAtMs) {
        if (queuedAtMs <= 0L || handledAtMs <= queuedAtMs) return null;
        long waitMs = handledAtMs - queuedAtMs;
        if (waitMs < THRESHOLD_MS) return null;
        if (lastLogMs != Long.MIN_VALUE && handledAtMs >= lastLogMs && handledAtMs - lastLogMs < RATE_LIMIT_MS) {
            return null;
        }
        String culprit = findCulprit(queuedAtMs, handledAtMs);
        lastLogMs = handledAtMs;
        return "GUIDELATE: ms=" + waitMs + " last=" + culprit;
    }

    private String findCulprit(long queuedAtMs, long handledAtMs) {
        String bestName = null;
        long bestOverlap = -1L;
        // Walk from oldest to newest so equal overlaps prefer the most recent job.
        int startIdx = count < HISTORY ? 0 : cursor;
        for (int i = 0; i < count; i++) {
            int idx = (startIdx + i) % HISTORY;
            long s = starts[idx];
            long e = ends[idx];
            if (e <= queuedAtMs || s > handledAtMs) continue;
            long overlap = Math.min(e, handledAtMs) - Math.max(s, queuedAtMs);
            if (overlap >= bestOverlap) {
                bestOverlap = overlap;
                bestName = names[idx];
            }
        }
        return bestName != null ? bestName : lastFinished;
    }
}
