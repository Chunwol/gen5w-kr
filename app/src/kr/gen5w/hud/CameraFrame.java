package kr.gen5w.hud;

/**
 * Stock safety-camera values for the cluster trap frame (NaviTbtTrapInfo), from static analysis of the
 * car's libExSLNavi.so (analysis_private/hafaip-camera-20261209/TRAP_MAPPING.md, CATE_TO_KIND.md,
 * CAMERA_DISTANCE.md). Pure functions only: no I/O, no state.
 *
 * Proven: TP record (type, sub) -> engine kind (CHafAipMgrKor::GetAipKind) -> icon (MakeIconId) ->
 * speedInfoType (ConvertClusterWarning::SpdInfo, limit != 0 / == 0) -> cameraSafetyAlert (table
 * 1,1,2,2,3,3,4,4); overSpeed = speed &gt; limit (strict); idle frame overSpeedAlarm=3, unit=1.
 */
public final class CameraFrame {
    private CameraFrame() {}

    /** Idle (no camera) value of overSpeedAlarm in the stock frame. */
    public static final int OVERSPEED_IDLE = 3;

    /** Fields to place into the trap frame; null from {@link #of} means "not a cluster camera". */
    public static final class Out {
        public final int speedInfoType, cameraSafetyAlert, speedLimit, overSpeedAlarm;
        /** Stock warningZone index of a zone frame (2 school zone, 8 speed bump); 0 for camera frames. */
        public final int warningZone;
        Out(int speedInfoType, int cameraSafetyAlert, int speedLimit, int overSpeedAlarm) {
            this(speedInfoType, cameraSafetyAlert, speedLimit, overSpeedAlarm, 0);
        }
        Out(int speedInfoType, int cameraSafetyAlert, int speedLimit, int overSpeedAlarm, int warningZone) {
            this.speedInfoType = speedInfoType; this.cameraSafetyAlert = cameraSafetyAlert;
            this.speedLimit = speedLimit; this.overSpeedAlarm = overSpeedAlarm; this.warningZone = warningZone;
        }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Out)) return false;
            Out x = (Out) o;
            return speedInfoType == x.speedInfoType && cameraSafetyAlert == x.cameraSafetyAlert
                    && speedLimit == x.speedLimit && overSpeedAlarm == x.overSpeedAlarm && warningZone == x.warningZone;
        }
        @Override public int hashCode() {
            return (((speedInfoType * 31 + cameraSafetyAlert) * 31 + speedLimit) * 31 + overSpeedAlarm) * 31 + warningZone;
        }
    }

    /** Standard spdInfo-5 table entry outside a school zone. Proven in V039
     * libExSLNavi and car logs of four drives: while a school-zone item is active
     * (after its entry record is passed), cameraSafetyAlert 1 or 2 becomes 5 and
     * 3 becomes 6 ({@link #inSchoolZone}). */
    private static final int TYPE3_ALERT = 3;

    /** Proven TP grp-0 speed camera mappings from V039 libExSLNavi.so (GetAipKind -> MakeIconId ->
     * ConvertClusterWarning::SpdInfo -> CameraSafetyAlert):
     * - type 1/sub 0 (kind 1 -> 0x8d), type 20 (kind 18 -> 0x8d), type 1/sub 2 (kind 4 -> 0x89),
     *   type 1/sub 3 (kind 5 -> 0x8a/0x8d): speedInfoType 1, alert 1
     * - type 1/sub 1 (kind 25 -> 0x88 -> 3/2) is not shown: in 34 passes on the car (12/10-12/27) the stock engine
     *   never showed one. Its 1/1 frames near some of them belonged to another camera close by, and no stock frame in
     *   any car log has speedInfoType 3. type 1/sub 0 agreed with the stock engine in 66 of 66 passes.
     * - type 3 (kind 19 -> 0x8f): speedInfoType 5, standard alert 3
     * - type 14 (kind 21 -> 0x87): speedInfoType 7, alert 4
     * type 0 (kind 30 -> 0x93) is non-speed (limit forced 0) and remains excluded. */
    private static boolean shown(int grp, int type, int sub) {
        return grp == 0 && ((type == 1 && sub >= 0 && sub <= 3 && sub != 1) || type == 20 || type == 3 || type == 14);
    }

    /** Smallest search range ahead: section starts and ends are tracked from here even with a short alert distance. */
    public static final int MIN_SEARCH_M = 830;

    /**
     * Whether the posted limit of the current road (stock ADAS layer, HafAdasSpeedReader) is written into the trap
     * frame while no camera is shown. Off: on the Korean build the stock engine sends no trap frame for an ordinary
     * road limit (SpeedLimit::GetItem = CInformation::GetItem 0x2781878 only yields a section-end camera's value;
     * GetSpeedLimitInfo 0x2292f4a can only produce speedInfoType 0/9-14, and no 9-14 appears in two car log sets).
     * The speedInfoType 1 frames with limit 60/70/80 seen on the car are fixed cameras, so {@link #road} would make
     * the HUD draw a camera (.build/task152-road-limit-trap.md). The limit is only logged (ROAD_LIMIT) until a stock
     * display channel for it is established.
     */
    public static final boolean ROAD_LIMIT_OUTPUT = false;

    /**
     * Trap values for the posted limit of the road being driven (no camera). Null while
     * {@link #ROAD_LIMIT_OUTPUT} is off or the limit is not a posted value.
     */
    public static Out road(int limitKmh, int speedKmh) {
        if (!ROAD_LIMIT_OUTPUT || limitKmh < 30 || limitKmh > 120) return null;
        return new Out(1, 1, limitKmh, speedKmh > limitKmh ? 1 : 0);
    }

    /**
     * Zone warning frame (no camera): warningZone w with cameraSafetyAlert 51+w, overspeed left idle. Only the two
     * values seen on the car are produced: 2 = school zone (NT 1/4/0) and 8 = speed bump (HM 1/10/0)
     * (.build/task153-zone-curve-warnings.md section 4). Overspeed is carried as 0 and written as idle by the hook.
     */
    public static Out zone(int warningZone) {
        if (warningZone != ZoneWarning.SCHOOL && warningZone != ZoneWarning.BUMP) return null;
        return new Out(0, 51 + warningZone, 0, 0, warningZone);
    }

    /** Section-end item shown inside an active section (same values as a spot camera, overspeed from the average). */
    public static Out section(int limitKmh, boolean over) {
        if (limitKmh <= 0 || limitKmh > 255) return null;
        return new Out(1, 1, limitKmh, over ? 1 : 0);
    }

    /**
     * Stock alert code inside an active school zone: 1 or 2 becomes 5, 3 becomes 6, everything else stays.
     */
    public static int schoolZoneAlert(int alert) {
        if (alert == 1 || alert == 2) return 5;
        if (alert == 3) return 6;
        return alert;
    }

    /**
     * Applies the stock school-zone cameraSafetyAlert mapping while the car is inside an active school zone
     * (entry record passed, not the early warning before it). Nothing else in the frame changes.
     */
    public static Out inSchoolZone(Out frame, boolean active) {
        if (frame == null || !active || frame.warningZone != 0) return frame;
        int mapped = schoolZoneAlert(frame.cameraSafetyAlert);
        if (mapped == frame.cameraSafetyAlert) return frame;
        return new Out(frame.speedInfoType, mapped, frame.speedLimit, frame.overSpeedAlarm, frame.warningZone);
    }

    /**
     * @param speedKmh current vehicle speed in km/h, or &lt; 0 when unknown (then no overspeed alarm)
     * @param startM distance in metres at which the item starts (in-car HUD options)
     * @return frame values, or null when this camera is not shown or is not closer than startM
     */
    public static Out of(int grp, int type, int sub, int limitKmh, double distanceM, int speedKmh, int startM) {
        if (!shown(grp, type, sub) || !(distanceM >= 0.0) || limitKmh <= 0 || limitKmh > 255) return null;
        if (distanceM >= startM) return null;
        final int spd, alert;
        if (type == 3) {
            spd = 5; alert = TYPE3_ALERT;
        } else if (type == 14) {
            spd = 7; alert = 4;
        } else {
            spd = 1; alert = 1;
        }
        int over = speedKmh > limitKmh ? 1 : 0;
        return new Out(spd, alert, limitKmh, over);
    }
}
