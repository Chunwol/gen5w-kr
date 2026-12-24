import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.LaneBits;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.hud.StockIdleLaneMerger;
import kr.gen5w.hud.StockTurn;
import kr.gen5w.map.CompactMapPackReader;
import kr.gen5w.map.HudMapMatcher;
import kr.gen5w.map.RoadGraphSource;
import kr.gen5w.map.SignNames;
import kr.gen5w.map.VehiclePose;

public class HudMapMatcherTest {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    /** Roads as a table: every edge has its junctions in driving order; the exits lead to other edges. */
    private static final class Roads implements RoadGraphSource {
        final java.util.List<EdgeMatch> hits = new java.util.ArrayList<EdgeMatch>();
        final java.util.Map<Integer, String> names = new java.util.HashMap<Integer, String>();
        final java.util.Map<Integer, java.util.List<Object[]>> nodes = new java.util.HashMap<Integer, java.util.List<Object[]>>();
        final java.util.Set<Integer> rightCode = new java.util.HashSet<Integer>();
        final java.util.Map<Integer, String> signs = new java.util.HashMap<Integer, String>();
        /** Exits listed in one guide record. */
        /** Heading and length of a link where the test needs them. */
        final java.util.Map<Integer, float[]> links = new java.util.HashMap<Integer, float[]>();
        final java.util.Set<Integer> together = new java.util.HashSet<Integer>();

