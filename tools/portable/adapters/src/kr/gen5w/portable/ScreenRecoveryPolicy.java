package kr.gen5w.portable;

/**
 * Recovers the CarPlay screen after a native CarPlaySessionScreenTimeout.
 * Car 12/17 08:37:15: TccCarPlay reported the timeout, stock DipoService only set a flag, and
 * the screen stayed frozen until the driver left DipoActivity and came back. That return ran
 * untakeScreen + requestUI("nowplaying:") + requestUI("") and the phone restarted the screen
 * (onScreenStarted 08:38:28.52). This replays the same stock requests while DipoActivity stays
 * in front; when it is not in front the stock resume path does it by itself.
 */
public final class ScreenRecoveryPolicy {
    public static final int NONE = 0;
    public static final int REQUEST_UI = 1;            // requestUI("")
    public static final int UNTAKE_AND_REQUEST = 2;    // changeModeUntakeScreen + requestUI("nowplaying:") + requestUI("")
    public static final int GIVE_UP = 3;

    public static final long FIRST_DELAY_MS = 1500L;
    public static final long RETRY_MS = 4000L;
    public static final int MAX_ATTEMPTS = 3;

    private boolean pending;
    private int attempts;
    private long dueMs;

    public synchronized void timeout(long nowMs) {
        pending = true;
        attempts = 0;
        dueMs = nowMs + FIRST_DELAY_MS;
    }

    public synchronized void started() { pending = false; attempts = 0; }

    public synchronized boolean pending() { return pending; }

    /** Next stock request to make now, or NONE. */
    public synchronized int tick(long nowMs, boolean resumed) {
        if (!pending || nowMs < dueMs) return NONE;
        if (!resumed) { dueMs = nowMs + RETRY_MS; return NONE; } // stock onResume requests the UI itself
        if (attempts >= MAX_ATTEMPTS) { pending = false; return GIVE_UP; }
        attempts++;
        dueMs = nowMs + RETRY_MS;
        return attempts == 1 ? REQUEST_UI : UNTAKE_AND_REQUEST;
    }

    public synchronized int attempts() { return attempts; }
}
