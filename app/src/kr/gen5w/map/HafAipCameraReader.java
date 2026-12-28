package kr.gen5w.map;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only reader for the OEM speed-camera layer (VIT_KOR_LE_TP.hafaip, FORMAT 02.01.07).
 *
 * Layout was recovered from libExSLNavi (CHafAip::Open/GetIndex/ReadParcel) and checked against
 * the real 2026.07 file (52,141 records, count equals the header value) and two on-car
 * UpdateCameraData log lines (type and speed equal, position within about 1 m). Pure Java 7,
 * no Android imports. Fails closed on any unknown version, coordinate type or bad bound; a
 * bad parcel yields no records instead of guesses. Memory is bounded by a 4-parcel LRU cache.
 *
 * Meaning of record kinds that is NOT verified: only (grp 0, type 1, sub 2/3) = section
 * start/end is confirmed. type 1/sub 0 is probably a fixed speed camera and type 3 appears
 * as "Cate 3" in the stock log. Other kinds are reported with their raw codes.
 */
public final class HafAipCameraReader implements Closeable {
    public static final String FILE_NAME = "VIT_KOR_LE_TP.hafaip";
    public static final int SUPPORTED_VERSION = 20107;
    /** Notice layer (school zones and other road notices) and hump layer (speed bumps): same record layout as TP. */
    public static final String NT_FILE_NAME = "VIT_KOR_LE_NT.hafaip";
    public static final String HM_FILE_NAME = "VIT_KOR_LE_HM.hafaip";
    public static final int NOTICE_VERSION = 20102;
    private static final int HDR_BYTES = 0x100;
    private static final int MAX_PARCEL_BYTES = 1024 * 1024;
    private static final int MAX_TABLE_ENTRIES = 1 << 20;
    private static final int CACHE_CAPACITY = 4;
    private static final double MAX_RADIUS_M = 2000.0;

    /** One camera record. Coordinates are in HAF units (1/360000 degree). */
    public static final class Camera {
        public final int lonU, latU, headingDeg, speedKmh, type, sub, grp, id;
        /**
         * Rear-photographing camera ("IsRearRecognition"): record flag b1 bit 1, which libExSLNavi
         * CHafAip::ReadParcel copies to stRecord+0x44 for file versions above 0x4E8A and SetAipInfo
         * (0x325eb78) to stAlertData+0x89; the engine log prints that field as IsRearRecognition.
         */
        public final boolean rear;
        /** Id of the road the record belongs to (record tail), 0 when absent; see HafMapReader.recordEdge. */
        public final int linkId;

        Camera(int lonU, int latU, int headingDeg, int speedKmh, int type, int sub, int grp, int id) {
            this(lonU, latU, headingDeg, speedKmh, type, sub, grp, id, false);
        }

        public Camera(int lonU, int latU, int headingDeg, int speedKmh, int type, int sub, int grp, int id, boolean rear) {
            this(lonU, latU, headingDeg, speedKmh, type, sub, grp, id, rear, 0);
        }

        public Camera(int lonU, int latU, int headingDeg, int speedKmh, int type, int sub, int grp, int id, boolean rear, int linkId) {
            this.lonU = lonU; this.latU = latU; this.headingDeg = headingDeg; this.speedKmh = speedKmh;
            this.type = type; this.sub = sub; this.grp = grp; this.id = id; this.rear = rear; this.linkId = linkId;
        }

        public boolean isSectionStart() { return grp == 0 && type == 1 && sub == 2; }
        public boolean isSectionEnd() { return grp == 0 && type == 1 && sub == 3; }
        /** Records with an unknown purpose that are never reported as cameras (junction clusters). */
        public boolean isReportable() { return !(grp == 0 && type == 0); }
    }

    /** A camera that lies ahead of the vehicle. */
    public static final class Ahead {
        public final Camera camera;
        public final double distM;
        public final double bearingOffsetDeg;

        public Ahead(Camera camera, double distM, double bearingOffsetDeg) {
            this.camera = camera; this.distM = distM; this.bearingOffsetDeg = bearingOffsetDeg;
        }
    }

    public interface AheadFilter {
        /** Called first with a NaN distance (record kind only), then with the route distance. */
        boolean accepts(Camera camera, double distanceM);
    }

