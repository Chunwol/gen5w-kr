package kr.gen5w.map;

import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.LaneFrame;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.hud.StockIdleLaneMerger;
import kr.gen5w.hud.StockTurn;

/**
 * Combines 5 Hz DR/GPS pose with offline RoadGraphSource geometry to populate
 * accurate 15-spoke junction side-street masks and highway turn:lanes 0xF1 frames
 * when phone navigation omitted explicit geometry. Always fails closed cleanly.
 */
public final class HudMapMatcher {
    public static final long MAX_POSE_AGE_MS = 3000L;
    public static final double MAX_SNAP_DIST_M = 25.0;
    public static final double MAX_SNAP_HEADING_DIFF_DEG = 40.0;
    public static final long MAX_MATCH_DIST_M = 550L;

    public static final class MatchResult {
        public final boolean confident;
        public final int sideStreetMask;
        public final int mainExitAngleDeg;
        public final int directionType;
        public final byte[] synthesizedLanes;
        public final String diagnostic;
        public final String snappedRoadName;
        public final String exitRoadName;
        public final String stockLabel;
        public final boolean roundabout;
        public final boolean exitTunnel;

        private MatchResult(
                boolean confident,
                int sideStreetMask,
                int mainExitAngleDeg,
                int directionType,
                byte[] synthesizedLanes,
                String diagnostic,
                String snappedRoadName,
                String exitRoadName,
                String stockLabel,
                boolean roundabout,
                boolean exitTunnel) {
            this.confident = confident;
            this.sideStreetMask = sideStreetMask;
            this.mainExitAngleDeg = mainExitAngleDeg;
            this.directionType = directionType;
            this.synthesizedLanes = synthesizedLanes;
            this.diagnostic = diagnostic;
            this.snappedRoadName = snappedRoadName == null ? "" : snappedRoadName;
            this.exitRoadName = exitRoadName == null ? "" : exitRoadName;
            this.stockLabel = stockLabel;
            this.roundabout = roundabout;
            this.exitTunnel = exitTunnel;
        }

        static MatchResult fail(String diag) {
            return new MatchResult(false, 0, 0, 0, null, diag, "", "", "", false, false);
        }
    }

    /** Looser angle error accepted when the phone angle has a single branch on its side. */
    private static final double WIDE_UNIQUE_ERR_DEG = 60.0;

    private final RoadGraphSource[] sources;

    public HudMapMatcher(RoadGraphSource... sources) {
        this.sources = sources == null ? new RoadGraphSource[0] : sources;
    }

    /** Returns the snapped offline road name at rawPose, or empty string if unavailable. */
    public String snapRoadName(VehiclePose rawPose, long nowMs) {
        if (rawPose == null || !rawPose.isValidCoordinate()) return "";
        long ageMs = nowMs - rawPose.elapsedMs;
        if (ageMs < 0L || ageMs > MAX_POSE_AGE_MS) return "";
        RoadGraphSource active = activeSource();
        if (active == null) return "";
        VehiclePose pose = rawPose.extrapolate(nowMs);
        RoadGraphSource.EdgeMatch snapped = active.snap(pose, 18.0, MAX_SNAP_HEADING_DIFF_DEG);
        if (snapped == null || snapped.confidence < 0.50f || snapped.crossTrackErrorM > 18.0) return "";
        return snapped.roadName != null ? snapped.roadName : "";
    }

