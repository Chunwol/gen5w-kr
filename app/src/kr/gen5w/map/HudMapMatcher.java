package kr.gen5w.map;

import kr.gen5w.hud.AaNavigationParser;
import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.LaneFrame;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.hud.StockIdleLaneMerger;
import kr.gen5w.hud.StockTurn;

import java.util.List;

/**
 * Combines 5 Hz DR/GPS pose with offline RoadGraphSource geometry to populate
 * accurate 15-spoke junction side-street masks and highway turn:lanes 0xF1 frames
 * when phone navigation omitted explicit geometry. Always fails closed cleanly.
 */
public final class HudMapMatcher {
    public static final long MAX_POSE_AGE_MS = 3000L;
    public static final double MAX_SNAP_DIST_M = 25.0;
    public static final double MAX_SNAP_HEADING_DIFF_DEG = 40.0;
    public static final long MAX_MATCH_DIST_M = 550L;
    /** Edges looked at when the nearest one cannot be confirmed (see match). */
    private static final int MAX_SNAP_CANDIDATES = 3;
    /** An alternative edge may be at most this much farther from the pose than the nearest one. */
    private static final double ALT_SNAP_EXTRA_XTE_M = 8.0;
    /** An alternative edge is accepted only when its junction is this close to the phone distance. */
    private static final double ALT_SNAP_MAX_DIST_ERR_M = 25.0;

    public static final class MatchResult {
        public final boolean confident;
        public final int sideStreetMask;
        public final int mainExitAngleDeg;
        public final int directionType;
        public final byte[] synthesizedLanes;
        public final String diagnostic;
        public final String snappedRoadName;
        public final String exitRoadName;
        public final String stockLabel;
        public final boolean roundabout;
        public final boolean exitTunnel;
        public final int roadFeatureIcon;
        public final RoadGraphSource.RouteStep routeStep;
        /** Stock guide value the map stores for the confirmed (approach -> exit) pair, see RoadGraphSource#guideCode. */
        public final int guideValue;
        /** Stock cluster code for {@link #guideValue}, ClusterIcon.NONE when the map has none. */
        public final int guideIcon;
        /** |map walk - phone distance| in metres for a confident result, NaN otherwise. */
        public final double distanceErrorM;
        /** The phone's next maneuver was found in the map at its distance beyond this exit (see NextManeuver rules). */
        public final boolean routeConfirmed;

        private MatchResult(
                boolean confident,
                int sideStreetMask,
                int mainExitAngleDeg,
                int directionType,
                byte[] synthesizedLanes,
                String diagnostic,
                String snappedRoadName,
                String exitRoadName,
                String stockLabel,
                boolean roundabout,
                boolean exitTunnel,
                int roadFeatureIcon,
                double distanceErrorM,
                RoadGraphSource.RouteStep routeStep,
                int guideValue,
                boolean routeConfirmed) {
            this.confident = confident;
            this.sideStreetMask = sideStreetMask;
            this.mainExitAngleDeg = mainExitAngleDeg;
            this.directionType = directionType;
            this.synthesizedLanes = synthesizedLanes;
            this.diagnostic = diagnostic;
            this.snappedRoadName = snappedRoadName == null ? "" : snappedRoadName;
            this.exitRoadName = exitRoadName == null ? "" : exitRoadName;
            this.stockLabel = stockLabel;
            this.roundabout = roundabout;
            this.exitTunnel = exitTunnel;
            this.roadFeatureIcon = roadFeatureIcon;
            this.distanceErrorM = distanceErrorM;
            this.routeStep = routeStep;
            this.guideValue = guideValue;
            this.guideIcon = HafGuideCodes.clusterIcon(guideValue);
            this.routeConfirmed = routeConfirmed;
        }

        /** No junction, for a reason outside the matcher. */
        public static MatchResult failed(String diag) { return fail(diag); }

        static MatchResult fail(String diag) {
            return new MatchResult(false, 0, 0, 0, null, diag, "", "", "", false, false,
                    ClusterIcon.NONE, Double.NaN, null, HafGuideCodes.NO_DATA, false);
        }
    }

    /** Looser angle error accepted when the phone angle has a single branch on its side. */
    private static final double WIDE_UNIQUE_ERR_DEG = 60.0;

    private final RoadGraphSource[] sources;

    public HudMapMatcher(RoadGraphSource... sources) {
        this.sources = sources == null ? new RoadGraphSource[0] : sources;
    }

    /** Returns the snapped offline road name at rawPose, or empty string if unavailable. */
    public String snapRoadName(VehiclePose rawPose, long nowMs) {
        if (rawPose == null || !rawPose.isValidCoordinate()) return "";
        long ageMs = nowMs - rawPose.elapsedMs;
        if (ageMs < 0L || ageMs > MAX_POSE_AGE_MS) return "";
        RoadGraphSource active = activeSource();
        if (active == null) return "";
        VehiclePose pose = rawPose.extrapolate(nowMs);
        RoadGraphSource.EdgeMatch snapped = active.snap(pose, 18.0, MAX_SNAP_HEADING_DIFF_DEG);
        if (snapped == null || snapped.confidence < 0.50f || snapped.crossTrackErrorM > 18.0) return "";
        return snapped.roadName != null ? snapped.roadName : "";
    }

    public MatchResult match(VehiclePose rawPose, Maneuver maneuver, int effectiveIcon, long distanceMeters, long nowMs) {
        return match(rawPose, maneuver, effectiveIcon, distanceMeters, nowMs, null, null);
    }

    /**
     * @param stock the road the stock engine has the car on, found in {@code map}: the search starts there and nowhere
     *        else; null = start from the roads near the pose
     */
    public MatchResult match(
            VehiclePose rawPose,
            Maneuver maneuver,
            int effectiveIcon,
            long distanceMeters,
            long nowMs,
            RoadGraphSource map,
            RoadGraphSource.EdgeMatch stock) {
        if ((effectiveIcon <= 0 && !ClusterIcon.isRoundabout(maneuver))
                || distanceMeters < 0 || distanceMeters > MAX_MATCH_DIST_M) {
            return MatchResult.fail("out_of_range");
        }
        if (rawPose == null || !rawPose.isValidCoordinate()) {
            return MatchResult.fail("no_pose");
        }
        if (!Float.isNaN(rawPose.accuracyM) && rawPose.accuracyM > 30.0f) {
            return MatchResult.fail("poor_accuracy:" + Math.round(rawPose.accuracyM));
        }
        long ageMs = nowMs - rawPose.elapsedMs;
        if (ageMs < 0L || ageMs > MAX_POSE_AGE_MS) {
            return MatchResult.fail("stale_pose:" + ageMs);
        }

        RoadGraphSource active = activeSource();
        if (active == null) {
            return MatchResult.fail("no_map_source");
        }

        VehiclePose pose = rawPose.extrapolate(nowMs);
        List<RoadGraphSource.EdgeMatch> hits = stock != null && map == active
                ? java.util.Collections.singletonList(stock)
                : active.snapCandidates(pose, MAX_SNAP_DIST_M, MAX_SNAP_HEADING_DIFF_DEG, MAX_SNAP_CANDIDATES);
        RoadGraphSource.EdgeMatch snapped = hits == null || hits.isEmpty() ? null : hits.get(0);
        if (snapped == null || snapped.confidence < 0.45f || snapped.crossTrackErrorM > MAX_SNAP_DIST_M) {
            return MatchResult.fail("snap_miss");
        }

        int expected = expectedTurnAngle(maneuver, effectiveIcon);
        if (expected != Maneuver.UNKNOWN_ANGLE && Math.abs(expected) >= 25 && Math.abs(expected) <= 150
                && !isRoundaboutManeuver(maneuver, effectiveIcon)) {
            return matchScored(active, hits, maneuver, effectiveIcon, distanceMeters, expected);
        }

        MatchResult onRoute = matchByNext(active, hits, maneuver, effectiveIcon, distanceMeters);
        if (onRoute != null) return onRoute;

        MatchResult res = matchEdge(active, snapped, maneuver, effectiveIcon, distanceMeters, 0);
        if (res.confident) return res;

        // A frontage or service road a few metres from the main road can win the snap by a metre (car log
        // 2026-12-10: a 1-lane unnamed road 4 m away beat the 4-lane main road 5 m away, and the Y fork the phone
        // announced 344 m ahead sits 331 m ahead on the main road).  When the nearest edge cannot be confirmed,
        // look at the next ones, but only accept an edge that is nearly as close as the first and whose junction
        // agrees with the phone distance tightly.
        MatchResult best = null;
        for (int i = 1; hits != null && i < hits.size(); i++) {
            RoadGraphSource.EdgeMatch alt = hits.get(i);
            if (alt == null || alt.edgeId == snapped.edgeId || alt.confidence < 0.45f
                    || alt.crossTrackErrorM > MAX_SNAP_DIST_M
                    || alt.crossTrackErrorM > snapped.crossTrackErrorM + ALT_SNAP_EXTRA_XTE_M) {
                continue;
            }
            MatchResult r = matchEdge(active, alt, maneuver, effectiveIcon, distanceMeters, i);
            if (r.confident && r.distanceErrorM <= ALT_SNAP_MAX_DIST_ERR_M
                    && (best == null || r.distanceErrorM < best.distanceErrorM)) {
                best = r;
            }
        }
        return best != null ? best : res;
    }

