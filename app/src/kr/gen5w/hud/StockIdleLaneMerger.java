package kr.gen5w.hud;

import kr.gen5w.map.VehiclePose;

/**
 * Validates and re-highlights V039 idle stock 0xF1 lane frames according to active
 * phone turn direction, and synthesizes multi-arrow 0xF1 lane frames from offline
 * map turn:lanes metadata when phone navigation omits lane arrays.
 */
public final class StockIdleLaneMerger {
    public static final int FRAME_LEN = 81;
    private static final int MAX_LANES = 8;

    private StockIdleLaneMerger() {}

    /** True if frame is a well-formed 81-byte 0xF1 cluster lane buffer with 1..8 valid lanes. */
    public static boolean isValidStockIdleFrame(byte[] frame) {
        if (frame == null || frame.length != FRAME_LEN) return false;
        if ((frame[0] & 0xff) != 0xf1) return false;
        int count = frame[1] & 0xff;
        if (count < 0 || count > MAX_LANES) return false;
        if (count == 0) return true;
        for (int i = 0; i < count; i++) {
            boolean hasDir = false;
            for (int s = 0; s < 3; s++) {
                int d = frame[0x13 + 3 * i + s] & 0xff;
                if (d >= 1 && d <= 8) {
                    hasDir = true;
                    break;
                }
            }
            if (!hasDir) return false;
        }
        return true;
    }

    /**
     * Re-highlights a valid passive stock 0xF1 lane frame to match the active phone
     * turn maneuver/icon. Returns null when input is invalid or empty.
     */
    public static byte[] mergeWithPhoneTurn(byte[] stockFrame, int effectiveIcon, Maneuver maneuver) {
        if (!isValidStockIdleFrame(stockFrame)) return null;
        int[] prefs = preferredDirections(effectiveIcon, maneuver);
        byte[] out = stockFrame.clone();
        int count = Math.min(out[1] & 0xff, MAX_LANES);
        if (effectiveIcon != ClusterIcon.OVERPASS_SIDE_L && effectiveIcon != ClusterIcon.OVERPASS_SIDE_R
                && effectiveIcon != ClusterIcon.UNDERPASS_SIDE_L && effectiveIcon != ClusterIcon.UNDERPASS_SIDE_R) {
            for (int i = 0x43; i <= 0x46; i++) out[i] = 0;
        }
        boolean[] recommended = new boolean[count];

        boolean anyMatched = false;
        if (prefs.length > 0) {
            for (int p = 0; p < prefs.length && !anyMatched; p++) {
                int target = prefs[p];
                for (int i = 0; i < count; i++) {
                    for (int s = 0; s < 3; s++) {
                        int d = out[0x13 + 3 * i + s] & 0xff;
                        if (d == target) {
                            anyMatched = true;
                            break;
                        }
                    }
                    if (anyMatched) break;
                }
                if (anyMatched) {
                    applyHighlightTarget(out, count, target, recommended);
                }
            }
        }
        if (!anyMatched && prefs.length > 0) {
            // None of the passive stock lanes contain the requested turn direction: strip stale
            // stock highlights (set all valid direction slots to neutral poss=1) so the cluster
            // does not recommend the wrong lane.
            applyHighlightTarget(out, count, -1, recommended);
        }

        LaneBits.entry(out, recommended, effectiveIcon);
        LaneBits.side(out, recommended, effectiveIcon,
                effectiveIcon == ClusterIcon.OVERPASS_SIDE_R || effectiveIcon == ClusterIcon.UNDERPASS_SIDE_R);
        return out;
    }

    /**
     * Builds an 81-byte 0xF1 frame from per-lane angle arrays (e.g. map-matched OSM turn:lanes).
     */
    public static byte[] encodeMulti(int count, int[][] laneAngles, boolean[] recommended, int icon) {
        return encodeMulti(count, laneAngles, recommended, icon, Maneuver.UNKNOWN_ANGLE);
    }

