import java.io.File;
import kr.gen5w.core.HudSwitch;

public final class HudSwitchTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }
    public static void main(String[] args) throws Exception {
        File dir = File.createTempFile("hud", "dir"); dir.delete(); dir.mkdir(); dir.deleteOnExit();
        check("no flag means the HUD is on", !HudSwitch.isOff(dir));
        check("turning off succeeds", HudSwitch.setOff(dir, true));
        check("flag means the HUD is off", HudSwitch.isOff(dir));
        check("turning off twice succeeds", HudSwitch.setOff(dir, true));
        check("turning on succeeds", HudSwitch.setOff(dir, false));
        check("no flag again", !HudSwitch.isOff(dir));
        check("turning on twice succeeds", HudSwitch.setOff(dir, false));
        File odd = new File(dir, "hud-disabled"); odd.mkdir();
        check("a folder with the flag name does not count", !HudSwitch.isOff(dir));
        check("turning off with a folder in the way fails", !HudSwitch.setOff(dir, true));
        odd.delete();
        check("null folder is on", !HudSwitch.isOff(null));
        check("null folder cannot be changed", !HudSwitch.setOff(null, true));
        check("missing folder cannot be changed", !HudSwitch.setOff(new File("no-such-dir-xyz"), true));
        check("far-3km defaults off", !HudSwitch.isFarStraight3km(dir));
        check("enabling far-3km succeeds", HudSwitch.setFarStraight3km(dir, true) && HudSwitch.isFarStraight3km(dir));
        check("disabling far-3km succeeds", HudSwitch.setFarStraight3km(dir, false) && !HudSwitch.isFarStraight3km(dir));
        check("null folder far-3km stays false", !HudSwitch.isFarStraight3km(null) && !HudSwitch.setFarStraight3km(null, true));
        check("map-match defaults on", HudSwitch.isMapMatchEnabled(dir));
        check("disabling map-match succeeds", HudSwitch.setMapMatchEnabled(dir, false) && !HudSwitch.isMapMatchEnabled(dir));
        check("re-enabling map-match succeeds", HudSwitch.setMapMatchEnabled(dir, true) && HudSwitch.isMapMatchEnabled(dir));
        check("null folder map-match defaults on", HudSwitch.isMapMatchEnabled(null));
        check("stock-idle-lane defaults on", HudSwitch.isStockIdleLaneEnabled(dir));
        check("disabling stock-idle-lane succeeds", HudSwitch.setStockIdleLaneEnabled(dir, false) && !HudSwitch.isStockIdleLaneEnabled(dir));
        check("re-enabling stock-idle-lane succeeds", HudSwitch.setStockIdleLaneEnabled(dir, true) && HudSwitch.isStockIdleLaneEnabled(dir));
        check("haf-lane defaults on", HudSwitch.isHafLaneEnabled(dir));
        check("disabling haf-lane succeeds", HudSwitch.setHafLaneEnabled(dir, false) && !HudSwitch.isHafLaneEnabled(dir));
        check("re-enabling haf-lane succeeds", HudSwitch.setHafLaneEnabled(dir, true) && HudSwitch.isHafLaneEnabled(dir));
        new File(dir, "hud-disabled").delete();
        new File(dir, "hud-far-3km").delete();
        new File(dir, "hud-map-match-off").delete();
        new File(dir, "hud-idle-lane-off").delete();
        new File(dir, "hud-haf-lane-off").delete();
        if (failures != 0) { System.out.println("== HudSwitch: " + failures + " failed"); System.exit(1); }
        System.out.println("== HudSwitch: all passed");
    }
}
