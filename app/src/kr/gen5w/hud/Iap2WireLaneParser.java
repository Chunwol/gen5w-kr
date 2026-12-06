package kr.gen5w.hud;

import java.util.ArrayList;
import java.util.List;
import kr.gen5w.probe.Item;

/**
 * Parses a raw iAP2 Control Session LaneGuidanceInformation (0x5204) message
 * into GuidanceParser.LANES Item trees, matching V039 libiap2session.so's
 * iAP2LaneGuidanceInformationList / iAP2LaneInformationGroupList schema.
 *
 * Returns null on any framing, length, duplicate-singleton, or bounds violation.
 */
public final class Iap2WireLaneParser {
    public static final int MSG_LANE_GUIDANCE_INFO = 0x5204;
    private static final int MAX_MESSAGE_BYTES = 4096;
    private static final int MAX_COMPONENTS = 16;
    private static final int MAX_LANES = 8;
    private static final int MAX_ANGLES = 32;

    private Iap2WireLaneParser() {}

    public static List<Item> parse(byte[] raw) {
        if (raw == null || raw.length < 6 || raw.length > MAX_MESSAGE_BYTES) return null;
        if ((raw[0] & 0xff) != 0x40 || (raw[1] & 0xff) != 0x40) return null;
        int msgLen = u16(raw, 2);
        int msgId = u16(raw, 4);
        if (msgLen != raw.length || msgId != MSG_LANE_GUIDANCE_INFO) return null;

        List<Integer> components = new ArrayList<Integer>();
        int laneIndex = -1;
        boolean hasLaneIndex = false;
        boolean hasGroup = false;
        Item groupItem = new Item();
        groupItem.id = 2;
        groupItem.type = 13;

        int pos = 6;
        while (pos < msgLen) {
            if (pos + 4 > msgLen) return null;
            int pLen = u16(raw, pos);
            int pId = u16(raw, pos + 2);
            if (pLen < 4 || pos + pLen > msgLen) return null;
            switch (pId) {
                case 0: // RouteGuidanceDisplayComponentId (numU16, repeatable)
                    if (pLen != 6 || components.size() >= MAX_COMPONENTS) return null;
                    components.add(Integer.valueOf(u16(raw, pos + 4)));
                    break;
                case 1: // LaneGuidanceIndex (numU16, singleton)
                    if (hasLaneIndex || pLen != 6) return null;
                    laneIndex = u16(raw, pos + 4);
                    hasLaneIndex = true;
                    break;
                case 2: // LaneInformation (group, repeatable up to 8)
                    if (groupItem.groups.size() >= MAX_LANES) return null;
                    hasGroup = true;
                    if (pLen > 4) {
                        List<Item> laneFields = parseLaneGroup(raw, pos + 4, pos + pLen);
                        if (laneFields == null) return null;
                        groupItem.groups.add(laneFields);
                    }
                    break;
                default:
                    // InstructionText (3) or future optional metadata: length already bounded cleanly.
                    break;
            }
            pos += pLen;
        }

        if (components.isEmpty() || !hasLaneIndex || !hasGroup) return null;

        List<Item> out = new ArrayList<Item>(3);
        Item compItem = new Item();
        compItem.id = 0;
        compItem.type = 5;
        compItem.ints = toIntArray(components);
        out.add(compItem);

        Item idxItem = new Item();
        idxItem.id = 1;
        idxItem.type = 5;
        idxItem.ints = new int[]{laneIndex};
        out.add(idxItem);

        out.add(groupItem);
        return out;
    }

    private static List<Item> parseLaneGroup(byte[] raw, int start, int end) {
        int index = -1;
        boolean hasIndex = false;
        int status = -1;
        boolean hasStatus = false;
        List<Integer> angles = null;
        List<Integer> highlights = null;

        int pos = start;
        while (pos < end) {
            if (pos + 4 > end) return null;
            int sLen = u16(raw, pos);
            int sId = u16(raw, pos + 2);
            if (sLen < 4 || pos + sLen > end) return null;
            switch (sId) {
                case 0: // Index (numU16)
                    if (hasIndex || sLen != 6) return null;
                    index = u16(raw, pos + 4);
                    if (index > 255) return null;
                    hasIndex = true;
                    break;
                case 1: // Status (enum uint8: 0..2)
                    if (hasStatus || sLen != 5) return null;
                    status = raw[pos + 4] & 0xff;
                    if (status > 2) return null;
                    hasStatus = true;
                    break;
                case 2: // LaneAngle (num16/numU16, repeatable)
                    if (sLen != 6) return null;
                    if (angles == null) angles = new ArrayList<Integer>();
                    if (angles.size() >= MAX_ANGLES) return null;
                    angles.add(Integer.valueOf((short) u16(raw, pos + 4)));
                    break;
                case 3: // LaneAngleHighlight (num16/numU16, repeatable)
                    if (sLen != 6) return null;
                    if (highlights == null) highlights = new ArrayList<Integer>();
                    if (highlights.size() >= MAX_ANGLES) return null;
                    highlights.add(Integer.valueOf((short) u16(raw, pos + 4)));
                    break;
                default:
                    break;
            }
            pos += sLen;
        }
        if (!hasIndex) return null;

        List<Item> fields = new ArrayList<Item>(4);
        Item idx = new Item();
        idx.id = 0;
        idx.type = 5;
        idx.ints = new int[]{index};
        fields.add(idx);

        if (hasStatus) {
            Item st = new Item();
            st.id = 1;
            st.type = 8;
            st.ints = new int[]{status};
            fields.add(st);
        }
        if (angles != null) {
            Item ang = new Item();
            ang.id = 2;
            ang.type = 5;
            ang.ints = toIntArray(angles);
            fields.add(ang);
        }
        if (highlights != null) {
            Item hi = new Item();
            hi.id = 3;
            hi.type = 5;
            hi.ints = toIntArray(highlights);
            fields.add(hi);
        }
        return fields;
    }

    private static int u16(byte[] b, int off) {
        return ((b[off] & 0xff) << 8) | (b[off + 1] & 0xff);
    }

    private static int[] toIntArray(List<Integer> values) {
        int[] out = new int[values.size()];
        for (int i = 0; i < out.length; i++) out[i] = values.get(i).intValue();
        return out;
    }
}
