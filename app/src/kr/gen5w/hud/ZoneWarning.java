package kr.gen5w.hud;

/**
 * School-zone and speed-bump display state for the HUD, from the route distance to the next map record ahead.
 * Pure state, no I/O.
 *
 * Stock behaviour measured on the car:
 * - School-zone early warning starts at the user's chosen distance (default 150 m) before the entry record.
 * - The school zone becomes active when the car passes the entry record (not at the early warning), and stays
 *   active until the car passes the opposite-direction record (~180 deg off) on its road.
 * - Speed bumps are never shown while a school zone is active or approaching; a camera has priority over zone items.
 * - Bounded when no exit record is passed: ends after 1000 m driven (reset by a new entry record inside the zone),
 *   when the pose is lost ({@link #reset}), or after {@link #OFF_ROAD_TICKS} consecutive moving ticks clearly on
 *   another road (different non-empty road name, heading turned >= {@link #OFF_HEADING_DEG} deg without a matching
 *   road name, or off the road graph).
 */
public final class ZoneWarning {
    public static final int NONE = 0, SCHOOL = 2, BUMP = 8;
    public static final double SCHOOL_START_M = 150.0;
    public static final double BUMP_START_M = 100.0;
    /** Short hold for the non-active early-warning display when the approach record drops without entry. */
    public static final double SCHOOL_HOLD_M = 30.0;
    /** Maximum distance driven inside a school zone without seeing an opposite exit record or new entry. */
    public static final double MAX_SCHOOL_ZONE_M = 1000.0;
    /** Heading change that marks leaving an unnamed (or renamed) zone road when sustained. */
    public static final double OFF_HEADING_DEG = 60.0;
    /** Consecutive moving ticks clearly on another road before ending the zone without an exit record. */
    public static final int OFF_ROAD_TICKS = 3;

    public static final String EVENT_NONE = "";
    public static final String EVENT_ENTER_ENTRY = "enter:entry";
    public static final String EVENT_ENTER_REENTRY = "enter:reentry";
    public static final String EVENT_EXIT_OPPOSITE = "exit:opposite";
    public static final String EVENT_EXIT_DISTANCE = "exit:distance";
    public static final String EVENT_EXIT_OFF_ROAD = "exit:off_road";

    private int shown;
    private double holdLeftM;
    private boolean schoolActive;
    private double activeDrivenM;
    private int activeEntryId = Integer.MIN_VALUE;
    private String zoneRoad = "";
    private float zoneHeadingDeg = Float.NaN;
    private int offRoadTicks;
    private String lastEvent = EVENT_NONE;
    private double lastExitDrivenM;
    private int lastEventId = Integer.MIN_VALUE;

    /**
     * @param schoolM route distance to the next school-zone entry record ahead, NaN when none
     * @param bumpM route distance to the next speed bump ahead, NaN when none
     * @param movedM distance driven since the previous tick
     * @return {@link #NONE}, {@link #SCHOOL} or {@link #BUMP}
     */
    public int tick(double schoolM, double bumpM, double movedM) {
        return tick(schoolM, bumpM, movedM, SCHOOL_START_M, BUMP_START_M);
    }

    /** As {@link #tick(double, double, double)} with start distances chosen by the user. */
    public int tick(double schoolM, double bumpM, double movedM, double schoolStartM, double bumpStartM) {
        return tick(schoolM, false, Integer.MIN_VALUE, bumpM, false, movedM,
                schoolStartM, bumpStartM, "", Float.NaN, true);
    }

