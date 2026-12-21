import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.GuidanceParser;
import kr.gen5w.hud.GuidanceSession;
import kr.gen5w.hud.LaneBits;
import kr.gen5w.hud.LaneFrame;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.hud.StockIdleLaneMerger;
import kr.gen5w.probe.Item;

public class StockIdleLaneMergerTest {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static Item intItem(int id, int val) {
        Item it = new Item();
        it.id = id;
        it.ints = new int[]{val};
        return it;
    }

    private static List<Item> statusNav() {
        List<Item> out = new ArrayList<Item>();
        out.add(intItem(0, 1)); // component 1
        out.add(intItem(1, 1)); // state = navigating
        return out;
    }

    private static List<Item> statusWithLanes(int idx, int total, boolean visible) {
        List<Item> out = statusNav();
        out.add(intItem(16, idx));
        out.add(intItem(17, total));
        out.add(intItem(18, visible ? 1 : 0));
        return out;
    }

    private static List<Item> simpleLaneGuidance(int index, int angleDeg) {
        List<Item> lane = new ArrayList<Item>();
        lane.add(intItem(0, 0));
        lane.add(intItem(1, 2)); // status = preferred
        lane.add(intItem(2, angleDeg));
        lane.add(intItem(3, angleDeg));
        Item group = new Item();
        group.id = 2;
        group.groups.add(lane);
        List<Item> root = new ArrayList<Item>();
        root.add(intItem(0, 1));
        root.add(intItem(1, index));
        root.add(group);
        return root;
    }

