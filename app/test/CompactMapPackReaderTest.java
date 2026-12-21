import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import kr.gen5w.map.CompactMapPackReader;
import kr.gen5w.map.HafMapReader;
import kr.gen5w.map.RoadGraphSource;
import kr.gen5w.map.VehiclePose;

public class CompactMapPackReaderTest {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    static byte[] buildPack(
            double[][] nodes,
            int[][] edges,
            String[] edgeNames,
            int[] laneCounts,
            byte[][] laneMasks) throws Exception {
        ByteArrayOutputStream strBos = new ByteArrayOutputStream();
        int[] nameOff = new int[edges.length];
        int[] nameLen = new int[edges.length];
        for (int i = 0; i < edges.length; i++) {
            String name = edgeNames[i] == null ? "" : edgeNames[i];
            if (name.isEmpty()) {
                nameOff[i] = -1;
                nameLen[i] = 0;
            } else {
                byte[] b = name.getBytes("UTF-8");
                nameOff[i] = strBos.size();
                nameLen[i] = b.length;
                strBos.write(b);
            }
        }
        byte[] strBytes = strBos.toByteArray();

        // Single spatial cell covering Gangnam test coordinates (lat ~37.5, lon ~127.0) with cellSizeE5=5000 (0.05 deg)
        int cLat = (int) Math.floor(Math.round(nodes[0][0] * 100000.0) / 5000.0);
        int cLon = (int) Math.floor(Math.round(nodes[0][1] * 100000.0) / 5000.0);

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(bos);
        dos.writeInt(CompactMapPackReader.MAGIC);
        dos.writeShort(1);
        dos.writeShort(0);
        dos.writeInt(5000);
        dos.writeInt(nodes.length);
        dos.writeInt(edges.length);
        dos.writeInt(1); // 1 cell
        dos.writeInt(edges.length); // poolCount
        dos.writeInt(strBytes.length);

        for (double[] node : nodes) {
            dos.writeInt((int) Math.round(node[0] * 1000000.0));
            dos.writeInt((int) Math.round(node[1] * 1000000.0));
            dos.writeByte((int) node[2]);
        }
        for (int i = 0; i < edges.length; i++) {
            int u = edges[i][0], v = edges[i][1];
            double distM = VehiclePose.haversineMeters(nodes[u][0], nodes[u][1], nodes[v][0], nodes[v][1]);
            int distDm = (int) Math.min(65535, Math.max(1, Math.round(distM * 10.0)));
            int hdg2 = ((int) Math.round(VehiclePose.bearingDegrees(nodes[u][0], nodes[u][1], nodes[v][0], nodes[v][1]) / 2.0)) % 180;
            dos.writeInt(u);
            dos.writeInt(v);
            dos.writeShort(distDm);
            dos.writeByte(hdg2);
            dos.writeByte(edges[i][2]); // flags
            dos.writeInt(nameOff[i]);
            dos.writeShort(nameLen[i]);
            dos.writeByte(laneCounts[i]);
            dos.writeByte(0);
            byte[] masks = new byte[8];
            if (laneMasks[i] != null) System.arraycopy(laneMasks[i], 0, masks, 0, Math.min(8, laneMasks[i].length));
            dos.write(masks);
        }
        dos.writeInt(cLat);
        dos.writeInt(cLon);
        dos.writeInt(0);
        dos.writeInt(edges.length);
        for (int i = 0; i < edges.length; i++) dos.writeInt(i);
        dos.write(strBytes);
        dos.flush();
        return bos.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        // Fail-closed checks for bad inputs & HAF reader
        check(!CompactMapPackReader.fromBytes(new byte[]{1, 2, 3}).isAvailable(), "short buffer fails closed");
        byte[] badMagic = new byte[40];
        badMagic[0] = 'B'; badMagic[1] = 'A'; badMagic[2] = 'D'; badMagic[3] = '!';
        check(!CompactMapPackReader.fromBytes(badMagic).isAvailable(), "bad magic fails closed");
        check(!CompactMapPackReader.openDefault(new File("nonexistent-g5m.bin")).isAvailable(), "missing file fails closed");

        HafMapReader haf = HafMapReader.probeReadOnly(new File("nonexistent-navi-dir"));
        check(!haf.isAvailable(), "HAF reader fails closed without confirmed probe");
        check(HafMapReader.toHafUnit(37.5) == 13500000L, "HAF fixed-point 1/360000 deg unit");
        check(HafMapReader.parcelId(37.5, 127.0, 0) != HafMapReader.parcelId(37.5, 127.0, 1), "3-tier parcelId distinct");

        // Build simple Northbound approach (0 -> 1 -> junction 2 with N/E/W exits)
        double[][] nodes = {
                {37.50000, 127.00000, 0},
                {37.50090, 127.00000, 0},
                {37.50180, 127.00000, 0},
                {37.50270, 127.00000, 0},
                {37.50180, 127.00120, 0},
                {37.50180, 126.99880, 0},
        };
        int[][] edges = {
                {0, 1, RoadGraphSource.HWY_ARTERIAL | 0x04},
                {1, 2, RoadGraphSource.HWY_ARTERIAL | 0x04},
                {2, 3, RoadGraphSource.HWY_ARTERIAL | 0x04},
                {2, 4, RoadGraphSource.HWY_LOCAL | 0x04},
                {2, 5, RoadGraphSource.HWY_LOCAL | 0x04},
        };
        String[] names = {"Teheran-ro", "Teheran-ro", "Teheran-ro", "Gangnam-daero", "Yeoksam-ro"};
        int[] lCounts = {0, 0, 0, 0, 0};
        byte[][] lMasks = new byte[5][];
        byte[] raw = buildPack(nodes, edges, names, lCounts, lMasks);
        CompactMapPackReader reader = CompactMapPackReader.fromBytes(raw);
        check(reader.isAvailable(), "valid G5M1 pack loaded: " + reader.getStatus());

        // Snap Northbound pose along edge 0 (~37.50045, 127.00005)
        VehiclePose northPose = new VehiclePose(37.50045, 127.00005, 2.0f, 10.0f, 5.0f, 1000L);
        RoadGraphSource.EdgeMatch snap = reader.snap(northPose, 35.0, 45.0);
        check(snap != null && snap.edgeId == 0, "snapped northbound pose to edge 0");

        // Wrong heading pose rejected by heading filter
        VehiclePose southPose = new VehiclePose(37.50045, 127.00005, 180.0f, 10.0f, 5.0f, 1000L);
        check(reader.snap(southPose, 35.0, 45.0) == null, "opposite heading rejected");

        RoadGraphSource.NodeSpokes spokes = reader.walkToJunction(snap, snap.distanceToNodeToM + 100.0, 60.0, "Gangnam-daero");
        check(spokes != null && spokes.nodeId == 2 && spokes.outgoingBearingsDeg.length == 3,
                "walked across continuation edge 1 to 3-way junction node 2");

        System.out.println("PASS CompactMapPackReaderTest");
    }
}
