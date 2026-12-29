package kr.gen5w.hud;

/**
 * Section speed enforcement (구간단속) on the HUD: the section limit is shown from the passed start until its end.
 * A section start (TP grp 0, type 1, sub 2) pairs with the end record whose id is start id + 1
 * (IsPairingCameraSecID 0x29c9100; all 561 starts in the 2026.07 map have it); stock shows the end item for the whole
 * section with the spot-camera values speedInfoType 1, alert 1, limit L (.build/task153-section-speed.md).
 *
 * overSpeedAlarm follows the stock rule that covers both checks (SpeedCheckType 2 and the not-started branch of
 * CAlertCamera::UpdateInternalData): current speed &gt; L, or, from 50 m after the start, average speed since the
 * start &gt; L. The average is distance over time, stops included. The V039 HUD seen so far draws the same red
 * limit sign either way; the flag is sent for clusters that use it (user request 2026-12-16). The section closes when its end is passed, when the car leaves the section's
 * road (another road name for {@link #LEAVE_TICKS} ticks), or after 30 km without its end.
 *
 * Pure state machine fed once per camera tick; no I/O.
 */
public final class SectionSpeed {
    /** A passed camera is one last seen this close that is no longer the nearest ahead. */
    public static final double PASS_DISTANCE_M = 60.0;
    public static final double MAX_SECTION_M = 30000.0;
    public static final int LEAVE_TICKS = 5;
    private static final int NONE = Integer.MIN_VALUE;

    private boolean active;
    private int endId = NONE, limit, offRoad;
    private String road = "";
    private double sinceStartM;
    private long sinceStartMs;
    /** The average is valid from this far after the start (stock: about 50 m). */
    public static final double AVERAGE_FROM_M = 50.0;
    private int lastId = NONE, lastGrp, lastType, lastSub, lastLimit;
    private double lastDistM;
    private String lastRoad = "";

    /**
     * @param id nearest camera ahead or {@code Integer.MIN_VALUE} for none
     * @param roadName name of the road the car is matched to now ("" when unknown)
     * @param movedM distance driven since the previous tick
     */
    public void tick(int id, int grp, int type, int sub, int limitKmh, double distM, String roadName, double movedM) {
        String here = roadName == null ? "" : roadName;
        boolean wasActive = active;
        if (lastId != NONE && id != lastId && lastDistM <= PASS_DISTANCE_M) {
            passed(lastId, lastGrp, lastType, lastSub, lastLimit, lastRoad);
        }
        if (active) {
            // The tick that opens the section was driven before the start camera and has no time counted yet:
            // adding it doubled the average of the first second (184 for 92 km/h) and it stayed above a
            // 100 km/h limit for about 11 s. A distance that is not a number would spoil the sum for good.
            if (wasActive && movedM > 0.0 && !Double.isInfinite(movedM)) sinceStartM += movedM;
            if (sinceStartM > MAX_SECTION_M) active = false;
            if (!road.isEmpty() && !here.isEmpty()) {
                offRoad = road.equals(here) ? 0 : offRoad + 1;
                if (offRoad >= LEAVE_TICKS) active = false;
            }
        }
        lastId = id; lastGrp = grp; lastType = type; lastSub = sub; lastLimit = limitKmh; lastDistM = distM;
        lastRoad = here;
    }

    private void passed(int id, int grp, int type, int sub, int limitKmh, String roadName) {
        if (grp == 0 && type == 1 && sub == 2 && limitKmh > 0 && limitKmh <= 255) {
            active = true; endId = id + 1; limit = limitKmh; sinceStartM = 0.0; sinceStartMs = 0L; offRoad = 0;
            road = roadName;
        } else if (active && id == endId) {
            active = false;
        }
    }

    /** Time passed since the previous call, counted while a section is open (also while stopped). */
    public void elapse(long dtMs) {
        if (active && dtMs > 0) sinceStartMs += dtMs;
    }

    /** Average speed (km/h) since the start, or -1 while not yet valid. */
    public int averageKmh() {
        if (!active || sinceStartM < AVERAGE_FROM_M || sinceStartMs <= 0) return -1;
        return (int) Math.round(sinceStartM / (sinceStartMs / 1000.0) * 3.6);
    }

    public boolean active() { return active; }
    public int endId() { return active ? endId : NONE; }
    public int limit() { return active ? limit : 0; }

    /** Trap values for the section, or null when no section is active. speedKmh &lt; 0 = unknown. */
    public CameraFrame.Out frame(int speedKmh) {
        if (!active) return null;
        int avg = averageKmh();
        return CameraFrame.section(limit, speedKmh > limit || avg > limit);
    }

    public void reset() { active = false; endId = NONE; lastId = NONE; offRoad = 0; }
}
