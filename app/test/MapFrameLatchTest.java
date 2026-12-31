import kr.gen5w.hud.Maneuver;
import kr.gen5w.hud.MapFrameLatch;
import kr.gen5w.hud.StockTurn;

public final class MapFrameLatchTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }

    static StockTurn.Frame f(int type, int mask, int dir) { return new StockTurn.Frame(type, mask, dir, 0, true); }

    static boolean same(StockTurn.Frame a, StockTurn.Frame b) { return MapFrameLatch.sameFrame(a, b); }

    public static void main(String[] args) {
        // 2026-12-17 18:15:26-38 (Kakao, no exit angle): the phone left turn was drawn as 32/0x801/270deg for 350 m,
        // then the map matched nodes 1230, 1231, 1235 of one multi-node junction in turn and the arrow went
        // 315 -> 225 -> 292.5 deg within five seconds.
        StockTurn.Frame base = f(32, 0x801, 36);
        MapFrameLatch l = new MapFrameLatch();
        String k = "5|1|70|항동초등학교";
        check("base shown while the map rejects", same(l.choose(k, base, base, null, 394), base));
        check("base kept on the approach", same(l.choose(k, base, base, null, 43), base));
        check("late map change below 60 m refused (315 deg)", same(l.choose(k, base, f(32, 0x2008, 42), null, 34), base));
        check("late map change refused (225 deg)", same(l.choose(k, base, f(32, 0x221, 30), null, 26), base));
        check("late map change refused (292.5 deg)", same(l.choose(k, base, f(32, 0x1008, 39), null, 14), base));
        check("no lanes from a refused match", l.lanes() == null);

        // 2026-12-17 18:13:36-49: matched at 99 m (node 121, 270 deg), then at 8 m node 200 of the next
        // roundabout (292.5 deg) replaced it.
        MapFrameLatch r = new MapFrameLatch();
        StockTurn.Frame phone = f(13, 0x1, 36);
        StockTurn.Frame first = f(13, 0x801, 36);
        byte[] lanes = new byte[81];
        check("first map frame accepted at 99 m", same(r.choose("a", phone, first, lanes, 99), first));
        check("lanes of the held match", r.lanes() == lanes);
        check("a different node later is ignored", same(r.choose("a", phone, f(13, 0x1021, 39), null, 8), first));
        check("held lanes stay with the held frame", r.lanes() == lanes);
        check("a rejected update keeps the held frame", same(r.choose("a", phone, phone, null, 5), first));

        // 12/18 17:24:26-29: node 607 (walk 209 m, phone 290 m, error 81 m) was drawn first; node 94 (error 1 m)
        // replaces it once, after which node 607 can no longer take the frame back.
        MapFrameLatch b2 = new MapFrameLatch();
        StockTurn.Frame n607 = f(13, 0x1001, 39), n94 = f(13, 0x811, 36), ph = f(13, 0x801, 36);
        check("first match held", same(b2.choose("x", ph, n607, null, 398, 81), n607));
        check("much better match replaces it", same(b2.choose("x", ph, n94, null, 290, 1), n94));
        check("worse match cannot take it back", same(b2.choose("x", ph, n607, null, 288, 81), n94));
        check("unknown error never replaces", same(b2.choose("x", ph, f(13, 0x41, 12), null, 280), n94));
        MapFrameLatch b3 = new MapFrameLatch();
        b3.choose("y", ph, n607, null, 100, 81);
        check("no replacement below 60 m", same(b3.choose("y", ph, n94, null, 50, 1), n607));
        MapFrameLatch b4 = new MapFrameLatch();
        b4.choose("w", ph, n607, null, 300, 30);
        check("a slightly better match does not replace", same(b4.choose("w", ph, n94, null, 290, 1), n607));

        // A junction confirmed by the phone's next maneuver replaces one that was not, whatever the distance error
        // (12/13 08:42: node 2173 at 20 m error, the real node 197 at 25 m), and is not given back.
        MapFrameLatch b5 = new MapFrameLatch();
        b5.choose("v", ph, n607, null, 480, 20);
        check("confirmed junction replaces an unconfirmed one", same(b5.choose("v", ph, n94, null, 470, 25, true), n94));
        check("unconfirmed junction cannot take it back", same(b5.choose("v", ph, n607, null, 300, 0, false), n94));
        check("a worse confirmed one does not replace it", same(b5.choose("v", ph, f(13, 0x41, 12), null, 290, 24, true), n94));
        MapFrameLatch b6 = new MapFrameLatch();
        b6.choose("u", ph, n607, null, 480, 20);
        check("confirmed junction equal to the phone frame drops the wrong one", same(b6.choose("u", ph, ph, null, 400, 5, true), ph));
        MapFrameLatch b7 = new MapFrameLatch();
        b7.choose("t", ph, n607, null, 100, 20);
        check("no confirmed replacement below 60 m", same(b7.choose("t", ph, n94, null, 50, 5, true), n607));

        // A map change early enough is taken even after the phone frame was drawn (MAPGUIDE at 156 m, 18:15:53).
        MapFrameLatch g = new MapFrameLatch();
        StockTurn.Frame p2 = f(13, 0x801, 36);
        g.choose("b", p2, p2, null, 165);
        StockTurn.Frame guide = f(13, 0x1011, 39);
        check("early map change after the phone frame accepted", same(g.choose("b", p2, guide, null, 156), guide));
        check("then held", same(g.choose("b", p2, p2, null, 140), guide));

        // Without a prior phone frame (the first frame of this maneuver), a near match is taken at any distance.
        MapFrameLatch n = new MapFrameLatch();
        check("first frame of a maneuver may be a map frame", same(n.choose("c", p2, guide, null, 30), guide));

        // A turn first announced at 50 m: the phone frame drawn until the map answers is no decision yet.
        MapFrameLatch w = new MapFrameLatch();
        check("phone frame while the map is asked", same(w.choose("w", p2, p2, null, 50, Double.NaN, false, true), p2));
        check("its junction is still taken", same(w.choose("w", p2, guide, null, 46, 3.0, false, false), guide));
        check("and held while the map is asked again", same(w.choose("w", p2, p2, null, 40, Double.NaN, false, true), guide));
        MapFrameLatch x = new MapFrameLatch();
        x.choose("x", p2, p2, null, 50, Double.NaN, false, true);
        x.choose("x", p2, p2, null, 46, Double.NaN, false, false);
        check("a map that found nothing keeps the phone frame", same(x.choose("x", p2, guide, null, 40, 3.0, false, false), p2));

        // A new maneuver, a far/near switch or a distance jump (a repeated turn with the same name) starts over.
        check("new maneuver key resets", same(r.choose("z", phone, f(13, 0x41, 12), null, 300), f(13, 0x41, 12)));
        MapFrameLatch j = new MapFrameLatch();
        j.choose("d", p2, guide, null, 50);
        check("distance jump resets", same(j.choose("d", p2, p2, null, 380), p2));
        MapFrameLatch fn = new MapFrameLatch();
        StockTurn.Frame far = new StockTurn.Frame(0x46, 0, 0, 0, false);
        fn.choose("e", far, new StockTurn.Frame(0x4c, 0, 0, 0, false), null, 700);
        check("far -> near starts a new hold", same(fn.choose("e", p2, guide, null, 390), guide));

        // The key ignores the list index: Kakao re-sends the same turn under a new index (idx 13 -> 15).
        Maneuver m1 = new Maneuver(); m1.component = 5; m1.index = 13; m1.type = 1; m1.afterRoad = "항동초등학교";
        Maneuver m2 = new Maneuver(); m2.component = 5; m2.index = 15; m2.type = 1; m2.afterRoad = "항동초등학교";
        check("key ignores the index", MapFrameLatch.key(m1, 0x46).equals(MapFrameLatch.key(m2, 0x46)));
        check("key differs by icon", !MapFrameLatch.key(m1, 0x46).equals(MapFrameLatch.key(m1, 0x43)));
        check("reset clears", resetClears());

        if (failures != 0) { System.out.println(failures + " failures"); System.exit(1); }
    }

    static boolean resetClears() {
        MapFrameLatch l = new MapFrameLatch();
        StockTurn.Frame b = f(13, 1, 36), m = f(13, 0x801, 36);
        l.choose("k", b, m, null, 100);
        l.reset();
        return same(l.choose("k", b, b, null, 90), b) && l.lanes() == null;
    }
}