    /**
     * Full school-zone and speed-bump tick. Entry and opposite-direction exit are driven solely by geometric
     * track crossing ({@code entryPassed} / {@code exitPassed}); losing {@code schoolM} without passing an entry
     * record never enters the zone and ends the approach warning with the short {@link #SCHOOL_HOLD_M} hold.
     *
     * @param schoolM along-road distance to the next school-zone entry record ahead, NaN when none
     * @param entryPassed true when a same-direction school-zone entry record was geometrically passed on this step
     * @param entryId record id of that passed entry record, or {@code Integer.MIN_VALUE} when unknown
     * @param bumpM along-road distance to the next speed bump ahead, NaN when none
     * @param exitPassed true when an opposite-direction school-zone record was geometrically passed on this step
     * @param movedM distance driven since the previous tick (0 while stopped)
     * @param schoolStartM user early-warning distance for school zones (metres)
     * @param bumpStartM user early-warning distance for speed bumps (metres)
     * @param roadName current tracked road name ("" when unnamed or unknown)
     * @param headingDeg current vehicle heading in degrees, or NaN when unknown
     * @param onRoad true when the vehicle is matched to a road on the map
     * @return {@link #NONE}, {@link #SCHOOL} or {@link #BUMP}
     */
    public int tick(double schoolM, boolean entryPassed, int entryId, double bumpM, boolean exitPassed,
            double movedM, double schoolStartM, double bumpStartM,
            String roadName, float headingDeg, boolean onRoad) {
        lastEvent = EVENT_NONE;
        lastEventId = Integer.MIN_VALUE;
        double stepM = movedM > 0.0 ? movedM : 0.0;
        String here = roadName == null ? "" : roadName;
        boolean hasSchoolAhead = schoolM >= 0.0 && schoolM <= schoolStartM;
        boolean newEntry = entryPassed
                && (!schoolActive || entryId == Integer.MIN_VALUE || entryId != activeEntryId);

        if (schoolActive) {
            if (newEntry) {
                activeDrivenM = 0.0;
                offRoadTicks = 0;
                holdLeftM = 0.0;
                zoneRoad = here;
                zoneHeadingDeg = headingDeg;
                activeEntryId = entryId;
                lastEvent = EVENT_ENTER_REENTRY;
                lastEventId = entryId;
            } else if (exitPassed) {
                exitActive(EVENT_EXIT_OPPOSITE);
            } else {
                activeDrivenM += stepM;
                if (activeDrivenM >= MAX_SCHOOL_ZONE_M) {
                    exitActive(EVENT_EXIT_DISTANCE);
                } else if (stepM > 0.0 && checkOffRoad(here, headingDeg, onRoad)) {
                    exitActive(EVENT_EXIT_OFF_ROAD);
                }
            }
        } else if (newEntry) {
            schoolActive = true;
            activeDrivenM = 0.0;
            offRoadTicks = 0;
            holdLeftM = 0.0;
            zoneRoad = here;
            zoneHeadingDeg = headingDeg;
            activeEntryId = entryId;
            lastEvent = EVENT_ENTER_ENTRY;
            lastEventId = entryId;
        }

        if (schoolActive) {
            holdLeftM = 0.0;
            return shown = SCHOOL;
        }
        if (hasSchoolAhead) {
            holdLeftM = SCHOOL_HOLD_M;
            return shown = SCHOOL;
        }
        if (shown == SCHOOL && holdLeftM > 0.0) {
            holdLeftM -= stepM;
            if (holdLeftM > 0.0) return SCHOOL;
        }
        holdLeftM = 0.0;
        return shown = (bumpM >= 0.0 && bumpM <= bumpStartM) ? BUMP : NONE;
    }

    private boolean checkOffRoad(String here, float headingDeg, boolean onRoad) {
        boolean off = false;
        if (!onRoad) {
            off = true;
        } else if (!zoneRoad.isEmpty() && !here.isEmpty()) {
            if (zoneRoad.equals(here)) {
                if (!Float.isNaN(headingDeg)) zoneHeadingDeg = headingDeg;
            } else {
                off = true;
            }
        } else if (!Float.isNaN(zoneHeadingDeg) && !Float.isNaN(headingDeg)) {
            if (angleDiffDeg(headingDeg, zoneHeadingDeg) >= OFF_HEADING_DEG) {
                off = true;
            }
        }
        if (off) {
            return ++offRoadTicks >= OFF_ROAD_TICKS;
        }
        offRoadTicks = 0;
        return false;
    }

    private void exitActive(String event) {
        lastExitDrivenM = activeDrivenM;
        schoolActive = false;
        activeDrivenM = 0.0;
        offRoadTicks = 0;
        holdLeftM = 0.0;
        zoneRoad = "";
        zoneHeadingDeg = Float.NaN;
        activeEntryId = Integer.MIN_VALUE;
        lastEvent = event;
    }

    private static double angleDiffDeg(double a, double b) {
        double d = Math.abs(((a - b) % 360.0 + 360.0) % 360.0);
        return d > 180.0 ? 360.0 - d : d;
    }

    public int shown() { return shown; }

    /** True only after the zone's entry record has been passed and until the zone ends (Fix 2 camera alert remap). */
    public boolean schoolActive() { return schoolActive; }

    /** Distance driven since the entry record was passed (0 when not active). */
    public double activeDrivenM() { return activeDrivenM; }

    /** Transition produced by the latest {@link #tick}, or "" if none. */
    public String lastEvent() { return lastEvent; }

    /** Driven distance at the moment the zone exited (valid when {@link #lastEvent()} starts with "exit:"). */
    public double lastExitDrivenM() { return lastExitDrivenM; }

    /** Entry record id of the latest enter/reentry event, or {@code Integer.MIN_VALUE}. */
    public int lastEventId() { return lastEventId; }

    public void reset() {
        lastExitDrivenM = activeDrivenM;
        shown = NONE;
        holdLeftM = 0.0;
        schoolActive = false;
        activeDrivenM = 0.0;
        activeEntryId = Integer.MIN_VALUE;
        zoneRoad = "";
        zoneHeadingDeg = Float.NaN;
        offRoadTicks = 0;
        lastEvent = EVENT_NONE;
        lastEventId = Integer.MIN_VALUE;
    }
}
