"""Runtime contract tests for the V039 stock-navigation NaviTbtTrapInfo trap-bar seam."""
from pathlib import Path
import ast
import subprocess
import repo_tmp as tempfile

ROOT = Path(__file__).resolve().parents[1]
module = ast.parse((ROOT / 'tests/portable_adapters.py').read_text(encoding='utf-8'))
stubs = {}
for node in module.body:
    if isinstance(node, ast.Assign) and any(isinstance(t, ast.Name) and t.id == 'STUBS' for t in node.targets):
        if isinstance(node.value, ast.Call):
            pass
# Reuse the full stub environment from portable_adapters by running a focused test harness.
exec_ns = {'__file__': str(ROOT / 'tests/portable_adapters.py')}
src = (ROOT / 'tests/portable_adapters.py').read_text(encoding='utf-8')
# Extract STUBS dictionary after all mutations up to HARNESS=
stubs_code = src.split('HARNESS=', 1)[0]
exec(stubs_code, exec_ns)
STUBS = dict(exec_ns['STUBS'])
STUBS['android/content/Intent.java'] = STUBS['android/content/Intent.java'].replace(
    'public long tsExtra=-1L;', 'public long tsExtra=-1L;public int cameraId=Integer.MIN_VALUE,camWz;'
).replace('if("over".equals(key))return camOver;', 'if("over".equals(key))return camOver;if("id".equals(key))return cameraId;if("wz".equals(key))return camWz;')
STUBS['com/hkmc/cluster/NavigationCluster.java'] = STUBS['com/hkmc/cluster/NavigationCluster.java'].replace(
    'lastTrapWarningZone2=info.warningZone2;', 'lastTrapWarningZone2=info.warningZone2;lastTrapWarningZone=info.warningZone;'
).replace('public int trapCalls,', 'public int lastTrapWarningZone,trapCalls,')

