package kr.gen5w.hud;

/**
 * Pure V039 Navi::CLUSTER::Turn::CInformation builder (libExSLNavi.so).
 * Far maneuvers preserve the Korean icon code; near maneuvers switch with
 * hysteresis (<= 400m enter, > 550m exit) to stock main-guide SetCase* geometry.
 */
public final class StockTurn {
    private StockTurn() {}

    public static final long NEAR_ENTER_M = 400L;
    public static final long NEAR_EXIT_M = 550L;
    public static final int COMBI_NONE = 0;

    public static final int DISPLAY_TURN = 0x0d;
    public static final int DISPLAY_EXP_EXIT_RIGHT = 0x11;
    public static final int DISPLAY_EXP_EXIT_LEFT = 0x12;
    public static final int DISPLAY_FORK = 0x10;
    public static final int DISPLAY_FORK_Y = 0x19;
    public static final int DISPLAY_UTURN = 0x1f;
    public static final int DISPLAY_ROTARY_CCW = 0x20;
    public static final int DISPLAY_ROTARY_CW = 0x21;
    public static final int DISPLAY_OVERPASS_RIGHT = 0x2b;
    public static final int DISPLAY_OVERPASS_LEFT = 0x2c;
    public static final int DISPLAY_UNDERPASS_RIGHT = 0x2d;
    public static final int DISPLAY_UNDERPASS_LEFT = 0x2e;

    public static final class Frame {
        public final int displayType;
        public final int sideStreet;
        public final int directionType;
        public final float directionDegrees;
        public final int combiSideStreet;
        public final boolean near;
        /** Dedicated F2 icon for a road feature confirmed by the map. */
        public final int roadFeatureIcon;

        public Frame(int displayType, int sideStreet, int directionType, int combiSideStreet, boolean near) {
            this(displayType, sideStreet, directionType, combiSideStreet, near, ClusterIcon.NONE);
        }

        private Frame(int displayType, int sideStreet, int directionType, int combiSideStreet, boolean near,
                      int roadFeatureIcon) {
            this.displayType = displayType;
            this.sideStreet = sideStreet;
            this.directionType = directionType;
            this.directionDegrees = directionType * 7.5f;
            this.combiSideStreet = combiSideStreet;
            this.near = near;
            this.roadFeatureIcon = roadFeatureIcon;
        }

        public Frame withRoadFeatureIcon(int icon) {
            return new Frame(displayType, sideStreet, directionType, combiSideStreet, near, icon);
        }
    }

    /** Stable maneuver identity for resetting near/far hysteresis on turn transitions. */
    public static String maneuverKey(Maneuver m, int icon, String road) {
        String r = road != null ? road : (m != null && m.afterRoad != null ? m.afterRoad : "");
        int comp = m != null ? m.component : -1;
        int idx = m != null ? m.index : -1;
        int type = m != null ? m.type : -1;
        return comp + "|" + idx + "|" + type + "|" + icon + "|" + r;
    }

    /** 400m enter / 550m exit hysteresis matching real stock switching between 700m and 400m. */
    public static boolean near(long meters, boolean previousNear) {
        if (meters < 0) return false;
        return previousNear ? meters <= NEAR_EXIT_M : meters <= NEAR_ENTER_M;
    }

