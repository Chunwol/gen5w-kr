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
    private final long[] cpus = new long[HISTORY];
    private int count;
    private int cursor;
    private String lastFinished = "none";
    private long lastLogMs = Long.MIN_VALUE;

    /** Records one completed io job using the same monotonic clock as {@link #checkGuidanceWait}. */
    public void recordJob(String name, long startMs, long endMs) {
        recordJob(name, startMs, endMs, -1L);
    }

    /**
     * @param cpuMs CPU time the io thread itself used in the job, or -1 when unknown. A job that took long
     *              but used little CPU was waiting (for a core, a lock or another process), not working.
     */
    public void recordJob(String name, long startMs, long endMs, long cpuMs) {
        String safe = (name == null || name.isEmpty()) ? "unknown" : name;
        names[cursor] = safe;
        starts[cursor] = startMs;
        ends[cursor] = Math.max(startMs, endMs);
        cpus[cursor] = cpuMs;
        cursor = (cursor + 1) % HISTORY;
        if (count < HISTORY) count++;
        lastFinished = safe;
    }

    /**
     * Checks whether a phone guidance update waited too long before starting on io.
     *
     * @param queuedAtMs monotonic time when the guidance update was posted to io
     * @param handledAtMs monotonic time when io began handling it
     * @return formatted {@code GUIDELATE: ms=<wait> last=<name>} line, with {@code job=<wall>/<cpu>} for that job
     *         when its CPU time is known, or null if below threshold or rate-limited
     */
    public String checkGuidanceWait(long queuedAtMs, long handledAtMs) {
        if (queuedAtMs <= 0L || handledAtMs <= queuedAtMs) return null;
        long waitMs = handledAtMs - queuedAtMs;
        if (waitMs < THRESHOLD_MS) return null;
        if (lastLogMs != Long.MIN_VALUE && handledAtMs >= lastLogMs && handledAtMs - lastLogMs < RATE_LIMIT_MS) {
            return null;
        }
        int idx = findCulprit(queuedAtMs, handledAtMs);
        lastLogMs = handledAtMs;
        if (idx < 0) return "GUIDELATE: ms=" + waitMs + " last=" + lastFinished;
        return "GUIDELATE: ms=" + waitMs + " last=" + names[idx]
                + (cpus[idx] < 0L ? "" : " job=" + (ends[idx] - starts[idx]) + "/" + cpus[idx]);
    }

    /** @return history index of the job that overlapped the wait longest, or -1 */
    private int findCulprit(long queuedAtMs, long handledAtMs) {
        int best = -1;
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
                best = idx;
            }
        }
        return best;
    }
}