    private final String status;
    private final RandomAccessFile file;
    private final long fileLen;
    private final int minLonU, minLatU, maxLonU, maxLatU;
    private final int bx, by, px, py, bw, bh, pw, ph;
    private final long[] blockTable;
    private final boolean wideTail;
    /** Record flag b1 bit 1 means a rear camera only in files newer than 0x4E8A (the TP layer, 0x4E8B). */
    private final boolean rearFlag;
    private final LinkedHashMap<Integer, Camera[]> cache = new LinkedHashMap<Integer, Camera[]>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, Camera[]> e) { return size() > CACHE_CAPACITY; }
    };

    private HafAipCameraReader(String status) {
        this.status = status; this.file = null; this.fileLen = 0;
        minLonU = minLatU = maxLonU = maxLatU = 0;
        bx = by = px = py = bw = bh = pw = ph = 1;
        blockTable = new long[0]; wideTail = false; rearFlag = false;
    }

    private HafAipCameraReader(RandomAccessFile f, long len, int[] box, int[] grid, long[] table, boolean wide,
                               boolean rearFlag) {
        this.status = "ok"; this.file = f; this.fileLen = len;
        minLonU = box[0]; minLatU = box[1]; maxLonU = box[2]; maxLatU = box[3];
        bx = grid[0]; by = grid[1]; px = grid[2]; py = grid[3];
        bw = (maxLonU - minLonU) / bx; bh = (maxLatU - minLatU) / by;
        pw = bw / px; ph = bh / py;
        blockTable = table; wideTail = wide; this.rearFlag = rearFlag;
    }

    public boolean isAvailable() { return file != null; }
    public String getStatus() { return status; }

    /** Picks the active bank from /oem_data/map_index.cfg like HafMapReader, then tries the other. */
    public static HafAipCameraReader openDefault() {
        return openDefault(FILE_NAME, SUPPORTED_VERSION);
    }

    /** Same bank choice as {@link #openDefault()} for another layer with the TP record layout. */
    public static HafAipCameraReader openDefault(String fileName, int version) {
        String bank = HafMapReader.readBankIndex(new File("/oem_data/map_index.cfg"));
        File first = "1".equals(bank) ? new File("/storage/navi2/navi") : new File("/storage/navi/navi");
        File second = "1".equals(bank) ? new File("/storage/navi/navi") : new File("/storage/navi2/navi");
        HafAipCameraReader r = open(first, fileName, version);
        if (r.isAvailable() || !second.isDirectory()) return r;
        String firstStatus = r.getStatus();
        HafAipCameraReader alt = open(second, fileName, version);
        return alt.isAvailable() ? alt : new HafAipCameraReader("first=" + firstStatus + ";alt=" + alt.getStatus());
    }

    /** root is the directory that contains DATA/NATION/KOR (or the KOR directory's flat equivalent). */
    public static HafAipCameraReader open(File root) {
        return open(root, FILE_NAME, SUPPORTED_VERSION);
    }

    public static HafAipCameraReader open(File root, String fileName, int version) {
        if (root == null || !root.isDirectory()) return new HafAipCameraReader("absent");
        File f = new File(root, "DATA/NATION/KOR/" + fileName);
        if (!f.isFile()) f = new File(root, fileName);
        if (!f.isFile()) return new HafAipCameraReader(FILE_NAME.equals(fileName) ? "missing_tp" : "missing");
        if (!f.canRead()) return new HafAipCameraReader("eacces");
        return openFile(f, version);
    }

    public static HafAipCameraReader openFile(File f) {
        return openFile(f, SUPPORTED_VERSION);
    }

    public static HafAipCameraReader openFile(File f, int version) {
        RandomAccessFile r = null;
        try {
            r = new RandomAccessFile(f, "r");
            long len = r.length();
            if (len < HDR_BYTES) { r.close(); return new HafAipCameraReader("short_header"); }
            byte[] h = new byte[HDR_BYTES];
            r.readFully(h);
            int ver = parseVersion(h);
            if (ver != version) { r.close(); return new HafAipCameraReader("unsupported_version=" + ver); }
            if (((h[0x93] & 0xff) >> 5) == 0) { r.close(); return new HafAipCameraReader("bessel_coords"); }
            long tableOff = (i32(h, 0x84) & 0xffffffffL) * 4L;
            int[] box = {i32(h, 0x94), i32(h, 0x98), i32(h, 0x9c), i32(h, 0xa0)};
            int[] grid = {u16(h, 0xa4), u16(h, 0xa6), u16(h, 0xa8), u16(h, 0xaa)};
            if (grid[0] <= 0 || grid[1] <= 0 || grid[2] <= 0 || grid[3] <= 0
                    || (long) grid[0] * grid[1] > MAX_TABLE_ENTRIES
                    || (long) grid[0] * grid[1] * grid[2] * grid[3] > (1L << 31) - 1) {
                r.close(); return new HafAipCameraReader("bad_grid");
            }
            if (box[2] <= box[0] || box[3] <= box[1]
                    || (box[2] - box[0]) / grid[0] / grid[2] <= 0 || (box[3] - box[1]) / grid[1] / grid[3] <= 0) {
                r.close(); return new HafAipCameraReader("bad_bbox");
            }
            int nblk = grid[0] * grid[1];
            if (tableOff < HDR_BYTES || tableOff + 4L * nblk > len) { r.close(); return new HafAipCameraReader("bad_table"); }
            byte[] tb = new byte[4 * nblk];
            r.seek(tableOff);
            r.readFully(tb);
            long[] table = new long[nblk];
            for (int i = 0; i < nblk; i++) table[i] = i32(tb, 4 * i) & 0xffffffffL;
            boolean wide = (h[0x92] & 0x20) != 0;
            return new HafAipCameraReader(r, len, box, grid, table, wide, ver > 0x4E8A);
        } catch (IOException e) {
            closeQuiet(r);
            return new HafAipCameraReader("io:" + e.getClass().getSimpleName());
        } catch (RuntimeException e) {
            closeQuiet(r);
            return new HafAipCameraReader("exception:" + e.getClass().getSimpleName());
        }
    }

    @Override public synchronized void close() { closeQuiet(file); cache.clear(); }

    /** Nearest reportable camera in front of the vehicle, or null. Heading must be a valid bearing. */
    public synchronized Ahead nearestAhead(VehiclePose pose, double rangeM, double bearingTolDeg, double headingTolDeg) {
        if (file == null || pose == null || !pose.isValidCoordinate() || !pose.hasBearing()) return null;
        List<Camera> near = camerasNear(pose.lonDeg, pose.latDeg, rangeM);
        double cosLat = Math.max(0.1, Math.cos(Math.toRadians(pose.latDeg)));
        Ahead best = null;
        for (int i = 0; i < near.size(); i++) {
            Camera c = near.get(i);
            if (!c.isReportable()) continue;
            double dxM = (c.lonU / 360000.0 - pose.lonDeg) * 111320.0 * cosLat;
            double dyM = (c.latU / 360000.0 - pose.latDeg) * 111132.0;
            double dist = Math.sqrt(dxM * dxM + dyM * dyM);
            if (dist > rangeM) continue;
            double bearing = Math.toDegrees(Math.atan2(dxM, dyM));
            double off = angleDiff(bearing, pose.bearingDeg);
            // Nearby cameras can sit off the side of the lane, but a passed
            // camera must not become eligible again within the 15 m radius.
            if (Math.abs(off) > (dist <= 15.0 ? 90.0 : bearingTolDeg)) continue;
            if (Math.abs(angleDiff(c.headingDeg, pose.bearingDeg)) > headingTolDeg) continue;
            if (best == null || dist < best.distM) best = new Ahead(c, dist, off);
        }
        return best;
    }

    /** Camera confirmed on the connected approach, stopping before an unknown
     * route branch. This also follows curved links outside a forward cone. */
    public synchronized Ahead nearestOnApproach(VehiclePose pose, double rangeM, HafMapReader roads,
            AheadFilter filter) {
        return nearestOnApproach(pose, rangeM, roads, filter, null);
    }

    public synchronized Ahead nearestOnApproach(VehiclePose pose, double rangeM, HafMapReader roads,
            AheadFilter filter, RoadGraphSource.RouteStep route) {
        return nearestOnApproach(pose, rangeM, roads, filter, route, 0.0);
    }

    /** @param passThroughM see {@link HafMapReader#distanceOnApproach(RoadGraphSource.EdgeMatch,
     *        RoadGraphSource.EdgeMatch, double, RoadGraphSource.RouteStep, double)} */
    public synchronized Ahead nearestOnApproach(VehiclePose pose, double rangeM, HafMapReader roads,
            AheadFilter filter, RoadGraphSource.RouteStep route, double passThroughM) {
        return nearestOnApproach(pose, rangeM, roads, filter, route, passThroughM, null);
    }

    /** @param here the road the car is on ({@link RoadTracker}), or null for the nearest one */
    public synchronized Ahead nearestOnApproach(VehiclePose pose, double rangeM, HafMapReader roads,
            AheadFilter filter, RoadGraphSource.RouteStep route, double passThroughM, RoadGraphSource.EdgeMatch here) {
        if (roads == null || !roads.isAvailable() || pose == null || !pose.hasBearing()) return null;
        RoadGraphSource.EdgeMatch start = here != null ? here : route != null && route.source == roads
                ? route.start : roads.snap(pose, 20.0, 30.0);
        if (start == null || start.confidence < 0.5f) return null;
        Ahead best = null;
        List<Forked> forked = null;
        for (Camera c : camerasNear(pose.lonDeg, pose.latDeg, rangeM)) {
            if (!c.isReportable()) continue;
            // NaN distance = record-kind check only; dense layers skip the snap for unwanted kinds.
            if (filter != null && !filter.accepts(c, Double.NaN)) continue;
            // The record names its road. Only the camera layer (rearFlag files) names the direction as well.
            RoadGraphSource.EdgeMatch target = roads.recordEdge(c.lonU, c.latU, c.headingDeg, c.linkId, rearFlag);
            if (target == null) target = roads.snap(new VehiclePose(c.latU / 360000.0, c.lonU / 360000.0,
                    (float)c.headingDeg, Float.NaN, Float.NaN, pose.elapsedMs), 20.0, 30.0);
            if (target == null || target.confidence < 0.5f) continue;
            double distance = roads.distanceOnApproach(start, target, rangeM, route, passThroughM);
            if (Double.isNaN(distance) && passThroughM > 0) {
                long[] fork = new long[4];
                double d = roads.distanceOnApproachFork(start, target, rangeM, route, passThroughM, fork);
                if (!Double.isNaN(d) && (filter == null || filter.accepts(c, d))) {
                    if (forked == null) forked = new ArrayList<Forked>();
                    forked.add(new Forked(c, d, fork, angleDiff(target.headingDeg, pose.bearingDeg)));
                }
                continue;
            }
            if (!Double.isNaN(distance) && (filter == null || filter.accepts(c, distance))
                    && (best == null || distance < best.distM)) {
                best = new Ahead(c, distance, angleDiff(target.headingDeg, pose.bearingDeg));
            }
        }
        Forked f = forked == null ? null : sameOnEveryBranch(forked);
        if (f != null && (best == null || f.distM < best.distM)) best = new Ahead(f.camera, f.distM, f.offsetDeg);
        return best;
    }

    /**
     * The nearest record ahead when the roads the car could be on agree about it: those with such a record at about
     * this distance hold at least {@code minShare}. For warnings that must rather stay silent than be wrong (bumps,
     * school zones), beside an underpass where the car could be on either road.
     */
    public synchronized Ahead nearestAgreed(VehiclePose pose, double rangeM, HafMapReader roads, AheadFilter filter,
            RoadGraphSource.RouteStep route, double passThroughM, RoadTracker.Fix fix, double minShare) {
        if (fix == null) return null;
        Ahead best = nearestOnApproach(pose, rangeM, roads, filter, route, passThroughM, fix.road);
        if (best == null) return null;
        double agree = fix.shares[0], left = 1.0 - agree;
        for (int i = 1; i < fix.roads.length && agree < minShare && agree + left >= minShare; i++) {
            Ahead other = nearestOnApproach(pose, rangeM + FORK_SAME_WARNING_M, roads, filter, route, passThroughM, fix.roads[i]);
            if (other != null && Math.abs(other.distM - best.distM) <= FORK_SAME_WARNING_M) agree += fix.shares[i];
            left -= fix.shares[i];
        }
        return agree >= minShare ? best : null;
    }

    /** Along-road distance (m) within which the cameras of the branches of one fork count as the same warning. */
    public static final double FORK_SAME_WARNING_M = 40.0;
    /** Lateral bound (m) from the driven track for school-zone entry and opposite-exit records. */
    public static final double ZONE_TRACK_MAX_M = 30.0;
    /** Maximum heading difference (deg) for entry (vs car heading) and exit (vs opposite heading). */
    public static final double ZONE_HEADING_TOL_DEG = 45.0;
    /** Minimum heading difference (deg) for an opposite-direction exit record (~180 deg off; ignores +-90 deg side streets). */
    public static final double ZONE_OPPOSITE_MIN_DEG = 180.0 - ZONE_HEADING_TOL_DEG;
    /** Maximum plausible segment length (m) between two consecutive poses; longer steps are treated as GPS jumps. */
    public static final double ZONE_MAX_SEG_M = 250.0;
    /** Small endpoint tolerance (m) for HAF 0.31 m grid quantization right at the record. */
    private static final double ZONE_PASS_TOL_M = 1.0;

    /** Result of geometric track crossing checks for school-zone entry (same direction) and exit (opposite). */
    public static final class SchoolZonePass {
        public static final SchoolZonePass NONE = new SchoolZonePass(
                false, Integer.MIN_VALUE, false, Integer.MIN_VALUE);
        public final boolean entryPassed;
        public final int entryId;
        public final boolean exitPassed;
        public final int exitId;

        public SchoolZonePass(boolean entryPassed, int entryId, boolean exitPassed, int exitId) {
            this.entryPassed = entryPassed;
            this.entryId = entryId;
            this.exitPassed = exitPassed;
            this.exitId = exitId;
        }
    }

    /** Precomputed local tangent-plane geometry for one movement segment {@code prev -> now}. */
    private static final class TrackStep {
        final double nowLonDeg, nowLatDeg, mLon, mLat;
        final float bearingDeg;
        final double fx, fy;
        final boolean hasSeg;
        final double p0x, p0y, ux, uy, segLen;

        TrackStep(VehiclePose prev, VehiclePose now) {
            this.nowLonDeg = now.lonDeg;
            this.nowLatDeg = now.latDeg;
            this.bearingDeg = now.bearingDeg;
            double cosLat = Math.max(0.1, Math.cos(Math.toRadians(now.latDeg)));
            this.mLon = 111320.0 * cosLat;
            this.mLat = 111132.0;
            double rad = Math.toRadians(now.bearingDeg);
            this.fx = Math.sin(rad);
            this.fy = Math.cos(rad);
            boolean seg = false;
            double x0 = 0.0, y0 = 0.0, uX = 0.0, uY = 0.0, len = 0.0;
            if (prev != null && prev.isValidCoordinate()) {
                x0 = (prev.lonDeg - now.lonDeg) * mLon;
                y0 = (prev.latDeg - now.latDeg) * mLat;
                double sx = -x0, sy = -y0;
                len = Math.sqrt(sx * sx + sy * sy);
                if (len >= 0.5 && len <= ZONE_MAX_SEG_M) {
                    seg = true;
                    uX = sx / len;
                    uY = sy / len;
                }
            }
            this.hasSeg = seg;
            this.p0x = x0;
            this.p0y = y0;
            this.ux = uX;
            this.uy = uY;
            this.segLen = len;
        }
    }

    /**
     * Shared geometric crossing helper for school-zone entry ({@code opposite == false}, record heading within
     * {@link #ZONE_HEADING_TOL_DEG} of car heading) and exit ({@code opposite == true}, record heading within
     * {@link #ZONE_HEADING_TOL_DEG} of the opposite direction, i.e. >= {@link #ZONE_OPPOSITE_MIN_DEG}).
     * Passes when perpendicular distance <= {@link #ZONE_TRACK_MAX_M} and either the closest point lies on the
     * movement segment or the car moved from before the record to beyond it along its heading.
     *
     * @return along-segment progress (> 0) when passed, or {@code Double.NaN} otherwise
     */
    private static double passedOnSegment(Camera c, TrackStep step, boolean opposite) {
        if (!step.hasSeg) return Double.NaN;
        double diff = VehiclePose.angularDiffDeg(c.headingDeg, step.bearingDeg);
        if (opposite ? diff < ZONE_OPPOSITE_MIN_DEG : diff > ZONE_HEADING_TOL_DEG) return Double.NaN;
        double cx = (c.lonU / 360000.0 - step.nowLonDeg) * step.mLon;
        double cy = (c.latU / 360000.0 - step.nowLatDeg) * step.mLat;
        double vx = cx - step.p0x, vy = cy - step.p0y;
        double alongSeg = vx * step.ux + vy * step.uy;
        double crossSeg = Math.abs(vx * step.uy - vy * step.ux);
        if (crossSeg > ZONE_TRACK_MAX_M) return Double.NaN;
        if (alongSeg > 0.0 && alongSeg <= step.segLen + ZONE_PASS_TOL_M) {
            return alongSeg;
        }
        double aheadPrev = vx * step.fx + vy * step.fy;
        double aheadNow = cx * step.fx + cy * step.fy;
        double crossNow = Math.abs(cx * step.fy - cy * step.fx);
        if (crossNow <= ZONE_TRACK_MAX_M && aheadPrev > 0.0 && aheadNow <= ZONE_PASS_TOL_M
                && (aheadPrev - aheadNow) >= 0.5) {
            return Math.max(0.001, Math.min(step.segLen, alongSeg));
        }
        return Double.NaN;
    }

    /**
     * Checks nearby records for a school-zone entry record (same heading within 45 deg) or opposite-direction
     * exit record (opposite heading within 45 deg) geometrically passed on the step from {@code prev} to {@code now}.
     * Ignores implausibly long segments (> {@link #ZONE_MAX_SEG_M}) and +-90 deg side-street records.
     */
    public synchronized SchoolZonePass schoolZonePass(VehiclePose prev, VehiclePose now, AheadFilter filter,
            EntryRoad entryRoad) {
        if (file == null || prev == null || !prev.isValidCoordinate()
                || now == null || !now.isValidCoordinate() || !now.hasBearing()) {
            return SchoolZonePass.NONE;
        }
        double moved = VehiclePose.haversineMeters(prev.latDeg, prev.lonDeg, now.latDeg, now.lonDeg);
        if (moved < 0.5 || moved > ZONE_MAX_SEG_M) return SchoolZonePass.NONE;
        double radius = moved + ZONE_TRACK_MAX_M + 15.0;
        return schoolZonePass(camerasNear(now.lonDeg, now.latDeg, radius), prev, now, filter, entryRoad);
    }

    /**
     * Which entry records belong to the driven road. Passing near a record is not enough: replaying the drives of
     * 2026-12-24 and 12-28, a record of a road below the expressway and one of a side road both lay within 30 m of the
     * track with a similar heading while the stock engine stayed silent. In every zone the stock engine did show, the
     * record's road id was the driven road's id.
     */
    public static final class EntryRoad {
        final int linkBefore, linkNow, agreedAheadId;

        /**
         * @param linkBefore record link id (HafMapReader.recordLinkId) of the road at the previous look, 0 = unknown
         * @param linkNow the same for this look
         * @param agreedAheadId id of the record last seen ahead on the driven road (a short link may be skipped
         *        between two looks), {@code Integer.MIN_VALUE} = none
         */
        public EntryRoad(int linkBefore, int linkNow, int agreedAheadId) {
            this.linkBefore = linkBefore; this.linkNow = linkNow; this.agreedAheadId = agreedAheadId;
        }

        boolean owns(Camera c) {
            return (c.linkId != 0 && (c.linkId == linkNow || c.linkId == linkBefore))
                    || (agreedAheadId != Integer.MIN_VALUE && c.id == agreedAheadId);
        }
    }

    /** Pure track check against candidate records (unit tested without a map file). */
    public static SchoolZonePass schoolZonePass(List<Camera> candidates, VehiclePose prev, VehiclePose now,
            AheadFilter filter, EntryRoad entryRoad) {
        if (candidates == null || candidates.isEmpty() || prev == null || !prev.isValidCoordinate()
                || now == null || !now.isValidCoordinate() || !now.hasBearing()) {
            return SchoolZonePass.NONE;
        }
        TrackStep step = new TrackStep(prev, now);
        if (!step.hasSeg) return SchoolZonePass.NONE;
        boolean entryPassed = false;
        int entryId = Integer.MIN_VALUE;
        double bestEntryAlong = -1.0;
        boolean exitPassed = false;
        int exitId = Integer.MIN_VALUE;
        double bestExitAlong = -1.0;
        for (int i = 0; i < candidates.size(); i++) {
            Camera c = candidates.get(i);
            if (filter != null && !filter.accepts(c, Double.NaN)) continue;
            double entryAlong = entryRoad != null && entryRoad.owns(c) ? passedOnSegment(c, step, false) : Double.NaN;
            if (!Double.isNaN(entryAlong) && entryAlong > bestEntryAlong) {
                entryPassed = true;
                entryId = c.id;
                bestEntryAlong = entryAlong;
            }
            double exitAlong = passedOnSegment(c, step, true);
            if (!Double.isNaN(exitAlong) && exitAlong > bestExitAlong) {
                exitPassed = true;
                exitId = c.id;
                bestExitAlong = exitAlong;
            }
        }
        if (!entryPassed && !exitPassed) return SchoolZonePass.NONE;
        return new SchoolZonePass(entryPassed, entryId, exitPassed, exitId);
    }

    /** A camera reached on one branch of an unresolved fork (HafMapReader.distanceOnApproachFork). */
    public static final class Forked {
        public final Camera camera;
        public final double distM;
        public final long parcelKey, node;
        public final int branch, branches;
        final double offsetDeg;
        public Forked(Camera camera, double distM, long[] fork, double offsetDeg) {
            this.camera = camera; this.distM = distM;
            this.parcelKey = fork[0]; this.node = fork[1]; this.branch = (int) fork[2]; this.branches = (int) fork[3];
            this.offsetDeg = offsetDeg;
        }
    }

    /**
     * The nearest forked camera whose warning waits on every branch of its fork: a camera of the same kind and limit
     * on each branch, all within FORK_SAME_WARNING_M of each other. Then the warning is right whichever branch the
     * car takes. Car 2026-12-22 08:28: a ramp met its main road at a -5/+9 degree split with one 60 km/h camera on
     * each branch 11 m apart; the walk stopped at the split and the warning came 42 m before the camera.
     */
    public static Forked sameOnEveryBranch(List<Forked> forked) {
        Forked best = null;
        for (Forked f : forked) {
            if (f.branches < 2 || f.branch < 0) continue;
            boolean all = true;
            for (int b = 0; b < f.branches && all; b++) {
                if (b == f.branch) continue;
                boolean found = false;
                for (Forked g : forked) {
                    if (g.parcelKey == f.parcelKey && g.node == f.node && g.branch == b && sameWarning(f.camera, g.camera)
                            && Math.abs(g.distM - f.distM) <= FORK_SAME_WARNING_M) { found = true; break; }
                }
                all = found;
            }
            if (all && (best == null || f.distM < best.distM)) best = f;
        }
        return best;
    }

    static boolean sameWarning(Camera a, Camera b) {
        return a.grp == b.grp && a.type == b.type && a.sub == b.sub && a.speedKmh == b.speedKmh && a.rear == b.rear;
    }

    /** All cameras within radiusM of the point (no direction filter). */
    public synchronized List<Camera> camerasNear(double lonDeg, double latDeg, double radiusM) {
        List<Camera> out = new ArrayList<Camera>();
        if (file == null || !(radiusM > 0.0) || radiusM > MAX_RADIUS_M) return out;
        double cosLat = Math.max(0.1, Math.cos(Math.toRadians(latDeg)));
        int lon = (int) Math.round(lonDeg * 360000.0), lat = (int) Math.round(latDeg * 360000.0);
        int dLon = (int) Math.ceil(radiusM / (111320.0 * cosLat) * 360000.0);
        int dLat = (int) Math.ceil(radiusM / 111132.0 * 360000.0);
        int gx0 = cell(lon - dLon, minLonU, pw), gx1 = cell(lon + dLon, minLonU, pw);
        int gy0 = cell(lat - dLat, minLatU, ph), gy1 = cell(lat + dLat, minLatU, ph);
        int maxGx = bx * px, maxGy = by * py;
        gx0 = Math.max(0, gx0); gy0 = Math.max(0, gy0);
        gx1 = Math.min(maxGx - 1, gx1); gy1 = Math.min(maxGy - 1, gy1);
        if ((long) (gx1 - gx0 + 1) * (gy1 - gy0 + 1) > 16) return out;
        for (int gy = gy0; gy <= gy1; gy++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                Camera[] recs = parcel(gx, gy);
                for (int i = 0; i < recs.length; i++) {
                    Camera c = recs[i];
                    if (Math.abs(c.lonU - lon) <= dLon && Math.abs(c.latU - lat) <= dLat) out.add(c);
                }
            }
        }
        return out;
    }

    /** Own floor division: Math.floorDiv needs API 24 and the head unit runs API 19. */
    private static int cell(int v, int min, int size) {
        long a = (long) v - min;
        long q = a / size;
        if (a % size != 0 && a < 0) q--;
        return (int) q;
    }

    private static final Camera[] NONE = new Camera[0];

    private Camera[] parcel(int gx, int gy) {
        int key = gy * 65536 + gx;
        Camera[] hit = cache.get(key);
        if (hit != null) return hit;
        Camera[] decoded;
        try { decoded = readParcel(gx, gy); }
        catch (IOException e) { decoded = NONE; }
        catch (RuntimeException e) { decoded = NONE; }
        cache.put(key, decoded);
        return decoded;
    }

    private Camera[] readParcel(int gx, int gy) throws IOException {
        if (gx < 0 || gy < 0 || gx >= bx * px || gy >= by * py) return NONE;
        int bxI = gx / px, byI = gy / py, pxI = gx % px, pyI = gy % py;
        long blockOff = blockTable[byI * bx + bxI];
        if (blockOff == 0xffffffffL) return NONE;
        long entryPos = blockOff * 4L + 8L * (pyI * px + pxI);
        if (entryPos < 0 || entryPos + 8 > fileLen) return NONE;
        byte[] e = new byte[8];
        file.seek(entryPos);
        file.readFully(e);
        long off = (i32(e, 0) & 0xffffffffL) * 4L;
        long size = (i32(e, 4) & 0xffffffffL) * 2L;
        if ((i32(e, 0) == -1) || size == 0 || size < 16 || size > MAX_PARCEL_BYTES || off + size > fileLen) return NONE;
        byte[] d = new byte[(int) size];
        file.seek(off);
        file.readFully(d);
        int n = u16(d, 0) & 0x3fff;
        int oLon = i32(d, 4), oLat = i32(d, 8);
        List<Camera> out = new ArrayList<Camera>(n);
        int p = 16;
        for (int i = 0; i < n; i++) {
            if (p + 12 > d.length) return NONE;
            int b0 = d[p] & 0xff, b1 = d[p + 1] & 0xff;
            p += 2;
            int type = b0 & 0x1f, sub = (b0 >> 5) & 3, grp = b0 >> 7;
            int x = u16(d, p), y = u16(d, p + 2), w = u16(d, p + 4);
            int id = i32(d, p + 6);
            p += 10;
            int val = 0, linkId = 0;
            if ((b1 & 0x08) == 0) { if (p + 2 > d.length) return NONE; val = u16(d, p); p += 2; }
            if ((b1 & 0x40) == 0) p += 6;
            if ((b1 & 0x20) == 0) {
                if (p + 4 > d.length) return NONE;
                linkId = i32(d, p);
                p += wideTail ? 8 : 4;
            }
            if (p > d.length) return NONE;
            out.add(new Camera(oLon + x, oLat + y, w & 0x1ff, val & 0x1ff, type, sub, grp, id, rearFlag && (b1 & 0x02) != 0, linkId));
        }
        return out.toArray(new Camera[out.size()]);
    }

    /** Signed smallest difference a - b in (-180, 180]. */
    static double angleDiff(double a, double b) {
        double d = ((a - b) % 360.0 + 540.0) % 360.0 - 180.0;
        return d == -180.0 ? 180.0 : d;
    }

    private static int parseVersion(byte[] h) {
        String prefix = "FORMAT_VERSION_";
        for (int i = 0; i < prefix.length(); i++) if (h[i] != (byte) prefix.charAt(i)) return -1;
        int v = 0, parts = 0, cur = 0, digits = 0;
        for (int i = prefix.length(); i < 0x30; i++) {
            int c = h[i] & 0xff;
            if (c >= '0' && c <= '9') { cur = cur * 10 + (c - '0'); digits++; if (digits > 3) return -1; }
            else if (c == '.' || c == 0) {
                if (digits == 0) return -1;
                v = v * 100 + cur; parts++; cur = 0; digits = 0;
                if (c == 0) break;
            } else return -1;
        }
        return parts == 3 ? v : -1;
    }

    private static int u16(byte[] b, int o) { return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8); }
    private static int i32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8) | ((b[o + 2] & 0xff) << 16) | ((b[o + 3] & 0xff) << 24);
    }
    private static void closeQuiet(Closeable c) { if (c != null) try { c.close(); } catch (IOException ignored) { } }
}
