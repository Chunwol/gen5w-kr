import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import kr.gen5w.map.HafAdasSpeedReader;
import kr.gen5w.map.VehiclePose;

/** Synthetic-fixture tests for the ADAS posted-limit reader. Layout mirrors the real 01.07.03 file. */
public final class HafAdasSpeedReaderTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }

    static final int MIN_LON = 127 * 360000, MIN_LAT = (int) (37.5 * 360000);
    static final int CELL_LON = 11250, CELL_LAT = 7500;

    static void le16(ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); }
    static void le32(ByteArrayOutputStream o, int v) { le16(o, v); le16(o, v >>> 16); }

    /** One straight road record from (x1,y1) to (x2,y2) in parcel units, in that travel order. */
    static final class Road {
        final int limitRaw, x1, y1, x2, y2;
        Road(int limitRaw, int x1, int y1, int x2, int y2) { this.limitRaw = limitRaw; this.x1 = x1; this.y1 = y1; this.x2 = x2; this.y2 = y2; }
    }

    static byte[] parcel(int pflags, Road... roads) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        le32(o, roads.length << 14); le32(o, MIN_LON); le32(o, MIN_LAT);
        o.write(pflags); o.write(0); le32(o, 18);
        int recSize = pflags == 0x17 ? 28 : 26;
        int shapeStart = roads.length * recSize;          // bytes after recStart
        for (int i = 0; i < roads.length; i++) {
            le32(o, 1000 + i);
            le32(o, (2 << 1) | 1);                        // two shape points, forward flag
            le16(o, roads[i].limitRaw);
            le32(o, (shapeStart + i * 20) / 2);           // data offset in 2-byte units
            le32(o, 0); le16(o, 0); le32(o, -1); le16(o, 0);
            if (pflags == 0x17) le16(o, 0xffff);
        }
        for (Road r : roads) {
            le16(o, r.x1); le16(o, r.y1); le32(o, 0); le16(o, 0);
            le16(o, r.x2); le16(o, r.y2); le32(o, 0); le16(o, 0);
        }
        return o.toByteArray();
    }

    static File file(String version, int b82, int b83, byte[] parcel) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] h = new byte[0x100];
        byte[] v = ("FORMAT_VERSION_" + version).getBytes("US-ASCII");
        System.arraycopy(v, 0, h, 0, v.length);
        int table = 0x100;
        put32(h, 0x84, table / 4);
        h[0x92] = (byte) b82; h[0x93] = (byte) b83;
        put32(h, 0x94, MIN_LON); put32(h, 0x98, MIN_LAT);
        put32(h, 0x9c, MIN_LON + CELL_LON); put32(h, 0xa0, MIN_LAT + CELL_LAT);
        put16(h, 0xa4, 1); put16(h, 0xa6, 1); put16(h, 0xa8, 1); put16(h, 0xaa, 1);
        o.write(h, 0, h.length);
        le32(o, (0x100 + 4) / 4);                         // block 0 -> parcel table right after
        int dataOff = 0x100 + 4 + 8;
        le32(o, dataOff / 4); le32(o, (parcel.length + 1) / 2);
        o.write(parcel, 0, parcel.length);
        if ((parcel.length & 1) != 0) o.write(0);
        File f = File.createTempFile("adas", ".hafaip");
        f.deleteOnExit();
        FileOutputStream out = new FileOutputStream(f);
        try { out.write(o.toByteArray()); } finally { out.close(); }
        return f;
    }

    static void put16(byte[] b, int o, int v) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); }
    static void put32(byte[] b, int o, int v) { put16(b, o, v); put16(b, o + 2, v >>> 16); }

    static VehiclePose at(int x, int y, float heading) {
        return new VehiclePose((MIN_LAT + y) / 360000.0, (MIN_LON + x) / 360000.0, heading, 12f, 5f, 0L);
    }

    public static void main(String[] args) throws Exception {
        byte[] p = parcel(0x07,
                new Road(50, 1000, 3000, 3000, 3000),     // eastbound 50
                new Road(60, 3000, 3000, 1000, 3000),     // westbound 60 on the same line
                new Road(30, 4000, 3020, 6000, 3020),     // two parallel eastbound roads 6 m apart
                new Road(40, 4000, 3040, 6000, 3040),
                new Road(20, 8000, 3000, 9000, 3000));    // value without established meaning
        HafAdasSpeedReader r = HafAdasSpeedReader.openFile(file("01.07.03", 0x08, 0x37, p));
        check("verified layout opens", r.isAvailable());
        HafAdasSpeedReader.Limit east = r.limitAt(at(2000, 3010, 90f));
        check("eastbound vehicle reads its own direction (50)", east.limitKmh == 50);
        check("westbound vehicle reads the reverse record (60)", r.limitAt(at(2000, 2995, 270f)).limitKmh == 60);
        check("crossing heading matches no road", "no_road".equals(r.limitAt(at(2000, 3000, 0f)).reason));
        check("off the road beyond 15 m matches nothing", !r.limitAt(at(2000, 3100, 90f)).known());
        HafAdasSpeedReader.Limit between = r.limitAt(at(5000, 3030, 90f));
        check("two close roads with different limits stay blank", !between.known() && "ambiguous".equals(between.reason));
        check("unestablished value 20 is never reported", "value=20".equals(r.limitAt(at(8500, 3000, 90f)).reason));
        check("pose without bearing is refused", !r.limitAt(new VehiclePose((MIN_LAT + 3000) / 360000.0,
                (MIN_LON + 2000) / 360000.0, Float.NaN, 12f, 5f, 0L)).known());
        r.close();

        HafAdasSpeedReader wide = HafAdasSpeedReader.openFile(file("01.07.03", 0x08, 0x37,
                parcel(0x17, new Road(80, 1000, 3000, 3000, 3000))));
        check("parcel with trailing link-match info decodes (80)", wide.limitAt(at(2000, 3000, 90f)).limitKmh == 80);
        wide.close();

        check("other format version fails closed",
                !HafAdasSpeedReader.openFile(file("01.07.04", 0x08, 0x37, p)).isAvailable());
        check("other option flags fail closed",
                !HafAdasSpeedReader.openFile(file("01.07.03", 0x0c, 0x37, p)).isAvailable());
        HafAdasSpeedReader odd = HafAdasSpeedReader.openFile(file("01.07.03", 0x08, 0x37,
                parcel(0x05, new Road(50, 1000, 3000, 3000, 3000))));
        check("unverified parcel layout yields no records", !odd.limitAt(at(2000, 3000, 90f)).known());
        odd.close();
        check("missing file reports absent", "absent".equals(HafAdasSpeedReader.open(new File("/nonexistent-g5w")).getStatus()));

        if (failures > 0) { System.out.println("== HafAdasSpeedReader: " + failures + " failed"); System.exit(1); }
        System.out.println("== HafAdasSpeedReader: all passed");
    }
}
