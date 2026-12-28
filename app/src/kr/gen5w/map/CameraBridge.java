package kr.gen5w.map;

/**
 * Keeps the camera ahead through a short miss of the road search, so its warning does not blink.
 *
 * Car 2026-12-27: a camera 467 m ahead disappeared for 2 s twice and another for 4 s while the stock engine kept its
 * own item without a break. One look per second can miss when the fix lands on another road; the camera is still
 * there, so it stays with its distance counted down at the driven speed. It ends when the camera is found again, when
 * the car has reached it, has turned away, or after {@link #MAX_MS}. Pure Java, io thread.
 */
public final class CameraBridge {
    public static final long MAX_MS = 4000L;
    /** A larger turn since the camera was last seen means the car left its road. */
    public static final float MAX_TURN_DEG = 30f;

    private HafAipCameraReader.Ahead last;
    private float bearing;
    private long seenMs;

    public void reset() { last = null; }

    /** The car stands: the distance does not change and no time is used up. */
    public void standing(long nowMs) { if (last != null) seenMs = nowMs; }

    /** @return {@code found}, or the camera seen a moment ago when the search lost it */
    public HafAipCameraReader.Ahead apply(HafAipCameraReader.Ahead found, VehiclePose pose, long nowMs) {
        if (last != null && (found == null || found.camera.id != last.camera.id)) {
            double left = last.distM - pose.speedMps * (nowMs - seenMs) / 1000.0;
            boolean kept = nowMs - seenMs <= MAX_MS && left > 0.0 && pose.hasBearing()
                    && VehiclePose.angularDiffDeg(pose.bearingDeg, bearing) <= MAX_TURN_DEG;
            if (kept && (found == null || found.distM > left)) return new HafAipCameraReader.Ahead(last.camera, left, last.bearingOffsetDeg);
        }
        last = found;
        if (found != null) { bearing = pose.bearingDeg; seenMs = nowMs; }
        return found;
    }
}
