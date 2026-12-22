import kr.gen5w.hud.StockCameraSetting;

public final class StockCameraSettingTest {
    private static void check(String n, boolean ok) { if (!ok) throw new AssertionError(n); }
    private static void eq(String n, int e, int a) { if (e != a) throw new AssertionError(n + " expected=" + e + " got=" + a); }

    public static void main(String[] args) {
        StockCameraSetting u = StockCameraSetting.UNKNOWN;
        eq("unknown -> limit table", 0, u.startOverrideM(0, false));
        eq("user choice wins", 500, u.startOverrideM(500, true));

        StockCameraSetting def = StockCameraSetting.parse("1", "1", "2");
        check("linked", Boolean.TRUE.equals(def.linkedToSpeed));
        eq("general index 1", 300, def.generalM);
        eq("highway index 2", 1000, def.highwayM);
        eq("linked -> limit table", 0, def.startOverrideM(0, true));

        StockCameraSetting off = StockCameraSetting.parse("0", "2", "0");
        eq("off general", 500, off.startOverrideM(0, false));
        eq("off highway", 300, off.startOverrideM(0, true));
        eq("off but user set", 200, off.startOverrideM(200, false));

        StockCameraSetting metres = StockCameraSetting.parse("0", "300", "700");
        eq("metres kept", 300, metres.startOverrideM(0, false));
        eq("metres kept hwy", 700, metres.startOverrideM(0, true));

        StockCameraSetting odd = StockCameraSetting.parse("0", "9", null);
        eq("unrecognised general -> table", 0, odd.startOverrideM(0, false));
        eq("missing highway -> table", 0, odd.startOverrideM(0, true));
        check("garbage depend unknown", StockCameraSetting.parse("x", "1", "1").linkedToSpeed == null);
        eq("garbage depend -> table", 0, StockCameraSetting.parse("x", "1", "1").startOverrideM(0, false));
        check("equals", def.equals(StockCameraSetting.parse("1", "1", "2")));
        System.out.println("PASS StockCameraSettingTest");
    }
}
