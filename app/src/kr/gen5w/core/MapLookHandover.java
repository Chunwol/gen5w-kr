package kr.gen5w.core;

import kr.gen5w.hud.Maneuver;
import kr.gen5w.map.CameraBridge;
import kr.gen5w.map.HafAipCameraReader;
import kr.gen5w.map.StockRoad;
import kr.gen5w.map.VehiclePose;

/**
 * Coordinates the 1 Hz background map look with the io thread without locks:
 * - At most one look in flight at any time (no queue build-up).
 * - Immutable input snapshot created on io and validated by epoch when the result returns, so a stale look
 *   (route stopped/restarted, stopping, guidance ended, HUD options changed, pose lost) cannot show an old item.
 * - Adjusts returned camera/zone/tunnel distances for the time the look took.
 * - While a slow look is in flight (longer than NaviAdapters' 3 s camera lease), keeps a camera still ahead
 *   refreshed by counting its distance down, bounded by {@link #MAX_SLOW_HOLD_MS} so a stuck map thread cannot
 *   hold an item forever.
 *
 * Pure Java 7, accessed only on the io thread (Request is immutable and safely published to the map thread).
 */
public final class MapLookHandover {
    /** Maximum time a slow/stuck map look can keep an existing item refreshed without a fresh look result. */
    public static final long MAX_SLOW_HOLD_MS = 8000L;
    /** Turning more than this during a slow look invalidates a camera found before the turn. */
    public static final double SLOW_LOOK_MAX_TURN_DEG = 45.0;
    private static final long MAX_COMPENSATE_MS = 15000L;
    private static final double MAX_COMPENSATE_M = 500.0;

    /** Immutable snapshot of io inputs handed to the map thread for one 1 Hz look. */
    public static final class Request {
        public final long seq;
        public final long epoch;
        public final long capturedMs;
        public final VehiclePose pose;
        public final boolean phoneGuiding;
        public final boolean mapMatchEnabled;
        public final HudOptions opts;
        public final Maneuver routeManeuver;
        public final long routeDistanceM;
        public final long routeUpdatedMs;
        public final int routeIcon;
        public final boolean schoolZoneActive;
        /** Where the stock engine had the car, null when it did not say. */
        public final StockRoad stockRoad;

        Request(long seq, long epoch, long capturedMs, VehiclePose pose, boolean phoneGuiding,
                boolean mapMatchEnabled, HudOptions opts, Maneuver routeManeuver,
                long routeDistanceM, long routeUpdatedMs, int routeIcon,
                boolean schoolZoneActive, StockRoad stockRoad) {
            this.seq = seq;
            this.epoch = epoch;
            this.capturedMs = capturedMs;
            this.pose = pose;
            this.phoneGuiding = phoneGuiding;
            this.mapMatchEnabled = mapMatchEnabled;
            this.opts = opts;
            this.routeManeuver = routeManeuver;
            this.routeDistanceM = routeDistanceM;
            this.routeUpdatedMs = routeUpdatedMs;
            this.routeIcon = routeIcon;
            this.schoolZoneActive = schoolZoneActive;
            this.stockRoad = stockRoad;
        }
    }

    /** Decision for a 1 Hz tick on io while a slow look is still in flight on the map thread. */
    public static final class SlowHold {
        public static final int CLEAR = 0;
        public static final int KEEP_CAMERA = 1;
        public static final int KEEP_NON_CAMERA = 2;

        public final int action;
        public final HafAipCameraReader.Ahead camera;

        private SlowHold(int action, HafAipCameraReader.Ahead camera) {
            this.action = action;
            this.camera = camera;
        }

        static SlowHold clear() { return new SlowHold(CLEAR, null); }
        static SlowHold keepNonCamera() { return new SlowHold(KEEP_NON_CAMERA, null); }
        static SlowHold keepCamera(HafAipCameraReader.Ahead cam) { return new SlowHold(KEEP_CAMERA, cam); }
    }

    private long nextSeq = 1L;
    private long epoch = 1L;
    private boolean inFlight;
    private long inFlightSeq;
    private long inFlightEpoch;
    private long inFlightStartedMs;

    private HafAipCameraReader.Camera heldCam;
    private double heldCamDistM;
    private float heldCamBearingDeg = Float.NaN;
    private long heldCamAtMs = -1L;
    private boolean heldRear;

    public long epoch() { return epoch; }

    public boolean isInFlight() { return inFlight; }

    /**
     * Marks any in-flight look stale and drops held slow-look camera state.
     * RoadTracker memory is not reset here (it manages time/distance gaps itself).
     */
    public void invalidate() {
        epoch++;
        clearHeldCamera();
    }

