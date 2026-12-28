package kr.gen5w.portable;

/**
 * Restarts a CarPlay screen stream that stock gave up ("screen stream timeout").
 * The iPhone opens a new screen stream only when the screen returns from the car to the phone.
 * requestUI and untakeScreen while the phone already owns the screen do nothing: 3 of 3 recorded
 * attempts failed (car 12/22 17:57, 12/24 16:23, 12/24 17:30). Leaving CarPlay and coming back
 * worked every time (12/13, 12/17, 12/22), and so did the reversing camera (12/24 17:31), because
 * the car owned the screen in between. This repeats that without leaving: borrow, wait until the
 * phone tears the dead stream down, release. The phone needed 0.01 s for that on 12/13 and 12/17
 * and 22 s on 12/24. Pure state: the caller makes the stock calls.
 */
public final class ScreenRecoveryPolicy {
    public static final int NONE = 0;
    public static final int BORROW = 1;
    public static final int UNBORROW = 2;
    public static final int GIVE_UP = 3;

    public static final long TICK_MS = 250L;
    public static final long FIRST_DELAY_MS = 500L;
    public static final long MIN_HOLD_MS = 1000L;
    /** Longest hold when no teardown is seen: the phone dropped the stream 31 s after the timeout. */
    public static final long RELEASE_AFTER_TIMEOUT_MS = 33000L;
    public static final long SHORT_HOLD_MS = 3000L;
    public static final long VERIFY_MS = 3000L;
    public static final int MAX_ATTEMPTS = 2;

    private static final int IDLE = 0, WAIT = 1, HELD = 2, VERIFY = 3;

    private int state = IDLE;
    private int attempts;
    private int teardowns;
    private long timeoutMs, dueMs, heldMs;

    /** True when a new recovery starts, false when one is already running. */
    public synchronized boolean timeout(long nowMs, int teardownCount) {
        if (state != IDLE) return false;
        state = WAIT;
        attempts = 0;
        teardowns = teardownCount;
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

    /** teardownCount: screen streams the phone has torn down so far, constant when unknown. */
    public synchronized int tick(long nowMs, boolean resumed, int teardownCount) {
        if (state == IDLE) return NONE;
        if (state == HELD && teardownCount != teardowns) dueMs = Math.min(dueMs, heldMs + MIN_HOLD_MS);
        if (nowMs < dueMs) return NONE;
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
        heldMs = nowMs;
        dueMs = nowMs + SHORT_HOLD_MS;
        if (attempts++ == 0) dueMs = Math.max(dueMs, timeoutMs + RELEASE_AFTER_TIMEOUT_MS);
        return BORROW;
    }

    public synchronized boolean pending() { return state != IDLE; }
    public synchronized boolean held() { return state == HELD; }
    /** Released (or never borrowed) and the settling time is over. */
    public synchronized boolean settled(long nowMs) { return state != HELD && nowMs >= dueMs; }
    public synchronized int attempts() { return attempts; }
    public synchronized long sinceTimeout(long nowMs) { return nowMs - timeoutMs; }
}
