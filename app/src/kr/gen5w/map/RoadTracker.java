package kr.gen5w.map;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which road the car is on, remembered from one fix to the next. The nearest road alone is wrong beside an
 * underpass: car 2026-12-27 10:49 drove the 4-lane underpass of Jungang-daero while the surface lane 12 m away was
 * nearer, so the HUD showed that lane's speed bump at 80 km/h; at 10:57 a right-turn lane won for four seconds.
 *
 * Every road near the fix is a candidate. It costs how badly the fixes fit it (averaged over the last 100 m, because
 * a GPS error lasts) plus how it was reached: along connected roads for about the distance driven, by the exit the
 * phone names, and straight on where the phone names none. Changing to a road that is not connected costs most.
 * No I/O of its own, one instance per caller thread.
 */
public final class RoadTracker {
    static final double RADIUS_M = 35.0, HEADING_DEG = 45.0;
    static final double OFFSET_SIGMA_M = 6.0, HEADING_SIGMA_DEG = 15.0, STEP_SIGMA_M = 15.0;
    /** Fixes count as this many independent ones however long the car drives beside another road. */
    static final double FIT_WEIGHT = 3.0, FIT_MEMORY_M = 100.0;
    static final double WRONG_EXIT_COST = 4.0, NOT_STRAIGHT_COST = 2.0, JUMP_COST = 6.0, MAX_COST = 14.0;
    /** Against the road the phone's next turn was matched from; counts now only, never remembered. */
    static final double OFF_ROUTE_COST = 2.0;
    /** One cost unit for every so many metres before the start or past the end of a road. */
    static final double BEYOND_M = 4.0, BEYOND_MAX_COST = 5.0;
    static final double MAX_STEP_M = 400.0, STEP_SLACK_M = 40.0;
    /** Longest time without a fix (tunnel); a car that stood at a red light is still where it was. */
    static final long MAX_GAP_MS = 20000L;
    static final double STOOD_M = 30.0;
    static final double NEAR_SAME_M = 30.0;
    /** The phone's last turn counts for this much driving after it was named last. */
    static final double TURN_KEEP_M = 300.0;

    /** The road taken for the car's and how sure that is (0..1). */
    public static final class Fix {
        public final RoadGraphSource.EdgeMatch road;
        public final double sure;

        /** A road known from elsewhere (the stock engine): no other one is possible. */
        public static Fix known(RoadGraphSource.EdgeMatch road) {
            return new Fix(road, 1.0, new RoadGraphSource.EdgeMatch[] {road}, new double[] {1.0});
        }

        /** Every road still possible, {@link #road} first, and the share of each; the shares add up to 1. */
        final RoadGraphSource.EdgeMatch[] roads;
        final double[] shares;
        Fix(RoadGraphSource.EdgeMatch road, double sure, RoadGraphSource.EdgeMatch[] roads, double[] shares) {
            this.road = road; this.sure = sure; this.roads = roads; this.shares = shares;
        }
    }

    /** A directed road the car could be on. */
    static final class Road {
        final long key;
        final RoadGraphSource.EdgeMatch match;
        /** Length; signed distance right of the map line, and the usual one for this kind of road. */
        final double lengthM, rightM, usualM;
        double fit, reach;
        /** What speaks against it at this fix only: the car lies past its end, or the phone's turn starts elsewhere. */
        double now;
        Road(long key, RoadGraphSource.EdgeMatch match, double lengthM, double rightM, double beyondM, double usualM) {
            this.key = key; this.match = match; this.lengthM = lengthM; this.rightM = rightM; this.usualM = usualM;
            this.now = Math.min(BEYOND_MAX_COST, beyondM / BEYOND_M);
        }
        double cost() { return FIT_WEIGHT * fit + reach + now; }
        double fromStartM() { return lengthM - match.distanceToNodeToM; }
    }

    private List<Road> roads = new ArrayList<Road>();
    private VehiclePose last;
    private long lastMs;
    /** The phone's last turn found on the map. The phone names its next turn as soon as the car is at this one. */
    private RoadGraphSource.RouteStep turn;
    private double turnM;

    public void reset() { roads = new ArrayList<Road>(); last = null; turn = null; }

