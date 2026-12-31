package kr.gen5w.hud;

import java.util.Locale;

/** Exact V039 HKMC_DiPO RouteGuidance maneuver-to-cluster mapping. */
public final class ClusterIcon {
    public static final int NONE = -1;
    public static final int UNPROTECTED_LEFT = 0x4c;
    public static final int OVERPASS_ENTRY_LC = 0x58, OVERPASS_ENTRY_R = 0x57;
    public static final int OVERPASS_SIDE_L = 0x52, OVERPASS_SIDE_R = 0x51;
    public static final int UNDERPASS_ENTRY_LC = 0x5b, UNDERPASS_ENTRY_R = 0x5a;
    public static final int UNDERPASS_SIDE_L = 0x55, UNDERPASS_SIDE_R = 0x54;
    public static final int IC_ENTER_C = 0xa0, IC_ENTER_R = 0xa1, IC_ENTER_L = 0xa2;
    public static final int IC_EXIT_C = 0xa3, IC_EXIT_R = 0xa4, IC_EXIT_L = 0xa5;
    /** 0xb0 is the stock FERRY glyph (iAP2 maneuver 15). The 0.3.123-0.3.126 builds called it TUNNEL and drew it
     * for tunnel mouths; the car showed a boat there (2026-12-10). No stock evidence names a tunnel glyph. */
    public static final int TOLL = 0xb2, REST_AREA = 0xb7, FERRY = 0xb0;
    /** What the guide table gives for a code stock draws no glyph for. */
    public static final int NO_GLYPH = 0x08;
    /** Stock RG 0x62 (npkg image map\\rg\\r1\\r1_98 reads "졸음쉼터") maps to 0xb6, not the rest-area 0xb7. */
    public static final int DROWSY_SHELTER = 0xb6;

    private ClusterIcon() {}

    /**
     * Maps structured iAP2 RouteGuidance fields to V039 cluster icons, upgrading
     * straight/no-turn maneuvers to TOLL (0xb2) or REST_AREA (0xb7), left turns to
     * UNPROTECTED_LEFT (0x4c), and straight/slight/keep maneuvers to overpass/underpass
     * icons (0x51..0x5b) when road/description text indicates them.
     */
    public static int of(Maneuver m) {
        int stock = stockIcon(m);
        if (stock != NONE) return stock;
        // The structured junction flag is sufficient to identify a rotary even
        // when the app uses a maneuver type absent from V039's switch table.
        return m != null && m.junctionType == 1 && m.drivingSide == 0
                ? roundaboutByAngle(m.exitAngle) : NONE;
    }

    /** Side a turn icon points to: 1 right, -1 left, 0 straight or no side (meanings from the stock npkg images
     * map\\rg\\r1\\r1_<RG id>.png). Used only to refuse a map code that contradicts the phone. */
    public static int turnSide(int icon) {
        switch (icon) {
            case 0x42: case 0x43: case 0x44: case 0x90: case 0x93: case 0xa1: case 0xa4: case 0x57: case 0x51:
            case 0x5a: case 0x54: case 0xad:
                return 1;
            case 0x45: case 0x46: case 0x47: case 0x4c: case 0x91: case 0x95: case 0xa2: case 0xa5: case 0x52:
            case 0x55: case 0xae:
                return -1;
            default:
                return 0;
        }
    }

    public static boolean isUturn(int icon) { return icon == 0x48 || icon == 0x49; }

    /** Grade-separated kind: 1 overpass entry, 2 overpass side road, 3 underpass entry, 4 underpass side road, 0 other. */
    private static int gradeKind(int icon) {
        switch (icon) {
            case OVERPASS_ENTRY_LC: case OVERPASS_ENTRY_R: return 1;
            case OVERPASS_SIDE_L: case OVERPASS_SIDE_R: return 2;
            case UNDERPASS_ENTRY_LC: case UNDERPASS_ENTRY_R: return 3;
            case UNDERPASS_SIDE_L: case UNDERPASS_SIDE_R: return 4;
            default: return 0;
        }
    }

