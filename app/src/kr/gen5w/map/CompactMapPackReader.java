package kr.gen5w.map;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Bounded read-only spatial-grid binary reader for offline "G5M1" v1 map packs.
 * Pure Java 7-compatible / Android API 18+ safe; fails closed if missing or corrupt.
 */
public final class CompactMapPackReader implements RoadGraphSource {
    public static final int MAGIC = 0x47354D31; // "G5M1"
    public static final int VERSION = 1;
    public static final int MAX_PACK_BYTES = 16 * 1024 * 1024;
    private static final int HEADER_BYTES = 32;
    private static final int NODE_BYTES = 9;
    private static final int EDGE_BYTES = 28;
    private static final int CELL_BYTES = 16;
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int[] DIR_TO_ANGLE = {0, 0, 45, 90, 135, 180, -135, -90, -45};

    private final boolean valid;
    private final int cellSizeE5;
    private final int[] nodeLatE6;
    private final int[] nodeLonE6;
    private final byte[] nodeFlags;
    private final int[] edgeFrom;
    private final int[] edgeTo;
    private final int[] edgeLenDm;
    private final short[] edgeHeading2;
    private final byte[] edgeFlags;
    private final int[] edgeNameOff;
    private final int[] edgeNameLen;
    private final byte[] edgeLaneCount;
    private final byte[] edgeLaneMasks; // edgeCount * 8
    private final int[] cellLat;
    private final int[] cellLon;
    private final int[] cellPoolOff;
    private final int[] cellPoolLen;
    private final int[] edgePool;
    private final byte[] stringTable;
    private final String status;

    private CompactMapPackReader(
            boolean valid,
            int cellSizeE5,
            int[] nodeLatE6,
            int[] nodeLonE6,
            byte[] nodeFlags,
            int[] edgeFrom,
            int[] edgeTo,
            int[] edgeLenDm,
            short[] edgeHeading2,
            byte[] edgeFlags,
            int[] edgeNameOff,
            int[] edgeNameLen,
            byte[] edgeLaneCount,
            byte[] edgeLaneMasks,
            int[] cellLat,
            int[] cellLon,
            int[] cellPoolOff,
            int[] cellPoolLen,
            int[] edgePool,
            byte[] stringTable,
            String status) {
        this.valid = valid;
        this.cellSizeE5 = cellSizeE5;
        this.nodeLatE6 = nodeLatE6;
        this.nodeLonE6 = nodeLonE6;
        this.nodeFlags = nodeFlags;
        this.edgeFrom = edgeFrom;
        this.edgeTo = edgeTo;
        this.edgeLenDm = edgeLenDm;
        this.edgeHeading2 = edgeHeading2;
        this.edgeFlags = edgeFlags;
        this.edgeNameOff = edgeNameOff;
        this.edgeNameLen = edgeNameLen;
        this.edgeLaneCount = edgeLaneCount;
        this.edgeLaneMasks = edgeLaneMasks;
        this.cellLat = cellLat;
        this.cellLon = cellLon;
        this.cellPoolOff = cellPoolOff;
        this.cellPoolLen = cellPoolLen;
        this.edgePool = edgePool;
        this.stringTable = stringTable;
        this.status = status;
    }

    public static CompactMapPackReader empty(String reason) {
        return new CompactMapPackReader(
                false, 5000,
                new int[0], new int[0], new byte[0],
                new int[0], new int[0], new int[0], new short[0], new byte[0],
                new int[0], new int[0], new byte[0], new byte[0],
                new int[0], new int[0], new int[0], new int[0],
                new int[0], new byte[0],
                reason == null ? "unavailable" : reason);
    }

