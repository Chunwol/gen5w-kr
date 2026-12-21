package kr.gen5w.map;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Read-only reader for the posted speed limits of the OEM ADAS layer (VIT_KOR_ADAS.hafaip, FORMAT 01.07.03).
 *
 * Layout recovered from libExSLNavi (CAdasDalParcel::Load / record scan / AllAdasDataInfo speed decode) and checked
 * against the real 2026.07 file: 1,986,108 records in 14,062 parcels, 30/50/60/40 km/h make up 92% of them, so they
 * are per-link limits and not the four road-class defaults of CRouteItem::GetSpeedLimit
 * (.build/task152-adas-speedlimit.md). The stock engine keys a record by the HAF link "traid"; this reader instead
 * matches the record's own shape, which is stored in direction-of-travel order for both directions (verified for
 * 95.8% of 345,545 HAF/ADAS pairs). A record therefore only matches a vehicle driving along it.
 *
 * Fails closed: an unknown version or header flag set gives an unavailable reader, a parcel with an unverified
 * layout yields no records, and two nearby candidates with different limits give no answer. Values whose meaning
 * is not established (0, 10, 15, 20, above 120) are never reported. Pure Java 7, no Android imports. Memory is
 * bounded by a 4-parcel LRU cache (largest parcel 245 KB, 2,459 records).
 */
public final class HafAdasSpeedReader implements Closeable {
    public static final String FILE_NAME = "VIT_KOR_ADAS.hafaip";
    public static final int SUPPORTED_VERSION = 10703;
    private static final int HDR_BYTES = 0x100;
    private static final int MAX_PARCEL_BYTES = 1024 * 1024;
    private static final int MAX_TABLE_ENTRIES = 1 << 20;
    private static final int CACHE_CAPACITY = 4;
    /** Lateral distance from the shape within which a record can be the vehicle's road (GPS error plus lane offset). */
    public static final double MATCH_RADIUS_M = 15.0;
    /** Largest difference between vehicle heading and shape segment bearing. */
    public static final double HEADING_TOL_DEG = 30.0;
    /** A different limit this much farther than the best candidate makes the answer ambiguous. */
    public static final double AMBIGUITY_MARGIN_M = 8.0;

    /** Decoded parcel: per record limit and the slice of the flat point arrays that holds its shape. */
    static final class Parcel {
        final int[] limit, first, count, lon, lat;
        Parcel(int[] limit, int[] first, int[] count, int[] lon, int[] lat) {
            this.limit = limit; this.first = first; this.count = count; this.lon = lon; this.lat = lat;
        }
    }

    /** Result of a lookup: limitKmh &gt; 0 only for an unambiguous match. */
    public static final class Limit {
        public final int limitKmh;
        public final double distanceM;
        public final int candidates;
        public final String reason;
        Limit(int limitKmh, double distanceM, int candidates, String reason) {
            this.limitKmh = limitKmh; this.distanceM = distanceM; this.candidates = candidates; this.reason = reason;
        }
        public boolean known() { return limitKmh > 0; }
    }

    private static final Parcel EMPTY = new Parcel(new int[0], new int[0], new int[0], new int[0], new int[0]);

