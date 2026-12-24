import kr.gen5w.hud.CameraFrame;
import kr.gen5w.hud.ZoneWarning;

public final class ZoneWarningTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) {
        double N = Double.NaN;
        ZoneWarning z = new ZoneWarning();
        check("nothing ahead shows nothing", z.tick(N, N, 10) == ZoneWarning.NONE);
        check("school zone 200 m ahead not yet shown", z.tick(200, N, 10) == ZoneWarning.NONE);
        check("school zone shown from 150 m", z.tick(150, N, 10) == ZoneWarning.SCHOOL);
        check("school zone kept while approaching", z.tick(20, N, 10) == ZoneWarning.SCHOOL);
        check("school zone held just after the record", z.tick(N, N, 10) == ZoneWarning.SCHOOL);
        check("school zone still held within 30 m", z.tick(N, N, 15) == ZoneWarning.SCHOOL);
        check("school zone ends after the hold", z.tick(N, N, 10) == ZoneWarning.NONE);
        check("standing still does not use up the hold", z.tick(100, N, 0) == ZoneWarning.SCHOOL
                && z.tick(N, N, 0) == ZoneWarning.SCHOOL && z.tick(N, N, 0) == ZoneWarning.SCHOOL);
        z.reset();
        check("reset clears the hold", z.tick(N, N, 0) == ZoneWarning.NONE);
        check("bump 120 m ahead not yet shown", z.tick(N, 120, 10) == ZoneWarning.NONE);
        check("bump shown from 100 m", z.tick(N, 100, 10) == ZoneWarning.BUMP);
        check("bump ends at the bump (no hold)", z.tick(N, N, 10) == ZoneWarning.NONE);
        check("school zone wins over a nearer bump", z.tick(140, 30, 10) == ZoneWarning.SCHOOL);
        check("bump during the school hold keeps school", z.tick(N, 50, 10) == ZoneWarning.SCHOOL);
        check("bump after the hold is shown", z.tick(N, 40, 30) == ZoneWarning.BUMP);
        check("negative distance is ignored", new ZoneWarning().tick(-5, -5, 10) == ZoneWarning.NONE);

        CameraFrame.Out school = CameraFrame.zone(ZoneWarning.SCHOOL);
        check("school frame = wz 2 / csa 53, no camera, no limit", school != null && school.warningZone == 2
                && school.cameraSafetyAlert == 53 && school.speedInfoType == 0 && school.speedLimit == 0
                && school.overSpeedAlarm == 0);
        CameraFrame.Out bump = CameraFrame.zone(ZoneWarning.BUMP);
        check("bump frame = wz 8 / csa 59", bump != null && bump.warningZone == 8 && bump.cameraSafetyAlert == 59
                && bump.speedInfoType == 0);
        check("unconfirmed zones are not produced", CameraFrame.zone(1) == null && CameraFrame.zone(4) == null
                && CameraFrame.zone(0) == null);
        check("zone frames differ from each other", !school.equals(bump));
        check("camera frames keep warningZone 0", CameraFrame.of(0, 1, 0, 60, 100, 50, 500).warningZone == 0);
        if (failures > 0) { System.out.println(failures + " failures"); System.exit(1); }
        System.out.println("ZoneWarningTest: all passed");
    }
}