    public static CompactMapPackReader openDefault(File file) {
        if (file == null || !file.isFile() || !file.canRead()) {
            return empty("missing:" + (file == null ? "null" : file.getPath()));
        }
        long len = file.length();
        if (len < HEADER_BYTES || len > MAX_PACK_BYTES) {
            return empty("bad_size:" + len);
        }
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            return fromStream(fis);
        } catch (IOException e) {
            return empty("io_error:" + e.getClass().getSimpleName());
        } finally {
            if (fis != null) try { fis.close(); } catch (IOException ignored) {}
        }
    }

    public static CompactMapPackReader fromStream(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            total += n;
            if (total > MAX_PACK_BYTES) return empty("oversized");
            bos.write(buf, 0, n);
        }
        return fromBytes(bos.toByteArray());
    }

    public static CompactMapPackReader fromBytes(byte[] raw) {
        if (raw == null || raw.length < HEADER_BYTES || raw.length > MAX_PACK_BYTES) {
            return empty("bad_header_len");
        }
        ByteBuffer bb = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        int magic = bb.getInt();
        int version = bb.getShort() & 0xffff;
        bb.getShort(); // reserved
        if (magic != MAGIC || version != VERSION) {
            return empty("bad_magic_or_version");
        }
        int cellSizeE5 = bb.getInt();
        int nodeCount = bb.getInt();
        int edgeCount = bb.getInt();
        int cellCount = bb.getInt();
        int edgePoolCount = bb.getInt();
        int stringTableLen = bb.getInt();
        if (cellSizeE5 < 100 || cellSizeE5 > 100000
                || nodeCount < 0 || nodeCount > 1000000
                || edgeCount < 0 || edgeCount > 2000000
                || cellCount < 0 || cellCount > 500000
                || edgePoolCount < 0 || edgePoolCount > 4000000
                || stringTableLen < 0 || stringTableLen > 8388608) {
            return empty("invalid_counts");
        }
        long expected = (long) HEADER_BYTES
                + (long) nodeCount * NODE_BYTES
                + (long) edgeCount * EDGE_BYTES
                + (long) cellCount * CELL_BYTES
                + (long) edgePoolCount * 4L
                + (long) stringTableLen;
        if (expected != raw.length) {
            return empty("truncated_or_mismatch:" + expected + "!=" + raw.length);
        }

        int[] nodeLat = new int[nodeCount];
        int[] nodeLon = new int[nodeCount];
        byte[] nFlags = new byte[nodeCount];
        for (int i = 0; i < nodeCount; i++) {
            nodeLat[i] = bb.getInt();
            nodeLon[i] = bb.getInt();
            nFlags[i] = bb.get();
        }

        int[] eFrom = new int[edgeCount];
        int[] eTo = new int[edgeCount];
        int[] eLen = new int[edgeCount];
        short[] eHead2 = new short[edgeCount];
        byte[] eFlags = new byte[edgeCount];
        int[] eNameOff = new int[edgeCount];
        int[] eNameLen = new int[edgeCount];
        byte[] eLaneCnt = new byte[edgeCount];
        byte[] eLaneMasks = new byte[edgeCount * 8];
        for (int i = 0; i < edgeCount; i++) {
            eFrom[i] = bb.getInt();
            eTo[i] = bb.getInt();
            eLen[i] = bb.getShort() & 0xffff;
            eHead2[i] = (short) (bb.get() & 0xff);
            eFlags[i] = bb.get();
            eNameOff[i] = bb.getInt();
            eNameLen[i] = bb.getShort() & 0xffff;
            eLaneCnt[i] = bb.get();
            bb.get(); // reserved
            bb.get(eLaneMasks, i * 8, 8);
            if (eFrom[i] < 0 || eFrom[i] >= nodeCount || eTo[i] < 0 || eTo[i] >= nodeCount) {
                return empty("bad_edge_node_ref");
            }
            if ((eLaneCnt[i] & 0xff) > 8) return empty("bad_lane_count");
            if (eNameOff[i] >= 0 && ((long) eNameOff[i] + eNameLen[i] > stringTableLen)) {
                return empty("bad_string_ref");
            }
        }

        int[] cLat = new int[cellCount];
        int[] cLon = new int[cellCount];
        int[] cOff = new int[cellCount];
        int[] cLen = new int[cellCount];
        for (int i = 0; i < cellCount; i++) {
            cLat[i] = bb.getInt();
            cLon[i] = bb.getInt();
            cOff[i] = bb.getInt();
            cLen[i] = bb.getInt();
            if (cOff[i] < 0 || cLen[i] < 0 || (long) cOff[i] + cLen[i] > edgePoolCount) {
                return empty("bad_cell_pool_ref");
            }
        }

        int[] pool = new int[edgePoolCount];
        for (int i = 0; i < edgePoolCount; i++) {
            int eid = bb.getInt();
            if (eid < 0 || eid >= edgeCount) return empty("bad_pool_edge_ref");
            pool[i] = eid;
        }

        byte[] str = new byte[stringTableLen];
        bb.get(str);
        return new CompactMapPackReader(
                nodeCount > 0 && edgeCount > 0,
                cellSizeE5,
                nodeLat, nodeLon, nFlags,
                eFrom, eTo, eLen, eHead2, eFlags, eNameOff, eNameLen, eLaneCnt, eLaneMasks,
                cLat, cLon, cOff, cLen,
                pool, str,
                "ok:n=" + nodeCount + ",e=" + edgeCount);
    }

    public String getStatus() { return status; }

    @Override
    public boolean isAvailable() { return valid; }

    @Override
    public int guideCode(int approachEdgeId, int exitEdgeId) { return HafGuideCodes.NO_DATA; }

    @Override
    public String signNames(int approachEdgeId, int exitEdgeId) { return ""; }

    @Override
    public boolean sameGuide(int approachEdgeId, int exitA, int exitB) { return false; }

    @Override
    public EdgeMatch snap(VehiclePose pose, double maxDistM, double maxHeadingDiffDeg) {
        if (!valid || pose == null || !pose.isValidCoordinate()) return null;
        int cLat0 = coordToCell(pose.latDeg, cellSizeE5);
        int cLon0 = coordToCell(pose.lonDeg, cellSizeE5);

        int bestEdge = -1;
        double bestScore = Double.MAX_VALUE;
        double bestXte = Double.MAX_VALUE;
        double bestDistToEnd = 0.0;
        double bestHeading = 0.0;

        for (int dLat = -1; dLat <= 1; dLat++) {
            for (int dLon = -1; dLon <= 1; dLon++) {
                int idx = findCellIndex(cLat0 + dLat, cLon0 + dLon);
                if (idx < 0) continue;
                int start = cellPoolOff[idx];
                int end = start + cellPoolLen[idx];
                for (int p = start; p < end; p++) {
                    int eid = edgePool[p];
                    double heading = edgeHeadingDeg(eid);
                    if (pose.hasBearing()) {
                        double hdiff = VehiclePose.angularDiffDeg(pose.bearingDeg, heading);
                        if (hdiff > maxHeadingDiffDeg) continue;
                    }
                    int nFrom = edgeFrom[eid];
                    int nTo = edgeTo[eid];
                    double lat1 = nodeLatE6[nFrom] / 1000000.0;
                    double lon1 = nodeLonE6[nFrom] / 1000000.0;
                    double lat2 = nodeLatE6[nTo] / 1000000.0;
                    double lon2 = nodeLonE6[nTo] / 1000000.0;
                    Projection proj = projectOntoSegment(pose.latDeg, pose.lonDeg, lat1, lon1, lat2, lon2);
                    if (proj.crossTrackM > maxDistM) continue;
                    double hPenalty = pose.hasBearing() ? VehiclePose.angularDiffDeg(pose.bearingDeg, heading) * 0.4 : 0.0;
                    double score = proj.crossTrackM + hPenalty;
                    if (score < bestScore) {
                        bestScore = score;
                        bestEdge = eid;
                        bestXte = proj.crossTrackM;
                        bestDistToEnd = proj.distToEndM;
                        bestHeading = heading;
                    }
                }
            }
        }
        if (bestEdge < 0) return null;
        float conf = (float) Math.max(0.1, Math.min(1.0, 1.0 - (bestXte / Math.max(1.0, maxDistM)) * 0.6));
        return buildEdgeMatch(bestEdge, (float) bestHeading, bestDistToEnd, bestXte, conf);
    }

    @Override
    public NodeSpokes walkToJunction(
            EdgeMatch start,
            double targetDistanceM,
            double toleranceM,
            String preferredAfterRoad) {
        if (!valid || start == null || start.edgeId < 0 || start.edgeId >= edgeFrom.length) return null;

        int curEdge = start.edgeId;
        double walked = start.distanceToNodeToM;
        EdgeMatch approach = start;
        String prefNorm = normalizeRoad(preferredAfterRoad);

        for (int hop = 0; hop < 24; hop++) {
            int junctionNode = edgeTo[curEdge];
            float inHeading = edgeHeadingDeg(curEdge);
            List<Integer> outgoing = outgoingEdges(junctionNode, edgeFrom[curEdge]);

            boolean hasDistanceMatch = Math.abs(walked - targetDistanceM) <= toleranceM;
            boolean hasBranch = outgoing.size() >= 2;
            boolean matchesPreferredRoad = false;
            if (!prefNorm.isEmpty()) {
                for (int i = 0; i < outgoing.size(); i++) {
                    String outName = normalizeRoad(edgeName(outgoing.get(i)));
                    if (!outName.isEmpty() && (outName.equals(prefNorm) || outName.contains(prefNorm) || prefNorm.contains(outName))) {
                        matchesPreferredRoad = true;
                        break;
                    }
                }
            }
            if ((hasBranch && (hasDistanceMatch || walked + 15.0 >= targetDistanceM || matchesPreferredRoad))
                    || outgoing.isEmpty()) {
                return buildNodeSpokes(junctionNode, inHeading, outgoing, walked, approach);
            }
            if (walked > targetDistanceM + toleranceM) {
                return null;
            }
            int nextEdge = pickContinuingEdge(outgoing, curEdge, inHeading);
            if (nextEdge < 0) {
                return hasBranch ? buildNodeSpokes(junctionNode, inHeading, outgoing, walked, approach) : null;
            }
            double stepLen = edgeLengthMeters(nextEdge);
            curEdge = nextEdge;
            walked += stepLen;
            approach = buildEdgeMatch(curEdge, edgeHeadingDeg(curEdge), 0.0, start.crossTrackErrorM, start.confidence);
        }
        return null;
    }

    @Override
    public List<EdgeMatch> snapCandidates(VehiclePose pose, double maxDistM, double maxHeadingDiffDeg, int maxCount) {
        List<EdgeMatch> out = new ArrayList<EdgeMatch>(1);
        EdgeMatch best = maxCount < 1 ? null : snap(pose, maxDistM, maxHeadingDiffDeg);
        if (best != null) out.add(best);
        return out;
    }

    @Override
    public NodeSpokes walkToNextJunction(
            EdgeMatch start,
            double afterWalkedM,
            double maxWalkedM,
            String preferredAfterRoad) {
        if (!valid || start == null || start.edgeId < 0 || start.edgeId >= edgeFrom.length) return null;

        int curEdge = start.edgeId;
        double walked = start.distanceToNodeToM;
        EdgeMatch approach = start;

        for (int hop = 0; hop < 24; hop++) {
            int junctionNode = edgeTo[curEdge];
            float inHeading = edgeHeadingDeg(curEdge);
            List<Integer> outgoing = outgoingEdges(junctionNode, edgeFrom[curEdge]);

            if (walked > afterWalkedM + 1.0 && (outgoing.size() >= 2 || outgoing.isEmpty())) {
                return buildNodeSpokes(junctionNode, inHeading, outgoing, walked, approach);
            }
            if (walked > maxWalkedM) return null;
            int nextEdge = pickContinuingEdge(outgoing, curEdge, inHeading);
            if (nextEdge < 0) return null;
            curEdge = nextEdge;
            walked += edgeLengthMeters(nextEdge);
            approach = buildEdgeMatch(curEdge, edgeHeadingDeg(curEdge), 0.0, start.crossTrackErrorM, start.confidence);
        }
        return null;
    }

    @Override
    public EdgeMatch edgeStart(int edgeId) {
        if (!valid || edgeId < 0 || edgeId >= edgeFrom.length) return null;
        return buildEdgeMatch(edgeId, edgeHeadingDeg(edgeId), edgeLengthMeters(edgeId), 0.0, 1.0f);
    }

    private EdgeMatch buildEdgeMatch(int eid, float heading, double distToEndM, double xteM, float conf) {
        int lc = edgeLaneCount[eid] & 0xff;
        int[][] angles = null;
        if (lc > 0) {
            angles = new int[lc][];
            int base = eid * 8;
            for (int i = 0; i < lc; i++) {
                int mask = edgeLaneMasks[base + i] & 0xff;
                angles[i] = decodeLaneMask(mask);
            }
        }
        int hwy = edgeFlags[eid] & 0x03;
        return new EdgeMatch(
                eid,
                edgeFrom[eid],
                edgeTo[eid],
                edgeName(eid),
                heading,
                distToEndM,
                xteM,
                lc,
                angles,
                hwy,
                conf);
    }

    private NodeSpokes buildNodeSpokes(
            int nodeId,
            float inHeading,
            List<Integer> outgoing,
            double walkedM,
            EdgeMatch approach) {
        int n = outgoing.size();
        float[] bearings = new float[n];
        String[] names = new String[n];
        int[] eids = new int[n];
        for (int i = 0; i < n; i++) {
            int eid = outgoing.get(i);
            eids[i] = eid;
            bearings[i] = edgeHeadingDeg(eid);
            names[i] = edgeName(eid);
        }
        boolean roundabout = (nodeFlags[nodeId] & 0x01) != 0;
        return new NodeSpokes(nodeId, inHeading, bearings, names, eids, roundabout, walkedM, approach);
    }

    private int pickContinuingEdge(List<Integer> outgoing, int curEdge, float inHeading) {
        String curName = normalizeRoad(edgeName(curEdge));
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < outgoing.size(); i++) {
            int eid = outgoing.get(i);
            double diff = VehiclePose.angularDiffDeg(edgeHeadingDeg(eid), inHeading);
            String name = normalizeRoad(edgeName(eid));
            double bonus = (!curName.isEmpty() && curName.equals(name)) ? -15.0 : 0.0;
            double score = diff + bonus;
            if (diff <= 50.0 && score < bestScore) {
                bestScore = score;
                best = eid;
            }
        }
        return best;
    }

    private List<Integer> outgoingEdges(int nodeId, int excludeBackToNode) {
        double latDeg = nodeLatE6[nodeId] / 1000000.0;
        double lonDeg = nodeLonE6[nodeId] / 1000000.0;
        int cLat = coordToCell(latDeg, cellSizeE5);
        int cLon = coordToCell(lonDeg, cellSizeE5);
        List<Integer> out = new ArrayList<Integer>();
        for (int dLat = -1; dLat <= 1; dLat++) {
            for (int dLon = -1; dLon <= 1; dLon++) {
                int idx = findCellIndex(cLat + dLat, cLon + dLon);
                if (idx < 0) continue;
                int start = cellPoolOff[idx];
                int end = start + cellPoolLen[idx];
                for (int p = start; p < end; p++) {
                    int eid = edgePool[p];
                    if (edgeFrom[eid] == nodeId && edgeTo[eid] != excludeBackToNode) {
                        if (!out.contains(eid)) out.add(eid);
                    }
                }
            }
        }
        return out;
    }

    private int findCellIndex(int lat, int lon) {
        int lo = 0, hi = cellLat.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int cmp = cellLat[mid] < lat ? -1 : (cellLat[mid] > lat ? 1 : (cellLon[mid] < lon ? -1 : (cellLon[mid] > lon ? 1 : 0)));
            if (cmp < 0) lo = mid + 1;
            else if (cmp > 0) hi = mid - 1;
            else return mid;
        }
        return -1;
    }

    private float edgeHeadingDeg(int eid) { return (edgeHeading2[eid] & 0xff) * 2.0f; }

    private double edgeLengthMeters(int eid) {
        int dm = edgeLenDm[eid];
        if (dm > 0) return dm * 0.1;
        int a = edgeFrom[eid], b = edgeTo[eid];
        return VehiclePose.haversineMeters(
                nodeLatE6[a] / 1000000.0, nodeLonE6[a] / 1000000.0,
                nodeLatE6[b] / 1000000.0, nodeLonE6[b] / 1000000.0);
    }

    private String edgeName(int eid) {
        int off = edgeNameOff[eid];
        int len = edgeNameLen[eid];
        if (off < 0 || len <= 0 || off + len > stringTable.length) return "";
        return new String(stringTable, off, len, UTF8);
    }

    private static int[] decodeLaneMask(int mask) {
        int cnt = 0;
        for (int b = 0; b < 8; b++) if ((mask & (1 << b)) != 0) cnt++;
        if (cnt == 0) return new int[]{0};
        int n = Math.min(cnt, 3);
        int[] out = new int[n];
        int k = 0;
        for (int b = 0; b < 8 && k < n; b++) {
            if ((mask & (1 << b)) != 0) out[k++] = DIR_TO_ANGLE[b + 1];
        }
        return out;
    }

    private static int coordToCell(double deg, int cellSizeE5) {
        long scaled = Math.round(deg * 100000.0);
        return (int) floorDiv(scaled, cellSizeE5);
    }

    private static long floorDiv(long a, long b) {
        long q = a / b;
        if ((a ^ b) < 0 && q * b != a) q--;
        return q;
    }

    static String normalizeRoad(String s) {
        if (s == null) return "";
        String t = s.trim().toLowerCase();
        StringBuilder sb = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (!Character.isWhitespace(c) && c != '-' && c != '_') sb.append(c);
        }
        return sb.toString();
    }

    private static final class Projection {
        final double crossTrackM;
        final double distToEndM;
        Projection(double xte, double dEnd) { this.crossTrackM = xte; this.distToEndM = dEnd; }
    }

    private static Projection projectOntoSegment(
            double pLat, double pLon,
            double aLat, double aLon,
            double bLat, double bLon) {
        double cosLat = Math.max(0.1, Math.cos(Math.toRadians(pLat)));
        double degLatM = 111194.9;
        double degLonM = 111194.9 * cosLat;
        double ax = (aLon - pLon) * degLonM, ay = (aLat - pLat) * degLatM;
        double bx = (bLon - pLon) * degLonM, by = (bLat - pLat) * degLatM;
        double vx = bx - ax, vy = by - ay;
        double vv = vx * vx + vy * vy;
        double t = vv <= 1e-6 ? 0.0 : Math.max(0.0, Math.min(1.0, -(ax * vx + ay * vy) / vv));
        double cx = ax + t * vx, cy = ay + t * vy;
        double xte = Math.sqrt(cx * cx + cy * cy);
        double dxEnd = bx - cx, dyEnd = by - cy;
        double dEnd = Math.sqrt(dxEnd * dxEnd + dyEnd * dyEnd);
        return new Projection(xte, dEnd);
    }
}
