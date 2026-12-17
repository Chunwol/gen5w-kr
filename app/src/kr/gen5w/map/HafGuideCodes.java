package kr.gen5w.map;

import kr.gen5w.hud.ClusterIcon;

/** Stock guidance codes stored in the HAF v4 map, per (approach link -> exit link). */
public final class HafGuideCodes {
    /** The approach link has guide records, but none lists this exit: stock announces nothing there. */
    public static final int NO_RECORD = -1;
    /** No guide data for this pair (no record frame, neighbour parcel, compact pack, ...). */
    public static final int NO_DATA = -2;
    /** Guide value bit: the record's w0 bit 11 was set (stock converts it to the unprotected-left code). */
    public static final int W0_BIT11 = 0x10000;

    private static int[] table;

    private HafGuideCodes() {}

    /** Stock cluster display code for a guide value from {@link RoadGraphSource#guideCode}, or ClusterIcon.NONE. */
    public static int clusterIcon(int value) {
        if (value < 0) return ClusterIcon.NONE;
        int sym = symbol(value & 0xffff);
        if ((value & W0_BIT11) != 0) return (sym & 0x100) != 0 ? ClusterIcon.UNPROTECTED_LEFT : ClusterIcon.NONE;
        int icon = sym & 0xff;
        return icon == 0 ? ClusterIcon.NONE : icon;
    }

    private static synchronized int symbol(int code) {
        if (table == null) {
            int[] t = new int[65536];
            String[] parts = {HafGuideTable.T0, HafGuideTable.T1, HafGuideTable.T2, HafGuideTable.T3};
            int i = 0;
            for (String part : parts) {
                for (int k = 0; k < part.length(); k++) {
                    t[i++] = HafGuideTable.SYMBOLS[HafGuideTable.ALPHABET.indexOf(part.charAt(k))];
                }
            }
            if (i != 65536) throw new IllegalStateException("guide table size " + i);
            table = t;
        }
        return table[code];
    }
}
