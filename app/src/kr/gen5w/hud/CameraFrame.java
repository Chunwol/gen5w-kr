package kr.gen5w.hud;

/**
 * Stock safety-camera values for the cluster trap frame (NaviTbtTrapInfo), from static analysis of the
 * car's libExSLNavi.so (analysis_private/hafaip-camera-20261209/TRAP_MAPPING.md, CATE_TO_KIND.md,
 * CAMERA_DISTANCE.md). Pure functions only: no I/O, no state.
 *
 * Proven: TP record (type, sub) -> engine kind (CHafAipMgrKor::GetAipKind) -> icon (MakeIconId) ->
 * speedInfoType (ConvertClusterWarning::SpdInfo, limit != 0 / == 0) -> cameraSafetyAlert (table
 * 1,1,2,2,3,3,4,4); overSpeed = speed &gt; limit (strict); idle frame overSpeedAlarm=3, unit=1.
 * Inferred: the start distance uses the "path A" table of UpdateDynamicGuideDist (userOpt[7]==0).
 */
public final class CameraFrame {
    private CameraFrame() {}

    /** Idle (no camera) value of overSpeedAlarm in the stock frame. */
    public static final int OVERSPEED_IDLE = 3;
    private static final int[] SAFETY_BY_SPDINFO = {1, 1, 2, 2, 3, 3, 4, 4};

    /** Fields to place into the trap frame; null from {@link #of} means "not a cluster camera". */
    public static final class Out {
        public final int speedInfoType, cameraSafetyAlert, speedLimit, overSpeedAlarm;
        Out(int speedInfoType, int cameraSafetyAlert, int speedLimit, int overSpeedAlarm) {
            this.speedInfoType = speedInfoType; this.cameraSafetyAlert = cameraSafetyAlert;
            this.speedLimit = speedLimit; this.overSpeedAlarm = overSpeedAlarm;
        }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Out)) return false;
            Out x = (Out) o;
            return speedInfoType == x.speedInfoType && cameraSafetyAlert == x.cameraSafetyAlert
                    && speedLimit == x.speedLimit && overSpeedAlarm == x.overSpeedAlarm;
        }
        @Override public int hashCode() { return ((speedInfoType * 31 + cameraSafetyAlert) * 31 + speedLimit) * 31 + overSpeedAlarm; }
    }

    /** Odd speedInfoType (limit known) for the TP (type, sub); 0 when the record is not shown on the cluster. */
    static int baseSpdInfo(int grp, int type, int sub) {
        if (grp != 0) return 0;
        switch (type) {
            case 3: return 5;               // kind 19, icon 0x8f
            case 1:
                switch (sub) {
                    case 0: return 1;       // kind 1, icon 0x8d
                    case 1: return 3;       // kind 25, icon 0x88
                    case 2: case 3: return 1; // section start/end: kind 4/5, icon 0x89/0x8a
                    default: return 0;
                }
            case 14: return 7;              // kind 21, icon 0x87
            case 20: return 1;              // kind 18, icon 0x8d
            default: return 0;              // type 0 (kind 30) is dropped by CEHPath::SetCameraData
        }
    }

    /** Distance (m) at which the stock item starts, by camera limit (UpdateDynamicGuideDist path A). */
    public static int startDistanceM(int limitKmh) {
        if (limitKmh <= 30) return 210;
        if (limitKmh <= 40) return 280;
        if (limitKmh <= 50) return 350;
        if (limitKmh <= 60) return 420;
        if (limitKmh <= 70) return 490;
        if (limitKmh <= 80) return 560;
        if (limitKmh <= 90) return 630;
        if (limitKmh <= 100) return 690;
        if (limitKmh <= 110) return 760;
        return 830;
    }

    /** Largest start distance of any limit: the search range. */
    public static final int MAX_START_DISTANCE_M = 830;

    /**
     * @param speedKmh current vehicle speed in km/h, or &lt; 0 when unknown (then no overspeed alarm)
     * @return frame values, or null when this camera is not shown or it is farther than the stock start distance
     */
    public static Out of(int grp, int type, int sub, int limitKmh, double distanceM, int speedKmh) {
        int base = baseSpdInfo(grp, type, sub);
        if (base == 0 || !(distanceM >= 0.0) || limitKmh < 0 || limitKmh > 255) return null;
        if (distanceM >= startDistanceM(limitKmh)) return null;
        int spd = limitKmh != 0 ? base : base + 1;
        int over = (limitKmh != 0 && speedKmh > limitKmh) ? 1 : 0;
        return new Out(spd, SAFETY_BY_SPDINFO[spd - 1], limitKmh, over);
    }
}