    public MatchResult match(
            VehiclePose rawPose,
            Maneuver maneuver,
            int effectiveIcon,
            long distanceMeters,
            long nowMs) {
        if (effectiveIcon <= 0 || distanceMeters < 0 || distanceMeters > MAX_MATCH_DIST_M) {
            return MatchResult.fail("out_of_range");
        }
        if (rawPose == null || !rawPose.isValidCoordinate()) {
            return MatchResult.fail("no_pose");
        }
        if (!Float.isNaN(rawPose.accuracyM) && rawPose.accuracyM > 30.0f) {
            return MatchResult.fail("poor_accuracy:" + Math.round(rawPose.accuracyM));
        }
        long ageMs = nowMs - rawPose.elapsedMs;
        if (ageMs < 0L || ageMs > MAX_POSE_AGE_MS) {
            return MatchResult.fail("stale_pose:" + ageMs);
        }

        RoadGraphSource active = activeSource();
        if (active == null) {
            return MatchResult.fail("no_map_source");
        }

        VehiclePose pose = rawPose.extrapolate(nowMs);
        RoadGraphSource.EdgeMatch snapped = active.snap(pose, MAX_SNAP_DIST_M, MAX_SNAP_HEADING_DIFF_DEG);
        if (snapped == null || snapped.confidence < 0.45f || snapped.crossTrackErrorM > MAX_SNAP_DIST_M) {
            return MatchResult.fail("snap_miss");
        }

        double targetDist = distanceMeters;
        double tolerance = Math.max(45.0, targetDist * 0.25);
        String afterRoad = maneuver != null ? usableRoadName(maneuver.afterRoad) : null;

        RoadGraphSource.NodeSpokes spokes = active.walkToJunction(snapped, targetDist, tolerance, afterRoad);
        if (spokes == null || spokes.outgoingBearingsDeg == null || spokes.outgoingBearingsDeg.length == 0) {
            return MatchResult.fail("junction_miss:e=" + snapped.edgeId);
        }

        boolean phoneRotary = isRoundaboutManeuver(maneuver, effectiveIcon);
        if (spokes.roundabout != phoneRotary) {
            return MatchResult.fail("rotary_mismatch:map=" + (spokes.roundabout ? 1 : 0)
                    + ",phone=" + (phoneRotary ? 1 : 0));
        }

        double maxDistErr = Math.max(55.0, targetDist * 0.30);
        if (Math.abs(spokes.walkedDistanceM - targetDist) > maxDistErr) {
            return MatchResult.fail("stale_dist_mismatch:walk=" + Math.round(spokes.walkedDistanceM)
                    + ",target=" + Math.round(targetDist));
        }

        int n = spokes.outgoingBearingsDeg.length;
        int expectedAngle = expectedTurnAngle(maneuver, effectiveIcon);
        if (!spokes.roundabout && n < 2
                && expectedAngle != Maneuver.UNKNOWN_ANGLE && Math.abs(expectedAngle) >= 25) {
            return MatchResult.fail("stale_no_branch:n=" + n);
        }

        int[] relAngles = relativeAngles(spokes);
        int chosenIdx = pickExitSpoke(spokes, relAngles, maneuver, effectiveIcon);

        // The first junction on the path can be a small connector or a one-way
        // inbound link that has no spoke in the phone's turn direction.  The
        // phone distance still covers the next junction, so look at up to two
        // more branching nodes before giving up.  The same exit test applies
        // there, and the distance error limit above bounds how far we look.
        for (int hop = 0; chosenIdx < 0 && !spokes.roundabout && hop < 2; hop++) {
            RoadGraphSource.NodeSpokes next = active.walkToJunction(
                    snapped, spokes.walkedDistanceM + 20.0, 10.0, afterRoad);
            if (next == null || next.nodeId == spokes.nodeId || next.roundabout
                    || next.outgoingBearingsDeg == null || next.outgoingBearingsDeg.length < 2
                    || next.walkedDistanceM <= spokes.walkedDistanceM + 1.0
                    || Math.abs(next.walkedDistanceM - targetDist) > maxDistErr) {
                break;
            }
            int[] nextRel = relativeAngles(next);
            int nextIdx = pickExitSpoke(next, nextRel, maneuver, effectiveIcon);
            if (nextIdx < 0) {
                spokes = next;
                relAngles = nextRel;
                n = next.outgoingBearingsDeg.length;
                continue;
            }
            spokes = next;
            relAngles = nextRel;
            n = next.outgoingBearingsDeg.length;
            chosenIdx = nextIdx;
        }
        if (chosenIdx < 0) {
            return MatchResult.fail("exit_contradiction:n=" + spokes.nodeId);
        }

        int mainRel = relAngles[chosenIdx];
        int mask = StockTurn.maskFromAnglesAndMain(relAngles, mainRel);
        int dirType = StockTurn.directionFromAngle(mainRel);

        byte[] lanes = null;
        RoadGraphSource.EdgeMatch approach = spokes.approachEdge != null ? spokes.approachEdge : snapped;
        if (approach.laneCount >= 1 && approach.laneCount <= 8 && approach.laneAngles != null) {
            lanes = buildMapLanes(approach, snapped, mainRel, effectiveIcon);
        }

        String snappedName = snapped.roadName != null && !snapped.roadName.isEmpty()
                ? snapped.roadName
                : (approach.roadName != null ? approach.roadName : "");
        String exitName = (spokes.outgoingRoadNames != null && chosenIdx < spokes.outgoingRoadNames.length
                && spokes.outgoingRoadNames[chosenIdx] != null)
                ? spokes.outgoingRoadNames[chosenIdx] : "";
        boolean exitTun = spokes.outgoingLinkAttrs != null
                && chosenIdx < spokes.outgoingLinkAttrs.length
                && (spokes.outgoingLinkAttrs[chosenIdx] & RoadGraphSource.ATTR_TUNNEL) != 0;

        String diag = "node=" + spokes.nodeId
                + ",walk=" + Math.round(spokes.walkedDistanceM)
                + ",xte=" + Math.round(snapped.crossTrackErrorM)
                + ",spokes=" + n
                + ",mainRel=" + mainRel
                + ",mask=0x" + Integer.toHexString(mask)
                + (spokes.roundabout ? ",rot=1" : "")
                + (exitTun ? ",tun=1" : "")
                + (lanes != null ? ",mapLanes=" + approach.laneCount : "");
        String exitLabel = exitName.trim();
        String label = exitTun && exitLabel.length() > 2 && exitLabel.endsWith("터널")
                ? exitLabel : approach.intersectionName;
        return new MatchResult(true, mask, mainRel, dirType, lanes, diag, snappedName, exitName,
                label, spokes.roundabout, exitTun);
    }

