import java.io.File;
import java.nio.file.Files;
import kr.gen5w.core.HudOptions;
import kr.gen5w.hud.CameraFrame;
import kr.gen5w.hud.ZoneWarning;

public final class HudOptionsTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) throws Exception {
        HudOptions d = HudOptions.defaults();
        check("defaults: everything shown", d.lanes && d.camera && d.section && d.school && d.bump && d.tunnel && d.toll && d.arrival);
        check("defaults: phone guidance first", d.phoneFirst);
        check("phone_first=off is kept", !HudOptions.parse("phone_first=off\n").phoneFirst && !d.with(HudOptions.PHONE_FIRST, "off").phoneFirst);
        check("an older options file without phone_first keeps it on", HudOptions.parse("lanes=on\ncamera=on\n").phoneFirst);
        check("defaults: the stock navigation's road", d.stockRoad && HudOptions.parse("lanes=on\n").stockRoad);
        check("stock_road=off is kept", !HudOptions.parse("stock_road=off\n").stockRoad
                && !HudOptions.parse(d.with(HudOptions.STOCK_ROAD, "off").format()).stockRoad);
        check("defaults: distances", d.cameraM == 500 && d.schoolM == 150 && d.bumpM == 100 && d.tunnelM == 1000 && d.tollM == 1000);
        check("defaults match the old constants", d.schoolM == (int) ZoneWarning.SCHOOL_START_M && d.bumpM == (int) ZoneWarning.BUMP_START_M);

        HudOptions p = HudOptions.parse("camera=off\nschool_m=300\nbump_m=999\ntunnel_m=abc\nunknown=1\nlanes=maybe\n=x\nnoequals\n");
        check("parse: flag off", !p.camera && p.lanes);
        check("parse: offered distance kept", p.schoolM == 300);
        check("parse: distance outside choices falls back", p.bumpM == 100 && p.tunnelM == 1000);
        check("parse: null text = defaults", HudOptions.parse(null).format().equals(d.format()));
        check("format/parse round trip", HudOptions.parse(p.format()).format().equals(p.format()));

        check("with: toggles one flag", !d.with(HudOptions.TUNNEL, "off").tunnel && d.with(HudOptions.TUNNEL, "off").toll);
        check("with: ignores a value outside the choices", d.with(HudOptions.CAMERA_M, "450").cameraM == 500);
        check("with: original unchanged", d.tunnel);
        HudOptions n = d;
        int[] seen = new int[HudOptions.CAMERA_CHOICES.length + 1];
        for (int i = 0; i < seen.length; i++) { seen[i] = n.cameraM; n = n.next(HudOptions.CAMERA_M); }
        check("next: walks every camera choice and wraps", seen[0] == 500 && seen[2] == 1000 && seen[3] == 200 && seen[5] == 500);
        check("a stored stock distance (0) becomes the default", HudOptions.parse("camera_m=0\n").cameraM == 500);
        check("next: tunnel wraps 1000 -> 300", d.next(HudOptions.TUNNEL_M).tunnelM == 300);

        File dir = Files.createTempDirectory("hudopts").toFile();
        check("read: missing file = defaults", HudOptions.read(dir).format().equals(d.format()));
        HudOptions w = d.with(HudOptions.LANES, "off").with(HudOptions.CAMERA_M, "700");
        check("write succeeds", HudOptions.write(dir, w));
        HudOptions r = HudOptions.read(dir);
        check("read back what was written", !r.lanes && r.cameraM == 700 && r.format().equals(w.format()));
        check("no temporary file left", !new File(dir, "hud-options.tmp").exists());
        check("read: null dir = defaults", HudOptions.read(null).format().equals(d.format()));

        // The chosen start distance applies to every camera type.
        check("chosen 500 m: limit 50 shown at 360 m", CameraFrame.of(0, 1, 0, 50, 360.0, 0, 500) != null);
        check("chosen 200 m: limit 100 not at 300 m", CameraFrame.of(0, 1, 0, 100, 300.0, 0, 200) == null);
        check("chosen 300 m: type 3 shown at 250 m", CameraFrame.of(0, 3, 0, 50, 250.0, 0, 300) != null);
        check("chosen distance does not show a non-HUD camera", CameraFrame.of(0, 0, 0, 60, 50.0, 0, 1000) == null);

        ZoneWarning z = new ZoneWarning();
        check("school at 250 m: off with 150 m", z.tick(250.0, Double.NaN, 0.0, 150.0, 100.0) == ZoneWarning.NONE);
        check("school at 250 m: on with 300 m", z.tick(250.0, Double.NaN, 0.0, 300.0, 100.0) == ZoneWarning.SCHOOL);
        z.reset();
        check("bump at 140 m: on with 150 m", z.tick(Double.NaN, 140.0, 0.0, 150.0, 150.0) == ZoneWarning.BUMP);

        if (failures != 0) { System.out.println("== HudOptions: " + failures + " failed"); System.exit(1); }
        System.out.println("== HudOptions: all passed");
    }
}
