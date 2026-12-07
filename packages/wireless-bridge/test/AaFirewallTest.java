import kr.gen5w.hotspot.AaFirewall;
public final class AaFirewallTest {
  static void check(boolean v,String m){if(!v)throw new AssertionError(m);}
  public static void main(String[] args){
    check(AaFirewall.shouldOpen("-P INPUT DROP\n", "192.168.43.1"), "DROP opens rule");
    check(!AaFirewall.shouldOpen("-P INPUT ACCEPT\n", "192.168.43.1"), "ACCEPT leaves stock firewall alone");
    check(!AaFirewall.shouldOpen("-P INPUT DROP\n", null), "unknown AP address fails closed");
    check(AaFirewall.acceptRule("192.168.43.1").contains("40515"), "rule is AA port only");
    System.out.println("AaFirewallTest passed");
  }
}
