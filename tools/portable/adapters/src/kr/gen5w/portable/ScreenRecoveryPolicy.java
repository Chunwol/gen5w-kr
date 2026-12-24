package kr.gen5w.portable;

/**
 * Restarts a CarPlay screen stream that stalled (native "screen stream timeout").
 * The iPhone opens a new screen stream only when the screen returns from the car to the phone.
 * requestUI and untakeScreen while the phone already owns the screen do nothing: 3 of 3 recorded
 * attempts failed (car 12/22 17:57, 12/24 16:23, 12/24 17:30). On 12/24 17:30:55 the reversing
 * camera borrowed the screen, the phone dropped the dead stream 30.9 s after the timeout, and the
 * release restarted the picture within 0.1 s. This repeats that borrow and release.
 * Pure state: the caller makes the stock calls.
 */
public final class ScreenRecoveryPolicy {
    public static final int NONE = 0;
    public static final int BORROW = 1;
    public static final int UNBORROW = 2;
    public static final int GIVE_UP = 3;

    public static final long TICK_MS = 1000L;
    public static final long FIRST_DELAY_MS = 1500L;
    public static final long RELEASE_AFTER_TIMEOUT_MS = 33000L; // the phone drops the dead stream at about 31 s
    public static final long SHORT_HOLD_MS = 3000L;
    public static final long VERIFY_MS = 3000L;
    public static final int MAX_ATTEMPTS = 2;

    private static final int IDLE = 0, WAIT = 1, HELD = 2, VERIFY = 3;

    private int state = IDLE;
    private int attempts;
    private long timeoutMs, dueMs;

    /** True when a new recovery starts, false when one is already running. */
    public synchronized boolean timeout(long nowMs) {
        if (state != IDLE) return false;
        state = WAIT;
        attempts = 0;
        timeoutMs = nowMs;
        dueMs = nowMs + FIRST_DELAY_MS;
        return true;
    }

    /** The stream restarted. True when our borrow must be released now. */
    public synchronized boolean started() {
        boolean held = state == HELD;
        state = IDLE;
        return held;
    }

    /** DipoActivity left the front, so stock take/untake handles the screen. True when our borrow must be released now. */
    public synchronized boolean paused(long nowMs) {
        if (state != HELD) return false;
        state = WAIT;
        dueMs = nowMs + VERIFY_MS;
        return true;
    }

    /** The session ended and the phone's borrow list went with it. */
    public synchronized void finalized() { state = IDLE; }

    /** Another owner still has the screen after our release; its own release restarts the stream. */
    public synchronized void yieldScreen() { state = IDLE; }

    public synchronized int tick(long nowMs, boolean resumed) {
        if (state == IDLE || nowMs < dueMs) return NONE;
        if (state == HELD) {
            state = VERIFY;
            dueMs = nowMs + VERIFY_MS;
            return UNBORROW;
        }
        if (!resumed) {
            state = WAIT;
            dueMs = nowMs + VERIFY_MS;
            return NONE;
        }
        if (attempts >= MAX_ATTEMPTS) {
            state = IDLE;
            return GIVE_UP;
        }
        state = HELD;
        dueMs = nowMs + SHORT_HOLD_MS;
        if (attempts++ == 0) dueMs = Math.max(dueMs, timeoutMs + RELEASE_AFTER_TIMEOUT_MS);
        return BORROW;
    }

    public synchronized boolean pending() { return state != IDLE; }
    public synchronized boolean held() { return state == HELD; }
    /** Released (or never borrowed) and the settling time is over. */
    public synchronized boolean settled(long nowMs) { return state != HELD && nowMs >= dueMs; }
    public synchronized int attempts() { return attempts; }
}
