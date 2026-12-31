import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import kr.gen5w.core.HudOptions;
import kr.gen5w.core.CpuShare;
import kr.gen5w.core.IoDelayWatch;
import kr.gen5w.core.MapLookHandover;
import kr.gen5w.hud.CameraFrame;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.map.HafAipCameraReader;
import kr.gen5w.map.VehiclePose;

/** JVM tests for Fix 1: map-thread hand-over, staleness, distance compensation, bounded slow-look hold, and GUIDELATE. */
public final class MapLookHandoverTest {
    private static int failures;

    private static void check(String name, boolean ok) {
        if (ok) System.out.println("PASS " + name);
        else { failures++; System.out.println("FAIL " + name); }
    }

    private static VehiclePose pose(double northM, float bearing, float speedMps, long ms) {
        return new VehiclePose(37.50 + northM / 111132.0, 126.95, bearing, speedMps, 4f, ms);
    }

    private static HafAipCameraReader.Ahead cam(int id, double distM) {
        return new HafAipCameraReader.Ahead(new HafAipCameraReader.Camera(0, 0, 0, 60, 1, 0, 0, id, false), distM, 0.0);
    }

    public static void main(String[] args) throws Exception {
        HudOptions opts = HudOptions.defaults();

        // 1. Single look in flight & immutable snapshot copy.
        MapLookHandover h = new MapLookHandover();
        Maneuver mv = new Maneuver();
        mv.type = 2; mv.afterRoad = "테헤란로";
        MapLookHandover.Request req1 = h.tryStart(1000L, pose(0, 0f, 20f, 1000L), true, true, opts, mv, 300L, 900L, 0x43, false);
        check("first look starts", req1 != null && h.isInFlight());
        mv.afterRoad = "mutated";
        check("snapshot maneuver is isolated from later io mutations", "테헤란로".equals(req1.routeManeuver.afterRoad));
        check("no second look queued while first is in flight",
                h.tryStart(2000L, pose(20, 0f, 20f, 2000L), true, true, opts, mv, 280L, 1900L, 0x43, false) == null);
        check("matching result accepted and releases in-flight slot", h.acceptResult(req1.seq, req1.epoch, false) && !h.isInFlight());

        // 2. Staleness checks: route stop/restart, stopping, HUD options changed, phone guidance ended.
        MapLookHandover.Request req2 = h.tryStart(3000L, pose(40, 0f, 20f, 3000L), true, true, opts, mv, 260L, 2900L, 0x43, false);
        h.invalidate(); // route stopped / phone guidance ended (does NOT reset RoadTracker)
        check("stale result rejected after invalidate, and in-flight slot released",
                !h.acceptResult(req2.seq, req2.epoch, false) && !h.isInFlight());
        MapLookHandover.Request req3 = h.tryStart(4000L, pose(60, 0f, 20f, 4000L), true, true, opts, mv, 240L, 3900L, 0x43, false);
        check("next look starts with newer epoch after route stop", req3 != null && req3.epoch > req2.epoch);
        check("result rejected when service is stopping", !h.acceptResult(req3.seq, req3.epoch, true) && !h.isInFlight());

        // 3. Camera distance compensation for slow look duration.
        VehiclePose p0 = pose(0, 0f, 20f, 10000L);
        VehiclePose p1 = pose(60, 0f, 20f, 13000L); // 3 s later, moved 60 m
        HafAipCameraReader.Ahead adj = MapLookHandover.adjustCamera(cam(47, 300.0), p0, 10000L, p1, 13000L);
        check("slow look compensates camera distance (300 - 60 = 240 m)", adj != null && Math.abs(adj.distM - 240.0) < 1.5);
        HafAipCameraReader.Ahead passed = MapLookHandover.adjustCamera(cam(47, 40.0), p0, 10000L, p1, 13000L);
        check("camera passed during slow look is dropped", passed == null);
        VehiclePose turned = pose(40, 90f, 15f, 13000L);
        check("camera invalidated when car turned sharply during slow look",
                MapLookHandover.adjustCamera(cam(47, 300.0), p0, 10000L, turned, 13000L) == null);
        // Car braked to a stop during slow look (moved only 10 m, noisy bearing 85 deg while stopped): still kept!
        VehiclePose stoppedNoisy = pose(10, 85f, 0.2f, 12000L);
        HafAipCameraReader.Ahead keptAtStop = MapLookHandover.adjustCamera(cam(47, 80.0), p0, 10000L, stoppedNoisy, 12000L);
        check("braking to a stop with noisy GPS bearing keeps camera ahead",
                keptAtStop != null && Math.abs(keptAtStop.distM - 70.0) < 1.5);

        // 4. Slow look > 3 s lease (5 s parcel load): no blink while still ahead, bounded if stuck forever.
        MapLookHandover slow = new MapLookHandover();
        slow.rememberCamera(cam(77, 250.0), 0f, 1000L, false);
        MapLookHandover.Request slowReq = slow.tryStart(2000L, pose(20, 0f, 20f, 2000L), true, true, opts, null, -1, -1, 0, false);
        check("slow look in flight", slowReq != null && slow.isInFlight());
        // Ticks at 3 s, 4 s, 5 s, 6 s, 7 s (5 s in flight, exceeding 3 s NaviAdapters lease): keeps refreshing!
        long lastLeaseRefreshMs = 1000L;
        boolean blinked = false;
        double lastDist = 250.0;
        for (long t = 3000L; t <= 7000L; t += 1000L) {
            VehiclePose cur = pose(20 + (t - 2000L) * 0.02, 0f, 20f, t);
            MapLookHandover.SlowHold hold = slow.slowTick(t, cur, true, false);
            if (hold.action != MapLookHandover.SlowHold.KEEP_CAMERA || hold.camera == null
                    || hold.camera.camera.id != 77 || !(hold.camera.distM < lastDist)) {
                blinked = true;
            } else {
                // Lease gap stays <= 2 s (< 3 s CAMERA_MAX_AGE_MS)
                if (t - lastLeaseRefreshMs >= 3000L) blinked = true;
                lastLeaseRefreshMs = t;
                lastDist = hold.camera.distM;
            }
        }
        check("5 s parcel load refreshes lease at 1 Hz without blinking (no >=3s gap)", !blinked && Math.abs(lastDist - 130.0) < 0.5);

        // Stuck map thread past MAX_SLOW_HOLD_MS (8 s): must drop item cleanly.
        MapLookHandover.SlowHold expired = slow.slowTick(2000L + MapLookHandover.MAX_SLOW_HOLD_MS + 1L,
                pose(200, 0f, 10f, 10001L), true, false);
        check("stuck map thread past MAX_SLOW_HOLD_MS clears item (bounded)", expired.action == MapLookHandover.SlowHold.CLEAR);
        slow.acceptResult(slowReq.seq, slowReq.epoch, false);

        // Slow look where camera is passed mid-look: stops holding camera right when distance hits 0.
        MapLookHandover passSlow = new MapLookHandover();
        passSlow.rememberCamera(cam(88, 30.0), 0f, 1000L, false);
        passSlow.tryStart(2000L, pose(20, 0f, 20f, 2000L), true, true, opts, null, -1, -1, 0, false);
        MapLookHandover.SlowHold afterPass = passSlow.slowTick(3000L, pose(60, 0f, 20f, 3000L), true, false);
        check("slow look drops camera once extrapolated distance reaches 0",
                afterPass.action == MapLookHandover.SlowHold.KEEP_NON_CAMERA);

        // Slow look where car turns off road (>30 deg): clears immediately.
        MapLookHandover turnSlow = new MapLookHandover();
        turnSlow.rememberCamera(cam(89, 200.0), 0f, 1000L, false);
        turnSlow.tryStart(2000L, pose(20, 0f, 15f, 2000L), true, true, opts, null, -1, -1, 0, false);
        MapLookHandover.SlowHold afterTurn = turnSlow.slowTick(3000L, pose(35, 60f, 15f, 3000L), true, false);
        check("slow look clears camera if car turns away", afterTurn.action == MapLookHandover.SlowHold.CLEAR);

        // Slow look invalidated by options change / guidance end: slowTick immediately returns CLEAR.
        MapLookHandover optSlow = new MapLookHandover();
        optSlow.rememberCamera(cam(90, 200.0), 0f, 1000L, false);
        MapLookHandover.Request optReq = optSlow.tryStart(2000L, pose(20, 0f, 15f, 2000L), true, true, opts, null, -1, -1, 0, false);
        optSlow.invalidate(); // user turned camera off
        check("invalidated slow look stops holding immediately",
                optSlow.slowTick(3000L, pose(35, 0f, 15f, 3000L), true, false).action == MapLookHandover.SlowHold.CLEAR);
        check("result from before options change is rejected", !optSlow.acceptResult(optReq.seq, optReq.epoch, false));

        // 5. Real concurrency check: blocked map thread never delays turn guidance on io thread.
        final CountDownLatch mapEntered = new CountDownLatch(1);
        final CountDownLatch releaseMap = new CountDownLatch(1);
        final CountDownLatch mapDone = new CountDownLatch(1);
        final AtomicInteger guidanceHandled = new AtomicInteger(0);
        final AtomicLong maxGuidanceMs = new AtomicLong(0L);
        final MapLookHandover conc = new MapLookHandover();
        conc.rememberCamera(cam(55, 400.0), 0f, 0L, false);
        final MapLookHandover.Request concReq = conc.tryStart(1000L, pose(0, 0f, 20f, 1000L), true, true, opts, null, -1, -1, 0, false);
        Thread mapThread = new Thread(new Runnable() {
            public void run() {
                mapEntered.countDown();
                try { releaseMap.await(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
                mapDone.countDown();
            }
        }, "test-map");
        mapThread.start();
        check("map worker entered slow parcel load", mapEntered.await(2, TimeUnit.SECONDS));
        for (int i = 0; i < 5; i++) {
            long t0 = System.nanoTime();
            // Simulate turn guidance + slow-look keep-alive running on io while map thread is blocked.
            MapLookHandover.SlowHold sh = conc.slowTick(2000L + i * 1000L, pose(20 + i * 20, 0f, 20f, 2000L + i * 1000L), true, false);
            CameraFrame.Out frame = sh.camera == null ? null
                    : CameraFrame.of(sh.camera.camera.grp, sh.camera.camera.type, sh.camera.camera.sub,
                            sh.camera.camera.speedKmh, sh.camera.distM, 60, opts.cameraM);
            if (frame != null) guidanceHandled.incrementAndGet();
            long elapsedMs = (System.nanoTime() - t0) / 1000000L;
            if (elapsedMs > maxGuidanceMs.get()) maxGuidanceMs.set(elapsedMs);
        }
        releaseMap.countDown();
        check("map worker exited cleanly", mapDone.await(2, TimeUnit.SECONDS));
        mapThread.join(1000L);
        check("guidance on io stayed unblocked while map thread stalled (maxMs=" + maxGuidanceMs.get() + ")",
                guidanceHandled.get() == 5 && maxGuidanceMs.get() < 200L);
        check("late map look finishes and releases in-flight", conc.acceptResult(concReq.seq, concReq.epoch, false) && !conc.isInFlight());

        // 6. IoDelayWatch (GUIDELATE): threshold >= 800 ms, culprit naming, rate limit, no coordinates.
        IoDelayWatch watch = new IoDelayWatch();
        watch.recordJob("outputRetry", 1000L, 1799L);
        check("wait below 800 ms is not logged", watch.checkGuidanceWait(1000L, 1799L) == null);
        watch.recordJob("applyMapMatch", 2000L, 3250L);
        watch.recordJob("cameraTick", 3250L, 3251L); // tiny 1 ms tick ran right before guidance
        String line = watch.checkGuidanceWait(2100L, 3251L);
        check("wait >= 800 ms logs GUIDELATE naming the blocking io job",
                "GUIDELATE: ms=1151 last=applyMapMatch".equals(line));
        check("rate-limited within 5 s", watch.checkGuidanceWait(3300L, 4500L) == null);
        watch.recordJob("outputRetry", 8000L, 8900L);
        String line2 = watch.checkGuidanceWait(8050L, 8900L);
        check("logs again after rate limit window", "GUIDELATE: ms=850 last=outputRetry".equals(line2));
        check("GUIDELATE line contains no coordinates", !line.contains("lat") && !line.contains("lon"));
        // A job that took 3 s but used 120 ms of CPU was waiting, not working: both numbers are logged.
        watch.recordJob("cpStatus", 20000L, 23000L, 120L);
        check("culprit job's wall and CPU time are logged when known",
                "GUIDELATE: ms=2900 last=cpStatus job=3000/120".equals(watch.checkGuidanceWait(20100L, 23000L)));

        // 7. CpuShare: scheduler group and whole-unit load from /proc text.
        check("background group", CpuShare.BG.equals(CpuShare.groupOf("2:cpu:/apps/bg_non_interactive\n1:cpuacct:/uid/10042\n")));
        check("foreground group", CpuShare.FG.equals(CpuShare.groupOf("2:cpu:/apps\n1:cpuacct:/uid/10042\n")));
        check("root group counts as foreground", CpuShare.FG.equals(CpuShare.groupOf("2:cpu:/\n")));
        check("joined controllers", CpuShare.BG.equals(CpuShare.groupOf("3:cpu,cpuacct:/apps/bg_non_interactive\n")));
        check("cpuacct alone is not the scheduler group",
                CpuShare.UNKNOWN.equals(CpuShare.groupOf("1:cpuacct:/bg_non_interactive\n")));
        check("unreadable", CpuShare.UNKNOWN.equals(CpuShare.groupOf(null)) && CpuShare.UNKNOWN.equals(CpuShare.groupOf("")));
        check("busy share over all cores",
                CpuShare.busyPercent("cpu  100 0 100 800 0 0 0 0 0 0", "cpu  400 0 200 900 100 0 0 0 0 0") == 66);
        check("all idle", CpuShare.busyPercent("cpu  1 0 1 100 0 0 0", "cpu  1 0 1 500 0 0 0") == 0);
        check("no time passed or unreadable gives -1",
                CpuShare.busyPercent("cpu  1 0 1 100 0 0 0", "cpu  1 0 1 100 0 0 0") == -1
                        && CpuShare.busyPercent(null, "cpu  1 0 1 100 0 0 0") == -1
                        && CpuShare.busyPercent("cpu0 1 0 1 100", "cpu  1 0 1 100 0 0 0") == -1
                        && CpuShare.busyPercent("cpu  9 0 9 900 0 0 0", "cpu  1 0 1 100 0 0 0") == -1);

        {
            // Code review 2026-12-29: a look dropped because the route state changed took a zone start with it.
            MapLookHandover k = new MapLookHandover();
            kr.gen5w.map.HafAipCameraReader.SchoolZonePass none = kr.gen5w.map.HafAipCameraReader.SchoolZonePass.NONE;
            kr.gen5w.map.HafAipCameraReader.SchoolZonePass entry =
                    new kr.gen5w.map.HafAipCameraReader.SchoolZonePass(true, 77, false, Integer.MIN_VALUE);
            kr.gen5w.map.HafAipCameraReader.SchoolZonePass exit =
                    new kr.gen5w.map.HafAipCameraReader.SchoolZonePass(false, Integer.MIN_VALUE, true, 78);
            check("nothing kept: the look's own pass is used", k.passToApply(none, 1000L) == none);
            k.keepLostPass(entry, 1000L);
            check("a start crossed by a dropped look reaches the next look", k.passToApply(none, 2000L) == entry);
            check("it is acted on once", k.passToApply(none, 2100L) == none);
            k.keepLostPass(entry, 1000L);
            check("the next look's own crossing wins", k.passToApply(exit, 2000L) == exit && k.passToApply(none, 2100L) == none);
            k.keepLostPass(entry, 1000L);
            check("an old one is not acted on", k.passToApply(none, 1000L + MapLookHandover.LOST_PASS_KEEP_MS + 1L) == none);
            k.keepLostPass(none, 1000L);
            check("a look without a crossing keeps nothing", k.passToApply(null, 1100L) == null);
        }
        if (failures != 0) {
            System.out.println("== MapLookHandoverTest: " + failures + " failed");
            System.exit(1);
        }
        System.out.println("PASS MapLookHandoverTest");
    }
}
