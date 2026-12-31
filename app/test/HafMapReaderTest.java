import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.Deflater;
import kr.gen5w.core.HudOptions;
import kr.gen5w.core.MapLookHandover;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.hud.StockIdleLaneMerger;
import kr.gen5w.hud.StockTurn;
import kr.gen5w.map.HafMapReader;
import kr.gen5w.map.HudMapMatcher;
import kr.gen5w.map.RoadGraphSource;
import kr.gen5w.map.RoadTracker;
import kr.gen5w.map.VehiclePose;

public class HafMapReaderTest {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static void intersectionLabel() {
        byte[] section = new byte[96];
        ByteBuffer bytes = ByteBuffer.wrap(section).order(ByteOrder.LITTLE_ENDIAN);
        int rg = 8, guide = 10, strings = 48, text = 60;
        byte[] name = "시청교차로".getBytes(Charset.forName("UTF-16LE"));
        bytes.putShort(rg + guide + 2, (short) 0xa000);
        bytes.putShort(rg + guide + 4, (short) ((text - strings) / 2));
        section[text] = (byte) name.length;
        section[text + 1] = 2;
        System.arraycopy(name, 0, section, text + 2, name.length);
        check("시청교차로".equals(HafMapReader.decodeRgIntersection(section, rg, guide, strings)),
                "stock RGFrame name ID resolves from the parcel string table");
        bytes.putShort(rg + guide + 2, (short) 0x2000);
        check(HafMapReader.decodeRgIntersection(section, rg, guide, strings).isEmpty(),
                "bytes at the same offset in RG without names are ignored");
        bytes.putShort(rg + guide + 2, (short) 0x8000);
        bytes.putShort(rg + guide + 4, (short) 0xffff);
        check(HafMapReader.decodeRgIntersection(section, rg, guide, strings).isEmpty(),
                "out-of-bounds name ID rejected");
        check(HafMapReader.decodeRgIntersection(section, rg, Integer.MAX_VALUE, strings).isEmpty(),
                "overflowing guide offset rejected");
    }

    private static byte[] buildSection1(int cx2, int cy2, int normX, int normY, boolean includePedestrian) throws Exception {
        // Construct minimal valid HAF v4 section-1 road parcel at (0,0)..(cx2,cy2)
        // Intersection at center (x=1500, y=1500) -> sNode=10 -> 20 (Center) -> 30 (North), 40 (East), 50 (West)
        Charset utf16 = Charset.forName("UTF-16LE");
        ByteArrayOutputStream strBos = new ByteArrayOutputStream();
        byte[] gnb = "강남대로".getBytes(utf16);
        int gOff = 0;
        strBos.write(gnb.length);
        strBos.write(0x02);
        strBos.write(gnb);
        if ((strBos.size() & 1) != 0) strBos.write(0);

        byte[] thb = "테헤란로".getBytes(utf16);
        int tOff = strBos.size();
        strBos.write(thb.length);
        strBos.write(0x02);
        strBos.write(thb);
        if ((strBos.size() & 1) != 0) strBos.write(0);

        byte[] beb = "봉은사로".getBytes(utf16);
        int beOff = strBos.size();
        strBos.write(beb.length);
        strBos.write(0x02);
        strBos.write(beb);
        if ((strBos.size() & 1) != 0) strBos.write(0);

        byte[] ssb = "삼성로".getBytes(utf16);
        int ssOff = strBos.size();
        strBos.write(ssb.length);
        strBos.write(0x02);
        strBos.write(ssb);
        if ((strBos.size() & 1) != 0) strBos.write(0);

        byte[] ydb = "영동대로".getBytes(utf16);
        int ydOff = strBos.size();
        strBos.write(ydb.length);
        strBos.write(0x02);
        strBos.write(ydb);
        if ((strBos.size() & 1) != 0) strBos.write(0);
        byte[] strTable = strBos.toByteArray();

        // Multi-links inside bucket 4:
        // m0: South->Center->North ("강남대로", 2 sublinks, node 10 -> 20 -> 30)
        // m1: Center->East ("테헤란로", 1 sublink, node 20 -> 40)
        // m2: Center->West (unnamed, 1 sublink, node 20 -> 50)
        // optional m3: pedestrian non-vehicular linkType=0xb South-East from node 20 (must be ignored)
        // Roundabout around (750, 750) [nodes 101..104] + 60-deg diagonal fork at (2400, 1500) [node 201]:
        byte[] m0 = buildMultiLink(
                gOff >> 1,
                new int[][]{
                        // sNode, eNode, ow, lt, x0, y0, x1, y1
                        {10, 20, 1, 1, 1500, 300, 1500, 1500},
                        {20, 30, 1, 1, 1500, 1500, 1500, 2700},
                });
        byte[] m1 = buildMultiLink(
                tOff >> 1,
                new int[][]{
                        {20, 40, 0, 1, 1500, 1500, 2500, 1500},
                });
        byte[] m2 = buildMultiLink(
                -1,
                new int[][]{
                        {20, 50, 0, 1, 1500, 1500, 500, 1500},
                });
        byte[] m3 = includePedestrian
                ? buildMultiLink(-1, new int[][]{{20, 60, 0, 0x0b, 1500, 1500, 2000, 1000}})
                : new byte[0];

        // Roundabout + approach + 3 exits (North exit has ATTR_TUNNEL bit 12):
        byte[] mRotIn = buildMultiLink(beOff >> 1, new int[][]{{100, 101, 1, 1, 750, 650, 750, 735}});
        byte[] mRotRing = buildMultiLink(-1, new int[][]{
                {101, 102, 1, 9, 750, 735, 765, 750},
                {102, 103, 1, 9, 765, 750, 750, 765},
                {103, 104, 1, 9, 750, 765, 735, 750},
                {104, 101, 1, 9, 735, 750, 750, 735},
        });
        byte[] mRotEx1 = buildMultiLink(ssOff >> 1, new int[][]{{102, 112, 0, 1, 765, 750, 865, 750}});
        byte[] mRotEx2 = buildMultiLink(ydOff >> 1, new int[][]{{103, 113, 0, 1, 750, 765, 750, 815, 1 << 12}}); // ATTR_TUNNEL
        byte[] mRotEx3 = buildMultiLink(-1, new int[][]{{104, 114, 0, 1, 735, 750, 635, 750}});

        // Skewed ~60 deg right fork at node 201 (x=2400, y=1500): dx=131, dy=30 => ~60 deg
        byte[] mDiag = buildMultiLink(gOff >> 1, new int[][]{
                {200, 201, 1, 1, 2400, 1440, 2400, 1500},
                {201, 202, 1, 1, 2400, 1500, 2400, 1580},
                {201, 203, 1, 1, 2400, 1500, 2531, 1530},
        });

        // A road north (x=2800) that dips into an underpass at node 301 while a surface lane runs 12 m to its right:
        // one x is 2.95 m, one y 7.4 m.
        byte[] mUnder = withLinkId(0x800400, buildMultiLink(-1, new int[][]{
                {300, 301, 0, 1, 2800, 500, 2800, 600},
                {301, 302, 0, 1, 2800, 600, 2800, 1000, 1 << 9}})); // ATTR_UNDERPASS
        byte[] mSurface = withLinkId(0x800218, buildMultiLink(-1, new int[][]{
                {301, 303, 1, 1, 2800, 600, 2804, 604},
                {303, 304, 1, 1, 2804, 604, 2804, 1000}}));

        byte[][] extras = new byte[][]{mRotIn, mRotRing, mRotEx1, mRotEx2, mRotEx3, mDiag, mUnder, mSurface};
        int extrasLen = 0;
        for (byte[] ex : extras) extrasLen += ex.length;

        int totalMl = (includePedestrian ? 4 : 3) + extras.length;
        int rfOff = 0x2c;
        // stRoadDistHeader (4B) + nBuckets=5 * 6B = 30B -> total 34B
        int rfHdrLen = 4 + 5 * 6;
        int bucket4Off = rfHdrLen; // relative to rfOff
        // Bucket 4 data: dispHdr (2B) + m0 + m1 + m2 (+ m3) + extras
        int strBaseOff = rfOff + bucket4Off + 2 + m0.length + m1.length + m2.length + m3.length + extrasLen;
        if ((strBaseOff & 1) != 0) strBaseOff++;

        ByteBuffer bb = ByteBuffer.allocate(strBaseOff + strTable.length + 16).order(ByteOrder.LITTLE_ENDIAN);
        // MainMapDistHeader: w0 = 0x00201f16? We need: (w0 & 0x6000)==0, (w0 & 0x100)!=0 (TEXTPTR),
        // optional bits: 0x1000=1 (+2), 0x800=1 (+2), 0x400=1 (+4), 0x200=1 (+8) -> total 0x1c!
        int sw0 = 0x1f00; // bits 12..8 set, bits 14..13 clear
        bb.putInt(0x00, sw0);
        // [0x04]: rfByte in bits [31:24] -> (rfOff >> 1) << 24
        bb.putInt(0x04, (rfOff >> 1) << 24);
        // [0x1c]: string base halfword offset
        bb.putInt(0x1c, strBaseOff >> 1);

        // RoadFrame at rfOff: rhdr with nBuckets=5 -> (5 << 2) in b1, also b1 bits 7,6 set (no off8/offc skips) -> b1 = 0xd4 -> rhdr = 0x0000d400
        bb.putInt(rfOff, 0x0000d400);
        for (int bi = 0; bi < 4; bi++) {
            bb.putInt(rfOff + 4 + bi * 6, -1);
            bb.putShort(rfOff + 4 + bi * 6 + 4, (short) 0);
        }
        bb.putInt(rfOff + 4 + 4 * 6, bucket4Off >> 1);
        bb.putShort(rfOff + 4 + 4 * 6 + 4, (short) totalMl);

        // Bucket 4 dispHdr at rfOff + bucket4Off: dispHdr = 0x0000 (dispHdr&4==0 has sNode/eNode, dispHdr&0x80==0 -> ao skips +6)
        int pos = rfOff + bucket4Off;
        bb.putShort(pos, (short) 0x0000);
        pos += 2;
        bb.position(pos);
        bb.put(m0);
        bb.put(m1);
        bb.put(m2);
        bb.put(m3);
        for (byte[] ex : extras) bb.put(ex);
        bb.position(strBaseOff);
        bb.put(strTable);
        return java.util.Arrays.copyOf(bb.array(), strBaseOff + strTable.length);
    }

    private static RoadGraphSource.RouteStep rotRes1RouteFor(HudMapMatcher matcher, VehiclePose pose) {
        Maneuver m = new Maneuver();
        m.type = 6;
        m.junctionType = 1;
        m.roundaboutExit = 1;
        HudMapMatcher.MatchResult r = matcher.match(pose, m, 0x63, 185L, 1200L);
        check(r.confident && r.routeStep != null, "rotary exit 1 route for the tunnel check: " + r.diagnostic);
        return r.routeStep;
    }

    private static byte[] buildMultiLink(int nameHwOff, int[][] subs) {
        int hdrBytes = 14; // 7 u16 -> hw=7
        int stride = 10;   // sW0(2), sW1(2), sW2(2), sNode(2), eNode(2), extCnt=0
        int scnt = subs.length;
        int ptsBytes = 0;
        for (int[] s : subs) ptsBytes += 2 * 6; // 2 points * 6B each (x,y,z)
        int totalBytes = hdrBytes + scnt * stride + ptsBytes;
        ByteBuffer b = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN);