    // --- Scored search: every junction the route can reach, each with its evidence -------------------------------
    private static final double SURE = 0.90;
    /** The phone counts to the junction's edge, the map to its middle: 10 m fits 153 guidances of
     * 12-04..12-23 best (mean deviation 14 m). */
    private static final double DIST_BIAS_M = 10.0, DIST_SCALE_M = 12.0;
    private static final double SHORT_M = 70.0, LONG_M = 110.0, SAME_PLACE_M = 20.0, SAME_PLACE_DEG = 25.0;
    private static final double BEND_MAX_DEG = 110.0;
    private static final double OTHER_COST = 7.0, NEXT_WEIGHT = 0.7, NEXT_MAX_COST = 3.5, NEXT_BONUS = 1.0, STRAIGHT_MISSING = 0.0, FORK_COST = 2.5;
    private static final int LINK_M = 40, MAX_PATHS = 60, MAX_NEXT = 8;

    private static final class Path {
        final RoadGraphSource.EdgeMatch start, hit;
        final double base, cost, lastAt;
        final String before;
        final int alt;
        Path(RoadGraphSource.EdgeMatch start, RoadGraphSource.EdgeMatch hit, double base, double cost, String before,
             double lastAt, int alt) {
            this.start = start; this.hit = hit; this.base = base; this.cost = cost;
            this.before = before; this.lastAt = lastAt; this.alt = alt;
        }
    }

    private static final class Cand {
        Path path;
        RoadGraphSource.NodeSpokes node;
        int[] rel;
        int idx, exit, guide;
        double walk, cost;
        boolean next, signed;
    }

    /** The exit keeps the road, or returns to it after a short link of another name inside one junction. */
    private static boolean sameRoad(String exit, String road, String before) {
        String name = CompactMapPackReader.normalizeRoad(exit);
        return !name.isEmpty() && (name.equals(road) || name.equals(before));
    }

    /**
     * The map stores the first metres of an exit. Where they are far off the turn the phone names (a right turn that
     * leaves at 16 degrees and would look straight, a 9 o'clock ring exit that leaves at -34 and then turns south),
     * draw the phone's turn. A 35-degree ramp the phone calls a right turn stays 35 degrees.
     */
    private static int[] drawnAngles(int[] rel, int chosen, int expected, boolean ring) {
        double off = expected == Maneuver.UNKNOWN_ANGLE ? 0.0 : VehiclePose.angularDiffDeg(rel[chosen], expected);
        if (off <= 45.0 || !ring && off <= 70.0 && Math.abs(rel[chosen]) >= 25) return rel;
        int[] drawn = rel.clone();
        drawn[chosen] = expected;
        return drawn;
    }

    /**
     * How far an exit is from the turn the phone names. A right turn may leave by a slip road before the crossing: it
     * starts at 15 degrees and bends into the cross street (car log 2026-12-24 17:03:39, node 55: the crossing 60 m
     * on was drawn instead). Such a short exit counts by the direction it ends in.
     */
    private static double turnAngle(RoadGraphSource active, RoadGraphSource.NodeSpokes node, int i, int rel, int expected) {
        double angle = VehiclePose.angularDiffDeg(rel, expected);
        if (angle <= 45.0 || Math.abs(expected) < 60 || Math.abs(expected) > 120
                || rel * (expected > 0 ? 1 : -1) < SLIP_MIN_DEG) return angle;
        RoadGraphSource.EdgeMatch exit = active.edgeStart(node.outgoingEdgeIds[i]);
        RoadGraphSource.EdgeMatch back = active.edgeStart(node.outgoingEdgeIds[i] ^ 1);
        // The same link driven the other way; the compact pack does not number its edges in pairs.
        if (exit == null || back == null || exit.distanceToNodeToM > SLIP_MAX_M
                || Math.abs(exit.distanceToNodeToM - back.distanceToNodeToM) > 0.5) return angle;
        double end = VehiclePose.angularDiffDeg(back.headingDeg + 180.0f - node.incomingHeadingDeg, expected);
        return Math.min(angle, end);
    }
    private static final int SLIP_MIN_DEG = 8;
    private static final double SLIP_MAX_M = 150.0;

    /** "Keep right" at a fork means the rightmost branch that still leads ahead: neither one with another such branch
     * farther right, nor a cross street beside such a branch. */
    private static boolean notTheFork(int[] rel, int i, int expected) {
        if (Math.abs(expected) > 60) return false;
        int side = expected > 0 ? 1 : -1;
        for (int j = 0; j < rel.length; j++) {
            int other = rel[j] * side;
            if (j != i && other <= 70 && (other >= rel[i] * side + 8 || other >= 12 && rel[i] * side > 75)) return true;
        }
        return false;
    }

    /** The code whose stock geometry is drawn: the map's when CoreService accepts it, else the phone's. */
    private static int drawnIcon(int icon, int guide, double err) {
        return guide != ClusterIcon.NONE && guideAligned(err) && ClusterIcon.guideCompatible(icon, guide) ? guide : icon;
    }

    /** The side streets and the arrow of this candidate before the stock angle correction: two junctions that differ
     * only by its 22 degree step are not worth falling back to the phone's icon for. */
    private static int picture(Cand c, int expected) {
        int[] rel = drawnAngles(c.rel, c.idx, expected, false);
        return StockTurn.maskFromAnglesAndMain(rel, rel[c.idx]) << 8 | StockTurn.directionFromAngle(rel[c.idx]) & 0xff;
    }

    /** The map's guide record of the first turn also lists the second one's exit: one junction of several nodes (left at
     * 563 over a short link, then into 마유로 at 562, car log 2026-12-18 17:42). */
    private static boolean sameGuide(RoadGraphSource active, Cand first, Cand second) {
        int approach = (first.node.approachEdge != null ? first.node.approachEdge : first.path.start).edgeId;
        return active.sameGuide(approach, first.exit, second.exit);
    }

    /** A shared name speaks for an exit, a different one against it: 77% of the exits taken share one, 3% of the others. */
    private static final double SIGN_BONUS = 2.8, SIGN_PENALTY = 1.2;
    /** Extra cost of an exit without the name beside a fitting exit of the same junction that has it: on the
     * 12-04..12-23 drives the car took such an exit in 0 of 51 named turns (car log 2026-12-23 21:35, node 558). */
    private static final double SIBLING_COST = 2.0;
    /** A straight guidance has no turn to recognise the junction by, only the distance: farther off than this it is
     * another junction (0x41 at 550 m drew the side street of node 1562, 443 m ahead, on three drives). */
    private static final double STRAIGHT_MAX_ERR_M = 60.0;

    /** Evidence of the names: the phone's text against the signs over this exit. */
    private static double signCost(RoadGraphSource active, RoadGraphSource.NodeSpokes node, RoadGraphSource.EdgeMatch start,
                                   int i, java.util.Set<String> named) {
        if (named.isEmpty() || node.outgoingEdgeIds == null || i >= node.outgoingEdgeIds.length) return 0.0;
        int approach = (node.approachEdge != null ? node.approachEdge : start).edgeId;
        return SignNames.match(named, active.signNames(approach, node.outgoingEdgeIds[i]),
                node.outgoingRoadNames == null ? "" : node.outgoingRoadNames[i]) ? -SIGN_BONUS : SIGN_PENALTY;
    }

