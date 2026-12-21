import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import kr.gen5w.hud.GuidanceParser;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.probe.Item;

public final class GuidanceParserTest {
    static int passed;
    static Item number(int id, int value) { Item x = new Item(); x.id = id; x.ints = new int[]{value}; return x; }
    static Item text(int id, String value) { Item x = new Item(); x.id = id; x.strings = new String[]{value}; return x; }
    static List<Item> fields(Item... items) { return Arrays.asList(items); }
    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++; System.out.println("PASS " + name);
    }
    public static void main(String[] args) {
        Maneuver m = GuidanceParser.maneuver(fields(number(0, 1), number(1, 7), text(2, "우측 진출"),
            number(3, 23), text(4, "동탄IC"), number(5, 150), number(8, 0), number(9, 0), number(11, 90)));
        check("stock maneuver field ids", m != null && m.component == 1 && m.index == 7 && m.type == 23
            && m.drivingSide == 0 && m.exitAngle == 90 && m.distanceMeters == 150 && "동탄IC".equals(m.afterRoad));
        Item angles = new Item(); angles.id = 10; angles.ints = new int[]{0, 90, 65446};
        m = GuidanceParser.maneuver(fields(number(0, 1), number(1, 7), number(3, 1), angles, number(11, 270), number(12, 99)));
        check("junction geometry survives iAP2 ID 10 and ID 11", m != null && m.hasJunctionElementAngles
            && m.junctionElementAngles.length == 3 && m.junctionElementAngles[1] == 90
            && m.junctionElementAngles[2] == -90 && m.exitAngle == 270);
        Maneuver delta = GuidanceParser.maneuver(fields(number(0, 1), number(1, 7), number(5, 350)), m);
        check("delta maneuver preserves iAP2 junction angles and exit angle", delta != null
            && delta.hasJunctionElementAngles && delta.junctionElementAngles.length == 3
            && delta.junctionElementAngles[2] == -90 && delta.exitAngle == 270 && delta.distanceMeters == 350);
        Maneuver onlyId12 = GuidanceParser.maneuver(fields(number(0, 1), number(1, 8), number(3, 1), number(12, 55)));
        check("iAP2 ID 12 LinkedLaneGuidanceInformation is not parsed as junction angles",
            onlyId12 != null && !onlyId12.hasJunctionElementAngles && onlyId12.exitAngle == Maneuver.UNKNOWN_ANGLE);
        check("maneuver requires type", GuidanceParser.maneuver(fields(number(0, 1), number(1, 0))) == null);
        check("maneuver requires component", GuidanceParser.maneuver(fields(number(1, 0), number(3, 1))) == null);
        check("maneuver rejects duplicate ids", GuidanceParser.maneuver(fields(number(0, 1), number(1, 0), number(3, 1), number(3, 2))) == null);
        check("null message rejected", GuidanceParser.maneuver(null) == null);
        m = GuidanceParser.maneuver(fields(number(0, 1), number(1, 0), number(3, 1)));
        check("missing angle stays unknown", m != null && m.exitAngle == Maneuver.UNKNOWN_ANGLE && m.drivingSide == Maneuver.UNKNOWN_DRIVING_SIDE);
        Item distance = new Item(); distance.id = 5; distance.longs = new long[]{3000000000L};
        m = GuidanceParser.maneuver(fields(number(0, 1), number(1, 0), number(3, 1), distance));
        check("distance preserves unsigned 32-bit range", m != null && m.distanceMeters == 3000000000L);
        distance.ints = new int[]{(int)3000000000L}; distance.longs = null; distance.type = 6;
        m = GuidanceParser.maneuver(fields(number(0, 1), number(1, 0), number(3, 1), distance));
        check("unsigned 32-bit int storage decoded", m != null && m.distanceMeters == 3000000000L);
        GuidanceParser.Status rem = GuidanceParser.status(fields(number(0, 1), number(1, 1), number(7, 4200)));
        GuidanceParser.Status dn = GuidanceParser.status(fields(number(0, 1), number(1, 1), text(4, "서울역")));
        check("status carries destination name", dn != null && dn.hasDestination && "서울역".equals(dn.destination));
        Item tm = new Item(); tm.id = 6; tm.longs = new long[]{5400L};
        Item eta = new Item(); eta.id = 5; eta.longs = new long[]{1762400000000L};
        GuidanceParser.Status est = GuidanceParser.status(fields(number(0, 1), number(1, 1), tm, eta, number(9, 1), number(14, 3)));
        check("status carries remaining time, raw ETA, units and count", est != null && est.hasTime && est.timeRemaining == 5400L
            && est.etaRaw == 1762400000000L && est.remainUnits == 1 && est.maneuverCount == 3);
        Item badTime = new Item(); badTime.id = 6; badTime.strings = new String[]{"x"};
        GuidanceParser.Status bad = GuidanceParser.status(fields(number(0, 1), number(1, 1), badTime));
        check("malformed diagnostic time does not reject the status", bad != null && bad.timeRemaining == -1);
        java.util.TimeZone utc = java.util.TimeZone.getTimeZone("UTC");
        int[] clock = kr.gen5w.hud.TimeFrame.arrival(23L * 3600000L + 50L * 60000L, 1800L, utc);
        check("arrival clock wraps past midnight", clock != null && clock[0] == 0 && clock[1] == 20);
        check("arrival clock rejects negative and oversized", kr.gen5w.hud.TimeFrame.arrival(0, -1, utc) == null
            && kr.gen5w.hud.TimeFrame.arrival(0, 99L * 3600L + 1, utc) == null);
        check("toll amount parsed from guidance text", kr.gen5w.hud.TollText.amount("요금: 1,200원") == 1200L
            && kr.gen5w.hud.TollText.amount("통행료 800원") == 800L && kr.gen5w.hud.TollText.amount("서울 방면") == -1L
            && kr.gen5w.hud.TollText.mentionsToll("요금소") && !kr.gen5w.hud.TollText.mentionsToll("직진"));
        check("status carries remaining distance", rem != null && rem.hasRemaining && rem.distanceRemaining == 4200);
        GuidanceParser.Status s = GuidanceParser.status(fields(number(0, 2), number(1, 5), text(19, "지도")));
        check("rerouting clears guidance", s != null && !s.canDisplay() && "지도".equals(s.source));
        check("route set allows display", GuidanceParser.status(fields(number(0, 2), number(1, 1))).canDisplay());
        check("loading locating arrived and no route clear", allClear(0, 2, 3, 4, 5));
        check("unknown state cannot display", !GuidanceParser.status(fields(number(0, 2), number(1, 77))).canDisplay());
        check("missing state cannot display", !GuidanceParser.status(fields(number(0, 2))).canDisplay());
        Item list = new Item(); list.id = 2;
        list.groups.add(fields(number(0, 1), number(1, 2), number(2, 90), number(3, 90)));
        list.groups.add(fields(number(0, 0), number(1, 1), number(2, 0)));
        GuidanceParser.Lanes lanes = GuidanceParser.lanes(fields(number(0, 2), number(1, 9), list));
        check("lane ids and raw status preserved", lanes != null && lanes.component == 2 && lanes.index == 9
            && lanes.lanes.size() == 2 && lanes.lanes.get(0).index == 0 && lanes.lanes.get(1).status == 2);
        list.groups.add(fields(number(0, 0), number(1, 1)));
        check("duplicate lane indices rejected", GuidanceParser.lanes(fields(number(0, 2), number(1, 9), list)) == null);
        check("unknown fields tolerated", GuidanceParser.maneuver(fields(number(0, 1), number(1, 0), number(3, 1), text(99, "future"))) != null);
        s = GuidanceParser.status(fields(number(0, 1), number(16, 7), number(17, 4), number(18, 1)));
        check("lane selection separate from maneuver selection", s != null && s.hasLaneIndex && s.laneIndex == 7 && s.hasLaneVisible && s.laneVisible);
        Item partial = new Item(); partial.id = 2;
        partial.groups.add(fields(number(0, 0), number(3, 90)));
        GuidanceParser.Lanes prior = new GuidanceParser.Lanes(); prior.component = 1; prior.index = 7;
        GuidanceParser.Lane priorLane = new GuidanceParser.Lane(); priorLane.index = 0; priorLane.status = 2;
        priorLane.angles = new int[]{0,90}; priorLane.highlights = new int[]{0}; prior.lanes.add(priorLane);
        GuidanceParser.Lanes changed = GuidanceParser.lanes(fields(number(0,1), number(1,7), partial), prior);
        check("lane delta retains angles and updates highlight", changed != null && changed.lanes.get(0).angles.length == 2 && changed.lanes.get(0).highlights[0] == 90);
        check("lane delta requires matching address", GuidanceParser.lanes(fields(number(0,1),number(1,8),partial),prior) == null);
        Item gap = new Item(); gap.id = 2;
        gap.groups.add(fields(number(0,0),number(1,1),number(2,0)));
        gap.groups.add(fields(number(0,2),number(1,1),number(2,90)));
        check("lane index gaps rejected", GuidanceParser.lanes(fields(number(0,1),number(1,7),gap)) == null);
        // Wire regression (Tmap/Kakao mask=0x1ff): omitted JunctionType defaults to 0 so type=3 maps to 0x41.
        Maneuver noJunc = GuidanceParser.maneuver(fields(number(0, 5), number(1, 3), text(2, "직진"),
            number(3, 3), text(4, "정왕역"), number(5, 250), number(8, 0)));
        check("omitted junctionType defaults to 0 and maps straight icon",
            noJunc != null && noJunc.junctionType == 0 && kr.gen5w.hud.ClusterIcon.of(noJunc) == 0x41);
        Maneuver roundabout = GuidanceParser.maneuver(fields(number(0, 5), number(1, 4),
            number(3, 6), number(8, 0), number(9, 1), number(11, 90)));
        check("explicit junctionType=1 retains roundabout icon",
            roundabout != null && roundabout.junctionType == 1 && kr.gen5w.hud.ClusterIcon.of(roundabout) == 0x63);
        Maneuver negJunc = new Maneuver();
        negJunc.type = 3; negJunc.drivingSide = 0; negJunc.junctionType = -1; negJunc.exitAngle = Maneuver.UNKNOWN_ANGLE;
        check("ClusterIcon normalizes negative junctionType to 0", kr.gen5w.hud.ClusterIcon.of(negJunc) == 0x41);
        check("isActiveData rejects idle state=0 status",
            !GuidanceParser.isActiveData(GuidanceParser.STATUS, fields(number(0, 1), number(1, 0), text(19, "TMAP"))));
        check("isActiveData accepts active guidance, locating, rerouting, and current indices",
            GuidanceParser.isActiveData(GuidanceParser.STATUS, fields(number(0, 1), number(1, 1)))
            && GuidanceParser.isActiveData(GuidanceParser.STATUS, fields(number(0, 1), number(1, 4)))
            && GuidanceParser.isActiveData(GuidanceParser.STATUS, fields(number(0, 1), number(1, 5)))
            && GuidanceParser.isActiveData(GuidanceParser.STATUS, fields(number(0, 1), number(1, 6)))
            && GuidanceParser.isActiveData(GuidanceParser.STATUS, fields(number(0, 1), number(13, 0)))
            && !GuidanceParser.isActiveData(GuidanceParser.MANEUVER, fields(number(0, 1)))
            && !GuidanceParser.isActiveData(GuidanceParser.LANES, fields(number(0, 1)))
            && !GuidanceParser.isActiveData(GuidanceParser.STATUS, null)
            && !GuidanceParser.isActiveData(GuidanceParser.STATUS, fields(number(1, 1))));
        Item emptyLanes = new Item(); emptyLanes.id = 2;
        check("valid empty lane removal does not confirm route recovery",
            GuidanceParser.lanes(fields(number(0,1),number(1,0),emptyLanes)) != null
            && !GuidanceParser.isActiveData(GuidanceParser.LANES, fields(number(0,1),number(1,0),emptyLanes)));
        check("complete maneuver confirms route data", GuidanceParser.isActiveData(GuidanceParser.MANEUVER,
            fields(number(0,1),number(1,0),number(3,3))));
        System.out.println("guidance parser: " + passed + " passed");
    }
    static boolean allClear(int... states) {
        for (int state : states) if (GuidanceParser.status(fields(number(0, 1), number(1, state))).canDisplay()) return false;
        return true;
    }
}
