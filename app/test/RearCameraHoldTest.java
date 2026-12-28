package kr.gen5w.map;

public final class RearCameraHoldTest {
    static int failures;
    static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }

    static final int LAT_U = (int) Math.round(37.45 * 360000.0), LON_U = (int) Math.round(126.80 * 360000.0);
    static final double M_PER_LON = 111320.0 * Math.cos(Math.toRadians(37.45));

    /** Vehicle on the camera's latitude, metres east (+) of it, driving east (90 deg). */
    static VehiclePose at(double eastM, float bearing) {
        return new VehiclePose(LAT_U / 360000.0, LON_U / 360000.0 + eastM / M_PER_LON, bearing, 15f, 5f, 0L);
    }

    static HafAipCameraReader.Camera cam(int id, int type, int sub, boolean rear) {
        return new HafAipCameraReader.Camera(LON_U, LAT_U, 90, 50, type, sub, 0, id, rear);
    }

    static HafAipCameraReader.Ahead ahead(HafAipCameraReader.Camera c, double d) {
        return new HafAipCameraReader.Ahead(c, d, 0.0);
    }

    public static void main(String[] args) {
        HafAipCameraReader.Camera rear = cam(1, 3, 0, true);
        RearCameraHold h = new RearCameraHold();
        check("approach passes through", h.apply(ahead(rear, 120), at(-120, 90f), 0L).distM == 120);
        check("armed close ahead", h.apply(ahead(rear, 30), at(-30, 90f), 2000L).distM == 30);
        HafAipCameraReader.Ahead held = h.apply(null, at(10, 90f), 4000L);
        check("held at 0 m just past the pole", held != null && held.camera.id == 1 && held.distM == 0.0 && h.holding());
        check("still held at 45 m past", h.apply(null, at(45, 90f), 6000L) != null);
        check("released at 50 m past (stock 0x32)", h.apply(null, at(51, 90f), 7000L) == null && !h.holding());
        check("not re-held after release", h.apply(null, at(30, 90f), 7100L) == null);

        HafAipCameraReader.Camera next = cam(2, 1, 0, false);
        RearCameraHold k = new RearCameraHold();
        k.apply(ahead(rear, 20), at(-20, 90f), 0L);
        HafAipCameraReader.Ahead kept = k.apply(ahead(next, 400), at(5, 90f), 1000L);
        check("the passed rear camera wins over the next camera during its 50 m", kept.camera.id == 1 && kept.distM == 0.0);
        check("then the next camera", k.apply(ahead(next, 340), at(60, 90f), 4000L).camera.id == 2);

        RearCameraHold o = new RearCameraHold();
        o.apply(ahead(cam(3, 3, 0, false), 20), at(-20, 90f), 0L);
        check("an ordinary camera ends at the pole", o.apply(null, at(5, 90f), 1000L) == null);

        RearCameraHold s = new RearCameraHold();
        s.apply(ahead(cam(4, 1, 2, true), 20), at(-20, 90f), 0L);
        check("a rear section start (kind 4) is not held", s.apply(null, at(5, 90f), 1000L) == null);
        RearCameraHold e = new RearCameraHold();
        e.apply(ahead(cam(5, 1, 3, true), 20), at(-20, 90f), 0L);
        check("a rear section end (kind 5) is held", e.apply(null, at(5, 90f), 1000L) != null);

        RearCameraHold far = new RearCameraHold();
        far.apply(ahead(rear, 200), at(-200, 90f), 0L);
        check("not armed when it vanished far ahead (turned off)", far.apply(null, at(-150, 0f), 1000L) == null);

        RearCameraHold turn = new RearCameraHold();
        turn.apply(ahead(rear, 25), at(-25, 90f), 0L);
        check("turned away (bearing 180 off) releases", turn.apply(null, at(-10, 0f), 1000L) == null);

        RearCameraHold stop = new RearCameraHold();
        stop.apply(ahead(rear, 10), at(-10, 90f), 0L);
        check("held while stopped just past", stop.apply(null, at(3, 90f), 5000L) != null);
        check("time guard releases", stop.apply(null, at(3, 90f), 5000L + RearCameraHold.MAX_HOLD_MS + 1) == null);

        // Car 2026-12-27 10:43: stopped just past the pole, the warning stayed for 95 s of red light.
        RearCameraHold light = new RearCameraHold();
        check("a camera ahead is not released by a stop", !light.standing());
        light.apply(ahead(rear, 10), at(-10, 90f), 0L);
        check("armed but still ahead", !light.standing());
        light.apply(null, at(5, 90f), 1000L);
        check("a stop past the pole ends the hold", light.standing() && !light.holding());
        check("and it does not come back", light.apply(null, at(8, 90f), 2000L) == null);

        if (failures != 0) { System.out.println(failures + " failures"); System.exit(1); }
    }
}