    /**
     * Attempts to start a new background map look. Returns null if a look is already in flight
     * so at most one look ever runs and no queue builds up.
     */
    public Request tryStart(long nowMs, VehiclePose pose, boolean phoneGuiding, boolean mapMatchEnabled,
            HudOptions opts, Maneuver routeManeuver, long routeDistanceM, long routeUpdatedMs,
            int routeIcon, boolean schoolZoneActive) {
        return tryStart(nowMs, pose, phoneGuiding, mapMatchEnabled, opts, routeManeuver, routeDistanceM, routeUpdatedMs,
                routeIcon, schoolZoneActive, null);
    }

    public Request tryStart(long nowMs, VehiclePose pose, boolean phoneGuiding, boolean mapMatchEnabled,
            HudOptions opts, Maneuver routeManeuver, long routeDistanceM, long routeUpdatedMs,
            int routeIcon, boolean schoolZoneActive, StockRoad stockRoad) {
        if (inFlight || pose == null || opts == null) return null;
        long seq = nextSeq++;
        inFlight = true;
        inFlightSeq = seq;
        inFlightEpoch = epoch;
        inFlightStartedMs = nowMs;
        return new Request(seq, epoch, nowMs, pose, phoneGuiding, mapMatchEnabled, opts,
                routeManeuver == null ? null : routeManeuver.copy(),
                routeDistanceM, routeUpdatedMs, routeIcon, schoolZoneActive, stockRoad);
    }

    /**
     * Called on io when a look finishes. Always clears the matching in-flight slot so subsequent ticks
     * can run, and returns true only when the result is still current and the service is not stopping.
     */
    public boolean acceptResult(long seq, long resultEpoch, boolean stopping) {
        if (inFlight && seq == inFlightSeq) {
            inFlight = false;
        }
        if (stopping) return false;
        return resultEpoch == epoch;
    }

    /** How long a zone start or end from a look that was not applied is still acted on. */
    public static final long LOST_PASS_KEEP_MS = 3000L;
    private HafAipCameraReader.SchoolZonePass lostPass;
    private long lostPassAtMs;

    /**
     * io: a look whose result is not applied may have crossed a zone start or end. The worker has already moved
     * its previous position past that stretch, so no later look sees the crossing again.
     */
    public void keepLostPass(HafAipCameraReader.SchoolZonePass pass, long atMs) {
        if (pass == null || !(pass.entryPassed || pass.exitPassed)) return;
        lostPass = pass;
        lostPassAtMs = atMs;
    }

    /** io: the crossing to act on now: this look's own, or else one kept from a look dropped just before. */
    public HafAipCameraReader.SchoolZonePass passToApply(HafAipCameraReader.SchoolZonePass own, long nowMs) {
        HafAipCameraReader.SchoolZonePass kept = lostPass;
        lostPass = null;
        if (own != null && (own.entryPassed || own.exitPassed)) return own;
        if (kept != null && nowMs >= lostPassAtMs && nowMs - lostPassAtMs <= LOST_PASS_KEEP_MS) return kept;
        return own;
    }

    /** Remembers the camera currently shown on io so a subsequent slow look can keep its lease alive. */
    public void rememberCamera(HafAipCameraReader.Ahead ahead, float bearingDeg, long atMs, boolean rearHold) {
        if (ahead == null || ahead.camera == null) {
            clearHeldCamera();
            return;
        }
        heldCam = ahead.camera;
        heldCamDistM = ahead.distM;
        heldCamBearingDeg = bearingDeg;
        heldCamAtMs = atMs;
        heldRear = rearHold;
    }

    public void clearHeldCamera() {
        heldCam = null;
        heldCamDistM = Double.NaN;
        heldCamBearingDeg = Float.NaN;
        heldCamAtMs = -1L;
        heldRear = false;
    }

