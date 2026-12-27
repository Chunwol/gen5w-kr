package kr.gen5w.map;

public final class CameraBridgeTest {
    static void check(String name, boolean ok) { if (!ok) throw new AssertionError(name); }

    static VehiclePose pose(float bearing, float mps) { return new VehiclePose(37.45, 126.80, bearing, mps, 5f, 0L); }

    static HafAipCameraReader.Ahead cam(int id, double d) {
        return new HafAipCameraReader.Ahead(new HafAipCameraReader.Camera(0, 0, 90, 70, 1, 0, 0, id), d, 0.0);
    }

    public static void main(String[] args) {
        CameraBridge b = new CameraBridge();
        check("nothing to bridge", b.apply(null, pose(90, 20), 0) == null);
        check("found passes through", b.apply(cam(47, 467), pose(90, 20), 1000).distM == 467);
        // Car 2026-12-27 11:03:49: lost for 2 s at 74 km/h, then back at 402 m.
        HafAipCameraReader.Ahead a = b.apply(null, pose(90, 20), 2000);
        check("one missed look keeps it, 20 m nearer", a != null && a.camera.id == 47 && Math.abs(a.distM - 447) < 0.1);
        a = b.apply(null, pose(95, 20), 3000);
        check("two missed looks", a != null && Math.abs(a.distM - 427) < 0.1);
        check("found again", b.apply(cam(47, 402), pose(90, 20), 4000).distM == 402);
        check("a farther camera does not replace the lost nearer one", b.apply(cam(48, 480), pose(90, 20), 5000).camera.id == 47);
        check("but after 4 s it does", b.apply(cam(48, 400), pose(90, 20), 8100).camera.id == 48);
        check("a nearer camera at once", b.apply(cam(49, 90), pose(90, 20), 9000).camera.id == 49);

        b = new CameraBridge();
        b.apply(cam(1, 100), pose(90, 20), 0);
        check("lost for good after 4 s", b.apply(null, pose(90, 5), 4001) == null);
        check("and it stays lost", b.apply(null, pose(90, 5), 4100) == null);

        b = new CameraBridge();
        b.apply(cam(1, 15), pose(90, 20), 0);
        check("passed, not lost", b.apply(null, pose(90, 20), 1000) == null);

        b = new CameraBridge();
        b.apply(cam(1, 200), pose(90, 10), 0);
        check("turned off the road", b.apply(null, pose(130, 10), 1000) == null);

        b = new CameraBridge();
        b.apply(cam(1, 200), pose(90, 10), 0);
        for (long t = 1000; t <= 60000; t += 1000) b.standing(t);
        a = b.apply(null, pose(90, 5), 61000);
        check("a red light does not use up the time", a != null && Math.abs(a.distM - 195) < 0.1);
        b.reset();
        check("reset", b.apply(null, pose(90, 5), 62000) == null);
        System.out.println("PASS CameraBridgeTest");
    }
}