    /**
     * Whether a map guide code may replace the phone's icon: the map may make the phone's maneuver more specific, never
     * change it. Car log 2026-12-23: the phone said "right side road of the underpass" (0x54) and the map code of
     * the other branch drew the underpass entry (0x5b); the phone said left (0x46) and the code of a U-turn lane
     * just before the junction drew a U-turn (0x48) for 219 m.
     */
    public static boolean guideCompatible(int phone, int map) {
        // 0x08 is the table's default for codes without a glyph (stock tunnel codes 0x2c/0x2d) and draws nothing;
        // the ferry glyph is a maneuver of its own (the phone's own ferry is kept before this is asked).
        if (map == NO_GLYPH || map == FERRY) return false;
        if (isUturn(phone) != isUturn(map)) return false;
        if (phone == UNPROTECTED_LEFT && map != UNPROTECTED_LEFT) return false;
        int phoneSide = turnSide(phone), mapSide = turnSide(map);
        if (phoneSide != 0 && mapSide != 0 && phoneSide != mapSide) return false;
        int phoneGrade = gradeKind(phone);
        if (phoneGrade != 0 && gradeKind(map) != phoneGrade) return false;
        // The LC entry glyphs point left or ahead.
        if (phoneSide > 0 && (map == OVERPASS_ENTRY_LC || map == UNDERPASS_ENTRY_LC)) return false;
        boolean phoneStraight = phone == 0x41 || phone == 0xac, mapStraight = map == 0x41 || map == 0xac;
        if (phoneSide != 0 && mapStraight) return false;
        return !(phoneStraight && (map == 0x43 || map == 0x44 || map == 0x45 || map == 0x46 || map == UNPROTECTED_LEFT));
    }

    public static boolean isRoundabout(Maneuver m) {
        return m != null && (m.junctionType == 1 || m.type == 6 || m.type == 7
                || m.type == 18 || m.type == 19 || (m.type >= 28 && m.type <= 46));
    }

