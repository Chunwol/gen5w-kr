import kr.gen5w.hud.CameraFrame;

public final class CameraFrameTest {
    private static void check(String n, boolean ok) { if (!ok) throw new AssertionError(n); }
    private static void eq(String n, int e, int a) { if (e != a) throw new AssertionError(n + " expected=" + e + " got=" + a); }

    public static void main(String[] args) {
        // Stock conversion uses alert 3 for spdInfo 5. The logged alert 6
        // additionally requires an independent Safety item, absent from TP.
        CameraFrame.Out o = CameraFrame.of(0, 3, 0, 50, 90.0, 40);
        check("type 3 shown inside 100 m", o != null);
        eq("type3 spd", 5, o.speedInfoType); eq("type3 without confirmed Safety context", 3, o.cameraSafetyAlert);
        eq("type3 limit", 50, o.speedLimit); eq("not over", 0, o.overSpeedAlarm);
        // Car 2026-12-22 08:33: stock started a type 3 limit 60 camera at ~413 m (limit table 420 m).
        check("type 3 limit 50 shown at 340 m", CameraFrame.of(0, 3, 0, 50, 340.0, 40) != null);
        check("type 3 limit 50 not shown at 350 m (strict <)", CameraFrame.of(0, 3, 0, 50, 350.0, 40) == null);
        check("type 3 limit 60 shown at 413 m", CameraFrame.of(0, 3, 0, 60, 413.0, 40) != null);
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
        eq("start type 3 uses the limit table", 760, CameraFrame.startDistanceM(3, 110));
        eq("start type 3 limit 60", 420, CameraFrame.startDistanceM(3, 60));
        // Proven from V039 libExSLNavi.so (GetAipKind -> MakeIconId -> SpdInfo -> CameraSafetyAlert):
        // type 1/sub 1: the car's stock engine sends spd 1 / alert 1 (52 frames, 3 cameras); 3/2 drew a blue sign
        CameraFrame.Out s1 = CameraFrame.of(0, 1, 1, 60, 100, 0);
        check("type1 sub1 shown", s1 != null);
        eq("type1 sub1 spd", 1, s1.speedInfoType); eq("type1 sub1 alert", 1, s1.cameraSafetyAlert);
        // type 1/sub 2 (kind 4 -> 0x89) and sub 3 (kind 5 -> 0x8a/0x8d) -> spd 1 / alert 1
        CameraFrame.Out s2 = CameraFrame.of(0, 1, 2, 80, 500, 85);
        check("section start shown", s2 != null);
        eq("section start spd", 1, s2.speedInfoType); eq("section start alert", 1, s2.cameraSafetyAlert);
        eq("section start over", 1, s2.overSpeedAlarm);
        CameraFrame.Out s3 = CameraFrame.of(0, 1, 3, 80, 500, 75);
        check("section end shown", s3 != null);
        eq("section end spd", 1, s3.speedInfoType); eq("section end alert", 1, s3.cameraSafetyAlert);
        eq("section end not over", 0, s3.overSpeedAlarm);
        // type 14 (kind 21 -> 0x87) -> spd 7 / alert 4
        CameraFrame.Out t14 = CameraFrame.of(0, 14, 0, 50, 200, 55);
        check("type 14 shown", t14 != null);
        eq("type 14 spd", 7, t14.speedInfoType); eq("type 14 alert", 4, t14.cameraSafetyAlert);
        eq("type 14 over", 1, t14.overSpeedAlarm);
        check("type 0 dropped", CameraFrame.of(0, 0, 0, 60, 100, 0) == null);
        check("grp 1 not mapped", CameraFrame.of(1, 3, 0, 60, 100, 0) == null);
        check("limit 0 unknown frame not overlaid", CameraFrame.of(0, 1, 0, 0, 100, 0) == null);
        check("negative distance", CameraFrame.of(0, 3, 0, 60, -1, 0) == null);
        eq("idle overspeed", 3, CameraFrame.OVERSPEED_IDLE);
        System.out.println("PASS CameraFrameTest");
    }
}