    public static Frame build(Maneuver m, int icon, long meters, boolean previousNear) {
        if (icon <= 0) return new Frame(TurnFrame.TBT_DISPLAY_IDLE, 0, 0, COMBI_NONE, false);
        int farDisplayType = TurnFrame.tbtDisplayType(icon);
        boolean isNear = near(meters, previousNear);
        if (isDestWaypoint(m, icon)) {
            return new Frame(farDisplayType, 0, 0, COMBI_NONE, isNear);
        }
        if (!isNear) {
            return new Frame(farDisplayType, 0, 0, COMBI_NONE, false);
        }
        // Toll keeps its far icon with empty sideStreet/direction/combi (SetCaseTunnelToll).
        if (icon == ClusterIcon.TOLL) {
            return new Frame(farDisplayType, 0, 0, COMBI_NONE, true);
        }
        // A phone turn whose text names a tunnel keeps the phone's own icon. 0.3.123-0.3.126 replaced it with
        // 0xb0 here, which is the stock FERRY glyph (the car drew a boat 400 m before a tunnel), and no stock
        // evidence names a tunnel glyph. The separate tunnel indicator (PE_00, GuidanceSession) still follows
        // ClusterIcon.tunnelAhead.
        // Grade-separated overpasses/underpasses (SetCaseOverPass 0x02d7c362 / SetCaseUnderPass 0x02d7c3ca):
        // 0x2b/0x2d = overpass/underpass on the right (entry R dir=12, side L dir=36);
        // 0x2c/0x2e = overpass/underpass on the left (entry LC dir=36, side R dir=12).
        if (icon == ClusterIcon.OVERPASS_ENTRY_R) {
            return new Frame(DISPLAY_OVERPASS_RIGHT, 0, 12, COMBI_NONE, true);
        }
        if (icon == ClusterIcon.OVERPASS_SIDE_L) {
            return new Frame(DISPLAY_OVERPASS_RIGHT, 0, 36, COMBI_NONE, true);
        }
        if (icon == ClusterIcon.OVERPASS_ENTRY_LC) {
            return new Frame(DISPLAY_OVERPASS_LEFT, 0, 36, COMBI_NONE, true);
        }
        if (icon == ClusterIcon.OVERPASS_SIDE_R) {
            return new Frame(DISPLAY_OVERPASS_LEFT, 0, 12, COMBI_NONE, true);
        }
        if (icon == ClusterIcon.UNDERPASS_ENTRY_R) {
            return new Frame(DISPLAY_UNDERPASS_RIGHT, 0, 12, COMBI_NONE, true);
        }
        if (icon == ClusterIcon.UNDERPASS_SIDE_L) {
            return new Frame(DISPLAY_UNDERPASS_RIGHT, 0, 36, COMBI_NONE, true);
        }
        if (icon == ClusterIcon.UNDERPASS_ENTRY_LC) {
            return new Frame(DISPLAY_UNDERPASS_LEFT, 0, 36, COMBI_NONE, true);
        }
        if (icon == ClusterIcon.UNDERPASS_SIDE_R) {
            return new Frame(DISPLAY_UNDERPASS_LEFT, 0, 12, COMBI_NONE, true);
        }
        // Highway exits use SetCaseExpExit. The unspecified centre exit can represent
        // more than one stock RG item, so retain its explicit projection icon.
        if (icon == ClusterIcon.IC_EXIT_R || (m != null && m.type == 23)) {
            return new Frame(DISPLAY_EXP_EXIT_RIGHT, 0, 12, COMBI_NONE, true);
        }
        if (icon == ClusterIcon.IC_EXIT_L || (m != null && m.type == 22)) {
            return new Frame(DISPLAY_EXP_EXIT_LEFT, 0, 36, COMBI_NONE, true);
        }
        if (icon == ClusterIcon.IC_EXIT_C || icon == ClusterIcon.FERRY) {
            return new Frame(farDisplayType, 0, 0, COMBI_NONE, true);
        }
        // Stock RG items 0x17..0x19 enter SetCaseTurnPoint when near.
        if (icon == ClusterIcon.IC_ENTER_C || icon == ClusterIcon.IC_ENTER_R || icon == ClusterIcon.IC_ENTER_L) {
            int angle = m == null ? Maneuver.UNKNOWN_ANGLE : m.exitAngle;
            if (angle == Maneuver.UNKNOWN_ANGLE || normalize(angle) == 0) {
                if (icon == ClusterIcon.IC_ENTER_R) angle = 45;
                else if (icon == ClusterIcon.IC_ENTER_L) angle = -45;
                else angle = 0;
            }
            int[] spokes = m != null && m.hasJunctionElementAngles ? m.junctionElementAngles : null;
            return new Frame(DISPLAY_TURN, maskFromAnglesAndMain(spokes, angle),
                    directionFromAngle(angle), COMBI_NONE, true);
        }
        // Service/rest area (SetCaseServiceArea): stock draws turn+mask only when geometry is known.
        if (icon == ClusterIcon.REST_AREA || icon == ClusterIcon.DROWSY_SHELTER) {
            if (m != null && m.hasJunctionElementAngles) {
                return new Frame(DISPLAY_TURN, mask(m, icon), direction(m, icon), COMBI_NONE, true);
            }
            return new Frame(farDisplayType, 0, 0, COMBI_NONE, true);
        }
        // Roundabouts (SetCaseRotary): exclude type 47..50 (sharp/slight turns).
        if (isRotary(m, icon)) {
            boolean cw = (m != null && m.drivingSide == 1) || (icon >= 0xc0 && icon <= 0xcb);
            return new Frame(cw ? DISPLAY_ROTARY_CW : DISPLAY_ROTARY_CCW, mask(m, icon), direction(m, icon), COMBI_NONE, true);
        }
        // U-turns (SetCaseTurnPoint 0x1f).
        if (icon == 0x48 || icon == 0x49 || (m != null && m.type == 4)) {
            boolean lhd = icon == 0x49 || (m != null && m.drivingSide == 1);
            return new Frame(DISPLAY_UTURN, 0, lhd ? 12 : 36, COMBI_NONE, true);
        }
        // Forks / Keep left-right (SetImprovedArrowTypeFork / SetCaseTurnPoint).
        if (icon == AaNavigationParser.FORK_LEFT || icon == AaNavigationParser.FORK_RIGHT
                || (m != null && (m.type == 52 || m.type == 53 || m.type == 13 || m.type == 14))) {
            if (m != null && m.hasJunctionElementAngles) {
                return new Frame(DISPLAY_TURN, mask(m, icon), direction(m, icon), COMBI_NONE, true);
            }
            boolean left = icon == AaNavigationParser.FORK_LEFT || (m != null && (m.type == 52 || m.type == 13));
            return new Frame(DISPLAY_FORK_Y, 0, left ? 36 : 12, COMBI_NONE, true);
        }
        // Ordinary turn (SetCaseTurnPoint 0x0d TURN).
        return new Frame(DISPLAY_TURN, mask(m, icon), direction(m, icon), COMBI_NONE, true);
    }