    private static int stockIcon(Maneuver m) {
        if (m == null || m.type < 0 || m.type > 53) return NONE;
        final int d = m.drivingSide, j = m.junctionType < 0 ? 0 : m.junctionType, a = m.exitAngle;
        switch (m.type) {
            case 0:
                if (j == 1) return d == 0 ? roundaboutByAngle(a) : NONE;
                if (d == 0 && j == 0) {
                    if (a == 0 || a == Maneuver.UNKNOWN_ANGLE) {
                        int grade = gradeSeparatedIcon(0, m.afterRoad, m.desc);
                        if (grade != NONE) return grade;
                        return facilityIcon(m.afterRoad, m.desc);
                    }
                    int inter = intersectionByAngle(a);
                    return inter == NONE ? NONE : refineManeuver(inter, m.afterRoad, m.desc);
                }
                return NONE;
            case 1:
                if (j == 0 && a == -120) return 0x45;
                if (d == 0 && j == 0 && a == -90) return refineManeuver(0x46, m.afterRoad, m.desc);
                if (j == 0 && a == -60) return d == 0 ? refineManeuver(0x47, m.afterRoad, m.desc) : 0x47;
                if (j == 0 && a == -45) return d == 0 ? refineManeuver(0x91, m.afterRoad, m.desc) : 0x91;
                if (d == 0 && j == 1) return roundaboutByAngle(a);
                if (d == 1 && j == 1 && a == -120) return 0xc8;
                if (d == 1 && j == 1 && a == -90) return 0xc9;
                if (d == 1 && j == 1 && a == -30) return 0xcb;
                return d == 0 && j == 0 ? refineManeuver(0x46, m.afterRoad, m.desc) : NONE;
            case 2:
                if (j == 0 && a == 60) return d == 0 ? refineManeuver(0x42, m.afterRoad, m.desc) : 0x42;
                if (d == 0 && j == 0 && a == 90) return 0x43;
                if (j == 0 && a == 120) return 0x44;
                if (d == 0 && j == 1 && a == 0) return 0x60;
                if (d == 0 && j == 1) return roundaboutByAngle(a);
                if (d == 1 && j == 1 && a == 0) return 0xc1;
                if (d == 1 && j == 1 && a == 90) return 0xc3;
                if (d == 1 && j == 1 && a == 120) return 0xc4;
                if (d == 1 && j == 1 && a == 180) return 0xc6;
                if (d == 0 && j == 0 && a == 45) return refineManeuver(0x90, m.afterRoad, m.desc);
                return d == 0 && j == 0 ? 0x43 : NONE;
            case 3:
                if (d == 0 && j == 1) return roundaboutByAngle(a);
                return noAngle(d, j, a) ? refineManeuver(0x41, m.afterRoad, m.desc) : NONE;
            case 4:
                if (j != 0) return NONE;
                return d == 0 ? 0x48 : d == 1 ? 0x49 : NONE;
            case 5:
                return noAngle(d, j, a) ? refineManeuver(0xac, m.afterRoad, m.desc) : NONE;
            case 6:
                if (d != 0) return NONE;
                if (j == 1) return roundaboutByAngle(a);
                return j == 0 && a != 0 && a != Maneuver.UNKNOWN_ANGLE ? roundaboutByAngle(a) : NONE;
            case 7:
                return d == 0 && j == 1 ? roundaboutByAngle(a) : NONE;
            case 8: case 9: return d == 0 && j == 0 ? rampIcon(m) : NONE;
            case 10: case 12: return d == 0 && j == 0 ? 0x70 : NONE;
            case 15: return noAngle(d, j, a) ? 0xb0 : NONE;
            case 19: return d == 0 && j == 1 && (a == -180 || a == 180) ? 0x66 : NONE;
            case 22: return noAngle(d, j, a) ? 0xa5 : NONE;
            case 23: return noAngle(d, j, a) ? 0xa4 : NONE;
            case 24: return noAngle(d, j, a) ? 0x72 : NONE;
            case 25: return noAngle(d, j, a) ? 0x71 : NONE;
            case 28: return d == 0 && j == 1 && a == 135 ? 0x64 : NONE;
            case 29: return d == 0 && j == 1 && a == 90 ? 0x63 : NONE;
            case 31:
                if (j == 1 && a == 0 && d == 0) return 0x61;
                return j == 1 && a == 0 && d == 1 ? 0xc0 : NONE;
            case 32: return d == 0 && j == 1 && a == -45 ? 0x68 : NONE;
            case 33: return d == 0 && j == 1 && a == -90 ? 0x69 : NONE;
            case 34: return d == 0 && j == 1 && a == -135 ? 0x68 : NONE;
            case 35: return d == 0 && j == 1 && a == -180 ? 0x66 : NONE;
            case 47:
                if (d == 0 && j == 1) return roundaboutByAngle(a);
                if (j == 0 && a >= -150 && a <= -135) return 0x45;
                if (j == 0 && a == -30) return d == 0 ? refineManeuver(0x47, m.afterRoad, m.desc) : 0x47;
                return noAngle(d, j, a) ? 0x45 : NONE;
            case 48:
                if (d == 0 && j == 1) return roundaboutByAngle(a);
                if (j == 0 && a == 30) return d == 0 ? refineManeuver(0x42, m.afterRoad, m.desc) : 0x42;
                if (j == 0 && a >= 135 && a <= 150) return 0x44;
                return noAngle(d, j, a) ? 0x44 : NONE;
            case 49:
                if (d == 0 && j == 1) return roundaboutByAngle(a);
                return j == 0 && a == -45 || noAngle(d, j, a) ? refineManeuver(0x47, m.afterRoad, m.desc) : NONE;
            case 50:
                if (d == 0 && j == 1) return roundaboutByAngle(a);
                return j == 0 && a == 45 || noAngle(d, j, a) ? refineManeuver(0x42, m.afterRoad, m.desc) : NONE;
            case 13: return noAngle(d, j, a) ? refineManeuver(0x47, m.afterRoad, m.desc) : NONE;
            case 14: return noAngle(d, j, a) ? refineManeuver(0x42, m.afterRoad, m.desc) : NONE;
            case 52: return noAngle(d, j, a) ? 0xae : NONE;
            case 53: return noAngle(d, j, a) ? 0xad : NONE;
            default: return NONE;
        }
    }

