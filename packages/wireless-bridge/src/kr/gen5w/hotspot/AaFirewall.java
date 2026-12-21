package kr.gen5w.hotspot;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conditional, narrow V039 AA firewall rule. ApBroker runs as UID 1000 without
 *  CAP_NET_ADMIN, so it requests the rule via a state file read by the root
 *  session supervisor (session.sh), while sync/down provide testable rule logic. */
public final class AaFirewall {
    static final String CHAIN = "GEN5W_AA_IN";
    public static final String SIGNAL_FILE = "/data/local/gen5w-portable/aa-firewall/want";

    public interface Runner {
        String output(String... command);
        int run(String... command);
    }

    private static final Runner SYSTEM_RUNNER = new Runner() {
        public String output(String... command) { return AaFirewall.output(command); }
        public int run(String... command) { return AaFirewall.run(command); }
    };

    private AaFirewall() {}

    public static boolean requestOpen() {
        return requestOpen(new File(SIGNAL_FILE));
    }

    public static boolean requestOpen(File signalFile) {
        if (signalFile == null) return false;
        File parent = signalFile.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File tmp = new File(parent, signalFile.getName() + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp, false);
            out.write(new byte[] {'1', '\n'});
            out.flush();
            out.close();
            out = null;
            if (tmp.renameTo(signalFile)) return true;
            // Fallback direct overwrite if rename across existing target fails.
            out = new FileOutputStream(signalFile, false);
            out.write(new byte[] {'1', '\n'});
            out.flush();
            return true;
        } catch (IOException ignored) {
            return false;
        } finally {
            if (out != null) try { out.close(); } catch (IOException ignored) {}
            if (tmp.exists()) tmp.delete();
        }
    }

    public static boolean requestClose() {
        return requestClose(new File(SIGNAL_FILE));
    }

    public static boolean requestClose(File signalFile) {
        if (signalFile == null) return false;
        boolean ok = true;
        File parent = signalFile.getParentFile();
        if (parent != null) {
            File tmp = new File(parent, signalFile.getName() + ".tmp");
            if (tmp.exists() && !tmp.delete()) ok = false;
        }
        if (signalFile.exists() && !signalFile.delete()) ok = false;
        return ok;
    }

    public static boolean shouldOpen(String rules, String apAddress) {
        return rules != null && hasDropInputPolicy(rules)
                && apAddress != null && apAddress.matches("192\\.168\\.43\\.[0-9]{1,3}");
    }

    public static String acceptRule(String apAddress) {
        return "-A " + CHAIN + " -s 192.168.43.0/24 -d " + apAddress
                + "/32 -p tcp -m tcp --dport 40515 -j ACCEPT";
    }

    public static boolean hasDropInputPolicy(String rules) {
        if (rules == null) return false;
        for (String line : rules.split("\\r?\\n")) {
            if ("-P INPUT DROP".equals(line.trim())) return true;
        }
        return false;
    }

    public static boolean hasChain(String rules) {
        if (rules == null) return false;
        for (String line : rules.split("\\r?\\n")) {
            if (("-N " + CHAIN).equals(line.trim())) return true;
        }
        return false;
    }

    public static boolean hasJump(String rules) {
        if (rules == null) return false;
        for (String line : rules.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("-A INPUT ")) continue;
            String padded = " " + trimmed + " ";
            if (padded.contains(" -i wlan0 ") && padded.endsWith(" -j " + CHAIN + " ")) return true;
        }
        return false;
    }

    public static boolean hasAcceptRule(String rules, String apAddress) {
        if (rules == null || apAddress == null) return false;
        int ruleCount = 0;
        int matchCount = 0;
        for (String line : rules.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("-A " + CHAIN + " ")) continue;
            ruleCount++;
            String padded = " " + trimmed + " ";
            if (padded.contains(" --syn ") || padded.contains(" --tcp-flags ")) continue;
            boolean dstMatch = padded.contains(" -d " + apAddress + " ")
                    || padded.contains(" -d " + apAddress + "/32 ");
            if (dstMatch
                    && padded.contains(" -s 192.168.43.0/24 ")
                    && padded.contains(" -p tcp ")
                    && padded.contains(" --dport 40515 ")
                    && padded.endsWith(" -j ACCEPT ")) {
                matchCount++;
            }
        }
        return ruleCount == 1 && matchCount == 1;
    }

    static void sync() {
        sync(SYSTEM_RUNNER);
    }

    public static void sync(Runner runner) {
        if (runner == null) return;
        String rules = runner.output("/system/bin/iptables", "-S");
        String address = hotspotAddress(runner.output("/system/bin/ip", "-4", "addr", "show", "wlan0"));
        if (!shouldOpen(rules, address)) {
            if (hasChain(rules) || hasJump(rules)) down(runner);
            return;
        }
        if (!hasChain(rules)) runner.run("/system/bin/iptables", "-N", CHAIN);
        if (!hasAcceptRule(rules, address)) {
            runner.run("/system/bin/iptables", "-F", CHAIN);
            runner.run("/system/bin/iptables", "-A", CHAIN, "-s", "192.168.43.0/24", "-d", address,
                    "-p", "tcp", "--dport", "40515", "-j", "ACCEPT");
        }
        if (!hasJump(rules)) {
            runner.run("/system/bin/iptables", "-I", "INPUT", "1", "-i", "wlan0", "-j", CHAIN);
        }
    }

    static void down() {
        down(SYSTEM_RUNNER);
    }

    public static void down(Runner runner) {
        if (runner == null) return;
        for (int i = 0; i < 5; i++) {
            if (runner.run("/system/bin/iptables", "-D", "INPUT", "-i", "wlan0", "-j", CHAIN) != 0) break;
        }
        runner.run("/system/bin/iptables", "-F", CHAIN);
        runner.run("/system/bin/iptables", "-X", CHAIN);
    }

    public static String hotspotAddress(String text) {
        if (text == null) return null;
        Matcher m = Pattern.compile("inet (192\\.168\\.43\\.[0-9]{1,3})/").matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static String output(String... command) {
        Process p = null;
        InputStream in = null;
        try {
            p = new ProcessBuilder(command).redirectErrorStream(true).start();
            try { p.getOutputStream().close(); } catch (IOException ignored) {}
            in = p.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[512];
            int n;
            while ((n = in.read(buf)) >= 0) b.write(buf, 0, n);
            p.waitFor();
            return new String(b.toByteArray(), "US-ASCII");
        } catch (Exception e) {
            return "";
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
            if (p != null) p.destroy();
        }
    }

    private static int run(String... command) {
        Process p = null;
        InputStream in = null;
        try {
            p = new ProcessBuilder(command).redirectErrorStream(true).start();
            try { p.getOutputStream().close(); } catch (IOException ignored) {}
            in = p.getInputStream();
            byte[] buf = new byte[256];
            while (in.read(buf) >= 0) {}
            return p.waitFor();
        } catch (Exception e) {
            return -1;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
            if (p != null) p.destroy();
        }
    }
}
