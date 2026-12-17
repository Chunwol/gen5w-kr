import kr.gen5w.core.StarKeyPolicy;

public final class StarKeyPolicyTest {
    static void eq(int a, int b, String m) { if (a != b) throw new AssertionError(m + ": " + a + " != " + b); }
    public static void main(String[] args) {
        eq(StarKeyPolicy.decide(false, StarKeyPolicy.STOCK_DEFAULT), StarKeyPolicy.OFF, "switch off never touches the key");
        eq(StarKeyPolicy.decide(false, StarKeyPolicy.ACTION), StarKeyPolicy.OFF, "no marker, no action");
        eq(StarKeyPolicy.decide(true, StarKeyPolicy.ACTION), StarKeyPolicy.OK, "already bound");
        eq(StarKeyPolicy.decide(true, StarKeyPolicy.STOCK_DEFAULT), StarKeyPolicy.APPLY, "stock boot restore reverted it");
        eq(StarKeyPolicy.decide(true, ""), StarKeyPolicy.APPLY, "empty prop");
        eq(StarKeyPolicy.decide(true, null), StarKeyPolicy.APPLY, "unreadable prop");
        eq(StarKeyPolicy.decide(true, "com.hkmc.intent.action.MAP_SHORTCUT"), StarKeyPolicy.USER_CHOICE, "driver choice kept");
        System.out.println("PASS StarKeyPolicyTest");
    }
}
