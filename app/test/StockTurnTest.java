import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.hud.StockTurn;
import kr.gen5w.hud.TurnFrame;

public final class StockTurnTest {
    private static void check(String n, int e, int a) {
        if (e != a) throw new AssertionError(n + " expected=0x" + Integer.toHexString(e) + " got=0x" + Integer.toHexString(a));
    }
    private static void check(String n, boolean a) { if (!a) throw new AssertionError(n); }
    private static void corrected(String n, int icon, int main, int mask, int direction, int... angles) {
        int[] a = StockTurn.correctedAngles(angles, main, icon);
        check(n + " mask", mask, StockTurn.maskFromAnglesAndMain(a, a[main]));
        check(n + " direction", direction, StockTurn.directionFromAngle(a[main]));
    }

    public static void main(String[] args) {
        // Proven 15-spoke SetSideStreetBit masks from stock drive-00.log and libExSLNavi.so.
        check("straight+slight-right", 0x0003, StockTurn.maskFromAngles(0, 22));
        check("straight+left", 0x0801, StockTurn.maskFromAngles(0, 270));
        check("straight+diagonal-left", 0x1001, StockTurn.maskFromAngles(0, 292));
        check("three-way", 0x4003, StockTurn.maskFromAngles(0, 22, 337));
        check("incoming excluded when non-main", 0x0001, StockTurn.maskFromAngles(0, 180));
        check("near-uturn main right-of-180", 0x0081, StockTurn.maskFromAnglesAndMain(new int[]{0}, 175));
        check("near-uturn main left-of-180", 0x0101, StockTurn.maskFromAnglesAndMain(new int[]{0}, 185));
        for (int deg = 0; deg < 360; deg++) {
            int bit = StockTurn.maskFromAnglesAndMain(new int[]{deg}, deg);
            check("bit 15 never set at " + deg, (bit & 0x8000) == 0);
        }
        check("right direction", 12, StockTurn.directionFromAngle(90));
        check("left direction", 36, StockTurn.directionFromAngle(270));
        check("near bar at 400m", 10, StockTurn.remainRatio(400));
        check("near bar at 0m drains to 1", 1, StockTurn.remainRatio(0));
        check("far bar hidden", 15, StockTurn.remainRatio(401));
        check("stock drive 290/340", 8, StockTurn.remainRatio(290, true, 340));
        check("stock drive 250/340", 7, StockTurn.remainRatio(250, true, 340));
        check("stock drive 90/340", 2, StockTurn.remainRatio(90, true, 340));
        check("stock drive 60/340", 1, StockTurn.remainRatio(60, true, 340));
        check("guideDistance caps at 400", 400, (int) StockTurn.guideDistance(700));
        check("guideDistance keeps entry < 400", 250, (int) StockTurn.guideDistance(250));
        check("clear frame uses idle displayType 8", 8, StockTurn.build(null, 0, -1, false).displayType);

        // Near/far hysteresis (400m enter, 550m exit).
        check("far stays far above 400", !StockTurn.near(401, false));
        check("near hysteresis enters at 400", StockTurn.near(400, false));
        check("near hysteresis holds at 550", StockTurn.near(550, true));
        check("near hysteresis exits at 551", !StockTurn.near(551, true));

        // Ordinary turn: far keeps icon, near switches to SetCaseTurnPoint (0x0d) with real angles & combi=0.
        Maneuver turn = new Maneuver();
        turn.type = 1; turn.drivingSide = 0; turn.junctionType = 0;
        turn.exitAngle = -90;
        turn.hasJunctionElementAngles = true;
        turn.junctionElementAngles = new int[]{0, 22, 270};
        int icon = ClusterIcon.of(turn);
        check("left turn icon", 0x46, icon);
        StockTurn.Frame farTurn = StockTurn.build(turn, icon, 700, false);
        check("far keeps Korean icon", icon, farTurn.displayType);
        check("far clears sideStreet", 0, farTurn.sideStreet);
        check("far clears direction", 0, farTurn.directionType);
        check("far clears combi", 0, farTurn.combiSideStreet);
        StockTurn.Frame nearTurn = StockTurn.build(turn, icon, 400, farTurn.near);
        check("near switches to TURN 0x0d", StockTurn.DISPLAY_TURN, nearTurn.displayType);
        check("near uses junction angles + exit", 0x0803, nearTurn.sideStreet);
        check("near uses clockwise exit dir", 36, nearTurn.directionType);
        check("near keeps combi 0", 0, nearTurn.combiSideStreet);

        // Fallback when angles are absent.
        Maneuver noAngles = new Maneuver();
        noAngles.type = 2; noAngles.drivingSide = 0; noAngles.junctionType = 0; noAngles.exitAngle = 90;
        StockTurn.Frame nearFallback = StockTurn.build(noAngles, ClusterIcon.of(noAngles), 200, false);
        check("fallback turn 0x0d", StockTurn.DISPLAY_TURN, nearFallback.displayType);
        check("fallback right mask", 0x0011, nearFallback.sideStreet);
        check("fallback right dir", 12, nearFallback.directionType);

        // U-turn, Fork, ExpExit, Overpass, Underpass, Rotary, Tunnel/Toll, Dest.
        Maneuver uturn = new Maneuver(); uturn.type = 4; uturn.drivingSide = 0; uturn.junctionType = 0;
        StockTurn.Frame uFrame = StockTurn.build(uturn, 0x48, 250, false);
        check("uturn 0x1f", StockTurn.DISPLAY_UTURN, uFrame.displayType);
        check("uturn rhd dir 36", 36, uFrame.directionType);

        Maneuver fork = new Maneuver(); fork.type = 52; fork.drivingSide = 0; fork.junctionType = 0;
        StockTurn.Frame fFrame = StockTurn.build(fork, 0xae, 300, false);
        check("fork without angles 0x19", StockTurn.DISPLAY_FORK_Y, fFrame.displayType);
        check("left fork dir 36", 36, fFrame.directionType);

        Maneuver exitR = new Maneuver(); exitR.type = 23; exitR.drivingSide = 0; exitR.junctionType = 0;
        StockTurn.Frame erFrame = StockTurn.build(exitR, ClusterIcon.IC_EXIT_R, 300, false);
        check("exit right 0x11", StockTurn.DISPLAY_EXP_EXIT_RIGHT, erFrame.displayType);
        check("exit right dir 12", 12, erFrame.directionType);

        Maneuver enter = new Maneuver();
        enter.type = 9;
        enter.drivingSide = 0;
        enter.exitAngle = 45;
        enter.hasJunctionElementAngles = true;
        enter.junctionElementAngles = new int[]{0, 45, -90};
        int ramp = ClusterIcon.of(enter);
        check("right ramp remains the far icon above 400 m", ClusterIcon.IC_ENTER_R,
                StockTurn.build(enter, ramp, 401, false).displayType);
        StockTurn.Frame nearRamp = StockTurn.build(enter, ramp, 400, false);
        check("V039 SetCaseTurnPoint switches the near ramp to a junction", StockTurn.DISPLAY_TURN, nearRamp.displayType);
        check("near ramp keeps measured exit angle", 6, nearRamp.directionType);
        check("near ramp keeps approach geometry and other exits", 0x0805, nearRamp.sideStreet);
        byte[] list = TurnFrame.encode(new int[]{ramp, 0x46, 0xb2}, "고속도로 방면");
        check("F2 retains the ramp icon ID at the near threshold", ramp, list[2] & 255);
        byte[] withUnderpass = TurnFrame.withFirstIcon(list, ClusterIcon.UNDERPASS_ENTRY_R);
        check("F2 override selects the stock underpass glyph", ClusterIcon.UNDERPASS_ENTRY_R, withUnderpass[2] & 255);
        check("F2 override leaves the original buffer unchanged", ramp, list[2] & 255);
        withUnderpass[2] = list[2];
        check("F2 preserves every other icon and road-name byte", java.util.Arrays.equals(list, withUnderpass));
        byte[] clearList = TurnFrame.clear();
        check("F2 clear stays clear", TurnFrame.withFirstIcon(clearList, ClusterIcon.UNDERPASS_ENTRY_R) == clearList);
        check("F2 keeps spinner codes out", TurnFrame.withFirstIcon(list, TurnFrame.ICON_NO_DIRECTION) == list);
        check("left ramp without measured geometry keeps its side", 42,
                StockTurn.build(null, ClusterIcon.IC_ENTER_L, 300, false).directionType);
        check("unspecified centre exit retains its projection icon", ClusterIcon.IC_EXIT_C,
                StockTurn.build(null, ClusterIcon.IC_EXIT_C, 300, false).displayType);

        StockTurn.Frame overR = StockTurn.build(null, ClusterIcon.OVERPASS_ENTRY_R, 200, false);
        check("overpass entry right 0x2b", StockTurn.DISPLAY_OVERPASS_RIGHT, overR.displayType);
        check("overpass entry right dir 12", 12, overR.directionType);

        StockTurn.Frame overSL = StockTurn.build(null, ClusterIcon.OVERPASS_SIDE_L, 200, false);
        check("overpass side left 0x2b", StockTurn.DISPLAY_OVERPASS_RIGHT, overSL.displayType);
        check("overpass side left dir 36", 36, overSL.directionType);

        StockTurn.Frame overL = StockTurn.build(null, ClusterIcon.OVERPASS_ENTRY_LC, 200, false);
        check("overpass entry left 0x2c", StockTurn.DISPLAY_OVERPASS_LEFT, overL.displayType);
        check("overpass entry left dir 36", 36, overL.directionType);

        StockTurn.Frame overSR = StockTurn.build(null, ClusterIcon.OVERPASS_SIDE_R, 200, false);
        check("overpass side right 0x2c", StockTurn.DISPLAY_OVERPASS_LEFT, overSR.displayType);
        check("overpass side right dir 12", 12, overSR.directionType);

        StockTurn.Frame underR = StockTurn.build(null, ClusterIcon.UNDERPASS_ENTRY_R, 200, false);
        check("underpass entry right 0x2d", StockTurn.DISPLAY_UNDERPASS_RIGHT, underR.displayType);
        check("underpass entry right dir 12", 12, underR.directionType);

        StockTurn.Frame underSL = StockTurn.build(null, ClusterIcon.UNDERPASS_SIDE_L, 200, false);
        check("underpass side left 0x2d", StockTurn.DISPLAY_UNDERPASS_RIGHT, underSL.displayType);
        check("underpass side left dir 36", 36, underSL.directionType);

        StockTurn.Frame underL = StockTurn.build(null, ClusterIcon.UNDERPASS_ENTRY_LC, 200, false);
        check("underpass entry left 0x2e", StockTurn.DISPLAY_UNDERPASS_LEFT, underL.displayType);
        check("underpass entry left dir 36", 36, underL.directionType);

        StockTurn.Frame underSR = StockTurn.build(null, ClusterIcon.UNDERPASS_SIDE_R, 200, false);
        check("underpass side right 0x2e", StockTurn.DISPLAY_UNDERPASS_LEFT, underSR.displayType);
        check("underpass side right dir 12", 12, underSR.directionType);

        Maneuver rotary = new Maneuver(); rotary.type = 6; rotary.drivingSide = 0; rotary.junctionType = 1; rotary.exitAngle = 90;
        StockTurn.Frame rotFrame = StockTurn.build(rotary, 0x63, 250, false);
        check("rotary ccw 0x20", StockTurn.DISPLAY_ROTARY_CCW, rotFrame.displayType);
        check("rotary dir 12", 12, rotFrame.directionType);
        check("rotary mask 0x11", 0x0011, rotFrame.sideStreet);

        // Type 47..50 (sharp/slight turns) must NOT be treated as rotary.
        Maneuver slightR = new Maneuver(); slightR.type = 50; slightR.drivingSide = 0; slightR.junctionType = 0; slightR.exitAngle = 45;
        StockTurn.Frame srFrame = StockTurn.build(slightR, 0x90, 250, false);
        check("type 50 is ordinary turn not rotary", StockTurn.DISPLAY_TURN, srFrame.displayType);

        // Keep-right/left fork keeps its side unless the map main exit leans the same way by >= 12 degrees.
        check("right fork, map main exit +8 keeps the fork", !StockTurn.forkSideAgrees(12, 8));
        check("right fork, map main exit -6 keeps the fork", !StockTurn.forkSideAgrees(12, -6));
        check("right fork, map main exit +30 may upgrade", StockTurn.forkSideAgrees(12, 30));
        check("left fork, map main exit -6 keeps the fork", !StockTurn.forkSideAgrees(36, -6));
        check("left fork, map main exit +8 keeps the fork", !StockTurn.forkSideAgrees(36, 8));
        check("left fork, map main exit -87 may upgrade", StockTurn.forkSideAgrees(36, -87));
        // Car 2026-12-11 16:07 / 2026-12-13 08:19: keep-left into an underpass, map = straight route + right branch.
        check("left fork, map straight exit with a right branch draws the map junction", StockTurn.forkSideAgrees(36, 0x3, 0));
        check("left fork, map exit -2 with a right branch draws the map junction", StockTurn.forkSideAgrees(36, 0x3, -2));
        check("right fork, map straight exit with a left branch draws the map junction", StockTurn.forkSideAgrees(12, 0x4001, 0));
        // 2026-12-10 09:52: both branches within 12 degrees quantise to one spoke; the phone's Y stays.
        check("right fork, both branches straight keeps the fork", !StockTurn.forkSideAgrees(12, 0x1, 8));
        check("left fork, the only other branch also on the left keeps the fork", !StockTurn.forkSideAgrees(36, 0x4001, 0));
        check("right fork, map straight exit with only a right branch keeps the fork", !StockTurn.forkSideAgrees(12, 0x3, 0));
        // CorrectMainAngle (0x02d7b7dc). Car 2026-12-24 08:38, 고척교: keep right at +8 beside the road at -2.
        corrected("keep right beside a near-straight road", 0x42, 0, 0x3, 3, 8, -2);
        corrected("keep left beside a near-straight road", 0x47, 0, 0x4001, 45, -6, 4);
        corrected("keep right already 40 degrees right stays", 0x42, 0, 0x5, 6, 45, 0);
        corrected("right turn with one right branch stays", 0x43, 0, 0x811, 12, 90, 0, -88);
        corrected("right turn, second road 8 degrees farther", 0x43, 0, 0x31, 12, 90, 98, 0);
        corrected("right turn that is the outer of two", 0x43, 1, 0x31, 15, 90, 99, 0);
        corrected("left turn, second road nearer straight", 0x46, 0, 0x1801, 36, -90, -84, 0);
        corrected("straight that bends 30 degrees left", 0x41, 0, 0x3, 0, -30, 5);
        corrected("a code outside the turn family is untouched", ClusterIcon.IC_EXIT_R, 0, 0x1, 0, 8, -2);
        // Tunnel text never becomes the underpass glyph 0x5b (stock: 0x5b -> 0x2e underpass) and never a synthesized
        // 0xb0: 0xb0 is the stock FERRY glyph (0.3.123-0.3.126 drew it for tunnels and the car showed a boat).
        Maneuver tunnel = new Maneuver(); tunnel.type = 3; tunnel.drivingSide = 0; tunnel.junctionType = 0; tunnel.afterRoad = "남산1호터널";
        int tunnelIcon = ClusterIcon.of(tunnel);
        check("tunnel text keeps the plain icon, not 0x5b", tunnelIcon != ClusterIcon.UNDERPASS_ENTRY_LC);
        check("tunnel text keeps the plain icon, not the ferry glyph", tunnelIcon != ClusterIcon.FERRY);
        StockTurn.Frame tunnelFar = StockTurn.build(tunnel, tunnelIcon, 700, false);
        StockTurn.Frame tunnelNear = StockTurn.build(tunnel, tunnelIcon, 150, false);
        check("tunnel far frame is the phone's own icon", TurnFrame.tbtDisplayType(tunnelIcon), tunnelFar.displayType);
        check("tunnel near frame is never the ferry glyph", tunnelNear.displayType != TurnFrame.tbtDisplayType(ClusterIcon.FERRY));
        Maneuver plainStraight = new Maneuver(); plainStraight.type = 3; plainStraight.drivingSide = 0; plainStraight.junctionType = 0;
        check("tunnel near frame equals the same turn without tunnel text",
                StockTurn.build(plainStraight, tunnelIcon, 150, false).displayType, tunnelNear.displayType);
        check("a phone ferry maneuver (iAP2 15) still draws the ferry glyph, as stock does",
                ClusterIcon.FERRY, StockTurn.build(null, ClusterIcon.FERRY, 150, false).displayType);
        check("the separate tunnel indicator still follows the text on a straight icon",
                ClusterIcon.tunnelAhead(0x41, "남산1호터널", null));
        check("the ferry icon never raises the tunnel indicator", !ClusterIcon.tunnelAhead(ClusterIcon.FERRY, "남산1호터널", null));
        check("toll keeps 0xb2", ClusterIcon.TOLL, StockTurn.build(null, ClusterIcon.TOLL, 150, false).displayType);
        check("dest keeps 0x70", 0x70, StockTurn.build(null, 0x70, 50, false).displayType);

        // A highway exit whose road text names a tunnel ("남산터널·서울 IC 방면") keeps the exit shape,
        // not the far-icon tunnel frame with no direction.
        Maneuver icTunnel = new Maneuver(); icTunnel.type = 23; icTunnel.drivingSide = 0; icTunnel.junctionType = 0;
        icTunnel.afterRoad = "남산터널 서울IC 방면";
        StockTurn.Frame icFrame = StockTurn.build(icTunnel, ClusterIcon.IC_EXIT_R, 300, false);
        check("IC exit with tunnel text keeps the exit-right shape", StockTurn.DISPLAY_EXP_EXIT_RIGHT, icFrame.displayType);
        check("IC exit with tunnel text keeps its direction", 12, icFrame.directionType);
        Maneuver rightTunnelText = new Maneuver(); rightTunnelText.type = 2; rightTunnelText.exitAngle = 90;
        rightTunnelText.afterRoad = "터널사거리 방면";
        check("right turn with tunnel-like text stays a turn", StockTurn.DISPLAY_TURN,
                StockTurn.build(rightTunnelText, 0x43, 300, false).displayType);

        // Empty road name falls back to Korean maneuver word; non-empty road name is preserved.
        check("right turn fallback label", "우회전".equals(TurnFrame.displayRoadName("", 0x43, false)));
        check("left turn fallback label", "좌회전".equals(TurnFrame.displayRoadName("", 0x46, false)));
        check("slight right fallback label", "우측 방향".equals(TurnFrame.displayRoadName("", 0x42, false)));
        check("slight left fallback label", "좌측 방향".equals(TurnFrame.displayRoadName("", 0x47, false)));
        check("straight fallback label", "직진".equals(TurnFrame.displayRoadName("", 0x41, false)));
        check("tunnel straight fallback label", "터널".equals(TurnFrame.displayRoadName("", 0x41, true)));
        check("uturn fallback label", "유턴".equals(TurnFrame.displayRoadName("", 0x48, false)));
        check("roundabout fallback label", "회전교차로".equals(TurnFrame.displayRoadName("", 0x63, false)));
        check("underpass entry fallback label", "지하차도 진입".equals(TurnFrame.displayRoadName("", ClusterIcon.UNDERPASS_ENTRY_LC, false)));
        check("overpass side fallback label", "고가차도 옆길".equals(TurnFrame.displayRoadName("", ClusterIcon.OVERPASS_SIDE_R, false)));
        check("IC enter fallback label", "고속도로 진입".equals(TurnFrame.displayRoadName("", ClusterIcon.IC_ENTER_R, false)));
        check("IC exit fallback label", "고속도로 진출".equals(TurnFrame.displayRoadName("", ClusterIcon.IC_EXIT_L, false)));
        check("toll fallback label", "요금소".equals(TurnFrame.displayRoadName("", ClusterIcon.TOLL, false)));
        check("destination fallback label", "목적지".equals(TurnFrame.displayRoadName("", 0x70, false)));
        check("clear icon stays empty", TurnFrame.displayRoadName("", 0, false).isEmpty());
        check("real road name preserved", "강남대로".equals(TurnFrame.displayRoadName("강남대로", 0x43, false)));

        System.out.println("== StockTurn: all passed");
    }
}
