package kr.gen5w.hud;

/**
 * Section speed enforcement (구간단속) on the HUD: the section limit is shown from the passed start until its end.
 * A section start (TP grp 0, type 1, sub 2) pairs with the end record whose id is start id + 1
 * (IsPairingCameraSecID 0x29c9100; all 561 starts in the 2026.07 map have it); stock shows the end item for the whole
 * section with the spot-camera values speedInfoType 1, alert 1, limit L (.build/task153-section-speed.md).
 *
 * Only the limit is shown: overspeed warnings belong to the phone navigation (user decision 2026-12-16), so the
 * frame never raises overSpeedAlarm. The section closes when its end is passed, when the car leaves the section's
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
        if (lastId != NONE && id != lastId && lastDistM <= PASS_DISTANCE_M) {
            passed(lastId, lastGrp, lastType, lastSub, lastLimit, lastRoad);
        }
        if (active) {
            sinceStartM += Math.max(0.0, movedM);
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
            active = true; endId = id + 1; limit = limitKmh; sinceStartM = 0.0; offRoad = 0; road = roadName;
        } else if (active && id == endId) {
            active = false;
        }
    }

    public boolean active() { return active; }
    public int endId() { return active ? endId : NONE; }
    public int limit() { return active ? limit : 0; }

    /** Trap values for the section (limit only, no overspeed alarm), or null when no section is active. */
    public CameraFrame.Out frame() {
        return active ? CameraFrame.section(limit, false) : null;
    }

    public void reset() { active = false; endId = NONE; lastId = NONE; offRoad = 0; }
}
