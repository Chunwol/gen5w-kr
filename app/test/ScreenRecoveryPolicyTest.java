import kr.gen5w.portable.ScreenRecoveryPolicy;

public final class ScreenRecoveryPolicyTest {
    static final int NONE = ScreenRecoveryPolicy.NONE, BORROW = ScreenRecoveryPolicy.BORROW,
            UNBORROW = ScreenRecoveryPolicy.UNBORROW, GIVE_UP = ScreenRecoveryPolicy.GIVE_UP;
    static void eq(long a, long b, String m) { if (a != b) throw new AssertionError(m + ": " + a + " != " + b); }
    static void ok(boolean v, String m) { if (!v) throw new AssertionError(m); }
    public static void main(String[] args) {
        ScreenRecoveryPolicy p = new ScreenRecoveryPolicy();
        eq(p.tick(0, true, 5), NONE, "idle does nothing");
        ok(p.timeout(1000, 5), "starts");
        ok(!p.timeout(1100, 5), "a second timeout does not start another run");
        eq(p.tick(1400, true, 5), NONE, "waits the first delay");
        eq(p.tick(1500, true, 5), BORROW, "borrow");
        ok(p.held(), "held");
        // 12/13 and 12/17: the phone drops the dead stream at once.
        eq(p.tick(1750, true, 6), NONE, "short minimum hold");
        eq(p.tick(2500, true, 6), UNBORROW, "released as soon as the phone let go");
        ok(!p.held() && !p.settled(5000) && p.settled(5500), "settles after the release");
        ok(!p.started() && !p.pending(), "stream restarted: done, nothing to release");
        eq(p.tick(90000, true, 6), NONE, "nothing after success");

        // 12/24 17:30: the phone let go 31 s after the timeout.
        p.timeout(0, 6);
        eq(p.tick(500, true, 6), BORROW, "borrow");
        eq(p.tick(30750, true, 6), NONE, "held while the phone keeps the dead stream");
        eq(p.tick(31000, true, 7), UNBORROW, "released at the teardown");
        p.started();

        p.timeout(0, 7);
        eq(p.tick(500, true, 8), BORROW, "torn down before the borrow");
        eq(p.tick(1500, true, 8), UNBORROW, "minimum hold only");
        p.started();

        p.timeout(0, -1);
        eq(p.tick(500, true, -1), BORROW, "teardown unknown");
        eq(p.tick(32750, true, -1), NONE, "held by time");
        eq(p.tick(33000, true, -1), UNBORROW, "1 off");
        eq(p.tick(36000, true, -1), BORROW, "2");
        eq(p.tick(39000, true, -1), UNBORROW, "2 off after a short hold");
        eq(p.tick(42000, true, -1), GIVE_UP, "bounded");
        ok(!p.pending(), "gave up with the borrow released");

        p.timeout(0, 0);
        eq(p.tick(500, false, 0), NONE, "not in front: leave it to stock");
        eq(p.tick(3500, true, 0), BORROW, "back in front and still frozen");
        ok(p.paused(9000) && !p.held() && p.pending(), "leaving releases at once");
        ok(!p.paused(9100), "released once");
        eq(p.tick(12000, true, 0), BORROW, "back again");
        eq(p.tick(15000, true, 0), UNBORROW, "second hold is short");
        ok(!p.paused(15100), "no second release");

        p.finalized();
        p.timeout(0, 0);
        p.tick(500, true, 0);
        ok(p.started() && !p.pending(), "stream restarted while held: release");
        p.timeout(0, 0);
        p.tick(500, true, 0);
        p.finalized();
        ok(!p.held() && !p.pending(), "session end clears the borrow");
        System.out.println("PASS ScreenRecoveryPolicyTest");
    }
}
