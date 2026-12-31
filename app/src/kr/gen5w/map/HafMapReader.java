package kr.gen5w.map;

import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import kr.gen5w.hud.ClusterIcon;

/**
 * On-device read-only OEM HAF v4 reader for /storage/navi(2)/navi (VIT_KOR_LE_3D.hafp*).
 * Pure Java 7 / Android API 18+ safe (no Android imports). Coordinates use OEM HAF
 * fixed-point units (1/360,000 degree). Uses a bounded 6-parcel LRU cache shared across
 * readers opened via {@link #openSeparate()} so memory stays bounded on LowFree=64 MiB units.
 * Fails closed if files are unreadable or malformed.
 */
public final class HafMapReader implements RoadGraphSource, Closeable {
    public static final double HAF_UNITS_PER_DEGREE = 360000.0;
    private static final int HDR_READ_BYTES = 0x240;
    private static final int MAX_SPLITS = 8;
    private static final int MAX_IDX_BYTES = 1024 * 1024;
    private static final int MAX_TIER2_BLOCK_BYTES = 1024 * 1024;
    private static final int MAX_PARCEL_BYTES = 4 * 1024 * 1024;
    private static final int PARCEL_CACHE_CAPACITY = 6;
    private static final int MAX_WALK_HOPS = 24;
    private static final int MAX_ROTARY_HOPS = 28;
    private static final double TANGENT_CHORD_M = 18.0;
    private static final double SEAM_MATCH_RADIUS_M = 5.0;
    private static final double BORDER_MARGIN_M = 45.0;
    private static final Charset UTF16LE = Charset.forName("UTF-16LE");
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final File root;
    private final File baseFile;
    private final String probeSummary;
    private final boolean available;
    private final ParcelStore parcelStore;
    private boolean closed;

    private final RandomAccessFile[] volumes;
    private final long[] volumeLengths;
    private final int formatVer;
    private final int minLonU, minLatU, maxLonU, maxLatU;
    private final int totalWidthU, totalHeightU;
    private final byte[] idxBuf;
    private final int t0Stride, t1Stride;
    private final int nx0, ny0, nx1, ny1, nx2, ny2;
    private final int cx0, cy0, cx1, cy1, cx2, cy2;
    private final int normX, normY, t0TableOff;
    private final int trafficCpCount;

    /**
     * Thread-safe LRU store of immutable {@link DecodedParcel} objects shared by an original reader
     * and any separate reader from {@link #openSeparate()}. The monitor is held only for map get/put
     * and reader refcount updates, never during file I/O, inflating, or decoding.
     */
    private static final class ParcelStore {
        final int capacity;
        private final LinkedHashMap<Long, DecodedParcel> cache;
        private int openReaders = 1;
        private volatile long generation;

