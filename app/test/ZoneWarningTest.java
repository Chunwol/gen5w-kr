import java.util.ArrayList;
import java.util.List;
import kr.gen5w.hud.CameraFrame;
import kr.gen5w.hud.ZoneWarning;
import kr.gen5w.map.HafAipCameraReader;
import kr.gen5w.map.VehiclePose;

public final class ZoneWarningTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }

    private static final double BASE_LAT = 37.50000;
    private static final double BASE_LON = 126.95000;
    private static final double M_PER_LAT = 111132.0;
    private static final double M_PER_LON = 111320.0 * Math.cos(Math.toRadians(BASE_LAT));

    private static final int ROAD = 0x70cdd;
    private static final HafAipCameraReader.EntryRoad ON_ROAD = new HafAipCameraReader.EntryRoad(ROAD, ROAD, Integer.MIN_VALUE);
    private static final HafAipCameraReader.AheadFilter SCHOOL_FILTER = new HafAipCameraReader.AheadFilter() {
        public boolean accepts(HafAipCameraReader.Camera c, double distanceM) {
            return c.grp == 1 && c.type == 4 && c.sub == 0;
        }
    };

    /** Pose along a straight northbound road at {@code trackM} north and {@code eastM} east. */
    private static VehiclePose poseAt(double trackM, double eastM, float bearing, float speedMps, long ms) {
        return new VehiclePose(BASE_LAT + trackM / M_PER_LAT, BASE_LON + eastM / M_PER_LON, bearing, speedMps, 4f, ms);
    }

    /** Pose along a straight northbound road at track position {@code trackM} metres (heading 0 deg). */
    private static VehiclePose poseAt(double trackM, float bearing, float speedMps, long ms) {
        return poseAt(trackM, 0.0, bearing, speedMps, ms);
    }

    /** NT school-zone record at {@code trackM} north and {@code eastM} east of the track. */
    private static HafAipCameraReader.Camera schoolRec(double trackM, double eastM, int headingDeg, int id) {
        int lonU = (int) Math.round((BASE_LON + eastM / M_PER_LON) * 360000.0);
        int latU = (int) Math.round((BASE_LAT + trackM / M_PER_LAT) * 360000.0);
        return new HafAipCameraReader.Camera(lonU, latU, headingDeg, 0, 4, 0, 1, id, false, ROAD);
    }

    /** Simulates driving along a track past an entry record and opposite exit record, verifying active range. */
    private static void checkCarRow(String label, double entryM, double oppM, double[] samplesM,
            double expectedEnterM, double expectedExitM) {
        List<HafAipCameraReader.Camera> recs = new ArrayList<HafAipCameraReader.Camera>();
        recs.add(schoolRec(entryM, 0.0, 0, 1001));
        recs.add(schoolRec(oppM, 8.0, 180, 1002));
        // Side-street records at +-90 deg inside the zone must neither enter nor exit.
        double mid = (entryM + oppM) / 2.0;
        recs.add(schoolRec(mid, 10.0, 90, 2001));
        recs.add(schoolRec(mid + 10.0, -10.0, 270, 2002));

        ZoneWarning z = new ZoneWarning();
        VehiclePose prev = null;
        double activeFrom = Double.NaN, activeEndedAt = Double.NaN;
        boolean everActive = false;
        for (int i = 0; i < samplesM.length; i++) {
            double pos = samplesM[i];
            double moved = i == 0 ? 0.0 : Math.max(0.0, pos - samplesM[i - 1]);
            VehiclePose now = poseAt(pos, 0f, 10f, i * 1000L);
            double schoolM = (entryM >= pos && entryM - pos <= ZoneWarning.SCHOOL_START_M)
                    ? (entryM - pos) : Double.NaN;
            HafAipCameraReader.SchoolZonePass pass = HafAipCameraReader.schoolZonePass(recs, prev, now, SCHOOL_FILTER, ON_ROAD);
            // Bump halfway through the zone must never appear while the school zone is active.
            double bumpM = (pos < mid && mid - pos <= ZoneWarning.BUMP_START_M) ? (mid - pos) : Double.NaN;
            int shown = z.tick(schoolM, pass.entryPassed, pass.entryId,
                    bumpM, pass.exitPassed, moved, ZoneWarning.SCHOOL_START_M, ZoneWarning.BUMP_START_M,
                    "신길로", 0f, true);
            if (z.schoolActive()) {
                check(label + " bump suppressed while active at " + pos, shown == ZoneWarning.SCHOOL);
                if (!everActive) { everActive = true; activeFrom = pos; }
            } else if (everActive && Double.isNaN(activeEndedAt)) {
                activeEndedAt = pos;
                check(label + " exit reason is opposite", ZoneWarning.EVENT_EXIT_OPPOSITE.equals(z.lastEvent()));
            }
            prev = now;
        }
        check(label + " enters at " + expectedEnterM + " (got " + activeFrom + ")",
                Math.abs(activeFrom - expectedEnterM) < 0.1);
        check(label + " ends at " + expectedExitM + " (got " + activeEndedAt + ")",
                Math.abs(activeEndedAt - expectedExitM) < 0.1);
    }

    public static void main(String[] args) {
        double N = Double.NaN;

        // 700d365 normal approach warning: losing the record without geometric entry never enters the zone
        // and ends after the short 30 m hold.
        ZoneWarning z = new ZoneWarning();
        check("nothing ahead shows nothing", z.tick(N, N, 10) == ZoneWarning.NONE && !z.schoolActive());
        check("school zone 200 m ahead not yet shown", z.tick(200, N, 10) == ZoneWarning.NONE && !z.schoolActive());
        check("school zone early warning from 150 m (not yet active)",
                z.tick(150, N, 10) == ZoneWarning.SCHOOL && !z.schoolActive());
        check("school zone kept while approaching (not yet active)",
                z.tick(20, N, 10) == ZoneWarning.SCHOOL && !z.schoolActive());
        check("losing record without geometric pass holds approach warning for 30 m without entering",
                z.tick(N, N, 10) == ZoneWarning.SCHOOL && !z.schoolActive()
                && z.tick(N, N, 15) == ZoneWarning.SCHOOL && !z.schoolActive()
                && z.tick(N, N, 10) == ZoneWarning.NONE && !z.schoolActive());
        check("standing still does not use up the approach hold",
                z.tick(100, N, 0) == ZoneWarning.SCHOOL && z.tick(N, N, 0) == ZoneWarning.SCHOOL
                && z.tick(N, N, 0) == ZoneWarning.SCHOOL && !z.schoolActive());
        z.reset();
        check("reset clears hold", z.tick(N, N, 0) == ZoneWarning.NONE && !z.schoolActive());

        check("bump 120 m ahead not yet shown", z.tick(N, 120, 10) == ZoneWarning.NONE);
        check("bump shown from 100 m", z.tick(N, 100, 10) == ZoneWarning.BUMP);
        check("bump ends at the bump (no hold)", z.tick(N, N, 10) == ZoneWarning.NONE);
        check("school zone wins over a nearer bump while approaching", z.tick(140, 30, 10) == ZoneWarning.SCHOOL);
        check("bump during approach hold keeps school without entering",
                z.tick(N, 50, 10) == ZoneWarning.SCHOOL && !z.schoolActive());
        check("bump after approach hold is shown", z.tick(N, 40, 30) == ZoneWarning.BUMP && !z.schoolActive());
        check("negative distance is ignored", new ZoneWarning().tick(-5, -5, 10) == ZoneWarning.NONE);

        // Required Problem 3 cases with the shared geometric helper (schoolZonePass):
        // (1) Passes the record -> enters (including lateral <= 30 m, heading diff <= 45 deg, and curved heading pass).
        List<HafAipCameraReader.Camera> singleEntry = new ArrayList<HafAipCameraReader.Camera>();
        singleEntry.add(schoolRec(100, 0.0, 0, 4001));
        HafAipCameraReader.SchoolZonePass passedDirect = HafAipCameraReader.schoolZonePass(
                singleEntry, poseAt(85, 0f, 10f, 0L), poseAt(110, 0f, 10f, 1000L), SCHOOL_FILTER, ON_ROAD);
        check("passes same-direction record -> enters",
                passedDirect.entryPassed && passedDirect.entryId == 4001 && !passedDirect.exitPassed);
        // The same record belongs to a road beside or below the driven one (2026-12-28 16:31, 16:34): no entry.
        VehiclePose before = poseAt(85, 0f, 10f, 0L), after = poseAt(110, 0f, 10f, 1000L);
        check("record of another road does not enter", !HafAipCameraReader.schoolZonePass(singleEntry, before, after,
                SCHOOL_FILTER, new HafAipCameraReader.EntryRoad(ROAD + 1, ROAD + 2, 4002)).entryPassed);
        check("record on the road of the previous look enters", HafAipCameraReader.schoolZonePass(singleEntry, before, after,
                SCHOOL_FILTER, new HafAipCameraReader.EntryRoad(ROAD, ROAD + 2, Integer.MIN_VALUE)).entryPassed);
        check("record seen ahead on the driven road enters", HafAipCameraReader.schoolZonePass(singleEntry, before, after,
                SCHOOL_FILTER, new HafAipCameraReader.EntryRoad(ROAD + 1, ROAD + 2, 4001)).entryPassed);
        ZoneWarning enterZw = new ZoneWarning();
        check("ZoneWarning enters on geometric entry pass",
                enterZw.tick(N, passedDirect.entryPassed, passedDirect.entryId, N, passedDirect.exitPassed,
                        25, 150, 100, "학교길", 0f, true) == ZoneWarning.SCHOOL
                && enterZw.schoolActive() && ZoneWarning.EVENT_ENTER_ENTRY.equals(enterZw.lastEvent()));
        // Standing still inside active zone keeps it without consuming distance.
        check("standing still inside active zone keeps it without consuming distance",
                enterZw.tick(N, false, Integer.MIN_VALUE, N, false, 0, 150, 100, "학교길", 0f, true) == ZoneWarning.SCHOOL
                && enterZw.schoolActive() && enterZw.activeDrivenM() == 0.0);
        // Same entryId passed again on next tick (quantization boundary) does not re-trigger reentry.
        enterZw.tick(N, true, 4001, N, false, 15, 150, 100, "학교길", 0f, true);
        check("same entryId on consecutive tick does not re-enter or reset driven distance",
                enterZw.schoolActive() && ZoneWarning.EVENT_NONE.equals(enterZw.lastEvent())
                && Math.abs(enterZw.activeDrivenM() - 15.0) < 0.01);

        // Heading within 45 deg and lateral 28 m <= 30 m enters; curved/lane-shift before->beyond along heading enters.
        List<HafAipCameraReader.Camera> angledEntry = new ArrayList<HafAipCameraReader.Camera>();
        angledEntry.add(schoolRec(100, 28.0, 40, 4002));
        HafAipCameraReader.SchoolZonePass passedAngled = HafAipCameraReader.schoolZonePass(
                angledEntry, poseAt(85, 0f, 10f, 0L), poseAt(110, 0f, 10f, 1000L), SCHOOL_FILTER, ON_ROAD);
        check("entry within 45 deg and 28 m lateral -> enters",
                passedAngled.entryPassed && passedAngled.entryId == 4002 && !passedAngled.exitPassed);
        List<HafAipCameraReader.Camera> laneShiftRec = new ArrayList<HafAipCameraReader.Camera>();
        laneShiftRec.add(schoolRec(100, 15.0, 0, 4003));
        HafAipCameraReader.SchoolZonePass passedHeading = HafAipCameraReader.schoolZonePass(
                laneShiftRec, poseAt(95, 0.0, 0f, 10f, 0L), poseAt(100, 5.0, 0f, 10f, 1000L), SCHOOL_FILTER, ON_ROAD);
        check("car going from before record to beyond along heading (slight lane shift) -> enters",
                passedHeading.entryPassed && passedHeading.entryId == 4003);

        // (2) Turns off 40 m before the record -> does not enter, normal approach warning ends after 30 m hold.
        ZoneWarning turnOff = new ZoneWarning();
        VehiclePose pTurn0 = poseAt(40, 0.0, 0f, 10f, 0L);   // 60 m before record at 100
        VehiclePose pTurn1 = poseAt(60, 0.0, 0f, 10f, 1000L); // 40 m before record at 100
        HafAipCameraReader.SchoolZonePass passBeforeTurn = HafAipCameraReader.schoolZonePass(
                singleEntry, pTurn0, pTurn1, SCHOOL_FILTER, ON_ROAD);
        check("approaching 40 m before record: early warning only, not entered",
                !passBeforeTurn.entryPassed
                && turnOff.tick(40, passBeforeTurn.entryPassed, passBeforeTurn.entryId, N, passBeforeTurn.exitPassed,
                        20, 150, 100, "학교길", 0f, true) == ZoneWarning.SCHOOL
                && !turnOff.schoolActive());
        // Car turns right onto cross street 40 m before the record; schoolM disappears (NaN).
        VehiclePose pTurn2 = poseAt(60, 15.0, 90f, 10f, 2000L);
        VehiclePose pTurn3 = poseAt(60, 35.0, 90f, 10f, 3000L);
        HafAipCameraReader.SchoolZonePass passTurn1 = HafAipCameraReader.schoolZonePass(
                singleEntry, pTurn1, pTurn2, SCHOOL_FILTER, ON_ROAD);
        int shownTurn1 = turnOff.tick(N, passTurn1.entryPassed, passTurn1.entryId, N, passTurn1.exitPassed,
                15, 150, 100, "옆길", 90f, true);
        HafAipCameraReader.SchoolZonePass passTurn2 = HafAipCameraReader.schoolZonePass(
                singleEntry, pTurn2, pTurn3, SCHOOL_FILTER, ON_ROAD);
        int shownTurn2 = turnOff.tick(N, passTurn2.entryPassed, passTurn2.entryId, N, passTurn2.exitPassed,
                20, 150, 100, "옆길", 90f, true);
        check("turns off 40 m before record -> never enters and approach warning ends after 30 m hold",
                !passTurn1.entryPassed && !passTurn2.entryPassed && !turnOff.schoolActive()
                && shownTurn1 == ZoneWarning.SCHOOL && shownTurn2 == ZoneWarning.NONE);

        // (3) Road agreement lost for 3 s before the record, then car passes it -> enters when passing!
        ZoneWarning agreeLost = new ZoneWarning();
        VehiclePose agPrev = poseAt(40, 0f, 15f, 0L); // 60 m before record at 100
        agreeLost.tick(60, false, Integer.MIN_VALUE, N, false, 15, 150, 100, "학교길", 0f, true);
        boolean enteredEarly = false;
        double[] lostPos = {55, 70, 85}; // 3 s with schoolAhead = NaN (agreement lost before record at 100)
        for (int i = 0; i < lostPos.length; i++) {
            VehiclePose cur = poseAt(lostPos[i], 0f, 15f, (i + 1) * 1000L);
            HafAipCameraReader.SchoolZonePass p = HafAipCameraReader.schoolZonePass(singleEntry, agPrev, cur, SCHOOL_FILTER, ON_ROAD);
            agreeLost.tick(N, p.entryPassed, p.entryId, N, p.exitPassed, 15, 150, 100, "학교길", 0f, true);
            if (agreeLost.schoolActive()) enteredEarly = true;
            agPrev = cur;
        }
        VehiclePose crossRec = poseAt(105, 0f, 15f, 4000L); // drives 85 -> 105 past record at 100
        HafAipCameraReader.SchoolZonePass pCross = HafAipCameraReader.schoolZonePass(singleEntry, agPrev, crossRec, SCHOOL_FILTER, ON_ROAD);
        int shownCross = agreeLost.tick(N, pCross.entryPassed, pCross.entryId, N, pCross.exitPassed,
                20, 150, 100, "학교길", 0f, true);
        check("agreement lost for 3 s before record -> does not enter early, then enters when passing record",
                !enteredEarly && pCross.entryPassed && agreeLost.schoolActive()
                && shownCross == ZoneWarning.SCHOOL && ZoneWarning.EVENT_ENTER_ENTRY.equals(agreeLost.lastEvent()));

        // (4) Opposite record -> exits (not entry), and (5) 90-degree record -> neither enters nor exits.
        List<HafAipCameraReader.Camera> oppOnly = new ArrayList<HafAipCameraReader.Camera>();
        oppOnly.add(schoolRec(100, 28.0, 175, 3006)); // opposite (~175 deg off), 28 m lateral <= 30 m
        HafAipCameraReader.SchoolZonePass hitOpp = HafAipCameraReader.schoolZonePass(
                oppOnly, poseAt(90, 0f, 10f, 0L), poseAt(110, 0f, 10f, 1000L), SCHOOL_FILTER, ON_ROAD);
        check("opposite record within 30 m of track -> exits only (not entry)",
                !hitOpp.entryPassed && hitOpp.exitPassed && hitOpp.exitId == 3006);

        List<HafAipCameraReader.Camera> side90 = new ArrayList<HafAipCameraReader.Camera>();
        side90.add(schoolRec(100, 5.0, 90, 3001));     // +90 deg side street
        side90.add(schoolRec(100, -5.0, 270, 3002));   // -90 deg side street
        side90.add(schoolRec(100, 5.0, 115, 3003));    // skewed side street (outside +-45 deg of 0 and 180)
        side90.add(schoolRec(100, 35.0, 0, 3004));     // > 30 m lateral same-dir
        side90.add(schoolRec(100, 35.0, 180, 3005));   // > 30 m lateral opposite
        HafAipCameraReader.SchoolZonePass ignored90 = HafAipCameraReader.schoolZonePass(
                side90, poseAt(90, 0f, 10f, 0L), poseAt(110, 0f, 10f, 1000L), SCHOOL_FILTER, ON_ROAD);
        check("90-degree records and >30 m records -> neither enters nor exits",
                !ignored90.entryPassed && !ignored90.exitPassed);
        ZoneWarning ninetyOut = new ZoneWarning();
        ninetyOut.tick(N, ignored90.entryPassed, ignored90.entryId, N, ignored90.exitPassed, 20, 150, 100, "길", 0f, true);
        ZoneWarning ninetyIn = new ZoneWarning();
        ninetyIn.tick(N, true, 5001, N, false, 10, 150, 100, "길", 0f, true);
        ninetyIn.tick(N, ignored90.entryPassed, ignored90.entryId, N, ignored90.exitPassed, 20, 150, 100, "길", 0f, true);
        check("90-degree record neither enters when outside nor exits when inside",
                !ninetyOut.schoolActive() && ninetyIn.schoolActive());

        // GPS jump (> ZONE_MAX_SEG_M = 250 m) is ignored for both entry and exit.
        List<HafAipCameraReader.Camera> jumpRecs = new ArrayList<HafAipCameraReader.Camera>();
        jumpRecs.add(schoolRec(100, 0.0, 0, 6001));
        jumpRecs.add(schoolRec(200, 0.0, 180, 6002));
        HafAipCameraReader.SchoolZonePass jumpPass = HafAipCameraReader.schoolZonePass(
                jumpRecs, poseAt(0, 0f, 20f, 0L), poseAt(300, 0f, 20f, 1000L), SCHOOL_FILTER, ON_ROAD);
        check("implausibly long segment (>250 m GPS jump) triggers neither entry nor exit",
                !jumpPass.entryPassed && !jumpPass.exitPassed);

        // Four measured car drives (track metres):
        // Row 1: entry 226, stock begins 226, opposite 882, stock ends 890 (20 m steps around 882 -> 870, 890).
        double[] row1 = new double[45];
        row1[0] = 50; row1[1] = 100; row1[2] = 150; row1[3] = 200; row1[4] = 226;
        for (int i = 5; i < 42; i++) row1[i] = 226 + (i - 4) * 17.0; // reaches 855
        row1[42] = 870; row1[43] = 890; row1[44] = 910;
        checkCarRow("car row 1 (226..882->890)", 226, 882, row1, 226, 890);

        // Row 2: entry 271, opposite 474, ends 474.
        double[] row2 = {150, 200, 250, 271, 300, 350, 400, 450, 474, 490};
        checkCarRow("car row 2 (271..474->474)", 271, 474, row2, 271, 474);

        // Row 3: entry 85, opposite 205, sparse samples ending at 232.
        double[] row3 = {0, 40, 85, 130, 180, 232, 270};
        checkCarRow("car row 3 (85..205->232 sparse)", 85, 205, row3, 85, 232);

        // Row 4: entry 55, opposite 262, ends 262.
        double[] row4 = {0, 30, 55, 100, 150, 200, 240, 262, 280};
        checkCarRow("car row 4 (55..262->262)", 55, 262, row4, 55, 262);

        // Missing exit record: bounded at 1000 m driven.
        ZoneWarning bounded = new ZoneWarning();
        bounded.tick(N, true, 10, N, false, 10, 150, 100, "강남대로", 0f, true);
        check("bounded zone entered", bounded.schoolActive());
        for (int m = 0; m < 99; m++) {
            int s = bounded.tick(N, false, Integer.MIN_VALUE, 30, false, 10, 150, 100, "강남대로", 0f, true);
            if (!bounded.schoolActive() || s != ZoneWarning.SCHOOL) {
                check("still active before 1000 m at " + ((m + 1) * 10), false);
                break;
            }
        }
        check("still active at 990 m", bounded.schoolActive());
        int after1000 = bounded.tick(N, false, Integer.MIN_VALUE, 30, false, 10, 150, 100, "강남대로", 0f, true);
        check("ends at 1000 m without exit record and shows bump again",
                !bounded.schoolActive() && after1000 == ZoneWarning.BUMP
                && ZoneWarning.EVENT_EXIT_DISTANCE.equals(bounded.lastEvent()));

        // New entry record inside a zone resets the 1000 m bound and keeps it active.
        ZoneWarning reentry = new ZoneWarning();
        reentry.tick(N, true, 1, N, false, 10, 150, 100, "봉은사로", 0f, true);
        for (int m = 0; m < 70; m++) reentry.tick(N, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "봉은사로", 0f, true);
        reentry.tick(N, true, 2, N, false, 10, 150, 100, "봉은사로", 0f, true);
        check("new entry inside zone keeps active and resets distance",
                reentry.schoolActive() && reentry.activeDrivenM() == 0.0
                && ZoneWarning.EVENT_ENTER_REENTRY.equals(reentry.lastEvent()));
        for (int m = 0; m < 50; m++) reentry.tick(N, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "봉은사로", 0f, true);
        check("stays active 500 m past second entry (1200 m total)", reentry.schoolActive());

        // Clearly on another road: (a) different named road, (b) same named road curving 90 deg, (c) unnamed road turn >= 60 deg.
        ZoneWarning otherName = new ZoneWarning();
        otherName.tick(N, true, 1, N, false, 10, 150, 100, "길A", 0f, true);
        otherName.tick(N, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "길B", 0f, true);
        otherName.tick(N, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "길B", 0f, true);
        check("brief 2-tick other road name keeps zone", otherName.schoolActive());
        otherName.tick(N, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "길B", 0f, true);
        check("3 consecutive ticks on another named road ends zone",
                !otherName.schoolActive() && ZoneWarning.EVENT_EXIT_OFF_ROAD.equals(otherName.lastEvent()));

        ZoneWarning sameCurve = new ZoneWarning();
        sameCurve.tick(N, true, 1, N, false, 10, 150, 100, "굽은길", 0f, true);
        for (int a = 20; a <= 100; a += 20) {
            sameCurve.tick(N, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "굽은길", (float) a, true);
        }
        check("same named road curving 100 deg stays active", sameCurve.schoolActive());

        ZoneWarning unnamedTurn = new ZoneWarning();
        unnamedTurn.tick(N, true, 1, N, false, 10, 150, 100, "", 0f, true);
        unnamedTurn.tick(N, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "", 90f, true);
        unnamedTurn.tick(N, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "", 90f, true);
        check("unnamed road 2-tick turn keeps zone", unnamedTurn.schoolActive());
        unnamedTurn.tick(N, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "", 90f, true);
        check("unnamed road sustained 90-deg turn ends zone",
                !unnamedTurn.schoolActive() && ZoneWarning.EVENT_EXIT_OFF_ROAD.equals(unnamedTurn.lastEvent()));

        // Camera shown inside the zone + stop inside the zone (Fix 2 + Fix 3 integration).
        ZoneWarning camZone = new ZoneWarning();
        CameraFrame.Out type3 = CameraFrame.of(0, 3, 0, 30, 120.0, 28, 500);
        // Approaching entry record at 50 m (early warning active, zone NOT active yet): alert stays 3.
        camZone.tick(50, false, Integer.MIN_VALUE, N, false, 10, 150, 100, "학교길", 0f, true);
        check("camera alert stays 3 during early 150 m warning",
                CameraFrame.inSchoolZone(type3, camZone.schoolActive()).cameraSafetyAlert == 3);
        // Geometrically passing entry record: zone becomes active -> alert switches 3 -> 6 immediately.
        camZone.tick(N, true, 99, N, false, 10, 150, 100, "학교길", 0f, true);
        check("camera alert switches 3 -> 6 at entry record",
                camZone.schoolActive() && CameraFrame.inSchoolZone(type3, camZone.schoolActive()).cameraSafetyAlert == 6);
        // Stopped inside the zone (traffic light, movedM=0 for 60 ticks): stays active and keeps alert 6.
        for (int s = 0; s < 60; s++) {
            camZone.tick(N, false, Integer.MIN_VALUE, N, false, 0, 150, 100, "학교길", 0f, true);
        }
        check("stop inside zone keeps active and camera alert 6",
                camZone.schoolActive() && camZone.shown() == ZoneWarning.SCHOOL
                && CameraFrame.inSchoolZone(type3, camZone.schoolActive()).cameraSafetyAlert == 6);
        // Opposite record passed while camera is still shown: zone exits immediately, camera alert reverts to 3.
        camZone.tick(N, false, Integer.MIN_VALUE, N, true, 10, 150, 100, "학교길", 0f, true);
        check("opposite exit while camera shown reverts alert 6 -> 3 immediately",
                !camZone.schoolActive() && camZone.shown() == ZoneWarning.NONE
                && CameraFrame.inSchoolZone(type3, camZone.schoolActive()).cameraSafetyAlert == 3);

        // Existing zone frame encoding checks (preserved verbatim).
        CameraFrame.Out school = CameraFrame.zone(ZoneWarning.SCHOOL);
        check("school frame = wz 2 / csa 53, no camera, no limit", school != null && school.warningZone == 2
                && school.cameraSafetyAlert == 53 && school.speedInfoType == 0 && school.speedLimit == 0
                && school.overSpeedAlarm == 0);
        CameraFrame.Out bump = CameraFrame.zone(ZoneWarning.BUMP);
        check("bump frame = wz 8 / csa 59", bump != null && bump.warningZone == 8 && bump.cameraSafetyAlert == 59
                && bump.speedInfoType == 0);
        check("unconfirmed zones are not produced", CameraFrame.zone(1) == null && CameraFrame.zone(4) == null
                && CameraFrame.zone(0) == null);
        check("zone frames differ from each other", !school.equals(bump));
        check("camera frames keep warningZone 0", CameraFrame.of(0, 1, 0, 60, 100, 50, 500).warningZone == 0);
        if (failures > 0) { System.out.println(failures + " failures"); System.exit(1); }
        System.out.println("ZoneWarningTest: all passed");
    }
}
