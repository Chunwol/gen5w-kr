package kr.gen5w.net;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Decides when the phone of a wireless projection session (CarPlay or Android Auto)
 * itself has left the car's hotspot. Shared by DiPO (CarPlay) and the wireless host (AA).
 *
 * Inputs (stock V039, read-only):
 * - WifiStateMachine WIFI_AP_STATION_CONNECTED_CHANGED_ACTION: "station_num" and
 *   "connected devices" (ClientScanResult MAC + IPv4 lease; WifiStateMachine.java:2531).
 * - The stock CarPlay control connection: TccCarPlay accepts the phone on port 7000
 *   (car log 12-17 18:00:38 "Accepted connection from 192.168.0.162:52991 to
 *   192.168.0.1:7000"; 12-15/12-16 the phone used an IPv6 link-local address).
 *   Stock wireless AA: GPM WirelessListenThread accepts the phone on port 40515
 *   (libautoreceiver_infobank.so; analysis aa-teardown-20261218).
 *   The remote address is mapped to a MAC through the station leases, /proc/net/arp
 *   or "ip neigh" (IPv6).
 *
 * The phone counts as gone only when its own MAC is missing from the station list for
 * CONFIRM_MS. Other devices on the hotspot (another phone, another session) neither keep
 * nor end the session. If the phone cannot be identified the old rule applies:
 * the hotspot must become empty after a station was seen.
 */
public final class ApPresence {
    public static final long CONFIRM_MS = 3000L;
    public static final int CARPLAY_PORT = 7000;
    public static final int AA_PORT = 40515;

    private Map<String, String> prev;   // mac -> address key, previous snapshot
    private Map<String, String> cur;    // mac -> address key, current snapshot
    private int prevNum = -1;
    private int curNum = -1;
    private long curAt = -1L;
    private long goneSince = -1L;
    private final Set<String> phoneMacs = new HashSet<String>();
    private String source = "none";

    /** Records a station broadcast. macToAddr may be null when the list extra is missing. */
    public synchronized void stations(Map<String, String> macToAddr, int num, long now) {
        if (num < 0 && macToAddr == null) return;
        prev = cur;
        prevNum = curNum;
        cur = macToAddr == null ? null : new HashMap<String, String>(macToAddr);
        curNum = num >= 0 ? num : (macToAddr == null ? -1 : macToAddr.size());
        curAt = now;
        recompute();
    }

    /**
     * Learns the phone MAC(s) from the stock session's peer addresses. neighbors maps an
     * address key to a MAC (ARP / ip neigh). Called while wireless CarPlay is active.
     */
    public synchronized void learn(Set<String> peerKeys, Map<String, String> neighbors) {
        Set<String> found = new HashSet<String>();
        if (peerKeys != null) {
            for (String peer : peerKeys) {
                String mac = neighbors == null ? null : neighbors.get(peer);
                if (mac == null) mac = macForAddr(prev, peer);
                if (mac == null) mac = macForAddr(cur, peer);
                if (mac != null) found.add(mac);
            }
        }
        if (!found.isEmpty()) {
            phoneMacs.clear();
            phoneMacs.addAll(found);
            source = "peer";
        } else if (phoneMacs.isEmpty() && prev != null && prev.size() == 1) {
            // The only station before this change must be the phone that runs the session.
            phoneMacs.add(prev.keySet().iterator().next());
            source = "single";
        }
        recompute();
    }

    public synchronized boolean shouldDisconnect(boolean wirelessActive, long now) {
        return wirelessActive && goneSince >= 0 && now - goneSince >= CONFIRM_MS;
    }

    /** The wireless session is not running: forget the phone of the last session. */
    public synchronized void sessionEnded() {
        phoneMacs.clear();
        source = "none";
        goneSince = -1L;
    }

    /** After acting once, wait for a new session before acting again. */
    public synchronized void acted() {
        sessionEnded();
        prev = null;
        prevNum = -1;
    }

    public synchronized String describe() {
        return "phone=" + mask(phoneMacs) + " source=" + source + " gone=" + (goneSince >= 0);
    }

    private void recompute() {
        if (curNum < 0 && cur == null) return;
        boolean present;
        if (!phoneMacs.isEmpty() && cur != null) {
            present = false;
            for (String mac : phoneMacs) if (cur.containsKey(mac)) { present = true; break; }
        } else {
            boolean seen = prevNum > 0 || (prev != null && !prev.isEmpty()) || !phoneMacs.isEmpty();
            present = curNum > 0 || !seen;
        }
        if (present) goneSince = -1L;
        else if (goneSince < 0) goneSince = curAt;
    }

    private static String macForAddr(Map<String, String> stations, String key) {
        if (stations == null || key == null) return null;
        for (Map.Entry<String, String> e : stations.entrySet()) if (key.equals(e.getValue())) return e.getKey();
        return null;
    }

    private static String mask(Set<String> macs) {
        if (macs.isEmpty()) return "?";
        StringBuilder b = new StringBuilder();
        for (String m : macs) {
            if (b.length() > 0) b.append(',');
            b.append(m.length() >= 5 ? "..:" + m.substring(m.length() - 5) : m);
        }
        return b.toString();
    }

    // ---- parsing helpers (pure, host-tested) ----

    public static String mac(String raw) {
        if (raw == null) return null;
        String m = raw.trim().toLowerCase(Locale.US);
        return m.matches("([0-9a-f]{2}:){5}[0-9a-f]{2}") && !"00:00:00:00:00:00".equals(m) ? m : null;
    }

    /** Address key = lowercase hex of the address bytes (IPv4 4 bytes, IPv4-mapped IPv6 folded to IPv4). */
    public static String addrKey(String literal) {
        if (literal == null) return null;
        String s = literal.trim();
        if (s.startsWith("[")) {
            int close = s.indexOf(']');
            if (close < 0) return null;
            s = s.substring(1, close);
        }
        int pct = s.indexOf('%');
        if (pct >= 0) s = s.substring(0, pct);
        if (s.isEmpty()) return null;
        byte[] b = s.indexOf(':') >= 0 ? parseV6(s) : parseV4(s);
        return b == null ? null : key(b);
    }

    /** Remote address keys of ESTABLISHED sockets whose local port is CARPLAY_PORT. */
    public static Set<String> carPlayPeers(String procTcp, String procTcp6) {
        return peers(procTcp, procTcp6, CARPLAY_PORT);
    }

    /**
     * Whether a periodic check is due. {@code lastMs == Long.MIN_VALUE} means it never ran: subtracting that
     * overflows to a negative number, which kept the wireless AA phone check from ever starting on its own.
     */
    public static boolean due(long nowMs, long lastMs, long everyMs) {
        return lastMs == Long.MIN_VALUE || nowMs - lastMs >= everyMs;
    }

    /** Remote address keys of ESTABLISHED sockets whose local port is localPort. */
    public static Set<String> peers(String procTcp, String procTcp6, int localPort) {
        Set<String> out = new HashSet<String>();
        scanProc(procTcp, out, localPort);
        scanProc(procTcp6, out, localPort);
        return out;
    }

    public synchronized boolean known() { return !phoneMacs.isEmpty(); }

    /** /proc/net/arp and "ip neigh" output to address key -> MAC. */
    public static Map<String, String> neighbors(String procArp, String ipNeigh) {
        Map<String, String> out = new HashMap<String, String>();
        if (procArp != null) {
            for (String line : procArp.split("\n")) {
                String[] f = line.trim().split("\\s+");
                if (f.length < 4) continue;
                String k = addrKey(f[0]);
                String m = mac(f[3]);
                if (k != null && m != null) out.put(k, m);
            }
        }
        if (ipNeigh != null) {
            for (String line : ipNeigh.split("\n")) {
                String[] f = line.trim().split("\\s+");
                if (f.length < 3) continue;
                String k = addrKey(f[0]);
                String m = null;
                for (int i = 1; i + 1 < f.length; i++) if ("lladdr".equals(f[i])) m = mac(f[i + 1]);
                if (k != null && m != null) out.put(k, m);
            }
        }
        return out;
    }

    private static void scanProc(String text, Set<String> out, int localPort) {
        if (text == null) return;
        for (String line : text.split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length < 4 || !"01".equals(f[3])) continue;
            int lc = f[1].lastIndexOf(':');
            int rc = f[2].lastIndexOf(':');
            if (lc < 0 || rc < 0) continue;
            int port;
            try { port = Integer.parseInt(f[1].substring(lc + 1), 16); } catch (NumberFormatException e) { continue; }
            if (port != localPort) continue;
            byte[] b = procAddr(f[2].substring(0, rc));
            if (b != null) out.add(key(b));
        }
    }

    /** /proc/net/tcp{,6} addresses are 32-bit words in host (little-endian) order. */
    private static byte[] procAddr(String hex) {
        if (hex.length() != 8 && hex.length() != 32) return null;
        byte[] b = new byte[hex.length() / 2];
        try {
            for (int w = 0; w < b.length / 4; w++) {
                for (int i = 0; i < 4; i++) {
                    int pos = w * 8 + (3 - i) * 2;
                    b[w * 4 + i] = (byte) Integer.parseInt(hex.substring(pos, pos + 2), 16);
                }
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return b;
    }

    private static String key(byte[] b) {
        if (b.length == 16) {
            boolean mapped = true;
            for (int i = 0; i < 10; i++) if (b[i] != 0) mapped = false;
            if (mapped && (b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) {
                byte[] v4 = new byte[4];
                System.arraycopy(b, 12, v4, 0, 4);
                b = v4;
            }
        }
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(Locale.US, "%02x", x & 0xff));
        return s.toString();
    }

    private static byte[] parseV4(String s) {
        String[] p = s.split("\\.");
        if (p.length != 4) return null;
        byte[] b = new byte[4];
        try {
            for (int i = 0; i < 4; i++) {
                int v = Integer.parseInt(p[i]);
                if (v < 0 || v > 255) return null;
                b[i] = (byte) v;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return b;
    }

    private static byte[] parseV6(String s) {
        String tail4 = null;
        int lastColon = s.lastIndexOf(':');
        if (s.indexOf('.', lastColon) >= 0) { tail4 = s.substring(lastColon + 1); s = s.substring(0, lastColon) + ":0:0"; }
        int dbl = s.indexOf("::");
        if (dbl != s.lastIndexOf("::")) return null;
        String[] head, tail;
        if (dbl >= 0) {
            String h = s.substring(0, dbl), t = s.substring(dbl + 2);
            head = h.isEmpty() ? new String[0] : h.split(":");
            tail = t.isEmpty() ? new String[0] : t.split(":");
            if (head.length + tail.length > 7) return null;
        } else {
            head = s.split(":");
            tail = new String[0];
            if (head.length != 8) return null;
        }
        int[] g = new int[8];
        try {
            for (int i = 0; i < head.length; i++) g[i] = group(head[i]);
            for (int i = 0; i < tail.length; i++) g[8 - tail.length + i] = group(tail[i]);
        } catch (NumberFormatException e) {
            return null;
        }
        byte[] b = new byte[16];
        for (int i = 0; i < 8; i++) { b[2 * i] = (byte) (g[i] >> 8); b[2 * i + 1] = (byte) g[i]; }
        if (tail4 != null) {
            byte[] v4 = parseV4(tail4);
            if (v4 == null) return null;
            System.arraycopy(v4, 0, b, 12, 4);
        }
        return b;
    }

    private static int group(String h) {
        if (h.isEmpty() || h.length() > 4) throw new NumberFormatException(h);
        return Integer.parseInt(h, 16);
    }
}
