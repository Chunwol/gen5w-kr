package kr.gen5w.hud;

/** Stock NavigationCluster.updateTPTurnListNew payload (TP list, not CAN).
 * Header F2; byte 1 is icon-field count; bytes 2..4 are three icon IDs;
 * road-name UTF-16LE starts at byte 5. The stock buffer is 87 bytes.
 */
public final class TurnFrame {
    public static final int ICON_STRAIGHT = 0x41;
    /** Far maneuvers keep their real icon by default; optional in-car toggle restores stock 3 km rule. */
    public static final long FAR_STRAIGHT_THRESHOLD_M = Long.MAX_VALUE;
    public static final long STOCK_FAR_STRAIGHT_THRESHOLD_M = 3000L;
    private static volatile long farStraightThresholdM = FAR_STRAIGHT_THRESHOLD_M;

    public static long farStraightThresholdMeters() {
        return farStraightThresholdM;
    }

    public static void setFarStraightThresholdMeters(long meters) {
        farStraightThresholdM = meters < 0L ? FAR_STRAIGHT_THRESHOLD_M : meters;
    }
    public static final int SCALE_METER = 0;
    public static final int SCALE_KILOMETER = 1;
    public static final int DIST_ERR_OK = 0;
    public static final int DIST_ERR_NO_DECIMAL = -2;
    public static final int DIST_ERR_UNKNOWN = -3;
    public static final int BAR_ERR_OK = 0;
    public static final int BAR_ERR_INVALID = -1;
    public static final int BAR_ERR_HIDDEN = -2;
    public static final int SUB2C_UNIT_METER = 0;
    public static final int SUB2C_UNIT_KILOMETER = 1;
    public static final int SUB2C_UNIT_NONE = 0;
    public static final int SUB2C_UNIT_INVALID = 15;
    public static final int SUB2C_FRAC_INVALID = 15;
    public static final int SUB2C_INT_INVALID = 65535;
    /** Stock V039 com.mnsoft.navi idle TBT_DISPLAY_TYPE (0 is treated as an error/spinner). */
    public static final int TBT_DISPLAY_IDLE = 8;

    private TurnFrame() {}

    /** Maps GuidanceSession's clear code (<= 0) to stock idle displayType=8 instead of invalid 0. */
    public static int tbtDisplayType(int icon) {
        return icon > 0 ? icon : TBT_DISPLAY_IDLE;
    }

    /** Projection code 0x40 ("no direction") draws the cluster's loading spinner; never send it. */
    public static final int ICON_NO_DIRECTION = 0x40;

    /** Replaces the spinner code with straight-ahead; far turns are replaced when threshold is configured (e.g. 3000m). */
    public static int effectiveIcon(int icon, long distanceMeters) {
        if (icon <= 0) return icon;
        if (icon == ICON_NO_DIRECTION) return ICON_STRAIGHT;
        return distanceMeters > farStraightThresholdM ? ICON_STRAIGHT : icon;
    }

    /**
     * Converts distance in meters to the float value expected by stock
     * NavigationCluster.updateTBTInfo. This follows V039
     * GpmNaviTBTManager.setDistanceValue for a distance supplied in meters.
     * < 1000m uses meters (scale=0); >= 1000m converts to km (scale=1) and clamps
     * to 32767.9f so the downstream signed 16-bit path cannot overflow.
     */
    public static float tbtDistanceValue(long meters) {
        if (meters < 0) return 0f;
        if (meters < 1000L) return (float) meters;
        double km = meters / 1000.0;
        if (km > 32767.9) km = 32767.9;
        return (float) km;
    }

    public static int tbtDistanceScale(long meters) {
        return meters >= 1000L ? SCALE_KILOMETER : SCALE_METER;
    }

    public static int tbtDistanceError(long meters) {
        return meters < 0 ? DIST_ERR_UNKNOWN : DIST_ERR_OK;
    }

    public static int tbtBarGraphError(int icon, long meters, boolean near) {
        if (icon <= 0 || !near || meters < 0) return BAR_ERR_INVALID;
        return BAR_ERR_OK;
    }

    public static int tbtBarGraphError(int icon, long meters) {
        return tbtBarGraphError(icon, meters, meters >= 0 && meters <= StockTurn.NEAR_ENTER_M);
    }

    /** 0..100 (ClusterService rounds /10 into the 4-bit bar); drains like stock remainDistanceRatio in near view. */
    public static int tbtBarGraphLevel(int icon, long meters, boolean near, long guideDistMeters) {
        if (icon <= 0 || !near || meters < 0) return 0;
        int ratio = StockTurn.remainRatio(meters, near, guideDistMeters);
        return (ratio >= 1 && ratio <= 10) ? ratio * 10 : 0;
    }

    public static int tbtBarGraphLevel(int icon, long meters) {
        return tbtBarGraphLevel(icon, meters, meters >= 0 && meters <= StockTurn.NEAR_ENTER_M, StockTurn.NEAR_ENTER_M);
    }

    public static int subInfo2CUnit(long meters) {
        if (meters < 0) return SUB2C_UNIT_INVALID;
        return meters < 1000L ? SUB2C_UNIT_METER : SUB2C_UNIT_KILOMETER;
    }

    /** Largest kilometre value the 16-bit whole field carries is 65534.9 km (65535 = invalid). */
    private static final long SUB2C_MAX_TENTHS = 655349L;

