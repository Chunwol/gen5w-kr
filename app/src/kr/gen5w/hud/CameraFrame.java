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

    /** Start distance (m) of TP type 3 cameras. Car logs: the stock engine showed it at about 77-114 m (limit 50) and 65-125 m (limit 30). */
    public static final int TYPE3_START_M = 100;
    /** cameraSafetyAlert the stock engine sent for TP type 3 (spdInfo 5) in all 3 logged frames; type 1/20 sent 1. */
    private static final int TYPE3_ALERT = 6;

    /** Values the stock engine itself was seen sending on the car (2026-12-10 logs). Only these (type, sub) are overlaid:
     * type 1/sub 0 and type 20 -> speedInfoType 1, alert 1; type 3 -> speedInfoType 5, alert 6.
     * type 1 sub 1/2/3 and type 14 are not overlaid (no stock frame was observed for them); type 0 is dropped by the stock engine. */
    private static boolean shown(int grp, int type, int sub) {
        return grp == 0 && ((type == 1 && sub == 0) || type == 20 || type == 3);
    }

    /** Distance (m) at which the stock item starts, by camera limit (UpdateDynamicGuideDist path A; confirmed on the car for 41-60 km/h). */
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

    /** Start distance for a given TP record. */
    public static int startDistanceM(int type, int limitKmh) {
        return type == 3 ? TYPE3_START_M : startDistanceM(limitKmh);
    }

    /** Largest start distance of any limit: the search range. */
    public static final int MAX_START_DISTANCE_M = 830;

    /**
     * @param speedKmh current vehicle speed in km/h, or &lt; 0 when unknown (then no overspeed alarm)
     * @return frame values, or null when this camera is not shown or it is farther than the stock start distance
     */
    public static Out of(int grp, int type, int sub, int limitKmh, double distanceM, int speedKmh) {
        if (!shown(grp, type, sub) || !(distanceM >= 0.0) || limitKmh <= 0 || limitKmh > 255) return null;
        if (distanceM >= startDistanceM(type, limitKmh)) return null;
        int spd = type == 3 ? 5 : 1;
        int alert = type == 3 ? TYPE3_ALERT : 1;
        int over = speedKmh > limitKmh ? 1 : 0;
        return new Out(spd, alert, limitKmh, over);
    }
}