    public static void main(String[] args) {
        check(!StockIdleLaneMerger.isValidStockIdleFrame(null), "null invalid");
        check(StockIdleLaneMerger.isValidStockIdleFrame(LaneFrame.clear()), "empty 0xF1 clear valid");
        check(java.util.Arrays.equals(StockIdleLaneMerger.preferredDirections(0x61, null), new int[]{1}), "stock straight icon uses straight lane");
        check(java.util.Arrays.equals(StockIdleLaneMerger.preferredDirections(0xad, null), new int[]{2, 3, 1}), "stock fork-right lane order");
        check(java.util.Arrays.equals(StockIdleLaneMerger.preferredDirections(0xae, null), new int[]{8, 7, 1}), "stock fork-left lane order");

        // Construct a 3-lane passive stock 0xF1 frame: [straight, straight|right, right]
        byte[] stock = StockIdleLaneMerger.encodeMulti(
                3,
                new int[][]{new int[]{0}, new int[]{0, 90}, new int[]{90}},
                new boolean[]{false, false, false},
                0);
        check(StockIdleLaneMerger.isValidStockIdleFrame(stock), "multi-arrow 0xF1 valid");

        // Re-highlight for right turn (0x43): lanes 1 and 2 have right (dir=3 -> slot 1 in lane1, slot 0 in lane2)
        Maneuver rightTurn = new Maneuver();
        rightTurn.type = 2;
        rightTurn.drivingSide = 0;
        rightTurn.junctionType = 0;
        rightTurn.exitAngle = 90;
        byte[] mergedRight = StockIdleLaneMerger.mergeWithPhoneTurn(stock, 0x43, rightTurn);
        check(mergedRight != null, "right merge non-null");
        check((mergedRight[3 + 0] & 0x03) == 1, "left straight lane dim");
        check((mergedRight[3 + 1] & 0x03) == 1 && ((mergedRight[3 + 1] >> 2) & 0x03) == 2,
                "middle straight|right highlights right slot only");
        check((mergedRight[3 + 2] & 0x03) == 2, "right lane highlighted");

        // Re-highlight for straight/overpass entry right -> marks recommended lanes in OFF_OVER
        byte[] overStock = LaneFrame.encodeSimple(3, new int[]{1, 1, 2}, new boolean[]{true, true, false}, 0x41);
        byte[] mergedOver = StockIdleLaneMerger.mergeWithPhoneTurn(overStock, ClusterIcon.OVERPASS_ENTRY_R, null);
        check(mergedOver != null && (mergedOver[LaneBits.OFF_OVER] & 0x03) == 0x03,
                "overpass entry sets recommended bits in OFF_OVER");

        // No-match direction strips stale highlights rather than lying
        byte[] mergedUturn = StockIdleLaneMerger.mergeWithPhoneTurn(
                LaneFrame.encodeSimple(2, new int[]{1, 1}, new boolean[]{true, true}, 0x41),
                0x48, null);
        check(mergedUturn != null && (mergedUturn[3] & 0x03) == 1 && (mergedUturn[4] & 0x03) == 1,
                "unmatched turn strips stale highlight");

        // Session fallback timing test with deterministic clock:
        final long[] nowMs = {1000L};
        final List<byte[]> emittedLanes = new ArrayList<byte[]>();
        GuidanceSession session = new GuidanceSession(new GuidanceSession.LaneSink() {
            public boolean turns(byte[] frame) { return true; }
            public boolean lanes(byte[] frame) { emittedLanes.add(frame); return true; }
        }, new GuidanceSession.Clock() {
            public long nowMs() { return nowMs[0]; }
        });

        session.message(GuidanceParser.STATUS, statusNav());
        session.onStockIdleLane(stock, nowMs[0]);
        check(!emittedLanes.isEmpty() && StockIdleLaneMerger.isValidStockIdleFrame(emittedLanes.get(emittedLanes.size() - 1)),
                "idle stock 0xF1 emits immediately when phone never sent lanes");

        // Real phone lane guidance must immediately override idle 0xF1
        nowMs[0] = 2000L;
        session.message(GuidanceParser.LANES, simpleLaneGuidance(5, -90));
        session.message(GuidanceParser.STATUS, statusWithLanes(5, 1, true));
        byte[] phoneLane = emittedLanes.get(emittedLanes.size() - 1);
        check(phoneLane[1] == 1 && (phoneLane[0x13] & 0xff) == 7, "real phone left lane overrides idle 0xF1");

        // Hide phone lane panel; before 8s elapse, stock idle 0xF1 is blocked (stays clear)
        nowMs[0] = 5000L;
        session.message(GuidanceParser.STATUS, statusWithLanes(5, 0, false));
        session.onStockIdleLane(stock, nowMs[0]);
        check(Arrays.equals(emittedLanes.get(emittedLanes.size() - 1), LaneFrame.clear()),
                "stock idle blocked inside 8s phone cooldown");

        // After 8s cooldown passes, fresh stock idle 0xF1 resumes
        nowMs[0] = 10500L;
        session.onStockIdleLane(stock, nowMs[0]);
        check(StockIdleLaneMerger.isValidStockIdleFrame(emittedLanes.get(emittedLanes.size() - 1)),
                "stock idle resumes after 8s without phone lanes");

        // Expired stock idle frame (>15s old) is not emitted
        nowMs[0] = 26000L;
        session.message(GuidanceParser.STATUS, statusNav());
        check(Arrays.equals(emittedLanes.get(emittedLanes.size() - 1), LaneFrame.clear()),
                "stale stock idle frame expires after 15s");

        // R4: >3 angles in a lane truncates safely to n=3 without returning clear().
        byte[] over3 = StockIdleLaneMerger.encodeMulti(
                1,
                new int[][]{new int[]{0, 45, 90, -90}},
                new boolean[]{true},
                0x43, 45);
        check(StockIdleLaneMerger.isValidStockIdleFrame(over3) && over3[1] == 1
                && ((over3[3] >> 2) & 0x03) == 2, "R4 >3 angles uses n=3 without clearing bar");

        // B7: empty bus-only slot encodes non-passable poss=3 while preserving passenger lanes.
        byte[] busSlot = StockIdleLaneMerger.encodeMulti(
                3,
                new int[][]{new int[0], new int[]{0}, new int[]{90}},
                new boolean[]{false, false, true},
                0x43, 90);
        check(StockIdleLaneMerger.isValidStockIdleFrame(busSlot) && busSlot[1] == 3
                && (busSlot[3 + 0] & 0x03) == 3 && (busSlot[3 + 1] & 0x03) == 1
                && (busSlot[3 + 2] & 0x03) == 2,
                "B7 empty bus slot encodes poss=3 without dropping whole bar");

        System.out.println("PASS StockIdleLaneMergerTest");
    }
}
