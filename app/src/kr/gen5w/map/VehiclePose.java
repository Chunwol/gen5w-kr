package kr.gen5w.map;

/**
 * Immutable vehicle kinematic sample (from GPS/DR 5 Hz updates) with geodesic
 * projection helpers and bounded short-horizon dead-reckoning extrapolation.
 * Pure Java (no Android dependencies).
 */
public final class VehiclePose {
    public static final double EARTH_RADIUS_M = 6371000.0;
    public static final long MAX_EXTRAPOLATE_MS = 3000L;

    public final double latDeg;
    public final double lonDeg;
    public final float bearingDeg;
    public final float speedMps;
    public final float accuracyM;
    public final long elapsedMs;

    public VehiclePose(
            double latDeg,
            double lonDeg,
            float bearingDeg,
            float speedMps,
            float accuracyM,
            long elapsedMs) {
        this.latDeg = latDeg;
        this.lonDeg = lonDeg;
        this.bearingDeg = bearingDeg;
        this.speedMps = speedMps;
        this.accuracyM = accuracyM;
        this.elapsedMs = elapsedMs;
    }

    public boolean isValidCoordinate() {
        return !Double.isNaN(latDeg) && !Double.isNaN(lonDeg)
                && latDeg >= -90.0 && latDeg <= 90.0
                && lonDeg >= -180.0 && lonDeg <= 180.0
                && (latDeg != 0.0 || lonDeg != 0.0);
    }

    public boolean hasBearing() {
        return !Float.isNaN(bearingDeg) && bearingDeg >= 0f && bearingDeg <= 360f;
    }

    public boolean hasSpeed() {
        return !Float.isNaN(speedMps) && speedMps >= 0f;
    }

    /** Linear dead-reckoning along bearing/speed for short intervals between GPS fixes. */
    public VehiclePose extrapolate(long nowMs) {
        if (!isValidCoordinate() || !hasBearing() || !hasSpeed() || speedMps <= 0.5f || nowMs <= elapsedMs) {
            return this;
        }
        long dtMs = Math.min(MAX_EXTRAPOLATE_MS, nowMs - elapsedMs);
        double distM = speedMps * (dtMs / 1000.0);
        if (distM <= 0.1) return this;
        double latRad = Math.toRadians(latDeg);
        double bearingRad = Math.toRadians(bearingDeg);
        double dLat = (distM * Math.cos(bearingRad)) / EARTH_RADIUS_M;
        double cosLat = Math.max(0.1, Math.cos(latRad));
        double dLon = (distM * Math.sin(bearingRad)) / (EARTH_RADIUS_M * cosLat);
        return new VehiclePose(
                latDeg + Math.toDegrees(dLat),
                lonDeg + Math.toDegrees(dLon),
                bearingDeg,
                speedMps,
                accuracyM,
                nowMs);
    }

    public static double haversineMeters(double lat1Deg, double lon1Deg, double lat2Deg, double lon2Deg) {
        double dLat = Math.toRadians(lat2Deg - lat1Deg);
        double dLon = Math.toRadians(lon2Deg - lon1Deg);
        double a = Math.sin(dLat * 0.5);
        double b = Math.sin(dLon * 0.5);
        double h = a * a + Math.cos(Math.toRadians(lat1Deg)) * Math.cos(Math.toRadians(lat2Deg)) * b * b;
        return 2.0 * EARTH_RADIUS_M * Math.asin(Math.min(1.0, Math.sqrt(h)));
    }

    /** Clockwise bearing [0, 360) from true North. */
    public static double bearingDegrees(double lat1Deg, double lon1Deg, double lat2Deg, double lon2Deg) {
        double lat1 = Math.toRadians(lat1Deg);
        double lat2 = Math.toRadians(lat2Deg);
        double dLon = Math.toRadians(lon2Deg - lon1Deg);
        double y = Math.sin(dLon) * Math.cos(lat2);
        double x = Math.cos(lat1) * Math.sin(lat2) - Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLon);
        double deg = Math.toDegrees(Math.atan2(y, x));
        double norm = deg % 360.0;
        return norm < 0.0 ? norm + 360.0 : norm;
    }

    /** Absolute minimal difference [0, 180] between two bearings in degrees. */
    public static double angularDiffDeg(double aDeg, double bDeg) {
        double d = Math.abs(normalize360(aDeg) - normalize360(bDeg));
        return d > 180.0 ? 360.0 - d : d;
    }

    /** Signed clockwise delta (-180, 180] from incoming bearing to outgoing bearing (right > 0). */
    public static int signedRelativeDeg(double outgoingDeg, double incomingDeg) {
        double raw = normalize360(outgoingDeg) - normalize360(incomingDeg);
        while (raw > 180.0) raw -= 360.0;
        while (raw <= -180.0) raw += 360.0;
        return (int) Math.round(raw);
    }

    public static double normalize360(double deg) {
        double n = deg % 360.0;
        return n < 0.0 ? n + 360.0 : n;
    }
}