        ParcelStore(final int capacity) {
            this.capacity = Math.max(1, capacity);
            this.cache = new LinkedHashMap<Long, DecodedParcel>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, DecodedParcel> eldest) {
                    return size() > ParcelStore.this.capacity;
                }
            };
        }

        long generation() {
            return generation;
        }

        synchronized DecodedParcel get(long key) {
            return cache.get(key);
        }

        synchronized DecodedParcel putIfAbsent(long key, DecodedParcel parcel) {
            DecodedParcel existing = cache.get(key);
            if (existing != null) return existing;
            cache.put(key, parcel);
            generation++;
            return parcel;
        }

        synchronized boolean containsSame(long key, DecodedParcel parcel) {
            return cache.get(key) == parcel;
        }

        synchronized boolean retain() {
            if (openReaders <= 0) return false;
            openReaders++;
            return true;
        }

        synchronized void release() {
            if (--openReaders <= 0) {
                cache.clear();
                generation++;
            }
        }
    }

    /** Per-reader parcel key <-> 14-bit seq bijection (stays valid across shared LRU eviction/reload). */
    private static final int MAX_SEQ_MAP = 512;
    private int nextParcelSeq = 1;
    /** Parcels read and decoded from disk by this reader (MAPWORK log line, tests). */
    public volatile int parcelLoads;
    private final Map<Integer, Long> seqToParcelKey = new HashMap<Integer, Long>();
    private final LinkedHashMap<Long, Integer> keyToSeq =
            new LinkedHashMap<Long, Integer>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, Integer> eldest) {
                    if (size() > MAX_SEQ_MAP) {
                        seqToParcelKey.remove(eldest.getValue());
                        return true;
                    }
                    return false;
                }
            };

    /**
     * The roads leaving the end of a road, kept until a parcel is loaded or dropped. Every camera ahead is measured by
     * walking the same road again, and each junction on it scans its whole parcel: with 33 cameras ahead one second's
     * work took 2-4 s on the car and turn guidance waited behind it (2026-12-27 10:55).
     */
    private final Map<Long, ParcelOutgoing> outgoingAt = new HashMap<Long, ParcelOutgoing>();
    private long outgoingStoreGen = -1L;
    private static final int MAX_OUTGOING_KEPT = 512;
    /** Junction scans done so far (MAPWORK log line, tests). */
    public volatile int outgoingScans;

    private static final class DecodedParcel {
        final long key;
        final int minLonU, minLatU, maxLonU, maxLatU;
        final int subCount;
        final int[] sNode;
        final int[] eNode;
        final byte[] oneWay;
        final byte[] lanes;
        final byte[] hwyClass;
        final byte[] linkAttrs;
        final String[] roadNames;
        final String[] fwdIntersections;
        final String[] bwdIntersections;
        final double[] lengthM;
        final float[] fwdStartBrg;
        final float[] fwdEndBrg;
        final float[] bwdStartBrg;
        final float[] bwdEndBrg;
        final int[] polyOff;
        final short[] polyCnt;
        final int[] ptsLonU;
        final int[] ptsLatU;
        final int[][][] fwdLaneAngles;
        final int[][][] bwdLaneAngles;
        final Map<Integer, int[]> nodeAdj;
        /** Stock 25-bit link id (bucket<<21 | multiLink<<9 | subLink) per sub-link. */
        final int[] linkIds;
        /** Link ids the stock record layers use: per direction (cameras, limits) and per link (bumps, notices); 0 = none. */
        final int[] fwdRecordIds, bwdRecordIds, bothRecordIds;
        /** Guide pairs {exitLinkId, value} for entering the link's eNode (fwd) or sNode (bwd); null = no data. */
        final int[][] fwdGuides, bwdGuides;
        /** Per guide pair: its record's number (one char), then the record's sign names. */
        final String[][] fwdSigns, bwdSigns;

        DecodedParcel(
                long key,
                int minLonU,
                int minLatU,
                int maxLonU,
                int maxLatU,
                int subCount,
                int[] sNode,
                int[] eNode,
                byte[] oneWay,
                byte[] lanes,
                byte[] hwyClass,
                byte[] linkAttrs,
                String[] roadNames,
                String[] fwdIntersections,
                String[] bwdIntersections,
                double[] lengthM,
                float[] fwdStartBrg,
                float[] fwdEndBrg,
                float[] bwdStartBrg,
                float[] bwdEndBrg,
                int[] polyOff,
                short[] polyCnt,
                int[] ptsLonU,
                int[] ptsLatU,
                int[][][] fwdLaneAngles,
                int[][][] bwdLaneAngles,
                Map<Integer, int[]> nodeAdj,
                int[] linkIds,
                int[] fwdRecordIds,
                int[] bwdRecordIds,
                int[] bothRecordIds,
                int[][] fwdGuides,
                int[][] bwdGuides,
                String[][] fwdSigns,
                String[][] bwdSigns) {
            this.key = key;
            this.minLonU = minLonU;
            this.minLatU = minLatU;
            this.maxLonU = maxLonU;
            this.maxLatU = maxLatU;
            this.subCount = subCount;
            this.sNode = sNode;
            this.eNode = eNode;
            this.oneWay = oneWay;
            this.lanes = lanes;
            this.hwyClass = hwyClass;
            this.linkAttrs = linkAttrs;
            this.roadNames = roadNames;
            this.fwdIntersections = fwdIntersections;
            this.bwdIntersections = bwdIntersections;
            this.lengthM = lengthM;
            this.fwdStartBrg = fwdStartBrg;
            this.fwdEndBrg = fwdEndBrg;
            this.bwdStartBrg = bwdStartBrg;
            this.bwdEndBrg = bwdEndBrg;
            this.polyOff = polyOff;
            this.polyCnt = polyCnt;
            this.ptsLonU = ptsLonU;
            this.ptsLatU = ptsLatU;
            this.fwdLaneAngles = fwdLaneAngles;
            this.bwdLaneAngles = bwdLaneAngles;
            this.nodeAdj = nodeAdj;
            this.linkIds = linkIds;
            this.fwdRecordIds = fwdRecordIds;
            this.bwdRecordIds = bwdRecordIds;
            this.bothRecordIds = bothRecordIds;
            this.fwdGuides = fwdGuides;
            this.bwdGuides = bwdGuides;
            this.fwdSigns = fwdSigns;
            this.bwdSigns = bwdSigns;
        }
    }

    private HafMapReader(File root, String summary) {
        this.root = root;
        this.baseFile = null;
        this.probeSummary = summary;
        this.available = false;
        this.parcelStore = null;
        this.volumes = new RandomAccessFile[0];
        this.volumeLengths = new long[0];
        this.formatVer = 0;
        this.minLonU = 0;
        this.minLatU = 0;
        this.maxLonU = 0;
        this.maxLatU = 0;
        this.totalWidthU = 0;
        this.totalHeightU = 0;
        this.idxBuf = new byte[0];
        this.t0Stride = 0;
        this.t1Stride = 0;
        this.nx0 = 1;
        this.ny0 = 1;
        this.nx1 = 1;
        this.ny1 = 1;
        this.nx2 = 1;
        this.ny2 = 1;
        this.cx0 = 1;
        this.cy0 = 1;
        this.cx1 = 1;
        this.cy1 = 1;
        this.cx2 = 1;
        this.cy2 = 1;
        this.normX = 1;
        this.normY = 1;
        this.t0TableOff = 0;
        this.trafficCpCount = 2;
    }

    private HafMapReader(
            File root,
            File baseFile,
            String summary,
            RandomAccessFile[] volumes,
            long[] volumeLengths,
            int formatVer,
            int minLonU,
            int minLatU,
            int maxLonU,
            int maxLatU,
            int totalWidthU,
            int totalHeightU,
            byte[] idxBuf,
            int t0Stride,
            int t1Stride,
            int nx0,
            int ny0,
            int nx1,
            int ny1,
            int nx2,
            int ny2,
            int cx0,
            int cy0,
            int cx1,
            int cy1,
            int cx2,
            int cy2,
            int normX,
            int normY,
            int t0TableOff,
            int trafficCpCount,
            ParcelStore parcelStore) {
        this.root = root;
        this.baseFile = baseFile;
        this.probeSummary = summary;
        this.available = true;
        this.parcelStore = parcelStore;
        this.volumes = volumes;
        this.volumeLengths = volumeLengths;
        this.formatVer = formatVer;
        this.minLonU = minLonU;
        this.minLatU = minLatU;
        this.maxLonU = maxLonU;
        this.maxLatU = maxLatU;
        this.totalWidthU = totalWidthU;
        this.totalHeightU = totalHeightU;
        this.idxBuf = idxBuf;
        this.t0Stride = t0Stride;
        this.t1Stride = t1Stride;
        this.nx0 = nx0;
        this.ny0 = ny0;
        this.nx1 = nx1;
        this.ny1 = ny1;
        this.nx2 = nx2;
        this.ny2 = ny2;
        this.cx0 = cx0;
        this.cy0 = cy0;
        this.cx1 = cx1;
        this.cy1 = cy1;
        this.cx2 = cx2;
        this.cy2 = cy2;
        this.normX = normX;
        this.normY = normY;
        this.t0TableOff = t0TableOff;
        this.trafficCpCount = trafficCpCount;
    }

    public static HafMapReader probeDefault() {
        String bank = readSmallAscii(new File("/oem_data/map_index.cfg"));
        File first = "1".equals(bank) ? new File("/storage/navi2/navi") : new File("/storage/navi/navi");
        File second = "1".equals(bank) ? new File("/storage/navi/navi") : new File("/storage/navi2/navi");
        HafMapReader r = probeReadOnly(first);
        if (r.isAvailable()) return r;
        r.close();
        if (second.isDirectory()) {
            HafMapReader alt = probeReadOnly(second);
            if (alt.isAvailable()) return alt;
            alt.close();
            return new HafMapReader(first, "first=" + r.getProbeSummary() + ";alt=" + alt.getProbeSummary());
        }
        return r;
    }

    public static HafMapReader probeReadOnly(File root) {
        return probeReadOnly(root, PARCEL_CACHE_CAPACITY);
    }

    public static HafMapReader probeReadOnly(File root, int cacheCapacity) {
        if (root == null || !root.isDirectory()) {
            return new HafMapReader(root, "absent");
        }
        File base = new File(root, "DATA/NATION/KOR/VIT_KOR_LE_3D.hafp");
        File metaDir = base.getParentFile();
        if (!base.isFile()) {
            File flat = new File(root, "VIT_KOR_LE_3D.hafp");
            if (flat.isFile()) {
                base = flat;
                metaDir = root;
            }
        }
        if (!base.isFile()) {
            return new HafMapReader(root, root.getPath() + ":missing_hafp");
        }
        if (!base.canRead()) {
            return new HafMapReader(root, root.getPath() + ":eacces");
        }

        String verStr = readSmallAscii(new File(metaDir, "MapDataVersion.bin"));
        RandomAccessFile[] vols = null;
        try {
            RandomAccessFile r0 = new RandomAccessFile(base, "r");
            long len0 = r0.length();
            if (len0 < HDR_READ_BYTES) {
                r0.close();
                return new HafMapReader(root, root.getPath() + ":short_hdr");
            }
            byte[] hdr = new byte[HDR_READ_BYTES];
            r0.seek(0L);
            r0.readFully(hdr);

            String fmtLine = readFixedAscii(hdr, 0, 64);
            if (!fmtLine.startsWith("FORMAT_VERSION_")) {
                r0.close();
                return new HafMapReader(root, root.getPath() + ":bad_magic");
            }
            int fmtVer = parseFormatVersion(fmtLine.substring("FORMAT_VERSION_".length()));
            if (fmtVer < 40000 || fmtVer >= 50000) {
                r0.close();
                return new HafMapReader(root, root.getPath() + ":unsupported_fmt=" + fmtVer);
            }

            int minLon = i32le(hdr, 0x80);
            int minLat = i32le(hdr, 0x84);
            int maxLon = i32le(hdr, 0x88);
            int maxLat = i32le(hdr, 0x8c);
            int w = maxLon - minLon;
            int h = maxLat - minLat;
            if (w <= 0 || h <= 0) {
                r0.close();
                return new HafMapReader(root, root.getPath() + ":bad_bbox");
            }

            int numSplits = u16le(hdr, 0xa2) + 1;
            // V039 CMainMapDalMgr::Init copies the ten-byte traffic CP id array
            // at hdr+0x98 and counts the contiguous non-zero entries; hdr[0x98]
            // is an id, not a count (libExSLNavi.so 0x03264ab2..0x03264ac4).
            int trafficCpCount = 0;
            while (trafficCpCount < 10 && hdr[0x98 + trafficCpCount] != 0) trafficCpCount++;
            if (trafficCpCount == 0) trafficCpCount = 2;
            if (numSplits < 1 || numSplits > MAX_SPLITS) numSplits = 1;
            vols = new RandomAccessFile[numSplits];
            long[] volLens = new long[numSplits];
            vols[0] = r0;
            volLens[0] = len0;
            for (int i = 1; i < numSplits; i++) {
                File vf = new File(base.getPath() + (i < 10 ? "0" + i : Integer.toString(i)));
                if (!vf.isFile() || !vf.canRead()) {
                    closeQuiet(vols);
                    return new HafMapReader(root, root.getPath() + ":missing_vol=" + i);
                }
                vols[i] = new RandomAccessFile(vf, "r");
                volLens[i] = vols[i].length();
            }

            long idxOff = (i32le(hdr, 0x200) & 0xffffffffL) << 2;
            int idxLen = u16le(hdr, 0x204) << 1;
            if (idxLen < 0x20 || idxLen > MAX_IDX_BYTES || idxOff + idxLen > len0) {
                closeQuiet(vols);
                return new HafMapReader(root, root.getPath() + ":bad_idx");
            }
            byte[] idx = new byte[idxLen];
            r0.seek(idxOff);
            r0.readFully(idx);

            int t0S = u16le(idx, 4) << 1;
            int t1S = u16le(idx, 6) << 1;
            int nLv = u16le(idx, 8);
            if (t0S < 8 || t1S < 6 || nLv < 1 || nLv > 16 || 0x0c + nLv * 0x14 > idxLen) {
                closeQuiet(vols);
                return new HafMapReader(root, root.getPath() + ":bad_level_hdr");
            }

            int bestLv = -1;
            int dOff = -1;
            for (int i = 0; i < nLv; i++) {
                int off = 0x0c + i * 0x14;
                int lv = u16le(idx, off) >>> 11;
                if (lv > bestLv) {
                    bestLv = lv;
                    dOff = off;
                }
            }
            if (dOff < 0) {
                closeQuiet(vols);
                return new HafMapReader(root, root.getPath() + ":no_level");
            }

            int nx0 = (idx[dOff + 2] & 0xff) + 1;
            int ny0 = (idx[dOff + 3] & 0xff) + 1;
            int nx1 = (idx[dOff + 4] & 0xff) + 1;
            int ny1 = (idx[dOff + 5] & 0xff) + 1;
            int nx2 = (idx[dOff + 6] & 0xff) + 1;
            int ny2 = (idx[dOff + 7] & 0xff) + 1;
            int normX = u16le(idx, dOff + 0x0e);
            int normY = u16le(idx, dOff + 0x10);
            int t0Off = u16le(idx, dOff + 0x12) << 1;
            if (normX <= 0 || normY <= 0) {
                closeQuiet(vols);
                return new HafMapReader(root, root.getPath() + ":bad_norm");
            }
            int cx0 = w / nx0, cy0 = h / ny0;
            int cx1 = cx0 / nx1, cy1 = cy0 / ny1;
            int cx2 = cx1 / nx2, cy2 = cy1 / ny2;
            if (cx0 <= 0 || cy0 <= 0 || cx1 <= 0 || cy1 <= 0 || cx2 <= 0 || cy2 <= 0) {
                closeQuiet(vols);
                return new HafMapReader(root, root.getPath() + ":bad_cells");
            }

            String summary = root.getPath() + ":ok(fmt=" + fmtVer + ",lv=" + bestLv + ",vols=" + numSplits
                    + (verStr.isEmpty() ? "" : ",ver=" + verStr) + ")";
            return new HafMapReader(
                    root, base, summary, vols, volLens, fmtVer,
                    minLon, minLat, maxLon, maxLat, w, h,
                    idx, t0S, t1S,
                    nx0, ny0, nx1, ny1, nx2, ny2,
                    cx0, cy0, cx1, cy1, cx2, cy2,
                    normX, normY, t0Off, trafficCpCount, new ParcelStore(cacheCapacity));
        } catch (SecurityException e) {
            closeQuiet(vols);
            return new HafMapReader(root, root.getPath() + ":sec_denied");
        } catch (IOException e) {
            closeQuiet(vols);
            return new HafMapReader(root, root.getPath() + ":io_err");
        }
    }

    /**
     * Opens a separate reader for the same map files with its own file handles and per-reader edge numbering,
     * sharing the immutable index buffer and the thread-safe decoded parcel LRU store. A parcel loaded by one
     * reader is immediately reused by the other without re-reading or re-decoding, and closing one reader
     * leaves the other usable.
     */
    public synchronized HafMapReader openSeparate() {
        if (!available || closed || baseFile == null || parcelStore == null) {
            return new HafMapReader(root, probeSummary);
        }
        RandomAccessFile[] vols = new RandomAccessFile[volumes.length];
        try {
            vols[0] = new RandomAccessFile(baseFile, "r");
            for (int i = 1; i < vols.length; i++) {
                File vf = new File(baseFile.getPath() + (i < 10 ? "0" + i : Integer.toString(i)));
                vols[i] = new RandomAccessFile(vf, "r");
            }
            if (!parcelStore.retain()) {
                closeQuiet(vols);
                return new HafMapReader(root, probeSummary);
            }
            return new HafMapReader(
                    root, baseFile, probeSummary, vols, volumeLengths, formatVer,
                    minLonU, minLatU, maxLonU, maxLatU, totalWidthU, totalHeightU,
                    idxBuf, t0Stride, t1Stride,
                    nx0, ny0, nx1, ny1, nx2, ny2,
                    cx0, cy0, cx1, cy1, cx2, cy2,
                    normX, normY, t0TableOff, trafficCpCount, parcelStore);
        } catch (SecurityException e) {
            closeQuiet(vols);
            return new HafMapReader(root, root.getPath() + ":sec_denied");
        } catch (IOException e) {
            closeQuiet(vols);
            return new HafMapReader(root, root.getPath() + ":io_err");
        }
    }

    /** Convert WGS84 degrees to OEM HAF fixed-point integer units (1/360,000 degree). */
    public static long toHafUnit(double deg) {
        return Math.round(deg * HAF_UNITS_PER_DEGREE);
    }

    /** Convert OEM HAF fixed-point integer units back to WGS84 degrees. */
    public static double fromHafUnit(long hafUnit) {
        return hafUnit / HAF_UNITS_PER_DEGREE;
    }

    /**
     * 3-tier HAF mParcelId computation (tier 0 = 0.0625 deg, tier 1 = 0.25 deg, tier 2 = 1.0 deg)
     * in 1/360,000 degree grid coordinates.
     */
    public static long parcelId(double latDeg, double lonDeg, int tier) {
        long stepHaf;
        switch (tier) {
            case 0: stepHaf = 22500L; break;
            case 1: stepHaf = 90000L; break;
            default: stepHaf = 360000L; break;
        }
        long latCell = floorDiv(toHafUnit(latDeg) + 90L * 360000L, stepHaf);
        long lonCell = floorDiv(toHafUnit(lonDeg) + 180L * 360000L, stepHaf);
        return ((long) (tier & 0x0f) << 48) | ((latCell & 0xffffffL) << 24) | (lonCell & 0xffffffL);
    }

    public String getProbeSummary() {
        return probeSummary;
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        closeQuiet(volumes);
        outgoingAt.clear();
        keyToSeq.clear();
        seqToParcelKey.clear();
        if (parcelStore != null) parcelStore.release();
    }

    @Override
    public synchronized EdgeMatch snap(VehiclePose pose, double maxDistM, double maxHeadingDiffDeg) {
        List<EdgeMatch> hits = snapCandidates(pose, maxDistM, maxHeadingDiffDeg, 1);
        return hits.isEmpty() ? null : hits.get(0);
    }

    /** One snapped edge a pose could be on, best score first (cross-track error + 0.4 x heading difference). */
    private static final class SnapHit {
        final double score, xte, distToEnd;
        /** Distance right of the map line in the direction of travel, negative left of it. */
        final double right;
        /** How far the pose lies before the start or past the end of the road, 0 beside it. */
        final double beyond;
        final float heading;
        final DecodedParcel parcel;
        final int sub;
        final boolean rev;
        SnapHit(double score, double xte, double right, double beyond, double distToEnd, float heading, DecodedParcel parcel, int sub, boolean rev) {
            this.score = score; this.xte = xte; this.right = right; this.beyond = beyond; this.distToEnd = distToEnd; this.heading = heading;
            this.parcel = parcel; this.sub = sub; this.rev = rev;
        }
    }

    private static void offerHit(List<SnapHit> hits, int maxCount, SnapHit hit) {
        int at = hits.size();
        for (int i = 0; i < hits.size(); i++) {
            if (hit.score < hits.get(i).score) { at = i; break; }
        }
        if (at >= maxCount) return;
        hits.add(at, hit);
        if (hits.size() > maxCount) hits.remove(hits.size() - 1);
    }

    @Override
    public synchronized List<EdgeMatch> snapCandidates(
            VehiclePose pose, double maxDistM, double maxHeadingDiffDeg, int maxCount) {
        List<SnapHit> hits = snapHits(pose, maxDistM, maxHeadingDiffDeg, maxCount);
        List<EdgeMatch> out = new ArrayList<EdgeMatch>(hits.size());
        for (int i = 0; i < hits.size(); i++) out.add(match(hits.get(i), maxDistM));
        return out;
    }

    private EdgeMatch match(SnapHit h, double maxDistM) {
        float conf = (float) Math.max(0.1, Math.min(1.0, 1.0 - (h.xte / Math.max(1.0, maxDistM)) * 0.6));
        return makeEdgeMatch(h.parcel, h.sub, h.rev, h.heading, h.distToEnd, h.xte, conf);
    }

    private List<SnapHit> snapHits(VehiclePose pose, double maxDistM, double maxHeadingDiffDeg, int maxCount) {
        List<SnapHit> none = new ArrayList<SnapHit>(0);
        if (!available || pose == null || !pose.isValidCoordinate() || maxCount < 1) return none;
        int qLon = (int) toHafUnit(pose.lonDeg);
        int qLat = (int) toHafUnit(pose.latDeg);
        if (qLon < minLonU || qLon >= maxLonU || qLat < minLatU || qLat >= maxLatU) return none;

        int gx = globalCellX(qLon);
        int gy = globalCellY(qLat);

        List<DecodedParcel> candidates = new ArrayList<DecodedParcel>(4);
        DecodedParcel center = loadParcelByGlobalCell(gx, gy);
        if (center != null) candidates.add(center);

        // Also include neighboring parcel if pose is close to a parcel edge.
        int pMinLon = parcelOrigin(gx, cx0, nx1, nx2, cx1, cx2, minLonU);
        int pMinLat = parcelOrigin(gy, cy0, ny1, ny2, cy1, cy2, minLatU);
        double dxLeftM = (qLon - pMinLon) * 0.245;
        double dxRightM = ((pMinLon + cx2) - qLon) * 0.245;
        double dyBotM = (qLat - pMinLat) * 0.309;
        double dyTopM = ((pMinLat + cy2) - qLat) * 0.309;
        int nGx = gx + (dxLeftM < BORDER_MARGIN_M ? -1 : (dxRightM < BORDER_MARGIN_M ? 1 : 0));
        int nGy = gy + (dyBotM < BORDER_MARGIN_M ? -1 : (dyTopM < BORDER_MARGIN_M ? 1 : 0));
        if (nGx != gx) {
            DecodedParcel p = loadParcelByGlobalCell(nGx, gy);
            if (p != null) candidates.add(p);
        }
        if (nGy != gy) {
            DecodedParcel p = loadParcelByGlobalCell(gx, nGy);
            if (p != null) candidates.add(p);
        }
        if (nGx != gx && nGy != gy) {
            DecodedParcel p = loadParcelByGlobalCell(nGx, nGy);
            if (p != null) candidates.add(p);
        }

        List<SnapHit> hits = new ArrayList<SnapHit>(maxCount + 1);

        for (int ci = 0; ci < candidates.size(); ci++) {
            DecodedParcel dp = candidates.get(ci);
            for (int si = 0; si < dp.subCount; si++) {
                int cnt = dp.polyCnt[si] & 0xffff;
                int base = dp.polyOff[si];
                if (cnt < 2) continue;
                int ow = dp.oneWay[si] & 0xff;
                boolean allowFwd = ow == 0 || ow == 1;
                boolean allowBwd = ow == 0 || ow == 2;
                if (!allowFwd && !allowBwd) continue;

                // Quick bounding box cull (~50m padding = 200 HAF units)
                int pad = 200;
                int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
                for (int k = 0; k < cnt; k++) {
                    int px = dp.ptsLonU[base + k], py = dp.ptsLatU[base + k];
                    if (px < minX) minX = px; if (px > maxX) maxX = px;
                    if (py < minY) minY = py; if (py > maxY) maxY = py;
                }
                if (qLon < minX - pad || qLon > maxX + pad || qLat < minY - pad || qLat > maxY + pad) continue;

                // Find closest polyline segment
                double segBestXte = Double.MAX_VALUE, segBestRight = 0.0, segBestBeyond = 0.0;
                int bestSegIdx = 0;
                double bestSegT = 0.0;
                double arcBefore = 0.0;
                double bestArcFromStart = 0.0;
                double cosLat = Math.max(0.1, Math.cos(Math.toRadians(pose.latDeg)));
                double scaleLonM = 111194.9 / HAF_UNITS_PER_DEGREE * cosLat;
                double scaleLatM = 111194.9 / HAF_UNITS_PER_DEGREE;

                for (int k = 0; k < cnt - 1; k++) {
                    double ax = (dp.ptsLonU[base + k] - qLon) * scaleLonM;
                    double ay = (dp.ptsLatU[base + k] - qLat) * scaleLatM;
                    double bx = (dp.ptsLonU[base + k + 1] - qLon) * scaleLonM;
                    double by = (dp.ptsLatU[base + k + 1] - qLat) * scaleLatM;
                    double vx = bx - ax, vy = by - ay;
                    double segLen = Math.sqrt(vx * vx + vy * vy);
                    double line = segLen <= 1e-6 ? 0.0 : -(ax * vx + ay * vy) / (vx * vx + vy * vy);
                    double t = Math.max(0.0, Math.min(1.0, line));
                    double cx = ax + t * vx, cy = ay + t * vy;
                    double xte = Math.sqrt(cx * cx + cy * cy);
                    if (xte < segBestXte) {
                        segBestXte = xte;
                        segBestBeyond = k == 0 && line < 0.0 ? -line * segLen : k == cnt - 2 && line > 1.0 ? (line - 1.0) * segLen : 0.0;
                        double beside = segBestBeyond > 0.0 ? Math.sqrt(Math.max(0.0, xte * xte - segBestBeyond * segBestBeyond)) : xte;
                        segBestRight = ax * vy - ay * vx <= 0.0 ? beside : -beside;
                        bestSegIdx = k;
                        bestSegT = t;
                        bestArcFromStart = arcBefore + t * segLen;
                    }
                    arcBefore += segLen;
                }
                if (segBestXte > maxDistM) continue;

                double segHdgFwd = bearingHaf(
                        dp.ptsLonU[base + bestSegIdx], dp.ptsLatU[base + bestSegIdx],
                        dp.ptsLonU[base + bestSegIdx + 1], dp.ptsLatU[base + bestSegIdx + 1]);
                double totalArc = Math.max(bestArcFromStart, arcBefore);

                for (int d = 0; d < 2; d++) {
                    boolean rev = (d == 1);
                    if (rev ? !allowBwd : !allowFwd) continue;
                    double hdg = rev ? VehiclePose.normalize360(segHdgFwd + 180.0) : segHdgFwd;
                    double hDiff = pose.hasBearing() ? VehiclePose.angularDiffDeg(pose.bearingDeg, hdg) : 0.0;
                    if (pose.hasBearing() && hDiff > maxHeadingDiffDeg) continue;
                    double score = segBestXte + hDiff * 0.4;
                    offerHit(hits, maxCount, new SnapHit(score, segBestXte, rev ? -segBestRight : segBestRight, segBestBeyond,
                            rev ? bestArcFromStart : Math.max(0.0, totalArc - bestArcFromStart),
                            (float) hdg, dp, si, rev));
                }
            }
        }
        return hits;
    }

    private static final int MAX_NEAR_ROADS = 10;

    /** A road's identity that survives its parcel leaving the cache, unlike an edge id. */
    private static long roadKey(DecodedParcel parcel, int sub, boolean rev) {
        return (parcel.key >>> 32) << 41 | (parcel.key & 0xffffffL) << 17 | (long) sub << 1 | (rev ? 1L : 0L);
    }

    /** The roads a pose could be on, for {@link RoadTracker}. */
    synchronized List<RoadTracker.Road> roadsNear(VehiclePose pose, double maxDistM, double maxHeadingDiffDeg) {
        List<RoadTracker.Road> out = new ArrayList<RoadTracker.Road>();
        for (SnapHit h : snapHits(pose, maxDistM, maxHeadingDiffDeg, MAX_NEAR_ROADS)) {
            out.add(new RoadTracker.Road(roadKey(h.parcel, h.sub, h.rev), match(h, maxDistM), h.parcel.lengthM[h.sub], h.right, h.beyond,
                    RoadTracker.usualOffset(h.parcel.oneWay[h.sub] == 0, h.parcel.lanes[h.sub])));
        }
        return out;
    }

    private DecodedParcel parcelOf(long roadKey) {
        return loadParcelByGlobalCell((int) (roadKey >>> 41), (int) (roadKey >>> 17) & 0xffffff);
    }

    /**
     * Every road the car can reach from {@code toNodeM} before the end of a road within {@code limitM}: roadKey -> {distance to the road's
     * start (negative for the road the car is on), cost of the exits taken, junctions passed}, cheapest way first.
     */
    synchronized void reach(long road, double toNodeM, double limitM, RouteStep route, RouteStep before, double passThroughM,
            double wrongExitCost, double notStraightCost, Map<Long, double[]> out) {
        DecodedParcel parcel = parcelOf(road);
        int sub = (int) (road >>> 1) & 0xffff;
        if (parcel == null || sub >= parcel.subCount) return;
        reachFrom(parcel, sub, (road & 1L) != 0L, toNodeM - parcel.lengthM[sub], 0.0, 0, 0,
                limitM, route, before, passThroughM, wrongExitCost, notStraightCost, out);
    }

    private void reachFrom(DecodedParcel parcel, int sub, boolean rev, double toStart, double cost, int junctions, int hop,
            double limitM, RouteStep route, RouteStep before, double passThroughM, double wrongExitCost, double notStraightCost,
            Map<Long, double[]> out) {
        long key = roadKey(parcel, sub, rev);
        double[] known = out.get(key);
        if (known != null && (known[1] < cost || known[1] == cost && known[0] <= toStart)) return;
        out.put(key, new double[] {toStart, cost, junctions});
        double end = toStart + parcel.lengthM[sub];
        if (end > limitM || hop >= MAX_WALK_HOPS || out.size() > 200) return;
        int point = parcel.polyOff[sub] + (rev ? 0 : (parcel.polyCnt[sub] & 0xffff) - 1);
        List<SpokeCand> spokes = collectOutgoingWithSeam(parcel, rev ? parcel.sNode[sub] : parcel.eNode[sub],
                parcel.ptsLonU[point], parcel.ptsLatU[point], parcel.key, sub).spokes;
        int exit = -1;
        double other = 0.0;
        int id = encodeEdgeId(seqOf(parcel.key), sub, rev);
        RouteStep turn = route != null && route.source == this && route.approachEdgeId == id ? route
                : before != null && before.source == this && before.approachEdgeId == id ? before : null;
        if (spokes.size() > 1 && turn != null) {
            for (int i = 0; i < spokes.size(); i++) {
                SpokeCand c = spokes.get(i);
                if (encodeEdgeId(seqOf(c.parcel.key), c.subIdx, c.rev) == turn.exitEdgeId) { exit = i; other = wrongExitCost; }
            }
        } else if (spokes.size() > 1 && end < passThroughM) {
            SpokeCand straight = straightThrough(spokes, rev ? parcel.bwdEndBrg[sub] : parcel.fwdEndBrg[sub], parcel.roadNames[sub]);
            if (straight != null) { exit = spokes.indexOf(straight); other = notStraightCost; }
        }
        for (int i = 0; i < spokes.size(); i++) {
            SpokeCand c = spokes.get(i);
            reachFrom(c.parcel, c.subIdx, c.rev, end, cost + (exit < 0 || exit == i ? 0.0 : other),
                    junctions + (spokes.size() > 1 ? 1 : 0), hop + 1, limitM, route, before, passThroughM, wrongExitCost, notStraightCost, out);
        }
    }

    /** The link id the bump and notice layers use for a road, 0 when it has none. */
    public synchronized int recordLinkId(EdgeMatch edge) {
        DecodedParcel parcel = parcelBySeq((edge.edgeId >>> 17) & 0x3fff);
        int sub = (edge.edgeId >>> 1) & 0xffff;
        return parcel == null || parcel.bothRecordIds == null || sub >= parcel.subCount ? 0 : parcel.bothRecordIds[sub];
    }

    /** Farthest a record may lie from the road its link id names. */
    private static final double RECORD_MAX_M = 60.0;

    /**
     * The place of a stock map record (camera, bump, notice) on the road its link id names, or null when no road
     * nearby has that id. The nearest road is a guess; the id is what the stock engine's data says.
     * @param directed the id names one direction of travel (camera layer), else the link as a whole
     */
    public synchronized EdgeMatch recordEdge(int lonU, int latU, float headingDeg, int linkId, boolean directed) {
        if (!available || linkId == 0) return null;
        int gx = globalCellX(lonU), gy = globalCellY(latU);
        EdgeMatch best = recordEdgeIn(loadParcelByGlobalCell(gx, gy), lonU, latU, headingDeg, linkId, directed, null);
        if (best != null) return best;
        DecodedParcel home = loadParcelByGlobalCell(gx, gy);
        if (home == null || !nearParcelEdge(home, lonU, latU)) return null;
        for (DecodedParcel next : findNeighborParcels(home, lonU, latU)) {
            best = recordEdgeIn(next, lonU, latU, headingDeg, linkId, directed, best);
        }
        return best;
    }

    /** The engine puts its place on the road itself; farther off the number means another road than ours. */
    static final double STOCK_MAX_M = 12.0;
    /** Without the number: the only road this close to the engine's place, with the next one this much farther. */
    static final double STOCK_ALONE_M = 3.0, STOCK_ALONE_GAP_M = 4.0;

    /**
     * The road the stock engine has the car on, {@code drivenM} further along (driven since the engine was asked), or
     * null when our map has no such road there. Found by the link's number, else by the place alone.
     */
    public synchronized EdgeMatch stockEdge(StockRoad at, double drivenM) {
        if (!available || at == null || at.status != StockRoad.OK) return null;
        if (at.lonU < minLonU || at.lonU >= maxLonU || at.latU < minLatU || at.latU >= maxLatU) return null;
        DecodedParcel home = loadParcelByGlobalCell(globalCellX(at.lonU), globalCellY(at.latU));
        if (home == null) return null;
        StockHits hits = new StockHits();
        stockEdgeIn(home, at, hits);
        if (nearParcelEdge(home, at.lonU, at.latU)) {
            for (DecodedParcel next : findNeighborParcels(home, at.lonU, at.latU)) stockEdgeIn(next, at, hits);
        }
        EdgeMatch found = hits.named != null ? hits.named
                : hits.nearestM <= STOCK_ALONE_M && hits.secondM - hits.nearestM >= STOCK_ALONE_GAP_M ? hits.nearest : null;
        if (found == null) return null;
        DecodedParcel parcel = parcelBySeq((found.edgeId >>> 17) & 0x3fff);
        return parcel == null ? null : makeEdgeMatch(parcel, (found.edgeId >>> 1) & 0xffff, (found.edgeId & 1) != 0,
                found.headingDeg, Math.max(0.0, found.distanceToNodeToM - Math.max(0.0, drivenM)),
                found.crossTrackErrorM, 1f);
    }

    /** The nearest road with the engine's number, and the nearest of any number with how far the next one is. */
    private static final class StockHits {
        EdgeMatch named, nearest;
        double nearestM = Double.MAX_VALUE, secondM = Double.MAX_VALUE;
    }

    private void stockEdgeIn(DecodedParcel dp, StockRoad at, StockHits hits) {
        if (dp == null || dp.linkIds == null) return;
        double cosLat = Math.max(0.1, Math.cos(Math.toRadians(at.latU / HAF_UNITS_PER_DEGREE)));
        double scaleLatM = 111194.9 / HAF_UNITS_PER_DEGREE, scaleLonM = scaleLatM * cosLat;
        int wanted = at.linkId();
        for (int si = 0; si < dp.subCount; si++) {
            int base = dp.polyOff[si], cnt = dp.polyCnt[si] & 0xffff;
            double nearest = STOCK_MAX_M, along = 0.0, before = 0.0, heading = 0.0;
            boolean found = false;
            for (int k = 0; k + 1 < cnt; k++) {
                double ax = (dp.ptsLonU[base + k] - at.lonU) * scaleLonM, ay = (dp.ptsLatU[base + k] - at.latU) * scaleLatM;
                double vx = (dp.ptsLonU[base + k + 1] - at.lonU) * scaleLonM - ax;
                double vy = (dp.ptsLatU[base + k + 1] - at.latU) * scaleLatM - ay;
                double len = Math.sqrt(vx * vx + vy * vy);
                double t = len <= 1e-6 ? 0.0 : Math.max(0.0, Math.min(1.0, -(ax * vx + ay * vy) / (len * len)));
                double cx = ax + t * vx, cy = ay + t * vy, d = Math.sqrt(cx * cx + cy * cy);
                if (d < nearest) {
                    nearest = d; along = before + t * len; found = true;
                    heading = bearingHaf(dp.ptsLonU[base + k], dp.ptsLatU[base + k], dp.ptsLonU[base + k + 1], dp.ptsLatU[base + k + 1]);
                }
                before += len;
            }
            if (!found) continue;
            // A one-way road is only driven its way, whatever the record says.
            int way = dp.oneWay[si] & 0xff;
            boolean rev = way == 2 || way != 1 && !at.forward;
            boolean named = dp.linkIds[si] == wanted;
            if (!named && nearest > STOCK_ALONE_M + STOCK_ALONE_GAP_M) continue;
            EdgeMatch edge = makeEdgeMatch(dp, si, rev, (float) (rev ? VehiclePose.normalize360(heading + 180.0) : heading),
                    rev ? along : Math.max(0.0, dp.lengthM[si] - along), nearest, 1f);
            if (named && (hits.named == null || nearest < hits.named.crossTrackErrorM)) hits.named = edge;
            if (nearest < hits.nearestM) {
                hits.secondM = hits.nearestM; hits.nearestM = nearest; hits.nearest = edge;
            } else {
                hits.secondM = Math.min(hits.secondM, nearest);
            }
        }
    }

    private EdgeMatch recordEdgeIn(DecodedParcel dp, int lonU, int latU, float headingDeg, int linkId, boolean directed,
            EdgeMatch best) {
        if (dp == null || dp.bothRecordIds == null) return best;
        double cosLat = Math.max(0.1, Math.cos(Math.toRadians(latU / HAF_UNITS_PER_DEGREE)));
        double scaleLatM = 111194.9 / HAF_UNITS_PER_DEGREE, scaleLonM = scaleLatM * cosLat;
        for (int si = 0; si < dp.subCount; si++) {
            boolean fwd = directed ? dp.fwdRecordIds[si] == linkId : dp.bothRecordIds[si] == linkId;
            if (!fwd && !(directed && dp.bwdRecordIds[si] == linkId)) continue;
            int base = dp.polyOff[si], cnt = dp.polyCnt[si] & 0xffff;
            double nearest = RECORD_MAX_M, along = 0.0, before = 0.0, heading = 0.0;
            boolean found = false;
            for (int k = 0; k + 1 < cnt; k++) {
                double ax = (dp.ptsLonU[base + k] - lonU) * scaleLonM, ay = (dp.ptsLatU[base + k] - latU) * scaleLatM;
                double vx = (dp.ptsLonU[base + k + 1] - lonU) * scaleLonM - ax, vy = (dp.ptsLatU[base + k + 1] - latU) * scaleLatM - ay;
                double len = Math.sqrt(vx * vx + vy * vy);
                double t = len <= 1e-6 ? 0.0 : Math.max(0.0, Math.min(1.0, -(ax * vx + ay * vy) / (len * len)));
                double cx = ax + t * vx, cy = ay + t * vy, d = Math.sqrt(cx * cx + cy * cy);
                if (d < nearest) {
                    nearest = d; along = before + t * len; found = true;
                    heading = bearingHaf(dp.ptsLonU[base + k], dp.ptsLatU[base + k], dp.ptsLonU[base + k + 1], dp.ptsLatU[base + k + 1]);
                }
                before += len;
            }
            if (!found || best != null && best.crossTrackErrorM <= nearest) continue;
            boolean rev = directed ? !fwd : VehiclePose.angularDiffDeg(headingDeg, (float) heading) > 90.0;
            best = makeEdgeMatch(dp, si, rev, (float) (rev ? VehiclePose.normalize360(heading + 180.0) : heading),
                    rev ? along : Math.max(0.0, dp.lengthM[si] - along), nearest, 1f);
        }
        return best;
    }

    /** Along-road distance before any unresolved junction. A direction cone
     * alone cannot distinguish a camera past the turn from one on our road.
     * Stop at a branch instead of assuming the stock engine's continuation. */
    public synchronized double distanceOnApproach(EdgeMatch start, EdgeMatch target, double limitM) {
        return distanceOnApproach(start, target, limitM, null);
    }

    public synchronized double distanceOnApproach(EdgeMatch start, EdgeMatch target, double limitM,
            RouteStep route) {
        return distanceOnApproach(start, target, limitM, route, 0.0);
    }

    /** Largest turn from the incoming heading that still counts as driving straight through a junction. */
    static final double PASS_STRAIGHT_MAX_DEG = 25.0;
    /** Every other branch must turn at least this much, so "straight" is unmistakable. */
    static final double PASS_OTHER_MIN_DEG = 45.0;

    /**
     * @param passThroughM the phone's distance to its next maneuver, minus a margin (0 = unknown). Junctions
     *        nearer than this are not the phone's maneuver, so the route goes straight through them; the walk
     *        follows the one branch within 25 degrees of straight when every other branch turns 45 degrees or
     *        more, and still stops at any junction without such an unmistakable straight road.
     */
    public synchronized double distanceOnApproach(EdgeMatch start, EdgeMatch target, double limitM,
            RouteStep route, double passThroughM) {
        if (target == null || target.edgeId <= 0) return Double.NaN;
        return walkApproach(start, target, limitM, route, passThroughM, 0, null);
    }

    /**
     * As {@link #distanceOnApproach(EdgeMatch, EdgeMatch, double, RouteStep, double)}, but at the first pass-through
     * junction with two or three near-straight branches (each under 45 degrees) that no rule resolves, every such
     * branch is walked (no further forks). On success {@code fork} receives {parcel key, node, branch, branches}.
     * A camera found this way is only on one of the roads; the caller must not warn unless the same warning waits
     * on every branch (HafAipCameraReader.nearestOnApproach).
     */
    public synchronized double distanceOnApproachFork(EdgeMatch start, EdgeMatch target, double limitM,
            RouteStep route, double passThroughM, long[] fork) {
        if (target == null || target.edgeId <= 0 || fork == null || fork.length < 4) return Double.NaN;
        fork[0] = 0L; fork[1] = -1L; fork[2] = -1L; fork[3] = 0L;
        return walkApproach(start, target, limitM, route, passThroughM, 0, fork);
    }

    /**
     * Along-road distance to the start of the next ATTR_TUNNEL link, 0 when the start link itself is a tunnel,
     * NaN when no tunnel begins within {@code limitM} on the confirmed approach. The walk is the camera walk
     * ({@link #distanceOnApproach(EdgeMatch, EdgeMatch, double, RouteStep, double)}): it stops at any junction
     * the route step or an unmistakable straight pass-through does not resolve.
     */
    public synchronized double tunnelOnApproach(EdgeMatch start, double limitM, RouteStep route, double passThroughM) {
        if (start != null && (start.linkAttrs & ATTR_TUNNEL) != 0) return 0.0;
        return walkApproach(start, null, limitM, route, passThroughM, 0, null);
    }

    /**
     * Along-road distance to the next node where the map's stock guide record for the walked pair
     * (link -> next link) converts to the cluster toll icon (0xb2, e.g. a toll plaza, uHafRgCode 0x0046),
     * NaN when none lies within {@code limitM} on the same confirmed walk as {@link #tunnelOnApproach}.
     */
    public synchronized double tollOnApproach(EdgeMatch start, double limitM, RouteStep route, double passThroughM) {
        return walkApproach(start, null, limitM, route, passThroughM, ClusterIcon.TOLL, null);
    }

    /** target == null: find the first tunnel link (guideIcon 0) or the first node whose guide record gives
     * {@code guideIcon} instead of a target link. */
    private double walkApproach(EdgeMatch start, EdgeMatch target, double limitM,
            RouteStep route, double passThroughM, int guideIcon, long[] fork) {
        if (!available || start == null || !(limitM > 0) || limitM > 2000
                || start.edgeId <= 0) return Double.NaN;
        DecodedParcel parcel = parcelBySeq((start.edgeId >>> 17) & 0x3fff);
        int sub = (start.edgeId >>> 1) & 0xffff;
        boolean rev = (start.edgeId & 1) != 0;
        if (parcel == null || sub >= parcel.subCount) return Double.NaN;
        return walkFrom(parcel, sub, rev, start.distanceToNodeToM, false, new HashSet<Long>(), 0,
                target, limitM, route, passThroughM, guideIcon, fork);
    }

    private double walkFrom(DecodedParcel parcel, int sub, boolean rev, double endDistance, boolean routeUsed,
            Set<Long> seen, int firstHop, EdgeMatch target, double limitM, RouteStep route, double passThroughM,
            int guideIcon, long[] fork) {
        boolean inRotary = false;
        for (int hop = firstHop; hop < MAX_WALK_HOPS; hop++) {
            long key = (edgeKey(parcel, sub) << 1) | (rev ? 1 : 0);
            if (!seen.add(key)) return Double.NaN;
            if (target != null && encodeEdgeId(seqOf(parcel.key), sub, rev) == target.edgeId) {
                double distance = endDistance - target.distanceToNodeToM;
                return distance > 0 && distance <= limitM ? distance : Double.NaN;
            }
            if (endDistance > limitM) return Double.NaN;
            int node = rev ? parcel.sNode[sub] : parcel.eNode[sub];
            int point = parcel.polyOff[sub] + (rev ? 0 : (parcel.polyCnt[sub] & 0xffff) - 1);
            ParcelOutgoing out = collectOutgoingWithSeam(parcel, node, parcel.ptsLonU[point],
                    parcel.ptsLatU[point], parcel.key, sub);
            SpokeCand next = null;
            boolean routeJunction = !routeUsed && route != null && route.source == this
                    && route.approachEdgeId == encodeEdgeId(seqOf(parcel.key), sub, rev);
            if (routeJunction && route.roundabout) inRotary = true;
            if (inRotary || routeJunction) {
                for (SpokeCand candidate : out.spokes) {
                    if (encodeEdgeId(seqOf(candidate.parcel.key), candidate.subIdx, candidate.rev) == route.exitEdgeId) {
                        next = candidate;
                        routeUsed = true;
                        inRotary = false;
                        break;
                    }
                }
                // Stay on a uniquely directed map ring until the confirmed
                // exit. Multiple ring continuations never imply a direction.
                if (next == null && inRotary) {
                    for (SpokeCand candidate : out.spokes) {
                        if ((candidate.linkAttrs & ATTR_ROTARY) == 0) continue;
                        if (next != null) return Double.NaN;
                        next = candidate;
                    }
                }
            } else if (out.spokes.size() == 1) {
                next = out.spokes.get(0);
            } else if (passThroughM > 0 && endDistance < passThroughM) {
                float inHeading = rev ? parcel.bwdEndBrg[sub] : parcel.fwdEndBrg[sub];
                next = straightThrough(out.spokes, inHeading, parcel.roadNames[sub]);
                if (next == null && target != null && fork != null && fork[3] == 0L) {
                    return walkFork(out.spokes, inHeading, parcel.key, node, endDistance, routeUsed, seen, hop + 1,
                            target, limitM, route, passThroughM, guideIcon, fork);
                }
            }
            if (next == null) return Double.NaN;
            if ((next.linkAttrs & ATTR_ROTARY) != 0 && !inRotary) return Double.NaN;
            if (target == null && guideIcon <= 0 && (next.linkAttrs & ATTR_TUNNEL) != 0) return endDistance;
            if (target == null && guideIcon > 0 && next.parcel == parcel && parcel.linkIds != null) {
                int[] pairs = rev ? parcel.bwdGuides[sub] : parcel.fwdGuides[sub];
                int exitLink = parcel.linkIds[next.subIdx];
                for (int k = 0; pairs != null && k + 1 < pairs.length; k += 2) {
                    if (pairs[k] == exitLink && HafGuideCodes.clusterIcon(pairs[k + 1]) == guideIcon) return endDistance;
                }
            }
            parcel = next.parcel; sub = next.subIdx; rev = next.rev;
            endDistance += parcel.lengthM[sub];
        }
        return Double.NaN;
    }

    /** Walks each near-straight branch of an unresolved pass-through junction once (see distanceOnApproachFork). */
    private double walkFork(List<SpokeCand> spokes, float inHeading, long parcelKey, int node, double endDistance,
            boolean routeUsed, Set<Long> seen, int hop, EdgeMatch target, double limitM, RouteStep route,
            double passThroughM, int guideIcon, long[] fork) {
        List<SpokeCand> near = new ArrayList<SpokeCand>();
        for (SpokeCand candidate : spokes) {
            if ((candidate.linkAttrs & ATTR_ROTARY) != 0) return Double.NaN;
            double turn = Math.abs(VehiclePose.signedRelativeDeg(candidate.outBearingDeg, inHeading));
            if (turn < PASS_OTHER_MIN_DEG) near.add(candidate);
        }
        if (near.size() < 2 || near.size() > 3) return Double.NaN;
        for (int i = 0; i < near.size(); i++) {
            SpokeCand next = near.get(i);
            fork[0] = parcelKey; fork[1] = node; fork[2] = i; fork[3] = near.size();
            double d = walkFrom(next.parcel, next.subIdx, next.rev, endDistance + next.parcel.lengthM[next.subIdx],
                    routeUsed, new HashSet<Long>(seen), hop, target, limitM, route, passThroughM, guideIcon, fork);
            if (!Double.isNaN(d)) return d;
        }
        fork[0] = 0L; fork[1] = -1L; fork[2] = -1L; fork[3] = 0L;
        return Double.NaN;
    }

    private static SpokeCand straightThrough(List<SpokeCand> spokes, float inHeading, String inRoad) {
        float[] bearings = new float[spokes.size()];
        String[] names = new String[spokes.size()];
        boolean[] rotary = new boolean[spokes.size()];
        for (int i = 0; i < bearings.length; i++) {
            SpokeCand c = spokes.get(i);
            bearings[i] = c.outBearingDeg; names[i] = c.roadName; rotary[i] = (c.linkAttrs & ATTR_ROTARY) != 0;
        }
        int i = passStraightIndex(inHeading, inRoad, bearings, names, rotary);
        return i < 0 ? null : spokes.get(i);
    }

    /**
     * The branch a route without a maneuver here takes, or -1. Either the only branch within 25 degrees of straight
     * when every other branch turns 45 degrees or more, or else the only branch within 25 degrees that keeps the
     * incoming road's name when no other branch under 45 degrees has it. Car 2026-12-22: on Suin-ro the next camera
     * waited 0 degrees ahead on Suin-ro while a 27-degree ramp left for an expressway, and the walk stopped there,
     * so the camera came up 145 m before it instead of about 490 m.
     */
    public static int passStraightIndex(float inHeading, String inRoad, float[] bearings, String[] names,
            boolean[] rotary) {
        int best = -1;
        boolean clear = true;
        for (int i = 0; i < bearings.length; i++) {
            if (rotary != null && rotary[i]) return -1;
            double turn = Math.abs(VehiclePose.signedRelativeDeg(bearings[i], inHeading));
            if (turn <= PASS_STRAIGHT_MAX_DEG) {
                if (best >= 0) clear = false;
                else best = i;
            } else if (turn < PASS_OTHER_MIN_DEG) {
                clear = false;
            }
        }
        if (best >= 0 && clear) return best;
        if (inRoad == null || inRoad.length() == 0) return -1;
        int same = -1;
        for (int i = 0; i < bearings.length; i++) {
            double turn = Math.abs(VehiclePose.signedRelativeDeg(bearings[i], inHeading));
            if (turn >= PASS_OTHER_MIN_DEG || names == null || !inRoad.equals(names[i])) continue;
            if (same >= 0 || turn > PASS_STRAIGHT_MAX_DEG) return -1;
            same = i;
        }
        return same;
    }

    @Override
    public synchronized NodeSpokes walkToJunction(
            EdgeMatch start,
            double targetDistanceM,
            double toleranceM,
            String preferredAfterRoad) {
        if (!available || start == null || start.edgeId <= 0) return null;
        // Edge ids are signed Java ints.  Keep bit 31 clear; the stock parcel
        // sequence is an unsigned 14-bit slot in the portable id.
        int seq = (start.edgeId >>> 17) & 0x3fff;
        int subIdx = (start.edgeId >>> 1) & 0xffff;
        boolean rev = (start.edgeId & 1) != 0;

        DecodedParcel curParcel = parcelBySeq(seq);
        if (curParcel == null || subIdx < 0 || subIdx >= curParcel.subCount) return null;

        int curSub = subIdx;
        boolean curRev = rev;
        double walked = start.distanceToNodeToM;
        EdgeMatch approach = start;
        String prefNorm = CompactMapPackReader.normalizeRoad(preferredAfterRoad);

        for (int hop = 0; hop < MAX_WALK_HOPS; hop++) {
            int junctionNode = curRev ? curParcel.sNode[curSub] : curParcel.eNode[curSub];
            int jLonU = curRev ? curParcel.ptsLonU[curParcel.polyOff[curSub]]
                    : curParcel.ptsLonU[curParcel.polyOff[curSub] + (curParcel.polyCnt[curSub] & 0xffff) - 1];
            int jLatU = curRev ? curParcel.ptsLatU[curParcel.polyOff[curSub]]
                    : curParcel.ptsLatU[curParcel.polyOff[curSub] + (curParcel.polyCnt[curSub] & 0xffff) - 1];
            float inHeading = curRev ? curParcel.bwdEndBrg[curSub] : curParcel.fwdEndBrg[curSub];

            ParcelOutgoing resolved = collectOutgoingWithSeam(curParcel, junctionNode, jLonU, jLatU, curParcel.key, curSub);
            String curRoadName = curParcel.roadNames[curSub];
            curParcel = resolved.parcel;
            List<SpokeCand> outgoing = resolved.spokes;

            boolean hasDistanceMatch = Math.abs(walked - targetDistanceM) <= toleranceM;
            boolean hasRotary = hasRotarySpoke(outgoing);
            boolean hasBranch = outgoing.size() >= 2;
            boolean matchesPreferred = false;
            if (!prefNorm.isEmpty()) {
                for (int i = 0; i < outgoing.size(); i++) {
                    String nNorm = CompactMapPackReader.normalizeRoad(outgoing.get(i).roadName);
                    if (!nNorm.isEmpty() && (nNorm.equals(prefNorm) || nNorm.contains(prefNorm) || prefNorm.contains(nNorm))) {
                        matchesPreferred = true;
                        break;
                    }
                }
            }
            if (hasRotary && (hasDistanceMatch || walked + 15.0 >= targetDistanceM || matchesPreferred)) {
                NodeSpokes rotarySpokes = buildRotarySpokes(
                        junctionNode, jLonU, jLatU, inHeading, walked, approach, outgoing);
                if (rotarySpokes != null) return rotarySpokes;
            }
            boolean tunnelEntrance = hasDistanceMatch && outgoing.size() == 1
                    && (approach.linkAttrs & ATTR_TUNNEL) == 0
                    && (outgoing.get(0).linkAttrs & ATTR_TUNNEL) != 0;
            if ((hasBranch && (hasDistanceMatch || walked + 15.0 >= targetDistanceM || matchesPreferred))
                    || tunnelEntrance || (hasDistanceMatch && !approach.intersectionName.isEmpty())
                    || outgoing.isEmpty()) {
                return buildSpokes(junctionNode >= 0 ? junctionNode : curSub, inHeading, outgoing, false, walked, approach);
            }
            if (walked > targetDistanceM + toleranceM) {
                return null;
            }

            SpokeCand next = pickContinuation(outgoing, curRoadName, inHeading);
            if (next == null) {
                return hasBranch ? buildSpokes(junctionNode >= 0 ? junctionNode : curSub, inHeading, outgoing, false, walked, approach) : null;
            }
            curParcel = next.parcel;
            curSub = next.subIdx;
            curRev = next.rev;
            walked += curParcel.lengthM[curSub];
            float stepHdg = curRev ? curParcel.bwdStartBrg[curSub] : curParcel.fwdStartBrg[curSub];
            approach = makeEdgeMatch(curParcel, curSub, curRev, stepHdg, 0.0, start.crossTrackErrorM, start.confidence);
        }
        return null;
    }

    @Override
    public synchronized NodeSpokes walkToNextJunction(
            EdgeMatch start,
            double afterWalkedM,
            double maxWalkedM,
            String preferredAfterRoad) {
        if (!available || start == null || start.edgeId <= 0) return null;
        int seq = (start.edgeId >>> 17) & 0x3fff;
        int subIdx = (start.edgeId >>> 1) & 0xffff;
        boolean rev = (start.edgeId & 1) != 0;

        DecodedParcel curParcel = parcelBySeq(seq);
        if (curParcel == null || subIdx < 0 || subIdx >= curParcel.subCount) return null;

        int curSub = subIdx;
        boolean curRev = rev;
        double walked = start.distanceToNodeToM;
        EdgeMatch approach = start;

        for (int hop = 0; hop < MAX_WALK_HOPS; hop++) {
            int junctionNode = curRev ? curParcel.sNode[curSub] : curParcel.eNode[curSub];
            int jLonU = curRev ? curParcel.ptsLonU[curParcel.polyOff[curSub]]
                    : curParcel.ptsLonU[curParcel.polyOff[curSub] + (curParcel.polyCnt[curSub] & 0xffff) - 1];
            int jLatU = curRev ? curParcel.ptsLatU[curParcel.polyOff[curSub]]
                    : curParcel.ptsLatU[curParcel.polyOff[curSub] + (curParcel.polyCnt[curSub] & 0xffff) - 1];
            float inHeading = curRev ? curParcel.bwdEndBrg[curSub] : curParcel.fwdEndBrg[curSub];

            ParcelOutgoing resolved = collectOutgoingWithSeam(curParcel, junctionNode, jLonU, jLatU, curParcel.key, curSub);
            String curRoadName = curParcel.roadNames[curSub];
            curParcel = resolved.parcel;
            List<SpokeCand> outgoing = resolved.spokes;

            if (walked > afterWalkedM + 1.0) {
                if (hasRotarySpoke(outgoing)) {
                    NodeSpokes rotarySpokes = buildRotarySpokes(
                            junctionNode, jLonU, jLatU, inHeading, walked, approach, outgoing);
                    if (rotarySpokes != null) return rotarySpokes;
                }
                if (outgoing.size() >= 2 || outgoing.isEmpty()) {
                    return buildSpokes(junctionNode >= 0 ? junctionNode : curSub, inHeading, outgoing, false, walked, approach);
                }
            }
            if (walked > maxWalkedM) return null;

            SpokeCand next = pickContinuation(outgoing, curRoadName, inHeading);
            if (next == null) return null;
            curParcel = next.parcel;
            curSub = next.subIdx;
            curRev = next.rev;
            walked += curParcel.lengthM[curSub];
            float stepHdg = curRev ? curParcel.bwdStartBrg[curSub] : curParcel.fwdStartBrg[curSub];
            approach = makeEdgeMatch(curParcel, curSub, curRev, stepHdg, 0.0, start.crossTrackErrorM, start.confidence);
        }
        return null;
    }

    private static final class ParcelOutgoing {
        final DecodedParcel parcel;
        final List<SpokeCand> spokes;
        ParcelOutgoing(DecodedParcel parcel, List<SpokeCand> spokes) {
            this.parcel = parcel;
            this.spokes = spokes;
        }
    }

    private ParcelOutgoing collectOutgoingWithSeam(
            DecodedParcel dp,
            int nodeId,
            int lonU,
            int latU,
            long ignoreParcelKey,
            int ignoreSubIdx) {
        // Callers always ask about one end of their own road, so the road and its end name the junction.
        int first = dp.polyOff[ignoreSubIdx];
        boolean atStart = dp.sNode[ignoreSubIdx] == nodeId && dp.ptsLonU[first] == lonU && dp.ptsLatU[first] == latU;
        long storeGen = parcelStore.generation();
        if (storeGen != outgoingStoreGen) {
            outgoingAt.clear();
            outgoingStoreGen = storeGen;
        }
        Long key = edgeKey(dp, ignoreSubIdx) << 1 | (atStart ? 1L : 0L);
        ParcelOutgoing kept = outgoingAt.get(key);
        if (kept != null) return kept;
        outgoingScans++;
        List<SpokeCand> outgoing = collectOutgoing(dp, nodeId, lonU, latU, ignoreParcelKey, ignoreSubIdx);
        if (nearParcelEdge(dp, lonU, latU)) {
            List<DecodedParcel> neighbors = findNeighborParcels(dp, lonU, latU);
            for (int i = 0; i < neighbors.size(); i++) {
                DecodedParcel neighbor = neighbors.get(i);
                if (neighbor.key != dp.key) {
                    outgoing.addAll(collectOutgoing(neighbor, -1, lonU, latU, ignoreParcelKey, ignoreSubIdx));
                }
            }
        }
        ParcelOutgoing out = new ParcelOutgoing(dp, outgoing);
        // A parcel loaded meanwhile (by either reader) may have pushed out one this answer points to; ask again next time.
        long afterGen = parcelStore.generation();
        if (afterGen != storeGen) {
            outgoingAt.clear();
            outgoingStoreGen = afterGen;
        } else if (parcelStore.containsSame(dp.key, dp)) {
            if (outgoingAt.size() >= MAX_OUTGOING_KEPT) outgoingAt.clear();
            outgoingAt.put(key, out);
        }
        return out;
    }

    private static boolean hasRotarySpoke(List<SpokeCand> outgoing) {
        for (int i = 0; i < outgoing.size(); i++) {
            if ((outgoing.get(i).linkAttrs & ATTR_ROTARY) != 0) return true;
        }
        return false;
    }

    private long edgeKey(DecodedParcel dp, int subIdx) {
        return (((long) seqOf(dp.key)) << 16) | (subIdx & 0xffffL);
    }

    private NodeSpokes buildRotarySpokes(
            int entryNodeId,
            int entryLonU,
            int entryLatU,
            float inHeading,
            double walkedM,
            EdgeMatch approach,
            List<SpokeCand> entryOutgoing) {
        Set<Long> visitedRotary = new HashSet<Long>();
        Set<Long> seenExits = new HashSet<Long>();
        List<SpokeCand> exits = new ArrayList<SpokeCand>(8);
        List<Integer> exitLonList = new ArrayList<Integer>(8);
        List<Integer> exitLatList = new ArrayList<Integer>(8);

        long sumLonU = 0L;
        long sumLatU = 0L;
        int ringPts = 0;

        SpokeCand firstRotary = null;
        for (int i = 0; i < entryOutgoing.size(); i++) {
            SpokeCand c = entryOutgoing.get(i);
            if ((c.linkAttrs & ATTR_ROTARY) != 0) {
                if (firstRotary == null) firstRotary = c;
            } else if (seenExits.add(edgeKey(c.parcel, c.subIdx))) {
                exits.add(c);
                exitLonList.add(entryLonU);
                exitLatList.add(entryLatU);
            }
        }

        SpokeCand cur = firstRotary;
        for (int hop = 0; hop < MAX_ROTARY_HOPS && cur != null; hop++) {
            long rKey = edgeKey(cur.parcel, cur.subIdx);
            if (!visitedRotary.add(rKey)) break;

            int base = cur.parcel.polyOff[cur.subIdx];
            int cnt = cur.parcel.polyCnt[cur.subIdx] & 0xffff;
            for (int k = 0; k < cnt; k++) {
                sumLonU += cur.parcel.ptsLonU[base + k];
                sumLatU += cur.parcel.ptsLatU[base + k];
                ringPts++;
            }

            int nextNode = cur.rev ? cur.parcel.sNode[cur.subIdx] : cur.parcel.eNode[cur.subIdx];
            int nLonU = cur.rev ? cur.parcel.ptsLonU[base] : cur.parcel.ptsLonU[base + cnt - 1];
            int nLatU = cur.rev ? cur.parcel.ptsLatU[base] : cur.parcel.ptsLatU[base + cnt - 1];

            ParcelOutgoing nextOut = collectOutgoingWithSeam(
                    cur.parcel, nextNode, nLonU, nLatU, cur.parcel.key, cur.subIdx);
            SpokeCand nextRotary = null;
            for (int i = 0; i < nextOut.spokes.size(); i++) {
                SpokeCand c = nextOut.spokes.get(i);
                long ck = edgeKey(c.parcel, c.subIdx);
                if ((c.linkAttrs & ATTR_ROTARY) != 0) {
                    if (!visitedRotary.contains(ck) && nextRotary == null) {
                        nextRotary = c;
                    }
                } else if (seenExits.add(ck)) {
                    exits.add(c);
                    exitLonList.add(nLonU);
                    exitLatList.add(nLatU);
                }
            }
            if (entryNodeId >= 0 && nextNode == entryNodeId && hop > 0) {
                break;
            }
            if (hafCloseMeters(nLonU, nLatU, entryLonU, entryLatU) <= SEAM_MATCH_RADIUS_M && hop > 1) {
                break;
            }
            cur = nextRotary;
        }

        if (exits.size() < 2 || ringPts == 0) return null;

        int centerLonU = (int) (sumLonU / ringPts);
        int centerLatU = (int) (sumLatU / ringPts);
        int n = exits.size();
        float[] bearings = new float[n];
        String[] names = new String[n];
        int[] eids = new int[n];
        int[] attrs = new int[n];
        for (int i = 0; i < n; i++) {
            SpokeCand c = exits.get(i);
            int exLon = exitLonList.get(i);
            int exLat = exitLatList.get(i);
            bearings[i] = hafCloseMeters(centerLonU, centerLatU, exLon, exLat) >= 2.0
                    ? (float) bearingHaf(centerLonU, centerLatU, exLon, exLat)
                    : c.outBearingDeg;
            names[i] = c.roadName;
            eids[i] = encodeEdgeId(seqOf(c.parcel.key), c.subIdx, c.rev);
            attrs[i] = c.linkAttrs;
        }
        return new NodeSpokes(
                entryNodeId >= 0 ? entryNodeId : firstRotary.subIdx,
                inHeading, bearings, names, eids, true, walkedM, approach, attrs);
    }

    private static final class SpokeCand {
        final DecodedParcel parcel;
        final int subIdx;
        final boolean rev;
        final float outBearingDeg;
        final String roadName;
        final int linkAttrs;

        SpokeCand(DecodedParcel parcel, int subIdx, boolean rev, float outBearingDeg, String roadName, int linkAttrs) {
            this.parcel = parcel;
            this.subIdx = subIdx;
            this.rev = rev;
            this.outBearingDeg = outBearingDeg;
            this.roadName = roadName;
            this.linkAttrs = linkAttrs;
        }
    }

    private List<SpokeCand> collectOutgoing(
            DecodedParcel dp,
            int nodeId,
            int nodeLonU,
            int nodeLatU,
            long ignoreParcelKey,
            int ignoreSubIdx) {
        List<SpokeCand> out = new ArrayList<SpokeCand>(6);
        int approachAttrs = (ignoreParcelKey == dp.key && ignoreSubIdx >= 0 && ignoreSubIdx < dp.subCount)
                ? (dp.linkAttrs[ignoreSubIdx] & 0xff) : 0;
        int[] list = nodeId >= 0 ? dp.nodeAdj.get(nodeId) : null;
        if (list != null) {
            for (int k = 0; k < list.length; k++) {
                int si = list[k];
                if (dp.key == ignoreParcelKey && si == ignoreSubIdx) continue;
                int ow = dp.oneWay[si] & 0xff;
                if (!gradeCompatible(approachAttrs, dp.linkAttrs[si] & 0xff)) continue;
                boolean allowFwd = ow == 0 || ow == 1;
                boolean allowBwd = ow == 0 || ow == 2;
                if (dp.sNode[si] == nodeId && allowFwd) {
                    out.add(new SpokeCand(dp, si, false, dp.fwdStartBrg[si], dp.roadNames[si], dp.linkAttrs[si] & 0xff));
                } else if (dp.eNode[si] == nodeId && allowBwd) {
                    out.add(new SpokeCand(dp, si, true, dp.bwdStartBrg[si], dp.roadNames[si], dp.linkAttrs[si] & 0xff));
                }
            }
            if (!out.isEmpty()) return out;
        }

        // Spatial fallback for seam crossings / boundary endpoints (~16 HAF units ~= 5m).
        for (int si = 0; si < dp.subCount; si++) {
            if (dp.key == ignoreParcelKey && si == ignoreSubIdx) continue;
            int ow = dp.oneWay[si] & 0xff;
            if (!gradeCompatible(approachAttrs, dp.linkAttrs[si] & 0xff)) continue;
            boolean allowFwd = ow == 0 || ow == 1;
            boolean allowBwd = ow == 0 || ow == 2;
            int base = dp.polyOff[si];
            int cnt = dp.polyCnt[si] & 0xffff;
            if (cnt < 2) continue;
            int slon = dp.ptsLonU[base], slat = dp.ptsLatU[base];
            int elon = dp.ptsLonU[base + cnt - 1], elat = dp.ptsLatU[base + cnt - 1];
            if (allowFwd && hafCloseMeters(slon, slat, nodeLonU, nodeLatU) <= SEAM_MATCH_RADIUS_M) {
                out.add(new SpokeCand(dp, si, false, dp.fwdStartBrg[si], dp.roadNames[si], dp.linkAttrs[si] & 0xff));
            } else if (allowBwd && hafCloseMeters(elon, elat, nodeLonU, nodeLatU) <= SEAM_MATCH_RADIUS_M) {
                out.add(new SpokeCand(dp, si, true, dp.bwdStartBrg[si], dp.roadNames[si], dp.linkAttrs[si] & 0xff));
            }
        }
        return out;
    }

    /** Stock MakeNormalSideStreet does not branch from an overpass to an
     * underpass (or vice versa) at the same geometric node. */
    private static boolean gradeCompatible(int approachAttrs, int candidateAttrs) {
        boolean over = (approachAttrs & ATTR_OVERPASS) != 0;
        boolean under = (approachAttrs & ATTR_UNDERPASS) != 0;
        if (over && (candidateAttrs & ATTR_UNDERPASS) != 0) return false;
        if (under && (candidateAttrs & ATTR_OVERPASS) != 0) return false;
        return true;
    }

    /**
     * A road without a branch goes on however sharply it bends (Yeondong-ro, 58 degrees, car log 2026-12-17 18:15:
     * the walk ended there and the turn 150 m further on was not found). Turning back is not going on.
     */
    public static boolean onlyWayOn(float inHeadingDeg, float outBearingDeg) {
        return VehiclePose.angularDiffDeg(outBearingDeg, inHeadingDeg) <= 150.0;
    }

    private SpokeCand pickContinuation(List<SpokeCand> outgoing, String curRoadName, float inHeading) {
        String curNorm = CompactMapPackReader.normalizeRoad(curRoadName);
        SpokeCand best = null;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < outgoing.size(); i++) {
            SpokeCand c = outgoing.get(i);
            double diff = VehiclePose.angularDiffDeg(c.outBearingDeg, inHeading);
            if (diff > 55.0) continue;
            String n = CompactMapPackReader.normalizeRoad(c.roadName);
            double score = diff + (!curNorm.isEmpty() && curNorm.equals(n) ? -15.0 : 0.0);
            if (score < bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best == null && outgoing.size() == 1 && onlyWayOn(inHeading, outgoing.get(0).outBearingDeg)) {
            best = outgoing.get(0);
        }
        return best;
    }

    private NodeSpokes buildSpokes(
            int nodeId,
            float inHeading,
            List<SpokeCand> outgoing,
            boolean roundabout,
            double walkedM,
            EdgeMatch approach) {
        int n = outgoing.size();
        float[] bearings = new float[n];
        String[] names = new String[n];
        int[] eids = new int[n];
        int[] attrs = new int[n];
        for (int i = 0; i < n; i++) {
            SpokeCand c = outgoing.get(i);
            bearings[i] = c.outBearingDeg;
            names[i] = c.roadName;
            eids[i] = encodeEdgeId(seqOf(c.parcel.key), c.subIdx, c.rev);
            attrs[i] = c.linkAttrs;
        }
        return new NodeSpokes(nodeId, inHeading, bearings, names, eids, roundabout, walkedM, approach, attrs);
    }

    @Override
    public synchronized int guideCode(int approachEdgeId, int exitEdgeId) {
        DecodedParcel dp = parcelBySeq((approachEdgeId >>> 17) & 0x3fff);
        int at = guideIndex(dp, approachEdgeId, exitEdgeId);
        return at < 0 ? at : guidePairs(dp, approachEdgeId)[at + 1];
    }

    @Override
    public synchronized String signNames(int approachEdgeId, int exitEdgeId) {
        DecodedParcel dp = parcelBySeq((approachEdgeId >>> 17) & 0x3fff);
        String record = guideRecord(dp, approachEdgeId, exitEdgeId);
        return record.isEmpty() ? "" : record.substring(1);
    }

    @Override
    public synchronized boolean sameGuide(int approachEdgeId, int exitA, int exitB) {
        DecodedParcel dp = parcelBySeq((approachEdgeId >>> 17) & 0x3fff);
        String record = guideRecord(dp, approachEdgeId, exitA);
        return !record.isEmpty() && record.equals(guideRecord(dp, approachEdgeId, exitB));
    }

    /** Number and sign names of the guide record that lists this exit, or "". */
    private String guideRecord(DecodedParcel dp, int approachEdgeId, int exitEdgeId) {
        int at = guideIndex(dp, approachEdgeId, exitEdgeId);
        if (at < 0) return "";
        String[] signs = ((approachEdgeId & 1) == 0 ? dp.fwdSigns : dp.bwdSigns)[(approachEdgeId >>> 1) & 0xffff];
        return signs != null && at / 2 < signs.length ? signs[at / 2] : "";
    }

    /** Entering the node at the end of a forward walk (sNode -> eNode) uses the first guide field. */
    private static int[] guidePairs(DecodedParcel dp, int approachEdgeId) {
        return ((approachEdgeId & 1) == 0 ? dp.fwdGuides : dp.bwdGuides)[(approachEdgeId >>> 1) & 0xffff];
    }

    /** Index of the exit's pair in {@link #guidePairs}, or NO_DATA / NO_RECORD (both negative). */
    private int guideIndex(DecodedParcel dp, int approachEdgeId, int exitEdgeId) {
        if (dp == null || dp.linkIds == null) return HafGuideCodes.NO_DATA;
        int exitSeq = (exitEdgeId >>> 17) & 0x3fff;
        DecodedParcel xp = exitSeq == seqOf(dp.key) ? dp : parcelBySeq(exitSeq);
        if (xp == null || xp.linkIds == null) return HafGuideCodes.NO_DATA;
        int in = (approachEdgeId >>> 1) & 0xffff;
        int out = (exitEdgeId >>> 1) & 0xffff;
        if (in >= dp.subCount || out >= xp.subCount) return HafGuideCodes.NO_DATA;
        int[] pairs = guidePairs(dp, approachEdgeId);
        if (pairs == null) return HafGuideCodes.NO_DATA;
        int exitLink = xp.linkIds[out];
        if (xp != dp) {
            int dir = neighborDirection(
                    (int) ((xp.key >>> 32) - (dp.key >>> 32)), (int) xp.key - (int) dp.key);
            if (dir < 0) return HafGuideCodes.NO_DATA;
            exitLink = GUIDE_NEIGHBOR | (dir << 25) | exitLink;
        }
        for (int k = 0; k + 1 < pairs.length; k += 2) {
            if (pairs[k] == exitLink) return k;
        }
        return HafGuideCodes.NO_RECORD;
    }

    /** Guide B entry flag: the exit link lies in the neighbour parcel named by bits 25..27. */
    static final int GUIDE_NEIGHBOR = 0x10000000;

    /**
     * Direction code of a neighbour parcel as used by hafp_v4 CMainMapDalMgr::GetNeighborParcelId
     * (0x03262dfc): 0 north, 1 north-east, 2 east, 3 south-east, 4 south, 5 south-west, 6 west,
     * 7 north-west. dx/dy are global cell steps (east, north). Returns -1 when not adjacent.
     */
    public static int neighborDirection(int dx, int dy) {
        if (dx == 0 && dy == 1) return 0;
        if (dx == 1 && dy == 1) return 1;
        if (dx == 1 && dy == 0) return 2;
        if (dx == 1 && dy == -1) return 3;
        if (dx == 0 && dy == -1) return 4;
        if (dx == -1 && dy == -1) return 5;
        if (dx == -1 && dy == 0) return 6;
        if (dx == -1 && dy == 1) return 7;
        return -1;
    }

    private EdgeMatch makeEdgeMatch(
            DecodedParcel dp,
            int si,
            boolean rev,
            float heading,
            double distToEndM,
            double xteM,
            float conf) {
        int eid = encodeEdgeId(seqOf(dp.key), si, rev);
        int fromN = rev ? dp.eNode[si] : dp.sNode[si];
        int toN = rev ? dp.sNode[si] : dp.eNode[si];
        int[][] la = rev ? dp.bwdLaneAngles[si] : dp.fwdLaneAngles[si];
        int lc = (la != null && la.length > 0) ? la.length : (dp.lanes[si] & 0xff);
        return new EdgeMatch(
                eid,
                fromN,
                toN,
                dp.roadNames[si],
                heading,
                distToEndM,
                xteM,
                lc,
                la,
                dp.hwyClass[si] & 0xff,
                conf,
                dp.linkAttrs[si] & 0xff,
                rev ? dp.bwdIntersections[si] : dp.fwdIntersections[si]);
    }

    @Override
    public synchronized EdgeMatch edgeStart(int edgeId) {
        if (!available || edgeId <= 0) return null;
        DecodedParcel dp = parcelBySeq((edgeId >>> 17) & 0x3fff);
        int si = (edgeId >>> 1) & 0xffff;
        boolean rev = (edgeId & 1) != 0;
        if (dp == null || si >= dp.subCount) return null;
        return makeEdgeMatch(dp, si, rev, rev ? dp.bwdStartBrg[si] : dp.fwdStartBrg[si], dp.lengthM[si], 0.0, 1f);
    }

    private static int encodeEdgeId(int seq, int subIdx, boolean rev) {
        return ((seq & 0x3fff) << 17) | ((subIdx & 0xffff) << 1) | (rev ? 1 : 0);
    }

    private int seqOf(long key) {
        Integer existing = keyToSeq.get(key);
        if (existing != null) return existing.intValue();
        int seq;
        do {
            seq = nextParcelSeq++ & 0x3fff;
            if (seq == 0) seq = nextParcelSeq++ & 0x3fff;
        } while (seqToParcelKey.containsKey(seq));
        keyToSeq.put(key, seq);
        seqToParcelKey.put(seq, key);
        return seq;
    }

    private DecodedParcel parcelBySeq(int seq) {
        if (closed || !available || parcelStore == null) return null;
        Long key = seqToParcelKey.get(seq);
        if (key == null) return null;
        DecodedParcel cached = parcelStore.get(key);
        if (cached != null) {
            keyToSeq.get(key);
            return cached;
        }
        int gx = (int) ((key >>> 32) & 0xffffffffL);
        int gy = (int) (key & 0xffffffffL);
        return loadParcelByGlobalCell(gx, gy);
    }

    private boolean nearParcelEdge(DecodedParcel dp, int lonU, int latU) {
        return (lonU - dp.minLonU) * 0.245 < 25.0
                || (dp.maxLonU - lonU) * 0.245 < 25.0
                || (latU - dp.minLatU) * 0.309 < 25.0
                || (dp.maxLatU - latU) * 0.309 < 25.0;
    }

    private List<DecodedParcel> findNeighborParcels(DecodedParcel dp, int lonU, int latU) {
        List<DecodedParcel> result = new ArrayList<DecodedParcel>(3);
        int gx = (int) ((dp.key >>> 32) & 0xffffffffL);
        int gy = (int) (dp.key & 0xffffffffL);
        int dGx = (lonU - dp.minLonU) * 0.245 < 25.0 ? -1 : ((dp.maxLonU - lonU) * 0.245 < 25.0 ? 1 : 0);
        int dGy = (latU - dp.minLatU) * 0.309 < 25.0 ? -1 : ((dp.maxLatU - latU) * 0.309 < 25.0 ? 1 : 0);
        if (dGx != 0 && dGy != 0) {
            DecodedParcel n = loadParcelByGlobalCell(gx + dGx, gy + dGy);
            if (n != null) result.add(n);
        }
        if (dGx != 0) {
            DecodedParcel n = loadParcelByGlobalCell(gx + dGx, gy);
            if (n != null) result.add(n);
        }
        if (dGy != 0) {
            DecodedParcel n = loadParcelByGlobalCell(gx, gy + dGy);
            if (n != null) result.add(n);
        }
        return result;
    }

    private DecodedParcel loadParcelByGlobalCell(int gx, int gy) {
        if (closed || !available || parcelStore == null
                || gx < 0 || gx >= nx0 * nx1 * nx2 || gy < 0 || gy >= ny0 * ny1 * ny2) return null;
        long key = (((long) gx) << 32) | (gy & 0xffffffffL);
        DecodedParcel cached = parcelStore.get(key);
        if (cached != null) {
            seqOf(key);
            return cached;
        }

        int ix2 = gx % nx2;
        int rx = gx / nx2;
        int ix1 = rx % nx1;
        int ix0 = rx / nx1;

        int iy2 = gy % ny2;
        int ry = gy / ny2;
        int iy1 = ry % ny1;
        int iy0 = ry / ny1;

        int t0Ptr = t0TableOff + (iy0 * nx0 + ix0) * t0Stride;
        if (t0Ptr + 8 > idxBuf.length) return null;
        int t0w0 = u16le(idxBuf, t0Ptr);
        int t0Fl = u16le(idxBuf, t0Ptr + 6);
        if (t0Fl <= 2) return null;
        int volIdx = (t0w0 >>> 8) & 7;
        if (volIdx < 0 || volIdx >= volumes.length) return null;

        int t1Base = (u16le(idxBuf, t0Ptr + 2) | (u16le(idxBuf, t0Ptr + 4) << 16)) << 1;
        int t1Ptr = t1Base + (iy1 * nx1 + ix1) * t1Stride;
        if (t1Ptr + 6 > idxBuf.length) return null;
        int t2Bytes = u16le(idxBuf, t1Ptr + 4) << 1;
        if (t2Bytes <= 4 || t2Bytes > MAX_TIER2_BLOCK_BYTES) return null;
        long t2Off = ((long) (u16le(idxBuf, t1Ptr) | (u16le(idxBuf, t1Ptr + 2) << 16)) & 0xffffffffL) << 2;
        if (t2Off + t2Bytes > volumeLengths[0]) return null;

        try {
            byte[] blk = new byte[t2Bytes];
            volumes[0].seek(t2Off);
            volumes[0].readFully(blk);
            int mode = (u16le(blk, 0) >>> 1) & 3;
            int t2Idx = iy2 * nx2 + ix2;
            int entryOff = 4 + t2Idx * (mode == 1 ? 24 : 8);
            if (entryOff + 8 > blk.length) return null;
            int poff = i32le(blk, entryOff);
            int pszf = i32le(blk, entryOff + 4);
            int diskLen = pszf & 0x00ffffff;
            if (poff == -1 || diskLen <= 8 || diskLen > MAX_PARCEL_BYTES) return null;

            long parcelFileOff = (poff & 0xffffffffL) << 2;
            if (parcelFileOff + diskLen > volumeLengths[volIdx]) return null;
            byte[] raw = new byte[diskLen];
            volumes[volIdx].seek(parcelFileOff);
            volumes[volIdx].readFully(raw);

            byte[] sec;
            if ((pszf & 0x03000000) != 0) {
                sec = inflateParcel(raw);
            } else {
                sec = raw;
            }
            if (sec == null || sec.length < 0x24) return null;

            int pMinLon = parcelOrigin(gx, cx0, nx1, nx2, cx1, cx2, minLonU);
            int pMinLat = parcelOrigin(gy, cy0, ny1, ny2, cy1, cy2, minLatU);

            DecodedParcel decoded = decodeSection1(
                    key, sec, pMinLon, pMinLat, pMinLon + cx2, pMinLat + cy2);
            if (decoded != null) {
                parcelLoads++;
                DecodedParcel stored = parcelStore.putIfAbsent(key, decoded);
                long gen = parcelStore.generation();
                if (outgoingStoreGen != gen) {
                    outgoingAt.clear();
                    outgoingStoreGen = gen;
                }
                seqOf(key);
                return stored;
            }
            return null;
        } catch (IOException e) {
            return null;
        }
    }

    private int globalCellX(int value) {
        int ix0 = Math.max(0, Math.min(nx0 - 1, (value - minLonU) / cx0));
        int lon0 = minLonU + ix0 * cx0;
        int ix1 = Math.max(0, Math.min(nx1 - 1, (value - lon0) / cx1));
        int lon1 = lon0 + ix1 * cx1;
        int ix2 = Math.max(0, Math.min(nx2 - 1, (value - lon1) / cx2));
        return (ix0 * nx1 + ix1) * nx2 + ix2;
    }

    private int globalCellY(int value) {
        int iy0 = Math.max(0, Math.min(ny0 - 1, (value - minLatU) / cy0));
        int lat0 = minLatU + iy0 * cy0;
        int iy1 = Math.max(0, Math.min(ny1 - 1, (value - lat0) / cy1));
        int lat1 = lat0 + iy1 * cy1;
        int iy2 = Math.max(0, Math.min(ny2 - 1, (value - lat1) / cy2));
        return (iy0 * ny1 + iy1) * ny2 + iy2;
    }

    private static int parcelOrigin(int cell, int c0, int n1, int n2, int c1, int c2, int min) {
        int i2 = cell % n2;
        int rest = cell / n2;
        int i1 = rest % n1;
        int i0 = rest / n1;
        return min + i0 * c0 + i1 * c1 + i2 * c2;
    }

    private DecodedParcel decodeSection1(
            long key,
            byte[] sec,
            int pMinLon,
            int pMinLat,
            int pMaxLon,
            int pMaxLat) {
        int sw0 = i32le(sec, 0);
        if ((sw0 & 0x6000) != 0) return null;

        int nameBase = -1;
        if ((sw0 & 0x100) != 0) {
            int strOff = (sw0 & 0x1000) != 0 ? 0x0e : 0x0c;
            if ((sw0 & 0x800) != 0) strOff += 2;
            if ((sw0 & 0x400) != 0) strOff += 4;
            if ((sw0 & 0x200) != 0) strOff += (formatVer > 0x9e97 ? 8 : 6);
            if (strOff + 4 <= sec.length) {
                int w = i32le(sec, strOff);
                if ((w & 0x80000000) == 0) nameBase = w << 1;
            }
        }
        int rgBase = -1;
        if ((sw0 & 0x200) != 0) {
            int rgPtr = (sw0 & 0x1000) != 0 ? 0x0e : 0x0c;
            if ((sw0 & 0x800) != 0) rgPtr += 2;
            if ((sw0 & 0x400) != 0) rgPtr += 4;
            if (rgPtr + 4 <= sec.length) {
                int rgHw = i32le(sec, rgPtr);
                if (rgHw > 0 && (rgHw & 0x80000000) == 0) {
                    int cand = rgHw << 1;
                    if (cand < sec.length) rgBase = cand;
                }
            }
        }

        int rfByte = (i32le(sec, 4) >>> 24) & 0xff;
        if (rfByte == 0xff) return null;
        int rfOff = rfByte << 1;
        if (rfOff + 4 > sec.length) return null;

        int rhdr = formatVer > 0x9e33 ? i32le(sec, rfOff) : u16le(sec, rfOff);
        int p = rfOff + (formatVer > 0x9e33 ? 4 : 2);
        int b1 = (rhdr >>> 8) & 0xff;
        int b2 = (rhdr >>> 16) & 0xff;
        if ((b1 & 0x80) == 0) p += 4;
        if ((b1 & 0x40) == 0) p += 6;
        if ((b1 & 1) != 0) p += 6;
        if ((b2 & 1) != 0) p += 6;
        if ((b2 & 2) != 0) p += 6;
        if ((b1 & 2) != 0) p += 8;
        int nBuckets = (b1 >>> 2) & 0xf;
        if (p + nBuckets * 6 > sec.length) return null;

        // First pass capacity estimate
        int estSubs = 0;
        for (int bi = 0; bi < nBuckets; bi++) {
            int boffW = i32le(sec, p + bi * 6);
            int bcnt = u16le(sec, p + bi * 6 + 4) & 0xfff;
            if (boffW != -1 && bcnt > 0) estSubs += bcnt * 2;
        }
        if (estSubs == 0) estSubs = 16;

        int capSubs = estSubs;
        int capPts = estSubs * 4;
        int[] sNode = new int[capSubs];
        int[] eNode = new int[capSubs];
        byte[] oneWay = new byte[capSubs];
        byte[] lanes = new byte[capSubs];
        byte[] hwyClass = new byte[capSubs];
        byte[] linkAttrs = new byte[capSubs];
        String[] roadNames = new String[capSubs];
        String[] fwdIntersections = new String[capSubs];
        String[] bwdIntersections = new String[capSubs];
        double[] lengthM = new double[capSubs];
        float[] fwdStartBrg = new float[capSubs];
        float[] fwdEndBrg = new float[capSubs];
        float[] bwdStartBrg = new float[capSubs];
        float[] bwdEndBrg = new float[capSubs];
        int[] polyOff = new int[capSubs];
        short[] polyCnt = new short[capSubs];
        int[] ptsLonU = new int[capPts];
        int[] ptsLatU = new int[capPts];
        int[][][] fwdLaneAngles = new int[capSubs][][];
        int[][][] bwdLaneAngles = new int[capSubs][][];
        int[] linkIds = new int[capSubs], fwdRecordIds = new int[capSubs], bwdRecordIds = new int[capSubs], bothRecordIds = new int[capSubs];
        int[][] fwdGuides = new int[capSubs][];
        int[][] bwdGuides = new int[capSubs][];
        String[][] fwdSigns = new String[capSubs][];
        String[][] bwdSigns = new String[capSubs][];
        int subCount = 0;
        int ptsCount = 0;

        for (int bi = 0; bi < nBuckets; bi++) {
            int boffW = i32le(sec, p + bi * 6);
            int bcnt = u16le(sec, p + bi * 6 + 4) & 0xfff;
            if (boffW == -1 || bcnt == 0) continue;
            int boff = rfOff + (boffW << 1);
            if (boff + 2 > sec.length) continue;
            int dispHdr = u16le(sec, boff);
            int cur = boff + 2;

            for (int mi = 0; mi < bcnt && cur + 12 <= sec.length; mi++) {
                int mw0 = u16le(sec, cur);
                int mw1 = u16le(sec, cur + 2);
                int mw4 = u16le(sec, cur + 8);
                int mw5 = u16le(sec, cur + 10);
                int hdrHw = mw0 & 0x3f;
                int subCnt = (mw0 >>> 6) & 0xff;
                int d = mw0 | (mw1 << 16);
                int step = ((d >>> 14) & 0xffff) << 1;
                if ((mw1 & 0x4000) != 0 && cur + (hdrHw << 1) <= sec.length) {
                    step += u16le(sec, cur + (hdrHw << 1) - 2) << 1;
                }
                if (step <= 0 || cur + step > sec.length) break;

                String rName = "";
                if (nameBase >= 0 && (mw4 & 0x200) == 0) {
                    int ao = (mw4 & 1) == 0 ? 10 : ((mw5 & 1) == 0 ? 12 : 14);
                    if ((dispHdr & 0x80) == 0) ao += 6;
                    if ((mw4 & 0x400) == 0) {
                        ao += ((mw4 & 1) != 0 ? ((mw5 >>> 14) + 1) : 1) * 2;
                    }
                    if (cur + ao + 2 <= cur + step) {
                        int npos = nameBase + (u16le(sec, cur + ao) << 1);
                        if (npos >= 0 && npos + 2 < sec.length) {
                            int nlen = sec[npos] & 0xff;
                            if (nlen >= 2 && nlen <= 64 && (nlen & 1) == 0 && npos + 2 + nlen <= sec.length) {
                                rName = decodeUtf16Name(sec, npos + 2, nlen);
                            }
                        }
                    }
                }

                // Only the two stock-proven attribute bits are allowed to
                // classify a road. Bucket-index guesses would change cluster
                // output without a V039 mapping proof.
                int mlClass = ((mw4 & 2) != 0 || (mw4 & 0x100) != 0)
                        ? HWY_EXPRESSWAY
                        : HWY_LOCAL;

                // The bump and notice layers number the links: the id of the first sub-link sits before the name.
                // Checked on all 20,558 bump and school-zone records of a 1/37 sample of the 2026.07 map.
                int idOff = (mw4 & 1) == 0 ? 10 : ((mw5 & 1) == 0 ? 12 : 14);
                int firstLinkId = (dispHdr & 0x80) == 0 && idOff + 4 <= (hdrHw << 1) && cur + idOff + 4 <= sec.length
                        ? i32le(sec, cur + idOff) : 0;

                int sub0 = cur + (hdrHw << 1);
                if (subCnt > 0 && sub0 + 6 <= cur + step) {
                    int sw2 = u16le(sec, sub0 + 4);
                    if (sw2 > 0 && sw2 % subCnt == 0) {
                        int stride = sw2 / subCnt;
                        int extCnt = (mw4 & 0x10) == 0 ? 0 : ((mw4 & 1) == 0 ? 1 : (((mw5 >>> 7) & 7) + 1));
                        int extSkip = extCnt * trafficCpCount * 8;
                        int nodeOff = 6 + extSkip;
                        // A record too short for its node id is left out; the walk still steps to the next record
                        // (a bare continue here re-read this one). None in 2.2 million records of the car map.
                        for (int si = 0; nodeOff + 4 <= stride && si < subCnt; si++) {
                            int sp = sub0 + si * stride;
                            if (sp + 6 > cur + step) break;
                            int sW0 = u16le(sec, sp);
                            int sW1 = u16le(sec, sp + 2);
                            int sW2 = u16le(sec, sp + 4);
                            int npts = sW0 & 0x3ff;
                            int laneCnt = (sW0 >>> 12) & 0xf;
                            int ow = (sW1 >>> 14) & 3;
                            int linkType = (sW1 >>> 4) & 0xf;
                            if (linkType == 0x0b || npts < 2) continue;

                            int attrs = 0;
                            if (((sW1 >>> 12) & 1) != 0) attrs |= ATTR_TUNNEL;
                            if (((sW1 >>> 11) & 1) != 0) attrs |= ATTR_OVERPASS;
                            if (((sW1 >>> 9) & 1) != 0) attrs |= ATTR_UNDERPASS;
                            if (((sW1 >>> 10) & 1) != 0) attrs |= ATTR_BRIDGE;
                            if (linkType == 9 || linkType == 13) attrs |= ATTR_ROTARY;

                            int pptr = sp + sW2;
                            if (pptr + npts * 6 > cur + step) continue;

                            int sn = -1, en = -1;
                            if ((dispHdr & 4) == 0 && sp + nodeOff + 4 <= sp + stride) {
                                sn = u16le(sec, sp + nodeOff);
                                en = u16le(sec, sp + nodeOff + 2);
                                if (sn == 0xffff) sn = -1;
                                if (en == 0xffff) en = -1;
                            }
                            int fwdGuideByteOff = -1, bwdGuideByteOff = -1;
                            if (rgBase > 0 && (dispHdr & 2) == 0) {
                                int guideOff = ((dispHdr & 4) == 0) ? (nodeOff + 4) : nodeOff;
                                if ((dispHdr & 0x10) != 0) {
                                    if (sp + guideOff + 8 <= sp + stride) {
                                        int gf = i32le(sec, sp + guideOff);
                                        int gb = i32le(sec, sp + guideOff + 4);
                                        if (gf != -1 && (gf & 0x80000000) == 0) fwdGuideByteOff = gf << 1;
                                        if (gb != -1 && (gb & 0x80000000) == 0) bwdGuideByteOff = gb << 1;
                                    }
                                } else if (sp + guideOff + 4 <= sp + stride) {
                                    int gf = u16le(sec, sp + guideOff);
                                    int gb = u16le(sec, sp + guideOff + 2);
                                    if (gf != 0xffff) fwdGuideByteOff = gf << 1;
                                    if (gb != 0xffff) bwdGuideByteOff = gb << 1;
                                }
                            }

                            if (subCount == sNode.length) {
                                int newCap = sNode.length * 2;
                                sNode = growInt(sNode, newCap);
                                eNode = growInt(eNode, newCap);
                                oneWay = growByte(oneWay, newCap);
                                lanes = growByte(lanes, newCap);
                                hwyClass = growByte(hwyClass, newCap);
                                linkAttrs = growByte(linkAttrs, newCap);
                                roadNames = growString(roadNames, newCap);
                                fwdIntersections = growString(fwdIntersections, newCap);
                                bwdIntersections = growString(bwdIntersections, newCap);
                                lengthM = growDouble(lengthM, newCap);
                                fwdStartBrg = growFloat(fwdStartBrg, newCap);
                                fwdEndBrg = growFloat(fwdEndBrg, newCap);
                                bwdStartBrg = growFloat(bwdStartBrg, newCap);
                                bwdEndBrg = growFloat(bwdEndBrg, newCap);
                                polyOff = growInt(polyOff, newCap);
                                polyCnt = growShort(polyCnt, newCap);
                                fwdLaneAngles = growLaneArray(fwdLaneAngles, newCap);
                                bwdLaneAngles = growLaneArray(bwdLaneAngles, newCap);
                                linkIds = growInt(linkIds, newCap);
                                fwdRecordIds = growInt(fwdRecordIds, newCap);
                                bwdRecordIds = growInt(bwdRecordIds, newCap);
                                bothRecordIds = growInt(bothRecordIds, newCap);
                                fwdGuides = java.util.Arrays.copyOf(fwdGuides, newCap);
                                bwdGuides = java.util.Arrays.copyOf(bwdGuides, newCap);
                                fwdSigns = java.util.Arrays.copyOf(fwdSigns, newCap);
                                bwdSigns = java.util.Arrays.copyOf(bwdSigns, newCap);
                            }
                            if (ptsCount + npts > ptsLonU.length) {
                                int newPCap = Math.max(ptsLonU.length * 2, ptsCount + npts + 256);
                                ptsLonU = growInt(ptsLonU, newPCap);
                                ptsLatU = growInt(ptsLatU, newPCap);
                            }

                            int pBase = ptsCount;
                            for (int k = 0; k < npts; k++) {
                                int vx = i16le(sec, pptr + k * 6);
                                int vy = i16le(sec, pptr + k * 6 + 2);
                                ptsLonU[pBase + k] = pMinLon + (int) (((long) vx * cx2) / normX);
                                ptsLatU[pBase + k] = pMinLat + (int) (((long) vy * cy2) / normY);
                            }
                            ptsCount += npts;

                            int idx = subCount++;
                            sNode[idx] = sn;
                            eNode[idx] = en;
                            oneWay[idx] = (byte) ow;
                            lanes[idx] = (byte) Math.min(8, laneCnt);
                            hwyClass[idx] = (byte) mlClass;
                            linkAttrs[idx] = (byte) attrs;
                            roadNames[idx] = rName;
                            polyOff[idx] = pBase;
                            polyCnt[idx] = (short) npts;
                            linkIds[idx] = (bi << 21) | (mi << 9) | si;
                            // hafp_v4 CSubLinkUnit::GetTraid(1, dir): the second of the per-direction id pairs.
                            if (extCnt == 1 && trafficCpCount >= 2) {
                                fwdRecordIds[idx] = i32le(sec, sp + 14);
                                bwdRecordIds[idx] = i32le(sec, sp + 18);
                            }
                            bothRecordIds[idx] = firstLinkId == 0 ? 0 : firstLinkId + si;

                            lengthM[idx] = arcLengthMeters(ptsLonU, ptsLatU, pBase, npts);
                            fwdStartBrg[idx] = chordBearingStart(ptsLonU, ptsLatU, pBase, npts);
                            fwdEndBrg[idx] = chordBearingEnd(ptsLonU, ptsLatU, pBase, npts);
                            bwdStartBrg[idx] = revChordBearingStart(ptsLonU, ptsLatU, pBase, npts);
                            bwdEndBrg[idx] = revChordBearingEnd(ptsLonU, ptsLatU, pBase, npts);
                            if (fwdGuideByteOff >= 0) {
                                fwdIntersections[idx] = decodeRgIntersection(sec, rgBase, fwdGuideByteOff, nameBase);
                                fwdLaneAngles[idx] = decodeRgLanes(sec, rgBase, fwdGuideByteOff, formatVer);
                            }
                            if (bwdGuideByteOff >= 0) {
                                bwdIntersections[idx] = decodeRgIntersection(sec, rgBase, bwdGuideByteOff, nameBase);
                                bwdLaneAngles[idx] = decodeRgLanes(sec, rgBase, bwdGuideByteOff, formatVer);
                            }
                            List<String> signs = new ArrayList<String>();
                            fwdGuides[idx] = fwdGuideByteOff >= 0
                                    ? decodeRgGuides(sec, rgBase, fwdGuideByteOff, formatVer, nameBase, signs) : null;
                            fwdSigns[idx] = signs.toArray(new String[0]);
                            signs.clear();
                            bwdGuides[idx] = bwdGuideByteOff >= 0
                                    ? decodeRgGuides(sec, rgBase, bwdGuideByteOff, formatVer, nameBase, signs) : null;
                            bwdSigns[idx] = signs.toArray(new String[0]);
                        }
                    }
                }
                cur += step;
            }
        }

        // Build node adjacency index using two compact passes
        Map<Integer, List<Integer>> tmpAdj = new HashMap<Integer, List<Integer>>();
        for (int si = 0; si < subCount; si++) {
            int sn = sNode[si], en = eNode[si];
            if (sn >= 0) addAdj(tmpAdj, sn, si);
            if (en >= 0 && en != sn) addAdj(tmpAdj, en, si);
        }
        Map<Integer, int[]> nodeAdj = new HashMap<Integer, int[]>(tmpAdj.size() * 2 + 1);
        for (Map.Entry<Integer, List<Integer>> entry : tmpAdj.entrySet()) {
            List<Integer> v = entry.getValue();
            int[] arr = new int[v.size()];
            for (int k = 0; k < v.size(); k++) arr[k] = v.get(k);
            nodeAdj.put(entry.getKey(), arr);
        }

        return new DecodedParcel(
                key, pMinLon, pMinLat, pMaxLon, pMaxLat, subCount,
                sNode, eNode, oneWay, lanes, hwyClass, linkAttrs, roadNames,
                fwdIntersections, bwdIntersections, lengthM,
                fwdStartBrg, fwdEndBrg, bwdStartBrg, bwdEndBrg,
                polyOff, polyCnt, ptsLonU, ptsLatU, fwdLaneAngles, bwdLaneAngles,
                Collections.unmodifiableMap(nodeAdj),
                linkIds, fwdRecordIds, bwdRecordIds, bothRecordIds,
                fwdGuides, bwdGuides, fwdSigns, bwdSigns);
    }

    /** V039 GetIntersectionNameId uses RGFrame bit 15 and a halfword ID in the parcel string table. */
    public static String decodeRgIntersection(byte[] sec, int rgBase, int guideByteOff, int nameBase) {
        if (sec == null || rgBase <= 0 || guideByteOff < 0 || nameBase <= 0) return "";
        long record = (long) rgBase + guideByteOff;
        if (record + 6 > sec.length) return "";
        int off = (int) record;
        if ((u16le(sec, off + 2) & 0x8000) == 0) return "";
        int id = u16le(sec, off + 4);
        return id == 0xffff ? "" : tableName(sec, nameBase, id);
    }

    /** A name of the parcel string table: length byte, then UTF-16LE two bytes on; "" when it is not readable. */
    private static String tableName(byte[] sec, int nameBase, int id) {
        long text = (long) nameBase + (id << 1);
        if (text + 2 > sec.length) return "";
        int pos = (int) text;
        int len = sec[pos] & 0xff;
        if (len < 2 || len > 78 || (len & 1) != 0 || text + 2 + len > sec.length) return "";
        String label = decodeUtf16Name(sec, pos + 2, len);
        for (int i = 0; i < label.length(); i++) {
            char c = label.charAt(i);
            if (Character.isISOControl(c) || c == '\ufffd') return "";
        }
        return label;
    }

    /**
     * Stock guide records of one link direction (libExSLNavi hafp_v4 GetGuideList 0x02df4b48 +
     * GetDirRecordByCnt 0x03265de4): flattened {exitLinkId, value} pairs. A record is admitted when w0 bit 31 is
     * set or its code is 0xfffe; its B words are the exit link ids (25 bits). An entry whose exit link lies in a
     * neighbour parcel keeps bit 28 and the 3-bit direction (bits 25..27), see {@link #neighborDirection}.
     * Returns null when the frame is unreadable.
     */
    public static int[] decodeRgGuides(byte[] sec, int rgBase, int guideByteOff, int fmtVer) {
        return decodeRgGuides(sec, rgBase, guideByteOff, fmtVer, -1, null);
    }

    /**
     * Same, and adds one entry per pair to {@code signs}: the record's number as one char and the names in its A words (string-table offset in
     * bits 0..14), comma separated. They are what the signboard over that exit says (map node 124: "과천,서울"), or the
     * road or place the exit leads to where there is no board.
     */
    public static int[] decodeRgGuides(byte[] sec, int rgBase, int guideByteOff, int fmtVer, int nameBase,
                                       List<String> signs) {
        if (sec == null || rgBase <= 0 || guideByteOff < 0) return null;
        int recOff = rgBase + guideByteOff;
        if (recOff < 0 || recOff + 4 > sec.length) return null;
        int flags = u16le(sec, recOff + 2);
        if ((flags & 0x2000) == 0) return null;
        int dirPtrOff = recOff + (((flags & 0x8000) != 0) ? 6 : 4);
        if (dirPtrOff + 2 > sec.length) return null;
        int dirBase = recOff + (u16le(sec, dirPtrOff) << 1);
        boolean ver32 = fmtVer > 0x9e33;
        int dirInfoLen = ver32 ? 4 : 2;
        if (dirBase < 0 || dirBase + dirInfoLen > sec.length) return null;
        int dirInfo = ver32 ? i32le(sec, dirBase) : u16le(sec, dirBase);
        int count = (dirInfo >>> 12) & 0xf;
        boolean hasHighFlag = ver32 && ((dirInfo & 0x80000000) != 0);
        boolean verW1 = fmtVer > 0x9f62;
        int[] out = new int[0];
        int n = 0;
        int c = dirBase + dirInfoLen;
        for (int r = 0; r < count; r++) {
            if (c + 4 > sec.length) return null;
            int w0 = i32le(sec, c);
            c += 4;
            int w1 = 0;
            if (verW1) {
                if (c + 4 > sec.length) return null;
                w1 = i32le(sec, c);
                c += 4;
            }
            if (c + 2 > sec.length) return null;
            int code = u16le(sec, c);
            c += 2;
            if (hasHighFlag) c += 2;
            if ((w0 & 0x01000000) != 0) c += 2;
            if (verW1 && (w1 & 1) != 0) c += 1;
            int nA = (w0 >>> 20) & 0xf;
            int nB = (w0 >>> 26) & 0x1f;
            int namesAt = c;
            c += nA * 4;
            if (c + nB * 4 > sec.length) return null;
            boolean admitted = (w0 & 0x80000000) != 0 || code == 0xfffe;
            StringBuilder names = new StringBuilder();
            for (int k = 0; admitted && signs != null && nameBase > 0 && k < nA; k++) {
                String name = tableName(sec, nameBase, i32le(sec, namesAt + k * 4) & 0x7fff);
                if (!name.isEmpty()) names.append(names.length() == 0 ? "" : ",").append(name);
            }
            for (int k = 0; k < nB; k++) {
                int b = i32le(sec, c + k * 4);
                if (!admitted) continue;
                if (signs != null) signs.add((char) ('0' + r) + names.toString());
                if (n + 2 > out.length) out = java.util.Arrays.copyOf(out, Math.max(8, out.length * 2));
                out[n++] = (b & GUIDE_NEIGHBOR) != 0 ? (b & 0x1fffffff) : (b & 0x1ffffff);
                out[n++] = code | ((w0 & 0x800) != 0 ? HafGuideCodes.W0_BIT11 : 0);
            }
            c += nB * 4;
            if (verW1 && (w1 & 1) != 0) c += 1;
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /**
     * Decodes HAF v4 per-direction RGFrame lane arrows (stBaseAttHeader -> stDirInfo -> stDirRecord),
     * matching V039 libExSLNavi GetLaneInfo. Fails closed (returns null) if truncated, invalid, or
     * if any lane in the frame lacks a valid arrow direction.
     */
    public static int[][] decodeRgLanes(byte[] sec, int rgBase, int guideByteOff, int fmtVer) {
        if (sec == null || rgBase <= 0 || guideByteOff < 0 || guideByteOff == 0xffff) return null;
        int recOff = rgBase + guideByteOff;
        if (recOff < 0 || recOff + 4 > sec.length) return null;

        int flags = u16le(sec, recOff + 2);
        if ((flags & 0x2000) == 0) return null; // GetBaseAttHeader requires bit 13 (DirInfo)
        int dirPtrOff = recOff + (((flags & 0x8000) != 0) ? 6 : 4);
        if (dirPtrOff + 2 > sec.length) return null;
        int dirOffHw = u16le(sec, dirPtrOff);
        int dirBase = recOff + (dirOffHw << 1);

        boolean ver32 = fmtVer > 0x9e33;
        int dirInfoLen = ver32 ? 4 : 2;
        if (dirBase < 0 || dirBase + dirInfoLen > sec.length) return null;
        int dirInfo = ver32 ? i32le(sec, dirBase) : u16le(sec, dirBase);

        int baseLanes = (dirInfo >>> 7) & 0x1f;
        if (baseLanes <= 0 || (dirInfo & 0xfff) == 0) return null;
        int leftRaw = (dirInfo >>> 3) & 0x7;
        int rightRaw = dirInfo & 0x7;
        int leftExtra = leftRaw > 2 ? (leftRaw - 2) : (2 - leftRaw);
        int rightExtra = rightRaw > 2 ? (rightRaw - 2) : (2 - rightRaw);
        int totalLanes = baseLanes + leftExtra + rightExtra;
        if (totalLanes < 1 || totalLanes > 11) return null;

        int dirRecCount = (dirInfo >>> 12) & 0xf;
        if (dirRecCount <= 0) return null;
        boolean hasHighFlag = ver32 && ((dirInfo & 0x80000000) != 0);
        boolean verW1 = fmtVer > 0x9f62;

        @SuppressWarnings("unchecked")
        List<Integer>[] perLane = new List[totalLanes];
        for (int i = 0; i < totalLanes; i++) perLane[i] = new ArrayList<Integer>(3);

        int c = dirBase + dirInfoLen;
        for (int r = 0; r < dirRecCount; r++) {
            if (c + 4 > sec.length) return null;
            int w0 = i32le(sec, c);
            c += 4;
            int w1 = 0;
            if (verW1) {
                if (c + 4 > sec.length) return null;
                w1 = i32le(sec, c);
                c += 4;
            }
            if (c + 2 > sec.length) return null;
            int rgCode = u16le(sec, c);
            c += 2;
            // Stock RGUGetLaneFacilCode marks 0x1011 as a bus-only record.
            // Consume its complete record below, but never project it into
            // passenger lane positions or shift the physical lane indices.
            int extraWord = 0;
            if (hasHighFlag) {
                if (c + 2 > sec.length) return null;
                extraWord = u16le(sec, c);
                c += 2;
            }
            int extLaneMask = 0;
            if ((w0 & 0x01000000) != 0) {
                if (c + 2 > sec.length) return null;
                extLaneMask = u16le(sec, c);
                c += 2;
            }
            if ((w1 & 1) != 0) {
                if (c + 1 > sec.length) return null;
                c += 1;
            }
            int cnt1 = (w0 >>> 20) & 0xf;
            int cnt2 = (w0 >>> 26) & 0x1f;
            int skipWords = cnt1 + cnt2;
            if (c + skipWords * 4 > sec.length) return null;
            c += skipWords * 4;
            if (verW1 && (w1 & 1) != 0) {
                if (c + 1 > sec.length) return null;
                c += 1;
            }
            // GetDirRecordByCnt ends the record after cnt1/cnt2.  nSub is
            // metadata for the selected record, not padding to skip before
            // the next record (V039 0x03265ed4..0x03265f24).

            if ((w0 & 0x02000000) == 0) continue; // lane info flag bit
            if (rgCode == 0x1011) continue; // bus-only record: keep physical slot empty (non-passable)
            // Stock CHafkParcel::GetLaneInfo (0x02df355c): (base11 << 16) | ext16.
            // Extended >11-lane roads cannot fit the 8-lane cluster 0xF1 bar: fail closed.
            int baseMask11 = w0 & 0x7ff;
            int ext16 = ((w0 & 0x01000000) != 0) ? (extLaneMask & 0xffff) : 0;
            if (ext16 != 0) return null;
            int combinedMask = (baseMask11 << 16) | ext16;
            if (combinedMask == 0) continue;

            int angleDeg360 = ((w0 >>> 12) & 0xff) * 2;
            int signedDeg = (angleDeg360 > 180) ? (angleDeg360 - 360) : angleDeg360;
            if (rgCode != 0 && rgCode >= 2 && rgCode <= 13) {
                signedDeg = rgCodeToSignedDeg(rgCode);
            } else if (rgCode >= 0x1200 && rgCode <= 0x1205) {
                signedDeg = -45;
            } else if (rgCode >= 0x1206 && rgCode <= 0x120f) {
                signedDeg = 0;
            } else if ((rgCode & 0xff00) == 0x1300 || rgCode == 0x1010) {
                signedDeg = 45;
            }

            for (int laneIdx = 0; laneIdx < totalLanes; laneIdx++) {
                int bit = 26 - laneIdx;
                if (bit < 0) break;
                if ((combinedMask & (1 << bit)) != 0) {
                    List<Integer> list = perLane[laneIdx];
                    if (list.size() < 3) {
                        boolean dup = false;
                        for (int k = 0; k < list.size(); k++) {
                            if (VehiclePose.angularDiffDeg(list.get(k), signedDeg) <= 15.0) {
                                dup = true;
                                break;
                            }
                        }
                        if (!dup) list.add(signedDeg);
                    }
                }
            }
        }

        int firstPop = 0;
        int lastPop = totalLanes - 1;
        int outCount = totalLanes;
        if (outCount < 1 || outCount > 8) return null;

        int[][] result = new int[outCount][];
        for (int i = 0; i < outCount; i++) {
            List<Integer> list = perLane[firstPop + i];
            int[] arr = new int[list.size()];
            for (int k = 0; k < list.size(); k++) arr[k] = list.get(k);
            result[i] = arr;
        }
        return result;
    }

    private static int rgCodeToSignedDeg(int rgCode) {
        switch (rgCode) {
            case 2: case 12: return -90;
            case 3: case 7: case 9: return 90;
            case 4: case 13: return -45;
            case 5: case 8: return 45;
            case 6: return 180;
            case 10: return 135;
            case 11: return -135;
            default: return 0;
        }
    }

    private static void addAdj(Map<Integer, List<Integer>> map, int nodeId, int subIdx) {
        List<Integer> list = map.get(nodeId);
        if (list == null) {
            list = new ArrayList<Integer>(4);
            map.put(nodeId, list);
        }
        list.add(subIdx);
    }

    private static double arcLengthMeters(int[] lonU, int[] latU, int base, int cnt) {
        double sum = 0.0;
        for (int k = 0; k < cnt - 1; k++) {
            sum += hafCloseMeters(lonU[base + k], latU[base + k], lonU[base + k + 1], latU[base + k + 1]);
        }
        return sum;
    }

    /** Forward tangent heading starting at pBase walking >= 18m along polyline. */
    private static float chordBearingStart(int[] lonU, int[] latU, int base, int cnt) {
        double acc = 0.0;
        for (int k = 0; k < cnt - 1; k++) {
            acc += hafCloseMeters(lonU[base + k], latU[base + k], lonU[base + k + 1], latU[base + k + 1]);
            if (acc >= TANGENT_CHORD_M || k == cnt - 2) {
                return (float) bearingHaf(lonU[base], latU[base], lonU[base + k + 1], latU[base + k + 1]);
            }
        }
        return 0f;
    }

    /** Forward incoming tangent heading arriving at pEnd walking >= 18m back along polyline. */
    private static float chordBearingEnd(int[] lonU, int[] latU, int base, int cnt) {
        double acc = 0.0;
        int end = base + cnt - 1;
        for (int k = cnt - 1; k > 0; k--) {
            acc += hafCloseMeters(lonU[base + k - 1], latU[base + k - 1], lonU[base + k], latU[base + k]);
            if (acc >= TANGENT_CHORD_M || k == 1) {
                return (float) bearingHaf(lonU[base + k - 1], latU[base + k - 1], lonU[end], latU[end]);
            }
        }
        return 0f;
    }

    /** Reverse tangent heading starting at pEnd walking >= 18m backward along polyline. */
    private static float revChordBearingStart(int[] lonU, int[] latU, int base, int cnt) {
        double acc = 0.0;
        int end = base + cnt - 1;
        for (int k = cnt - 1; k > 0; k--) {
            acc += hafCloseMeters(lonU[base + k - 1], latU[base + k - 1], lonU[base + k], latU[base + k]);
            if (acc >= TANGENT_CHORD_M || k == 1) {
                return (float) bearingHaf(lonU[end], latU[end], lonU[base + k - 1], latU[base + k - 1]);
            }
        }
        return 0f;
    }

    /** Reverse incoming tangent heading arriving at pStart walking >= 18m forward from pStart. */
    private static float revChordBearingEnd(int[] lonU, int[] latU, int base, int cnt) {
        double acc = 0.0;
        for (int k = 0; k < cnt - 1; k++) {
            acc += hafCloseMeters(lonU[base + k], latU[base + k], lonU[base + k + 1], latU[base + k + 1]);
            if (acc >= TANGENT_CHORD_M || k == cnt - 2) {
                return (float) bearingHaf(lonU[base + k + 1], latU[base + k + 1], lonU[base], latU[base]);
            }
        }
        return 0f;
    }

    private static double bearingHaf(int lon1U, int lat1U, int lon2U, int lat2U) {
        double dLon = lon2U - lon1U;
        double dLat = lat2U - lat1U;
        double cosLat = Math.max(0.1, Math.cos(Math.toRadians((lat1U + lat2U) / (2.0 * HAF_UNITS_PER_DEGREE))));
        double deg = Math.toDegrees(Math.atan2(dLon * cosLat, dLat));
        return VehiclePose.normalize360(deg);
    }

    private static double hafCloseMeters(int lon1U, int lat1U, int lon2U, int lat2U) {
        double cosLat = Math.max(0.1, Math.cos(Math.toRadians((lat1U + lat2U) / (2.0 * HAF_UNITS_PER_DEGREE))));
        double dx = (lon2U - lon1U) * (111194.9 / HAF_UNITS_PER_DEGREE) * cosLat;
        double dy = (lat2U - lat1U) * (111194.9 / HAF_UNITS_PER_DEGREE);
        return Math.sqrt(dx * dx + dy * dy);
    }

    private static byte[] inflateParcel(byte[] raw) {
        if (raw.length <= 8) return null;
        int expected = i32le(raw, 0);
        if (expected <= 0 || expected > MAX_PARCEL_BYTES) return null;
        byte[] out = new byte[expected];
        Inflater inf = new Inflater();
        try {
            inf.setInput(raw, 4, raw.length - 4);
            int total = 0;
            while (!inf.finished()) {
                if (total >= out.length) return null;
                int n = inf.inflate(out, total, out.length - total);
                if (n == 0) {
                    if (inf.needsInput()) break;
                    if (inf.needsDictionary()) return null;
                }
                total += n;
            }
            if (total != expected) return null;
            return out;
        } catch (DataFormatException e) {
            return null;
        } finally {
            inf.end();
        }
    }

    private static String decodeUtf16Name(byte[] buf, int off, int byteLen) {
        String s = new String(buf, off, byteLen, UTF16LE);
        int nul = s.indexOf('\0');
        return (nul >= 0 ? s.substring(0, nul) : s).trim();
    }

    static String readBankIndex(File f) { return readSmallAscii(f); }

    private static String readSmallAscii(File f) {
        if (!f.isFile() || !f.canRead()) return "";
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            byte[] buf = new byte[128];
            int n = fis.read(buf);
            if (n <= 0) return "";
            String s = new String(buf, 0, n, UTF8);
            int nul = s.indexOf('\0');
            return (nul >= 0 ? s.substring(0, nul) : s).trim();
        } catch (IOException e) {
            return "";
        } finally {
            if (fis != null) try { fis.close(); } catch (IOException ignored) {}
        }
    }

    private static String readFixedAscii(byte[] buf, int off, int maxLen) {
        int end = off;
        int limit = Math.min(buf.length, off + maxLen);
        while (end < limit && buf[end] != 0) end++;
        return new String(buf, off, end - off, UTF8);
    }

    private static int parseFormatVersion(String ver) {
        int[] parts = new int[3];
        int pi = 0;
        int val = 0;
        for (int i = 0; i < ver.length() && pi < 3; i++) {
            char c = ver.charAt(i);
            if (c >= '0' && c <= '9') {
                val = val * 10 + (c - '0');
            } else if (c == '.') {
                parts[pi++] = val;
                val = 0;
            } else {
                break;
            }
        }
        if (pi < 3) parts[pi++] = val;
        return parts[0] * 10000 + parts[1] * 100 + parts[2];
    }

    private static void closeQuiet(RandomAccessFile[] vols) {
        if (vols == null) return;
        for (int i = 0; i < vols.length; i++) {
            if (vols[i] != null) {
                try { vols[i].close(); } catch (IOException ignored) {}
                vols[i] = null;
            }
        }
    }

    private static int u16le(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8);
    }

    private static int i16le(byte[] b, int o) {
        return (short) u16le(b, o);
    }

    private static int i32le(byte[] b, int o) {
        return (b[o] & 0xff)
                | ((b[o + 1] & 0xff) << 8)
                | ((b[o + 2] & 0xff) << 16)
                | ((b[o + 3] & 0xff) << 24);
    }

    private static long floorDiv(long a, long b) {
        long q = a / b;
        if ((a ^ b) < 0 && q * b != a) q--;
        return q;
    }

    private static int[] growInt(int[] a, int cap) { int[] r = new int[cap]; System.arraycopy(a, 0, r, 0, a.length); return r; }
    private static short[] growShort(short[] a, int cap) { short[] r = new short[cap]; System.arraycopy(a, 0, r, 0, a.length); return r; }
    private static byte[] growByte(byte[] a, int cap) { byte[] r = new byte[cap]; System.arraycopy(a, 0, r, 0, a.length); return r; }
    private static double[] growDouble(double[] a, int cap) { double[] r = new double[cap]; System.arraycopy(a, 0, r, 0, a.length); return r; }
    private static float[] growFloat(float[] a, int cap) { float[] r = new float[cap]; System.arraycopy(a, 0, r, 0, a.length); return r; }
    private static String[] growString(String[] a, int cap) { String[] r = new String[cap]; System.arraycopy(a, 0, r, 0, a.length); return r; }
    private static int[][][] growLaneArray(int[][][] a, int cap) { int[][][] r = new int[cap][][]; System.arraycopy(a, 0, r, 0, a.length); return r; }
}
