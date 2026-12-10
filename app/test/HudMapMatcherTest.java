import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.LaneBits;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.hud.StockIdleLaneMerger;
import kr.gen5w.hud.StockTurn;
import kr.gen5w.map.CompactMapPackReader;
import kr.gen5w.map.HudMapMatcher;
import kr.gen5w.map.RoadGraphSource;
import kr.gen5w.map.VehiclePose;

public class HudMapMatcherTest {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        // 4-way intersection + Y-fork + expressway highway ramp
        // Nodes:
        // 0->1: Expressway Northbound with 4 turn:lanes [straight, straight, straight|slightR, right]
        // 1 has 3 exits: North (1->2, Gyeongbu Expwy), NE slight right 45 deg (1->3, Pangyo IC), West left -90 deg (1->4, Seongnam-ro)
        double[][] nodes = {
                {37.50000, 127.00000, 0},
                {37.50180, 127.00000, 0},
                {37.50300, 127.00000, 0},
                {37.50265, 127.00105, 0}, // ~45 deg NE exit
                {37.50180, 126.99880, 0}, // -90 deg West exit
        };
        int[][] edges = {
                {0, 1, RoadGraphSource.HWY_EXPRESSWAY | 0x04},
                {1, 2, RoadGraphSource.HWY_EXPRESSWAY | 0x04},
                {1, 3, RoadGraphSource.HWY_EXPRESSWAY | 0x0c},
                {1, 4, RoadGraphSource.HWY_ARTERIAL | 0x04},
        };
        String[] names = {"Gyeongbu Expwy", "Gyeongbu Expwy", "Pangyo IC", "Seongnam-ro"};
        int[] lCounts = {4, 0, 0, 0};
        // Bit 0 = dir 1 (straight 0 deg), Bit 1 = dir 2 (slight right 45 deg), Bit 2 = dir 3 (right 90 deg)
        byte[][] lMasks = {
                new byte[]{0x01, 0x01, 0x03, 0x04},
                null, null, null
        };
        CompactMapPackReader pack = CompactMapPackReader.fromBytes(
                CompactMapPackReaderTest.buildPack(nodes, edges, names, lCounts, lMasks));
        HudMapMatcher matcher = new HudMapMatcher(pack);

        VehiclePose pose = new VehiclePose(37.50090, 127.00000, 0.0f, 15.0f, 4.0f, 1000L);
        Maneuver icRight = new Maneuver();
        icRight.type = 23; // IC exit right -> 0xa4
        icRight.drivingSide = 0;
        icRight.junctionType = 0;
        icRight.afterRoad = "Pangyo IC";

        // Match 100m ahead of node 1
        HudMapMatcher.MatchResult res = matcher.match(pose, icRight, ClusterIcon.IC_EXIT_R, 100L, 1200L);
        check(res.confident, "confident match on Pangyo IC: " + res.diagnostic);
        check(res.mainExitAngleDeg >= 30 && res.mainExitAngleDeg <= 60,
                "mainExitAngle near +45 deg, got " + res.mainExitAngleDeg);

        // Expected 15-spoke mask for main=+45 deg (bit2=0x0004), other spokes=0 deg (bit0=0x0001) & -90 deg (bit11=0x0800)
        int expectedMask = StockTurn.maskFromAnglesAndMain(new int[]{0, res.mainExitAngleDeg, -90}, res.mainExitAngleDeg);
        check(res.sideStreetMask == expectedMask && (res.sideStreetMask & 0x0801) == 0x0801,
                "15-spoke mask includes North + West spokes alongside NE main exit: 0x" + Integer.toHexString(res.sideStreetMask));

        // Highway edge with 4 turn:lanes must synthesize valid 81-byte 0xF1 highlighting lane 2 (slight right)
        check(res.synthesizedLanes != null && StockIdleLaneMerger.isValidStockIdleFrame(res.synthesizedLanes),
                "synthesized highway 0xF1 lane frame valid");
        check(res.synthesizedLanes[1] == 4, "4 lanes encoded");
        check((res.synthesizedLanes[3 + 2] & 0x0c) == (2 << 2) || (res.synthesizedLanes[3 + 2] & 0x03) == 2,
                "lane 2 (with slight_right) highlighted: " + res.synthesizedLanes[3 + 2]);
        check((res.synthesizedLanes[LaneBits.OFF_OVER] & 0xff) == 0, "non-overpass leaves OFF_OVER zero");