    /** Distance of a map toll plaza that comes before the phone's next maneuver (stock lists it as its own
     * guidance point), or -1 when the phone's maneuver is nearer or is the toll itself. */
    public static long tollBeforeManeuver(boolean want, long tollMeters, int phoneIcon, long phoneMeters) {
        if (!want || tollMeters < 0L || phoneIcon <= 0 || phoneIcon == ClusterIcon.TOLL) return -1L;
        if (phoneMeters >= 0L && phoneMeters <= tollMeters + 20L) return -1L;
        return tollMeters;
    }

    /** Whether a new toll distance changes what is drawn: the toll is drawn now, or was at the last turn write. */
    public static boolean tollRedrawNeeded(boolean drawn, boolean want, long tollMeters, int phoneIcon, long phoneMeters) {
        return drawn || tollBeforeManeuver(want, tollMeters, phoneIcon, phoneMeters) >= 0L;
    }

    public static int displayType(Maneuver m) {
        return build(m, ClusterIcon.of(m), 0L, true).displayType;
    }

    public static int mask(Maneuver m) {
        return mask(m, ClusterIcon.of(m));
    }

    public static int mask(Maneuver m, int icon) {
        if (ignoreTurnAngle(m)) return maskForIcon(icon);
        if (m != null && m.hasJunctionElementAngles && m.junctionElementAngles.length > 0) {
            return maskFromAnglesAndMain(m.junctionElementAngles, m.exitAngle);
        }
        if (m != null && m.exitAngle != Maneuver.UNKNOWN_ANGLE) {
            return maskFromAnglesAndMain(new int[]{0}, m.exitAngle);
        }
        return maskForIcon(icon);
    }

    public static int direction(Maneuver m) {
        return direction(m, ClusterIcon.of(m));
    }

