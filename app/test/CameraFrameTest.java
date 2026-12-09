import kr.gen5w.hud.CameraFrame;

public final class CameraFrameTest {
    private static void check(String n, boolean ok) { if (!ok) throw new AssertionError(n); }
    private static void eq(String n, int e, int a) { if (e != a) throw new AssertionError(n + " expected=" + e + " got=" + a); }

    public static void main(String[] args) {
        // Car-observed frame: TP type 3, limit 80, unit 1 -> speedInfoType 5, cameraSafetyAlert 3.
        CameraFrame.Out o = CameraFrame.of(0, 3, 0, 80, 300.0, 60);
        check("type 3 shown", o != null);
        eq("type3 spd", 5, o.speedInfoType); eq("type3 alert", 3, o.cameraSafetyAlert);
        eq("type3 limit", 80, o.speedLimit); eq("not over", 0, o.overSpeedAlarm);
        eq("over strict >", 0, CameraFrame.of(0, 3, 0, 80, 300.0, 80).overSpeedAlarm);
        eq("over", 1, CameraFrame.of(0, 3, 0, 80, 300.0, 81).overSpeedAlarm);
        eq("speed unknown no alarm", 0, CameraFrame.of(0, 3, 0, 80, 300.0, -1).overSpeedAlarm);
        // Start distance: 80 km/h -> 560 m (strict <).
        check("inside 560", CameraFrame.of(0, 3, 0, 80, 559.9, 0) != null);
        check("at 560 not shown", CameraFrame.of(0, 3, 0, 80, 560.0, 0) == null);
        eq("start 30", 210, CameraFrame.startDistanceM(30));
        eq("start 31", 280, CameraFrame.startDistanceM(31));
        eq("start 100", 690, CameraFrame.startDistanceM(100));
        eq("start 110", 760, CameraFrame.startDistanceM(110));
        eq("start 111", 830, CameraFrame.startDistanceM(111));
        // Kinds from CATE_TO_KIND.md.
        eq("fixed type1 sub0", 1, CameraFrame.of(0, 1, 0, 60, 100, 0).speedInfoType);
        eq("fixed alert", 1, CameraFrame.of(0, 1, 0, 60, 100, 0).cameraSafetyAlert);
        eq("type1 sub1 spd", 3, CameraFrame.of(0, 1, 1, 60, 100, 0).speedInfoType);
        eq("type1 sub1 alert", 2, CameraFrame.of(0, 1, 1, 60, 100, 0).cameraSafetyAlert);
        eq("section start", 1, CameraFrame.of(0, 1, 2, 60, 100, 0).speedInfoType);
        eq("section end", 1, CameraFrame.of(0, 1, 3, 60, 100, 0).speedInfoType);
        eq("type14 spd", 7, CameraFrame.of(0, 14, 0, 60, 100, 0).speedInfoType);
        eq("type14 alert", 4, CameraFrame.of(0, 14, 0, 60, 100, 0).cameraSafetyAlert);
        eq("type20 spd", 1, CameraFrame.of(0, 20, 0, 60, 100, 0).speedInfoType);
        // limit 0 -> even speedInfoType, no overspeed.
        CameraFrame.Out z = CameraFrame.of(0, 3, 0, 0, 100, 120);
        eq("limit0 spd 6", 6, z.speedInfoType); eq("limit0 alert", 3, z.cameraSafetyAlert); eq("limit0 no over", 0, z.overSpeedAlarm);
        // Dropped / unknown records.
        check("type 0 dropped", CameraFrame.of(0, 0, 0, 60, 100, 0) == null);
        check("grp 1 not mapped", CameraFrame.of(1, 3, 0, 60, 100, 0) == null);
        check("unknown type", CameraFrame.of(0, 9, 0, 60, 100, 0) == null);
        check("negative distance", CameraFrame.of(0, 3, 0, 60, -1, 0) == null);
        eq("idle overspeed", 3, CameraFrame.OVERSPEED_IDLE);
        System.out.println("PASS CameraFrameTest");
    }
}
