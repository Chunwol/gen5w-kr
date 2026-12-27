import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;
import kr.gen5w.map.HafAipCameraReader;
import kr.gen5w.map.VehiclePose;

/** Synthetic-fixture tests for the TP (.hafaip) camera reader. The layout mirrors the real 02.01.07 file. */
public final class HafAipCameraReaderTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }

    static final int MIN_LON = 45000000, MIN_LAT = 12000000;
    static final int CELL = 8192;
    // One block, 2x2 parcels. Camera A is in parcel (0,0), camera B in parcel (1,0).
    static final int A_LON = MIN_LON + 4000, A_LAT = MIN_LAT + 4000;

    static void le16(ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); }
    static void le32(ByteArrayOutputStream o, int v) { le16(o, v); le16(o, v >>> 16); }

    static byte[] record(int type, int sub, int grp, int dx, int dy, int heading, int id, int speed) {
        return record(type, sub, grp, dx, dy, heading, id, speed, 0xc0);
    }

    static byte[] record(int type, int sub, int grp, int dx, int dy, int heading, int id, int speed, int b1) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(type | (sub << 5) | (grp << 7));
        o.write(b1);                       // no second point, no value skip bit 0x08 -> value present, no tail
        le16(o, dx); le16(o, dy); le16(o, heading);
        le32(o, id);
        le16(o, speed);
        o.write(0); o.write(0); o.write(0); o.write(0);   // 4-byte link tail (b1 bit 0x20 clear)
        return o.toByteArray();
    }

    static byte[] parcel(int oLon, int oLat, byte[]... recs) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        le16(o, recs.length); le16(o, 0); le32(o, oLon); le32(o, oLat); le32(o, 0);
        for (byte[] r : recs) o.write(r, 0, r.length);
        if ((o.size() & 1) != 0) o.write(0);
        return o.toByteArray();
    }

    static byte[] file(String version, byte[][] parcels) throws IOException {
        // header 0x100, block table at 0x100 (1 entry), block at 0x104: 4 entries of 8 bytes, parcels after.
        int blockOff = 0x104, dataOff = blockOff + 32;
        byte[] h = new byte[0x100];
        byte[] fmt = ("FORMAT_VERSION_" + version).getBytes("US-ASCII");
        System.arraycopy(fmt, 0, h, 0, fmt.length);
        ByteArrayOutputStream hh = new ByteArrayOutputStream();
        hh.write(h);
        byte[] hb = hh.toByteArray();
        put32(hb, 0x84, 0x100 / 4);
        put32(hb, 0x8c, 2);
        hb[0x93] = (byte) 0x20;                         // coord type 1 (WGS84)
        put32(hb, 0x94, MIN_LON); put32(hb, 0x98, MIN_LAT);
        put32(hb, 0x9c, MIN_LON + 2 * CELL); put32(hb, 0xa0, MIN_LAT + 2 * CELL);
        put16(hb, 0xa4, 1); put16(hb, 0xa6, 1); put16(hb, 0xa8, 2); put16(hb, 0xaa, 2);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(hb);
        le32(o, blockOff / 4);
        int pos = dataOff;
        ByteArrayOutputStream blk = new ByteArrayOutputStream();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (int i = 0; i < 4; i++) {
            if (i < parcels.length && parcels[i] != null) {
                le32(blk, pos / 4); le32(blk, parcels[i].length / 2);
                data.write(parcels[i]); pos += parcels[i].length;
            } else { le32(blk, -1); le32(blk, 0); }
        }
        o.write(blk.toByteArray()); o.write(data.toByteArray());
        return o.toByteArray();
    }

    static void put16(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); }
    static void put32(byte[] b, int o, int v) { put16(b, o, v); put16(b, o + 2, v >>> 16); }

    static File write(byte[] data) throws IOException {
        File f = File.createTempFile("tp-test", ".hafaip");
        f.deleteOnExit();
        FileOutputStream out = new FileOutputStream(f);
        out.write(data); out.close();
        return f;
    }

    static double lonDeg(int u) { return u / 360000.0; }
    static double latDeg(int u) { return u / 360000.0; }

    public static void main(String[] args) throws Exception {
        {
            // Car 2026-12-22 08:28: one 60 km/h camera on each branch of a -5/+9 degree split, 11 m apart.
            HafAipCameraReader.Camera left = new HafAipCameraReader.Camera(0, 0, 324, 60, 20, 0, 0, 23400, false);
            HafAipCameraReader.Camera right = new HafAipCameraReader.Camera(0, 0, 344, 60, 20, 0, 0, 23401, false);
            HafAipCameraReader.Camera other = new HafAipCameraReader.Camera(0, 0, 344, 50, 20, 0, 0, 9, false);
            java.util.List<HafAipCameraReader.Forked> both = new java.util.ArrayList<HafAipCameraReader.Forked>();
            both.add(new HafAipCameraReader.Forked(left, 391, new long[]{7, 1912, 0, 2}, 0));
            both.add(new HafAipCameraReader.Forked(right, 380, new long[]{7, 1912, 1, 2}, 0));
            HafAipCameraReader.Forked f = HafAipCameraReader.sameOnEveryBranch(both);
            check("the same warning on both branches of a fork is shown", f != null && f.camera.id == 23401 && f.distM == 380);
            java.util.List<HafAipCameraReader.Forked> one = new java.util.ArrayList<HafAipCameraReader.Forked>();
            one.add(new HafAipCameraReader.Forked(right, 380, new long[]{7, 1912, 1, 2}, 0));
            check("a camera on only one branch is not shown", HafAipCameraReader.sameOnEveryBranch(one) == null);
            java.util.List<HafAipCameraReader.Forked> diff = new java.util.ArrayList<HafAipCameraReader.Forked>();
            diff.add(new HafAipCameraReader.Forked(right, 380, new long[]{7, 1912, 1, 2}, 0));
            diff.add(new HafAipCameraReader.Forked(other, 385, new long[]{7, 1912, 0, 2}, 0));
            check("a different limit on the other branch is not the same warning", HafAipCameraReader.sameOnEveryBranch(diff) == null);
            java.util.List<HafAipCameraReader.Forked> far = new java.util.ArrayList<HafAipCameraReader.Forked>();
            far.add(new HafAipCameraReader.Forked(right, 380, new long[]{7, 1912, 1, 2}, 0));
            far.add(new HafAipCameraReader.Forked(left, 380 + HafAipCameraReader.FORK_SAME_WARNING_M + 1, new long[]{7, 1912, 0, 2}, 0));
            check("cameras too far apart along the branches are not one warning", HafAipCameraReader.sameOnEveryBranch(far) == null);
            java.util.List<HafAipCameraReader.Forked> nodes = new java.util.ArrayList<HafAipCameraReader.Forked>();
            nodes.add(new HafAipCameraReader.Forked(right, 380, new long[]{7, 1912, 1, 2}, 0));
            nodes.add(new HafAipCameraReader.Forked(left, 391, new long[]{7, 1155, 0, 2}, 0));
            check("branches of different forks do not pair", HafAipCameraReader.sameOnEveryBranch(nodes) == null);
        }
        byte[] camA = record(1, 0, 0, 4000, 4000, 90, 111, 80);            // fixed camera heading east, 80 km/h
        put32(camA, camA.length - 4, 0x801234);                            // the road the camera belongs to
        byte[] junc = record(0, 0, 0, 4100, 4100, 90, 222, 0);             // type 0 junction cluster, never reported
        byte[] camB = record(3, 0, 0, 100, 100, 270, 333, 50, 0xc2); // rear camera flag              // heading west, other parcel
        byte[] data = file("02.01.07", new byte[][] { parcel(MIN_LON, MIN_LAT, camA, junc), parcel(MIN_LON + CELL, MIN_LAT, camB), null, null });
        File f = write(data);
        HafAipCameraReader r = HafAipCameraReader.openFile(f);
        check("valid file opens", r.isAvailable() && "ok".equals(r.getStatus()));

        List<HafAipCameraReader.Camera> near = r.camerasNear(lonDeg(A_LON), latDeg(A_LAT), 50);
        check("camera decoded with speed, heading, type and id",
                near.size() == 2 && find(near, 111) != null && find(near, 111).speedKmh == 80
                && find(near, 111).headingDeg == 90 && find(near, 111).type == 1 && find(near, 111).sub == 0);
        check("TP b1 bit 1 = rear camera", find(r.camerasNear(lonDeg(MIN_LON + CELL + 100), latDeg(MIN_LAT + 100), 30), 333).rear);
        check("record tail = link id, 0 when empty", find(near, 111).linkId == 0x801234 && find(near, 222).linkId == 0);
        check("b1 0xc0 = not a rear camera", !find(near, 111).rear);
        check("junction cluster is stored but not reportable", find(near, 222) != null && !find(near, 222).isReportable());

        // 100 m west of camera A driving east: camera is ahead at about 100 m.
        double lonWest = lonDeg(A_LON) - 100.0 / (111320.0 * Math.cos(Math.toRadians(latDeg(A_LAT))));
        HafAipCameraReader.Ahead ahead = r.nearestAhead(new VehiclePose(latDeg(A_LAT), lonWest, 90f, 20f, 5f, 0L), 300, 30, 45);
        check("camera ahead is found with distance near 100 m", ahead != null && ahead.camera.id == 111 && Math.abs(ahead.distM - 100) < 3);
        HafAipCameraReader.Ahead notJunction = r.nearestAhead(new VehiclePose(latDeg(A_LAT + 100), lonDeg(A_LON), 90f, 20f, 5f, 0L), 40, 90, 180);
        check("junction cluster is never returned as a camera", notJunction == null || notJunction.camera.id != 222);

        double lonEast = lonDeg(A_LON) + 100.0 / (111320.0 * Math.cos(Math.toRadians(latDeg(A_LAT))));
        check("camera behind the vehicle is ignored",
                r.nearestAhead(new VehiclePose(latDeg(A_LAT), lonEast, 90f, 20f, 5f, 0L), 300, 30, 45) == null);
        double nearAfter = lonDeg(A_LON) + 13.0 / (111320.0 * Math.cos(Math.toRadians(latDeg(A_LAT))));
        check("camera 13 m behind cannot start or reassert a warning",
                r.nearestAhead(new VehiclePose(latDeg(A_LAT), nearAfter, 90f, 20f, 5f, 0L), 300, 30, 45) == null);
        double nearBefore = lonDeg(A_LON) - 13.0 / (111320.0 * Math.cos(Math.toRadians(latDeg(A_LAT))));
        HafAipCameraReader.Ahead stillAhead =
                r.nearestAhead(new VehiclePose(latDeg(A_LAT), nearBefore, 90f, 20f, 5f, 0L), 300, 30, 45);
        check("camera 13 m ahead remains eligible", stillAhead != null && stillAhead.camera.id == 111);
        check("opposite-direction vehicle ignores a camera that faces the other way",
                r.nearestAhead(new VehiclePose(latDeg(A_LAT), lonEast, 270f, 20f, 5f, 0L), 300, 30, 45) == null);
        check("range limit is applied",
                r.nearestAhead(new VehiclePose(latDeg(A_LAT), lonWest, 90f, 20f, 5f, 0L), 50, 30, 45) == null);
        check("pose without bearing returns nothing",
                r.nearestAhead(new VehiclePose(latDeg(A_LAT), lonWest, Float.NaN, 20f, 5f, 0L), 300, 30, 45) == null);
        check("camera in the neighbouring parcel is found",
                find(r.camerasNear(lonDeg(MIN_LON + CELL + 100), latDeg(MIN_LAT + 100), 30), 333) != null);
        check("empty parcels return nothing", r.camerasNear(lonDeg(MIN_LON + 100), latDeg(MIN_LAT + CELL + 100), 30).isEmpty());
        check("outside the file bounds returns nothing", r.camerasNear(10.0, 10.0, 100).isEmpty());
        check("huge radius is refused", r.camerasNear(lonDeg(A_LON), latDeg(A_LAT), 200000).isEmpty());
        r.close();

        check("other version fails closed", !HafAipCameraReader.openFile(write(file("02.01.08", new byte[][] { null, null, null, null }))).isAvailable());
        File nt = write(file("02.01.02", new byte[][] { parcel(MIN_LON, MIN_LAT, record(4, 0, 1, 4000, 4000, 90, 444, 0, 0xc2)), null, null, null }));
        HafAipCameraReader ntr = HafAipCameraReader.openFile(nt, HafAipCameraReader.NOTICE_VERSION);
        HafAipCameraReader.Camera school = ntr.isAvailable() ? find(ntr.camerasNear(lonDeg(A_LON), latDeg(A_LAT), 20), 444) : null;
        check("notice layer (02.01.02) opens with its version and decodes grp 1 type 4",
                school != null && school.grp == 1 && school.type == 4 && school.sub == 0 && school.headingDeg == 90);
        check("bit 1 is not a rear flag in the 02.01.02 notice layer", school != null && !school.rear);
        ntr.close();
        check("notice layer is refused by the TP version gate", !HafAipCameraReader.openFile(nt).isAvailable());
        check("TP layer is refused by the notice version gate", !HafAipCameraReader.openFile(f, HafAipCameraReader.NOTICE_VERSION).isAvailable());
        check("unparseable version fails closed", !HafAipCameraReader.openFile(write(file("xx.yy", new byte[][] { null, null, null, null }))).isAvailable());
        byte[] bessel = file("02.01.07", new byte[][] { null, null, null, null }); bessel[0x93] = 0;
        check("bessel coordinate type fails closed", !HafAipCameraReader.openFile(write(bessel)).isAvailable());
        byte[] shortFile = new byte[0x80];
        check("short file fails closed", !HafAipCameraReader.openFile(write(shortFile)).isAvailable());
        byte[] badGrid = file("02.01.07", new byte[][] { null, null, null, null }); put16(badGrid, 0xa8, 0);
        check("zero grid fails closed", !HafAipCameraReader.openFile(write(badGrid)).isAvailable());
        byte[] badTable = file("02.01.07", new byte[][] { null, null, null, null }); put32(badTable, 0x84, 0x7fffffff);
        check("table beyond the file fails closed", !HafAipCameraReader.openFile(write(badTable)).isAvailable());
        check("missing file reports absent", "absent".equals(HafAipCameraReader.open(new File("/nonexistent-dir-xyz")).getStatus()));

        // Corrupt parcel: record count larger than the parcel bytes -> no records, no exception.
        byte[] corrupt = parcel(MIN_LON, MIN_LAT, camA); put16(corrupt, 0, 500);
        HafAipCameraReader c = HafAipCameraReader.openFile(write(file("02.01.07", new byte[][] { corrupt, null, null, null })));
        check("record count beyond the parcel yields nothing", c.isAvailable() && c.camerasNear(lonDeg(A_LON), latDeg(A_LAT), 50).isEmpty());
        c.close();

        if (failures != 0) { System.out.println("== HafAipCameraReader: " + failures + " failed"); System.exit(1); }
        System.out.println("== HafAipCameraReader: all passed");
    }

    static HafAipCameraReader.Camera find(List<HafAipCameraReader.Camera> l, int id) {
        for (HafAipCameraReader.Camera c : l) if (c.id == id) return c;
        return null;
    }
}