    public static int direction(Maneuver m, int icon) {
        if (m != null && m.exitAngle != Maneuver.UNKNOWN_ANGLE && !ignoreTurnAngle(m)) {
            return directionFromAngle(m.exitAngle);
        }
        return directionForIcon(icon);
    }

    /** On an ordinary intersection, a reported left/right turn owns its side. */
    private static boolean ignoreTurnAngle(Maneuver m) {
        if (m == null || m.junctionType > 0 || (m.type != 1 && m.type != 2)
                || m.exitAngle == Maneuver.UNKNOWN_ANGLE) return false;
        int angle = normalize(m.exitAngle);
        return m.type == 1 ? angle <= 180 : angle == 0 || angle >= 180;
    }

    public static int combi(Maneuver m) {
        return COMBI_NONE;
    }

    /** SetSideStreetBit at libExSLNavi.so:0x02d7ba2c (non-main elements skip [168, 192]). */
    public static int maskFromAngles(int... angles) {
        return maskFromAnglesAndMain(angles, Maneuver.UNKNOWN_ANGLE);
    }

    /** SetSideStreetBit with explicit route exit angle (main [168..179]->0x80, [180..192]->0x100). */
    public static int maskFromAnglesAndMain(int[] angles, int mainExitAngle) {
        int mask = 0;
        if (angles != null) {
            for (int i = 0; i < angles.length; i++) {
                mask |= spokeBit(angles[i], false);
            }
        }
        if (mainExitAngle != Maneuver.UNKNOWN_ANGLE) {
            mask |= spokeBit(mainExitAngle, true);
        }
        return mask & 0x7fff;
    }

    /**
     * CorrectMainAngle at libExSLNavi.so:0x02d7b7dc, which stock runs on the exit angles before SetSideStreetBit so
     * that every road keeps its own spoke. A keep-right/left code puts the route exit at least 22 degrees to its side
     * and a straight code draws it at 0; two exits of one spoke are pushed 22 degrees apart, the one farther from the
     * spoke's centre moving outwards. Car log 2026-12-24 08:38 (고척교): keep right, exits at -2 and +8 degrees, was
     * drawn as a bare straight arrow (mask 0x1) without this step.
     * @param icon cluster turn code 0x41..0x47 or 0x4c; the angles of any other code are returned unchanged
     */
    public static int[] correctedAngles(int[] angles, int main, int icon) {
        if (icon != 0x4c && (icon < 0x41 || icon > 0x47)) return angles;
        int count = angles.length;
        int[] a = new int[count], saved = new int[count], slots = new int[16];
        java.util.Arrays.fill(slots, -1);
        for (int i = 0; i < count; i++) a[i] = normalize(angles[i]);
        int direction = directionForIcon(icon), lean = 0;
        if (direction == 0 && a[main] >= 11 && a[main] <= 349) {
            lean = a[main] > 179 ? a[main] - 360 : a[main];
            a[main] = 0;
        } else if ((direction == 6 || direction == 42) && (a[main] < 23 || a[main] >= 339)) {
            a[main] = direction == 6 ? 22 : 338;
        }
        for (int n = 0; n < count; n++) {
            int i = n == 0 ? main : n <= main ? n - 1 : n; // the route exit first, as in stock
            boolean ahead = a[i] < 12 || a[i] > 348;
            int k = ahead ? -1 : spoke(a[i]);
            if (!ahead && k < 0) continue;
            int off = !ahead ? a[i] - (k + 1) * 45 / 2 : a[i] > 348 ? a[i] - 360 : a[i];
            int other = slots[k + 1];
            if (other < 0) {
                slots[k + 1] = i;
                saved[i] = off;
            } else if (ahead && direction == 0) {
                int side = lean != 0 ? -lean : off - saved[other];
                a[i] += side > 0 ? 22 : side < 0 ? -22 : 0;
            } else if (Math.abs(off) > Math.abs(saved[other]) || !ahead && Math.abs(off) == Math.abs(saved[other])) {
                a[i] += off > 0 ? 22 : -22;
            } else {
                a[other] += saved[other] > 0 ? 22 : -22;
            }
        }
        for (int i = 0; i < count; i++) a[i] = normalize(a[i]);
        return a;
    }

