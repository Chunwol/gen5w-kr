import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import kr.gen5w.net.ApPresence;

public class ApPresenceTest {
    static int fails;
    static void check(String n, boolean ok) { if (!ok) { fails++; System.out.println("FAIL " + n); } else System.out.println("PASS " + n); }

    static final String PHONE = "aa:bb:cc:00:00:01", OTHER = "aa:bb:cc:00:00:02";
    static final String PHONE_IP = "192.168.0.162", OTHER_IP = "192.168.0.170";

    static Map<String, String> list(String... macIp) {
        Map<String, String> m = new HashMap<String, String>();
        for (int i = 0; i + 1 < macIp.length; i += 2) m.put(macIp[i], ApPresence.addrKey(macIp[i + 1]));
        return m;
    }

    // /proc/net/tcp row: local 192.168.0.1:7000, remote 192.168.0.162:52991, ESTABLISHED
    static final String TCP = "  sl  local_address rem_address   st\n"
        + "   0: 0100A8C0:1B58 A200A8C0:CEFF 01 00000000:00000000 00:00000000 00000000  1000        0 1\n"
        + "   1: 0100A8C0:1B58 AA00A8C0:CF00 0A 00000000:00000000 00:00000000 00000000  1000        0 2\n"
        + "   2: 0100A8C0:1F90 AA00A8C0:CF01 01 00000000:00000000 00:00000000 00000000  1000        0 3\n";
    public static void main(String[] a) {
        // parsing
        check("v4 key", "c0a800a2".equals(ApPresence.addrKey(PHONE_IP)));
        check("v6 key", ("fe80000000000000"+"00a31494a81c94b0").equals(ApPresence.addrKey("[fe80::a3:1494:a81c:94b0%wlan0]")));
        check("mapped v6 folds to v4", "c0a800a2".equals(ApPresence.addrKey("::ffff:192.168.0.162")));
        Set<String> peers = ApPresence.carPlayPeers(TCP, null);
        check("tcp: only ESTABLISHED port 7000", peers.equals(Collections.singleton(ApPresence.addrKey(PHONE_IP))));
        String tcp6 = "   0: 000080FE00000000FF2688CEF1023FE0:1B58 000080FE000000009414A300B0941CA8:CD37 01 0 0 0 1000 0 1\n";
        Set<String> peers6 = ApPresence.carPlayPeers(null, tcp6);
        check("tcp6 link-local peer", peers6.equals(Collections.singleton(ApPresence.addrKey("fe80::a3:1494:a81c:94b0"))));
        // Stock GPM accepts wireless AA on 40515 (0x9E43); the CarPlay scan must not see it and vice versa.
        String aaTcp = "   0: 0100A8C0:9E43 A200A8C0:D2F0 01 00000000:00000000 00:00000000 00000000  1000 0 1\n"
            + "   1: 0100A8C0:1B58 0900A8C0:C001 01 00000000:00000000 00:00000000 00000000  1000 0 2\n";
        check("aa port peer", ApPresence.peers(aaTcp, null, ApPresence.AA_PORT)
            .equals(Collections.singleton(ApPresence.addrKey(PHONE_IP))));
        check("carplay scan ignores aa port", ApPresence.carPlayPeers(aaTcp, null)
            .equals(Collections.singleton(ApPresence.addrKey("192.168.0.9"))));
        ApPresence learned = new ApPresence();
        check("unknown before learn", !learned.known());
        learned.learn(ApPresence.peers(aaTcp, null, ApPresence.AA_PORT),
            ApPresence.neighbors("192.168.0.162 0x1 0x2 aa:bb:cc:00:00:01 * wlan0\n", null));
        check("known after aa learn", learned.known());
        Map<String, String> neigh = ApPresence.neighbors(
            "IP address       HW type     Flags       HW address            Mask     Device\n"
            + "192.168.0.162    0x1         0x2         AA:BB:CC:00:00:01     *        wlan0\n",
            "fe80::a3:1494:a81c:94b0 dev wlan0 lladdr aa:bb:cc:00:00:01 STALE\n192.168.0.9 dev wlan0  FAILED\n");
        check("arp + ip neigh", PHONE.equals(neigh.get(ApPresence.addrKey(PHONE_IP)))
            && PHONE.equals(neigh.get(ApPresence.addrKey("fe80::a3:1494:a81c:94b0"))) && neigh.size() == 2);

        // the CarPlay phone leaves while another device stays -> disconnect
        ApPresence p = new ApPresence();
        p.stations(list(PHONE, PHONE_IP, OTHER, OTHER_IP), 2, 0);
        p.learn(peers, neigh);
        check("both on AP -> keep", !p.shouldDisconnect(true, 10000));
        p.stations(list(OTHER, OTHER_IP), 1, 1000);
        p.learn(peers, neigh);
        check("phone gone, other stays: not before confirm", !p.shouldDisconnect(true, 1000 + ApPresence.CONFIRM_MS - 1));
        check("phone gone, other stays -> disconnect", p.shouldDisconnect(true, 1000 + ApPresence.CONFIRM_MS));
        check("no wireless session -> keep", !p.shouldDisconnect(false, 9000));

        // another device leaves, the CarPlay phone stays -> keep
        p = new ApPresence();
        p.stations(list(PHONE, PHONE_IP, OTHER, OTHER_IP), 2, 0);
        p.stations(list(PHONE, PHONE_IP), 1, 1000);
        p.learn(peers, neigh);
        check("other leaves, phone stays -> keep", !p.shouldDisconnect(true, 20000));

        // peer resolved only through the previous lease snapshot (no ARP entry)
        p = new ApPresence();
        p.stations(list(PHONE, PHONE_IP, OTHER, OTHER_IP), 2, 0);
        p.stations(list(OTHER, OTHER_IP), 1, 1000);
        p.learn(peers, new HashMap<String, String>());
        check("lease snapshot identifies phone -> disconnect", p.shouldDisconnect(true, 5000));

        // phone unknown, only it was on the AP before -> single-station rule
        p = new ApPresence();
        p.stations(list(PHONE, PHONE_IP), 1, 0);
        p.stations(list(), 0, 1000);
        p.learn(Collections.<String>emptySet(), null);
        check("single station gone -> disconnect", p.shouldDisconnect(true, 5000));

        // phone unknown with two devices: one leaves -> cannot tell, keep
        p = new ApPresence();
        p.stations(list(PHONE, PHONE_IP, OTHER, OTHER_IP), 2, 0);
        p.stations(list(OTHER, OTHER_IP), 1, 1000);
        p.learn(Collections.<String>emptySet(), null);
        check("unknown phone, one of two leaves -> keep", !p.shouldDisconnect(true, 9000));

        // list extra missing: old count rule
        p = new ApPresence();
        p.stations(null, 0, 0);
        check("never seen anyone -> keep", !p.shouldDisconnect(true, 10000));
        p.stations(null, 1, 100);
        p.stations(null, 0, 1000);
        p.learn(null, null);
        check("count fallback: empty after seen -> disconnect", p.shouldDisconnect(true, 1000 + ApPresence.CONFIRM_MS));
        p.stations(null, 1, 2000);
        check("phone back -> keep", !p.shouldDisconnect(true, 9000));
        p.stations(null, 0, 9000);
        p.acted();
        check("after acting once -> keep", !p.shouldDisconnect(true, 20000));
        p.stations(null, -1, 21000);
        check("missing extras ignored", !p.shouldDisconnect(true, 30000));

        // phone reconnects within the confirm window -> keep
        p = new ApPresence();
        p.stations(list(PHONE, PHONE_IP, OTHER, OTHER_IP), 2, 0);
        p.learn(peers, neigh);
        p.stations(list(OTHER, OTHER_IP), 1, 1000);
        p.stations(list(PHONE, PHONE_IP, OTHER, OTHER_IP), 2, 2000);
        check("phone re-joins quickly -> keep", !p.shouldDisconnect(true, 9000));

        // Code review 2026-12-29: now - Long.MIN_VALUE overflowed, so the first periodic check never came.
        check("a check that never ran is due", ApPresence.due(1000L, Long.MIN_VALUE, 5000L));
        check("a check is due after its period", ApPresence.due(6000L, 1000L, 5000L));
        check("a check is not due before its period", !ApPresence.due(5999L, 1000L, 5000L));
        if (fails > 0) { System.out.println("ApPresenceTest: " + fails + " failed"); System.exit(1); }
        System.out.println("ApPresenceTest: all passed");
    }
}
