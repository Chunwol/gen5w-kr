package kr.gen5w.core;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import kr.gen5w.map.VehiclePose;

/**
 * Non-blocking 5 Hz GPS/DR pose tracker delivering bounded geodesic samples
 * for offline map matching and distance-to-maneuver smoothing. Fails closed on
 * SecurityException or missing provider without affecting CoreService stability.
 */
final class VehiclePoseTracker {
    static final long GPS_MIN_TIME_MS = 200L;
    private volatile VehiclePose latestPose;
    private LocationManager locationManager;
    private boolean registered;
    private long lastDebugLogMs = -1L;

    private final LocationListener listener = new LocationListener() {
        @Override public void onLocationChanged(Location loc) {
            if (loc == null) return;
            double lat = loc.getLatitude();
            double lon = loc.getLongitude();
            if (lat == 0.0 && lon == 0.0) return;
            float bearing = loc.hasBearing() ? loc.getBearing() : Float.NaN;
            float speed = loc.hasSpeed() ? loc.getSpeed() : Float.NaN;
            float acc = loc.hasAccuracy() ? loc.getAccuracy() : Float.NaN;
            latestPose = new VehiclePose(lat, lon, bearing, speed, acc, SystemClock.elapsedRealtime());
        }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
        @Override public void onProviderEnabled(String provider) {}
        @Override public void onProviderDisabled(String provider) {}
    };

    VehiclePoseTracker(Context context, Looper looper) {
        try {
            Object svc = context.getSystemService(Context.LOCATION_SERVICE);
            if (!(svc instanceof LocationManager)) return;
            locationManager = (LocationManager) svc;
            Location last = null;
            try { last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER); }
            catch (SecurityException ignored) {}
            catch (IllegalArgumentException ignored) {}
            if (last != null && (last.getLatitude() != 0.0 || last.getLongitude() != 0.0)) {
                latestPose = new VehiclePose(
                        last.getLatitude(),
                        last.getLongitude(),
                        last.hasBearing() ? last.getBearing() : Float.NaN,
                        last.hasSpeed() ? last.getSpeed() : Float.NaN,
                        last.hasAccuracy() ? last.getAccuracy() : Float.NaN,
                        last.getElapsedRealtimeNanos() > 0L
                                ? last.getElapsedRealtimeNanos() / 1000000L
                                : SystemClock.elapsedRealtime());
            }
            locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, GPS_MIN_TIME_MS, 0f, listener, looper);
            registered = true;
        } catch (SecurityException ignored) {
            registered = false;
        } catch (IllegalArgumentException ignored) {
            registered = false;
        } catch (RuntimeException ignored) {
            registered = false;
        }
    }

    VehiclePose latestPose() {
        return latestPose;
    }

    /** Refine coarse phone distance using measured speed between sparse maneuver updates. */
    long refineDistanceMeters(long rawMeters, long rawUpdatedAtMs, long nowMs) {
        if (rawMeters <= 0L || rawUpdatedAtMs < 0L || nowMs <= rawUpdatedAtMs) return rawMeters;
        long dtMs = nowMs - rawUpdatedAtMs;
        if (dtMs > 2500L) return rawMeters;
        VehiclePose p = latestPose;
        if (p == null || !p.hasSpeed() || p.speedMps <= 1.0f || nowMs - p.elapsedMs > 3000L) {
            return rawMeters;
        }
        long traveled = Math.round(p.speedMps * (dtMs / 1000.0));
        return Math.max(0L, rawMeters - traveled);
    }

    /** Returns formatted 1 Hz POSE telemetry string when throttle allows, else null. */
    String pollPoseLogLine(long nowMs) {
        VehiclePose p = latestPose;
        if (p == null) return null;
        if (lastDebugLogMs >= 0L && nowMs - lastDebugLogMs < 1000L) return null;
        lastDebugLogMs = nowMs;
        return "POSE: lat=" + round5(p.latDeg)
                + " lon=" + round5(p.lonDeg)
                + " brg=" + (p.hasBearing() ? Math.round(p.bearingDeg) : -1)
                + " spd=" + (p.hasSpeed() ? Math.round(p.speedMps * 10f) / 10f : -1f)
                + " age=" + Math.max(0L, nowMs - p.elapsedMs);
    }

    private static double round5(double v) {
        return Math.round(v * 100000.0) / 100000.0;
    }

    void stop() {
        if (registered && locationManager != null) {
            try { locationManager.removeUpdates(listener); } catch (Throwable ignored) {}
            registered = false;
        }
    }
}