    private static int rampIcon(Maneuver maneuver) {
        boolean entry = maneuver.type == 9;
        int angle = maneuver.exitAngle;
        if (angle == Maneuver.UNKNOWN_ANGLE || angle == 0 || angle == 360) {
            return entry ? onRampIcon(maneuver.afterRoad, maneuver.desc) : IC_EXIT_C;
        }
        if (angle > 180 && angle < 360) angle -= 360;
        if (angle < -90 || angle > 90) return NONE;
        if (angle >= 12) return entry ? IC_ENTER_R : IC_EXIT_R;
        if (angle <= -12) return entry ? IC_ENTER_L : IC_EXIT_L;
        return entry ? IC_ENTER_C : IC_EXIT_C;
    }

    private static int onRampIcon(String road, String desc) {
        if (isIntersectionName(road) || isIntersectionName(desc)) return IC_ENTER_C;
        String text = ((road == null ? "" : road) + " " + (desc == null ? "" : desc)).trim();
        if (text.isEmpty()) return IC_ENTER_C;
        if (hasAny(text, "오른쪽", "우측", "오른편")) return IC_ENTER_R;
        if (hasAny(text, "왼쪽", "좌측", "왼편")) return IC_ENTER_L;
        return IC_ENTER_C;
    }

    /**
     * Clock-face intersection turns sent by Naver CarPlay as NoTurn(0) + Intersection(0) + exitAngle.
     */
    private static int intersectionByAngle(int a) {
        switch (a) {
            case -120: return 0x45;
            case -90: return 0x46;
            case -60: case -45: return 0x47;
            case 45: case 60: return 0x42;
            case 90: return 0x43;
            case 120: return 0x44;
            default: return NONE;
        }
    }

    /**
     * Roundabout exit angles emitted by V039 stock DiPO (45° steps) and Korean CarPlay apps
     * (Tmap 45° steps with +45°/+180°, Naver/Kakao 30° steps in signed -180..+180 or 30..360).
     */
    private static int roundaboutByAngle(int a) {
        switch (a) {
            case 0: case 360: return 0x61;
            case 30: case 45: case 60: case 90: return 0x63;
            case 120: case 135: case 150: return 0x64;
            case 180: case -180: return 0x66;
            case -30: case -45: case -60: case -120: case -135: case -150:
            case 210: case 225: case 240: case 300: case 315: case 330:
                return 0x68;
            case -90: case 270: return 0x69;
            default:
                if (a < -180 || a > 360) return NONE;
                // Apps can report actual exit bearings between the stock steps.
                int cw = (a + 360) % 360;
                switch (((cw + 22) / 45) % 8) {
                    case 0: return 0x60;
                    case 1: return 0x61;
                    case 2: return 0x63;
                    case 3: return 0x64;
                    case 4: return 0x66;
                    case 5: return 0x68;
                    case 6: return 0x69;
                    default: return 0x6b;
                }
        }
    }

    private static boolean noAngle(int d, int j, int a) {
        return d == 0 && j == 0 && (a == Maneuver.UNKNOWN_ANGLE || a == 0);
    }