        Roads hit(int edge, String name, double xte) {
            names.put(edge, name);
            hits.add(new EdgeMatch(edge, 1, 2, name, 0f, 10.0, xte, 2, null, HWY_ARTERIAL, 0.9f));
            return this;
        }
        /** exits: edge, relative angle, road name, ... */
        Roads node(int edge, int id, double walk, boolean ring, Object... exits) {
            if (!nodes.containsKey(edge)) nodes.put(edge, new java.util.ArrayList<Object[]>());
            nodes.get(edge).add(new Object[]{id, walk, ring, exits});
            for (int i = 0; i < exits.length; i += 3) names.put((Integer) exits[i], (String) exits[i + 2]);
            return this;
        }
        public boolean isAvailable() { return true; }
        public int guideCode(int a, int e) { return rightCode.contains(e) ? 0x3420 : kr.gen5w.map.HafGuideCodes.NO_DATA; }
        public String signNames(int a, int e) { return signs.containsKey(e) ? signs.get(e) : ""; }
        public boolean sameGuide(int a, int x, int y) { return together.contains(x) && together.contains(y); }
        public EdgeMatch edgeStart(int e) {
            if (links.containsKey(e)) return new EdgeMatch(e, 1, 2, "", links.get(e)[0], links.get(e)[1], 0.0, 1, null, HWY_ARTERIAL, 1f);
            return names.containsKey(e) ? new EdgeMatch(e, 1, 2, names.get(e), 0f, 10.0, 0.0, 2, null, HWY_ARTERIAL, 1f) : null;
        }
        public EdgeMatch snap(VehiclePose p, double maxD, double maxH) { return hits.get(0); }
        public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { return hits; }
        public NodeSpokes walkToJunction(EdgeMatch start, double dist, double tol, String road) {
            NodeSpokes n = walkToNextJunction(start, dist - tol - 1.0, dist + tol, road);
            return n;
        }
        public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String road) {
            java.util.List<Object[]> list = nodes.get(start.edgeId);
            for (int k = 0; list != null && k < list.size(); k++) {
                Object[] n = list.get(k);
                double walk = (Double) n[1];
                if (walk <= after + 1.0) continue;
                if (walk > max) return null;
                Object[] x = (Object[]) n[3];
                float[] out = new float[x.length / 3];
                String[] on = new String[out.length];
                int[] ids = new int[out.length];
                for (int i = 0; i < out.length; i++) {
                    ids[i] = (Integer) x[i * 3];
                    out[i] = ((Integer) x[i * 3 + 1] + 360) % 360;
                    on[i] = (String) x[i * 3 + 2];
                }
                return new NodeSpokes((Integer) n[0], 0f, out, on, ids, (Boolean) n[2], walk, start, new int[out.length]);
            }
            return null;
        }
    }

    /** Lets the one-road fixtures below be walked link by link, as the real maps are: behind every exit of a junction
     * comes the junction the fixture names next. */
    private static RoadGraphSource linked(final RoadGraphSource road) {
        final java.util.Map<Integer, Object[]> behind = new java.util.HashMap<Integer, Object[]>();
        return new RoadGraphSource() {
            public boolean isAvailable() { return road.isAvailable(); }
            public int guideCode(int a, int e) { return road.guideCode(a, e); }
            public String signNames(int a, int e) { return road.signNames(a, e); }
            public boolean sameGuide(int a, int x, int y) { return road.sameGuide(a, x, y); }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) { return road.snap(p, maxD, maxH); }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) {
                return road.snapCandidates(p, maxD, maxH, n);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double dist, double tol, String name) {
                return road.walkToJunction(start, dist, tol, name);
            }
            public EdgeMatch edgeStart(int e) {
                Object[] from = behind.get(e);
                return from == null ? null : new EdgeMatch(e, 1, 2, (String) from[2], 0f, 10.0, 0.0, 1, null, HWY_ARTERIAL, 1f);
            }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String name) {
                Object[] from = behind.get(start.edgeId);
                EdgeMatch hit = from == null ? start : (EdgeMatch) from[0];
                double base = from == null ? 0.0 : (Double) from[1];
                NodeSpokes n = from == null && after < 0.0 ? road.walkToJunction(hit, max - 120.0, 45.0, null)
                        : road.walkToNextJunction(hit, from == null ? after : base, base + max, name);
                if (n == null || n.walkedDistanceM > base + max) return null;
                for (int i = 0; n.outgoingEdgeIds != null && i < n.outgoingEdgeIds.length; i++) {
                    if (!behind.containsKey(n.outgoingEdgeIds[i])) {
                        behind.put(n.outgoingEdgeIds[i], new Object[]{hit, n.walkedDistanceM, n.outgoingRoadNames[i]});
                    }
                }
                return new NodeSpokes(n.nodeId, n.incomingHeadingDeg, n.outgoingBearingsDeg, n.outgoingRoadNames,
                        n.outgoingEdgeIds, n.roundabout, n.walkedDistanceM - base, n.approachEdge, n.outgoingLinkAttrs);
            }
        };
    }

    /** Turns of the 12-11..12-23 drives that were in the map and still refused ("phone icon only" on the HUD). */
    private static void refusedTurns() {
        VehiclePose pose = new VehiclePose(37.5, 127.0, 0f, 10f, 5f, 1000L);
        Maneuver right = new Maneuver(); right.type = 2; right.drivingSide = 0; right.junctionType = 0;
        Maneuver left = new Maneuver(); left.type = 1; left.drivingSide = 0; left.junctionType = 0;

        Roads gentle = new Roads().hit(1, "Main", 2).node(1, 560, 150.0, false, 10, 16, "Ramp", 11, -10, "Main");
        gentle.rightCode.add(10);
        HudMapMatcher.MatchResult r = new HudMapMatcher(gentle).match(pose, right, 0x43, 149L, 1000L);
        check(r.confident && r.diagnostic.startsWith("node=560") && r.routeStep.exitEdgeId == 10,
                "a right turn that leaves gently is found: " + r.diagnostic);

        // Gyeongin-ro at Gocheok bridge: onto a 16 m link of another road, left, and on along the first road.
        Roads bend = new Roads().hit(1, "Gyeongin", 2)
                .node(1, 253, 100.0, false, 20, 1, "Seobu", 21, 74, "Gyeongin")
                .node(20, 1889, 16.0, false, 22, -96, "Gyeongin", 23, 0, "Seobu")
                .node(22, 1892, 253.0, false, 30, 92, "Side", 31, 0, "Gyeongin")
                .node(21, 2845, 339.0, false, 32, 90, "Other", 33, 0, "Gyeongin");
        r = new HudMapMatcher(bend).match(pose, right, 0x43, 346L, 1000L);
        check(r.confident && r.diagnostic.startsWith("node=1892,walk=369") && r.routeStep.exitEdgeId == 30,
                "the road is followed through a bend: " + r.diagnostic);

        Roads parallel = new Roads().hit(1, "", 3).hit(2, "Main", 7)
                .node(2, 760, 129.0, false, 40, -67, "Bridge", 41, 0, "Main");
        r = new HudMapMatcher(parallel).match(pose, left, 0x46, 100L, 1000L);
        check(r.confident && r.diagnostic.startsWith("node=760"), "the road beside the nearest one is tried: " + r.diagnostic);

        // Two junctions fit: a guess would draw the junction before the real one (node 563 for 562).
        Roads two = new Roads().hit(1, "Main", 3)
                .node(1, 563, 150.0, false, 50, 16, "A", 51, -5, "Main")
                .node(51, 562, 30.0, false, 52, 14, "B", 53, 0, "Main", 54, -90, "C");
        two.rightCode.add(50);
        two.rightCode.add(52);
        r = new HudMapMatcher(two).match(pose, right, 0x43, 155L, 1000L);
        check(!r.confident && r.diagnostic.startsWith("unsure"), "two fitting junctions are not guessed: " + r.diagnostic);
        r = new HudMapMatcher(two).match(pose, right, 0x43, 172L, 1000L);
        check(r.confident && r.diagnostic.startsWith("node=562") && r.routeStep != null,
                "the clearly closer one is taken: " + r.diagnostic);
        Roads same = new Roads().hit(1, "Main", 3)
                .node(1, 1, 150.0, false, 50, 90, "A", 51, 0, "Main")
                .node(51, 2, 30.0, false, 52, 90, "B", 53, 0, "Main");
        r = new HudMapMatcher(same).match(pose, right, 0x43, 155L, 1000L);
        check(r.confident && r.routeStep == null && r.exitRoadName.isEmpty(),
                "the drawing is the same at both, the place is not claimed: " + r.diagnostic);

        Roads ring = new Roads().hit(1, "Yeondong", 4).node(1, 1229, 40.0, true, 60, 80, "A", 61, -34, "Yeondong", 62, -165, "Yeondong");
        Maneuver nine = new Maneuver(); nine.type = 30; nine.junctionType = 1; nine.drivingSide = 0; nine.exitAngle = -90;
        r = new HudMapMatcher(ring).match(pose, nine, 0x69, 63L, 1000L);
        check(r.confident && r.routeStep.exitEdgeId == 61 && r.mainExitAngleDeg == -90,
                "the only exit on the phone's side of a small ring is taken and drawn as the phone says: " + r.diagnostic);
        Roads twoLeft = new Roads().hit(1, "Yeondong", 4).node(1, 1229, 40.0, true, 60, -30, "A", 61, -34, "Yeondong", 62, 80, "B");
        check(!new HudMapMatcher(twoLeft).match(pose, nine, 0x69, 63L, 1000L).confident, "two exits on that side stay open");
    }

    /** Two right turns 30 m apart, and the phone distance between them. */
    private static Roads twins() {
        Roads r = new Roads().hit(1, "Main", 3)
                .node(1, 1, 150.0, false, 50, 90, "", 51, 0, "Main")
                .node(51, 2, 30.0, false, 52, 90, "", 53, 0, "Main", 54, -90, "");
        r.rightCode.add(50);
        r.rightCode.add(52);
        return r;
    }

    private static Maneuver turn(int type, String road, long gap) {
        Maneuver m = new Maneuver();
        m.type = type; m.drivingSide = 0; m.junctionType = 0; m.afterRoad = road; m.distanceMeters = gap;
        return m;
    }

    /** The phone's text is what the signboard over the exit says (drives of 12-04..12-23). */
    private static void signNames() {
        VehiclePose pose = new VehiclePose(37.5, 127.0, 0f, 10f, 5f, 1000L);
        check(SignNames.match(SignNames.parts("서울, 과천"), "과천,서울", ""), "order does not matter");
        check(SignNames.match(SignNames.parts("의왕(월암), 성균관대역 방면"), "의왕 (월암),성균관대역", ""), "spaces and 방면 do not matter");
        check(SignNames.match(SignNames.parts("서부간선로"), "", "서부간선도로"), "the road's own name counts");
        check(!SignNames.match(SignNames.parts("구일로"), "", "구일로10길"), "a side street is not its main road");
        check(SignNames.parts("우회전").isEmpty() && SignNames.parts("386m").isEmpty() && SignNames.parts("6.3km").isEmpty()
                && SignNames.parts(null).isEmpty(), "text that names no place says nothing");

        Roads two = twins();
        two.signs.put(50, "과천,서울");
        two.signs.put(52, "안양");
        HudMapMatcher.MatchResult r = new HudMapMatcher(two).match(pose, turn(2, "우회전", -1), 0x43, 155L, 1000L);
        check(!r.confident, "without a name the two stay open: " + r.diagnostic);
        r = new HudMapMatcher(two).match(pose, turn(2, "서울, 과천", -1), 0x43, 155L, 1000L);
        check(r.confident && r.routeStep.exitEdgeId == 50, "the sign settles it: " + r.diagnostic);
        r = new HudMapMatcher(two).match(pose, turn(2, "안양 방면", -1), 0x43, 155L, 1000L);
        check(r.confident && r.routeStep.exitEdgeId == 52, "and the other one: " + r.diagnostic);

        // Nodes 563 and 562 on 서해안로, mirrored: one guide record covers the short link and the road behind it.
        Roads wide = new Roads().hit(1, "Main", 3)
                .node(1, 563, 150.0, false, 60, 10, "Link", 61, -99, "A")
                .node(60, 562, 30.0, false, 62, 68, "Mayu", 63, -3, "Main");
        wide.rightCode.add(60);
        check(!new HudMapMatcher(wide).match(pose, turn(2, "", -1), 0x43, 160L, 1000L).confident, "two nodes are two places");
        wide.together.add(60);
        wide.together.add(62);
        r = new HudMapMatcher(wide).match(pose, turn(2, "", -1), 0x43, 160L, 1000L);
        check(r.confident && r.routeStep != null, "one guide record over two nodes is one junction: " + r.diagnostic);
    }

    /** Car log 2026-12-23 21:35: right at node 558 with a signed 39-degree exit and an unsigned side street at 111. */
    private static void signedExitBesideStreet() {
        VehiclePose pose = new VehiclePose(37.5, 127.0, 0f, 10f, 5f, 1000L);
        Roads r = new Roads().hit(1, "Oriro", 2)
                .node(1, 558, 395.0, false, 70, 111, "Side", 71, 39, "Seohaean", 72, -2, "Oriro");
        r.rightCode.add(70);
        r.signs.put(70, "오리로11길");
        r.signs.put(71, "항동지구");
        HudMapMatcher.MatchResult x = new HudMapMatcher(r).match(pose, turn(2, "항동지구", -1), 0x43, 406L, 1000L);
        check(x.confident && x.routeStep.exitEdgeId == 71, "the signed exit beats the street beside it: " + x.diagnostic);
        x = new HudMapMatcher(r).match(pose, turn(2, "오리로11길", -1), 0x43, 406L, 1000L);
        check(x.confident && x.routeStep.exitEdgeId == 70, "and the street when the phone names it: " + x.diagnostic);
        x = new HudMapMatcher(r).match(pose, turn(2, "없는이름", -1), 0x43, 406L, 1000L);
        check(!x.confident || x.routeStep.exitEdgeId == 70, "an unknown name does not pick the sign: " + x.diagnostic);
    }

    /** Car log 2026-12-24 17:03: a right turn by a 15-degree slip road, not the crossing 60 m further on. */
    private static void slipRoad() {
        VehiclePose pose = new VehiclePose(37.5, 127.0, 0f, 10f, 5f, 1000L);
        for (int bend : new int[]{88, 20}) {
            Roads r = new Roads().hit(1, "Main", 2)
                    .node(1, 55, 200.0, false, 70, 15, "", 72, 0, "Main")
                    .node(72, 38, 60.0, false, 74, 90, "Cross", 76, 0, "Main", 78, -90, "Cross");
            r.links.put(70, new float[]{15f, 60f});
            r.links.put(71, new float[]{180f + bend, 60f});
            HudMapMatcher.MatchResult x = new HudMapMatcher(r).match(pose, turn(2, "우회전", -1), 0x43, 200L, 1000L);
            boolean slip = x.confident && x.routeStep != null && x.routeStep.exitEdgeId == 70;
            check(slip == (bend == 88), "a gentle exit that ends " + bend + " degrees round: " + x.diagnostic);
        }
    }

    /** Straight on at 550 m is not the side street 443 m ahead (node 1562, drives of 12-10, 12-14 and 12-23). */
    private static void straightFarOff() {
        VehiclePose pose = new VehiclePose(37.5, 127.0, 0f, 10f, 5f, 1000L);
        Roads r = new Roads().hit(1, "Main", 2).node(1, 1562, 443.0, false, 80, 106, "Side", 81, -2, "Main");
        HudMapMatcher.MatchResult x = new HudMapMatcher(r).match(pose, turn(3, "시흥IC", -1), 0x41, 550L, 1000L);
        check(!x.confident && x.diagnostic.startsWith("straight_far"), "107 m off is another junction: " + x.diagnostic);
        x = new HudMapMatcher(r).match(pose, turn(3, "시흥IC", -1), 0x41, 470L, 1000L);
        check(x.confident, "a near one is drawn: " + x.diagnostic);
    }

    /** The third maneuver of the phone's list tells two streets apart that look alike up to the second one. */
    private static void thirdManeuver() {
        VehiclePose pose = new VehiclePose(37.5, 127.0, 0f, 10f, 5f, 1000L);
        for (int gap : new int[]{200, 320}) {
            Roads r = twins().node(50, 3, 100.0, false, 90, -90, "", 91, 0, "").node(52, 4, 100.0, false, 92, -90, "", 93, 0, "")
                    .node(90, 5, 200.0, false, 94, 90, "", 95, 0, "").node(92, 6, 320.0, false, 96, 90, "", 97, 0, "");
            long away = gap == 200 ? 145L : 166L;
            Maneuver m = turn(2, "우회전", -1);
            m.next = turn(1, "좌회전", 100);
            HudMapMatcher.MatchResult x = new HudMapMatcher(r).match(pose, m, 0x43, away, 1000L);
            check(!x.confident || x.routeStep == null, "two maneuvers fit both streets: " + x.diagnostic);
            m.next.next = turn(2, "우회전", gap);
            x = new HudMapMatcher(r).match(pose, m, 0x43, away, 1000L);
            check(x.confident && x.routeStep != null && x.routeStep.exitEdgeId == (gap == 200 ? 50 : 52),
                    "the third at " + gap + " m settles it: " + x.diagnostic);
        }
    }

    /** The gap the phone named before the last turn settles the next junction when nothing else does. */
    private static void gapFromLastTurn() {
        VehiclePose pose = new VehiclePose(37.5, 127.0, 0f, 10f, 5f, 1000L);
        Maneuver left = turn(1, "Left", -1), right = turn(2, "우회전", -1);
        for (int gap : new int[]{250, 280}) {
            Roads r = twins();
            // The turn before: left out of edge 9 into 90, which runs 100 m on to where edge 1 starts.
            r.hit(9, "Before", 3).node(9, 7, 40.0, false, 90, -90, "Main", 91, 0, "Before")
                    .node(90, 1, 250.0, false, 50, 90, "", 51, 0, "Main");
            java.util.List<RoadGraphSource.EdgeMatch> now = new java.util.ArrayList<RoadGraphSource.EdgeMatch>(r.hits);
            HudMapMatcher m = new HudMapMatcher(r);
            r.hits.clear(); r.hits.add(now.get(1));
            left.next = turn(2, "250m", gap);
            check(m.match(pose, left, 0x46, 30L, 1000L).confident, "the turn before is clear");
            r.hits.clear(); r.hits.add(now.get(0));
            HudMapMatcher.MatchResult x = m.match(pose, right, 0x43, 155L, 1000L);
            check(x.confident && x.routeStep.exitEdgeId == (gap == 250 ? 50 : 52) && x.diagnostic.contains("gap=1"),
                    gap + " m after the last turn: " + x.diagnostic);
            x = m.match(pose, turn(2, "Elsewhere", -1), 0x43, 155L, 1000L);
            check(!x.confident && !x.diagnostic.contains("gap=1"), "a new route forgets the gap: " + x.diagnostic);
        }
    }

    public static void main(String[] args) throws Exception {
        refusedTurns();
        signNames();
        signedExitBesideStreet();
        slipRoad();
        straightFarOff();
        thirdManeuver();
        gapFromLastTurn();
        // Car 2026-12-22 08:26: a guide code 103 m off the phone distance drew an underpass the car never entered.
        check(HudMapMatcher.guideAligned(23.0) && HudMapMatcher.guideAligned(60.0), "guide code within 60 m is used");
        check(!HudMapMatcher.guideAligned(103.0) && !HudMapMatcher.guideAligned(Double.NaN), "guide code 103 m off (or unknown) is refused");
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

        final int[] attrs = {RoadGraphSource.ATTR_UNDERPASS, 0};
        final float[] angles = {45, 0};
        RoadGraphSource gradeMock = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 50.0, 2.0, 2, null, HWY_LOCAL, 1.0f);
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) {
                return java.util.Collections.singletonList(snap(p, maxD, maxH));
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double dist, double tol, String road) {
                if (dist > 100.0) {
                    return new NodeSpokes(367, 0f, new float[]{61f, 1f}, new String[]{"Side", "Main"},
                            new int[]{12, 13}, false, 159.0, start, new int[]{0, 0});
                }
                return new NodeSpokes(2, 0f, angles, new String[]{"A", "B"},
                        new int[]{10, 11}, false, 50.0, start, attrs);
            }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String road) {
                if (after == 159.0) {
                    return new NodeSpokes(361, 0f, new float[]{0f, 18f}, new String[]{"Main", "Side"},
                            new int[]{14, 15}, false, 181.0, start, new int[]{attrs[0], 0});
                }
                return null;
            }
        };
        HudMapMatcher gradeMatcher = new HudMapMatcher(linked(gradeMock));
        check(gradeMatcher.match(pose, null, 0x42, 50L, 1100L).diagnostic.contains("roadIcon=0x5a"),
                "right underpass exit with no phone road text selects the stock entry icon");
        check(gradeMatcher.match(pose, null, 0x41, 50L, 1100L).diagnostic.contains("roadIcon=0x55"),
                "following the confirmed adjacent road shows the underpass on its right");
        check(gradeMatcher.match(pose, null, 0x41, 174L, 1100L).roadFeatureIcon == ClusterIcon.UNDERPASS_ENTRY_LC,
                "a validated underpass seven metres from the phone target beats the earlier plain junction");
        check(gradeMatcher.match(pose, null, 0x41, 169L, 1100L).roadFeatureIcon == ClusterIcon.NONE,
                "an underpass farther from the phone target does not displace an earlier match");
        attrs[0] = RoadGraphSource.ATTR_OVERPASS;
        check(gradeMatcher.match(pose, null, 0x42, 50L, 1100L).diagnostic.contains("roadIcon=0x57"),
                "right flyover exit selects the stock entry icon");
        angles[1] = 37;
        check(!gradeMatcher.match(pose, null, 0x42, 50L, 1100L).diagnostic.contains("roadIcon="),
                "ambiguous parallel exit does not select a feature icon");
        angles[1] = 0;
        attrs[0] = RoadGraphSource.ATTR_UNDERPASS | RoadGraphSource.ATTR_TUNNEL;
        check(!gradeMatcher.match(pose, null, 0x42, 50L, 1100L).diagnostic.contains("roadIcon="),
                "tunnel overlap does not synthesize a grade icon");

        // Car 2026-12-23 11:56:50 / 11:57:24, junctions 752, 1739 and 760 of the real map.
        final boolean[] left = {false};
        RoadGraphSource guided = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public int guideCode(int a, int e) {
                switch (e) {
                    case 10: return 0x480;  // underpass entry
                    case 11: return 0xcc0;  // right side road of the underpass
                    case 20: return 0x3c20; // U-turn lane before the junction
                    case 30: return 0x2420; // left turn
                    default: return kr.gen5w.map.HafGuideCodes.NO_RECORD;
                }
            }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 50.0, 2.0, 2, null, HWY_LOCAL, 1.0f);
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) {
                return java.util.Collections.singletonList(snap(p, maxD, maxH));
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double dist, double tol, String road) {
                return left[0]
                        ? new NodeSpokes(1739, 0f, new float[]{292f, 0f}, new String[]{"", ""},
                                new int[]{20, 21}, false, 203.0, start, new int[]{0, 0})
                        : new NodeSpokes(752, 0f, new float[]{359f, 19f}, new String[]{"", ""},
                                new int[]{10, 11}, false, 203.0, start, new int[]{0, 0});
            }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String road) {
                return left[0] && after == 203.0
                        ? new NodeSpokes(760, 0f, new float[]{293f, 0f, 90f}, new String[]{"", "", ""},
                                new int[]{30, 31, 32}, false, 229.0, start, new int[]{0, 0, 0}) : null;
            }
        };
        HudMapMatcher guidedMatcher = new HudMapMatcher(linked(guided));
        Maneuver beside = new Maneuver();
        beside.type = 14;
        beside.afterRoad = "지하차도 오른쪽 옆길";
        HudMapMatcher.MatchResult besideRes = guidedMatcher.match(pose, beside, ClusterIcon.UNDERPASS_SIDE_R, 210L, 1200L);
        check(besideRes.confident && besideRes.mainExitAngleDeg == 19 && besideRes.guideIcon == ClusterIcon.UNDERPASS_SIDE_R,
                "side road of the underpass is the exit, not its entry: " + besideRes.diagnostic);
        left[0] = true;
        Maneuver phoneLeft = new Maneuver();
        phoneLeft.type = 1;
        phoneLeft.afterRoad = "철산교, 서울";
        HudMapMatcher.MatchResult leftRes = guidedMatcher.match(pose, phoneLeft, 0x46, 210L, 1200L);
        check(leftRes.confident && leftRes.guideIcon == 0x46 && leftRes.diagnostic.startsWith("node=760"),
                "a U-turn lane before the junction is not the left turn: " + leftRes.diagnostic);

        // The phone's next maneuver decides between two junctions with the same turn (car log 2026-12-17 08:52:51:
        // right turn at 128 m, right again after 620 m; node 1054 at 105 m won over node 659 at 149 m, the real one).
        final double[] beyond = {500.0, 621.0};
        final int[] walks = {0};
        RoadGraphSource sameTurns = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_RECORD; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch edgeStart(int e) { return new EdgeMatch(e, 1, 2, "", 0f, 10.0, 0.0, 1, null, HWY_LOCAL, 1.0f); }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 50.0, 2.0, 2, null, HWY_LOCAL, 1.0f);
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) {
                return java.util.Collections.singletonList(snap(p, maxD, maxH));
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double dist, double tol, String road) {
                return walkToNextJunction(start, dist - tol, dist + tol, road);
            }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String road) {
                if (start.edgeId == 1) {
                    if (105.0 > after + 1.0) return new NodeSpokes(1054, 0f, new float[]{58f, 0f}, new String[]{"A", "Main"},
                            new int[]{10, 11}, false, 105.0, start, new int[]{0, 0});
                    return null;
                }
                if (start.edgeId == 11) {
                    return 44.0 <= after + 1.0 || 44.0 > max ? null : new NodeSpokes(659, 0f, new float[]{62f, 0f},
                            new String[]{"B", "Main"}, new int[]{20, 21}, false, 44.0, start, new int[]{0, 0});
                }
                if (max > 400.0) walks[0]++;
                double at = start.edgeId == 10 ? beyond[0] : start.edgeId == 20 ? beyond[1] : -9.0;
                if (at <= after + 1.0 || at > max) return null;
                return new NodeSpokes(7, 0f, new float[]{90f, 0f}, new String[]{"C", "D"}, new int[]{30, 31}, false, at, start, null);
            }
        };
        VehiclePose twoPose = new VehiclePose(37.5, 127.0, 0f, 10f, 5f, 1000L);
        Maneuver firstRight = new Maneuver(); firstRight.type = 2; firstRight.drivingSide = 0; firstRight.junctionType = 0;
        firstRight.index = 4;
        HudMapMatcher routeMatcher = new HudMapMatcher(sameTurns);
        HudMapMatcher.MatchResult alone = routeMatcher.match(twoPose, firstRight, 0x43, 126L, 1000L);
        check(!alone.routeConfirmed && !alone.diagnostic.startsWith("node=1054"),
                "without a next maneuver the junction 21 m short is not taken: " + alone.diagnostic);
        firstRight.next = new Maneuver(); firstRight.next.type = 2; firstRight.next.drivingSide = 0;
        firstRight.next.junctionType = 0; firstRight.next.index = 5; firstRight.next.distanceMeters = 620L;
        HudMapMatcher.MatchResult routed = routeMatcher.match(twoPose, firstRight, 0x43, 126L, 1000L);
        check(routed.confident && routed.routeConfirmed && routed.diagnostic.startsWith("node=659")
                && routed.routeStep.exitEdgeId == 20, "the junction with the next turn 620 m on wins: " + routed.diagnostic);
        int walked = walks[0];
        routeMatcher.match(twoPose, firstRight, 0x43, 120L, 1000L);
        check(walks[0] == walked, "what lies beyond an exit is walked once per next maneuver");
        beyond[0] = 625.0;
        routed = new HudMapMatcher(sameTurns).match(twoPose, firstRight, 0x43, 126L, 1000L);
        check(!routed.routeConfirmed && !routed.diagnostic.startsWith("node=1054"), "both exits fit: no route evidence");
        beyond[0] = 500.0;
        beyond[1] = 645.0;
        routed = new HudMapMatcher(sameTurns).match(twoPose, firstRight, 0x43, 126L, 1000L);
        check(!routed.routeConfirmed, "a next junction 25 m off confirms nothing");
        beyond[1] = 621.0;
        firstRight.next.type = 1;
        routed = new HudMapMatcher(sameTurns).match(twoPose, firstRight, 0x43, 126L, 1000L);
        check(!routed.routeConfirmed, "the next junction has no left exit: no confirmation");
        firstRight.next.type = 12;
        check(!new HudMapMatcher(sameTurns).match(twoPose, firstRight, 0x43, 126L, 1000L).routeConfirmed, "arrival confirms nothing");
        firstRight.next.type = 2;
        firstRight.next.distanceMeters = 2100L;
        check(!new HudMapMatcher(sameTurns).match(twoPose, firstRight, 0x43, 126L, 1000L).routeConfirmed, "a rounded far distance is not used");

        // Roundabout exit ordering + icon expectedTurnAngle + snappedRoadName / exitRoadName
        RoadGraphSource rotaryMock = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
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
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) { return null; }
        };
        HudMapMatcher rotMatcher = new HudMapMatcher(linked(rotaryMock));
        VehiclePose rotPose = new VehiclePose(37.5, 127.0, 0f, 10f, 3f, 1000L);
        check("한강대로".equals(rotMatcher.snapRoadName(rotPose, 1100L)), "snapRoadName returns road name");

        Maneuver rot1 = new Maneuver();
        rot1.type = 6;
        rot1.junctionType = 1;
        rot1.roundaboutExit = 1;
        HudMapMatcher.MatchResult missingAngle = rotMatcher.match(rotPose, rot1, 0, 50L, 1100L);
        check(missingAngle.confident && missingAngle.mainExitAngleDeg == 90,
                "missing phone icon is resolved by the map rotary exit ordinal: " + missingAngle.diagnostic);
        Maneuver ambiguousRotary = rot1.copy();
        ambiguousRotary.roundaboutExit = -1;
        check(!rotMatcher.match(rotPose, ambiguousRotary, 0, 50L, 1100L).confident,
                "a rotary without angle, exit number or road stays unresolved");
        Maneuver extraRotaryType = rot1.copy();
        extraRotaryType.type = 36; extraRotaryType.drivingSide = 0; extraRotaryType.exitAngle = 90;
        check(kr.gen5w.hud.ClusterIcon.of(extraRotaryType) == 0x63,
                "structured rotary uses its angle for maneuver types absent from the stock table");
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
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 3,
                        new int[][]{new int[]{0}, new int[]{0}, new int[]{0}}, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(2, 0f, new float[]{0f, 45f}, new String[]{"Main", "Pangyo IC"},
                        new int[]{10, 11}, false, 100.0, start, new int[]{0, 0});
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) { return null; }
        };
        HudMapMatcher.MatchResult oppRes = new HudMapMatcher(linked(rightOnlyMock)).match(rotPose, oppLeft, 0x46, 100L, 1100L);
        check(!oppRes.confident, "opposite-side turn fails closed even when road name collides: " + oppRes.diagnostic);

        // 4. Stale straight-only lane arrows fail closed when phone demands a right turn,
        //    whereas arterial turn lanes with matching right-turn arrow DO synthesize 0xF1.
        RoadGraphSource arterialLanesMock = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 3.0, 3,
                        new int[][]{new int[]{-90}, new int[]{0}, new int[]{0, 90}}, HWY_ARTERIAL, 0.9f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(2, 0f, new float[]{0f, 90f, 270f}, new String[]{"Main", "RightSt", "LeftSt"},
                        new int[]{10, 11, 12}, false, 100.0, start, new int[]{0, 0, 0});
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) { return null; }
        };
        RoadGraphSource staleStraightLanesMock = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 3.0, 2,
                        new int[][]{new int[]{0}, new int[]{0}}, HWY_ARTERIAL, 0.9f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(2, 0f, new float[]{0f, 45f}, new String[]{"Main", "NewRamp"},
                        new int[]{10, 11}, false, 100.0, start, new int[]{0, 0});
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) { return null; }
        };
        Maneuver rightArt = new Maneuver(); rightArt.type = 2; rightArt.exitAngle = 90;
        HudMapMatcher.MatchResult artRes = new HudMapMatcher(linked(arterialLanesMock)).match(rotPose, rightArt, 0x43, 100L, 1100L);
        check(artRes.confident && artRes.synthesizedLanes != null && StockIdleLaneMerger.isValidStockIdleFrame(artRes.synthesizedLanes),
                "arterial 3-lane map synthesizes 0xF1");
        Maneuver rampRight = new Maneuver(); rampRight.type = 2; rampRight.exitAngle = 45;
        HudMapMatcher.MatchResult staleLaneRes = new HudMapMatcher(linked(staleStraightLanesMock)).match(rotPose, rampRight, 0x42, 100L, 1100L);
        check(staleLaneRes.confident && staleLaneRes.synthesizedLanes == null,
                "stale straight-only lane map refuses to synthesize wrong lane frame");

        // 5. Real-map regressions (car log 2026-12-08, node 563 / node 1440).
        //    5a. The first junction has no spoke on the phone's turn side (its only
        //        left link is an inbound one-way connector); the next junction does.
        final int[] walkCalls = {0};
        RoadGraphSource twoJunctions = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 2, null, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                walkCalls[0]++;
                return new NodeSpokes(563, 0f, new float[]{99f, 350f}, new String[]{"A", "Main"},
                        new int[]{10, 11}, false, 75.0, start, new int[]{0, 0});
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) {
                if (after != 75.0) return null;
                return new NodeSpokes(562, 0f, new float[]{292f, 358f}, new String[]{"LeftSt", "Main"},
                        new int[]{12, 13}, false, 107.0, start, new int[]{0, 0});
            }
        };
        Maneuver leftTurn = new Maneuver(); leftTurn.type = 2; leftTurn.exitAngle = -90;
        HudMapMatcher.MatchResult nextRes = new HudMapMatcher(linked(twoJunctions)).match(rotPose, leftTurn, 0x46, 88L, 1100L);
        check(nextRes.confident && nextRes.mainExitAngleDeg == -68 && "LeftSt".equals(nextRes.exitRoadName)
                && nextRes.diagnostic.startsWith("node=562"),
                "next junction is used when the first has no spoke on the turn side: " + nextRes.diagnostic);
        //    5b. A phone 90 degree turn with one ramp branch on that side at 35 degrees.
        RoadGraphSource singleRamp = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 2, null, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(1440, 0f, new float[]{35f, 0f}, new String[]{"Ramp", "Main"},
                        new int[]{10, 11}, false, 100.0, start, new int[]{0, 0});
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) { return null; }
        };
        Maneuver right90 = new Maneuver(); right90.type = 2; right90.exitAngle = 90;
        HudMapMatcher.MatchResult rampRes = new HudMapMatcher(linked(singleRamp)).match(rotPose, right90, 0x43, 100L, 1100L);
        check(rampRes.confident && rampRes.mainExitAngleDeg == 35 && "Ramp".equals(rampRes.exitRoadName),
                "single branch on the turn side is accepted within 60 degrees: " + rampRes.diagnostic);
        //    5c. Two branches on that side that are both too far from the phone angle stay unresolved.
        RoadGraphSource twoRamps = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 2, null, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(1440, 0f, new float[]{35f, 20f, 0f}, new String[]{"R1", "R2", "Main"},
                        new int[]{10, 11, 12}, false, 100.0, start, new int[]{0, 0, 0});
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) { return null; }
        };
        HudMapMatcher.MatchResult twoRes = new HudMapMatcher(linked(twoRamps)).match(rotPose, right90, 0x43, 100L, 1100L);
        check(!twoRes.confident,
                "ambiguous branches on the turn side fail closed: " + twoRes.diagnostic);

        //    5d. Car log 2026-12-10 (node 1515 / node 202): the next junction is 75 m past the first, far more
        //        than the old +20 m +-10 m window, and must still be reached up to the phone distance error limit.
        final double[] nextMax = {-1.0};
        RoadGraphSource farNext = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 2, null, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(1515, 0f, new float[]{291f, 359f}, new String[]{"Side", "Main"},
                        new int[]{10, 11}, false, 214.0, start, new int[]{0, 0});
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) {
                nextMax[0] = max;
                if (after != 214.0 || max < 289.0) return null;
                return new NodeSpokes(202, 0f, new float[]{90f, 358f, 180f}, new String[]{"RightSt", "Main", "Back"},
                        new int[]{12, 13, 14}, false, 289.0, start, new int[]{0, 0, 0});
            }
        };
        HudMapMatcher.MatchResult farRes = new HudMapMatcher(linked(farNext)).match(rotPose, right90, 0x43, 278L, 1100L);
        check(farRes.confident && farRes.mainExitAngleDeg == 90 && "RightSt".equals(farRes.exitRoadName)
                && farRes.diagnostic.startsWith("node=202"),
                "a junction 75 m past the first is reached within the phone distance error limit: " + farRes.diagnostic);
        check(nextMax[0] >= 278.0 + 83.0, "next-junction search limit is target + error limit: " + nextMax[0]);
        //    5e. Two junctions both have a right branch: the one closer to the phone distance wins (car log node 495/115).
        RoadGraphSource twoFit = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 2, null, HWY_ARTERIAL, 1.0f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                return new NodeSpokes(495, 0f, new float[]{91f, 359f}, new String[]{"R1", "Main"},
                        new int[]{10, 11}, false, 206.0, start, new int[]{0, 0});
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) {
                if (after != 206.0) return null;
                return new NodeSpokes(115, 0f, new float[]{88f, 358f, 270f}, new String[]{"R2", "Main", "L2"},
                        new int[]{12, 13, 14}, false, 270.0, start, new int[]{0, 0, 0});
            }
        };
        HudMapMatcher.MatchResult closerRes = new HudMapMatcher(linked(twoFit)).match(rotPose, right90, 0x43, 261L, 1100L);
        check(closerRes.confident && closerRes.diagnostic.startsWith("node=115"),
                "the junction closest to the phone distance is chosen: " + closerRes.diagnostic);
        //    5f. A phone distance between the two decides nothing.
        HudMapMatcher.MatchResult marginRes = new HudMapMatcher(linked(twoFit)).match(rotPose, right90, 0x43, 228L, 1100L);
        check(!marginRes.diagnostic.startsWith("node=115"),
                "a phone distance between two junctions does not pick the later one: " + marginRes.diagnostic);

        //    5g. Car log 2026-12-10, Y fork 344 m ahead: the nearest edge is a 1-lane service road (no junction near
        //        the phone distance), the main road 1 m farther has the fork at 331 m.  The alternative is used only
        //        when it is nearly as close and agrees with the phone distance tightly.
        final double[] altXte = {5.0};
        final double[] altWalk = {331.0};
        RoadGraphSource parallelRoads = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return snapCandidates(p, maxD, maxH, 1).get(0);
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) {
                java.util.List<EdgeMatch> l = new java.util.ArrayList<EdgeMatch>();
                l.add(new EdgeMatch(1, 1, 2, "", 0f, 83.0, 4.0, 1, null, HWY_ARTERIAL, 0.9f));
                l.add(new EdgeMatch(2, 3, 4, "Main", 0f, 52.0, altXte[0], 4, null, HWY_ARTERIAL, 0.9f));
                return l;
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                if (start.edgeId == 1) {
                    return new NodeSpokes(634, 0f, new float[]{291f, 355f, 22f}, new String[]{"", "", ""},
                            new int[]{10, 11, 12}, false, 528.0, start, new int[]{0, 0, 0});
                }
                return new NodeSpokes(642, 349f, new float[]{344f, 2f}, new String[]{"Main", "Ramp"},
                        new int[]{13, 14}, false, altWalk[0], start, new int[]{0, 0});
            }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) { return null; }
        };
        Maneuver keepRight = new Maneuver(); keepRight.type = 14; keepRight.afterRoad = "Ramp";
        HudMapMatcher.MatchResult altRes = new HudMapMatcher(linked(parallelRoads)).match(rotPose, keepRight, 0x42, 344L, 1100L);
        check(altRes.confident && altRes.diagnostic.startsWith("node=642") && altRes.diagnostic.contains(",alt=1")
                && altRes.mainExitAngleDeg == 13,
                "the next snapped edge is used when the nearest one cannot be confirmed: " + altRes.diagnostic);
        altXte[0] = 15.0;
        HudMapMatcher.MatchResult farEdge = new HudMapMatcher(linked(parallelRoads)).match(rotPose, keepRight, 0x42, 344L, 1100L);
        check(!farEdge.confident,
                "an edge more than 8 m farther than the nearest one is not tried: " + farEdge.diagnostic);
        altXte[0] = 5.0;
        altWalk[0] = 290.0;
        HudMapMatcher.MatchResult looseEdge = new HudMapMatcher(linked(parallelRoads)).match(rotPose, keepRight, 0x42, 344L, 1100L);
        check(!looseEdge.confident, "an alternative edge 54 m off the phone distance is not accepted: " + looseEdge.diagnostic);

        // 6. 3-way junction with one adjacent underpass main branch still detects underpass side road.
        RoadGraphSource threeWayUnderpassSide = new RoadGraphSource() {
            public boolean isAvailable() { return true; }
            public EdgeMatch edgeStart(int e) { return null; }
            public int guideCode(int a, int e) { return kr.gen5w.map.HafGuideCodes.NO_DATA; }
            public String signNames(int a, int e) { return ""; }
            public boolean sameGuide(int a, int x, int y) { return false; }
            public EdgeMatch snap(VehiclePose p, double maxD, double maxH) {
                return new EdgeMatch(1, 1, 2, "Main", 0f, 100.0, 2.0, 3, null, HWY_ARTERIAL, 0.9f);
            }
            public NodeSpokes walkToJunction(EdgeMatch start, double tDist, double tol, String prefAfter) {
                // 0 deg = underpass main, +24 deg = right side road, +88 deg = unrelated right street
                return new NodeSpokes(901, 0f, new float[]{0f, 24f, 88f},
                        new String[]{"Underpass", "SideRd", "CrossSt"},
                        new int[]{10, 11, 12}, false, 100.0, start,
                        new int[]{ATTR_UNDERPASS, 0, 0});
            }
            public java.util.List<EdgeMatch> snapCandidates(VehiclePose p, double maxD, double maxH, int n) { EdgeMatch m = snap(p, maxD, maxH); return m == null ? java.util.Collections.<EdgeMatch>emptyList() : java.util.Collections.singletonList(m); }
            public NodeSpokes walkToNextJunction(EdgeMatch start, double after, double max, String prefAfter) { return null; }
        };
        keepRight.afterRoad = "SideRd";
        HudMapMatcher.MatchResult side3 = new HudMapMatcher(linked(threeWayUnderpassSide)).match(rotPose, keepRight, 0x42, 100L, 1100L);
        check(side3.confident && side3.roadFeatureIcon == kr.gen5w.hud.ClusterIcon.UNDERPASS_SIDE_R,
                "3-way junction with one underpass main detects UNDERPASS_SIDE_R: " + side3.diagnostic);

        System.out.println("PASS HudMapMatcherTest");
    }
}
