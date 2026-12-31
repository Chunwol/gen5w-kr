import kr.gen5w.hud.CameraFrame;
import kr.gen5w.hud.SectionSpeed;

public final class SectionSpeedTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }
    static final int N = Integer.MIN_VALUE;
    static final String R = "경부고속도로";

    public static void main(String[] args) {
        SectionSpeed s = new SectionSpeed();
        s.tick(500, 0, 1, 2, 100, 300, R, 26);
        s.tick(500, 0, 1, 2, 100, 30, R, 26);
        check("no section before the start is passed", !s.active() && s.frame(90) == null);
        s.tick(N, 0, 0, 0, 0, 0, R, 26);
        check("passing the start opens the section ending at id+1", s.active() && s.endId() == 501 && s.limit() == 100);
        CameraFrame.Out f = s.frame(90);
        check("section shows its limit as a spot camera, no alarm below it", f != null && f.speedInfoType == 1
                && f.cameraSafetyAlert == 1 && f.speedLimit == 100 && f.overSpeedAlarm == 0);
        check("current speed above the limit raises the alarm", s.frame(101).overSpeedAlarm == 1);
        check("average invalid right after the start", s.averageKmh() == -1);
        s.tick(900, 0, 1, 0, 80, 40, R, 25);
        s.tick(N, 0, 0, 0, 0, 0, R, 25);
        check("a spot camera inside does not end the section", s.active());
        s.tick(N, 0, 0, 0, 0, 0, "", 25);
        check("an unknown road name does not end the section", s.active());
        s.tick(501, 0, 1, 3, 100, 200, R, 25);
        s.tick(501, 0, 1, 3, 100, 20, R, 25);
        s.tick(N, 0, 0, 0, 0, 0, R, 25);
        check("passing the paired end closes the section", !s.active() && s.frame(90) == null);

        // Code review 2026-12-29: the tick that opens the section counted its distance with no time.
        SectionSpeed e = new SectionSpeed();
        e.tick(500, 0, 1, 2, 100, 300, R, 26);
        e.tick(500, 0, 1, 2, 100, 30, R, 26);
        e.elapse(1000); e.tick(N, 0, 0, 0, 0, 0, R, 26);
        int worst = 0; boolean alarm = false;
        for (int i = 0; i < 20; i++) {
            e.elapse(1000); e.tick(N, 0, 0, 0, 0, 0, R, 26);
            worst = Math.max(worst, e.averageKmh());
            if (e.frame(93).overSpeedAlarm != 0) alarm = true;
        }
        check("average right after the start is not above the driven speed (worst " + worst + ")", worst <= 94 && !alarm);
        SectionSpeed nan = new SectionSpeed();
        nan.tick(500, 0, 1, 2, 100, 30, R, 26);
        nan.elapse(1000); nan.tick(N, 0, 0, 0, 0, 0, R, 26);
        nan.elapse(1000); nan.tick(N, 0, 0, 0, 0, 0, R, Double.NaN);
        for (int i = 0; i < 3; i++) { nan.elapse(1000); nan.tick(N, 0, 0, 0, 0, 0, R, 26); }
        check("a distance that is not a number is skipped (" + nan.averageKmh() + ")", nan.averageKmh() == 70);

        // Average = distance / time since the start, stops included.
        SectionSpeed a = new SectionSpeed();
        a.tick(900, 0, 1, 2, 80, 20, R, 0);
        a.tick(N, 0, 0, 0, 0, 0, R, 0);
        for (int i = 0; i < 10; i++) { a.elapse(1000); a.tick(N, 0, 0, 0, 0, 0, R, 25); }   // 250 m in 10 s = 90 km/h
        check("average from distance and time", a.averageKmh() == 90);
        check("average above the limit raises the alarm at a legal speed", a.frame(70).overSpeedAlarm == 1);
        for (int i = 0; i < 5; i++) a.elapse(1000);                                          // stopped 5 s: 250 m / 15 s = 60
        check("stopped time lowers the average", a.averageKmh() == 60);
        check("average and speed below the limit: no alarm", a.frame(0).overSpeedAlarm == 0);
        a.elapse(-5);
        check("negative time is ignored", a.averageKmh() == 60);

        SectionSpeed off = new SectionSpeed();
        off.tick(600, 0, 1, 2, 80, 10, R, 20);
        off.tick(N, 0, 0, 0, 0, 0, R, 20);
        for (int i = 0; i < SectionSpeed.LEAVE_TICKS - 1; i++) off.tick(N, 0, 0, 0, 0, 0, "국도1호선", 20);
        check("a brief other-road match keeps the section", off.active());
        off.tick(N, 0, 0, 0, 0, 0, "국도1호선", 20);
        check("leaving the section road closes it", !off.active());

        SectionSpeed j = new SectionSpeed();
        j.tick(701, 0, 1, 3, 100, 50, R, 25);
        j.tick(N, 0, 0, 0, 0, 0, R, 25);
        check("an end without its start opens nothing", !j.active());
        SectionSpeed far = new SectionSpeed();
        far.tick(800, 0, 1, 2, 80, 400, R, 20);
        far.tick(N, 0, 0, 0, 0, 0, R, 20);
        check("a start lost far away is not taken as passed", !far.active());
        SectionSpeed m = new SectionSpeed();
        m.tick(600, 0, 1, 2, 80, 10, "", 20);
        m.tick(N, 0, 0, 0, 0, 0, "", 20);
        for (int i = 0; i < 1600; i++) m.tick(N, 0, 0, 0, 0, 0, "", 20);
        check("section dropped after 30 km without its end", !m.active());
        if (failures > 0) { System.out.println("== SectionSpeed: " + failures + " failed"); System.exit(1); }
        System.out.println("== SectionSpeed: all passed");
    }
}
