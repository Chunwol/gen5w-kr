package kr.gen5w.hotspot;

/** Conditional, narrow V039 AA firewall rule. It is inert unless INPUT is DROP
 * and the live hotspot address is known; it never changes stock chains. */
public final class AaFirewall {
    static final String CHAIN = "GEN5W_AA_IN";
    private AaFirewall() {}
    public static boolean shouldOpen(String rules, String apAddress) {
        return rules != null && rules.contains("-P INPUT DROP")
                && apAddress != null && apAddress.matches("192\\.168\\.43\\.[0-9]{1,3}");
    }
    public static String acceptRule(String apAddress) {
        return "-A " + CHAIN + " -s 192.168.43.0/24 -d " + apAddress
                + " -p tcp --dport 40515 --tcp-flags SYN SYN -j ACCEPT";
    }
    static void sync() {
        String rules = output("/system/bin/iptables", "-S");
        String address = hotspotAddress(output("/system/bin/ip", "-4", "addr", "show", "wlan0"));
        if (!shouldOpen(rules, address)) { down(); return; }
        String rule = acceptRule(address);
        if (!rules.contains("-N " + CHAIN)) run("/system/bin/iptables", "-N", CHAIN);
        String now = output("/system/bin/iptables", "-S");
        if (!now.contains(rule)) {
            run("/system/bin/iptables", "-F", CHAIN);
            run("/system/bin/iptables", "-A", CHAIN, "-s", "192.168.43.0/24", "-d", address,
                    "-p", "tcp", "--syn", "--dport", "40515", "-j", "ACCEPT");
        }
        now = output("/system/bin/iptables", "-S");
        if (!now.contains("-A INPUT -i wlan0 -j " + CHAIN))
            run("/system/bin/iptables", "-I", "INPUT", "1", "-i", "wlan0", "-j", CHAIN);
    }
    static void down() {
        for (int i = 0; i < 5; i++) run("/system/bin/iptables", "-D", "INPUT", "-i", "wlan0", "-j", CHAIN);
        run("/system/bin/iptables", "-F", CHAIN);
        run("/system/bin/iptables", "-X", CHAIN);
    }
    private static String hotspotAddress(String text) {
        if (text == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("inet (192\\.168\\.43\\.[0-9]{1,3})/").matcher(text);
        return m.find() ? m.group(1) : null;
    }
    private static String output(String... command) {
        try { Process p = Runtime.getRuntime().exec(command); java.io.InputStream in=p.getInputStream();
            java.io.ByteArrayOutputStream b=new java.io.ByteArrayOutputStream(); int c; while((c=in.read())>=0)b.write(c);
            p.waitFor(); return new String(b.toByteArray(), "US-ASCII");
        } catch (Exception e) { return ""; }
    }
    private static void run(String... command) { try { Runtime.getRuntime().exec(command).waitFor(); } catch (Exception ignored) {} }
}