    /** Rounded tenths of a kilometre, saturated before any arithmetic so huge inputs cannot overflow. */
    private static long subInfo2CTenthsTotal(long meters) {
        long bounded = Math.min(meters, SUB2C_MAX_TENTHS * 100L);
        return Math.min(SUB2C_MAX_TENTHS, (bounded + 50L) / 100L);
    }

    public static int subInfo2CTenths(long meters) {
        if (meters < 0) return SUB2C_FRAC_INVALID;
        if (meters < 1000L) return 0;
        return (int) (subInfo2CTenthsTotal(meters) % 10L);
    }

    public static int subInfo2CWhole(long meters) {
        if (meters < 0) return SUB2C_INT_INVALID;
        if (meters < 1000L) return (int) meters;
        return (int) (subInfo2CTenthsTotal(meters) / 10L);
    }

    public static byte[] clear() { return new byte[]{(byte)0xf2, 0}; }
    public static byte[] encode(int[] icons, String name) {
        if (icons == null || icons.length == 0 || icons[0] <= 0 || icons[0] > 0xee) return clear();
        byte[] out = new byte[87];
        out[0] = (byte)0xf2; out[1] = 3;
        for (int i = 0; i < Math.min(3, icons.length); i++) {
            int code = icons[i] == ICON_NO_DIRECTION ? ICON_STRAIGHT : icons[i];
            if (code > 0 && code <= 0xee) out[2+i] = (byte)code;
        }
        writeRoadName(out, name);
        return out;
    }
    /** Replaces only the text portion of an already encoded turn list. */
    public static byte[] withRoadName(byte[] frame, String name) {
        if (frame == null || frame.length != 87 || frame[0] != (byte) 0xf2) return frame;
        byte[] result = frame.clone();
        java.util.Arrays.fill(result, 5, result.length, (byte) 0);
        writeRoadName(result, name);
        return result;
    }

    /** F2 keeps the feature's icon ID even when the main view uses a near display type. */
    public static byte[] withFirstIcon(byte[] frame, int icon) {
        if (frame == null || frame.length != 87 || frame[0] != (byte) 0xf2
                || frame[1] != 3 || frame[2] == 0 || icon <= 0 || icon > 0xee
                || icon == ICON_NO_DIRECTION
                || frame[2] == (byte) icon) return frame;
        byte[] result = frame.clone();
        result[2] = (byte) icon;
        return result;
    }

    /** Korean maneuver label for an active HUD icon when both phone and map road names are empty. */
    public static String fallbackLabel(int icon, boolean tunnel) {
        if (icon <= 0 || icon == ICON_NO_DIRECTION) return "";
        if ((icon == ICON_STRAIGHT || icon == 0xac) && tunnel) return "\ud130\ub110";
        if ((icon >= 0x60 && icon <= 0x6b) || (icon >= 0xc0 && icon <= 0xcb)) return "\ud68c\uc804\uad50\ucc28\ub85c";
        switch (icon) {
            case ICON_STRAIGHT: case 0xac: return "\uc9c1\uc9c4";
            case 0x42: case 0x90: case 0xad: return "\uc6b0\uce21 \ubc29\ud5a5";
            case 0x43: case 0x44: return "\uc6b0\ud68c\uc804";
            case 0x45: case 0x46: return "\uc88c\ud68c\uc804";
            case 0x4c: return "\ube44\ubcf4\ud638 \uc88c\ud68c\uc804";
            case 0x47: case 0x91: case 0xae: return "\uc88c\uce21 \ubc29\ud5a5";
            case 0x48: case 0x49: return "\uc720\ud134";
            case 0x51: case 0x52: return "\uace0\uac00\ucc28\ub3c4 \uc606\uae38";
            case 0x57: case 0x58: return "\uace0\uac00\ucc28\ub3c4 \uc9c4\uc785";
            case 0x54: case 0x55: return "\uc9c0\ud558\ucc28\ub3c4 \uc606\uae38";
            case 0x5a: case 0x5b: return "\uc9c0\ud558\ucc28\ub3c4 \uc9c4\uc785";
            case 0x70: case 0x71: case 0x72: return "\ubaa9\uc801\uc9c0";
            case 0xa0: case 0xa1: case 0xa2: return "\uace0\uc18d\ub3c4\ub85c \uc9c4\uc785";
            case 0xa3: case 0xa4: case 0xa5: return "\uace0\uc18d\ub3c4\ub85c \uc9c4\ucd9c";
            case 0xb0: return "\ud398\ub9ac";
            case 0xb2: return "\uc694\uae08\uc18c";
            case 0xb7: return "\ud734\uac8c\uc18c";
            case 0xb6: return "\uc878\uc74c\uc27c\ud130";
            default: return "";
        }
    }

    /** Keeps a real road/signpost name; fills a Korean maneuver word only when active and empty. */
    public static String displayRoadName(String road, int icon, boolean tunnel) {
        if (road != null && !road.trim().isEmpty()) return road;
        return fallbackLabel(icon, tunnel);
    }

    private static void writeRoadName(byte[] out, String name) {
        if (name == null) return;
        int n = Math.min(39, name.length());
        if (n > 0 && Character.isHighSurrogate(name.charAt(n-1))) n--;
        for (int i = 0; i < n; i++) {
            char c = name.charAt(i);
            if (Character.isISOControl(c)) c = ' ';
            out[5+2*i] = (byte)c;
            out[6+2*i] = (byte)(c >>> 8);
        }
    }

}