    private final String status;
    private final RandomAccessFile file;
    private final long fileLen;
    private final int minLonU, minLatU, bx, by, px, py, pw, ph;
    private final long[] blockTable;
    private final LinkedHashMap<Integer, Parcel> cache = new LinkedHashMap<Integer, Parcel>(8, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, Parcel> e) { return size() > CACHE_CAPACITY; }
    };

    private HafAdasSpeedReader(String status) {
        this.status = status; file = null; fileLen = 0;
        minLonU = minLatU = 0; bx = by = px = py = pw = ph = 1;
        blockTable = new long[0];
    }

    private HafAdasSpeedReader(RandomAccessFile f, long len, int[] box, int[] grid, long[] table) {
        status = "ok"; file = f; fileLen = len;
        minLonU = box[0]; minLatU = box[1];
        bx = grid[0]; by = grid[1]; px = grid[2]; py = grid[3];
        pw = (box[2] - box[0]) / bx / px; ph = (box[3] - box[1]) / by / py;
        blockTable = table;
    }

    public boolean isAvailable() { return file != null; }
    public String getStatus() { return status; }

    /** Same bank choice as the camera reader. */
    public static HafAdasSpeedReader openDefault() {
        String bank = HafMapReader.readBankIndex(new File("/oem_data/map_index.cfg"));
        File first = "1".equals(bank) ? new File("/storage/navi2/navi") : new File("/storage/navi/navi");
        File second = "1".equals(bank) ? new File("/storage/navi/navi") : new File("/storage/navi2/navi");
        HafAdasSpeedReader r = open(first);
        if (r.isAvailable() || !second.isDirectory()) return r;
        String firstStatus = r.getStatus();
        HafAdasSpeedReader alt = open(second);
        return alt.isAvailable() ? alt : new HafAdasSpeedReader("first=" + firstStatus + ";alt=" + alt.getStatus());
    }

    public static HafAdasSpeedReader open(File root) {
        if (root == null || !root.isDirectory()) return new HafAdasSpeedReader("absent");
        File f = new File(root, "DATA/NATION/KOR/" + FILE_NAME);
        if (!f.isFile()) f = new File(root, FILE_NAME);
        if (!f.isFile()) return new HafAdasSpeedReader("missing_adas");
        if (!f.canRead()) return new HafAdasSpeedReader("eacces");
        return openFile(f);
    }

    public static HafAdasSpeedReader openFile(File f) {
        RandomAccessFile r = null;
        try {
            r = new RandomAccessFile(f, "r");
            long len = r.length();
            if (len < HDR_BYTES) { r.close(); return new HafAdasSpeedReader("short_header"); }
            byte[] h = new byte[HDR_BYTES];
            r.readFully(h);
            int ver = parseVersion(h);
            if (ver != SUPPORTED_VERSION) { r.close(); return new HafAdasSpeedReader("unsupported_version=" + ver); }
            // Only the verified option set: 4-byte traid ids, extra parcel property, lane and linked-link info,
            // no node info, WGS84 coordinates (B82 0x08, B83 0x37). Record width and field offsets depend on it.
            if ((h[0x92] & 0xff) != 0x08 || (h[0x93] & 0xff) != 0x37) {
                r.close();
                return new HafAdasSpeedReader("unsupported_flags=" + Integer.toHexString(h[0x92] & 0xff)
                        + "/" + Integer.toHexString(h[0x93] & 0xff));
            }
            long tableOff = (i32(h, 0x84) & 0xffffffffL) * 4L;
            int[] box = {i32(h, 0x94), i32(h, 0x98), i32(h, 0x9c), i32(h, 0xa0)};
            int[] grid = {u16(h, 0xa4), u16(h, 0xa6), u16(h, 0xa8), u16(h, 0xaa)};
            if (grid[0] <= 0 || grid[1] <= 0 || grid[2] <= 0 || grid[3] <= 0
                    || (long) grid[0] * grid[1] > MAX_TABLE_ENTRIES
                    || (long) grid[0] * grid[1] * grid[2] * grid[3] > (1L << 31) - 1) {
                r.close(); return new HafAdasSpeedReader("bad_grid");
            }
            if (box[2] <= box[0] || box[3] <= box[1]
                    || (box[2] - box[0]) / grid[0] / grid[2] <= 0 || (box[3] - box[1]) / grid[1] / grid[3] <= 0) {
                r.close(); return new HafAdasSpeedReader("bad_bbox");
            }
            int nblk = grid[0] * grid[1];
            if (tableOff < HDR_BYTES || tableOff + 4L * nblk > len) { r.close(); return new HafAdasSpeedReader("bad_table"); }
            byte[] tb = new byte[4 * nblk];
            r.seek(tableOff);
            r.readFully(tb);
            long[] table = new long[nblk];
            for (int i = 0; i < nblk; i++) table[i] = i32(tb, 4 * i) & 0xffffffffL;
            return new HafAdasSpeedReader(r, len, box, grid, table);
        } catch (IOException e) {
            closeQuiet(r);
            return new HafAdasSpeedReader("io:" + e.getClass().getSimpleName());
        } catch (RuntimeException e) {
            closeQuiet(r);
            return new HafAdasSpeedReader("exception:" + e.getClass().getSimpleName());
        }
    }

    @Override public synchronized void close() { closeQuiet(file); cache.clear(); }

    /** Posted limit of the road the vehicle drives along, in its direction of travel. */
    public synchronized Limit limitAt(VehiclePose pose) {
        if (file == null) return new Limit(0, Double.NaN, 0, "unavailable");
        if (pose == null || !pose.isValidCoordinate() || !pose.hasBearing()) return new Limit(0, Double.NaN, 0, "no_pose");
        double cosLat = Math.max(0.1, Math.cos(Math.toRadians(pose.latDeg)));
        double mLon = 111320.0 * cosLat / 360000.0, mLat = 111132.0 / 360000.0;
        int lon = (int) Math.round(pose.lonDeg * 360000.0), lat = (int) Math.round(pose.latDeg * 360000.0);
        int dLon = (int) Math.ceil(MATCH_RADIUS_M / mLon), dLat = (int) Math.ceil(MATCH_RADIUS_M / mLat);
        int gx0 = Math.max(0, cell(lon - dLon, minLonU, pw)), gx1 = Math.min(bx * px - 1, cell(lon + dLon, minLonU, pw));
        int gy0 = Math.max(0, cell(lat - dLat, minLatU, ph)), gy1 = Math.min(by * py - 1, cell(lat + dLat, minLatU, ph));
        if (gx1 < gx0 || gy1 < gy0) return new Limit(0, Double.NaN, 0, "outside");
        double bestD = Double.MAX_VALUE; int bestLimit = 0, candidates = 0;
        double conflictD = Double.MAX_VALUE;
        // Per record nearest aligned segment; then compare records.
        double[] recD = new double[1];
        int[] limits = new int[8]; double[] dists = new double[8]; int n = 0;
        for (int gy = gy0; gy <= gy1; gy++) {
            for (int gx = gx0; gx <= gx1; gx++) {
                Parcel p = parcel(gx, gy);
                for (int r = 0; r < p.limit.length; r++) {
                    if (!nearestAligned(p, r, lon, lat, mLon, mLat, pose.bearingDeg, recD)) continue;
                    candidates++;
                    if (n == limits.length) {
                        limits = java.util.Arrays.copyOf(limits, n * 2);
                        dists = java.util.Arrays.copyOf(dists, n * 2);
                    }
                    limits[n] = p.limit[r]; dists[n] = recD[0]; n++;
                    if (recD[0] < bestD) { bestD = recD[0]; bestLimit = p.limit[r]; }
                }
            }
        }
        if (n == 0) return new Limit(0, Double.NaN, 0, "no_road");
        for (int i = 0; i < n; i++) {
            if (limits[i] != bestLimit && dists[i] < conflictD) conflictD = dists[i];
        }
        if (conflictD <= bestD + AMBIGUITY_MARGIN_M) return new Limit(0, bestD, candidates, "ambiguous");
        if (!reportable(bestLimit)) return new Limit(0, bestD, candidates, "value=" + bestLimit);
        return new Limit(bestLimit, bestD, candidates, "ok");
    }

    /** Limits whose meaning as a posted sign is established by the data distribution. */
    static boolean reportable(int kmh) {
        return kmh >= 30 && kmh <= 120 && kmh % 10 == 0;
    }

    private static boolean nearestAligned(Parcel p, int r, int lon, int lat, double mLon, double mLat,
                                          double heading, double[] out) {
        int a = p.first[r], k = p.count[r];
        double best = Double.MAX_VALUE;
        for (int i = a; i + 1 < a + k; i++) {
            double x1 = (p.lon[i] - lon) * mLon, y1 = (p.lat[i] - lat) * mLat;
            double x2 = (p.lon[i + 1] - lon) * mLon, y2 = (p.lat[i + 1] - lat) * mLat;
            double sx = x2 - x1, sy = y2 - y1, len2 = sx * sx + sy * sy;
            if (len2 < 0.25) continue;
            double bearing = Math.toDegrees(Math.atan2(sx, sy));
            if (Math.abs(HafAipCameraReader.angleDiff(bearing, heading)) > HEADING_TOL_DEG) continue;
            double t = -(x1 * sx + y1 * sy) / len2;
            if (t < 0) t = 0; else if (t > 1) t = 1;
            double qx = x1 + t * sx, qy = y1 + t * sy;
            double d = Math.sqrt(qx * qx + qy * qy);
            if (d < best) best = d;
        }
        if (best > MATCH_RADIUS_M) return false;
        out[0] = best;
        return true;
    }

    private static int cell(int v, int min, int size) {
        long a = (long) v - min;
        long q = a / size;
        if (a % size != 0 && a < 0) q--;
        return (int) q;
    }

    private Parcel parcel(int gx, int gy) {
        int key = gy * 65536 + gx;
        Parcel hit = cache.get(key);
        if (hit != null) return hit;
        Parcel decoded;
        try { decoded = readParcel(gx, gy); }
        catch (IOException e) { decoded = EMPTY; }
        catch (RuntimeException e) { decoded = EMPTY; }
        cache.put(key, decoded);
        return decoded;
    }

    private Parcel readParcel(int gx, int gy) throws IOException {
        if (gx < 0 || gy < 0 || gx >= bx * px || gy >= by * py) return EMPTY;
        int bxI = gx / px, byI = gy / py, pxI = gx % px, pyI = gy % py;
        long blockOff = blockTable[byI * bx + bxI];
        if (blockOff == 0xffffffffL) return EMPTY;
        long entryPos = blockOff * 4L + 8L * (pyI * px + pxI);
        if (entryPos < 0 || entryPos + 8 > fileLen) return EMPTY;
        byte[] e = new byte[8];
        file.seek(entryPos);
        file.readFully(e);
        if (i32(e, 0) == -1) return EMPTY;
        long off = (i32(e, 0) & 0xffffffffL) * 4L;
        long size = (i32(e, 4) & 0xffffffffL) * 2L;
        if (size < 18 || size > MAX_PARCEL_BYTES || off + size > fileLen) return EMPTY;
        byte[] d = new byte[(int) size];
        file.seek(off);
        file.readFully(d);
        return decodeParcel(d);
    }

    /** Decodes one parcel; any inconsistency gives no records rather than partial guesses. */
    static Parcel decodeParcel(byte[] d) {
        if (d.length < 18) return EMPTY;
        long w = i32(d, 0) & 0xffffffffL;
        int count = (int) (w >>> 14), extra = (int) (w & 0x3fff);
        int oLon = i32(d, 4), oLat = i32(d, 8);
        int pf = d[0xc] & 0xff;
        long recStart = i32(d, 0xe) & 0xffffffffL;
        // Verified parcel layouts only: u32 data/lane/linked offsets, optional trailing linkMatchInfo.
        if (pf != 0x07 && pf != 0x17) return EMPTY;
        int recSize = pf == 0x07 ? 26 : 28;
        if (recStart != 18L + 14L * extra || recStart + (long) count * recSize > d.length) return EMPTY;
        int start = (int) recStart;
        int[] limit = new int[count], first = new int[count], cnt = new int[count];
        int total = 0;
        for (int i = 0; i < count; i++) {
            int rp = start + i * recSize;
            int add = i32(d, rp + 4);
            int pts = (((add >> 8) & 0xf) << 7) | ((add & 0xff) >> 1);
            long dataOff = (i32(d, rp + 10) & 0xffffffffL) * 2L + start;
            if (pts < 2 || dataOff + 10L * pts > d.length) return EMPTY;
            total += pts;
        }
        int[] lon = new int[total], lat = new int[total];
        int at = 0;
        for (int i = 0; i < count; i++) {
            int rp = start + i * recSize;
            int add = i32(d, rp + 4);
            int pts = (((add >> 8) & 0xf) << 7) | ((add & 0xff) >> 1);
            int raw = u16(d, rp + 8);
            int v = raw & 0x1ff, unit = (raw >> 9) & 7;
            if (unit == 1) v = v * 1609 / 1000;
            else if (unit != 0) v = 0;
            limit[i] = v;
            first[i] = at;
            cnt[i] = pts;
            int p = (int) ((i32(d, rp + 10) & 0xffffffffL) * 2L + start);
            for (int k = 0; k < pts; k++, p += 10) {
                lon[at] = oLon + (short) u16(d, p);
                lat[at] = oLat + (short) u16(d, p + 2);
                at++;
            }
        }
        return new Parcel(limit, first, cnt, lon, lat);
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
