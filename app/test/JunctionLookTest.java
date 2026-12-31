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

    /** One update of a turn: what the guidance thread does with it. */
    static JunctionLook.Ask show(JunctionLook look, long t, Maneuver m, int icon, long meters) {
        return look.ask(t, POSE, m, icon, meters, meters, null);
    }
    static final VehiclePose POSE = new VehiclePose(37.4, 126.9, 0f, 10f, 5f, 0L);

    public static void main(String[] a) {
        HudMapMatcher.MatchResult no = HudMapMatcher.MatchResult.failed("unsure"), other = HudMapMatcher.MatchResult.failed("snap_miss");
        JunctionLook look = new JunctionLook();
        Maneuver right = turn(3, 2, "A"), left = turn(6, 1, "B");
        check("nothing asked is not pending", !look.pending(999));
        JunctionLook.Ask one = look.ask(1000, POSE, right, 0x43, 410, 400, null);
        check("the first question is searched from where the car is now", one != null && one.distanceM == 400 && one.maneuver != right);
        check("no answer yet, but it is on its way", look.answer() == null && look.pending(1000));
        check("the same turn again does not queue up", show(look, 1100, right, 0x43, 390) == null && look.answer() == null);
        JunctionLook.Done done = look.done(one, no, 1500);
        check("a first answer is drawn", done.changed && done.next == null && look.answer() == no && !look.pending(1500));
        check("not asked again at every distance", show(look, 1400, right, 0x43, 380) == null && look.answer() == no);
        JunctionLook.Ask two = show(look, 1500, right, 0x43, 380);
        check("asked again after a while, with the old answer until then", two != null && look.answer() == no);

        check("the next turn waits for the running search", show(look, 1600, left, 0x46, 900) == null);
        check("and does not get the answer of the turn before", look.answer() == null && look.pending(1600));
        check("a newer question replaces the waiting one", show(look, 1700, left, 0x46, 880) == null);
        done = look.done(two, other, 1800);
        check("an answer for the turn before is not drawn", !done.changed && look.answer() == null);
        check("the newest waiting question goes next", done.next != null && done.next.distanceM == 880 && done.next.key.contains("|6|"));
        JunctionLook.Ask three = done.next;
        check("a late answer of an old search is dropped", !look.done(two, no, 1900).changed && look.answer() == null);
        check("the turn's own answer is drawn", look.done(three, no, 2000).changed && look.answer() == no);
        check("an answer that draws the same is not drawn again",
                !look.done(show(look, 2600, left, 0x46, 860), other, 2700).changed && look.answer() == other);
        check("another icon is another question", show(look, 2800, left, 0x42, 850) != null && look.answer() == null);

        JunctionLook.Ask four = show(look, 9000, left, 0x46, 500);
        look.reset();
        done = look.done(four, no, 9100);
        check("after a reset a search under way counts for nothing", !done.changed && done.next == null && look.answer() == null);
        check("and the next question starts at once", show(look, 9100, left, 0x46, 490) != null);
        check("a search that never comes back stops nothing", show(look, 9200, right, 0x43, 100) == null
                && show(look, 9100 + JunctionLook.LOST_MS, right, 0x43, 90) != null);
        check("and is not waited for", look.pending(9200 + JunctionLook.PENDING_MS - 1) && !look.pending(9200 + JunctionLook.PENDING_MS));
        look = new JunctionLook();
        check("no place, no question", look.ask(1, null, right, 0x43, 400, 400, null) == null && !look.pending(1));

        // Waiting at a red light: distances far apart, the junction stays the same.
        look = new JunctionLook();
        look.done(show(look, 0, right, 0x43, 120), no, 300);
        look.answer();
        JunctionLook.Ask later = show(look, 97000, right, 0x43, 118);
        check("the answer stays while the car stands", later != null && look.answer() == no);
        check("so nothing has to be drawn again", !look.done(later, no, 97300).changed);

        // Android Auto turns carry no number: the next right turn into an unnamed road looks like this one.
        look = new JunctionLook();
        Maneuver unnamed = turn(0, 2, null);
        look.done(show(look, 0, unnamed, 0x43, 20), no, 100);
        check("the turn at 20 m has its answer", look.answer() == no);
        JunctionLook.Ask before = show(look, 700, unnamed, 0x43, 14);
        check("its next search is under way", before != null);
        check("the next turn at 300 m is not drawn with it", show(look, 900, unnamed, 0x43, 300) == null && look.answer() == null);
        done = look.done(before, other, 1000);
        check("nor with the answer that was still coming", !done.changed && look.answer() == null);
        check("it gets its own search", done.next != null && done.next.distanceM == 300);
        look.done(done.next, other, 1200);
        check("and its own answer", look.answer() == other);
        check("a phone distance that wavers is the same turn", show(look, 1300, unnamed, 0x43, 308) == null && look.answer() == other);
        show(look, 2300, unnamed, 0x43, 120);
        check("200 m nearer within a second is another route", look.answer() == null);

        // The phone sends the same turn under a new number, or gets to know the turn after it.
        look = new JunctionLook();
        look.done(show(look, 0, right, 0x43, 200), no, 100);
        look.answer();
        Maneuver known = turn(7, 2, "A");
        known.next = left;
        check("the turn after it changes the question", !JunctionLook.key(right, 0x43).equals(JunctionLook.key(known, 0x43)));
        check("asked at once, drawn with the old answer meanwhile", show(look, 200, known, 0x43, 196) != null && look.answer() == no);
        if (failures > 0) throw new AssertionError(failures + " failed");
    }
}