        int w0 = 7 | ((scnt & 0xff) << 6) | ((totalBytes >> 1) << 14);
        int w1 = ((totalBytes >> 1) >>> 2) & 0x3fff; // w1&0x4000 == 0
        int mw4 = (nameHwOff < 0 ? 0x0200 : 0x0000); // mw4&1==0 -> name ao = 10+6+2? Look: with dispHdr&0x80==0 (+6) and mw4&0x400==0 (+2) -> ao=18?!
        // Wait: in hdrBytes=14, ao with dispHdr=0x0000 & mw4=0: ao starts at 10 + 6 + 2 = 18!
        // Make dispHdr=0x0080 (so no +6) and set mw4 |= 0x0400 (no +2), leaving ao = 10 cleanly!
        // Let's check decodeSection1: ao = 10 (mw4&1==0) + 0 (if mw4&0x400 !=0) + 0 (if dispHdr&0x80 !=0)? Wait! Look at buildSection1 dispHdr = 0x0000 above:
        // Wait if dispHdr=0x0000 & mw4=0x0400: ao = 10 + 6 = 16; let's set mw4 |= 0x0400 and make hdrBytes = 18 (hw=9) so name sits cleanly at cur + 16!
        hdrBytes = 18;
        totalBytes = hdrBytes + scnt * stride + ptsBytes;
        b = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN);
        int d = 9 | ((scnt & 0xff) << 6) | ((totalBytes >> 1) << 14);
        b.putShort(0, (short) (d & 0xffff));
        b.putShort(2, (short) ((d >>> 16) & 0x3fff));
        b.putShort(8, (short) (nameHwOff < 0 ? 0x0600 : 0x0400));
        if (nameHwOff >= 0) b.putShort(16, (short) nameHwOff);

        int subBase = hdrBytes;
        int ptsCursor = hdrBytes + scnt * stride;
        for (int i = 0; i < scnt; i++) {
            int sp = subBase + i * stride;
            int sn = subs[i][0], en = subs[i][1], ow = subs[i][2], lt = subs[i][3];
            int x0 = subs[i][4], y0 = subs[i][5], x1 = subs[i][6], y1 = subs[i][7];
            int extraSw1 = subs[i].length > 8 ? subs[i][8] : 0;
            b.putShort(sp, (short) ((3 << 12) | 2)); // 3 lanes, 2 pts
            b.putShort(sp + 2, (short) ((ow << 14) | ((lt & 0xf) << 4) | extraSw1));
            b.putShort(sp + 4, (short) (ptsCursor - sp));
            b.putShort(sp + 6, (short) sn);
            b.putShort(sp + 8, (short) en);

            b.putShort(ptsCursor, (short) x0);
            b.putShort(ptsCursor + 2, (short) y0);
            b.putShort(ptsCursor + 4, (short) 0);
            b.putShort(ptsCursor + 6, (short) x1);
            b.putShort(ptsCursor + 8, (short) y1);
            b.putShort(ptsCursor + 10, (short) 0);
            ptsCursor += 12;
        }
        return b.array();
    }

    /** The id the bump and notice layers use for the first sub-link. */
    private static byte[] withLinkId(int id, byte[] multiLink) {
        ByteBuffer.wrap(multiLink).order(ByteOrder.LITTLE_ENDIAN).putInt(10, id);
        return multiLink;
    }

    private static final double X0 = 126.90 + 2800 * 12 / 360000.0, Y0 = 37.40, Y_PER_M = 1.0 / 111194.9;

    /** A fix {@code north} metres after the fork of the underpass and {@code right} metres right of its map line. */
    private static VehiclePose underPose(double north, double right, long ms) {
        double lat = Y0 + 600 * 24 / 360000.0 + north * Y_PER_M;
        return new VehiclePose(lat, X0 + right * Y_PER_M / Math.cos(Math.toRadians(lat)), 0f, 20f, 5f, ms);
    }

    /** The stock engine's record for a place {@code north} m after the fork, {@code right} m right of the underpass line. */
    private static kr.gen5w.map.StockRoad stockRoad(double north, double right, long link, boolean forward, long atMs) throws Exception {
        VehiclePose p = underPose(north, right, atMs);
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream out = new java.io.DataOutputStream(bytes);
        out.writeLong(atMs); out.writeInt(0);
        long[] v = {HafMapReader.toHafUnit(p.lonDeg), HafMapReader.toHafUnit(p.latDeg), 0, 0, 7, link, forward ? 1 : 0, 0, 0, 0, 0, 1, 0, 0};
        for (long x : v) out.writeLong(x);
        return kr.gen5w.map.StockRoad.read(new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray())), 12 + 8 * v.length);
    }

    /** The road the stock engine names is ours, however near another one is. */
    private static void stockEngineRoad(HafMapReader r, int firstExtra) throws Exception {
        long under = 4L << 21 | (long) (firstExtra + 6) << 9 | 1, surface = 4L << 21 | (long) (firstExtra + 7) << 9 | 1;
        RoadGraphSource.EdgeMatch e = r.stockEdge(stockRoad(300, 0, under, true, 1000), 0);
        check(e != null && r.recordLinkId(e) == 0x800401 && (e.linkAttrs & RoadGraphSource.ATTR_UNDERPASS) != 0
                && e.crossTrackErrorM < 1 && e.confidence == 1f, "engine: in the underpass");
        double end = e.distanceToNodeToM;
        check(Math.abs(end - (400 * 7.4 - 300)) < 40, "engine: metres to the end of the road " + end);
        check(Math.abs(r.stockEdge(stockRoad(300, 0, under, true, 1000), 25).distanceToNodeToM - (end - 25)) < 0.01,
                "engine: moved on by what was driven since");
        check(r.stockEdge(stockRoad(300, 0, under, true, 1000), 99999).distanceToNodeToM == 0.0, "engine: never past the end");
        e = r.stockEdge(stockRoad(300, 9, under, true, 1000), 0);
        check(e != null && r.recordLinkId(e) == 0x800401, "engine: its number wins over a nearer surface lane");
        e = r.stockEdge(stockRoad(300, 11.8, surface, true, 1000), 0);
        check(e != null && r.recordLinkId(e) == 0x800219, "engine: on the surface lane");
        e = r.stockEdge(stockRoad(300, 0, under, false, 1000), 0);
        check(e != null && Math.abs(VehiclePose.angularDiffDeg(e.headingDeg, 180)) < 5 && Math.abs(e.distanceToNodeToM - 300) < 10,
                "engine: driving the other way");
        e = r.stockEdge(stockRoad(300, 11.8, surface, false, 1000), 0);
        check(e != null && VehiclePose.angularDiffDeg(e.headingDeg, 0) < 5, "engine: a one-way road keeps its way");
        e = r.stockEdge(stockRoad(300, 0.5, 99, true, 1000), 0);
        check(e != null && r.recordLinkId(e) == 0x800401, "engine: unknown number, only road at the place");
        check(r.stockEdge(stockRoad(300, 6, 99, true, 1000), 0) == null, "engine: unknown number between two roads names none");
        check(r.stockEdge(stockRoad(300, 40, under, true, 1000), 0) == null, "engine: a number far from its road is refused");
        VehiclePose north = new VehiclePose(37.4, 126.9, 10f, 20f, 5f, 0L), slow = new VehiclePose(37.4, 126.9, 10f, 4f, 5f, 0L);
        check(kr.gen5w.map.StockRoad.against(190, north) && kr.gen5w.map.StockRoad.against(140, north) && !kr.gen5w.map.StockRoad.against(100, north)
                && !kr.gen5w.map.StockRoad.against(350, north) && !kr.gen5w.map.StockRoad.against(190, slow) && !kr.gen5w.map.StockRoad.against(190, null),
                "engine: a road the car drives against is not taken");
        kr.gen5w.map.StockRoad at = stockRoad(300, 0, under, true, 5000);
        check(at.fresh(5000) && at.fresh(7500) && !at.fresh(7501) && !at.fresh(4999), "engine: only a new record counts");
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        new java.io.DataOutputStream(bytes).writeLong(9); new java.io.DataOutputStream(bytes).writeInt(-3);
        at = kr.gen5w.map.StockRoad.read(new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray())), 12);
        check(at != null && !at.fresh(9) && at.statusName().equals("not_ready") && r.stockEdge(at, 0) == null, "engine: a state names no road");
        check(kr.gen5w.map.StockRoad.read(new java.io.DataInputStream(new java.io.ByteArrayInputStream(new byte[200])), 40) == null,
                "engine: another length is refused");
        // The phone's fork is searched from the engine's road: beside the surface lane our own start could be either.
        RoadTracker.Fix fix = RoadTracker.Fix.known(r.stockEdge(stockRoad(300, 0, under, true, 1000), 0));
        check(fix.sure == 1.0 && r.recordLinkId(fix.road) == 0x800401, "engine: taken as certain");
    }

    /** Car 2026-12-27 10:49: the underpass was driven beside its surface lane, whose speed bump was then shown. */
    private static void roadTracking(HafMapReader r) {
        int bumpLon = (int) HafMapReader.toHafUnit(X0) + 3, bumpLat = (int) HafMapReader.toHafUnit(underPose(300, 0, 0).latDeg);
        RoadGraphSource.EdgeMatch bump = r.recordEdge(bumpLon, bumpLat, 0f, 0x800219, false);
        check(bump != null && r.recordLinkId(bump) == 0x800219 && bump.crossTrackErrorM > 8,
                "a record belongs to the road its id names, not to the nearest one");
        check(r.recordEdge(bumpLon, bumpLat, 0f, 0x123456, false) == null, "unknown link id");
        // Every camera ahead walks the same road: its junctions are scanned once, not once per camera.
        RoadGraphSource.EdgeMatch from = r.snap(underPose(-200, 0, 0), 20, 30), to = r.snap(underPose(300, 0, 0), 20, 30);
        RoadGraphSource.RouteStep step = new RoadGraphSource.RouteStep(r, from, from.edgeId, to.edgeId);
        double once = r.distanceOnApproach(from, to, 830, step);
        int scans = r.outgoingScans;
        for (int i = 0; i < 30; i++) check(r.distanceOnApproach(from, to, 830, step) == once, "same distance again");
        check(once > 400 && r.outgoingScans == scans, "junction scans are reused, extra=" + (r.outgoingScans - scans));
        check(r.recordEdge(bumpLon, bumpLat, 0f, 0, false) == null, "record without a link id");

        RoadGraphSource.EdgeMatch approach = r.snap(underPose(-200, 0, 0), 20, 30), under = r.snap(underPose(300, 0, 0), 20, 30);
        check(r.recordLinkId(approach) == 0x800400 && r.recordLinkId(under) == 0x800401
                && (under.linkAttrs & RoadGraphSource.ATTR_UNDERPASS) != 0, "underpass fixture");
        check(r.recordLinkId(r.snap(underPose(300, 11, 0), 20, 30)) == 0x800219, "the surface lane is the nearest road");
        RoadGraphSource.RouteStep intoUnder = new RoadGraphSource.RouteStep(r, approach, approach.edgeId, under.edgeId);
        VehiclePose turning = underPose(15, 6, 0);
        RoadGraphSource.EdgeMatch lane = r.snap(new VehiclePose(turning.latDeg, turning.lonDeg, 22f, 20f, 5f, 0), 20, 30);
        check(r.recordLinkId(lane) == 0x800218, "slip into the surface lane");

        RoadTracker t = new RoadTracker();
        long ms = 1000;
        RoadTracker.Fix f = null;
        for (int m = -200; m < 0; m += 20, ms += 1000) f = t.update(r, underPose(m, 6, ms), ms, intoUnder, 0);
        check(f.road.edgeId == approach.edgeId && f.sure > 0.9, "approach road sure=" + f.sure);
        // The phone names its next turn from here on: the turn just taken is remembered.
        for (int m = 0; m <= 400; m += 20, ms += 1000) {
            f = t.update(r, underPose(m, 9, ms), ms, null, 0);
            if (m >= 60) check(r.recordLinkId(f.road) == 0x800401 && f.sure > 0.8, "in the underpass at " + m + " sure=" + f.sure);
        }
        // Route stop/start (epoch invalidates stale in-flight look without resetting RoadTracker): road memory survives.
        MapLookHandover handover = new MapLookHandover();
        MapLookHandover.Request staleRouteReq = handover.tryStart(
                ms, underPose(400, 9, ms), true, true, HudOptions.defaults(), null, -1L, -1L, 0, false);
        handover.invalidate();
        check(!handover.acceptResult(staleRouteReq.seq, staleRouteReq.epoch, false),
                "stale look result rejected by epoch on route stop");
        ms += 1000;
        MapLookHandover.Request resumedRouteReq = handover.tryStart(
                ms, underPose(420, 9, ms), true, true, HudOptions.defaults(), null, -1L, -1L, 0, false);
        check(resumedRouteReq != null && handover.acceptResult(resumedRouteReq.seq, resumedRouteReq.epoch, false),
                "new look accepted after route restart");
        f = t.update(r, underPose(420, 9, ms), ms, null, 0);
        check(r.recordLinkId(f.road) == 0x800401 && f.sure > 0.8,
                "road memory survives route stop/start sure=" + f.sure);

        // Short pose loss (5 s <= MAX_GAP_MS, moving 100 m): stale look discarded, RoadTracker keeps underpass memory.
        MapLookHandover.Request stalePoseReq = handover.tryStart(
                ms, underPose(420, 9, ms), true, true, HudOptions.defaults(), null, -1L, -1L, 0, false);
        handover.invalidate();
        check(!handover.acceptResult(stalePoseReq.seq, stalePoseReq.epoch, false),
                "stale look result rejected by epoch on pose loss");
        ms += 5000;
        f = t.update(r, underPose(520, 9, ms), ms, null, 0);
        check(r.recordLinkId(f.road) == 0x800401 && f.sure > 0.8,
                "road memory survives short 5 s pose loss sure=" + f.sure);

        ms += 90000;
        f = t.update(r, underPose(525, 9, ms), ms, null, 0);
        check(r.recordLinkId(f.road) == 0x800401 && f.sure > 0.8, "still there after a long red light");
        ms += 90000;
        f = t.update(r, underPose(720, 11, ms), ms, null, 0);
        check(r.recordLinkId(f.road) == 0x800219, "nothing is remembered across a long gap");

        // Without the phone nothing says which of the two it is: between them no road is sure.
        t.reset();
        for (int m = -200; m <= 200; m += 20, ms += 1000) f = t.update(r, underPose(m, 6, ms), ms, null, 0);
        check(f.sure < 0.8, "undecided between the underpass and the lane, sure=" + f.sure);
        // The phone's surface turn holds as well.
        t.reset();
        RoadGraphSource.RouteStep ontoLane = new RoadGraphSource.RouteStep(r, approach, approach.edgeId, lane.edgeId);
        for (int m = -200; m <= 200; m += 20, ms += 1000) f = t.update(r, underPose(m, m < 0 ? 2 : 6, ms), ms, m < 0 ? ontoLane : null, 0);
        check(r.recordLinkId(f.road) == 0x800219 && f.sure > 0.8, "on the surface lane, sure=" + f.sure);
        check(t.update(r, null, ms, null, 0) == null && t.update(r, underPose(5000, 0, ms), ms, null, 0) == null, "no fix, no road");
    }

    private static byte[] compressParcel(byte[] sec) {
        Deflater def = new Deflater();
        def.setInput(sec);
        def.finish();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] lenHdr = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(sec.length).array();
        bos.write(lenHdr, 0, 4);
        byte[] tmp = new byte[512];
        while (!def.finished()) {
            int n = def.deflate(tmp);
            bos.write(tmp, 0, n);
        }
        def.end();
        return bos.toByteArray();
    }

    private static void writeMultiVolFixture(File dir, boolean includePedestrian) throws Exception {
        // Bbox: lon [126.90, 127.10] (w = 72000), lat [37.40, 37.60] (h = 72000)
        // Lv7 grid: nx0=2,ny0=1, nx1=1,ny1=1, nx2=1,ny2=1 -> cell0 [126.90..127.00,37.40..37.60] on vol0 (raw), cell1 [127.00..127.10] on vol1 (zlib)
        int minLon = (int) HafMapReader.toHafUnit(126.90);
        int minLat = (int) HafMapReader.toHafUnit(37.40);
        int maxLon = (int) HafMapReader.toHafUnit(127.10);
        int maxLat = (int) HafMapReader.toHafUnit(37.60);
        int cx2 = (maxLon - minLon) / 2; // 36000
        int cy2 = maxLat - minLat;       // 72000
        byte[] sec = buildSection1(cx2, cy2, 3000, 3000, includePedestrian);
        byte[] secZlib = compressParcel(sec);

        // Layout of vol0: [0..0x3ff header] [0x400..0x4ff idxBuf] [0x500..0x57f t2blk0] [0x580..0x5ff t2blk1] [0x600.. sec0]
        // Layout of vol1: [0x100.. sec1Zlib]
        int idxOff = 0x400;
        int t0Off = 0x20; // relative to idxBuf
        int t1Off = 0x40;
        int idxLen = 0x60;
        int t2Blk0Off = 0x500;
        int t2Blk1Off = 0x580;
        int sec0Off = 0x600;
        int sec1Off = 0x100;

        byte[] vol0 = new byte[sec0Off + sec.length + 16];
        ByteBuffer v0 = ByteBuffer.wrap(vol0).order(ByteOrder.LITTLE_ENDIAN);
        v0.put("FORMAT_VERSION_04.11.00\0".getBytes("US-ASCII"));
        v0.position(0x40);
        v0.put("DATA_VERSION_2026.07.23.00\0".getBytes("US-ASCII"));
        v0.putInt(0x80, minLon);
        v0.putInt(0x84, minLat);
        v0.putInt(0x88, maxLon);
        v0.putInt(0x8c, maxLat);
        v0.putShort(0xa2, (short) 1); // numSplits = 2 (.hafp + .hafp01)
        v0.putInt(0x200, idxOff >> 2);
        v0.putShort(0x204, (short) (idxLen >> 1));

        v0.putShort(idxOff + 4, (short) (8 >> 1)); // t0Stride = 8
        v0.putShort(idxOff + 6, (short) (6 >> 1)); // t1Stride = 6
        v0.putShort(idxOff + 8, (short) 1);        // nLevels = 1
        // Descriptor Lv7 at idxOff + 0x0c:
        v0.putShort(idxOff + 0x0c, (short) (7 << 11));
        v0.put(idxOff + 0x0e, (byte) 1); // nx0=2
        v0.put(idxOff + 0x0f, (byte) 0); // ny0=1
        v0.put(idxOff + 0x10, (byte) 0); // nx1=1
        v0.put(idxOff + 0x11, (byte) 0); // ny1=1
        v0.put(idxOff + 0x12, (byte) 0); // nx2=1
        v0.put(idxOff + 0x13, (byte) 0); // ny2=1
        v0.putShort(idxOff + 0x1a, (short) 3000); // normX
        v0.putShort(idxOff + 0x1c, (short) 3000); // normY
        v0.putShort(idxOff + 0x1e, (short) (t0Off >> 1));

        // T0 entries: cell 0 -> vol=0, t1Base = t1Off; cell 1 -> vol=1, t1Base = t1Off + 6
        v0.putShort(idxOff + t0Off, (short) (0 << 8));
        v0.putShort(idxOff + t0Off + 2, (short) (t1Off >> 1));
        v0.putShort(idxOff + t0Off + 6, (short) 8);

        v0.putShort(idxOff + t0Off + 8, (short) (1 << 8));
        v0.putShort(idxOff + t0Off + 10, (short) ((t1Off + 6) >> 1));
        v0.putShort(idxOff + t0Off + 14, (short) 8);

        // T1 entries:
        v0.putShort(idxOff + t1Off, (short) (t2Blk0Off >> 2));
        v0.putShort(idxOff + t1Off + 4, (short) (32 >> 1));
        v0.putShort(idxOff + t1Off + 6, (short) (t2Blk1Off >> 2));
        v0.putShort(idxOff + t1Off + 10, (short) (32 >> 1));

        // T2 blocks (mode=1):
        v0.putShort(t2Blk0Off, (short) (1 << 1));
        v0.putInt(t2Blk0Off + 4, sec0Off >> 2);
        v0.putInt(t2Blk0Off + 8, sec.length); // uncompressed

        v0.putShort(t2Blk1Off, (short) (1 << 1));
        v0.putInt(t2Blk1Off + 4, sec1Off >> 2);
        v0.putInt(t2Blk1Off + 8, secZlib.length | 0x01000000); // compressed!

        v0.position(sec0Off);
        v0.put(sec);

        byte[] vol1 = new byte[sec1Off + secZlib.length + 16];
        System.arraycopy(secZlib, 0, vol1, sec1Off, secZlib.length);

        File kor = new File(dir, "DATA/NATION/KOR");
        kor.mkdirs();
        writeFile(new File(kor, "MapDataVersion.bin"), "KOR.TEST.001\n".getBytes("US-ASCII"));
        writeFile(new File(kor, "VIT_KOR_LE_3D.hafp"), vol0);
        writeFile(new File(kor, "VIT_KOR_LE_3D.hafp01"), vol1);
    }

    private static void writeFile(File f, byte[] data) throws Exception {
        FileOutputStream fos = new FileOutputStream(f);
        try { fos.write(data); } finally { fos.close(); }
    }

    private static void deleteTree(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteTree(c);
        }
        f.delete();
    }

    public static void main(String[] args) throws Exception {
        intersectionLabel();
        // Pass-through branch choice (car 2026-12-22, 수인로: 0 deg 수인로 / 27 deg expressway ramp).
        String[] suin = {"수인로", "과천봉담도시고속화도로"};
        check(HafMapReader.passStraightIndex(280.3f, "수인로", new float[]{280.19f, 307.26f}, suin, null) == 0,
                "the branch that keeps the road name is followed past a 27-degree ramp");
        check(HafMapReader.passStraightIndex(280.3f, "", new float[]{280.19f, 307.26f}, suin, null) == -1,
                "an unnamed road keeps a 27-degree split unresolved");
        check(HafMapReader.passStraightIndex(280.3f, "수인로", new float[]{280.19f, 307.26f},
                new String[]{"수인로", "수인로"}, null) == -1, "two branches with the road name stay unresolved");
        check(HafMapReader.passStraightIndex(280.3f, "수인로", new float[]{310f, 250f},
                new String[]{"수인로", "다른로"}, null) == -1, "a same-name branch turning 30 degrees is not straight");
        check(HafMapReader.passStraightIndex(0f, null, new float[]{2f, 90f, 270f}, new String[3], null) == 0,
                "an unmistakable straight road is still followed without names");
        check(HafMapReader.passStraightIndex(0f, "A", new float[]{2f, 30f}, new String[]{"A", "B"},
                new boolean[]{false, true}) == -1, "a rotary branch keeps the junction unresolved");
        check(HafMapReader.onlyWayOn(167f, 225f) && HafMapReader.onlyWayOn(350f, 100f),
                "a road without a branch is followed around a sharp bend");
        check(!HafMapReader.onlyWayOn(167f, 340f), "turning back is not the way on");
        File tmp = File.createTempFile("hafv4test", "");
        tmp.delete();
        tmp.mkdirs();
        try {
            // 1. Fail-closed checks
            HafMapReader missing = HafMapReader.probeReadOnly(new File(tmp, "absent"));
            check(!missing.isAvailable(), "missing dir fails closed");
            missing.close();

            File badDir = new File(tmp, "bad");
            badDir.mkdirs();
            writeFile(new File(badDir, "VIT_KOR_LE_3D.hafp"), new byte[]{1, 2, 3, 4});
            HafMapReader bad = HafMapReader.probeReadOnly(badDir);
            check(!bad.isAvailable(), "short corrupt hafp fails closed");
            bad.close();

            // 2. Full synthetic multi-volume test
            File okDir = new File(tmp, "ok");
            writeMultiVolFixture(okDir, true);
            HafMapReader haf = HafMapReader.probeReadOnly(okDir);
            check(haf.isAvailable(), "synthetic HAF v4 multi-vol available: " + haf.getProbeSummary());

            roadTracking(haf);
            stockEngineRoad(haf, 4);

            // Volume 0 (uncompressed parcel at [126.90..127.00, 37.40..37.60]):
            // Center intersection is at x=1500/3000 -> lon = 126.95, y=1500/3000 -> lat = 37.50
            // Approach heading Northbound at (37.46, 126.95), dist to node 20 = ~4448m -> test near at ~37.498 (~222m)
            VehiclePose poseVol0 = new VehiclePose(37.498, 126.95, 0.0f, 12.0f, 3.0f, 1000L);
            RoadGraphSource.EdgeMatch snap0 = haf.snap(poseVol0, 35.0, 45.0);
            check(snap0 != null && "강남대로".equals(snap0.roadName), "vol0 snap decoded UTF-16LE 강남대로: " + (snap0 == null ? "null" : snap0.roadName));
            // Separate reader (map thread): shares decoded parcels with original reader, keeps its own file handles.
            HafMapReader sep = haf.openSeparate();
            check(sep.isAvailable(), "openSeparate reader available");
            int loadsBefore = haf.parcelLoads;
            RoadGraphSource.EdgeMatch sepSnap = sep.snap(poseVol0, 35.0, 45.0);
            check(sepSnap != null && "강남대로".equals(sepSnap.roadName) && sep.parcelLoads == 0 && haf.parcelLoads == loadsBefore,
                    "openSeparate reuses parcel already loaded by original reader without reloading");
            sep.close();
            sep.close(); // idempotent close must not over-release shared store
            check(haf.snap(poseVol0, 35.0, 45.0) != null, "closing separate reader leaves original reader usable");
            RoadGraphSource.EdgeMatch ahead = new RoadGraphSource.EdgeMatch(snap0.edgeId,
                    snap0.nodeFrom, snap0.nodeTo, snap0.roadName, snap0.headingDeg,
                    snap0.distanceToNodeToM - 25, 0, 2, null, 1, 1);
            check(Math.abs(haf.distanceOnApproach(snap0, ahead, 830) - 25) < 0.01,
                    "camera on current directed link uses along-road distance");
            check(Double.isNaN(haf.distanceOnApproach(ahead, snap0, 830)),
                    "passed camera is not selected on the same link");
            check(Double.isNaN(haf.distanceOnApproach(snap0, ahead, 20)),
                    "camera outside along-road warning range is rejected");
            RoadGraphSource.NodeSpokes cameraJunction = haf.walkToJunction(snap0, 222, 80, null);
            check(cameraJunction != null && cameraJunction.outgoingEdgeIds.length > 1,
                    "camera fixture contains an actual branching junction");
            RoadGraphSource.EdgeMatch beyondTurn = new RoadGraphSource.EdgeMatch(
                    cameraJunction.outgoingEdgeIds[0], 0, 0, "", 0, 10, 0, 2, null, 1, 1);
            check(Double.isNaN(haf.distanceOnApproach(snap0, beyondTurn, 830)),
                    "camera beyond an unresolved route branch cannot warn for the straight-ahead road");

            // Test full HudMapMatcher + 15-spoke mask (East right turn onto 테헤란로 + North + West spokes, ignoring linkType=0xb pedestrian):
            HudMapMatcher matcher = new HudMapMatcher(haf);
            Maneuver rightTurn = new Maneuver();
            rightTurn.type = 2;
            rightTurn.exitAngle = 90;
            rightTurn.afterRoad = "테헤란로";
            HudMapMatcher.MatchResult res0 = matcher.match(poseVol0, rightTurn, 0x43, 222L, 1200L);
            check(res0.confident, "vol0 confident match: " + res0.diagnostic);
            RoadGraphSource.EdgeMatch turnCamera = haf.snap(
                    new VehiclePose(37.5, 126.951, 90f, 0f, 3f, 1200L), 20, 30);
            RoadGraphSource.EdgeMatch straightCamera = haf.snap(
                    new VehiclePose(37.501, 126.95, 0f, 0f, 3f, 1200L), 20, 30);
            check(turnCamera != null && straightCamera != null && res0.routeStep != null,
                    "camera fixture has real outgoing turn and straight links");
            double turnCameraDistance = haf.distanceOnApproach(snap0, turnCamera, 830, res0.routeStep);
            check(turnCameraDistance > 290 && turnCameraDistance < 330,
                    "confirmed phone turn admits the camera on its selected road: " + turnCameraDistance);
            check(Double.isNaN(haf.distanceOnApproach(snap0, straightCamera, 830, res0.routeStep)),
                    "turn route cannot warn for the next straight-road camera");
            check(Double.isNaN(haf.distanceOnApproach(snap0, turnCamera, 830,
                    new RoadGraphSource.RouteStep(null, snap0, res0.routeStep.approachEdgeId,
                            res0.routeStep.exitEdgeId))), "a route from another source cannot unlock a branch");
            // Phone's next maneuver is beyond this junction: the route goes straight through it.
            double passStraight = haf.distanceOnApproach(snap0, straightCamera, 830, null, 900);
            check(passStraight > 300 && passStraight < 370,
                    "junction before the phone maneuver is passed straight: " + passStraight);
            check(Double.isNaN(haf.distanceOnApproach(snap0, turnCamera, 830, null, 900)),
                    "straight pass-through never admits a camera on a side road");
            check(Double.isNaN(haf.distanceOnApproach(snap0, straightCamera, 830, null, 150)),
                    "junction at or after the phone maneuver point is not passed straight");
            check(Double.isNaN(haf.distanceOnApproach(snap0, straightCamera, 830, null, 0)),
                    "unknown phone distance keeps the branch unresolved");
            check(Double.isNaN(haf.distanceOnApproach(snap0, straightCamera, 830, res0.routeStep, 900)),
                    "a confirmed turn at this junction wins over pass-through");
            int expectedMask = StockTurn.maskFromAnglesAndMain(new int[]{0, res0.mainExitAngleDeg, -90}, res0.mainExitAngleDeg);
            check(res0.sideStreetMask == expectedMask && (res0.sideStreetMask & 0x0801) == 0x0801,
                    "vol0 15-spoke mask includes North + West spokes while filtering pedestrian 0xb: 0x" + Integer.toHexString(res0.sideStreetMask));

            // Volume 1 (zlib-compressed continuation volume .hafp01 at [127.00..127.10, 37.40..37.60]):
            // Center intersection is at (37.50, 127.05)
            VehiclePose poseVol1 = new VehiclePose(37.498, 127.05, 0.0f, 12.0f, 3.0f, 1000L);
            HudMapMatcher.MatchResult res1 = matcher.match(poseVol1, rightTurn, 0x43, 222L, 1200L);
            check(res1.confident && res1.sideStreetMask == res0.sideStreetMask,
                    "vol1 zlib continuation matches identically: " + res1.diagnostic);
            check("강남대로".equals(matcher.snapRoadName(poseVol0, 1200L)),
                    "snapRoadName returns UTF-16LE road name");

            // 3. Roundabout ring tracing (linkType=9) + exit numbering + ATTR_TUNNEL propagation:
            // Approach at x=750 -> 126.925, y=710 -> 37.40 + 710/3000 * 0.20 = 37.447333, dist ~185m to node 101 (y=735)
            VehiclePose poseRot = new VehiclePose(37.44733, 126.925, 0.0f, 10.0f, 3.0f, 1000L);
            RoadGraphSource.EdgeMatch rotSnap = haf.snap(poseRot, 35.0, 45.0);
            check(rotSnap != null && "봉은사로".equals(rotSnap.roadName), "roundabout approach snapped");
            RoadGraphSource.NodeSpokes rotSpokes = haf.walkToJunction(rotSnap, 185.0, 80.0, null);
            check(rotSpokes != null && rotSpokes.roundabout, "walkToJunction detects linkType=9 rotary ring");
            check(rotSpokes.outgoingBearingsDeg.length == 3,
                    "rotary trace finds all 3 non-entry exits, got " + rotSpokes.outgoingBearingsDeg.length);

            // Exit 2 (Northbound, ATTR_TUNNEL):
            Maneuver rotEx2Mv = new Maneuver();
            rotEx2Mv.type = 6; // roundabout
            rotEx2Mv.junctionType = 1;
            rotEx2Mv.roundaboutExit = 2;
            HudMapMatcher.MatchResult rotRes2 = matcher.match(poseRot, rotEx2Mv, 0x60, 185L, 1200L);
            check(rotRes2.confident && rotRes2.roundabout && rotRes2.exitTunnel,
                    "rotary exit 2 matches North tunnel exit: " + rotRes2.diagnostic);
            check("영동대로".equals(rotRes2.exitRoadName) && "봉은사로".equals(rotRes2.snappedRoadName),
                    "rotary exit/snapped names populated");
            RoadGraphSource.EdgeMatch rotaryNorthCamera = haf.snap(
                    new VehiclePose(37.452, 126.925, 0f, 0f, 3f, 1200L), 20, 30);
            RoadGraphSource.EdgeMatch rotaryEastCamera = haf.snap(
                    new VehiclePose(37.45, 126.9267, 90f, 0f, 3f, 1200L), 20, 30);
            check(rotaryNorthCamera != null && rotaryEastCamera != null && rotRes2.routeStep != null,
                    "rotary camera fixture has two real exit roads");
            double rotaryCameraDistance = haf.distanceOnApproach(rotSnap, rotaryNorthCamera, 830, rotRes2.routeStep);
            check(rotaryCameraDistance > 300 && rotaryCameraDistance < 600,
                    "camera walk follows the directed rotary ring to the selected exit: " + rotaryCameraDistance);
            check(Double.isNaN(haf.distanceOnApproach(rotSnap, rotaryEastCamera, 830, rotRes2.routeStep)),
                    "camera on an earlier rotary exit is not on the phone route");
            double tunnelAhead = haf.tunnelOnApproach(rotSnap, 1000, rotRes2.routeStep, 0);
            check(tunnelAhead > 0 && tunnelAhead < rotaryCameraDistance,
                    "tunnel walk follows the confirmed rotary exit to the tunnel mouth: " + tunnelAhead);
            check(Double.isNaN(haf.tunnelOnApproach(rotSnap, 1000, null, 0)),
                    "tunnel behind an unresolved rotary is not announced");
            check(Double.isNaN(haf.tunnelOnApproach(rotSnap, 1000, rotRes1RouteFor(matcher, poseRot), 0)),
                    "tunnel on another rotary exit is not on the phone route");
            check(Double.isNaN(haf.tunnelOnApproach(rotSnap, tunnelAhead - 1, rotRes2.routeStep, 0)),
                    "tunnel beyond the warning range is not announced");
            check(haf.tunnelOnApproach(rotaryNorthCamera, 1000, null, 0) == 0.0,
                    "inside a tunnel link the distance is 0");
            check(Double.isNaN(haf.tunnelOnApproach(snap0, 1000, null, 900)),
                    "plain road without a tunnel link has no tunnel ahead");
            check(Math.abs(rotRes2.mainExitAngleDeg) <= 10 && (rotRes2.sideStreetMask & 0x0811) == 0x0811,
                    "rotary exit 2 angle ~0 & mask covers East+North+West spokes: mask=0x"
                            + Integer.toHexString(rotRes2.sideStreetMask) + " dir=" + rotRes2.mainExitAngleDeg);

            // Exit 1 (Eastbound "삼성로"):
            Maneuver rotEx1Mv = new Maneuver();
            rotEx1Mv.type = 6;
            rotEx1Mv.junctionType = 1;
            rotEx1Mv.roundaboutExit = 1;
            HudMapMatcher.MatchResult rotRes1 = matcher.match(poseRot, rotEx1Mv, 0x63, 185L, 1200L);
            check(rotRes1.confident && "삼성로".equals(rotRes1.exitRoadName)
                    && rotRes1.mainExitAngleDeg >= 80 && rotRes1.mainExitAngleDeg <= 100,
                    "rotary exit 1 picks East +90 deg exit: " + rotRes1.diagnostic);

            // 4. Skewed 60-deg diagonal right turn: exact geometry directionType == 9 (67.5 deg) instead of 12 (90 deg)
            // Start x=2400 -> 126.98, y=1470 -> 37.498 (dist to y=1500 is 30 units -> 30/3000 * 22239m = 222m)
            VehiclePose poseDiag = new VehiclePose(37.498, 126.98, 0.0f, 10.0f, 3.0f, 1000L);
            Maneuver diagMv = new Maneuver();
            diagMv.type = 2; // no explicit exitAngle!
            diagMv.drivingSide = 0;
            HudMapMatcher.MatchResult diagRes = matcher.match(poseDiag, diagMv, 0x43, 222L, 1200L);
            check(diagRes.confident && diagRes.directionType == 9,
                    "skewed 60-deg right turn yields directionType=9 (67.5 deg), got " + diagRes.diagnostic);

            // 5. V039 HAF v4 RGFrame GetLaneInfo decoding (stock rgCode maps lane 0=-90, lanes 1..2=0, lane 3=0/+90, 0x1011 non-passable)
            File rgDir = new File(tmp, "rg");
            writeRgLaneFixture(rgDir);
            HafMapReader rgHaf = HafMapReader.probeReadOnly(rgDir);
            check(rgHaf.isAvailable(), "rg fixture HAF available");
            VehiclePose rgPose = new VehiclePose(37.498, 126.95, 0.0f, 12.0f, 3.0f, 1000L);
            RoadGraphSource.EdgeMatch rgSnap = rgHaf.snap(rgPose, 25.0, 40.0);
            check(rgSnap != null && rgSnap.laneCount == 4 && rgSnap.laneAngles != null
                    && rgSnap.laneAngles.length == 4
                    && rgSnap.laneAngles[0].length == 1 && rgSnap.laneAngles[0][0] == -90
                    && rgSnap.laneAngles[3].length == 2 && rgSnap.laneAngles[3][1] == 90,
                    "HAF RGFrame stock lanes count=" + (rgSnap == null ? -1 : rgSnap.laneCount)
                            + " values=" + (rgSnap == null || rgSnap.laneAngles == null ? "null" : java.util.Arrays.deepToString(rgSnap.laneAngles)));
            HudMapMatcher rgMatcher = new HudMapMatcher(rgHaf);
            HudMapMatcher.MatchResult rgRes = rgMatcher.match(rgPose, rightTurn, 0x43, 222L, 1200L);
            check(rgRes.confident && rgRes.synthesizedLanes != null
                    && StockIdleLaneMerger.isValidStockIdleFrame(rgRes.synthesizedLanes)
                    && rgRes.synthesizedLanes[1] == 4
                    && (rgRes.synthesizedLanes[3 + 3] & 0x0f) != 0
                    && (rgRes.synthesizedLanes[3 + 1] & 0x0c) != 0x08,
                    "HAF GetLaneInfo synthesizes valid 4-lane 0xF1 highlighting lane 3 for right turn: " + rgRes.diagnostic);
            rgHaf.close();

            // 6. V039 real layout regression tests for HafMapReader.decodeRgLanes(fmtVer=41100):
            // (a) Multi-record with (w1 & 1) != 0 and skipWords > 0 (leading 1B + skipWords*4 + trailing 1B pad)
            // r0: w0 = 0x02000000 | (1 << 26) | (135 << 12) | 0x400 (lane0=-90, cnt2=1), w1=1, rg=2, 1 odd + 4 skip + 1 pad = 16B
            // r1: w0 = 0x02000000 | (0 << 12) | 0x300 (lanes1..2=0), w1=0, rg=1 (10B)
            byte[] v039OddSec = new byte[4 + 6 + 4 + 16 + 10];
            ByteBuffer ob = ByteBuffer.wrap(v039OddSec).order(ByteOrder.LITTLE_ENDIAN);
            int rgO = 4;
            ob.putShort(rgO + 2, (short) 0x2000);
            ob.putShort(rgO + 4, (short) 3); // dirBase = rgO + 6
            ob.putInt(rgO + 6, 0x2192);      // baseLanes=3 (3<<7), left=2, right=2, recCnt=2
            int rp = rgO + 10;
            ob.putInt(rp, 0x02000000 | (1 << 26) | (135 << 12) | 0x400);
            ob.putInt(rp + 4, 1);
            ob.putShort(rp + 8, (short) 2);
            rp += 16; // 10B rec + 1B odd + 4B skipWord + 1B V039 alignment pad
            ob.putInt(rp, 0x02000000 | 0x300);
            ob.putInt(rp + 4, 0);
            ob.putShort(rp + 8, (short) 1);
            int[][] oddLanes = HafMapReader.decodeRgLanes(v039OddSec, rgO, 0, 41100);
            check(oddLanes != null && oddLanes.length == 3
                    && oddLanes[0].length == 1 && oddLanes[0][0] == -90
                    && oddLanes[1].length == 1 && oddLanes[1][0] == 0
                    && oddLanes[2].length == 1 && oddLanes[2][0] == 0,
                    "V039 (w1&1)!=0 alignment pad preserves subsequent stDirRecord");

            // (b) Leading empty median bus-only lane (Gangnam-daero 6-lane: bl=5, lr=3, rr=2 => totalLanes=6,
            // per[0] empty, lanes 1..5 populated: [-88], [-88], [0], [0], [92, 0])
            byte[] busTrimSec = new byte[4 + 6 + 4 + 16 + 16 + 10];
            ByteBuffer bbTrim = ByteBuffer.wrap(busTrimSec).order(ByteOrder.LITTLE_ENDIAN);
            bbTrim.putShort(4 + 2, (short) 0x2000);
            bbTrim.putShort(4 + 4, (short) 3);
            bbTrim.putInt(4 + 6, 0x329a); // bl=5 (5<<7=0x280), left=3 (3<<3=0x18), right=2 (2), recCnt=3 (0x3000)
            int bp = 14;
            bbTrim.putInt(bp, 0x02000000 | (1 << 26) | (46 << 12) | 0x020); // lane5 +92 (bit 5 = 10-5)
            bbTrim.putInt(bp + 4, 1); bbTrim.putShort(bp + 8, (short) 3); bp += 16;
            bbTrim.putInt(bp, 0x02000000 | (1 << 26) | (136 << 12) | 0x300); // lanes1..2 -88 (bits 9,8)
            bbTrim.putInt(bp + 4, 1); bbTrim.putShort(bp + 8, (short) 2); bp += 16;
            bbTrim.putInt(bp, 0x02000000 | 0x0e0); // lanes3..5 0 (bits 7,6,5)
            bbTrim.putInt(bp + 4, 0); bbTrim.putShort(bp + 8, (short) 1);
            int[][] trimmedLanes = HafMapReader.decodeRgLanes(busTrimSec, 4, 0, 41100);
            check(trimmedLanes != null && trimmedLanes.length == 6
                    && trimmedLanes[0].length == 0
                    && trimmedLanes[1].length == 1 && trimmedLanes[1][0] == -90
                    && trimmedLanes[2].length == 1 && trimmedLanes[2][0] == -90
                    && trimmedLanes[5].length == 2 && trimmedLanes[5][0] == 90 && trimmedLanes[5][1] == 0,
                    "stock GetLaneInfo preserves bus-only lane position");
            byte[] busFrame = StockIdleLaneMerger.encodeMulti(trimmedLanes.length, trimmedLanes,
                    new boolean[]{false, false, false, false, false, true}, 0x43, 90);
            check(StockIdleLaneMerger.isValidStockIdleFrame(busFrame)
                    && busFrame[1] == 6 && (busFrame[3 + 0] & 0x03) == 3 && (busFrame[3 + 5] & 0x0f) != 0,
                    "leading empty bus lane encodes poss=3 without dropping whole 0xF1 bar");

            // (c) Interior empty-lane gap stays non-passable (poss=3) without dropping bar
            byte[] holeSec = new byte[4 + 6 + 4 + 10 + 10];
            ByteBuffer hb = ByteBuffer.wrap(holeSec).order(ByteOrder.LITTLE_ENDIAN);
            hb.putShort(4 + 2, (short) 0x2000);
            hb.putShort(4 + 4, (short) 3);
            hb.putInt(4 + 6, 0x2192); // baseLanes=3, left=2, right=2, recCnt=2
            hb.putInt(14, 0x02000000 | 0x400); hb.putInt(18, 0); hb.putShort(22, (short) 1); // lane0
            hb.putInt(24, 0x02000000 | (45 << 12) | 0x100); hb.putInt(28, 0); hb.putShort(32, (short) 3); // lane2 (gap at lane1)
            int[][] holeLanes = HafMapReader.decodeRgLanes(holeSec, 4, 0, 41100);
            check(holeLanes != null && holeLanes.length == 3 && holeLanes[1].length == 0,
                    "stock GetLaneInfo preserves interior empty-lane position");
            byte[] holeFrame = StockIdleLaneMerger.encodeMulti(holeLanes.length, holeLanes,
                    new boolean[]{false, false, true}, 0x43, 90);
            check(StockIdleLaneMerger.isValidStockIdleFrame(holeFrame)
                    && holeFrame[1] == 3 && (holeFrame[3 + 1] & 0x03) == 3 && (holeFrame[3 + 2] & 0x03) == 2,
                    "interior empty lane encodes poss=3 without dropping bar");

            // (d) Extended >11-lane mask (extLaneMask != 0) fails closed cleanly (B8)
            byte[] extSec = new byte[4 + 6 + 4 + 12];
            ByteBuffer eb = ByteBuffer.wrap(extSec).order(ByteOrder.LITTLE_ENDIAN);
            eb.putShort(4 + 2, (short) 0x2000);
            eb.putShort(4 + 4, (short) 3);
            eb.putInt(4 + 6, 0x1212); // baseLanes=4, recCnt=1
            eb.putInt(14, 0x03000000); // hasExtLaneMask=1, baseMask=0
            eb.putInt(18, 0);
            eb.putShort(22, (short) 1);
            eb.putShort(24, (short) 0x0001); // extLaneMask != 0
            check(HafMapReader.decodeRgLanes(extSec, 4, 0, 41100) == null,
                    "extended >11-lane extLaneMask fails closed cleanly");

            // (e) Asymmetric ny0 != ny1 parcel-seam snap check (B6)
            File seamDir = new File(tmp, "seam_ny");
            writeAsymmetricNyFixture(seamDir);
            HafMapReader seamHaf = HafMapReader.probeReadOnly(seamDir);
            check(seamHaf.isAvailable(), "asymmetric ny fixture HAF available");
            // Pose near top edge of (gx=0, gy=1): dyTopM ~5.5m < BORDER_MARGIN_M -> loads neighbor (0, 2) road.
            VehiclePose nySeamPose = new VehiclePose(37.49995, 126.95, 0.0f, 12.0f, 3.0f, 1000L);
            RoadGraphSource.EdgeMatch nySnap = seamHaf.snap(nySeamPose, 25.0, 40.0);
            check(nySnap != null, "asymmetric ny0 != ny1 parcel seam snaps cleanly");
            seamHaf.close();

            // 7. Shared thread-safe 6-parcel LRU store: load reuse, eviction+reload ids, and two-thread equivalence.
            sharedParcelStoreTests(tmp, okDir);

            haf.close();
            System.out.println("PASS HafMapReaderTest");
        } finally {
            deleteTree(tmp);
        }
    }

    private static VehiclePose parcelPose7(int i) {
        return new VehiclePose(37.498, 126.05 + i * 0.10, 0.0f, 12.0f, 3.0f, 1000L);
    }

    private static void writeSevenParcelFixture(File dir) throws Exception {
        final int count = 7;
        int minLon = (int) HafMapReader.toHafUnit(126.00);
        int minLat = (int) HafMapReader.toHafUnit(37.40);
        int maxLon = (int) HafMapReader.toHafUnit(126.70);
        int maxLat = (int) HafMapReader.toHafUnit(37.60);
        Charset utf16 = Charset.forName("UTF-16LE");

        byte[][] payloads = new byte[count][];
        boolean[] compressed = new boolean[count];
        for (int i = 0; i < count; i++) {
            ByteArrayOutputStream strBos = new ByteArrayOutputStream();
            byte[] mainB = ("도로" + i).getBytes(utf16);
            int mainOff = 0;
            strBos.write(mainB.length); strBos.write(0x02); strBos.write(mainB);
            if ((strBos.size() & 1) != 0) strBos.write(0);
            byte[] sideB = ("지선" + i).getBytes(utf16);
            int sideOff = strBos.size();
            strBos.write(sideB.length); strBos.write(0x02); strBos.write(sideB);
            if ((strBos.size() & 1) != 0) strBos.write(0);
            byte[] strTable = strBos.toByteArray();

            byte[] m0 = withLinkId(0x800100 + i * 16, buildMultiLink(mainOff >> 1, new int[][]{
                    {10, 20, 1, 1, 1500, 300, 1500, 1500},
                    {20, 30, 1, 1, 1500, 1500, 1500, 2700},
            }));
            byte[] m1 = withLinkId(0x800200 + i * 16, buildMultiLink(sideOff >> 1, new int[][]{
                    {20, 40, 0, 1, 1500, 1500, 2500, 1500},
            }));

            int rfOff = 0x2c;
            int rfHdrLen = 4 + 5 * 6;
            int b4Off = rfHdrLen;
            int strBaseOff = rfOff + b4Off + 2 + m0.length + m1.length;
            if ((strBaseOff & 1) != 0) strBaseOff++;

            byte[] sec = new byte[strBaseOff + strTable.length];
            ByteBuffer bb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN);
            bb.putInt(0x00, 0x1f00);
            bb.putInt(0x04, (rfOff >> 1) << 24);
            bb.putInt(0x1c, strBaseOff >> 1);
            bb.putInt(rfOff, 0x0000d400);
            for (int bi = 0; bi < 4; bi++) bb.putInt(rfOff + 4 + bi * 6, -1);
            bb.putInt(rfOff + 4 + 4 * 6, b4Off >> 1);
            bb.putShort(rfOff + 4 + 4 * 6 + 4, (short) 2);
            bb.putShort(rfOff + b4Off, (short) 0);
            bb.position(rfOff + b4Off + 2);
            bb.put(m0); bb.put(m1);
            bb.position(strBaseOff);
            bb.put(strTable);

            compressed[i] = (i & 1) == 1;
            payloads[i] = compressed[i] ? compressParcel(sec) : sec;
        }

        int idxOff = 0x400, t0Off = 0x20, t1Off = 0x60, idxLen = 0xa0;
        int t2Base = 0x500, secBase = 0x600;
        int[] secOffs = new int[count];
        int cursor = secBase;
        for (int i = 0; i < count; i++) {
            cursor = (cursor + 3) & ~3;
            secOffs[i] = cursor;
            cursor += payloads[i].length;
        }
        byte[] vol0 = new byte[cursor + 16];
        ByteBuffer v0 = ByteBuffer.wrap(vol0).order(ByteOrder.LITTLE_ENDIAN);
        v0.put("FORMAT_VERSION_04.11.00\0".getBytes("US-ASCII"));
        v0.position(0x40); v0.put("DATA_VERSION_2026.07.23.00\0".getBytes("US-ASCII"));
        v0.putInt(0x80, minLon); v0.putInt(0x84, minLat); v0.putInt(0x88, maxLon); v0.putInt(0x8c, maxLat);
        v0.putShort(0xa2, (short) 0);
        v0.putInt(0x200, idxOff >> 2);
        v0.putShort(0x204, (short) (idxLen >> 1));
        v0.putShort(idxOff + 4, (short) 4); v0.putShort(idxOff + 6, (short) 3); v0.putShort(idxOff + 8, (short) 1);
        v0.putShort(idxOff + 0x0c, (short) (7 << 11));
        v0.put(idxOff + 0x0e, (byte) (count - 1)); // nx0 = 7
        v0.put(idxOff + 0x0f, (byte) 0);           // ny0 = 1
        v0.put(idxOff + 0x10, (byte) 0);
        v0.put(idxOff + 0x11, (byte) 0);
        v0.put(idxOff + 0x12, (byte) 0);
        v0.put(idxOff + 0x13, (byte) 0);
        v0.putShort(idxOff + 0x1a, (short) 3000); v0.putShort(idxOff + 0x1c, (short) 3000);
        v0.putShort(idxOff + 0x1e, (short) (t0Off >> 1));

        for (int i = 0; i < count; i++) {
            v0.putShort(idxOff + t0Off + i * 8, (short) 0);
            v0.putShort(idxOff + t0Off + i * 8 + 2, (short) ((t1Off + i * 6) >> 1));
            v0.putShort(idxOff + t0Off + i * 8 + 6, (short) 8);

            int t2Off = t2Base + i * 32;
            v0.putShort(idxOff + t1Off + i * 6, (short) (t2Off >> 2));
            v0.putShort(idxOff + t1Off + i * 6 + 4, (short) (32 >> 1));

            v0.putShort(t2Off, (short) (1 << 1));
            v0.putInt(t2Off + 4, secOffs[i] >> 2);
            v0.putInt(t2Off + 8, payloads[i].length | (compressed[i] ? 0x01000000 : 0));

            v0.position(secOffs[i]);
            v0.put(payloads[i]);
        }

        File kor = new File(dir, "DATA/NATION/KOR");
        kor.mkdirs();
        writeFile(new File(kor, "MapDataVersion.bin"), "KOR.7P.TEST\n".getBytes("US-ASCII"));
        writeFile(new File(kor, "VIT_KOR_LE_3D.hafp"), vol0);
    }

    private static String fixtureSignature(HafMapReader reader) {
        VehiclePose poseVol0 = new VehiclePose(37.498, 126.95, 0.0f, 12.0f, 3.0f, 1000L);
        VehiclePose poseVol1 = new VehiclePose(37.498, 127.05, 0.0f, 12.0f, 3.0f, 1000L);
        VehiclePose poseRot = new VehiclePose(37.44733, 126.925, 0.0f, 10.0f, 3.0f, 1000L);
        VehiclePose poseDiag = new VehiclePose(37.498, 126.98, 0.0f, 10.0f, 3.0f, 1000L);

        RoadGraphSource.EdgeMatch s0 = reader.snap(poseVol0, 35.0, 45.0);
        RoadGraphSource.EdgeMatch s1 = reader.snap(poseVol1, 35.0, 45.0);
        RoadGraphSource.EdgeMatch sr = reader.snap(poseRot, 35.0, 45.0);
        RoadGraphSource.EdgeMatch u = reader.snap(underPose(300, 0, 0), 20.0, 30.0);
        HudMapMatcher matcher = new HudMapMatcher(reader);
        Maneuver rightTurn = new Maneuver();
        rightTurn.type = 2; rightTurn.exitAngle = 90; rightTurn.afterRoad = "테헤란로";
        HudMapMatcher.MatchResult r0 = matcher.match(poseVol0, rightTurn, 0x43, 222L, 1200L);
        HudMapMatcher.MatchResult r1 = matcher.match(poseVol1, rightTurn, 0x43, 222L, 1200L);
        Maneuver rotEx2 = new Maneuver();
        rotEx2.type = 6; rotEx2.junctionType = 1; rotEx2.roundaboutExit = 2;
        HudMapMatcher.MatchResult rr = matcher.match(poseRot, rotEx2, 0x60, 185L, 1200L);
        Maneuver diagMv = new Maneuver();
        diagMv.type = 2; diagMv.drivingSide = 0;
        HudMapMatcher.MatchResult rd = matcher.match(poseDiag, diagMv, 0x43, 222L, 1200L);
        double tun = rr.routeStep == null ? Double.NaN : reader.tunnelOnApproach(sr, 1000, rr.routeStep, 0);
        int uLink = u == null ? -1 : reader.recordLinkId(u);
        return (s0 == null ? "null" : s0.roadName) + "|" + (s1 == null ? "null" : s1.roadName)
                + "|" + r0.confident + ":" + r0.sideStreetMask + ":" + r0.exitRoadName
                + "|" + r1.confident + ":" + r1.sideStreetMask
                + "|" + rr.confident + ":" + rr.exitTunnel + ":" + rr.exitRoadName + ":" + Math.round(tun)
                + "|" + rd.confident + ":" + rd.directionType
                + "|" + Integer.toHexString(uLink);
    }

    private static void sharedParcelStoreTests(File tmp, File okDir) throws Exception {
        File sevenDir = new File(tmp, "seven");
        writeSevenParcelFixture(sevenDir);

        // (a) Parcel loaded by one reader is reused by the other (count loads) + independent per-reader seq order.
        HafMapReader r1 = HafMapReader.probeReadOnly(sevenDir);
        HafMapReader r2 = r1.openSeparate();
        check(r1.isAvailable() && r2.isAvailable(), "7-parcel shared readers open");

        RoadGraphSource.EdgeMatch r1p0 = r1.snap(parcelPose7(0), 35.0, 45.0);
        RoadGraphSource.EdgeMatch r1p1 = r1.snap(parcelPose7(1), 35.0, 45.0);
        check(r1p0 != null && "도로0".equals(r1p0.roadName) && r1.recordLinkId(r1p0) == 0x800100, "r1 parcel 0");
        check(r1p1 != null && "도로1".equals(r1p1.roadName) && r1.recordLinkId(r1p1) == 0x800110, "r1 parcel 1");
        check(r1.parcelLoads == 2 && r2.parcelLoads == 0, "r1 loaded 2 parcels, r2 loaded 0");

        // r2 accesses in reverse order (1 then 0): gets hits from shared store with 0 disk loads, own seq numbering.
        RoadGraphSource.EdgeMatch r2p1 = r2.snap(parcelPose7(1), 35.0, 45.0);
        RoadGraphSource.EdgeMatch r2p0 = r2.snap(parcelPose7(0), 35.0, 45.0);
        check(r2.parcelLoads == 0 && r1.parcelLoads == 2,
                "parcels loaded by r1 are not loaded again by r2 (r2.parcelLoads=" + r2.parcelLoads + ")");
        check(r2p0 != null && "도로0".equals(r2p0.roadName) && r2.recordLinkId(r2p0) == 0x800100, "r2 parcel 0 match");
        check(r2p1 != null && "도로1".equals(r2p1.roadName) && r2.recordLinkId(r2p1) == 0x800110, "r2 parcel 1 match");
        check("도로0".equals(r1.edgeStart(r1p0.edgeId).roadName) && "도로1".equals(r1.edgeStart(r1p1.edgeId).roadName),
                "r1 edgeIds map to their own parcels");
        check("도로0".equals(r2.edgeStart(r2p0.edgeId).roadName) && "도로1".equals(r2.edgeStart(r2p1.edgeId).roadName),
                "r2 edgeIds map to their own parcels even with opposite seq order");

        // (b) Capacity-6 eviction + reload keeps edge ids right on both readers.
        // Shared LRU currently holds {0 (oldest), 1 (most recent)} after r2.edgeStart(r2p1).
        // Load 2, 3, 4, 5, 6 via r2 -> {1, 2, 3, 4, 5, 6} (capacity 6 holds 1..6; parcel 0 is evicted!).
        RoadGraphSource.EdgeMatch[] r2Edges = new RoadGraphSource.EdgeMatch[7];
        r2Edges[0] = r2p0;
        r2Edges[1] = r2p1;
        for (int i = 2; i < 7; i++) {
            r2Edges[i] = r2.snap(parcelPose7(i), 35.0, 45.0);
            check(r2Edges[i] != null && ("도로" + i).equals(r2Edges[i].roadName)
                    && r2.recordLinkId(r2Edges[i]) == 0x800100 + i * 16, "r2 loaded parcel " + i);
        }
        check(r2.parcelLoads == 5, "r2 loaded only the 5 unseen parcels, got " + r2.parcelLoads);
        // Parcel 1 is still in the 6-parcel store (0 loads on r1), proving capacity is 6.
        int r1LoadsBeforeEvict = r1.parcelLoads;
        RoadGraphSource.EdgeMatch r1p1Cached = r1.edgeStart(r1p1.edgeId);
        check(r1p1Cached != null && r1p1Cached.edgeId == r1p1.edgeId
                && "도로1".equals(r1p1Cached.roadName) && r1.parcelLoads == r1LoadsBeforeEvict,
                "6th parcel (parcel 1) stays cached in capacity-6 store without reload");
        // Now LRU order is {2 (oldest), 3, 4, 5, 6, 1}; parcel 0 was evicted.
        // Touch parcel 0 via r1.edgeStart(old r1p0.edgeId) -> reloads parcel 0 (+1 load, evicts parcel 2) with same id!
        RoadGraphSource.EdgeMatch r1p0Reloaded = r1.edgeStart(r1p0.edgeId);
        check(r1p0Reloaded != null && r1p0Reloaded.edgeId == r1p0.edgeId
                && "도로0".equals(r1p0Reloaded.roadName) && r1.recordLinkId(r1p0Reloaded) == 0x800100
                && r1.parcelLoads == r1LoadsBeforeEvict + 1,
                "evicted parcel 0 reloads cleanly via r1's pre-eviction edgeId without mixing ids");
        // Parcel 0 is now back in the shared store; r2 reuses it with 0 loads and keeps its own edgeId!
        int r2LoadsBeforeReuse = r2.parcelLoads;
        RoadGraphSource.EdgeMatch r2p0Again = r2.edgeStart(r2p0.edgeId);
        check(r2p0Again != null && r2p0Again.edgeId == r2p0.edgeId
                && "도로0".equals(r2p0Again.roadName) && r2.recordLinkId(r2p0Again) == 0x800100
                && r2.parcelLoads == r2LoadsBeforeReuse,
                "r2 reuses reloaded parcel 0 with 0 disk loads and keeps its own edgeId");
        // Parcel 2 was evicted when parcel 0 reloaded; r2 reloads parcel 2 by its old edgeId and keeps its id!
        RoadGraphSource.EdgeMatch r2p2Reloaded = r2.edgeStart(r2Edges[2].edgeId);
        check(r2p2Reloaded != null && r2p2Reloaded.edgeId == r2Edges[2].edgeId
                && "도로2".equals(r2p2Reloaded.roadName) && r2.recordLinkId(r2p2Reloaded) == 0x800120
                && r2.parcelLoads == r2LoadsBeforeReuse + 1,
                "evicted parcel 2 reloads cleanly via r2's pre-eviction edgeId without mixing ids");
        // Closing r2 leaves r1 able to read both cached and evicted parcels from its own file handles.
        r2.close();
        RoadGraphSource.EdgeMatch r1p6 = r1.snap(parcelPose7(6), 35.0, 45.0);
        RoadGraphSource.EdgeMatch r1p2 = r1.snap(parcelPose7(2), 35.0, 45.0);
        check(r1p6 != null && "도로6".equals(r1p6.roadName) && r1p2 != null && "도로2".equals(r1p2.roadName),
                "closing r2 does not break r1 on cached or freshly loaded parcels");
        r1.close();

        // (c) Two readers on two threads over the multi-volume fixture give identical answers to one reader alone.
        HafMapReader ref = HafMapReader.probeReadOnly(okDir);
        final String expectedSig = fixtureSignature(ref);
        ref.close();

        final HafMapReader mainR = HafMapReader.probeReadOnly(okDir);
        final HafMapReader bgR = mainR.openSeparate();
        final CountDownLatch ready = new CountDownLatch(2);
        final CountDownLatch go = new CountDownLatch(1);
        final AtomicReference<Throwable> errA = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> errB = new AtomicReference<Throwable>();
        Thread tA = new Thread(new Runnable() {
            public void run() {
                ready.countDown();
                try {
                    go.await(5, TimeUnit.SECONDS);
                    for (int i = 0; i < 40; i++) {
                        String sig = fixtureSignature(mainR);
                        if (!expectedSig.equals(sig)) {
                            throw new AssertionError("thread A mismatch: " + sig + " vs " + expectedSig);
                        }
                    }
                } catch (Throwable t) { errA.set(t); }
            }
        }, "haf-test-a");
        Thread tB = new Thread(new Runnable() {
            public void run() {
                ready.countDown();
                try {
                    go.await(5, TimeUnit.SECONDS);
                    for (int i = 0; i < 40; i++) {
                        String sig = fixtureSignature(bgR);
                        if (!expectedSig.equals(sig)) {
                            throw new AssertionError("thread B mismatch: " + sig + " vs " + expectedSig);
                        }
                    }
                } catch (Throwable t) { errB.set(t); }
            }
        }, "haf-test-b");
        tA.start(); tB.start();
        check(ready.await(5, TimeUnit.SECONDS), "both fixture threads ready");
        go.countDown();
        tA.join(10000L); tB.join(10000L);
        check(errA.get() == null && errB.get() == null,
                "two readers on two threads match single reader identically: A=" + errA.get() + " B=" + errB.get());
        // Multi-vol fixture has 2 parcels; even under cold-miss race, each reader loads at most 2, never on iterations 2..40.
        check(mainR.parcelLoads <= 2 && bgR.parcelLoads <= 2 && mainR.parcelLoads + bgR.parcelLoads >= 2,
                "cached parcels are reused across 40 concurrent iterations (loads=" + mainR.parcelLoads + "+" + bgR.parcelLoads + ")");
        bgR.close();
        mainR.close();

        // (d) Concurrent eviction + reload across two threads on the 7-parcel fixture keeps every id right.
        final HafMapReader evA = HafMapReader.probeReadOnly(sevenDir);
        final HafMapReader evB = evA.openSeparate();
        final CountDownLatch evReady = new CountDownLatch(2);
        final CountDownLatch evGo = new CountDownLatch(1);
        final AtomicReference<Throwable> evErrA = new AtomicReference<Throwable>();
        final AtomicReference<Throwable> evErrB = new AtomicReference<Throwable>();
        Thread eA = new Thread(new Runnable() {
            public void run() {
                evReady.countDown();
                try {
                    evGo.await(5, TimeUnit.SECONDS);
                    RoadGraphSource.EdgeMatch[] first = new RoadGraphSource.EdgeMatch[7];
                    for (int round = 0; round < 10; round++) {
                        for (int i = 0; i < 7; i++) {
                            RoadGraphSource.EdgeMatch m = evA.snap(parcelPose7(i), 35.0, 45.0);
                            if (m == null || !("도로" + i).equals(m.roadName) || evA.recordLinkId(m) != 0x800100 + i * 16) {
                                throw new AssertionError("evA snap mismatch at " + i);
                            }
                            if (first[i] == null) first[i] = m;
                            else if (first[i].edgeId != m.edgeId) throw new AssertionError("evA edgeId drifted at " + i);
                            RoadGraphSource.EdgeMatch back = evA.edgeStart(first[i].edgeId);
                            if (back == null || !("도로" + i).equals(back.roadName) || evA.recordLinkId(back) != 0x800100 + i * 16) {
                                throw new AssertionError("evA edgeStart mismatch at " + i);
                            }
                        }
                    }
                } catch (Throwable t) { evErrA.set(t); }
            }
        }, "haf-evict-a");
        Thread eB = new Thread(new Runnable() {
            public void run() {
                evReady.countDown();
                try {
                    evGo.await(5, TimeUnit.SECONDS);
                    RoadGraphSource.EdgeMatch[] first = new RoadGraphSource.EdgeMatch[7];
                    for (int round = 0; round < 10; round++) {
                        for (int i = 6; i >= 0; i--) {
                            RoadGraphSource.EdgeMatch m = evB.snap(parcelPose7(i), 35.0, 45.0);
                            if (m == null || !("도로" + i).equals(m.roadName) || evB.recordLinkId(m) != 0x800100 + i * 16) {
                                throw new AssertionError("evB snap mismatch at " + i);
                            }
                            if (first[i] == null) first[i] = m;
                            else if (first[i].edgeId != m.edgeId) throw new AssertionError("evB edgeId drifted at " + i);
                            RoadGraphSource.EdgeMatch back = evB.edgeStart(first[i].edgeId);
                            if (back == null || !("도로" + i).equals(back.roadName) || evB.recordLinkId(back) != 0x800100 + i * 16) {
                                throw new AssertionError("evB edgeStart mismatch at " + i);
                            }
                        }
                    }
                } catch (Throwable t) { evErrB.set(t); }
            }
        }, "haf-evict-b");
        eA.start(); eB.start();
        check(evReady.await(5, TimeUnit.SECONDS), "both eviction threads ready");
        evGo.countDown();
        eA.join(10000L); eB.join(10000L);
        check(evErrA.get() == null && evErrB.get() == null,
                "concurrent eviction + reload keeps ids right: A=" + evErrA.get() + " B=" + evErrB.get());
        evB.close();
        evA.close();
    }

    private static void writeRgLaneFixture(File dir) throws Exception {
        // Construct RGFrame buffer appended right after sec from buildSection1:
        // BaseAttHeader (6B): [2..3]=0x2000 (DirInfo), [4..5]=3 (dirBase = rgBase + 6)
        // DirInfo (4B, ver32): baseLanes=4 (4<<7), left=2 (2<<3), right=2 (2), recCnt=4 (4<<12) => 0x4212
        // 4 stDirRecords (10B each since verW1 > 0x9f62):
        //   r0: w0=0x02000000 | (135<<12) | 0x400 (lane0 -90), w1=0, rgCode=2
        //   r1: w0=0x02000000 | (0<<12)   | 0x380 (lanes1..3 0), w1=0, rgCode=1
        //   r2: w0=0x02000000 | (45<<12)  | 0x080 (lane3 +90), w1=0, rgCode=3
        //   r3: w0=0x02000000 | (0<<12)   | 0x400 (bus-only on lane0, MUST be ignored), w1=0, rgCode=0x1011
        int minLon = (int) HafMapReader.toHafUnit(126.90);
        int minLat = (int) HafMapReader.toHafUnit(37.40);
        int maxLon = (int) HafMapReader.toHafUnit(127.00);
        int maxLat = (int) HafMapReader.toHafUnit(37.60);
        int cx2 = maxLon - minLon;
        int cy2 = maxLat - minLat;

        Charset utf16 = Charset.forName("UTF-16LE");
        byte[] gnb = "강남대로".getBytes(utf16);
        byte[] thb = "테헤란로".getBytes(utf16);
        ByteArrayOutputStream strBos = new ByteArrayOutputStream();
        strBos.write(gnb.length); strBos.write(0x02); strBos.write(gnb);
        int tOff = strBos.size();
        strBos.write(thb.length); strBos.write(0x02); strBos.write(thb);
        byte[] strTable = strBos.toByteArray();

        // MultiLinks with stride=14 (10B + fwdGuideOff(2) + bwdGuideOff(2)):
        byte[] m0 = buildMultiLinkWithGuide(0, new int[][]{
                {10, 20, 1, 1, 1500, 300, 1500, 1500, 0, 0xffff},
                {20, 30, 1, 1, 1500, 1500, 1500, 2700, 0xffff, 0xffff},
        });
        byte[] m1 = buildMultiLinkWithGuide(tOff >> 1, new int[][]{
                {20, 40, 0, 1, 1500, 1500, 2500, 1500, 0xffff, 0xffff},
        });
        byte[] m2 = buildMultiLinkWithGuide(-1, new int[][]{
                {20, 50, 0, 1, 1500, 1500, 500, 1500, 0xffff, 0xffff},
        });

        int rfOff = 0x2c;
        int rfHdrLen = 4 + 5 * 6;
        int b4Off = rfHdrLen;
        int strBaseOff = rfOff + b4Off + 2 + m0.length + m1.length + m2.length;
        if ((strBaseOff & 1) != 0) strBaseOff++;
        int rgBaseOff = strBaseOff + strTable.length;
        if ((rgBaseOff & 1) != 0) rgBaseOff++;

        byte[] rgFrame = new byte[6 + 4 + 4 * 10];
        ByteBuffer rb = ByteBuffer.wrap(rgFrame).order(ByteOrder.LITTLE_ENDIAN);
        rb.putShort(2, (short) 0x2000); // DirInfo present
        rb.putShort(4, (short) 3);      // dirBase = rgBase + 6
        rb.putInt(6, 0x4212);           // 4 lanes, left=2, right=2, 4 dir records
        int p = 10;
        rb.putInt(p, 0x02000000 | (135 << 12) | 0x400); rb.putInt(p + 4, 0); rb.putShort(p + 8, (short) 2); p += 10;
        rb.putInt(p, 0x02000000 | (0 << 12)   | 0x380); rb.putInt(p + 4, 0); rb.putShort(p + 8, (short) 1); p += 10;
        rb.putInt(p, 0x02000000 | (45 << 12)  | 0x080); rb.putInt(p + 4, 0); rb.putShort(p + 8, (short) 3); p += 10;
        rb.putInt(p, 0x02000000 | (0 << 12)   | 0x400); rb.putInt(p + 4, 0); rb.putShort(p + 8, (short) 0x1011);

        byte[] sec = new byte[rgBaseOff + rgFrame.length];
        ByteBuffer bb = ByteBuffer.wrap(sec).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(0x00, 0x1f00); // includes bit 9 (0x200) -> rgPtr at 0x14, nameBase at 0x1c
        bb.putInt(0x04, (rfOff >> 1) << 24);
        bb.putInt(0x14, rgBaseOff >> 1);
        bb.putInt(0x1c, strBaseOff >> 1);
        bb.putInt(rfOff, 0x0000d400);
        for (int bi = 0; bi < 4; bi++) {
            bb.putInt(rfOff + 4 + bi * 6, -1);
            bb.putShort(rfOff + 4 + bi * 6 + 4, (short) 0);
        }
        bb.putInt(rfOff + 4 + 4 * 6, b4Off >> 1);
        bb.putShort(rfOff + 4 + 4 * 6 + 4, (short) 3);
        bb.putShort(rfOff + b4Off, (short) 0);
        bb.position(rfOff + b4Off + 2);
        bb.put(m0); bb.put(m1); bb.put(m2);
        bb.position(strBaseOff); bb.put(strTable);
        bb.position(rgBaseOff); bb.put(rgFrame);

        int idxOff = 0x400, t0Off = 0x20, t1Off = 0x30, idxLen = 0x50, t2Off = 0x500, secOff = 0x600;
        byte[] vol0 = new byte[secOff + sec.length + 16];
        ByteBuffer v0 = ByteBuffer.wrap(vol0).order(ByteOrder.LITTLE_ENDIAN);
        v0.put("FORMAT_VERSION_04.11.00\0".getBytes("US-ASCII"));
        v0.position(0x40); v0.put("DATA_VERSION_2026.07.23.00\0".getBytes("US-ASCII"));
        v0.putInt(0x80, minLon); v0.putInt(0x84, minLat); v0.putInt(0x88, maxLon); v0.putInt(0x8c, maxLat);
        v0.putShort(0xa2, (short) 0);
        v0.putInt(0x200, idxOff >> 2);
        v0.putShort(0x204, (short) (idxLen >> 1));
        v0.putShort(idxOff + 4, (short) 4); v0.putShort(idxOff + 6, (short) 3); v0.putShort(idxOff + 8, (short) 1);
        v0.putShort(idxOff + 0x0c, (short) (7 << 11));
        v0.putShort(idxOff + 0x1a, (short) 3000); v0.putShort(idxOff + 0x1c, (short) 3000);
        v0.putShort(idxOff + 0x1e, (short) (t0Off >> 1));
        v0.putShort(idxOff + t0Off + 2, (short) (t1Off >> 1)); v0.putShort(idxOff + t0Off + 6, (short) 8);
        v0.putShort(idxOff + t1Off, (short) (t2Off >> 2)); v0.putShort(idxOff + t1Off + 4, (short) (32 >> 1));
        v0.putShort(t2Off, (short) (1 << 1)); v0.putInt(t2Off + 4, secOff >> 2); v0.putInt(t2Off + 8, sec.length);
        v0.position(secOff); v0.put(sec);

        File kor = new File(dir, "DATA/NATION/KOR");
        kor.mkdirs();
        writeFile(new File(kor, "MapDataVersion.bin"), "KOR.RG.TEST\n".getBytes("US-ASCII"));
        writeFile(new File(kor, "VIT_KOR_LE_3D.hafp"), vol0);
    }

    private static byte[] buildMultiLinkWithGuide(int nameHwOff, int[][] subs) {
        int hdrBytes = 18;
        int stride = 14; // sW0, sW1, sW2, sNode, eNode, fwdGuideOff, bwdGuideOff
        int scnt = subs.length;
        int ptsBytes = scnt * 12;
        int totalBytes = hdrBytes + scnt * stride + ptsBytes;
        ByteBuffer b = ByteBuffer.allocate(totalBytes).order(ByteOrder.LITTLE_ENDIAN);
        int d = 9 | ((scnt & 0xff) << 6) | ((totalBytes >> 1) << 14);
        b.putShort(0, (short) (d & 0xffff));
        b.putShort(2, (short) ((d >>> 16) & 0x3fff));
        b.putShort(8, (short) (nameHwOff < 0 ? 0x0600 : 0x0400));
        if (nameHwOff >= 0) b.putShort(16, (short) nameHwOff);
        int subBase = hdrBytes;
        int ptsCursor = hdrBytes + scnt * stride;
        for (int i = 0; i < scnt; i++) {
            int sp = subBase + i * stride;
            b.putShort(sp, (short) ((4 << 12) | 2));
            b.putShort(sp + 2, (short) ((subs[i][2] << 14) | ((subs[i][3] & 0xf) << 4)));
            b.putShort(sp + 4, (short) (ptsCursor - sp));
            b.putShort(sp + 6, (short) subs[i][0]);
            b.putShort(sp + 8, (short) subs[i][1]);
            b.putShort(sp + 10, (short) subs[i][8]);
            b.putShort(sp + 12, (short) subs[i][9]);
            b.putShort(ptsCursor, (short) subs[i][4]);
            b.putShort(ptsCursor + 2, (short) subs[i][5]);
            b.putShort(ptsCursor + 6, (short) subs[i][6]);
            b.putShort(ptsCursor + 8, (short) subs[i][7]);
            ptsCursor += 12;
        }
        return b.array();
    }

    private static void writeAsymmetricNyFixture(File dir) throws Exception {
        int minLon = (int) HafMapReader.toHafUnit(126.90);
        int minLat = (int) HafMapReader.toHafUnit(37.40);
        int maxLon = (int) HafMapReader.toHafUnit(127.00);
        int maxLat = (int) HafMapReader.toHafUnit(37.55);

        byte[] secEmpty = new byte[0x40];
        ByteBuffer eb = ByteBuffer.wrap(secEmpty).order(ByteOrder.LITTLE_ENDIAN);
        eb.putInt(0x00, 0x1e00);
        eb.putInt(0x04, (0x24 >> 1) << 24);
        eb.putInt(0x14, 0x24 >> 1);
        eb.putInt(0x24, 0x0000d400);
        for (int bi = 0; bi < 4; bi++) eb.putInt(0x24 + 4 + bi * 6, -1);

        byte[] mNorth = buildMultiLink(-1, new int[][]{{1, 2, 1, 1, 1500, 0, 1500, 1000}});
        int rfOff = 0x2c, rfHdrLen = 4 + 5 * 6, b4Off = rfHdrLen;
        byte[] secRoad = new byte[rfOff + b4Off + 2 + mNorth.length + 16];
        ByteBuffer rb = ByteBuffer.wrap(secRoad).order(ByteOrder.LITTLE_ENDIAN);
        rb.putInt(0x00, 0x1e00);
        rb.putInt(0x04, (rfOff >> 1) << 24);
        rb.putInt(0x14, (secRoad.length - 8) >> 1);
        rb.putInt(rfOff, 0x0000d400);
        for (int bi = 0; bi < 4; bi++) rb.putInt(rfOff + 4 + bi * 6, -1);
        rb.putInt(rfOff + 4 + 4 * 6, b4Off >> 1);
        rb.putShort(rfOff + 4 + 4 * 6 + 4, (short) 1);
        rb.putShort(rfOff + b4Off, (short) 0);
        rb.position(rfOff + b4Off + 2);
        rb.put(mNorth);

        int idxOff = 0x400, t0Off = 0x20, t1Off = 0x30, idxLen = 0x50;
        int t2EmptyOff = 0x500, t2RoadOff = 0x540, secEmptyOff = 0x600;
        int secRoadOff = (secEmptyOff + secEmpty.length + 15) & ~3;
        byte[] vol0 = new byte[secRoadOff + secRoad.length + 16];
        ByteBuffer v0 = ByteBuffer.wrap(vol0).order(ByteOrder.LITTLE_ENDIAN);
        v0.put("FORMAT_VERSION_04.11.00\0".getBytes("US-ASCII"));
        v0.position(0x40); v0.put("DATA_VERSION_2026.07.23.00\0".getBytes("US-ASCII"));
        v0.putInt(0x80, minLon); v0.putInt(0x84, minLat); v0.putInt(0x88, maxLon); v0.putInt(0x8c, maxLat);
        v0.putShort(0xa2, (short) 0);
        v0.putInt(0x200, idxOff >> 2);
        v0.putShort(0x204, (short) (idxLen >> 1));
        v0.putShort(idxOff + 4, (short) 4); v0.putShort(idxOff + 6, (short) 3); v0.putShort(idxOff + 8, (short) 1);
        v0.putShort(idxOff + 0x0c, (short) (7 << 11));
        v0.put(idxOff + 0x0e, (byte) 0); // nx0=1
        v0.put(idxOff + 0x0f, (byte) 0); // ny0=1
        v0.put(idxOff + 0x10, (byte) 0); // nx1=1
        v0.put(idxOff + 0x11, (byte) 2); // ny1=3 (asymmetric vs ny0=1)
        v0.put(idxOff + 0x12, (byte) 0); // nx2=1
        v0.put(idxOff + 0x13, (byte) 0); // ny2=1
        v0.putShort(idxOff + 0x1a, (short) 3000); v0.putShort(idxOff + 0x1c, (short) 3000);
        v0.putShort(idxOff + 0x1e, (short) (t0Off >> 1));
        v0.putShort(idxOff + t0Off + 2, (short) (t1Off >> 1)); v0.putShort(idxOff + t0Off + 6, (short) 8);
        // iy1=0,1 -> empty parcel; iy1=2 -> road parcel
        v0.putShort(idxOff + t1Off, (short) (t2EmptyOff >> 2)); v0.putShort(idxOff + t1Off + 4, (short) (32 >> 1));
        v0.putShort(idxOff + t1Off + 6, (short) (t2EmptyOff >> 2)); v0.putShort(idxOff + t1Off + 10, (short) (32 >> 1));
        v0.putShort(idxOff + t1Off + 12, (short) (t2RoadOff >> 2)); v0.putShort(idxOff + t1Off + 16, (short) (32 >> 1));

        v0.putShort(t2EmptyOff, (short) (1 << 1)); v0.putInt(t2EmptyOff + 4, secEmptyOff >> 2); v0.putInt(t2EmptyOff + 8, secEmpty.length);
        v0.putShort(t2RoadOff, (short) (1 << 1)); v0.putInt(t2RoadOff + 4, secRoadOff >> 2); v0.putInt(t2RoadOff + 8, secRoad.length);
        v0.position(secEmptyOff); v0.put(secEmpty);
        v0.position(secRoadOff); v0.put(secRoad);

        File kor = new File(dir, "DATA/NATION/KOR");
        kor.mkdirs();
        writeFile(new File(kor, "MapDataVersion.bin"), "KOR.NY.TEST\n".getBytes("US-ASCII"));
        writeFile(new File(kor, "VIT_KOR_LE_3D.hafp"), vol0);
    }
}
