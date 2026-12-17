import kr.gen5w.dipo.ApPresence;

public class ApPresenceTest {
    static int fails;
    static void check(String n, boolean ok) { if (!ok) { fails++; System.out.println("FAIL " + n); } else System.out.println("PASS " + n); }
    public static void main(String[] a) {
        ApPresence p = new ApPresence();
        p.stations(0, 0);
        check("never seen phone -> keep", !p.shouldDisconnect(true, 10000));
        p.stations(1, 100);
        p.stations(0, 1000);
        check("zero not yet confirmed -> keep", !p.shouldDisconnect(true, 1000 + ApPresence.CONFIRM_MS - 1));
        check("confirmed zero, wireless -> disconnect", p.shouldDisconnect(true, 1000 + ApPresence.CONFIRM_MS));
        check("confirmed zero, no wireless session -> keep", !p.shouldDisconnect(false, 1000 + ApPresence.CONFIRM_MS));
        p.stations(1, 2000);
        check("phone back -> keep", !p.shouldDisconnect(true, 9000));
        p.stations(0, 9000);
        p.acted();
        check("after acting once -> keep", !p.shouldDisconnect(true, 20000));
        p.stations(-1, 21000);
        check("missing extra ignored", !p.shouldDisconnect(true, 30000));
        if (fails > 0) { System.out.println("ApPresenceTest: " + fails + " failed"); System.exit(1); }
        System.out.println("ApPresenceTest: all passed");
    }
}
