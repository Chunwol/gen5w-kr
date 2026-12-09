import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import kr.gen5w.hotspot.AaFirewall;

public final class AaFirewallTest {
  static void check(boolean v, String m) {
    if (!v) throw new AssertionError(m);
  }

  static final class MockRunner implements AaFirewall.Runner {
    String iptablesOutput = "";
    String ipAddrOutput = "";
    final List<List<String>> commands = new ArrayList<List<String>>();

    public String output(String... command) {
      if (command.length >= 2 && command[0].endsWith("iptables")) return iptablesOutput;
      if (command.length >= 2 && command[0].endsWith("ip")) return ipAddrOutput;
      return "";
    }

    public int run(String... command) {
      commands.add(Arrays.asList(command));
      return 0;
    }
  }

  public static void main(String[] args) throws Exception {
    check(AaFirewall.shouldOpen("-P INPUT DROP\n", "192.168.43.1"), "DROP opens rule");
    check(!AaFirewall.shouldOpen("-P INPUT ACCEPT\n", "192.168.43.1"), "ACCEPT leaves stock firewall alone");
    check(!AaFirewall.shouldOpen("-P INPUT DROP\n", null), "unknown AP address fails closed");
    check(AaFirewall.acceptRule("192.168.43.1").contains("40515"), "rule is AA port only");
    check(!AaFirewall.acceptRule("192.168.43.1").contains("--syn")
        && !AaFirewall.acceptRule("192.168.43.1").contains("--tcp-flags"),
        "rule must allow full TCP 40515 flow without --syn-only drop");

    // 1. Sync on fresh -P INPUT DROP creates chain, non-SYN rule, and jump.
    MockRunner r = new MockRunner();
    r.iptablesOutput = "-P INPUT DROP\n-P FORWARD ACCEPT\n-P OUTPUT ACCEPT\n";
    r.ipAddrOutput = "12: wlan0: <BROADCAST,MULTICAST,UP> mtu 1500\n    inet 192.168.43.1/24 brd 192.168.43.255 scope global wlan0\n";
    AaFirewall.sync(r);
    check(r.commands.size() == 4, "fresh sync runs 4 iptables commands, got " + r.commands.size());
    check(r.commands.get(0).equals(Arrays.asList("/system/bin/iptables", "-N", "GEN5W_AA_IN")), "create chain");
    check(r.commands.get(1).equals(Arrays.asList("/system/bin/iptables", "-F", "GEN5W_AA_IN")), "flush chain");
    check(r.commands.get(2).equals(Arrays.asList("/system/bin/iptables", "-A", "GEN5W_AA_IN",
        "-s", "192.168.43.0/24", "-d", "192.168.43.1", "-p", "tcp", "--dport", "40515", "-j", "ACCEPT")),
        "rule allows all TCP 40515 packets without --syn");
    check(r.commands.get(3).equals(Arrays.asList("/system/bin/iptables", "-I", "INPUT", "1", "-i", "wlan0", "-j", "GEN5W_AA_IN")),
        "insert INPUT jump");

    // 2. Canonical iptables -S output must be strictly idempotent (0 mutating commands).
    r.commands.clear();
    r.iptablesOutput = "-P INPUT DROP\n"
        + "-N GEN5W_AA_IN\n"
        + "-A INPUT -i wlan0 -j GEN5W_AA_IN\n"
        + "-A GEN5W_AA_IN -s 192.168.43.0/24 -d 192.168.43.1/32 -p tcp -m tcp --dport 40515 -j ACCEPT\n";
    AaFirewall.sync(r);
    check(r.commands.isEmpty(), "canonical iptables -S must be idempotent, ran " + r.commands);

    // 3. Stale --syn rule must be flushed and replaced.
    r.commands.clear();
    r.iptablesOutput = "-P INPUT DROP\n"
        + "-N GEN5W_AA_IN\n"
        + "-A INPUT -i wlan0 -j GEN5W_AA_IN\n"
        + "-A GEN5W_AA_IN -s 192.168.43.0/24 -d 192.168.43.1/32 -p tcp -m tcp --dport 40515 --tcp-flags FIN,SYN,RST,ACK SYN -j ACCEPT\n";
    AaFirewall.sync(r);
    check(r.commands.size() == 2
        && r.commands.get(0).equals(Arrays.asList("/system/bin/iptables", "-F", "GEN5W_AA_IN")),
        "stale --syn rule is flushed and replaced without touching jump");

    // 4. ACCEPT policy tears down existing GEN5W_AA_IN cleanly, and leaves clean table untouched.
    r.commands.clear();
    r.iptablesOutput = "-P INPUT ACCEPT\n-N GEN5W_AA_IN\n-A INPUT -i wlan0 -j GEN5W_AA_IN\n";
    AaFirewall.sync(r);
    check(r.commands.size() >= 3, "ACCEPT tears down lingering GEN5W_AA_IN");
    r.commands.clear();
    r.iptablesOutput = "-P INPUT ACCEPT\n";
    AaFirewall.sync(r);
    check(r.commands.isEmpty(), "clean ACCEPT leaves firewall untouched");

    // 5. Signal file helper (used by UID 1000 ApBroker -> root session.sh).
    File tmpDir = Files.createTempDirectory("gen5w-aafw-test").toFile();
    try {
      File sig = new File(tmpDir, "want");
      check(AaFirewall.requestOpen(sig) && sig.exists(), "requestOpen creates signal file");
      check("1\n".equals(new String(Files.readAllBytes(sig.toPath()), "US-ASCII")), "signal file contains 1");
      check(AaFirewall.requestClose(sig) && !sig.exists(), "requestClose removes signal file");
    } finally {
      for (File f : tmpDir.listFiles()) f.delete();
      tmpDir.delete();
    }

    System.out.println("AaFirewallTest passed");
  }
}