    private MatchResult matchScored(RoadGraphSource active, List<RoadGraphSource.EdgeMatch> hits, Maneuver maneuver,
                                    int icon, long distanceMeters, int expected) {
        double target = distanceMeters + DIST_BIAS_M, nearestXte = hits.get(0).crossTrackErrorM;
        java.util.ArrayList<Path> paths = new java.util.ArrayList<Path>();
        java.util.ArrayList<Cand> cands = new java.util.ArrayList<Cand>();
        java.util.HashSet<Integer> seen = new java.util.HashSet<Integer>();
        for (int h = 0; h < hits.size(); h++) {
            RoadGraphSource.EdgeMatch hit = hits.get(h);
            if (hit != null && hit.confidence >= 0.45f && hit.crossTrackErrorM <= MAX_SNAP_DIST_M
                    && hit.crossTrackErrorM <= nearestXte + ALT_SNAP_EXTRA_XTE_M && seen.add(hit.edgeId)) {
                paths.add(new Path(hit, hit, 0.0, Math.max(0.0, hit.crossTrackErrorM - nearestXte) / 4.0, "", -1.0e9, h));
            }
        }
        java.util.Set<String> named = SignNames.parts(maneuver == null ? null : maneuver.afterRoad);
        boolean ring = false;
        for (int p = 0; p < paths.size(); p++) {
            Path path = paths.get(p);
            RoadGraphSource.NodeSpokes node = active.walkToNextJunction(path.start, -2.0, target + LONG_M - path.base, null);
            if (node != null && node.roundabout) ring = true;
            if (node == null || node.roundabout || node.outgoingBearingsDeg == null || node.outgoingEdgeIds == null
                    || node.outgoingBearingsDeg.length < 2) continue;
            double walk = path.base + node.walkedDistanceM, err = walk - target;
            if (err > LONG_M) continue;
            String first = CompactMapPackReader.normalizeRoad(path.start.roadName);
            String at = CompactMapPackReader.normalizeRoad(node.approachEdge != null ? node.approachEdge.roadName : "");
            String before = path.before;
            double lastAt = path.lastAt;
            if (!at.equals(first)) { before = first; lastAt = walk; }
            int[] rel = relativeAngles(node);
            int[] guides = guideIcons(active, node, path.start);
            int natural = -1;
            double naturalScore = 1.0e9;
            for (int i = 0; i < rel.length; i++) {
                String name = node.outgoingRoadNames == null ? "" : CompactMapPackReader.normalizeRoad(node.outgoingRoadNames[i]);
                double score = Math.abs(rel[i]) - (!name.isEmpty() && name.equals(at) ? 15.0 : 0.0);
                if (Math.abs(rel[i]) <= 55 && score < naturalScore) { naturalScore = score; natural = i; }
            }
            int firstCand = cands.size();
            boolean signedExit = false;
            for (int i = 0; i < rel.length && i < node.outgoingEdgeIds.length; i++) {
                int exit = node.outgoingEdgeIds[i];
                boolean code = guides[i] == icon;
                double angle = code ? VehiclePose.angularDiffDeg(rel[i], expected)
                        : turnAngle(active, node, i, rel[i], expected);
                boolean fits = code ? angle <= 100.0 : angle <= 70.0 && directionSignCompatible(expected, rel[i])
                        && (guides[i] == ClusterIcon.NONE || ClusterIcon.guideCompatible(icon, guides[i]));
                if (fits && err >= -SHORT_M) {
                    Cand c = new Cand();
                    c.path = path; c.node = node; c.rel = rel; c.idx = i; c.exit = exit; c.guide = guides[i]; c.walk = walk;
                    double sign = signCost(active, node, path.start, i, named);
                    signedExit |= c.signed = sign < 0.0;
                    c.cost = path.cost + Math.abs(err) / DIST_SCALE_M
                            + (code ? 0.3 : (guides[i] == ClusterIcon.NONE ? 1.3 : 1.7) + angle / 30.0)
                            + (!code && notTheFork(rel, i, expected) ? FORK_COST : 0.0)
                            + sign;
                    cands.add(c);
                }
                if (paths.size() >= MAX_PATHS || Math.abs(rel[i]) > BEND_MAX_DEG) continue;
                double on = i == natural ? 0.0 : node.outgoingRoadNames != null
                        && sameRoad(node.outgoingRoadNames[i], at, walk - lastAt <= LINK_M ? before : "") ? 1.5
                        : Math.abs(rel[i]) <= 35 ? 2.5 : -1.0;
                RoadGraphSource.EdgeMatch next = on < 0.0 || !seen.add(exit) ? null : active.edgeStart(exit);
                if (next == null) continue;
                boolean renamed = !CompactMapPackReader.normalizeRoad(next.roadName).equals(at);
                paths.add(new Path(next, path.hit, walk, path.cost + on, renamed ? at : before,
                        renamed ? walk : lastAt, path.alt));
            }
            for (int i = firstCand; signedExit && i < cands.size(); i++) {
                if (!cands.get(i).signed) cands.get(i).cost += SIBLING_COST;
            }
        }
        if (cands.isEmpty()) return MatchResult.fail(ring ? "rotary_mismatch:map=1,phone=0" : "no_junction");
        java.util.Collections.sort(cands, new java.util.Comparator<Cand>() {
            @Override public int compare(Cand a, Cand b) { return Double.compare(a.cost, b.cost); }
        });
        Maneuver next = maneuver == null ? null : maneuver.next;
        int nextIcon = next == null ? 0 : ClusterIcon.of(next);
        if (usableNext(next, nextIcon)) {
            boolean straightNext = Math.abs(expectedTurnAngle(next, nextIcon)) < 25;
            for (int i = 0; i < cands.size(); i++) {
                NextFit fit = i < MAX_NEXT ? nextFit(active, cands.get(i).exit, next, nextIcon) : NEXT_MISSING;
                // "Straight on" is often announced where the map has no second road (an interchange name): not finding
                // a junction there says nothing about this one.
                cands.get(i).cost += straightNext && fit == NEXT_MISSING ? STRAIGHT_MISSING
                        : Math.min(NEXT_MAX_COST, fit.cost * NEXT_WEIGHT) - NEXT_BONUS;
                cands.get(i).next = fit.errM <= NEXT_MAX_ERR_M;
            }
        }
        java.util.Map<Integer, Double> passed = sincePassed(active, maneuver);
        boolean anchored = false;
        if (passed != null) {
            for (Cand c : cands) {
                double off = gapError(passed.get(c.exit), aheadGap, c.walk);
                c.cost += Math.min(GAP_MAX_COST, off) - GAP_MAX_COST;
                anchored |= off < 1.0;
            }
        }
        Cand best = cands.get(0);
        for (Cand c : cands) if (c.cost < best.cost) best = c;
        // Rivals are other places; "drawn" counts only those that would draw something else.
        double rivals = Math.exp(best.cost - OTHER_COST), others = rivals;
        int drawn = picture(best, expected);
        boolean onlyRoute = best.next;
        for (Cand c : cands) {
            if (c.exit == best.exit || sameGuide(active, c, best) || sameGuide(active, best, c)
                    || c.node.nodeId != best.node.nodeId
                    && Math.abs(c.walk - best.walk) <= SAME_PLACE_M
                    && VehiclePose.angularDiffDeg(c.rel[c.idx], best.rel[best.idx]) <= SAME_PLACE_DEG) continue;
            double weight = Math.exp(best.cost - c.cost);
            onlyRoute &= !c.next;
            rivals += weight;
            if (c.guide != best.guide || picture(c, expected) != drawn) others += weight;
        }
        double place = 1.0 / (1.0 + rivals), p = 1.0 / (1.0 + others);
        if (p < SURE) return MatchResult.fail("unsure:n=" + best.node.nodeId + ",p=" + Math.round(p * 100));
        RoadGraphSource.NodeSpokes node = best.node;
        double err = Math.abs(best.walk - distanceMeters);
        if (place >= ANCHOR_SURE) remember(maneuver, best.exit);
        RoadGraphSource.NodeSpokes found = new RoadGraphSource.NodeSpokes(node.nodeId, node.incomingHeadingDeg,
                node.outgoingBearingsDeg, node.outgoingRoadNames, node.outgoingEdgeIds, false, best.walk,
                node.approachEdge, node.outgoingLinkAttrs);
        return confirmed(active, best.path.hit, found, drawnAngles(best.rel, best.idx, expected, false), best.idx,
                pickGradeIcon(found, icon, best.idx, best.rel, err), err, icon, best.path.alt, onlyRoute, place >= SURE,
                ",p=" + Math.round(p * 1000) + ",at=" + Math.round(place * 1000) + (anchored ? ",gap=1" : ""));
    }