    /** Returns stock directionType (7.5-degree units) for the route exit. */
    public static int directionFromAngle(int angle) {
        if (angle == Maneuver.UNKNOWN_ANGLE) return 0;
        int a = normalize(angle);
        if (a == 180) return 24;
        if (a < 12 || a > 348) return 0;
        if (a >= 168 && a <= 179) return 21;
        if (a >= 180 && a <= 192) return 27;
        int k = spoke(a);
        return k < 0 ? 0 : (k + 1) * 3;
    }

    /**
     * A phone keep-left/right fork (shape FORK_Y, direction 36 = left, 12 = right) may be upgraded to a map-derived turn
     * only when the map's main exit leans to the same side by at least one direction step (12 degrees). Car log
     * 2026-12-10 09:52: a keep-right fork whose two map branches were both within 12 degrees of straight was replaced
     * by a straight arrow (direction 0), hiding the side the phone announced.
     * @param baseDirection direction of the phone-derived fork frame (12 right, 36 left)
     * @param mainExitAngleDeg map main exit angle relative to the approach, positive = right
     */
    public static boolean forkSideAgrees(int baseDirection, int mainExitAngleDeg) {
        if (baseDirection > 0 && baseDirection < 24) return mainExitAngleDeg >= 12;
        if (baseDirection > 24 && baseDirection < 48) return mainExitAngleDeg <= -12;
        return true;
    }

    /**
     * Same question with the map's whole junction: the phone's keep side also agrees when the map shows another
     * branch on the opposite side of the route exit. Car logs 2026-12-11 16:07 (장곡지하차도) and 2026-12-13 08:19
     * (신길지하차도): a keep-left into an underpass, map mask 0x3 = route straight (bit 0) plus a branch at 12..34
     * degrees right (bit 1). The exit itself is straight, so the lean test above kept the generic Y and the HUD drew a
     * fork where the road actually continues straight past a right-hand exit. Both branches quantised to the same
     * spoke (2026-12-10 09:52, mask 0x1) still keep the fork.
     * @param mask map side-street mask (SetSideStreetBit) including the route exit
     */
    public static boolean forkSideAgrees(int baseDirection, int mask, int mainExitAngleDeg) {
        if (forkSideAgrees(baseDirection, mainExitAngleDeg)) return true;
        boolean right = baseDirection > 0 && baseDirection < 24;
        boolean left = baseDirection > 24 && baseDirection < 48;
        if (!right && !left) return true;
        int mainBit = spokeBit(mainExitAngleDeg, true);
        if (mainBit == 0) return false;
        int mainPos = spokePosition(mainBit);
        int others = mask & 0x7fff & ~mainBit;
        for (int bit = 0; bit < 15; bit++) {
            if ((others & (1 << bit)) == 0) continue;
            int pos = spokePosition(1 << bit);
            if (left ? pos > mainPos : pos < mainPos) return true;
        }
        return false;
    }

    /** Signed spoke order, clockwise from straight: bit 0 = 0, bits 1..7 = right (+1..+7), bits 8..14 = left (-7..-1). */
    private static int spokePosition(int bit) {
        int index = Integer.numberOfTrailingZeros(bit);
        if (index == 0) return 0;
        return index <= 7 ? index : index - 15;
    }

    /** Safe fallback when the phone omitted junction angles. */
    public static int maskForIcon(int icon) {
        switch (icon) {
            case 0x42: case 0x90: case 0x61: case 0x62: case 0xc2: return 0x0005;
            case 0x43: case 0x63: case 0xc3: case 0x71: case 0xa4: return 0x0011;
            case 0x44: case 0x64: case 0x65: case 0xc4: case 0xc5: return 0x0041;
            case 0x45: case 0x67: case 0x68: case 0xc7: case 0xc8: return 0x0201;
            case 0x46: case 0x4c: case 0x69: case 0xc9: case 0x72: case 0xa5: return 0x0801;
            case 0x47: case 0x91: case 0x6a: case 0x6b: case 0xca: case 0xcb: return 0x2001;
            case 0x48: case 0x49: case 0x66: case 0xc6: return 0x0101;
            // No stock mapping means no evidence-based spoke.  A guessed
            // straight lane is unsafe because it is sent to the cluster.
            default: return 0;
        }
    }