    /** Name shown with a turn. The phone's own signpost text ("신천동, 광명", "OO 방면") is what the driver reads on the
     * road, so it wins; the map's intersection name is only used when the phone gave nothing or only a bare
     * maneuver word. With stock matching off the phone text is passed through unchanged. */
    public static String displayLabel(String phoneLabel, String stockLabel, boolean stockEnabled) {
        if (!stockEnabled) return phoneLabel == null ? "" : phoneLabel;
        String phone = phoneLabel == null ? "" : phoneLabel.trim();
        boolean bare = phone.isEmpty() || phone.equals("직진") || phone.equals("좌회전")
                || phone.equals("우회전") || phone.equals("유턴");
        if (!bare) return phoneLabel;
        return stockLabel == null ? "" : stockLabel;
    }

    private static String usableRoadName(String text) {
        if (text == null) return null;
        String name = text.trim();
        return name.endsWith("방면") || name.endsWith("방향") ? null : name;
    }

    private RoadGraphSource activeSource() {
        for (int i = 0; i < sources.length; i++) {
            if (sources[i] != null && sources[i].isAvailable()) return sources[i];
        }
        return null;
    }

    private static boolean isRoundaboutManeuver(Maneuver m, int icon) {
        if ((icon >= 0x60 && icon <= 0x6b) || (icon >= 0xc0 && icon <= 0xcb)) return true;
        return m != null && (m.junctionType == 1 || m.type == 6 || m.type == 7
                || m.type == 18 || m.type == 19 || (m.type >= 28 && m.type <= 46));
    }

    private static boolean directionSignCompatible(int expectedAngle, int candidateRel) {
        if (expectedAngle == Maneuver.UNKNOWN_ANGLE) return true;
        if (Math.abs(expectedAngle) >= 160) return Math.abs(candidateRel) >= 130;
        if (expectedAngle >= 25 && expectedAngle <= 155) return candidateRel > -10;
        if (expectedAngle <= -25 && expectedAngle >= -155) return candidateRel < 10;
        return true;
    }

