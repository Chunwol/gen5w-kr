package kr.gen5w.hud;

/**
 * Holds the map-matched turn frame for one maneuver so the arrow does not follow every position update.
 *
 * Car log 2026-12-17 18:15:26-38 (a phone app that sends no exit angle): the phone left turn was drawn
 * 32/0x801/270 deg for 350 m; from 34 m the matcher took nodes 1230, 1231 and 1235 of one multi-node
 * junction in turn and the arrow went 315 -> 225 -> 292.5 deg within five seconds. 18:13:36-49: a match
 * held from 99 m was replaced at 8 m by node 200 of the next roundabout. The stock navigation decides the
 * junction drawing once per guidance point; it does not redraw it per GPS fix.
 *
 * Rules, per maneuver and near/far state: the first frame that differs from the phone frame is kept until
 * the maneuver changes. A different map frame that first appears after the phone frame was already shown
 * and closer than {@link #LATE_CHANGE_M} is refused (the phone frame stays), because a junction picked that
 * late is the one the car is already inside. io thread only.
 */
public final class MapFrameLatch {
    /** Below this distance the drawn junction no longer changes from a phone frame to a map frame. */
    public static final long LATE_CHANGE_M = 60L;
    /** A held match is replaced (before LATE_CHANGE_M) only by one whose junction agrees with the phone's distance
     * by at least this much better: 12/18 17:24:26-29 alternated node 607 (walk 209 m at phone 290 m) and node 94
     * (walk 289 m) every update, and node 607 had been drawn first. */
    public static final double BETTER_MATCH_M = 40.0;
    /** A distance increase larger than this is a new guidance point with the same name and type. */
    public static final long RESET_JUMP_M = 150L;

    private String key;
    private boolean near;
    private long lastDist = -1L;
    private StockTurn.Frame held;
    private byte[] heldLanes;
    private double heldErrM = Double.NaN;
    private boolean heldOnRoute;
    private boolean baseShown;
    private byte[] lanes;

    /** Maneuver identity without the list index (an app may re-send the same turn under a new index). */
    public static String key(Maneuver m, int icon) {
        String road = m != null && m.afterRoad != null ? m.afterRoad : "";
        return (m != null ? m.component : -1) + "|" + (m != null ? m.type : -1) + "|" + icon + "|" + road;
    }

    public static boolean sameFrame(StockTurn.Frame a, StockTurn.Frame b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.displayType == b.displayType && a.sideStreet == b.sideStreet && a.directionType == b.directionType
                && a.combiSideStreet == b.combiSideStreet && a.near == b.near && a.roadFeatureIcon == b.roadFeatureIcon;
    }

    public void reset() {
        key = null;
        near = false;
        lastDist = -1L;
        held = null;
        heldLanes = null;
        heldErrM = Double.NaN;
        heldOnRoute = false;
        baseShown = false;
        lanes = null;
    }

    /**
     * @param base   the phone frame
     * @param mapped the frame after map matching for this update (equal to base when the map changed nothing)
     * @param mappedLanes lanes synthesized with that match, or null
     * @return the frame to draw; {@link #lanes()} then gives the lanes that belong to it
     */
    public StockTurn.Frame choose(String key, StockTurn.Frame base, StockTurn.Frame mapped, byte[] mappedLanes, long dist) {
        return choose(key, base, mapped, mappedLanes, dist, Double.NaN);
    }

    /** @param errM |map junction walk - phone distance| of the match behind mapped, NaN when unknown */
    public StockTurn.Frame choose(String key, StockTurn.Frame base, StockTurn.Frame mapped, byte[] mappedLanes, long dist,
                                  double errM) {
        return choose(key, base, mapped, mappedLanes, dist, errM, false);
    }

    public StockTurn.Frame choose(String key, StockTurn.Frame base, StockTurn.Frame mapped, byte[] mappedLanes, long dist,
                                  double errM, boolean onRoute) {
        return choose(key, base, mapped, mappedLanes, dist, errM, onRoute, false);
    }

    /** @param onRoute the phone's next maneuver confirmed this junction: it replaces (before LATE_CHANGE_M) a frame
     *                held without that, also with the phone frame, and is itself replaced only by another confirmed one
     *  @param pending the map has not answered for this maneuver yet: the phone frame drawn meanwhile is no decision,
     *                 so a turn first announced below LATE_CHANGE_M still gets its junction */
    public StockTurn.Frame choose(String key, StockTurn.Frame base, StockTurn.Frame mapped, byte[] mappedLanes, long dist,
                                  double errM, boolean onRoute, boolean pending) {
        if (base == null) { reset(); lanes = mappedLanes; return mapped; }
        if (this.key == null || !this.key.equals(key) || near != base.near
                || (lastDist >= 0L && dist >= 0L && dist > lastDist + RESET_JUMP_M)) {
            reset();
            this.key = key;
            near = base.near;
        }
        if (dist >= 0L) lastDist = dist;
        if (held != null && onRoute && !heldOnRoute && dist >= LATE_CHANGE_M) {
            held = null;
            heldLanes = null;
            heldErrM = Double.NaN;
        }
        if (held != null) {
            boolean better = mapped != null && !sameFrame(mapped, held) && !sameFrame(mapped, base)
                    && dist >= LATE_CHANGE_M && !Double.isNaN(errM) && !Double.isNaN(heldErrM)
                    && errM + BETTER_MATCH_M <= heldErrM && (onRoute || !heldOnRoute);
            if (!better) {
                lanes = heldLanes;
                return held;
            }
        }
        if (pending) {
            lanes = null;
            return base;
        }
        if (mapped == null || sameFrame(mapped, base)) {
            baseShown = true;
            lanes = mappedLanes;
            return base;
        }
        if (baseShown && dist >= 0L && dist < LATE_CHANGE_M) {
            lanes = null;
            return base;
        }
        held = mapped;
        heldLanes = mappedLanes;
        heldErrM = errM;
        heldOnRoute = onRoute;
        lanes = mappedLanes;
        return mapped;
    }

    public byte[] lanes() { return lanes; }
}