    public static byte[] encodeMulti(int count, int[][] laneAngles, boolean[] recommended, int icon, int highlightAngle) {
        if (count <= 0 || count > MAX_LANES || laneAngles == null || laneAngles.length < count) {
            return LaneFrame.clear();
        }
        GuidanceParser.Lanes lanes = new GuidanceParser.Lanes();
        int populated = 0;
        for (int i = 0; i < count; i++) {
            int[] angles = laneAngles[i];
            GuidanceParser.Lane lane = new GuidanceParser.Lane();
            lane.index = i;
            if (angles == null || angles.length == 0) {
                // Preserve physical bus-only/non-passable slot as NOT_PASSABLE (poss=3).
                lane.angles = new int[]{0};
                lane.status = 0;
                lane.highlights = new int[0];
                lanes.lanes.add(lane);
                continue;
            }
            populated++;
            int n = Math.min(angles.length, 3);
            lane.angles = new int[n];
            System.arraycopy(angles, 0, lane.angles, 0, n);
            boolean rec = recommended != null && i < recommended.length && recommended[i];
            lane.status = rec ? 2 : 1;
            lane.highlights = new int[0];
            if (rec && highlightAngle != Maneuver.UNKNOWN_ANGLE) {
                int best = lane.angles[0];
                double bestErr = VehiclePose.angularDiffDeg(best, highlightAngle);
                for (int k = 1; k < n; k++) {
                    double err = VehiclePose.angularDiffDeg(lane.angles[k], highlightAngle);
                    if (err < bestErr) { best = lane.angles[k]; bestErr = err; }
                }
                lane.highlights = new int[]{best};
            }
            lanes.lanes.add(lane);
        }
        if (populated == 0) return LaneFrame.clear();
        return LaneFrame.encode(lanes, icon);
    }

    private static void applyHighlightTarget(byte[] out, int count, int targetDir, boolean[] recommended) {
        for (int i = 0; i < count; i++) {
            int packed = 0;
            boolean rec = false;
            for (int s = 0; s < 3; s++) {
                int d = out[0x13 + 3 * i + s] & 0xff;
                if (d >= 1 && d <= 8) {
                    int curPoss = (out[3 + i] >> (2 * s)) & 0x03;
                    if (curPoss == 3) {
                        packed |= (3 << (2 * s));
                    } else {
                        int poss = (d == targetDir) ? 2 : 1;
                        packed |= (poss << (2 * s));
                        if (d == targetDir) rec = true;
                    }
                }
            }
            out[3 + i] = (byte) packed;
            recommended[i] = rec;
        }
    }

    /**
     * Ordered preference list of V039 lane direction codes (1=straight, 2=NE, 3=E, 4=SE,
     * 5=U-turn, 6=SW, 7=W, 8=NW) from structured maneuver exitAngle + ClusterIcon.
     */
    public static int[] preferredDirections(int effectiveIcon, Maneuver maneuver) {
        if (maneuver != null && maneuver.exitAngle != Maneuver.UNKNOWN_ANGLE) {
            int exact = LaneFrame.direction(maneuver.exitAngle);
            if (exact >= 1 && exact <= 8) {
                switch (exact) {
                    case 2: return new int[]{2, 3, 1};
                    case 3: return new int[]{3, 2, 4};
                    case 4: return new int[]{4, 3};
                    case 5: return new int[]{5, 6, 4};
                    case 6: return new int[]{6, 7};
                    case 7: return new int[]{7, 8, 6};
                    case 8: return new int[]{8, 7, 1};
                    default: return new int[]{1};
                }
            }
        }
        if (effectiveIcon <= 0) return new int[0];
        switch (effectiveIcon) {
            case 0x42: case 0x90: case ClusterIcon.IC_ENTER_R: case ClusterIcon.IC_EXIT_R:
            case 0x71: case 0x62: case 0xc2: case 0xad:
                return new int[]{2, 3, 1};
            case 0x61: return new int[]{1};
            case 0x65: case 0xc5: return new int[]{4, 3};
            case 0x67: case 0xc7: case 0xc8: return new int[]{6, 7};
            case 0x6a: case 0x6b: case 0xca: return new int[]{8, 7, 1};
            case 0x43: case 0x63: case 0xc3:
                return new int[]{3, 2, 4};
            case 0x44: case 0x64: case 0xc4:
                return new int[]{4, 3};
            case 0x45: case 0x68:
                return new int[]{6, 7};
            case 0x46: case ClusterIcon.UNPROTECTED_LEFT: case 0x69: case 0xc9:
                return new int[]{7, 8, 6};
            case 0x47: case 0x91: case ClusterIcon.IC_ENTER_L: case ClusterIcon.IC_EXIT_L:
            case 0x72: case 0xcb:
                return new int[]{8, 7, 1};
            case 0xae:
                return new int[]{8, 7, 1};
            case 0x48: case 0x49: case 0x66: case 0xc6:
                return new int[]{5, 7, 3};
            default:
                return new int[]{1};
        }
    }
}
