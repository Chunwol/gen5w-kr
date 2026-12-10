import kr.gen5w.hud.CameraFrame;

public final class CameraFrameTest {
    private static void check(String n, boolean ok) { if (!ok) throw new AssertionError(n); }
    private static void eq(String n, int e, int a) { if (e != a) throw new AssertionError(n + " expected=" + e + " got=" + a); }

    public static void main(String[] args) {
        // Car log 2026-12-10: TP type 3 -> stock frame speedInfoType 5, cameraSafetyAlert 6, shown from about 100 m.
        CameraFrame.Out o = CameraFrame.of(0, 3, 0, 50, 90.0, 40);
        check("type 3 shown inside 100 m", o != null);
        eq("type3 spd", 5, o.speedInfoType); eq("type3 alert", 6, o.cameraSafetyAlert);
        eq("type3 limit", 50, o.speedLimit); eq("not over", 0, o.overSpeedAlarm);
        check("type 3 not shown at 300 m (stock started at ~77-114 m)", CameraFrame.of(0, 3, 0, 50, 300.0, 40) == null);
        check("type 3 not shown at 100 m (strict <)", CameraFrame.of(0, 3, 0, 50, 100.0, 40) == null);
        eq("over strict >", 0, CameraFrame.of(0, 3, 0, 50, 50.0, 50).overSpeedAlarm);
        eq("over", 1, CameraFrame.of(0, 3, 0, 50, 50.0, 51).overSpeedAlarm);
        eq("speed unknown no alarm", 0, CameraFrame.of(0, 3, 0, 50, 50.0, -1).overSpeedAlarm);
        // type 1/sub 0 and type 20: spd 1 / alert 1, start by limit (path A: 60 km/h -> 420 m, 50 km/h -> 350 m).
        CameraFrame.Out f = CameraFrame.of(0, 1, 0, 60, 410.0, 0);
        check("type1 shown at 410 m (stock: ~422 m)", f != null);
        eq("type1 spd", 1, f.speedInfoType); eq("type1 alert", 1, f.cameraSafetyAlert);
        check("type1 limit 60 not shown at 430 m", CameraFrame.of(0, 1, 0, 60, 430.0, 0) == null);
        check("type1 limit 50 shown at 340 m", CameraFrame.of(0, 1, 0, 50, 340.0, 0) != null);
        check("type1 limit 50 not shown at 360 m", CameraFrame.of(0, 1, 0, 50, 360.0, 0) == null);
        CameraFrame.Out t20 = CameraFrame.of(0, 20, 0, 60, 400.0, 0);
        check("type20 shown", t20 != null);
        eq("type20 spd", 1, t20.speedInfoType); eq("type20 alert", 1, t20.cameraSafetyAlert);
        eq("start 30", 210, CameraFrame.startDistanceM(30));
        eq("start 31", 280, CameraFrame.startDistanceM(31));
        eq("start 100", 690, CameraFrame.startDistanceM(100));
        eq("start 111", 830, CameraFrame.startDistanceM(111));
        eq("start type 3 ignores limit", 100, CameraFrame.startDistanceM(3, 110));
        // No stock evidence: not overlaid.
        check("type1 sub1 not overlaid", CameraFrame.of(0, 1, 1, 60, 100, 0) == null);
        check("section start not overlaid", CameraFrame.of(0, 1, 2, 60, 100, 0) == null);
        check("section end not overlaid", CameraFrame.of(0, 1, 3, 60, 100, 0) == null);
        check("type 14 not overlaid", CameraFrame.of(0, 14, 0, 60, 100, 0) == null);
        check("type 0 dropped", CameraFrame.of(0, 0, 0, 60, 100, 0) == null);
        check("grp 1 not mapped", CameraFrame.of(1, 3, 0, 60, 100, 0) == null);
        check("limit 0 unknown frame not overlaid", CameraFrame.of(0, 1, 0, 0, 100, 0) == null);
        check("negative distance", CameraFrame.of(0, 3, 0, 60, -1, 0) == null);
        eq("idle overspeed", 3, CameraFrame.OVERSPEED_IDLE);
        System.out.println("PASS CameraFrameTest");
    }
}