    // --- Distance from the turn just passed ----------------------------------------------------------------------
    // While it guides to a turn, the phone already names the next one and its distance from this turn. Once the car is
    // past, that gap measured on the map from the exit taken places the next junction: on the 12-10..12-23 drives the
    // two differ by 3 m at the median, the countdown by about 10 m. It settles rows of nameless side streets ("우회전").
    /** From 1 km on the phone rounds gaps to 100 m. */
    private static final double GAP_SCALE_M = 6.0, GAP_ROUNDED_SCALE_M = 35.0, GAP_MAX_COST = 3.5, ANCHOR_SURE = 0.80;
    private static final int GAP_MAX_PATHS = 80;
    /** The last turn whose junction was clear, and the exit it leaves by. */
    private Maneuver turn;
    private int turnExit = -1;
    /** The maneuver after it, once the phone guides to that one, with every exit within reach of the turn. */
    private Maneuver ahead;
    private double aheadGap;
    private java.util.Map<Integer, Double> aheadReach;

    private static boolean sameTurn(Maneuver a, Maneuver b) {
        return a != null && a.component == b.component && a.type == b.type
                && (a.afterRoad == null ? "" : a.afterRoad).equals(b.afterRoad == null ? "" : b.afterRoad);
    }

    /** The announced maneuver is now the current one; Kakao announces it as "386m" and names it only later. */
    private static boolean announced(Maneuver next, Maneuver m) {
        if (next == null || next.component != m.component || next.type != m.type) return false;
        java.util.Set<String> before = SignNames.parts(next.afterRoad), now = SignNames.parts(m.afterRoad);
        return before.isEmpty() || now.isEmpty() || before.equals(now);
    }

    private synchronized void remember(Maneuver m, int exit) {
        if (m == null) return;
        turn = m.copy();
        turnExit = exit;
    }

    /** Distances from the turn just passed to every exit, or null when the phone's gap to this maneuver is unknown. */
    private synchronized java.util.Map<Integer, Double> sincePassed(RoadGraphSource active, Maneuver m) {
        if (m == null) return null;
        if (turn != null && !sameTurn(turn, m)) {
            Maneuver next = turn.next;
            ahead = null;
            if (announced(next, m) && next.distanceMeters >= NEXT_MIN_M && next.distanceMeters <= NEXT_MAX_M) {
                ahead = m.copy();
                aheadGap = next.distanceMeters;
                aheadReach = reach(active, turnExit, aheadGap + 80.0);
            }
            turn = null;
        }
        return sameTurn(ahead, m) ? aheadReach : null;
    }

    private static double gapError(Double reached, double gap, double walk) {
        if (reached == null || walk > reached + 15.0) return GAP_MAX_COST;
        return Math.abs(reached - gap) / (gap < 1000.0 ? GAP_SCALE_M : GAP_ROUNDED_SCALE_M);
    }

    /** Every exit the route can reach from the start of an edge without a turn, with its distance. */
    private java.util.Map<Integer, Double> reach(RoadGraphSource active, int exitEdge, double limit) {
        java.util.HashMap<Integer, Double> out = new java.util.HashMap<Integer, Double>();
        java.util.ArrayList<RoadGraphSource.EdgeMatch> starts = new java.util.ArrayList<RoadGraphSource.EdgeMatch>();
        java.util.ArrayList<Double> bases = new java.util.ArrayList<Double>();
        java.util.HashSet<Integer> seen = new java.util.HashSet<Integer>();
        RoadGraphSource.EdgeMatch first = active.edgeStart(exitEdge);
        if (first != null) { starts.add(first); bases.add(0.0); seen.add(exitEdge); }
        for (int p = 0; p < starts.size(); p++) {
            double base = bases.get(p);
            RoadGraphSource.NodeSpokes node = active.walkToNextJunction(starts.get(p), -2.0, limit - base, null);
            if (node == null || node.outgoingBearingsDeg == null || node.outgoingEdgeIds == null
                    || base + node.walkedDistanceM > limit) continue;
            double at = base + node.walkedDistanceM;
            String road = CompactMapPackReader.normalizeRoad(node.approachEdge != null ? node.approachEdge.roadName : "");
            int[] rel = relativeAngles(node);
            int natural = -1;
            for (int i = 0; i < rel.length; i++) if (natural < 0 || Math.abs(rel[i]) < Math.abs(rel[natural])) natural = i;
            for (int i = 0; i < rel.length && i < node.outgoingEdgeIds.length; i++) {
                int exit = node.outgoingEdgeIds[i];
                Double known = out.get(exit);
                if (known == null || at < known) out.put(exit, at);
                if (starts.size() >= GAP_MAX_PATHS || Math.abs(rel[i]) > BEND_MAX_DEG) continue;
                if (i != natural && Math.abs(rel[i]) > 35 && !(node.outgoingRoadNames != null
                        && sameRoad(node.outgoingRoadNames[i], road, ""))) continue;
                RoadGraphSource.EdgeMatch on = seen.add(exit) ? active.edgeStart(exit) : null;
                if (on != null) { starts.add(on); bases.add(at); }
            }
        }
        return out;
    }

    // --- Matching with the phone's next maneuver ---------------------------------------------------------------
    // The phone lists the following maneuvers with the distance between them (iAP2 0x5202 id 5; car log 2026-12-23
    // 11:56:04: underpass side road, then left after 258 m, then overpass entry after 222 m). An exit is on the
    // phone's route only if the map has a fitting junction that far beyond it, which is as close as the car can get
    // to knowing the route the way the stock navigation does. Replay of the 12-04..12-23 drives (3,927 updates): in
    // all eight places where this rule changed the junction, no later match near the turn contradicted it, and in
    // seven the old matcher itself settled on the same node close to the turn.
    /** Phone distances to the next maneuver outside this range are not used (rounded to 100 m, or no real gap). */
    private static final double NEXT_MIN_M = 15.0, NEXT_MAX_M = 1500.0;
    /** A junction confirms the exit only this close to the phone's distance between the two maneuvers. */
    private static final double NEXT_MAX_ERR_M = 20.0;
    /** ... and only when this maneuver's own junction is this close to the phone distance. */
    private static final double NEXT_MAX_FIRST_ERR_M = 45.0;
    /** The confirmed exit must beat every other exit by this much (15 m or 30 degrees count as 1). */
    private static final double NEXT_MIN_MARGIN = 3.0;
    private static final double NEXT_NOT_FOUND_COST = 6.0;
    private static final int NEXT_MAX_NODES = 10;

    private static final class NextFit {
        final double cost, errM;
        NextFit(double cost, double errM) { this.cost = cost; this.errM = errM; }
    }

