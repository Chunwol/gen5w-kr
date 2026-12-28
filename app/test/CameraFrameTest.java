import kr.gen5w.hud.CameraFrame;

public final class CameraFrameTest {
    private static void check(String n, boolean ok) { if (!ok) throw new AssertionError(n); }
    private static void eq(String n, int e, int a) { if (e != a) throw new AssertionError(n + " expected=" + e + " got=" + a); }

    public static void main(String[] args) {
        // Stock conversion uses alert 3 for spdInfo 5 outside a school zone.
        // Inside an active school zone (entry record passed), alert 1 or 2 becomes 5 and 3 becomes 6.
        CameraFrame.Out o = CameraFrame.of(0, 3, 0, 50, 90.0, 40, 600);
        check("type 3 shown inside 100 m", o != null);
        eq("type3 spd", 5, o.speedInfoType); eq("type3 without confirmed Safety context", 3, o.cameraSafetyAlert);
        eq("type3 limit", 50, o.speedLimit); eq("not over", 0, o.overSpeedAlarm);
        CameraFrame.Out oSchool = CameraFrame.inSchoolZone(o, true);
        eq("type3 in active school zone alert -> 6", 6, oSchool.cameraSafetyAlert);
        eq("type3 in active school zone spd unchanged", o.speedInfoType, oSchool.speedInfoType);
        eq("type3 in active school zone limit unchanged", o.speedLimit, oSchool.speedLimit);
        eq("type3 in active school zone over unchanged", o.overSpeedAlarm, oSchool.overSpeedAlarm);
        eq("type3 in active school zone wz unchanged", 0, oSchool.warningZone);
        eq("early warning (not active) keeps alert 3", 3, CameraFrame.inSchoolZone(o, false).cameraSafetyAlert);
        eq("schoolZoneAlert maps 1 -> 5", 5, CameraFrame.schoolZoneAlert(1));
        eq("schoolZoneAlert maps 2 -> 5", 5, CameraFrame.schoolZoneAlert(2));
        eq("schoolZoneAlert maps 3 -> 6", 6, CameraFrame.schoolZoneAlert(3));
        eq("schoolZoneAlert leaves 4 unchanged", 4, CameraFrame.schoolZoneAlert(4));
        eq("schoolZoneAlert leaves 0 unchanged", 0, CameraFrame.schoolZoneAlert(0));
        check("inSchoolZone handles null", CameraFrame.inSchoolZone(null, true) == null);
        check("shown just inside the chosen distance", CameraFrame.of(0, 3, 0, 50, 499.0, 40, 500) != null);
        check("not shown at the chosen distance (strict <)", CameraFrame.of(0, 3, 0, 50, 500.0, 40, 500) == null);
        eq("over strict >", 0, CameraFrame.of(0, 3, 0, 50, 50.0, 50, 600).overSpeedAlarm);
        eq("over", 1, CameraFrame.of(0, 3, 0, 50, 50.0, 51, 600).overSpeedAlarm);
        eq("speed unknown no alarm", 0, CameraFrame.of(0, 3, 0, 50, 50.0, -1, 600).overSpeedAlarm);
        // type 1/sub 0 and type 20: spd 1 / alert 1.
        CameraFrame.Out f = CameraFrame.of(0, 1, 0, 60, 410.0, 0, 600);
        check("type1 shown at 410 m", f != null);
        eq("type1 spd", 1, f.speedInfoType); eq("type1 alert", 1, f.cameraSafetyAlert);
        CameraFrame.Out fSchool = CameraFrame.inSchoolZone(f, true);
        eq("type1 in active school zone alert -> 5", 5, fSchool.cameraSafetyAlert);
        eq("type1 in active school zone spd unchanged", 1, fSchool.speedInfoType);
        eq("type1 in active school zone limit unchanged", 60, fSchool.speedLimit);
        eq("section frame in active school zone alert -> 5", 5,
                CameraFrame.inSchoolZone(CameraFrame.section(50, true), true).cameraSafetyAlert);
        eq("section frame over unchanged in school zone", 1,
                CameraFrame.inSchoolZone(CameraFrame.section(50, true), true).overSpeedAlarm);
        check("the limit does not change the distance", CameraFrame.of(0, 1, 0, 30, 499.0, 0, 500) != null
                && CameraFrame.of(0, 1, 0, 110, 501.0, 0, 500) == null);
        CameraFrame.Out t20 = CameraFrame.of(0, 20, 0, 60, 400.0, 0, 600);
        check("type20 shown", t20 != null);
        eq("type20 spd", 1, t20.speedInfoType); eq("type20 alert", 1, t20.cameraSafetyAlert);
        // Proven from V039 libExSLNavi.so (GetAipKind -> MakeIconId -> SpdInfo -> CameraSafetyAlert):
        // type 1/sub 1: the stock engine showed none of them in 34 passes (12/10-12/27)
        check("type1 sub1 not shown", CameraFrame.of(0, 1, 1, 60, 100, 0, 600) == null);
        // type 1/sub 2 (kind 4 -> 0x89) and sub 3 (kind 5 -> 0x8a/0x8d) -> spd 1 / alert 1
        CameraFrame.Out s2 = CameraFrame.of(0, 1, 2, 80, 500, 85, 600);
        check("section start shown", s2 != null);
        eq("section start spd", 1, s2.speedInfoType); eq("section start alert", 1, s2.cameraSafetyAlert);
        eq("section start over", 1, s2.overSpeedAlarm);
        CameraFrame.Out s3 = CameraFrame.of(0, 1, 3, 80, 500, 75, 600);
        check("section end shown", s3 != null);
        eq("section end spd", 1, s3.speedInfoType); eq("section end alert", 1, s3.cameraSafetyAlert);
        eq("section end not over", 0, s3.overSpeedAlarm);
        // type 14 (kind 21 -> 0x87) -> spd 7 / alert 4
        CameraFrame.Out t14 = CameraFrame.of(0, 14, 0, 50, 200, 55, 600);
        check("type 14 shown", t14 != null);
        eq("type 14 spd", 7, t14.speedInfoType); eq("type 14 alert", 4, t14.cameraSafetyAlert);
        eq("type 14 over", 1, t14.overSpeedAlarm);
        eq("type 14 in active school zone keeps alert 4", 4, CameraFrame.inSchoolZone(t14, true).cameraSafetyAlert);
        CameraFrame.Out sz = CameraFrame.zone(2);
        eq("zone frame untouched by inSchoolZone", 53, CameraFrame.inSchoolZone(sz, true).cameraSafetyAlert);
        check("type 0 dropped", CameraFrame.of(0, 0, 0, 60, 100, 0, 600) == null);
        check("grp 1 not mapped", CameraFrame.of(1, 3, 0, 60, 100, 0, 600) == null);
        check("limit 0 unknown frame not overlaid", CameraFrame.of(0, 1, 0, 0, 100, 0, 600) == null);
        check("negative distance", CameraFrame.of(0, 3, 0, 60, -1, 0, 600) == null);
        eq("idle overspeed", 3, CameraFrame.OVERSPEED_IDLE);
        System.out.println("PASS CameraFrameTest");
    }
}
