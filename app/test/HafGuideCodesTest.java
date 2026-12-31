import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.StockTurn;
import kr.gen5w.map.HafGuideCodes;
import kr.gen5w.map.HafMapReader;

public class HafGuideCodesTest {
    static int fails;
    static void eq(String n, long got, long want) {
        if (got == want) System.out.println("PASS " + n);
        else { fails++; System.out.println("FAIL " + n + " got=0x" + Long.toHexString(got) + " want=0x" + Long.toHexString(want)); }
    }

    public static void main(String[] a) throws Exception {
        // Codes read from the car map (guide_reader.py, 2026-12-17) and their stock cluster codes.
        eq("right turn 0x3420 -> 0x43", HafGuideCodes.clusterIcon(0x3420), 0x43);
        eq("left turn 0x2420 -> 0x46", HafGuideCodes.clusterIcon(0x2420), 0x46);
        eq("toll plaza 0x0046 -> toll 0xb2", HafGuideCodes.clusterIcon(0x0046), ClusterIcon.TOLL);
        eq("tunnel pass code 0x4920 has no icon", HafGuideCodes.clusterIcon(0x4920), ClusterIcon.NONE);
        eq("record w0 bit 11 -> unprotected left", HafGuideCodes.clusterIcon(0x2420 | HafGuideCodes.W0_BIT11), ClusterIcon.UNPROTECTED_LEFT);
        eq("no record -> none", HafGuideCodes.clusterIcon(HafGuideCodes.NO_RECORD), ClusterIcon.NONE);
        eq("no data -> none", HafGuideCodes.clusterIcon(HafGuideCodes.NO_DATA), ClusterIcon.NONE);
        eq("sentinel 0xffff -> none", HafGuideCodes.clusterIcon(0xffff), ClusterIcon.NONE);

        eq("side right", ClusterIcon.turnSide(0x43), 1);
        eq("side left", ClusterIcon.turnSide(0x46), -1);
        eq("side straight", ClusterIcon.turnSide(0x41), 0);
        eq("side toll", ClusterIcon.turnSide(0xb2), 0);
        // {phone, map, allowed}: the first rows are every replacement logged on the car 12-17..12-23.
        int[][] replacements = {
                {0x46, 0x4c, 1}, {0x47, 0x5b, 1}, {0x41, 0x5b, 1}, {0x47, 0x46, 1}, {0xad, 0xa1, 1}, {0x42, 0x54, 1},
                {0x42, 0x43, 1}, {0x54, 0x5b, 0}, {0x46, 0x48, 0}, {0x4c, 0x46, 0},
                {0x48, 0x46, 0}, {0x48, 0x49, 1}, {0x43, 0x46, 0}, {0x42, 0x5b, 0}, {0x42, 0x58, 0}, {0x47, 0x41, 0},
                {0x43, 0xac, 0}, {0x41, 0x46, 0}, {0x41, 0x43, 0}, {0x41, 0x42, 1}, {0x41, 0xb2, 1}, {0x42, 0xb2, 1},
                {0x58, 0x57, 1}, {0x58, 0x51, 0}, {0x5b, 0x58, 0}, {0x55, 0x47, 0},
                // Code review 2026-12-29: a code without a glyph or a ferry never stands in for the phone's turn.
                {0x46, 0x08, 0}, {0x41, 0x08, 0}, {0x43, 0xb0, 0}, {0x41, 0xb0, 0}};
        for (int[] p : replacements) {
            eq("compatible 0x" + Integer.toHexString(p[0]) + "->0x" + Integer.toHexString(p[1]),
                    ClusterIcon.guideCompatible(p[0], p[1]) ? 1 : 0, p[2]);
        }

        eq("toll before a farther maneuver", StockTurn.tollBeforeManeuver(true, 300L, 0x43, 900L), 300L);
        eq("maneuver nearer than toll keeps phone", StockTurn.tollBeforeManeuver(true, 300L, 0x43, 310L), -1L);
        eq("phone already shows toll", StockTurn.tollBeforeManeuver(true, 300L, ClusterIcon.TOLL, 900L), -1L);
        eq("no toll", StockTurn.tollBeforeManeuver(false, 300L, 0x43, 900L), -1L);
        eq("idle phone", StockTurn.tollBeforeManeuver(true, 300L, 0, 900L), -1L);
        // Car 2026-12-29 08:42: toll 910 m ahead, phone turn 542 m ahead. Every 10 m of toll distance rewrote all
        // HUD channels although the toll was not drawn.
        eq("toll behind the phone turn needs no redraw", (!StockTurn.tollRedrawNeeded(false, true, 910L, 0xad, 542L)) ? 1L : 0L, 1L);
        eq("toll before the phone turn is redrawn", (StockTurn.tollRedrawNeeded(false, true, 300L, 0x43, 900L)) ? 1L : 0L, 1L);
        eq("a drawn toll is redrawn when it ends", (StockTurn.tollRedrawNeeded(true, false, -1L, 0x43, 900L)) ? 1L : 0L, 1L);
        eq("a drawn toll is redrawn when the turn gets nearer", (StockTurn.tollRedrawNeeded(true, true, 300L, 0x43, 310L)) ? 1L : 0L, 1L);
        eq("no toll and none drawn needs no redraw", (!StockTurn.tollRedrawNeeded(false, false, -1L, 0x43, 900L)) ? 1L : 0L, 1L);

        // One link direction: frame header (flags 0x2000 = dir info), dir info with 3 records (v4 layout, fmt 41100).
        ByteBuffer b = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN);
        int rgBase = 4;
        b.putShort(rgBase, (short) 0);
        b.putShort(rgBase + 2, (short) 0x2000);
        b.putShort(rgBase + 4, (short) 4);           // dir info at record + 8
        int c = rgBase + 8;
        b.putInt(c, 3 << 12); c += 4;                // 3 records
        // admitted, nA 1, nB 2 (second B is a neighbour-parcel entry)
        b.putInt(c, 0x80000000 | (2 << 26) | (1 << 20)); c += 4;
        b.putInt(c, 0); c += 4;
        b.putShort(c, (short) 0x3420); c += 2;
        b.putInt(c, 0xd80); c += 4;
        b.putInt(c, 0x123); c += 4;
        b.putInt(c, 0x14000456); c += 4;            // neighbour bit 28, direction 2 (east)
        // not admitted (bit 31 clear)
        b.putInt(c, 1 << 26); c += 4;
        b.putInt(c, 0); c += 4;
        b.putShort(c, (short) 0x2420); c += 2;
        b.putInt(c, 0x789); c += 4;
        // admitted with w0 bit 11, lane extension word (bit 24) and w1 bit 0 trailer bytes
        b.putInt(c, 0x80000000 | 0x01000000 | 0x800 | (1 << 26)); c += 4;
        b.putInt(c, 1); c += 4;
        b.putShort(c, (short) 0x2420); c += 2;
        b.putShort(c, (short) 0); c += 2;            // laneExt
        b.put(c, (byte) 5); c += 1;                  // b0
        b.putInt(c, 0x55); c += 4;
        b.put(c, (byte) 0); c += 1;                  // b1
        byte[] sec = Arrays.copyOf(b.array(), c);
        int[] pairs = HafMapReader.decodeRgGuides(sec, rgBase, 0, 41100);
        eq("decoded pair count", pairs == null ? -1 : pairs.length, 6);
        if (pairs != null && pairs.length == 6) {
            eq("exit link 1", pairs[0], 0x123);
            eq("code 1", pairs[1], 0x3420);
            eq("neighbour exit keeps flag and direction", pairs[2], 0x14000456);
            eq("neighbour code", pairs[3], 0x3420);
            eq("exit link 2", pairs[4], 0x55);
            eq("code 2 with bit 11", pairs[5], 0x2420 | HafGuideCodes.W0_BIT11);
        }
        // The A word 0xd80 is the offset of the sign's name; both exits of a record share its number and name.
        int nameBase = sec.length + (sec.length & 1);
        byte[] text = "과천".getBytes("UTF-16LE");
        byte[] named = Arrays.copyOf(sec, nameBase + (0xd80 << 1) + 2 + text.length);
        named[nameBase + (0xd80 << 1)] = (byte) text.length;
        System.arraycopy(text, 0, named, nameBase + (0xd80 << 1) + 2, text.length);
        java.util.List<String> signs = new java.util.ArrayList<String>();
        eq("names do not change the pairs", Arrays.equals(HafMapReader.decodeRgGuides(named, rgBase, 0, 41100, nameBase, signs), pairs) ? 1 : 0, 1);
        eq("sign names " + signs, signs.equals(Arrays.asList("0과천", "0과천", "2")) ? 1 : 0, 1);

        // GetNeighborParcelId direction codes (dx east, dy north); real map: dir 0/2/4/6 resolve to N/E/S/W.
        int[][] steps = {{0, 1}, {1, 1}, {1, 0}, {1, -1}, {0, -1}, {-1, -1}, {-1, 0}, {-1, 1}};
        for (int d = 0; d < 8; d++) eq("neighbour dir " + d, HafMapReader.neighborDirection(steps[d][0], steps[d][1]), d);
        eq("same cell not a neighbour", HafMapReader.neighborDirection(0, 0), -1);
        eq("two cells away not a neighbour", HafMapReader.neighborDirection(2, 0), -1);
        eq("truncated frame -> null", HafMapReader.decodeRgGuides(Arrays.copyOf(sec, 30), rgBase, 0, 41100) == null ? 1 : 0, 1);

        if (fails > 0) { System.out.println("HafGuideCodesTest: " + fails + " failed"); System.exit(1); }
        System.out.println("HafGuideCodesTest: all passed");
    }
}
