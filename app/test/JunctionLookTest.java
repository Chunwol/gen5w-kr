package kr.gen5w.core;

import kr.gen5w.hud.Maneuver;
import kr.gen5w.map.HudMapMatcher;
import kr.gen5w.map.VehiclePose;

/** The guidance thread asks for a junction and goes on; it never waits for the map. */
public final class JunctionLookTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }
    static Maneuver turn(int index, int type, String road) {
        Maneuver m = new Maneuver();
        m.component = 5; m.index = index; m.type = type; m.afterRoad = road;
        return m;
    }

    public static void main(String[] a) {
        VehiclePose pose = new VehiclePose(37.4, 126.9, 0f, 10f, 5f, 0L);
        HudMapMatcher.MatchResult no = HudMapMatcher.MatchResult.failed("unsure"), other = HudMapMatcher.MatchResult.failed("snap_miss");
        JunctionLook look = new JunctionLook();
        Maneuver right = turn(3, 2, "A"), left = turn(6, 1, "B");
        JunctionLook.Ask one = look.ask(1000, pose, right, 0x43, 400, null);
        check("the first question is searched", one != null && one.distanceM == 400 && one.maneuver != right);
        check("no answer yet", look.answer(right, 0x43, 1000) == null);
        check("the same turn again does not queue up", look.ask(1100, pose, right, 0x43, 390, null) == null);
        JunctionLook.Done done = look.done(one, no, 1500);
        check("a first answer is drawn", done.changed && done.next == null);
        check("it is there for this turn only", look.answer(right, 0x43, 1500) == no && look.answer(left, 0x46, 1500) == null
                && look.answer(right, 0x42, 1500) == null);
        check("not asked again at every distance", look.ask(1400, pose, right, 0x43, 380, null) == null);
        JunctionLook.Ask two = look.ask(1500, pose, right, 0x43, 380, null);
        check("asked again after a while", two != null && look.answer(right, 0x43, 1600) == no);

        check("the next turn waits for the running search", look.ask(1600, pose, left, 0x46, 900, null) == null);
        check("a newer question replaces the waiting one", look.ask(1700, pose, left, 0x46, 880, null) == null);
        done = look.done(two, other, 1800);
        check("an answer that draws the same is not drawn again", !done.changed);
        check("the newest waiting question goes next", done.next != null && done.next.distanceM == 880 && done.next.key.contains("|6|"));
        JunctionLook.Ask three = done.next;
        check("a late answer of an old search is dropped", !look.done(two, no, 1900).changed && look.answer(left, 0x46, 1900) == null);
        look.done(three, no, 2000);
        check("the answer lasts a few seconds", look.answer(left, 0x46, 1700 + JunctionLook.KEEP_MS) == no
                && look.answer(left, 0x46, 1701 + JunctionLook.KEEP_MS) == null);

        JunctionLook.Ask four = look.ask(9000, pose, left, 0x46, 500, null);
        look.reset();
        done = look.done(four, no, 9100);
        check("after a reset a search under way counts for nothing", !done.changed && done.next == null && look.answer(left, 0x46, 9100) == null);
        check("and the next question starts at once", look.ask(9100, pose, left, 0x46, 490, null) != null);
        check("a search that never comes back stops nothing", look.ask(9200, pose, right, 0x43, 100, null) == null
                && look.ask(9100 + JunctionLook.LOST_MS, pose, right, 0x43, 90, null) != null);
        check("no place, no question", new JunctionLook().ask(1, null, right, 0x43, 400, null) == null);

        Maneuver known = turn(3, 2, "A");
        known.next = left;
        check("the turn after it changes the question", !JunctionLook.key(right, 0x43).equals(JunctionLook.key(known, 0x43)));
        if (failures > 0) throw new AssertionError(failures + " failed");
    }
}