    /**
     * @param route the phone's next turn on the map, or null
     * @param passThroughM distance to the phone's next turn less a margin; junctions nearer than this have no turn
     */
    public Fix update(HafMapReader map, VehiclePose pose, long nowMs, RoadGraphSource.RouteStep route, double passThroughM) {
        if (map == null || !map.isAvailable() || pose == null || !pose.isValidCoordinate() || !pose.hasBearing()) {
            reset();
            return null;
        }
        List<Road> now = map.roadsNear(pose, RADIUS_M, HEADING_DEG);
        double moved = last == null ? 0.0 : metres(last, pose);
        boolean known = last != null && !roads.isEmpty() && nowMs >= lastMs && moved <= MAX_STEP_M
                && (nowMs - lastMs <= MAX_GAP_MS || moved <= STOOD_M);
        turnM += moved;
        RoadGraphSource.RouteStep before = known && turn != null && turnM <= TURN_KEEP_M
                && (route == null || route.approachEdgeId != turn.approachEdgeId) ? turn : null;
        if (route != null) { turn = route; turnM = 0.0; }
        last = pose;
        lastMs = nowMs;
        if (now.isEmpty()) { roads = now; return null; }
        for (Road r : now) {
            r.fit = misfit(r, pose);
            if (route != null && route.source == map && route.start != null && r.match.edgeId != route.start.edgeId) r.now += OFF_ROUTE_COST;
        }
        if (known) {
            double[] fit = new double[now.size()], reach = new double[now.size()];
            java.util.Arrays.fill(reach, Double.MAX_VALUE);
            double fresh = Math.min(1.0, Math.max(0.02, moved / FIT_MEMORY_M));
            for (Road r : roads) {
                Map<Long, double[]> ahead = new HashMap<Long, double[]>();
                map.reach(r.key, r.match.distanceToNodeToM, moved + STEP_SLACK_M, route, before, passThroughM, WRONG_EXIT_COST, NOT_STRAIGHT_COST, ahead);
                for (int i = 0; i < reach.length; i++) {
                    double[] to = ahead.get(now.get(i).key);
                    if (to == null) continue;
                    double driven = to[0] + now.get(i).fromStartM();
                    if (driven < -STEP_SLACK_M) continue;
                    double c = r.reach + to[1] + Math.min(4.0, Math.max(0.0, Math.abs(driven - moved) - 8.0) / STEP_SIGMA_M);
                    double f = r.fit + (now.get(i).fit - r.fit) * fresh;
                    if (reach[i] == Double.MAX_VALUE || FIT_WEIGHT * f + c < FIT_WEIGHT * fit[i] + reach[i]) { reach[i] = c; fit[i] = f; }
                }
            }
            double best = Double.MAX_VALUE;
            for (Road r : roads) best = Math.min(best, r.reach);
            for (int i = 0; i < reach.length; i++) {
                Road r = now.get(i);
                double jump = best + JUMP_COST;
                if (reach[i] == Double.MAX_VALUE || FIT_WEIGHT * r.fit + jump < FIT_WEIGHT * fit[i] + reach[i]) r.reach = jump;
                else { r.reach = reach[i]; r.fit = fit[i]; }
            }
        }
        double base = Double.MAX_VALUE;
        Road top = null;
        for (Road r : now) {
            base = Math.min(base, r.reach);
            if (top == null || r.cost() < top.cost()) top = r;
        }
        List<Road> kept = new ArrayList<Road>(now.size());
        double all = 0.0, same = 0.0;
        double lowest = top.cost();
        Map<Long, double[]> beyond = new HashMap<Long, double[]>();
        map.reach(top.key, top.match.distanceToNodeToM, NEAR_SAME_M, null, null, 0.0, 0.0, 0.0, beyond);
        for (Road r : now) {
            double over = r.cost() - lowest;
            r.reach -= base;
            if (over > MAX_COST) continue;
            kept.add(r);
            double weight = Math.exp(-over);
            all += weight;
            if (r == top || samePlace(map, top, r, beyond)) same += weight;
        }
        roads = kept;
        RoadGraphSource.EdgeMatch[] each = new RoadGraphSource.EdgeMatch[kept.size()];
        double[] shares = new double[each.length];
        int at = 1;
        for (Road r : kept) {
            int i = r == top ? 0 : at++;
            each[i] = r.match;
            shares[i] = Math.exp(lowest - (r.cost() + base)) / all;
        }
        return new Fix(top.match, same / all, each, shares);
    }

    /** The same road a few metres on or back, not a parallel one: the car is only near the node between the links. */
    private static boolean samePlace(HafMapReader map, Road top, Road r, Map<Long, double[]> beyond) {
        if (onlyNext(beyond, r)) return true;
        Map<Long, double[]> back = new HashMap<Long, double[]>();
        map.reach(r.key, r.match.distanceToNodeToM, NEAR_SAME_M, null, null, 0.0, 0.0, 0.0, back);
        return onlyNext(back, top);
    }

    /** Reached within a few metres and without a branch on the way. */
    private static boolean onlyNext(Map<Long, double[]> ahead, Road r) {
        double[] to = ahead.get(r.key);
        return to != null && to[2] == 0.0 && to[0] + r.fromStartM() <= NEAR_SAME_M;
    }

    private static double misfit(Road r, VehiclePose pose) {
        double off = (r.rightM - r.usualM) / OFFSET_SIGMA_M;
        double turn = VehiclePose.angularDiffDeg(pose.bearingDeg, r.match.headingDeg) / HEADING_SIGMA_DEG;
        return 0.5 * (off * off + turn * turn);
    }

    /**
     * The map line of a two-way road is its middle, and the car keeps right of it: 6 m on roads of four lanes and
     * more (median of 360 fixes of the 12-04..12-23 drives), 2 m on three lanes. One-way roads are drawn where they are.
     */
    static double usualOffset(boolean twoWay, int lanes) {
        return !twoWay ? 0.0 : lanes >= 4 ? 6.0 : lanes == 3 ? 2.0 : 0.0;
    }

    private static double metres(VehiclePose a, VehiclePose b) {
        double x = (b.lonDeg - a.lonDeg) * 111320.0 * Math.cos(Math.toRadians(a.latDeg)), y = (b.latDeg - a.latDeg) * 111132.0;
        return Math.sqrt(x * x + y * y);
    }
}