    private static int[] relativeAngles(RoadGraphSource.NodeSpokes spokes) {
        int[] rel = new int[spokes.outgoingBearingsDeg.length];
        for (int i = 0; i < rel.length; i++) {
            rel[i] = VehiclePose.signedRelativeDeg(spokes.outgoingBearingsDeg[i], spokes.incomingHeadingDeg);
        }
        return rel;
    }

    private int pickExitSpoke(
            RoadGraphSource.NodeSpokes spokes,
            int[] relAngles,
            Maneuver maneuver,
            int effectiveIcon) {
        int n = relAngles.length;
        int expectedAngle = expectedTurnAngle(maneuver, effectiveIcon);
        String afterNorm = CompactMapPackReader.normalizeRoad(maneuver != null ? usableRoadName(maneuver.afterRoad) : null);

        // First try afterRoad match within plausible angular window (<= 60 deg & compatible side).
        if (!afterNorm.isEmpty()) {
            int bestNameIdx = -1;
            int bestNameAngleErr = 999;
            for (int i = 0; i < n; i++) {
                String outNorm = CompactMapPackReader.normalizeRoad(
                        spokes.outgoingRoadNames != null && i < spokes.outgoingRoadNames.length
                                ? spokes.outgoingRoadNames[i] : "");
                if (!outNorm.isEmpty() && (outNorm.equals(afterNorm) || outNorm.contains(afterNorm) || afterNorm.contains(outNorm))) {
                    if (!directionSignCompatible(expectedAngle, relAngles[i])) continue;
                    int err = expectedAngle == Maneuver.UNKNOWN_ANGLE ? 0
                            : (int) VehiclePose.angularDiffDeg(relAngles[i], expectedAngle);
                    if (err <= 60 && err < bestNameAngleErr) {
                        bestNameAngleErr = err;
                        bestNameIdx = i;
                    }
                }
            }
            if (bestNameIdx >= 0) return bestNameIdx;
        }

        // Next, for roundabouts with explicit exit number, walk exits in rotary travel order.
        if (spokes.roundabout && maneuver != null && maneuver.roundaboutExit >= 1 && maneuver.roundaboutExit <= n) {
            boolean cw = maneuver.drivingSide == 1;
            int[] order = new int[n];
            int[] keys = new int[n];
            for (int i = 0; i < n; i++) {
                order[i] = i;
                int a = ((relAngles[i] % 360) + 360) % 360;
                int k = cw ? ((a - 180 + 360) % 360) : ((180 - a + 360) % 360);
                keys[i] = k == 0 ? 360 : k;
            }
            for (int i = 1; i < n; i++) {
                int oi = order[i];
                int ki = keys[i];
                int j = i - 1;
                while (j >= 0 && keys[j] > ki) {
                    order[j + 1] = order[j];
                    keys[j + 1] = keys[j];
                    j--;
                }
                order[j + 1] = oi;
                keys[j + 1] = ki;
            }
            int cand = order[maneuver.roundaboutExit - 1];
            if (expectedAngle == Maneuver.UNKNOWN_ANGLE
                    || VehiclePose.angularDiffDeg(relAngles[cand], expectedAngle) <= 60.0) {
                return cand;
            }
        }

        if (expectedAngle == Maneuver.UNKNOWN_ANGLE) return n == 1 ? 0 : -1;

        double maxErr = spokes.roundabout ? 55.0 : 45.0;
        int bestIdx = -1;
        double bestErr = 999.0;
        for (int i = 0; i < n; i++) {
            if (!directionSignCompatible(expectedAngle, relAngles[i])) continue;
            double err = VehiclePose.angularDiffDeg(relAngles[i], expectedAngle);
            if (err <= maxErr && err < bestErr) {
                bestErr = err;
                bestIdx = i;
            }
        }
        if (bestIdx >= 0 || spokes.roundabout) return bestIdx;

        // Phone turn angles are coarse (a ramp often reports 90 degrees while the
        // map geometry is 35).  When exactly one branch leaves on the turn side
        // and it is within WIDE_UNIQUE_ERR_DEG of the phone angle, take it; two
        // or more candidates stay unresolved.
        int onlyIdx = -1;
        int sideCount = 0;
        for (int i = 0; i < n; i++) {
            if (Math.abs(relAngles[i]) < 15 || !directionSignCompatible(expectedAngle, relAngles[i])) continue;
            sideCount++;
            if (VehiclePose.angularDiffDeg(relAngles[i], expectedAngle) <= WIDE_UNIQUE_ERR_DEG) onlyIdx = i;
        }
        return sideCount == 1 ? onlyIdx : -1;
    }