HARNESS = r'''
import android.content.*;
import com.hkmc.cluster.NavigationCluster;
import kr.gen5w.portable.*;
import java.lang.reflect.Method;

public class NaviTrapBarTest {
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }

    static void awaitResend() throws Exception {
        Method m = NaviAdapters.class.getDeclaredMethod("awaitTrapResendForTest");
        m.setAccessible(true);
        m.invoke(null);
    }

    public static void main(String[] args) throws Throwable {
        Context c = new Context();
        c.pkg = "com.mnsoft.navi";
        android.os.Handler.pending.clear();
        check(ProjectionAdapters.install(c), "navi adapter install");
        android.os.Handler.flush();

        // 17-int teardown overload must NOT be hooked for driving trap bar.
        NavigationCluster nc = new NavigationCluster();
        nc.updateTBTTrapInfo(0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0);
        check(nc.legacyTrapCalls == 1, "legacy 17-int method unhooked");

        // Phone guiding with bar=70, stock sends NaviTbtTrapInfo with bar=0 and speedLimit=80.
        android.os.SystemClock.nowMs = 1000L;
        Intent on = new Intent("kr.gen5w.action.PHONE_GUIDING");
        on.activeExtra = true; on.tsExtra = 1000L; on.barExtra = 70;
        c.registeredReceiver.onReceive(c, on);
        check(nc.trapCalls == 0, "no stock trap frame yet -> no invented resend");

        NavigationCluster.NaviTbtTrapInfo stock = new NavigationCluster.NaviTbtTrapInfo();
        stock.fixedSpeed = 80;
        stock.speedLimit = 80;
        stock.barGraphLevel = 0;
        stock.warningZone2 = 3;
        stock.displayCountry = 1;
        stock.cameraSafetyAlert = 2;

        Hook.call("updateTBTTrapInfoNew", nc, stock);
        check(nc.trapCalls == 1, "updateTBTTrapInfoNew invoked");
        check(nc.lastTrapBar == 70, "barGraphLevel replaced with phone bar 70");
        check(nc.lastTrapSpeedLimit == 0 && nc.lastTrapFixedSpeed == 0
                && nc.lastTrapWarningZone2 == 0 && nc.lastTrapCountry == 1
                && nc.lastTrapCameraAlert == 0 && nc.lastTrapOver == 3,
                "phone guidance removes stock route warnings while preserving country");
        check(stock.speedLimit == 80 && stock.warningZone2 == 3,
                "caller warnings remain available for stock restoration");
        check(stock.barGraphLevel == 0, "caller NaviTbtTrapInfo object must not be mutated");

        // Bar change resends asynchronously off the receiver thread.
        Thread callerThread = Thread.currentThread();
        on.tsExtra = 1005L; on.barExtra = 40;
        c.registeredReceiver.onReceive(c, on);
        awaitResend();
        check(nc.trapCalls == 2 && nc.lastTrapBar == 40 && nc.lastTrapSpeedLimit == 0,
                "bar change resends cached stock trap copy with updated bar");
        check(nc.lastTrapThread != callerThread,
                "resend must run asynchronously off com.mnsoft.navi main receiver thread");

        // Guidance end restores the original stock barGraphLevel (0) asynchronously.
        Intent off = new Intent("kr.gen5w.action.PHONE_GUIDING");
        off.activeExtra = false; off.tsExtra = 1010L; off.barExtra = 0;
        c.registeredReceiver.onReceive(c, off);
        awaitResend();
        check(nc.trapCalls == 3 && nc.lastTrapBar == 0 && nc.lastTrapSpeedLimit == 80,
                "guidance end restores last stock barGraphLevel");

        // Expired phone bar (>5s) passes stock trap unchanged.
        on.activeExtra = true; on.tsExtra = 1020L; on.barExtra = 90;
        c.registeredReceiver.onReceive(c, on);
        awaitResend();
        check(nc.trapCalls == 4 && nc.lastTrapBar == 90, "fresh bar 90 applied");
        android.os.SystemClock.nowMs = 7000L;
        stock.barGraphLevel = 12;
        Hook.call("updateTBTTrapInfoNew", nc, stock);
        check(nc.trapCalls == 5 && nc.lastTrapBar == 12, "expired bar (>5s) passes stock bar");

        // Null info passes through; a failing stock call is invoked exactly once and its
        // exception reaches the stock caller unchanged (com.mnsoft.navi e/a.java wraps it in try/catch).
        Hook.call("updateTBTTrapInfoNew", nc, (Object) null);
        nc.throwOnTrap = true;
        boolean propagated = false;
        try { NaviAdapters.updateTBTTrapInfoNew(nc, stock, nc.trapHandle()); }
        catch (Throwable expected) {
            Throwable root = expected;
            while (root.getCause() != null) root = root.getCause();
            propagated = "trap binder fail".equals(root.getMessage());
        }
        nc.throwOnTrap = false;
        check(propagated, "stock trap exception propagates unchanged");
        check(nc.trapThrows == 1, "failing stock trap call is not retried (calls=" + nc.trapThrows + ")");

        // Safety camera lease: applied only over a stock IDLE frame, never over a stock camera/road limit.
        android.os.SystemClock.nowMs = 20000L;
        Intent cam = new Intent("kr.gen5w.action.CAMERA");
        cam.activeExtra = true; cam.tsExtra = 20000L; cam.camSpd = 5; cam.camAlert = 3; cam.camLimit = 80; cam.camOver = 1;
        NavigationCluster.NaviTbtTrapInfo idle = new NavigationCluster.NaviTbtTrapInfo();
        idle.overSpeedAlarm = 3; idle.speedLimitUnit = 1; idle.displayCountry = 1;
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        int callsBefore = nc.trapCalls;
        c.registeredReceiver.onReceive(c, cam);
        awaitResend();
        check(nc.trapCalls == callsBefore + 1 && nc.lastTrapSpdInfo == 5 && nc.lastTrapCameraAlert == 3
                && nc.lastTrapSpeedLimit == 80 && nc.lastTrapOver == 1 && nc.lastTrapUnit == 1,
                "camera lease resends the idle frame with stock camera values");
        check(idle.speedInfoType == 0 && idle.overSpeedAlarm == 3, "caller frame not mutated by camera");
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        check(nc.lastTrapSpdInfo == 5 && nc.lastTrapOver == 1, "next idle stock frame also carries the camera");
        NavigationCluster.NaviTbtTrapInfo stockCam = new NavigationCluster.NaviTbtTrapInfo();
        stockCam.speedInfoType = 1; stockCam.cameraSafetyAlert = 1; stockCam.speedLimit = 60; stockCam.overSpeedAlarm = 0;
        Hook.call("updateTBTTrapInfoNew", nc, stockCam);
        check(nc.lastTrapSpdInfo == 1 && nc.lastTrapSpeedLimit == 60, "stock camera frame is never overwritten");
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        // Clear restores the idle frame; a stale lease (>3 s) is ignored.
        Intent camOff = new Intent("kr.gen5w.action.CAMERA");
        camOff.activeExtra = false; camOff.tsExtra = 20100L;
        c.registeredReceiver.onReceive(c, camOff);
        awaitResend();
        check(nc.lastTrapSpdInfo == 0 && nc.lastTrapOver == 3, "camera clear restores the stock idle frame");
        cam.tsExtra = 20200L; android.os.SystemClock.nowMs = 20200L;
        c.registeredReceiver.onReceive(c, cam);
        awaitResend();
        check(nc.lastTrapSpdInfo == 5, "camera applied again");
        android.os.SystemClock.nowMs = 23500L;
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        check(nc.lastTrapSpdInfo == 0, "camera lease older than 3 s expires");

        // Stock ends its own camera frame (alert -> idle) while our lease is valid: lease dropped, same values not re-armed.
        android.os.SystemClock.nowMs = 30000L;
        cam.tsExtra = 30000L;
        cam.cameraId = 501;
        c.registeredReceiver.onReceive(c, cam);
        awaitResend();
        Hook.call("updateTBTTrapInfoNew", nc, stockCam);
        check(nc.lastTrapSpdInfo == 1, "stock camera frame passes (previous frame state: camera)");
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        check(nc.lastTrapSpdInfo == 0 && nc.lastTrapOver == 3, "stock camera->idle drops our lease at once (no hold after the pass)");
        android.os.SystemClock.nowMs = 30500L;
        cam.tsExtra = 30500L;
        c.registeredReceiver.onReceive(c, cam);
        awaitResend();
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        check(nc.lastTrapSpdInfo == 0, "same camera values are not re-armed after the pass");
        cam.camOver = 0;
        cam.tsExtra = 30600L; android.os.SystemClock.nowMs = 30600L;
        c.registeredReceiver.onReceive(c, cam);
        awaitResend();
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        check(nc.lastTrapSpdInfo == 0, "crossing the speed limit cannot re-arm the camera that stock cleared");
        cam.cameraId = 502;
        cam.tsExtra = 30700L; android.os.SystemClock.nowMs = 30700L;
        c.registeredReceiver.onReceive(c, cam);
        awaitResend();
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        check(nc.lastTrapSpdInfo == 5, "a different camera with identical values can appear without an inactive update");
        NavigationCluster.NaviTbtTrapInfo roadLimit = new NavigationCluster.NaviTbtTrapInfo();
        roadLimit.speedLimit = 50; roadLimit.speedLimitUnit = 1; roadLimit.overSpeedAlarm = 3;
        Hook.call("updateTBTTrapInfoNew", nc, roadLimit);
        check(nc.lastTrapSpdInfo == 0 && nc.lastTrapSpeedLimit == 50,
                "stock road limit is preserved even without a camera or speed-info type");
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        check(nc.lastTrapSpdInfo == 5, "the fresh map camera appears when the stock limit clears");
        android.os.SystemClock.nowMs = 34000L;
        Thread.sleep(3250L);
        awaitResend();
        check(nc.lastTrapSpdInfo == 0 && nc.lastTrapOver == 3,
                "a silent Core expires the overlay and restores idle without any new stock frame");

        android.os.SystemClock.nowMs = 35000L;
        on.tsExtra = 35000L;
        c.registeredReceiver.onReceive(c, on);
        Hook.call("updateTBTTrapInfoNew", nc, stockCam);
        check(nc.lastTrapSpdInfo == 0 && nc.lastTrapSpeedLimit == 0,
                "phone route with no map camera emits no stock camera warning");
        cam.tsExtra = 35000L; cam.cameraId = 700;
        c.registeredReceiver.onReceive(c, cam);
        awaitResend();
        check(nc.lastTrapSpdInfo == 5 && nc.lastTrapSpeedLimit == 80,
                "map camera replaces a conflicting stock camera during phone guidance");
        Hook.call("updateTBTTrapInfoNew", nc, idle);
        check(nc.lastTrapSpdInfo == 5,
                "stock route camera clear cannot cancel the map route camera");
        camOff.tsExtra = 35000L;
        c.registeredReceiver.onReceive(c, camOff);
        awaitResend();
        Hook.call("updateTBTTrapInfoNew", nc, stockCam);
        check(nc.lastTrapSpdInfo == 0, "map camera clear does not revive the stock route warning");
        // School-zone / speed-bump frame during phone guidance: warningZone + csa 51+wz, overspeed idle, no camera.
        Intent zone = new Intent("kr.gen5w.action.CAMERA");
        zone.activeExtra = true; zone.tsExtra = 35000L; zone.camSpd = 0; zone.camAlert = 53; zone.camLimit = 0;
        zone.camOver = 0; zone.camWz = 2; zone.cameraId = -12;
        c.registeredReceiver.onReceive(c, zone);
        awaitResend();
        check(nc.lastTrapWarningZone == 2 && nc.lastTrapCameraAlert == 53 && nc.lastTrapSpdInfo == 0
                && nc.lastTrapSpeedLimit == 0 && nc.lastTrapOver == 3, "school-zone lease writes wz 2 / csa 53 with idle overspeed");
        zone.camWz = 8; zone.camAlert = 59; zone.cameraId = -18;
        c.registeredReceiver.onReceive(c, zone);
        awaitResend();
        check(nc.lastTrapWarningZone == 8 && nc.lastTrapCameraAlert == 59, "speed-bump lease writes wz 8 / csa 59");
        zone.camWz = 4; zone.camAlert = 55; zone.cameraId = -14;
        c.registeredReceiver.onReceive(c, zone);
        awaitResend();
        check(nc.lastTrapWarningZone == 0 && nc.lastTrapCameraAlert == 0, "unconfirmed zone index is refused");
        zone.camWz = 2; zone.camAlert = 52;
        c.registeredReceiver.onReceive(c, zone);
        awaitResend();
        check(nc.lastTrapWarningZone == 0, "zone with a mismatched alert is refused");
        c.registeredReceiver.onReceive(c, camOff);
        awaitResend();
        Hook.call("updateTBTTrapInfoNew", nc, stockCam);
        check(nc.lastTrapWarningZone == 0 && nc.lastTrapCameraAlert == 0, "zone clear leaves the map-owned idle frame");
        // School-zone active camera alerts: 1/2 -> 5 and 3 -> 6 pass NaviAdapters and trigger immediate resend.
        android.os.SystemClock.nowMs = 35005L;
        cam.tsExtra = 35001L; cam.camSpd = 5; cam.camAlert = 6; cam.camLimit = 30; cam.cameraId = 701;
        c.registeredReceiver.onReceive(c, cam);
        awaitResend();
        check(nc.lastTrapSpdInfo == 5 && nc.lastTrapCameraAlert == 6 && nc.lastTrapSpeedLimit == 30,
                "school-zone camera alert 6 accepted and resent");
        cam.tsExtra = 35002L; cam.camSpd = 1; cam.camAlert = 5; cam.camLimit = 30; cam.cameraId = 702;
        c.registeredReceiver.onReceive(c, cam);
        awaitResend();
        check(nc.lastTrapSpdInfo == 1 && nc.lastTrapCameraAlert == 5 && nc.lastTrapSpeedLimit == 30,
                "school-zone camera alert 5 accepted and resent");
        camOff.tsExtra = 35003L;
        c.registeredReceiver.onReceive(c, camOff);
        awaitResend();
        off.tsExtra = 35005L;
        c.registeredReceiver.onReceive(c, off);
        awaitResend();
        check(nc.lastTrapSpdInfo == 1 && nc.lastTrapSpeedLimit == 60,
                "phone guidance end restores the latest unmodified stock frame");

        System.out.println("PASS navi trap bar runtime tests");
    }
}
'''

