package kr.gen5w.map;

/**
 * Keeps a rear-photographing camera ("후면 단속") for 50 m past its pole, as the stock engine does.
 *
 * libExSLNavi (static analysis, analysis_private/hafaip-camera-20261209/REAR_CAMERA.md):
 * CRGCameraList::MakeGuidanceSection (0x29cabd0) keeps a camera whose IsRearRecognition flag is set
 * (kind not 3/4, i.e. not a section start) while the distance past it along the link and the straight-line
 * distance are both below 50 m (0x32, set at 0x29cac86); MakeRGTarget has the same 50 m window (0x29d2270).
 * Ordinary cameras are dropped at the pole. During the hold the remaining distance is 0.
 * On the car the stock engine without a destination ended rear cameras at the pole as well (14 of 14 passes,
 * 2026-12-20..27); the hold stays because the user asked for it (12/18), but only while the car moves.
 *
 * Our approach search only returns cameras ahead, so the hold is kept here: a rear camera seen ahead within
 * {@link #ARMED_M} is held, once it is no longer ahead, while the vehicle is within {@link #HOLD_M} in a
 * straight line, still heading the camera's way, and for at most {@link #MAX_HOLD_MS}. Pure Java, io thread.
 */
public final class RearCameraHold {
    /** Stock hold distance past a rear camera. */
    public static final double HOLD_M = 50.0;
    /** The camera must have been this close ahead (the vehicle reached it rather than turning off far before). */
    public static final double ARMED_M = 40.0;
    /** Vehicle bearing vs the camera's enforced direction. */
    public static final double HEADING_TOL_DEG = 60.0;
    /** Guard against a stopped vehicle holding the item indefinitely. */
    public static final long MAX_HOLD_MS = 20000L;

    private HafAipCameraReader.Camera armed;
    private long armedAtMs;
    private boolean holding;

    /** Stock kinds the 50 m rule covers: every rear-flagged record except a section start (type 1/sub 2). */
    public static boolean covers(HafAipCameraReader.Camera c) {
        return c != null && c.rear && !(c.grp == 0 && c.type == 1 && c.sub == 2);
    }

    public void reset() { armed = null; holding = false; }

    public boolean holding() { return holding; }

    /**
     * The car stands. A camera already passed is released: at a red light just past the pole the warning stayed for
     * 95 s (car 2026-12-27 10:43), while the stock engine had ended it at the pole.
     * @return whether a passed camera was released
     */
    public boolean standing() {
        if (!holding) return false;
        reset();
        return true;
    }

    /**
     * @param ahead the nearest camera ahead from the approach search (may be null)
     * @return ahead, or the passed rear camera at distance 0 while it is held
     */
    public HafAipCameraReader.Ahead apply(HafAipCameraReader.Ahead ahead, VehiclePose pose, long nowMs) {
        if (ahead != null && armed != null && ahead.camera.id == armed.id) {
            armedAtMs = nowMs;   // still approaching it
            holding = false;
            return ahead;
        }
        if (armed != null) {
            if (pose != null && nowMs - armedAtMs <= MAX_HOLD_MS && straightM(pose, armed) < HOLD_M
                    && (!pose.hasBearing() || Math.abs(angleDiff(pose.bearingDeg, armed.headingDeg)) <= HEADING_TOL_DEG)) {
                holding = true;
                return new HafAipCameraReader.Ahead(armed, 0.0, 0.0);
            }
            reset();
        }
        if (ahead != null && covers(ahead.camera) && ahead.distM <= ARMED_M) {
            armed = ahead.camera;
            armedAtMs = nowMs;
        }
        return ahead;
    }

    static double straightM(VehiclePose pose, HafAipCameraReader.Camera c) {
        double lat = c.latU / 360000.0, lon = c.lonU / 360000.0;
        double dy = (pose.latDeg - lat) * 111132.0;
        double dx = (pose.lonDeg - lon) * 111320.0 * Math.cos(Math.toRadians((pose.latDeg + lat) / 2.0));
        return Math.sqrt(dx * dx + dy * dy);
    }

    static double angleDiff(double a, double b) {
        double d = (a - b) % 360.0;
        if (d > 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }
}