    private static int expectedTurnAngle(Maneuver m, int icon) {
        if (m != null && m.exitAngle != Maneuver.UNKNOWN_ANGLE) {
            int a = m.exitAngle;
            if (a > 180 && a <= 360) a -= 360;
            return a;
        }
        if ((icon >= 0x60 && icon <= 0x6b) || (icon >= 0xc0 && icon <= 0xcb)) {
            if (icon == 0x60 || icon == 0xc1) return 0;
            int d = StockTurn.directionForIcon(icon);
            return d <= 24 ? (int) Math.round(d * 7.5) : (int) Math.round((d - 48) * 7.5);
        }
        switch (icon) {
            case 0x41: case ClusterIcon.IC_ENTER_C: case ClusterIcon.IC_EXIT_C:
            case ClusterIcon.OVERPASS_ENTRY_R: case ClusterIcon.OVERPASS_ENTRY_LC:
            case ClusterIcon.UNDERPASS_ENTRY_R: case ClusterIcon.UNDERPASS_ENTRY_LC:
            case ClusterIcon.OVERPASS_SIDE_L: case ClusterIcon.OVERPASS_SIDE_R:
            case ClusterIcon.UNDERPASS_SIDE_L: case ClusterIcon.UNDERPASS_SIDE_R:
                return 0;
            case 0x42: case 0x90: case ClusterIcon.IC_ENTER_R: case ClusterIcon.IC_EXIT_R:
                return 45;
            case 0x43:
                return 90;
            case 0x44:
                return 135;
            case 0x45:
                return -135;
            case 0x46: case ClusterIcon.UNPROTECTED_LEFT:
                return -90;
            case 0x47: case 0x91: case ClusterIcon.IC_ENTER_L: case ClusterIcon.IC_EXIT_L:
                return -45;
            case 0x48: case 0x49:
                return 180;
            default:
                return Maneuver.UNKNOWN_ANGLE;
        }
    }

    private static byte[] buildMapLanes(
            RoadGraphSource.EdgeMatch edge,
            RoadGraphSource.EdgeMatch snapped,
            int mainRelDeg,
            int icon) {
        if (snapped == null || snapped.crossTrackErrorM > 20.0 || snapped.confidence < 0.50f) return null;
        int count = edge.laneCount;
        if (count < 1 || count > 8 || edge.laneAngles == null || edge.laneAngles.length < count) return null;
        boolean[] rec = new boolean[count];
        int populated = 0;
        int matched = 0;
        boolean needTurnArrow = Math.abs(mainRelDeg) >= 30;
        boolean sawCompatibleTurn = false;
        for (int i = 0; i < count; i++) {
            int[] angles = edge.laneAngles[i];
            if (angles == null || angles.length == 0) continue;
            populated++;
            for (int a : angles) {
                if (VehiclePose.angularDiffDeg(a, mainRelDeg) <= 35.0) {
                    rec[i] = true;
                    matched++;
                    if (needTurnArrow) {
                        if (Math.abs(mainRelDeg) >= 150) {
                            if (Math.abs(a) >= 135) sawCompatibleTurn = true;
                        } else if ((mainRelDeg > 0 && a >= 25) || (mainRelDeg < 0 && a <= -25)) {
                            sawCompatibleTurn = true;
                        }
                    }
                    break;
                }
            }
        }
        if (populated == 0 || matched == 0 || (needTurnArrow && !sawCompatibleTurn)) return null;
        byte[] frame = StockIdleLaneMerger.encodeMulti(count, edge.laneAngles, rec, icon, mainRelDeg);
        byte[] clr = LaneFrame.clear();
        if (frame.length == clr.length && java.util.Arrays.equals(frame, clr)) return null;
        return frame;
    }
}