    /**
     * Upgrades straight/no-turn icons (0x41, 0xac) to TOLL (0xb2) or REST_AREA (0xb7),
     * left turns (0x46) to UNPROTECTED_LEFT (0x4c), and straight/slight/keep maneuvers
     * (0x41, 0xac, 0x42, 0x47, 0x90, 0x91) to stock overpass/underpass/tunnel icons (0x51..0x5b).
     */
    public static int refineManeuver(int baseIcon, String road, String desc) {
        if (baseIcon == 0x46) {
            return isUnprotectedLeftText(road, desc) ? UNPROTECTED_LEFT : 0x46;
        }
        if (baseIcon != 0x41 && baseIcon != 0xac && baseIcon != 0x42
                && baseIcon != 0x47 && baseIcon != 0x90 && baseIcon != 0x91) {
            return baseIcon;
        }
        int grade = gradeSeparatedIcon(baseIcon, road, desc);
        if (grade != NONE) return grade;
        if (baseIcon == 0x41 || baseIcon == 0xac) {
            int facility = facilityIcon(road, desc);
            if (facility != NONE) return facility;
        }
        return baseIcon;
    }

    /** Returns true when maneuver road/description indicates entering/approaching a tunnel (not a side road or junction name). */
    public static boolean isTunnelText(String road, String desc) {
        if (isIntersectionName(road) || isIntersectionName(desc)) return false;
        String text = ((road == null ? "" : road) + " " + (desc == null ? "" : desc)).trim();
        if (text.isEmpty() || isSideRoadText(text)) return false;
        return hasAny(text, "터널", "tunnel");
    }

    /** Icons that may announce a tunnel mouth: straight, slight and keep. A highway exit/entry, turn, fork,
     * rotary, U-turn or ferry whose sign text names a tunnel ("OO터널·OO IC 방면") is a direction sign, not a
     * tunnel entrance; stock never reads text (SetCaseTunnelToll keys on the route engine's tunnel guidance
     * id only). */
    public static boolean tunnelEntranceIcon(int icon) {
        return icon == 0x41 || icon == 0xac || icon == 0x42 || icon == 0x47 || icon == 0x90 || icon == 0x91;
    }

    /** Tunnel-ahead request for the separate tunnel indicator (PE_00) only; it never changes the turn icon.
     * Text names a tunnel AND the maneuver can be one. */
    public static boolean tunnelAhead(int icon, String road, String desc) {
        return tunnelEntranceIcon(icon) && isTunnelText(road, desc);
    }

    private static boolean isUnprotectedLeftText(String road, String desc) {
        String text = ((road == null ? "" : road) + " " + (desc == null ? "" : desc)).trim();
        return !text.isEmpty() && hasAny(text, "비보호 좌회전", "비보호좌회전", "unprotected left");
    }

    private static int gradeSeparatedIcon(int baseIcon, String road, String desc) {
        if (isIntersectionName(road) || isIntersectionName(desc)) return NONE;
        String text = ((road == null ? "" : road) + " " + (desc == null ? "" : desc)).trim();
        if (text.isEmpty()) return NONE;
        // Only an instruction ("왼쪽 지하차도 진입", "고가차도 옆길") names the structure at this maneuver.
        // A bare road or sign name is not one: 12/17 08:17-08:20 road="오류고가차도" (no 진입/옆) on a
        // straight maneuver was drawn as an overpass entry (0x58) 59 times where the driver saw a tunnel.
        // "OO 방면" is a direction sign.
        if (text.contains("방면") || !hasAny(text, "진입", "옆")) return NONE;
        boolean under = isUnderpassText(text);
        boolean over = !under && isOverpassText(text);
        if (!under && !over) return NONE;
        int side = gradeSide(baseIcon, text);
        boolean sideRoad = isSideRoadText(text);
        if (under) {
            if (sideRoad) return side > 0 ? UNDERPASS_SIDE_R : UNDERPASS_SIDE_L;
            return side > 0 ? UNDERPASS_ENTRY_R : UNDERPASS_ENTRY_LC;
        }
        if (sideRoad) return side > 0 ? OVERPASS_SIDE_R : OVERPASS_SIDE_L;
        return side > 0 ? OVERPASS_ENTRY_R : OVERPASS_ENTRY_LC;
    }

