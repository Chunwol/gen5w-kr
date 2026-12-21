import kr.gen5w.portable.ScreenRecoveryPolicy;

public final class ScreenRecoveryPolicyTest {
    static void eq(long a, long b, String m) { if (a != b) throw new AssertionError(m + ": " + a + " != " + b); }
    public static void main(String[] args) {
        ScreenRecoveryPolicy p = new ScreenRecoveryPolicy();
        eq(p.tick(0, true), ScreenRecoveryPolicy.NONE, "idle does nothing");
        p.timeout(1000);
        eq(p.tick(2000, true), ScreenRecoveryPolicy.NONE, "waits the first delay");
        eq(p.tick(2500, true), ScreenRecoveryPolicy.REQUEST_UI, "first: plain requestUI");
        eq(p.tick(4000, true), ScreenRecoveryPolicy.NONE, "retry spacing");
        eq(p.tick(6500, true), ScreenRecoveryPolicy.UNTAKE_AND_REQUEST, "second: stock return sequence");
        p.started();
        eq(p.tick(20000, true), ScreenRecoveryPolicy.NONE, "screen started clears");
        p.timeout(0);
        eq(p.tick(1500, false), ScreenRecoveryPolicy.NONE, "not in front: leave it to stock resume");
        eq(p.tick(5500, true), ScreenRecoveryPolicy.REQUEST_UI, "back in front later: recover");
        eq(p.tick(9500, true), ScreenRecoveryPolicy.UNTAKE_AND_REQUEST, "2");
        eq(p.tick(13500, true), ScreenRecoveryPolicy.UNTAKE_AND_REQUEST, "3");
        eq(p.tick(17500, true), ScreenRecoveryPolicy.GIVE_UP, "bounded: give up after 3");
        eq(p.tick(30000, true), ScreenRecoveryPolicy.NONE, "nothing after giving up");
        System.out.println("PASS ScreenRecoveryPolicyTest");
    }
}
