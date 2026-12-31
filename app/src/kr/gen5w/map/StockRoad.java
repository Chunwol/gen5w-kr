package kr.gen5w.map;

import java.io.DataInputStream;
import java.io.IOException;

/**
 * The road the stock navigation engine has matched the car to (its position record, sent by StockRoadForwarder in
 * com.mnsoft.navi). The engine has the car's gyro and wheel speed besides GPS, which our own RoadTracker lacks.
 * Immutable.
 */
public final class StockRoad {
    /** Values of one record, in NaviPosition's order. */
    public static final int VALUES = 14;
    public static final int OK = 0, SWITCHED_OFF = -10;
    /** An older record says nothing about the road the car is on now. */
    public static final long MAX_AGE_MS = 2500L;

    public final long captureMs;
    public final int status;
    /** Matched place, 1/360000 degree, on the road itself. */
    public final int lonU, latU;
    /** Raw engine values, logged only: their units are not confirmed. */
    public final int heading, speed, roadType, linkType, positionType;
    public final long parcel, link;
    /** The car drives towards the last point of the link. */
    public final boolean forward;
    public final boolean overpass, underpass;

    StockRoad(long captureMs, int status, long[] v) {
        this.captureMs = captureMs;
        this.status = status;
        boolean ok = v != null;
        lonU = ok ? (int) v[0] : 0;
        latU = ok ? (int) v[1] : 0;
        heading = ok ? (int) v[2] : 0;
        speed = ok ? (int) v[3] : 0;
        parcel = ok ? v[4] : -1L;
        link = ok ? v[5] : -1L;
        forward = ok && v[6] != 0L;
        positionType = ok ? (int) v[9] : 0;
        overpass = ok && v[10] != 0L;
        underpass = ok && v[11] != 0L;
        roadType = ok ? (int) v[12] : 0;
        linkType = ok ? (int) v[13] : 0;
    }

    /** Reads the part behind "SRD1" and the length, or returns null for anything malformed. */
    public static StockRoad read(DataInputStream in, int length) throws IOException {
        if (length != 12 && length != 12 + 8 * VALUES) return null;
        long captureMs = in.readLong();
        int status = in.readInt();
        long[] v = null;
        if (length > 12) {
            v = new long[VALUES];
            for (int i = 0; i < VALUES; i++) v[i] = in.readLong();
        }
        return captureMs < 0L || (status == OK) != (v != null) ? null : new StockRoad(captureMs, status, v);
    }

    /** Usable for a look at {@code nowMs}. */
    public boolean fresh(long nowMs) {
        return status == OK && nowMs >= captureMs && nowMs - captureMs <= MAX_AGE_MS;
    }

    /** The car clearly drives against the road's way: then its direction, or the road, is not what we take it for. A turn
     * or a bend that the satellite heading follows late stays well below this. */
    public static boolean against(double roadDeg, VehiclePose pose) {
        return pose != null && pose.hasBearing() && pose.hasSpeed() && pose.speedMps >= 5f
                && VehiclePose.angularDiffDeg(roadDeg, pose.bearingDeg) > 120.0;
    }

    /** The link's number inside its parcel: bucket << 21 | road << 9 | piece, as HafMapReader counts them. */
    int linkId() { return link >>> 25 != 0L ? -1 : (int) link; }

    public String statusName() {
        switch (status) {
            case OK: return "ok";
            case -1: return "not_loaded";
            case -2: return "other_engine";
            case -3: return "not_ready";
            case -4: return "no_road";
            case -5: return "overrun";
            case SWITCHED_OFF: return "off_after_crash";
            default: return "status_" + status;
        }
    }
}