    public static int directionForIcon(int icon) {
        switch (icon) {
            case 0x42: case 0x90: case 0x61: case 0x62: case 0xc2: return 6;
            case 0x43: case 0x63: case 0xc3: case 0x71: case 0xa4: return 12;
            case 0x44: case 0x64: case 0x65: case 0xc4: case 0xc5: return 18;
            case 0x45: case 0x67: case 0x68: case 0xc7: case 0xc8: return 30;
            case 0x46: case 0x4c: case 0x69: case 0xc9: case 0x72: case 0xa5: return 36;
            case 0x47: case 0x91: case 0x6a: case 0x6b: case 0xca: case 0xcb: return 42;
            case 0x48: case 0x49: case 0x66: case 0xc6: return 24;
            default: return 0;
        }
    }

    /** Caps the dynamic guide distance at NEAR_ENTER_M when entering near view. */
    public static long guideDistance(long entryMeters) {
        if (entryMeters <= 0L) return NEAR_ENTER_M;
        return Math.min(NEAR_ENTER_M, entryMeters);
    }

    /** Stock CJunctionViewGuidance::GetRemainDistRatio + SetCase* (10..1 draining in near view, 0x0f far/idle). */
    public static int remainRatio(long meters, boolean near, long guideDistMeters) {
        if (!near || meters < 0) return 0x0f;
        long guide = guideDistMeters > 0L ? guideDistMeters : NEAR_ENTER_M;
        int elapsedPct = meters >= guide ? 0
                : (int) Math.min(100L, 100L - Math.min(100L, (meters * 100L) / guide));
        int remPct = 100 - Math.min(100, elapsedPct);
        return remPct <= 9 ? 1 : Math.min(10, remPct / 10);
    }

    public static int remainRatio(long meters) {
        return remainRatio(meters, meters >= 0 && meters <= NEAR_ENTER_M, NEAR_ENTER_M);
    }

    public static boolean isDestWaypoint(Maneuver m, int icon) {
        if (icon == 0x70 || icon == 0x71 || icon == 0x72) return true;
        if (m == null) return false;
        return m.type == 10 || m.type == 12 || m.type == 24 || m.type == 25;
    }

    private static boolean isRotary(Maneuver m, int icon) {
        if ((icon >= 0x60 && icon <= 0x6b) || (icon >= 0xc0 && icon <= 0xcb)) return true;
        if (m == null) return false;
        if (m.junctionType == 1) return true;
        return m.type == 6 || m.type == 7 || m.type == 18 || m.type == 19 || (m.type >= 28 && m.type <= 46);
    }

    private static boolean isRoundaboutIcon(int icon) {
        return (icon >= 0x60 && icon <= 0x6b) || (icon >= 0xc0 && icon <= 0xcb);
    }

    private static int spokeBit(int angle, boolean isMain) {
        if (angle == Maneuver.UNKNOWN_ANGLE) return 0;
        int a = normalize(angle);
        if (a < 12 || a > 348) return 1;
        if (a >= 168 && a <= 192) {
            if (!isMain) return 0;
            return a <= 179 ? 0x0080 : 0x0100;
        }
        int k = spoke(a);
        return k < 0 ? 0 : (1 << (k < 7 ? k + 1 : k));
    }

    private static int normalize(int a) {
        int n = a % 360;
        return n < 0 ? n + 360 : n;
    }

    private static int spoke(int a) {
        final int[] edges = {12, 34, 57, 79, 102, 124, 147, 169, 192, 214, 237, 259, 282, 304, 327, 349};
        for (int k = 0; k < 15; k++) {
            if (a >= edges[k] && a < edges[k + 1]) {
                return k == 7 ? -1 : k;
            }
        }
        return -1;
    }
}