    /**
     * Handles a 1 Hz tick on io while a map look is still running: keeps a still-ahead camera refreshed
     * across NaviAdapters' 3 s lease by counting down its distance, bounded by {@link #MAX_SLOW_HOLD_MS}.
     */
    public SlowHold slowTick(long nowMs, VehiclePose pose, boolean fresh, boolean stopping) {
        if (stopping || !fresh || pose == null || !inFlight || inFlightEpoch != epoch) {
            clearHeldCamera();
            return SlowHold.clear();
        }
        if (nowMs < inFlightStartedMs || nowMs - inFlightStartedMs > MAX_SLOW_HOLD_MS) {
            clearHeldCamera();
            return SlowHold.clear();
        }
        if (heldCam == null) {
            return SlowHold.keepNonCamera();
        }
        boolean standing = !pose.hasSpeed() || pose.speedMps < 2f;
        if (heldRear) {
            if (standing) {
                clearHeldCamera();
                return SlowHold.keepNonCamera();
            }
            if (straightDistanceM(pose, heldCam) < 50.0
                    && (!pose.hasBearing() || VehiclePose.angularDiffDeg(pose.bearingDeg, heldCam.headingDeg) <= 60.0)) {
                return SlowHold.keepCamera(new HafAipCameraReader.Ahead(heldCam, 0.0, 0.0));
            }
            clearHeldCamera();
            return SlowHold.keepNonCamera();
        }
        if (standing) {
            heldCamAtMs = nowMs;
            return SlowHold.keepCamera(new HafAipCameraReader.Ahead(heldCam, heldCamDistM, 0.0));
        }
        if (!pose.hasBearing() || Float.isNaN(heldCamBearingDeg)
                || VehiclePose.angularDiffDeg(pose.bearingDeg, heldCamBearingDeg) > CameraBridge.MAX_TURN_DEG) {
            clearHeldCamera();
            return SlowHold.clear();
        }
        long dtMs = heldCamAtMs >= 0L && nowMs > heldCamAtMs ? Math.min(5000L, nowMs - heldCamAtMs) : 0L;
        heldCamDistM -= pose.speedMps * (dtMs / 1000.0);
        heldCamAtMs = nowMs;
        if (!(heldCamDistM > 0.0)) {
            clearHeldCamera();
            return SlowHold.keepNonCamera();
        }
        return SlowHold.keepCamera(new HafAipCameraReader.Ahead(heldCam, heldCamDistM, 0.0));
    }

    /** Distance driven between snapshot capture and result application, accounting for slow map looks. */
    public static double drivenSince(VehiclePose snapPose, long capturedMs, VehiclePose currentPose, long applyMs) {
        long dtMs = applyMs - capturedMs;
        if (dtMs <= 0L) return 0.0;
        if (currentPose != null && currentPose.isValidCoordinate()
                && snapPose != null && snapPose.isValidCoordinate()
                && currentPose.elapsedMs > snapPose.elapsedMs) {
            VehiclePose p0 = snapPose.extrapolate(capturedMs);
            VehiclePose p1 = currentPose.extrapolate(applyMs);
            double d = VehiclePose.haversineMeters(p0.latDeg, p0.lonDeg, p1.latDeg, p1.lonDeg);
            if (d >= 0.0 && d <= MAX_COMPENSATE_M) return d;
        }
        float speed = currentPose != null && currentPose.hasSpeed() ? currentPose.speedMps
                : (snapPose != null && snapPose.hasSpeed() ? snapPose.speedMps : 0f);
        if (!(speed > 0f) || Float.isInfinite(speed)) return 0.0;
        return speed * (Math.min(MAX_COMPENSATE_MS, dtMs) / 1000.0);
    }

    /**
     * Adjusts a camera found at {@code capturedMs} for the distance driven before {@code applyMs}.
     * Returns null when the car has already passed the camera or turned sharply away during a slow look.
     */
    public static HafAipCameraReader.Ahead adjustCamera(HafAipCameraReader.Ahead found, VehiclePose snapPose,
            long capturedMs, VehiclePose currentPose, long applyMs) {
        if (found == null) return null;
        boolean movingNow = currentPose != null && currentPose.hasSpeed() && currentPose.speedMps >= 2f;
        if (movingNow && currentPose.hasBearing() && snapPose != null && snapPose.hasBearing()
                && applyMs - capturedMs >= 500L
                && VehiclePose.angularDiffDeg(currentPose.bearingDeg, snapPose.bearingDeg) > SLOW_LOOK_MAX_TURN_DEG) {
            return null;
        }
        double left = found.distM - drivenSince(snapPose, capturedMs, currentPose, applyMs);
        if (!(left > 0.0)) return null;
        return new HafAipCameraReader.Ahead(found.camera, left, found.bearingOffsetDeg);
    }

    private static double straightDistanceM(VehiclePose pose, HafAipCameraReader.Camera c) {
        double lat = c.latU / 360000.0, lon = c.lonU / 360000.0;
        double dy = (pose.latDeg - lat) * 111132.0;
        double dx = (pose.lonDeg - lon) * 111320.0 * Math.cos(Math.toRadians((pose.latDeg + lat) / 2.0));
        return Math.sqrt(dx * dx + dy * dy);
    }
}
