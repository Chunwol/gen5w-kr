import java.io.ByteArrayOutputStream;
import java.util.List;
import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.GuidanceParser;
import kr.gen5w.hud.GuidanceSession;
import kr.gen5w.hud.Iap2WireLaneParser;
import kr.gen5w.hud.LaneFrame;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.probe.Item;

public final class Iap2WireLaneParserTest {
    static int passed;

    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    static byte[] tlv16(int id, int val) {
        return new byte[]{0, 6, (byte) (id >> 8), (byte) id, (byte) (val >> 8), (byte) val};
    }

    static byte[] tlv8(int id, int val) {
        return new byte[]{0, 5, (byte) (id >> 8), (byte) id, (byte) val};
    }

    static byte[] group(int id, byte[]... children) {
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        for (byte[] c : children) inner.write(c, 0, c.length);
        byte[] body = inner.toByteArray();
        int total = 4 + body.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(total);
        out.write((total >> 8) & 0xff);
        out.write(total & 0xff);
        out.write((id >> 8) & 0xff);
        out.write(id & 0xff);
        out.write(body, 0, body.length);
        return out.toByteArray();
    }

    static byte[] msg(int msgId, byte[]... params) {
        ByteArrayOutputStream inner = new ByteArrayOutputStream();
        for (byte[] p : params) inner.write(p, 0, p.length);
        byte[] body = inner.toByteArray();
        int total = 6 + body.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(total);
        out.write(0x40);
        out.write(0x40);
        out.write((total >> 8) & 0xff);
        out.write(total & 0xff);
        out.write((msgId >> 8) & 0xff);
        out.write(msgId & 0xff);
        out.write(body, 0, body.length);
        return out.toByteArray();
    }

    static final class Sink implements GuidanceSession.LaneSink {
        byte[] turns, lanes;
        public boolean turns(byte[] f) { turns = f.clone(); return true; }
        public boolean lanes(byte[] f) { lanes = f.clone(); return true; }
    }

    public static void main(String[] args) {
        // 1. Multi-lane message with negative angles (-90 = 0xffa6), multi-angle repeat, and highlight.
        byte[] lane0 = group(2, tlv16(0, 0), tlv8(1, 0), tlv16(2, -90 & 0xffff), tlv16(2, 0));
        byte[] lane1 = group(2, tlv16(0, 1), tlv8(1, 2), tlv16(2, 0), tlv16(2, 90), tlv16(3, 0));
        byte[] textParam = new byte[]{0, 6, 0, 3, 'H', 0}; // optional InstructionText ignored safely
        byte[] frame = msg(0x5204, tlv16(0, 1), tlv16(0, 2), tlv16(1, 7), lane0, lane1, textParam);

        List<Item> fields = Iap2WireLaneParser.parse(frame);
        check("parses multi-component 0x5204 lane message", fields != null && fields.size() == 3);
        List<Item> selected = GuidanceParser.forComponent(fields, 2);
        GuidanceParser.Lanes parsed = GuidanceParser.lanes(selected);
        check("GuidanceParser decodes 0x5204 items cleanly",
                parsed != null && parsed.component == 2 && parsed.index == 7 && parsed.lanes.size() == 2
                && parsed.lanes.get(0).angles[0] == -90 && parsed.lanes.get(1).highlights[0] == 0);

        // 2. End-to-end into GuidanceSession -> 81-byte 0xF1 cluster frame.
        Sink sink = new Sink();
        GuidanceSession session = new GuidanceSession(sink);
        Item comp = new Item(); comp.id = 0; comp.type = 5; comp.ints = new int[]{2};
        Item stState = new Item(); stState.id = 1; stState.type = 5; stState.ints = new int[]{1};
        Item stCurr = new Item(); stCurr.id = 13; stCurr.type = 5; stCurr.ints = new int[]{3};
        Item stLaneIdx = new Item(); stLaneIdx.id = 16; stLaneIdx.type = 5; stLaneIdx.ints = new int[]{7};
        Item stLaneTot = new Item(); stLaneTot.id = 17; stLaneTot.type = 5; stLaneTot.ints = new int[]{2};
        Item stLaneVis = new Item(); stLaneVis.id = 18; stLaneVis.type = 8; stLaneVis.ints = new int[]{1};
        session.message(GuidanceParser.STATUS, java.util.Arrays.asList(comp, stState, stCurr, stLaneIdx, stLaneTot, stLaneVis));
        Maneuver m = new Maneuver(); m.component = 2; m.index = 3; m.type = 3; m.afterRoad = "테헤란로";
        session.maneuver(m);
        session.message(GuidanceParser.LANES, GuidanceParser.forComponent(fields, 2));
        check("GuidanceSession emits 81-byte 0xF1 frame from wire 0x5204",
                sink.lanes != null && sink.lanes.length == 81 && sink.lanes[0] == (byte) 0xf1 && sink.lanes[1] == 2
                && (sink.lanes[3] & 0xff) == ((3 << 0) | (3 << 2))
                && (sink.lanes[4] & 0xff) == ((2 << 0) | (1 << 2)));

        // 3. Empty LaneInformation group (len=4) clears lanes cleanly.
        byte[] clearMsg = msg(0x5204, tlv16(0, 2), tlv16(1, 7), group(2));
        List<Item> clearFields = Iap2WireLaneParser.parse(clearMsg);
        check("empty LaneInformation clears via GuidanceParser", clearFields != null && GuidanceParser.lanes(clearFields) != null
                && GuidanceParser.lanes(clearFields).lanes.isEmpty());
        session.message(GuidanceParser.LANES, clearFields);
        check("session sends clear 0xF1 frame", java.util.Arrays.equals(sink.lanes, LaneFrame.clear()));

        // 4. Rejects bad sync, wrong msgId, length mismatch, missing fields, truncated TLV, invalid status.
        check("rejects null", Iap2WireLaneParser.parse(null) == null);
        check("rejects non-0x5204 msgId", Iap2WireLaneParser.parse(msg(0x5202, tlv16(0, 1), tlv16(1, 7), group(2))) == null);
        byte[] badSync = frame.clone(); badSync[0] = 0x41;
        check("rejects bad 0x4040 header", Iap2WireLaneParser.parse(badSync) == null);
        byte[] badLen = frame.clone(); badLen[3] ^= 1;
        check("rejects msgLen != array length", Iap2WireLaneParser.parse(badLen) == null);
        check("rejects missing componentId", Iap2WireLaneParser.parse(msg(0x5204, tlv16(1, 7), group(2))) == null);
        check("rejects missing laneIndex", Iap2WireLaneParser.parse(msg(0x5204, tlv16(0, 1), group(2))) == null);
        check("rejects invalid lane status 9", Iap2WireLaneParser.parse(msg(0x5204, tlv16(0, 1), tlv16(1, 7), group(2, tlv16(0, 0), tlv8(1, 9)))) == null);
        check("rejects truncated sub-TLV", Iap2WireLaneParser.parse(msg(0x5204, tlv16(0, 1), tlv16(1, 7), new byte[]{0, 7, 0, 2, 0, 6, 0})) == null);

        System.out.println("Iap2WireLaneParserTest OK (" + passed + " checks)");
    }
}