def main():
    module = ast.parse((ROOT / 'tests/portable_projection_consent.py').read_text(encoding='utf-8'))
    consent = ast.literal_eval(next(n.value for n in module.body if isinstance(n, ast.Assign) and any(isinstance(t, ast.Name) and t.id == 'FILES' for t in n.targets)))
    for name in ('android/app/Activity.java', 'android/app/AlertDialog.java', 'android/widget/Button.java'):
        STUBS[name] = consent[name]
    STUBS['com/daudio/app/dipo/telechips/CarPlayReturn.java'] = (ROOT / 'tools/v039-relay/dipo-stubs/com/daudio/app/dipo/telechips/CarPlayReturn.java').read_text(encoding='utf-8')
    with tempfile.TemporaryDirectory(dir=ROOT / 'tests') as temporary:
        tmp = Path(temporary)
        sources = []
        for name, content in dict(STUBS, **{'NaviTrapBarTest.java': HARNESS}).items():
            path = tmp / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding='utf-8')
            sources.append(path)
        sources += list((ROOT / 'tools/portable/adapters/src').rglob('*.java'))
        sources += [ROOT / 'shared/src/kr/gen5w/diag/DebugTrace.java']
        sources += [
            ROOT / 'tools/v039-relay/dipo-src/kr/gen5w/dipo/Iap2LaneTap.java', ROOT / 'shared/src/kr/gen5w/net/ApPresence.java',
            ROOT / 'tools/v039-relay/dipo-src/kr/gen5w/dipo/RelayBridge.java',
            ROOT / 'tools/v039-relay/gpm-src/kr/gen5w/gpm/GpmUsbGuard.java',
        ]
        subprocess.run(['javac', '--release', '8', '-Xlint:-options', '-d', str(tmp / 'classes'), *map(str, sources)], check=True)
        subprocess.run(['java', '-cp', str(tmp / 'classes'), 'NaviTrapBarTest'], check=True, timeout=30)

if __name__ == '__main__':
    main()
