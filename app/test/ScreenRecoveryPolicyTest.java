import kr.gen5w.portable.ScreenRecoveryPolicy;

public final class ScreenRecoveryPolicyTest {
    static void eq(long a, long b, String m) { if (a != b) throw new AssertionError(m + ": " + a + " != " + b); }
    static void ok(boolean v, String m) { if (!v) throw new AssertionError(m); }
    public static void main(String[] args) {
        ScreenRecoveryPolicy p = new ScreenRecoveryPolicy();
        eq(p.tick(0, true), ScreenRecoveryPolicy.NONE, "idle does nothing");
        ok(p.timeout(1000), "starts");
        ok(!p.timeout(1100), "a second timeout does not start another run");
        eq(p.tick(2000, true), ScreenRecoveryPolicy.NONE, "waits the first delay");
        eq(p.tick(2500, true), ScreenRecoveryPolicy.BORROW, "borrow");
        ok(p.held(), "held");
        eq(p.tick(33000, true), ScreenRecoveryPolicy.NONE, "held until the phone drops the dead stream");
        eq(p.tick(34000, true), ScreenRecoveryPolicy.UNBORROW, "release 33 s after the timeout");
        ok(!p.held() && !p.settled(36000) && p.settled(37000), "settles after the release");
        ok(!p.started() && !p.pending(), "stream restarted: done, nothing to release");
        eq(p.tick(90000, true), ScreenRecoveryPolicy.NONE, "nothing after success");

        p.timeout(0);
        eq(p.tick(1500, true), ScreenRecoveryPolicy.BORROW, "1");
        eq(p.tick(33000, true), ScreenRecoveryPolicy.UNBORROW, "1 off");
        eq(p.tick(36000, true), ScreenRecoveryPolicy.BORROW, "2: phone already dropped the stream");
        eq(p.tick(39000, true), ScreenRecoveryPolicy.UNBORROW, "2 off after a short hold");
        eq(p.tick(42000, true), ScreenRecoveryPolicy.GIVE_UP, "bounded");
        ok(!p.pending(), "gave up with the borrow released");

        p.timeout(0);
        eq(p.tick(1500, false), ScreenRecoveryPolicy.NONE, "not in front: leave it to stock");
        eq(p.tick(4500, true), ScreenRecoveryPolicy.BORROW, "back in front and still frozen");
        ok(p.paused(9000) && !p.held() && p.pending(), "leaving releases at once");
        ok(!p.paused(9100), "released once");
        eq(p.tick(12000, true), ScreenRecoveryPolicy.BORROW, "back again");
        eq(p.tick(15000, true), ScreenRecoveryPolicy.UNBORROW, "second hold is short");
        ok(!p.paused(15100), "no second release");

        p.finalized();
        p.timeout(0);
        p.tick(1500, true);
        ok(p.started() && !p.pending(), "stream restarted while held: release");
        p.timeout(0);
        p.tick(1500, true);
        p.finalized();
        ok(!p.held() && !p.pending(), "session end clears the borrow");
        System.out.println("PASS ScreenRecoveryPolicyTest");
    }
}
