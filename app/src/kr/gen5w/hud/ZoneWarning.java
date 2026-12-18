package kr.gen5w.hud;

/**
 * School-zone and speed-bump display state for the HUD, from the route distance to the next map record ahead.
 * Pure state, no I/O. Car logs (.build/task153-zone-curve-warnings.md section 7): the stock school-zone item
 * starts about 150 m before the record and the speed-bump item about 100 m before the bump and ends at it. A
 * school zone is held for a short driven distance after its record is passed, so consecutive records of one
 * zone do not flicker. The stock engine prefers a school zone over every other notice item.
 */
public final class ZoneWarning {
    public static final int NONE = 0, SCHOOL = 2, BUMP = 8;
    public static final double SCHOOL_START_M = 150.0;
    public static final double BUMP_START_M = 100.0;
    public static final double SCHOOL_HOLD_M = 30.0;

    private int shown;
    private double holdLeftM;

    /**
     * @param schoolM route distance to the next school-zone record ahead, NaN when none
     * @param bumpM route distance to the next speed bump ahead, NaN when none
     * @param movedM distance driven since the previous tick
     * @return {@link #NONE}, {@link #SCHOOL} or {@link #BUMP}
     */
    public int tick(double schoolM, double bumpM, double movedM) {
        return tick(schoolM, bumpM, movedM, SCHOOL_START_M, BUMP_START_M);
    }

    /** As {@link #tick(double, double, double)} with start distances chosen by the user. */
    public int tick(double schoolM, double bumpM, double movedM, double schoolStartM, double bumpStartM) {
        if (schoolM >= 0.0 && schoolM <= schoolStartM) {
            holdLeftM = SCHOOL_HOLD_M;
            return shown = SCHOOL;
        }
        if (shown == SCHOOL && holdLeftM > 0.0) {
            holdLeftM -= movedM > 0.0 ? movedM : 0.0;
            if (holdLeftM > 0.0) return SCHOOL;
        }
        holdLeftM = 0.0;
        return shown = bumpM >= 0.0 && bumpM <= bumpStartM ? BUMP : NONE;
    }

    public int shown() { return shown; }

    public void reset() { shown = NONE; holdLeftM = 0.0; }
}