        // Stale pose (> 3000ms) fails closed
        HudMapMatcher.MatchResult stale = matcher.match(pose, icRight, ClusterIcon.IC_EXIT_R, 100L, 6000L);
        check(!stale.confident, "stale pose >3s fails closed");

        // Contradictory turn direction fails closed (maneuver asks for sharp U-turn when none exists & no road match)
        Maneuver impossible = new Maneuver();
        impossible.type = 2;
        impossible.exitAngle = 150;
        impossible.afterRoad = "Unknown Road";
        HudMapMatcher.MatchResult mismatch = matcher.match(pose, impossible, 0x44, 100L, 1200L);
        check(!mismatch.confident, "missing road angle fails closed");

        // Roundabout exit ordering + icon expectedTurnAngle + snappedRoadName / exitRoadName
        RoadGraphSource rotaryMock = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "한강대로", 0f, 50.0, 2.0, 2, null, HWY_ARTERIAL, 1.0f, 0, "시청사거리");
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(
                        2, 0f,
                        new float[]{270f, 0f, 90f}, // unsorted spoke array: W(-90), N(0), E(+90)
                        new String[]{"WestRd", "남산터널", "EastRd"},
                        new int[]{10, 11, 12},
                        true, 50.0, start,
                        new int[]{0, ATTR_TUNNEL, 0});
            }
        };
        HudMapMatcher rotMatcher = new HudMapMatcher(rotaryMock);
        VehiclePose rotPose = new VehiclePose(37.5, 127.0, 0f, 10f, 3f, 1000L);
        check("한강대로".equals(rotMatcher.snapRoadName(rotPose, 1100L)), "snapRoadName returns road name");

        Maneuver rot1 = new Maneuver();
        rot1.type = 6;
        rot1.junctionType = 1;
        rot1.roundaboutExit = 1;
        HudMapMatcher.MatchResult rr1 = rotMatcher.match(rotPose, rot1, 0x63, 50L, 1100L);
        check(rr1.confident && rr1.roundabout && "EastRd".equals(rr1.exitRoadName)
                && "한강대로".equals(rr1.snappedRoadName) && rr1.mainExitAngleDeg == 90,
                "rotary exit 1 + 0x63 selects East (+90): " + rr1.diagnostic);

        Maneuver rot2 = new Maneuver();
        rot2.type = 6;
        rot2.junctionType = 1;
        rot2.roundaboutExit = 2;
        HudMapMatcher.MatchResult rr2 = rotMatcher.match(rotPose, rot2, 0x60, 50L, 1100L);
        check(rr2.confident && rr2.exitTunnel && "남산터널".equals(rr2.exitRoadName) && rr2.mainExitAngleDeg == 0,
                "rotary exit 2 + 0x60 selects North (0, tunnel): " + rr2.diagnostic);
        check("시청사거리".equals(rr1.stockLabel), "stock intersection is distinct from the exit road");
        check("남산터널".equals(rr2.stockLabel), "tunnel attribute and facility name take precedence");
        check("광화문 방면".equals(HudMapMatcher.displayLabel("광화문 방면", rr1.stockLabel, true)),
                "phone signpost text wins over the map intersection name");
        check("시청사거리".equals(HudMapMatcher.displayLabel("좌회전", rr1.stockLabel, true))
                && "시청사거리".equals(HudMapMatcher.displayLabel("", rr1.stockLabel, true)),
                "bare maneuver word or empty phone text falls back to the confirmed map name");
        check(HudMapMatcher.displayLabel("직진", null, true).isEmpty(),
                "bare maneuver word without a map name stays empty");
        check("테헤란로".equals(HudMapMatcher.displayLabel("테헤란로", "", false)),
                "disabling stock matching preserves phone labels");
        byte[] original = kr.gen5w.hud.TurnFrame.encode(new int[]{0x42, 0x46, 0x41}, "광화문 방면");
        byte[] expected = kr.gen5w.hud.TurnFrame.encode(new int[]{0x42, 0x46, 0x41}, "시청사거리");
        check(java.util.Arrays.equals(expected, kr.gen5w.hud.TurnFrame.withRoadName(original, "시청사거리")),
                "HUD turn list keeps its icon bytes and clears stale phone text");



        Maneuver rot3 = new Maneuver();
        rot3.type = 6;
        rot3.junctionType = 1;
        rot3.roundaboutExit = 3;
        HudMapMatcher.MatchResult rr3 = rotMatcher.match(rotPose, rot3, 0x69, 50L, 1100L);
        check(rr3.confident && !rr3.exitTunnel && "WestRd".equals(rr3.exitRoadName) && rr3.mainExitAngleDeg == -90,
                "rotary exit 3 + 0x69 selects West (-90): " + rr3.diagnostic);

        // Stale-map / missing-road hardening tests:
        // 1. Outdated / missing road (>25m CTE -> fail closed)
        VehiclePose offRoad = new VehiclePose(37.50090, 127.00034, 0.0f, 15.0f, 4.0f, 1000L); // ~30m East of road
        HudMapMatcher.MatchResult offRes = matcher.match(offRoad, icRight, ClusterIcon.IC_EXIT_R, 100L, 1200L);
        check(!offRes.confident && offRes.diagnostic.startsWith("snap_miss"),
                "unmapped new road >25m fails closed: " + offRes.diagnostic);

        // 2. Roundabout rebuilt as 4-way or 4-way rebuilt as roundabout -> fails closed (rotary_mismatch)
        HudMapMatcher.MatchResult rotAsTurn = rotMatcher.match(rotPose, icRight, 0x43, 50L, 1100L);
        check(!rotAsTurn.confident && rotAsTurn.diagnostic.startsWith("rotary_mismatch"),
                "rotary-vs-normal turn mismatch fails closed: " + rotAsTurn.diagnostic);
        HudMapMatcher.MatchResult flatAsRot = matcher.match(pose, rot1, 0x63, 100L, 1200L);
        check(!flatAsRot.confident && flatAsRot.diagnostic.startsWith("rotary_mismatch"),
                "normal-intersection-vs-rotary mismatch fails closed: " + flatAsRot.diagnostic);

        // 3. Opposite-side turn guard (left maneuver must never match right-only road even by name)
        Maneuver oppLeft = new Maneuver();
        oppLeft.type = 2;
        oppLeft.exitAngle = -90;
        oppLeft.afterRoad = "Pangyo IC"; // East +45 exit name, contradicted by LEFT maneuver!
        RoadGraphSource rightOnlyMock = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 3,
                        new int[][]{new int[]{0}, new int[]{0}, new int[]{0}}, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(2, 0f, new float[]{0f, 45f}, new String[]{"Main", "Pangyo IC"},
                        new int[]{10, 11}, false, 100.0, start, new int[]{0, 0});
            }
        };
        HudMapMatcher.MatchResult oppRes = new HudMapMatcher(rightOnlyMock).match(rotPose, oppLeft, 0x46, 100L, 1100L);
        check(!oppRes.confident, "opposite-side turn fails closed even when road name collides: " + oppRes.diagnostic);

        // 4. Stale straight-only lane arrows fail closed when phone demands a right turn,
        //    whereas arterial turn lanes with matching right-turn arrow DO synthesize 0xF1.
        RoadGraphSource arterialLanesMock = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 3.0, 3,
                        new int[][]{new int[]{-90}, new int[]{0}, new int[]{0, 90}}, HWY_ARTERIAL, 0.9f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(2, 0f, new float[]{0f, 90f, 270f}, new String[]{"Main", "RightSt", "LeftSt"},
                        new int[]{10, 11, 12}, false, 100.0, start, new int[]{0, 0, 0});
            }
        };
        RoadGraphSource staleStraightLanesMock = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 3.0, 2,
                        new int[][]{new int[]{0}, new int[]{0}}, HWY_ARTERIAL, 0.9f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(2, 0f, new float[]{0f, 45f}, new String[]{"Main", "NewRamp"},
                        new int[]{10, 11}, false, 100.0, start, new int[]{0, 0});
            }
        };
        Maneuver rightArt = new Maneuver(); rightArt.type = 2; rightArt.exitAngle = 90;
        HudMapMatcher.MatchResult artRes = new HudMapMatcher(arterialLanesMock).match(rotPose, rightArt, 0x43, 100L, 1100L);
        check(artRes.confident && artRes.synthesizedLanes != null && StockIdleLaneMerger.isValidStockIdleFrame(artRes.synthesizedLanes),
                "arterial 3-lane map synthesizes 0xF1");
        Maneuver rampRight = new Maneuver(); rampRight.type = 2; rampRight.exitAngle = 45;
        HudMapMatcher.MatchResult staleLaneRes = new HudMapMatcher(staleStraightLanesMock).match(rotPose, rampRight, 0x42, 100L, 1100L);
        check(staleLaneRes.confident && staleLaneRes.synthesizedLanes == null,
                "stale straight-only lane map refuses to synthesize wrong lane frame");

        // 5. Real-map regressions (car log 2026-12-08, node 563 / node 1440).
        //    5a. The first junction has no spoke on the phone's turn side (its only
        //        left link is an inbound one-way connector); the next junction does.
        final int[] walkCalls = {0};
        RoadGraphSource twoJunctions = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 2, null, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                if (walkCalls[0]++ == 0) {
                    return new NodeSpokes(563, 0f, new float[]{99f, 350f}, new String[]{"A", "Main"},
                            new int[]{10, 11}, false, 75.0, start, new int[]{0, 0});
                }
                return new NodeSpokes(562, 0f, new float[]{292f, 358f}, new String[]{"LeftSt", "Main"},
                        new int[]{12, 13}, false, 107.0, start, new int[]{0, 0});
            }
        };
        Maneuver leftTurn = new Maneuver(); leftTurn.type = 2; leftTurn.exitAngle = -90;
        HudMapMatcher.MatchResult nextRes = new HudMapMatcher(twoJunctions).match(rotPose, leftTurn, 0x46, 88L, 1100L);
        check(nextRes.confident && nextRes.mainExitAngleDeg == -68 && "LeftSt".equals(nextRes.exitRoadName)
                && nextRes.diagnostic.startsWith("node=562"),
                "next junction is used when the first has no spoke on the turn side: " + nextRes.diagnostic);
        //    5b. A phone 90 degree turn with one ramp branch on that side at 35 degrees.
        RoadGraphSource singleRamp = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 2, null, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(1440, 0f, new float[]{35f, 0f}, new String[]{"Ramp", "Main"},
                        new int[]{10, 11}, false, 100.0, start, new int[]{0, 0});
            }
        };
        Maneuver right90 = new Maneuver(); right90.type = 2; right90.exitAngle = 90;
        HudMapMatcher.MatchResult rampRes = new HudMapMatcher(singleRamp).match(rotPose, right90, 0x43, 100L, 1100L);
        check(rampRes.confident && rampRes.mainExitAngleDeg == 35 && "Ramp".equals(rampRes.exitRoadName),
                "single branch on the turn side is accepted within 60 degrees: " + rampRes.diagnostic);
        //    5c. Two branches on that side that are both too far from the phone angle stay unresolved.
        RoadGraphSource twoRamps = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 2, null, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(1440, 0f, new float[]{35f, 20f, 0f}, new String[]{"R1", "R2", "Main"},
                        new int[]{10, 11, 12}, false, 100.0, start, new int[]{0, 0, 0});
            }
        };
        HudMapMatcher.MatchResult twoRes = new HudMapMatcher(twoRamps).match(rotPose, right90, 0x43, 100L, 1100L);
        check(!twoRes.confident && twoRes.diagnostic.startsWith("exit_contradiction"),
                "ambiguous branches on the turn side fail closed: " + twoRes.diagnostic);

        System.out.println("PASS HudMapMatcherTest");
    }
}