    private static int gradeSide(int baseIcon, String text) {
        if (baseIcon == 0x42 || baseIcon == 0x90) return 1;
        if (baseIcon == 0x47 || baseIcon == 0x91) return -1;
        if (hasAny(text, "오른쪽", "우측", "오른편")) return 1;
        if (hasAny(text, "왼쪽", "좌측", "왼편")) return -1;
        return 0;
    }

    private static boolean isUnderpassText(String text) {
        return hasAny(text, "지하차도", "지하 차도", "지하도로", "지하 도로", "지하차로", "지하 차로",
                "지하차선", "지하 차선", "지하길", "지하통로", "지하 통로", "지하보차도",
                "언더패스", "underpass", "지하 옆길", "지하옆길", "지하 옆", "지하옆");
    }

    private static boolean isOverpassText(String text) {
        return hasAny(text, "고가차도", "고가 차도", "고가도로", "고가 도로", "고가차로", "고가 차로",
                "고가차선", "고가 차선", "고가교", "고가길", "오버패스", "overpass",
                "고가 옆길", "고가옆길", "고가 옆", "고가옆");
    }

    private static boolean isSideRoadText(String text) {
        if (hasAny(text, "본선", "올라")) return false;
        return hasAny(text, "옆길", "옆 길", "측도", "우측 도로", "좌측 도로", "우측도로", "좌측도로",
                "오른쪽 도로", "왼쪽 도로", "오른쪽길", "왼쪽길", "바깥길",
                "옆 차로", "옆차로", "옆 차선", "옆차선", "옆길 도로", "측면 도로", "측면도로",
                "지하차도옆", "지하차도 옆", "지하도로옆", "지하도로 옆", "고가도로옆", "고가도로 옆", "고가차도옆", "고가차도 옆",
                "고가 옆", "고가옆", "지하 옆", "지하옆",
                "터널 옆길", "터널옆길", "터널 옆", "터널옆");
    }

    private static boolean hasAny(String s, String... keys) {
        String low = s.toLowerCase(Locale.ROOT);
        for (String k : keys) if (low.contains(k)) return true;
        return false;
    }

    private static int facilityIcon(String road, String desc) {
        if (isIntersectionName(road) || isIntersectionName(desc)) return NONE;
        if (isTollText(road) || isTollText(desc)) return TOLL;
        if (isDrowsyShelterText(road) || isDrowsyShelterText(desc)) return DROWSY_SHELTER;
        if (isRestAreaText(road) || isRestAreaText(desc)) return REST_AREA;
        return NONE;
    }

    /** Ordinary junction names such as "휴게소삼거리" are not the facility itself. */
    private static boolean isIntersectionName(String s) {
        if (s == null) return false;
        return s.contains("삼거리") || s.contains("사거리") || s.contains("오거리")
                || s.contains("네거리") || s.contains("교차로") || s.contains("로터리");
    }

    private static boolean isTollText(String s) {
        if (s == null || s.isEmpty()) return false;
        return s.contains("톨게이트")
                || s.contains("요금소")
                || s.contains("하이패스")
                || s.contains("원톨링")
                || s.contains("통행료")
                || s.contains("요금:")
                || s.contains("요금 :")
                || hasTgToken(s);
    }

    private static boolean isRestAreaText(String s) {
        if (s == null || s.isEmpty()) return false;
        return s.contains("휴게소");
    }

    private static boolean isDrowsyShelterText(String s) {
        return s != null && (s.contains("졸음쉼터") || s.contains("졸음 쉼터"));
    }

    private static boolean hasTgToken(String s) {
        int idx = 0;
        while ((idx = s.indexOf("TG", idx)) >= 0) {
            boolean leftOk = idx == 0 || !isAsciiLetterOrDigit(s.charAt(idx - 1));
            int end = idx + 2;
            boolean rightOk = end == s.length() || !isAsciiLetterOrDigit(s.charAt(end));
            if (leftOk && rightOk) return true;
            idx = end;
        }
        return false;
    }

    private static boolean isAsciiLetterOrDigit(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
    }

}