    /** What lies beyond an exit does not change while the car approaches: one walk per exit and next maneuver. */
    private final java.util.LinkedHashMap<String, NextFit> nextFits =
            new java.util.LinkedHashMap<String, NextFit>(32, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, NextFit> e) { return size() > 64; }
            };
    private static final NextFit NEXT_MISSING = new NextFit(NEXT_NOT_FOUND_COST, Double.NaN);

    /** Angle cost of an exit for a maneuver (30 degrees = 1), or -1 when the exit cannot be that maneuver. */
    private static double exitCost(Maneuver maneuver, int icon, int rel, int guide) {
        int expected = expectedTurnAngle(maneuver, icon);
        if (expected == Maneuver.UNKNOWN_ANGLE || !directionSignCompatible(expected, rel)) return -1.0;
        double diff = VehiclePose.angularDiffDeg(rel, expected);
        if (diff > 70.0) return -1.0;
        return guide != ClusterIcon.NONE && !ClusterIcon.guideCompatible(icon, guide) ? -1.0 : diff / 30.0;
    }

    /** The phone lists three maneuvers at a time. The third one weighs less: its place depends on the second one's. */
    private static final double THIRD_MAX_COST = 2.0, THIRD_BONUS = 1.0;

    private static boolean usableNext(Maneuver next, int icon) {
        return next != null && next.distanceMeters >= NEXT_MIN_M && next.distanceMeters <= NEXT_MAX_M
                && !isRoundaboutManeuver(next, icon) && expectedTurnAngle(next, icon) != Maneuver.UNKNOWN_ANGLE;
    }

    private NextFit nextFit(RoadGraphSource active, int exitEdge, Maneuver next, int nextIcon) {
        String key = exitEdge + "|" + next.component + "|" + next.index + "|" + nextIcon + "|" + next.distanceMeters
                + "|" + next.afterRoad + (next.next == null ? "" : "|" + next.next.index + "|" + next.next.distanceMeters);
        synchronized (nextFits) {
            NextFit known = nextFits.get(key);
            if (known != null) return known;
        }
        NextFit best = NEXT_MISSING;
        int thirdIcon = next.next == null ? 0 : ClusterIcon.of(next.next);
        boolean then = usableNext(next.next, thirdIcon);
        RoadGraphSource.EdgeMatch start = active.edgeStart(exitEdge);
        java.util.Set<String> named = SignNames.parts(next.afterRoad);
        double gap = next.distanceMeters, tolerance = Math.max(40.0, gap * 0.10), after = gap - tolerance - 1.1;
        for (int k = 0; start != null && k < NEXT_MAX_NODES; k++) {
            RoadGraphSource.NodeSpokes node = active.walkToNextJunction(start, after, gap + tolerance, next.afterRoad);
            if (node == null || node.roundabout || node.outgoingBearingsDeg == null
                    || node.walkedDistanceM > gap + tolerance || node.walkedDistanceM <= after + 1.0) break;
            after = node.walkedDistanceM;
            if (node.outgoingBearingsDeg.length < 2) continue;
            int[] rel = relativeAngles(node);
            int[] guides = guideIcons(active, node, start);
            double err = Math.abs(node.walkedDistanceM - gap);
            for (int i = 0; i < rel.length; i++) {
                double angle = exitCost(next, nextIcon, rel[i], guides[i]);
                if (angle < 0.0) continue;
                double cost = err / 15.0 + angle
                        + signCost(active, node, start, i, named);
                if (then && i < node.outgoingEdgeIds.length && cost < best.cost + THIRD_BONUS) {
                    NextFit third = nextFit(active, node.outgoingEdgeIds[i], next.next, thirdIcon);
                    cost += third == NEXT_MISSING && Math.abs(expectedTurnAngle(next.next, thirdIcon)) < 25 ? 0.0
                            : Math.min(THIRD_MAX_COST, third.cost * NEXT_WEIGHT) - THIRD_BONUS;
                }
                if (cost < best.cost) best = new NextFit(cost, err);
            }
        }
        synchronized (nextFits) { nextFits.put(key, best); }
        return best;
    }

    /** The one exit whose continuation carries the phone's next maneuver at its distance, or null. */
    private MatchResult matchByNext(RoadGraphSource active, List<RoadGraphSource.EdgeMatch> hits, Maneuver maneuver,
                                    int icon, long distanceMeters) {
        Maneuver next = maneuver == null ? null : maneuver.next;
        if (next == null || next.distanceMeters < NEXT_MIN_M || next.distanceMeters > NEXT_MAX_M
                || isRoundaboutManeuver(maneuver, icon)) return null;
        int nextIcon = ClusterIcon.of(next);
        if (isRoundaboutManeuver(next, nextIcon)
                || expectedTurnAngle(next, nextIcon) == Maneuver.UNKNOWN_ANGLE
                || expectedTurnAngle(maneuver, icon) == Maneuver.UNKNOWN_ANGLE) return null;
        double target = distanceMeters, window = Math.max(55.0, target * 0.30);
        double nearestXte = hits.get(0).crossTrackErrorM;
        double bestCost = Double.MAX_VALUE, otherCost = Double.MAX_VALUE;
        int bestExit = -1, bestIdx = -1, bestAlt = 0;
        int[] bestRel = null;
        NextFit bestFit = null;
        RoadGraphSource.NodeSpokes bestNode = null;
        for (int h = 0; h < hits.size(); h++) {
            RoadGraphSource.EdgeMatch hit = hits.get(h);
            if (hit == null || hit.confidence < 0.45f || hit.crossTrackErrorM > MAX_SNAP_DIST_M
                    || hit.crossTrackErrorM > nearestXte + ALT_SNAP_EXTRA_XTE_M) continue;
            double after = target - window - 1.1;
            for (int k = 0; k < NEXT_MAX_NODES; k++) {
                RoadGraphSource.NodeSpokes node = active.walkToNextJunction(hit, after, target + window, null);
                if (node == null || node.roundabout || node.outgoingBearingsDeg == null || node.outgoingEdgeIds == null
                        || node.walkedDistanceM > target + window || node.walkedDistanceM <= after + 1.0) break;
                after = node.walkedDistanceM;
                if (node.outgoingBearingsDeg.length < 2) continue;
                int[] rel = relativeAngles(node);
                int[] guides = guideIcons(active, node, hit);
                for (int i = 0; i < rel.length && i < node.outgoingEdgeIds.length; i++) {
                    double angle = exitCost(maneuver, icon, rel[i], guides[i]);
                    if (angle < 0.0) continue;
                    int exit = node.outgoingEdgeIds[i];
                    NextFit fit = nextFit(active, exit, next, nextIcon);
                    double cost = Math.abs(node.walkedDistanceM - target) / 15.0 + angle
                            + (hit.crossTrackErrorM - nearestXte) / 4.0 + fit.cost;
                    if (cost < bestCost) {
                        if (exit != bestExit) otherCost = bestCost;
                        bestCost = cost;
                        bestExit = exit;
                        bestIdx = i;
                        bestAlt = h;
                        bestRel = rel;
                        bestFit = fit;
                        bestNode = node;
                    } else if (exit != bestExit && cost < otherCost) {
                        otherCost = cost;
                    }
                }
            }
        }
        if (bestNode == null || !(bestFit.errM <= NEXT_MAX_ERR_M) || otherCost - bestCost < NEXT_MIN_MARGIN) return null;
        double err = Math.abs(bestNode.walkedDistanceM - target);
        if (err > NEXT_MAX_FIRST_ERR_M) return null;
        return confirmed(active, hits.get(bestAlt), bestNode, bestRel, bestIdx,
                pickGradeIcon(bestNode, icon, bestIdx, bestRel, err), err, icon, bestAlt, true, true, "");
    }

    /** Largest |junction walk - phone distance| for which a map guide code may replace the phone icon
     * (CoreService.acceptedGuideIcon). Car logs 12-17..12-22: seven correct applications 2-23 m apart, one
     * underpass code of a junction 103 m short of the phone's fork. */
    public static final double GUIDE_MAX_DIST_ERR_M = 60.0;

    public static boolean guideAligned(double distanceErrorM) {
        return distanceErrorM >= 0.0 && distanceErrorM <= GUIDE_MAX_DIST_ERR_M;
    }

    private MatchResult matchEdge(
            RoadGraphSource active,
            RoadGraphSource.EdgeMatch snapped,
            Maneuver maneuver,
            int effectiveIcon,
            long distanceMeters,
            int altIndex) {
        double targetDist = distanceMeters;
        double tolerance = Math.max(45.0, targetDist * 0.25);
        String afterRoad = maneuver != null ? usableRoadName(maneuver.afterRoad) : null;

        RoadGraphSource.NodeSpokes spokes = active.walkToJunction(snapped, targetDist, tolerance, afterRoad);
        if (spokes == null || spokes.outgoingBearingsDeg == null || spokes.outgoingBearingsDeg.length == 0) {
            return MatchResult.fail("junction_miss:e=" + snapped.edgeId);
        }

        boolean phoneRotary = isRoundaboutManeuver(maneuver, effectiveIcon);
        if (spokes.roundabout != phoneRotary) {
            return MatchResult.fail("rotary_mismatch:map=" + (spokes.roundabout ? 1 : 0)
                    + ",phone=" + (phoneRotary ? 1 : 0));
        }

        double maxDistErr = Math.max(55.0, targetDist * 0.30);
        if (Math.abs(spokes.walkedDistanceM - targetDist) > maxDistErr) {
            return MatchResult.fail("stale_dist_mismatch:walk=" + Math.round(spokes.walkedDistanceM)
                    + ",target=" + Math.round(targetDist));
        }

        int n = spokes.outgoingBearingsDeg.length;
        int expectedAngle = expectedTurnAngle(maneuver, effectiveIcon);
        if (!spokes.roundabout && n < 2
                && expectedAngle != Maneuver.UNKNOWN_ANGLE && Math.abs(expectedAngle) >= 25) {
            return MatchResult.fail("stale_no_branch:n=" + n);
        }

        // The first branching node inside the window is not always the maneuver's node: a side street a block
        // earlier, or a small connector or one-way inbound link with no spoke on the phone's turn side, can come
        // first.  Look at up to two more branching nodes inside the distance error limit and keep the one whose
        // exit fits the phone's turn and whose distance is closest to the phone's (a later node has to be at
        // least 10 m closer to replace an earlier one, so equal-looking nodes do not flip).  Car log 2026-12-10:
        // node 1515 (no right branch) sat 66 m before node 202 (the right turn, 11 m from the phone distance),
        // and node 495 was accepted 55 m before the node 115 the phone meant.
        RoadGraphSource.NodeSpokes pick = null;
        int[] pickRel = null;
        int chosenIdx = -1;
        int roadFeature = ClusterIcon.NONE;
        double pickErr = Double.MAX_VALUE;
        RoadGraphSource.NodeSpokes nearest = spokes;
        double nearestErr = Double.MAX_VALUE;
        RoadGraphSource.NodeSpokes cur = spokes;
        for (int cand = 0; cur != null && cand < 3; cand++) {
            int[] rel = relativeAngles(cur);
            int[] guides = guideIcons(active, cur, snapped);
            int idx = phoneGuideSpoke(guides, effectiveIcon);
            if (idx < 0) idx = pickExitSpoke(cur, rel, maneuver, effectiveIcon, uturnSpokes(guides, maneuver, effectiveIcon));
            double err = Math.abs(cur.walkedDistanceM - targetDist);
            if (err < nearestErr) {
                nearest = cur;
                nearestErr = err;
            }
            if (idx >= 0) {
                int grade = pickGradeIcon(cur, effectiveIcon, idx, rel, err);
                // A closer, verified grade transition is stronger evidence than
                // the usual 10 m margin between two ordinary junctions.
                boolean strongerGrade = grade != ClusterIcon.NONE && roadFeature == ClusterIcon.NONE
                        && err < pickErr;
                if (pick == null || strongerGrade || err + 10.0 < pickErr) {
                    pick = cur;
                    pickRel = rel;
                    chosenIdx = idx;
                    pickErr = err;
                    roadFeature = grade;
                }
            }
            if (cur.roundabout) break;
            RoadGraphSource.NodeSpokes next = active.walkToNextJunction(
                    snapped, cur.walkedDistanceM, targetDist + maxDistErr, afterRoad);
            if (next == null || next.nodeId == cur.nodeId || next.roundabout
                    || next.outgoingBearingsDeg == null || next.outgoingBearingsDeg.length < 2
                    || next.walkedDistanceM <= cur.walkedDistanceM + 1.0
                    || Math.abs(next.walkedDistanceM - targetDist) > maxDistErr) {
                break;
            }
            cur = next;
        }
        if (chosenIdx < 0) {
            return MatchResult.fail("exit_contradiction:n=" + nearest.nodeId);
        }
        if (!pick.roundabout && expectedAngle != Maneuver.UNKNOWN_ANGLE && Math.abs(expectedAngle) < 25
                && pickErr > STRAIGHT_MAX_ERR_M) {
            return MatchResult.fail("straight_far:n=" + pick.nodeId + ",err=" + Math.round(pickErr));
        }
        if (pick.roundabout) pickRel = drawnAngles(pickRel, chosenIdx, expectedAngle, true);
        return confirmed(active, snapped, pick, pickRel, chosenIdx, roadFeature, pickErr, effectiveIcon, altIndex, false, true, "");
    }

    private static MatchResult confirmed(
            RoadGraphSource active,
            RoadGraphSource.EdgeMatch snapped,
            RoadGraphSource.NodeSpokes spokes,
            int[] relAngles,
            int chosenIdx,
            int roadFeature,
            double pickErr,
            int effectiveIcon,
            int altIndex,
            boolean routeConfirmed,
            boolean placed,
            String note) {
        int n = spokes.outgoingBearingsDeg.length;

        int mainRel = relAngles[chosenIdx];
        byte[] lanes = null;
        RoadGraphSource.EdgeMatch approach = spokes.approachEdge != null ? spokes.approachEdge : snapped;
        if (placed && approach.laneCount >= 1 && approach.laneCount <= 8 && approach.laneAngles != null) {
            lanes = buildMapLanes(approach, snapped, mainRel, effectiveIcon);
        }

        String snappedName = snapped.roadName != null && !snapped.roadName.isEmpty()
                ? snapped.roadName
                : (approach.roadName != null ? approach.roadName : "");
        String exitName = (placed && spokes.outgoingRoadNames != null && chosenIdx < spokes.outgoingRoadNames.length
                && spokes.outgoingRoadNames[chosenIdx] != null)
                ? spokes.outgoingRoadNames[chosenIdx] : "";
        int exitEdge = spokes.outgoingEdgeIds != null && chosenIdx < spokes.outgoingEdgeIds.length
                ? spokes.outgoingEdgeIds[chosenIdx] : -1;
        int guideValue = exitEdge >= 0 ? active.guideCode(approach.edgeId, exitEdge) : HafGuideCodes.NO_DATA;
        int[] drawn = spokes.roundabout ? relAngles : StockTurn.correctedAngles(relAngles, chosenIdx,
                drawnIcon(effectiveIcon, HafGuideCodes.clusterIcon(guideValue), pickErr));
        int mask = StockTurn.maskFromAnglesAndMain(drawn, drawn[chosenIdx]);
        int dirType = StockTurn.directionFromAngle(drawn[chosenIdx]);
        boolean exitTun = spokes.outgoingLinkAttrs != null
                && chosenIdx < spokes.outgoingLinkAttrs.length
                && (spokes.outgoingLinkAttrs[chosenIdx] & RoadGraphSource.ATTR_TUNNEL) != 0;
        String diag = "node=" + spokes.nodeId
                + ",walk=" + Math.round(spokes.walkedDistanceM)
                + ",xte=" + Math.round(snapped.crossTrackErrorM)
                + ",spokes=" + n
                + ",mainRel=" + mainRel
                + ",mask=0x" + Integer.toHexString(mask) + ",dir=" + dirType
                + (spokes.roundabout ? ",rot=1" : "")
                + (exitTun ? ",tun=1" : "")
                + (roadFeature != ClusterIcon.NONE ? ",roadIcon=0x" + Integer.toHexString(roadFeature) : "")
                + (lanes != null ? ",mapLanes=" + approach.laneCount : "")
                + (altIndex > 0 ? ",alt=" + altIndex : "")
                + (routeConfirmed ? ",next=1" : "") + note
                + (guideValue >= 0 ? ",rg=0x" + Integer.toHexString(guideValue)
                        : guideValue == HafGuideCodes.NO_RECORD ? ",rg=none" : "");
        String exitLabel = exitName.trim();
        String label = !placed ? "" : exitTun && exitLabel.length() > 2 && exitLabel.endsWith("터널")
                ? exitLabel : approach.intersectionName;
        return new MatchResult(true, mask, mainRel, dirType, lanes, diag, snappedName, exitName,
                label, spokes.roundabout, exitTun, roadFeature, pickErr,
                placed && spokes.outgoingEdgeIds != null
                        && chosenIdx < spokes.outgoingEdgeIds.length
                        ? new RoadGraphSource.RouteStep(active, snapped, approach.edgeId,
                                spokes.outgoingEdgeIds[chosenIdx], spokes.roundabout) : null,
                guideValue, routeConfirmed);
    }

    private static int pickGradeIcon(RoadGraphSource.NodeSpokes spokes, int icon, int chosen,
                                     int[] angles, double distanceError) {
        int[] attrs = spokes.outgoingLinkAttrs;
        if (spokes.roundabout || attrs == null || attrs.length != angles.length || spokes.approachEdge == null
                || distanceError > 25.0 || spokes.approachEdge.crossTrackErrorM > 12.0) return ClusterIcon.NONE;
        // Only generic straight/slight/fork guidance can acquire a map road feature.
        int expected = expectedTurnAngle(null, icon);
        if (!(ClusterIcon.tunnelEntranceIcon(icon) || icon == AaNavigationParser.FORK_LEFT
                || icon == AaNavigationParser.FORK_RIGHT)
                || expected == Maneuver.UNKNOWN_ANGLE) return ClusterIcon.NONE;
        int main = angles[chosen];
        double angleError = VehiclePose.angularDiffDeg(main, expected);
        if (Math.abs(main) > 65 || angleError > 30.0
                || (expected > 0 && main < 12) || (expected < 0 && main > -12)) return ClusterIcon.NONE;
        for (int i = 0; i < angles.length; i++) {
            if (i != chosen && VehiclePose.angularDiffDeg(angles[i], expected) < angleError + 12) {
                return ClusterIcon.NONE;
            }
        }
        final int gradeMask = RoadGraphSource.ATTR_OVERPASS | RoadGraphSource.ATTR_UNDERPASS;
        final int featureMask = gradeMask | RoadGraphSource.ATTR_TUNNEL;
        if ((spokes.approachEdge.linkAttrs & featureMask) != 0) return ClusterIcon.NONE;
        int feature = attrs[chosen] & featureMask;
        if (feature == RoadGraphSource.ATTR_UNDERPASS) {
            return main >= 12 ? ClusterIcon.UNDERPASS_ENTRY_R : ClusterIcon.UNDERPASS_ENTRY_LC;
        }
        if (feature == RoadGraphSource.ATTR_OVERPASS) {
            return main >= 12 ? ClusterIcon.OVERPASS_ENTRY_R : ClusterIcon.OVERPASS_ENTRY_LC;
        }
        if (feature != 0 || angles.length < 2) return ClusterIcon.NONE;
        int gradeIdx = -1;
        int gradeAttr = 0;
        for (int i = 0; i < angles.length; i++) {
            if (i == chosen) continue;
            int attr = attrs[i] & featureMask;
            if (attr != RoadGraphSource.ATTR_UNDERPASS && attr != RoadGraphSource.ATTR_OVERPASS) continue;
            int sep = angles[i] - main;
            if (Math.abs(angles[i]) > 65 || Math.abs(sep) < 12) continue;
            if (gradeIdx >= 0) return ClusterIcon.NONE;
            gradeIdx = i;
            gradeAttr = attr;
        }
        if (gradeIdx < 0) return ClusterIcon.NONE;
        int separation = angles[gradeIdx] - main;
        if (gradeAttr == RoadGraphSource.ATTR_UNDERPASS) {
            return separation > 0 ? ClusterIcon.UNDERPASS_SIDE_L : ClusterIcon.UNDERPASS_SIDE_R;
        }
        return separation > 0 ? ClusterIcon.OVERPASS_SIDE_L : ClusterIcon.OVERPASS_SIDE_R;
    }

    /** Name shown with a turn. The phone's own signpost text ("신천동, 광명", "OO 방면") is what the driver reads on the
     * road, so it wins; the map's intersection name is only used when the phone gave nothing or only a bare
     * maneuver word. With stock matching off the phone text is passed through unchanged. */
    public static String displayLabel(String phoneLabel, String stockLabel, boolean stockEnabled) {
        if (!stockEnabled) return phoneLabel == null ? "" : phoneLabel;
        String phone = phoneLabel == null ? "" : phoneLabel.trim();
        boolean bare = phone.isEmpty() || phone.equals("직진") || phone.equals("좌회전")
                || phone.equals("우회전") || phone.equals("유턴");
        if (!bare) return phoneLabel;
        return stockLabel == null ? "" : stockLabel;
    }

    private static String usableRoadName(String text) {
        if (text == null) return null;
        String name = text.trim();
        return name.endsWith("방면") || name.endsWith("방향") ? null : name;
    }

    private RoadGraphSource activeSource() {
        for (int i = 0; i < sources.length; i++) {
            if (sources[i] != null && sources[i].isAvailable()) return sources[i];
        }
        return null;
    }

    private static boolean isRoundaboutManeuver(Maneuver m, int icon) {
        if ((icon >= 0x60 && icon <= 0x6b) || (icon >= 0xc0 && icon <= 0xcb)) return true;
        return m != null && (m.junctionType == 1 || m.type == 6 || m.type == 7
                || m.type == 18 || m.type == 19 || (m.type >= 28 && m.type <= 46));
    }

    private static boolean directionSignCompatible(int expectedAngle, int candidateRel) {
        if (expectedAngle == Maneuver.UNKNOWN_ANGLE) return true;
        if (Math.abs(expectedAngle) >= 160) return Math.abs(candidateRel) >= 130;
        if (expectedAngle >= 25 && expectedAngle <= 155) return candidateRel > -10;
        if (expectedAngle <= -25 && expectedAngle >= -155) return candidateRel < 10;
        return true;
    }

    private static int[] relativeAngles(RoadGraphSource.NodeSpokes spokes) {
        int[] rel = new int[spokes.outgoingBearingsDeg.length];
        for (int i = 0; i < rel.length; i++) {
            rel[i] = VehiclePose.signedRelativeDeg(spokes.outgoingBearingsDeg[i], spokes.incomingHeadingDeg);
        }
        return rel;
    }

    /** Stock cluster code the map stores for each exit of this junction, ClusterIcon.NONE where it has none. */
    private static int[] guideIcons(RoadGraphSource active, RoadGraphSource.NodeSpokes spokes,
                                    RoadGraphSource.EdgeMatch snapped) {
        int[] icons = new int[spokes.outgoingBearingsDeg.length];
        java.util.Arrays.fill(icons, ClusterIcon.NONE);
        if (spokes.outgoingEdgeIds == null || spokes.roundabout) return icons;
        int approach = (spokes.approachEdge != null ? spokes.approachEdge : snapped).edgeId;
        for (int i = 0; i < icons.length && i < spokes.outgoingEdgeIds.length; i++) {
            icons[i] = HafGuideCodes.clusterIcon(active.guideCode(approach, spokes.outgoingEdgeIds[i]));
        }
        return icons;
    }

    /** The only exit whose map code is exactly the over/underpass icon the phone named, or -1. The entry and the side
     * road leave the node almost straight, so the angle cannot tell them apart (car log 2026-12-23 11:56:50). */
    private static int phoneGuideSpoke(int[] guides, int icon) {
        if (icon < ClusterIcon.OVERPASS_SIDE_R || icon > ClusterIcon.UNDERPASS_ENTRY_LC) return -1;
        int found = -1;
        for (int i = 0; i < guides.length; i++) {
            if (guides[i] != icon) continue;
            if (found >= 0) return -1;
            found = i;
        }
        return found;
    }

    /** Exits the map marks as a U-turn (a U-turn lane leaving before the junction can sit at -68 degrees). They
     * are not the exit of a phone turn that is not a U-turn (car log 2026-12-23 11:57:24). */
    private static boolean[] uturnSpokes(int[] guides, Maneuver maneuver, int icon) {
        boolean[] skip = new boolean[guides.length];
        if (ClusterIcon.isUturn(icon) || (maneuver != null && maneuver.type == 4)) return skip;
        for (int i = 0; i < guides.length; i++) skip[i] = ClusterIcon.isUturn(guides[i]);
        return skip;
    }

    private int pickExitSpoke(
            RoadGraphSource.NodeSpokes spokes,
            int[] relAngles,
            Maneuver maneuver,
            int effectiveIcon,
            boolean[] skip) {
        int n = relAngles.length;
        int expectedAngle = expectedTurnAngle(maneuver, effectiveIcon);
        String afterNorm = CompactMapPackReader.normalizeRoad(maneuver != null ? usableRoadName(maneuver.afterRoad) : null);

        // First try afterRoad match within plausible angular window (<= 60 deg & compatible side).
        if (!afterNorm.isEmpty()) {
            int bestNameIdx = -1;
            int bestNameAngleErr = 999;
            boolean tiedName = false;
            for (int i = 0; i < n; i++) {
                if (skip[i]) continue;
                String outNorm = CompactMapPackReader.normalizeRoad(
                        spokes.outgoingRoadNames != null && i < spokes.outgoingRoadNames.length
                                ? spokes.outgoingRoadNames[i] : "");
                if (!outNorm.isEmpty() && (outNorm.equals(afterNorm) || outNorm.contains(afterNorm) || afterNorm.contains(outNorm))) {
                    if (!directionSignCompatible(expectedAngle, relAngles[i])) continue;
                    int err = expectedAngle == Maneuver.UNKNOWN_ANGLE ? 0
                            : (int) VehiclePose.angularDiffDeg(relAngles[i], expectedAngle);
                    if (err <= 60 && err < bestNameAngleErr) {
                        bestNameAngleErr = err;
                        bestNameIdx = i;
                        tiedName = false;
                    } else if (err <= 60 && err == bestNameAngleErr) {
                        tiedName = true;
                    }
                }
            }
            if (bestNameIdx >= 0 && !tiedName) return bestNameIdx;
        }

        // Next, for roundabouts with explicit exit number, walk exits in rotary travel order.
        if (spokes.roundabout && maneuver != null && maneuver.roundaboutExit >= 1 && maneuver.roundaboutExit <= n) {
            boolean cw = maneuver.drivingSide == 1;
            int[] order = new int[n];
            int[] keys = new int[n];
            for (int i = 0; i < n; i++) {
                order[i] = i;
                int a = ((relAngles[i] % 360) + 360) % 360;
                int k = cw ? ((a - 180 + 360) % 360) : ((180 - a + 360) % 360);
                keys[i] = k == 0 ? 360 : k;
            }
            for (int i = 1; i < n; i++) {
                int oi = order[i];
                int ki = keys[i];
                int j = i - 1;
                while (j >= 0 && keys[j] > ki) {
                    order[j + 1] = order[j];
                    keys[j + 1] = keys[j];
                    j--;
                }
                order[j + 1] = oi;
                keys[j + 1] = ki;
            }
            int cand = order[maneuver.roundaboutExit - 1];
            if (expectedAngle == Maneuver.UNKNOWN_ANGLE
                    || VehiclePose.angularDiffDeg(relAngles[cand], expectedAngle) <= 60.0) {
                return cand;
            }
        }

        if (expectedAngle == Maneuver.UNKNOWN_ANGLE) return n == 1 && !skip[0] ? 0 : -1;

        double maxErr = spokes.roundabout ? 55.0 : 45.0;
        int bestIdx = -1;
        double bestErr = 999.0;
        for (int i = 0; i < n; i++) {
            if (skip[i] || !directionSignCompatible(expectedAngle, relAngles[i])) continue;
            double err = VehiclePose.angularDiffDeg(relAngles[i], expectedAngle);
            if (err <= maxErr && err < bestErr) {
                bestErr = err;
                bestIdx = i;
            }
        }
        if (bestIdx >= 0) return bestIdx;
        if (spokes.roundabout) {
            // Small rings: the phone's 9 o'clock exit left at -34 degrees in the map (car log 2026-12-17 18:14, node
            // 1229: 80, -34, -165). The only exit on that side, apart from turning back, is the one.
            int only = -1;
            for (int i = 0; i < n && Math.abs(expectedAngle) >= 25 && Math.abs(expectedAngle) <= 155; i++) {
                if (skip[i] || Math.abs(relAngles[i]) < 20 || Math.abs(relAngles[i]) > 155
                        || (relAngles[i] > 0) != (expectedAngle > 0)) continue;
                if (only >= 0) return -1;
                only = i;
            }
            return only;
        }

        // Phone turn angles are coarse (a ramp often reports 90 degrees while the
        // map geometry is 35).  When exactly one branch leaves on the turn side
        // and it is within WIDE_UNIQUE_ERR_DEG of the phone angle, take it; two
        // or more candidates stay unresolved.
        int onlyIdx = -1;
        int sideCount = 0;
        for (int i = 0; i < n; i++) {
            if (skip[i] || Math.abs(relAngles[i]) < 15 || !directionSignCompatible(expectedAngle, relAngles[i])) continue;
            sideCount++;
            if (VehiclePose.angularDiffDeg(relAngles[i], expectedAngle) <= WIDE_UNIQUE_ERR_DEG) onlyIdx = i;
        }
        return sideCount == 1 ? onlyIdx : -1;
    }

    private static int expectedTurnAngle(Maneuver m, int icon) {
        if (m != null && m.exitAngle != Maneuver.UNKNOWN_ANGLE) {
            int a = m.exitAngle;
            if (a > 180 && a <= 360) a -= 360;
            return a;
        }
        if ((icon >= 0x60 && icon <= 0x6b) || (icon >= 0xc0 && icon <= 0xcb)) {
            if (icon == 0x60 || icon == 0xc1) return 0;
            int d = StockTurn.directionForIcon(icon);
            return d <= 24 ? (int) Math.round(d * 7.5) : (int) Math.round((d - 48) * 7.5);
        }
        switch (icon) {
            case 0x41: case 0xac: case ClusterIcon.IC_ENTER_C: case ClusterIcon.IC_EXIT_C:
            case ClusterIcon.OVERPASS_ENTRY_R: case ClusterIcon.OVERPASS_ENTRY_LC:
            case ClusterIcon.UNDERPASS_ENTRY_R: case ClusterIcon.UNDERPASS_ENTRY_LC:
            case ClusterIcon.OVERPASS_SIDE_L: case ClusterIcon.OVERPASS_SIDE_R:
            case ClusterIcon.UNDERPASS_SIDE_L: case ClusterIcon.UNDERPASS_SIDE_R:
                return 0;
            case 0x42: case 0x90: case AaNavigationParser.FORK_RIGHT:
            case ClusterIcon.IC_ENTER_R: case ClusterIcon.IC_EXIT_R:
                return 45;
            case 0x43:
                return 90;
            case 0x44:
                return 135;
            case 0x45:
                return -135;
            case 0x46: case ClusterIcon.UNPROTECTED_LEFT:
                return -90;
            case 0x47: case 0x91: case AaNavigationParser.FORK_LEFT:
            case ClusterIcon.IC_ENTER_L: case ClusterIcon.IC_EXIT_L:
                return -45;
            case 0x48: case 0x49:
                return 180;
            default:
                return Maneuver.UNKNOWN_ANGLE;
        }
    }

    private static byte[] buildMapLanes(
            RoadGraphSource.EdgeMatch edge,
            RoadGraphSource.EdgeMatch snapped,
            int mainRelDeg,
            int icon) {
        if (snapped == null || snapped.crossTrackErrorM > 20.0 || snapped.confidence < 0.50f) return null;
        int count = edge.laneCount;
        if (count < 1 || count > 8 || edge.laneAngles == null || edge.laneAngles.length < count) return null;
        boolean[] rec = new boolean[count];
        int populated = 0;
        int matched = 0;
        boolean needTurnArrow = Math.abs(mainRelDeg) >= 30;
        boolean sawCompatibleTurn = false;
        for (int i = 0; i < count; i++) {
            int[] angles = edge.laneAngles[i];
            if (angles == null || angles.length == 0) continue;
            populated++;
            for (int a : angles) {
                if (VehiclePose.angularDiffDeg(a, mainRelDeg) <= 35.0) {
                    rec[i] = true;
                    matched++;
                    if (needTurnArrow) {
                        if (Math.abs(mainRelDeg) >= 150) {
                            if (Math.abs(a) >= 135) sawCompatibleTurn = true;
                        } else if ((mainRelDeg > 0 && a >= 25) || (mainRelDeg < 0 && a <= -25)) {
                            sawCompatibleTurn = true;
                        }
                    }
                    break;
                }
            }
        }
        if (populated == 0 || matched == 0 || (needTurnArrow && !sawCompatibleTurn)) return null;
        byte[] frame = StockIdleLaneMerger.encodeMulti(count, edge.laneAngles, rec, icon, mainRelDeg);
        byte[] clr = LaneFrame.clear();
        if (frame.length == clr.length && java.util.Arrays.equals(frame, clr)) return null;
        return frame;
    }
}
