"""Exercise the production AA (HKMC_GPM) display controller and optional observation probe."""
from pathlib import Path
import subprocess
import repo_tmp as tempfile

ROOT = Path(__file__).resolve().parents[1]
GPM_ADAPTERS = (ROOT / 'tools/portable/adapters/src/kr/gen5w/portable/GpmAdapters.java').read_text(encoding='utf-8')
assert 'NavigationStatus' in GPM_ADAPTERS and '"IMAGE"' in GPM_ADAPTERS and '"ENUM"' in GPM_ADAPTERS, 'GPM IMAGE to ENUM seam missing'
CORE_SERVICE = (ROOT / 'app/src/kr/gen5w/core/CoreService.java').read_text(encoding='utf-8')
# Stock evidence: HKMC_GPM/GpmNaviTBTManager.java:329, 502-526 and :529
# write TBT/trap/alive/operation fields.  The patched GPM is retained only to
# construct NavigationStatus; its overlapping writer is suppressed in the
# process-local adapter, leaving CoreService as the single writer.
assert 'STOCK_GPM_OWNS_AA_TBT' not in CORE_SERVICE, 'C5 must not model stock GPM as the owner'
assert 'updateTBTTrapInfo' not in CORE_SERVICE, 'AA must not reset stock trap data'
assert 'attachGpmNavigationWriterGuard' in GPM_ADAPTERS
assert 'attachGalReceiverLifecycleHooks' in GPM_ADAPTERS
assert 'navigationNextTurnCallback' in GPM_ADAPTERS
assert 'navigationNextTurnDistanceCallback' in GPM_ADAPTERS
assert 'navigationStatusCallback' in GPM_ADAPTERS

STUBS = {
    'android/content/ComponentName.java': '''package android.content;
public class ComponentName {
    String p, c;
    public ComponentName(String p, String c) { this.p = p; this.c = c; }
    public String getPackageName() { return p; }
    public String getClassName() { return c; }
}''',
    'android/content/Intent.java': '''package android.content;
public class Intent {
    public String action, pkg;
    public ComponentName component;
    public final java.util.Map<String, Object> extras = new java.util.HashMap<String, Object>();
    public Intent(String a) { this.action = a; }
    public String getAction() { return action; }
    public Intent setPackage(String p) { this.pkg = p; return this; }
    public Intent putExtra(String k, boolean v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, int v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, long v) { extras.put(k, v); return this; }
    public Intent putExtra(String k, String v) { extras.put(k, v); return this; }
    public ComponentName getComponent() { return component; }
    public boolean getBooleanExtra(String k, boolean d) { Object v = extras.get(k); return v instanceof Boolean ? (Boolean) v : d; }
    public int getIntExtra(String k, int d) { Object v = extras.get(k); return v instanceof Integer ? (Integer) v : d; }
    public long getLongExtra(String k, long d) { Object v = extras.get(k); return v instanceof Number ? ((Number) v).longValue() : d; }
    public String getStringExtra(String k) { Object v = extras.get(k); return v instanceof String ? (String) v : null; }
    public Object getParcelableExtra(String k) { return null; }
}''',
    'android/content/Context.java': '''package android.content;
public class Context {
    public final java.util.List<Intent> broadcasts = new java.util.ArrayList<Intent>();
    public String getPackageName() { return "com.google.android.projection.sink"; }
    public ClassLoader getClassLoader() { return getClass().getClassLoader(); }
    public ComponentName startService(Intent i) { return null; }
    public void sendBroadcast(Intent i) { broadcasts.add(i); }
}''',
    'android/content/ContextWrapper.java': '''package android.content;
public class ContextWrapper extends Context {
    public ComponentName startService(Intent i) { return null; }
}''',
    'android/app/ContextImpl.java': '''package android.app;
public class ContextImpl extends android.content.ContextWrapper {
    public android.content.ComponentName startService(android.content.Intent i) { return super.startService(i); }
}
''',
    'android/hardware/usb/UsbDevice.java': '''package android.hardware.usb;
public class UsbDevice {
    public int getInterfaceCount() { return 0; }
    public UsbInterface getInterface(int i) { return null; }
}''',
    'android/hardware/usb/UsbInterface.java': '''package android.hardware.usb;
public class UsbInterface {
    public int getInterfaceClass() { return 0; }
}''',
    'android/os/Looper.java': '''package android.os;
public class Looper {
    public static Looper getMainLooper() { return new Looper(); }
}''',
    'android/os/Handler.java': '''package android.os;
public class Handler {
    public Handler(Looper l) {}
    public boolean postDelayed(Runnable r, long delay) { return true; }
}''',
    'android/os/SystemClock.java': '''package android.os;
public class SystemClock {
    public static long elapsedRealtime() { return 1000L; }
}''',
    'android/util/Log.java': '''package android.util;
public final class Log {
    public static final java.util.List<String> lines = new java.util.ArrayList<String>();
    public static int i(String tag, String msg) { lines.add(tag + ": " + msg); return 0; }
}''',
    'kr/gen5w/diag/SafeDiagnostic.java': '''package kr.gen5w.diag;
public class SafeDiagnostic {
    public static void failure(String s, Throwable t) {}
}''',
    'com/google/android/projection/protocol/VideoSink.java': '''package com.google.android.projection.protocol;
public class VideoSink {
    public int calls, lastIndex;
    public void sourceVideoConfigCallback(int index) { calls++; lastIndex = index; }
}''',
    'com/google/android/projection/sink/ui/MainActivity.java': '''package com.google.android.projection.sink.ui;
public class MainActivity {
    public int fullCalls, splitSsCalls, splitInfoCalls;
    public void aE() { fullCalls++; }
    public void aF() { splitSsCalls++; }
    public void aG() { splitInfoCalls++; }
}''',
    'com/google/android/projection/proto/Protos.java': '''package com.google.android.projection.proto;
public final class Protos {
    public static final class NavigationStatusService {
        public enum InstrumentClusterType { IMAGE, ENUM }
    }
}''',
    'com/google/android/projection/protocol/NavigationStatus.java': '''package com.google.android.projection.protocol;
import com.google.android.projection.proto.Protos;
public class NavigationStatus {
    public Protos.NavigationStatusService.InstrumentClusterType lastType;
    public boolean init(int s, long n, int t, Protos.NavigationStatusService.InstrumentClusterType ct, int w, int h, int b) {
        lastType = ct; return true;
    }
    public void navigationNextTurnCallback(String r, int side, int ev, byte[] img, int ang, int num) {}
    public void navigationNextTurnDistanceCallback(int m, int s, int dm, int u) {}
    public void navigationStatusCallback(int st) {}
}''',
    'com/google/android/projection/sink/navigation/GpmNaviTBTManager.java': '''package com.google.android.projection.sink.navigation;
public class GpmNaviTBTManager {
    public int writes;
    public void updateTBTInfo() { writes++; }
    public void updateTBTSubInfo() { writes++; }
    public void updateTPCrossroadName(String s) { writes++; }
    public void updateTPFlexibleDestinationName(String s) { writes++; }
    public void updateTBTTrapInfo() { writes++; }
    public void responseNaviAliveStatus(boolean a) { writes++; }
    public void updateOperationStatus(boolean a) { writes++; }
}''',
    'com/google/android/projection/protocol/GalReceiver.java': '''package com.google.android.projection.protocol;
public class GalReceiver {
    public static final int NAVIGATION_FOCUS_STATE_NATIVE = 1;
    public static final int NAVIGATION_FOCUS_STATE_PROJECTED = 2;
    public int focusCalls, lastFocus, destroyCalls;
    public void sendNavigationFocusState(int s) { focusCalls++; lastFocus = s; }
    public void destroy() { destroyCalls++; }
}''',
    'kr/gen5w/portable/Hook.java': '''package kr.gen5w.portable;
import java.lang.reflect.*;
import java.util.*;
public class Hook {
    public static final List<Method> targets = new ArrayList<Method>();
    public static final List<Method> replacements = new ArrayList<Method>();
    public static final List<Integer> removed = new ArrayList<Integer>();
    public static int install(Method t, Method r) {
        targets.add(t);
        replacements.add(r);
        return targets.size() - 1;
    }
    public static void uninstall(int h) { removed.add(h); }
    public static Object original(int h, Object receiver, Object[] args) throws Throwable {
        Method m = targets.get(h);
        m.setAccessible(true);
        try { return m.invoke(receiver, args); }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }
    public static Object call(String name, Object receiver, Object... args) throws Throwable {
        for (int i = 0; i < replacements.size(); i++) {
            Method m = replacements.get(i);
            if (m.getName().equals(name) && targets.get(i).getDeclaringClass().isInstance(receiver)) {
                Object[] all = new Object[args.length + 2];
                all[0] = receiver;
                System.arraycopy(args, 0, all, 1, args.length);
                all[all.length - 1] = i;
                try { return m.invoke(null, all); }
                catch (InvocationTargetException e) { throw e.getCause(); }
            }
        }
        throw new AssertionError("missing hook " + name);
    }
}''',
}

HARNESS = '''import android.content.Context;
import android.content.Intent;
import android.util.Log;
import com.google.android.projection.proto.Protos;
import com.google.android.projection.protocol.GalReceiver;
import com.google.android.projection.protocol.NavigationStatus;
import com.google.android.projection.protocol.VideoSink;
import com.google.android.projection.sink.navigation.GpmNaviTBTManager;
import com.google.android.projection.sink.ui.MainActivity;
import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.portable.DisplayNative;
import kr.gen5w.portable.GpmDisplayCoordinator;
import kr.gen5w.portable.GpmDisplayProbe;
import kr.gen5w.portable.Hook;
import kr.gen5w.portable.ProjectionAdapters;

public class GpmDisplayTest {
    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    static boolean near(float a, float b) {
        return Math.abs(a - b) < 0.001f;
    }

    public static void main(String[] args) throws Throwable {
        // 1. Coordinator invariants: static split (1240x720, coded 1280x720, margin 40).
        GpmDisplayCoordinator c = new GpmDisplayCoordinator();
        check(!c.sameSessionResizeSupported(), "default GAL 1.4.1 must never claim same-session resize");
        c.beginSession(true);
        check(c.generation() == 1 && c.splitConfigured(), "split session gen=1");
        c.onSourceVideoConfig(1280, 720, 40, 0);
        check(c.activeWidth() == 1240 && c.activeHeight() == 720 && near(c.touchScaleX(), 1.0f),
                "split coded 1280x720 - margin 40 -> 1240x720 scale 1.0");
        c.onSurfaceVisible(true);

        GpmDisplayCoordinator.Decision dOpen = c.onInfoPanelChanged(true);
        check(!dOpen.sameSessionResize && GpmDisplayCoordinator.REASON_STATIC_ONLY.equals(dOpen.reason)
                && dOpen.surfaceWidth == 1240 && dOpen.surfaceHeight == 720 && dOpen.rightMargin == 680,
                "INFO open in split mode keeps 1240x720 + rightMargin 680");
        GpmDisplayCoordinator.Decision dClose = c.onInfoPanelChanged(false);
        check(!dClose.sameSessionResize && dClose.surfaceWidth == 1240 && dClose.rightMargin == 0
                && dClose.serial > dOpen.serial,
                "INFO close in split mode never stretches 1240 to 1920");
        // Rapid toggles keep monotonic serials and stable bounds.
        for (int i = 0; i < 10; i++) {
            GpmDisplayCoordinator.Decision d = c.onInfoPanelChanged((i & 1) == 0);
            check(!d.sameSessionResize && d.surfaceWidth == 1240 && d.surfaceHeight == 720,
                    "rapid toggle keeps static split width");
        }
        check(near(c.clampTouchX(2000f), 1240f) && near(c.clampTouchX(-5f), 0f)
                && near(c.clampTouchX(Float.NaN), 0f) && near(c.clampTouchY(900f), 720f),
                "split touch clamp bounds 0..1240 x 0..720");

        // 2. Dynamic GAL 1.6+ 0x8009/0x800A mode on 1920x1080 coded stream.
        c.beginSession(false);
        c.configureDynamic(true, true);
        c.onSourceVideoConfig(1920, 1080, 0, 360);
        c.onSurfaceVisible(true);
        check(c.sameSessionResizeSupported(), "dynamic enabled + nativeReady + 1920x1080 unlocks GAL 1.6 dynamic");

        GpmDisplayCoordinator.Decision dynSplit = c.onInfoPanelChanged(true, 1000L);
        check(dynSplit.sameSessionResize && dynSplit.capability == GpmDisplayCoordinator.Capability.GAL_1_6_UI_CONFIG_DYNAMIC
                && dynSplit.surfaceWidth == 1920 && dynSplit.rightInset == 680 && dynSplit.touchMaxX == 1240
                && dynSplit.sendUiConfig && dynSplit.inputBlocked && c.isInputBlocked(),
                "dynamic split requests rightInset=680 on 1920x720 non-stretched surface & blocks input until ACK");
        check(near(c.clampTouchX(500f), 0f), "touch blocked while pending 0x800A ACK");
        // Rapid toggle coalescing: second transition supersedes serial while waiting.
        GpmDisplayCoordinator.Decision dynSplit2 = c.onInfoPanelChanged(true, 1100L);
        check(!c.onUiConfigAck(dynSplit.serial), "stale ACK for superseded serial keeps latest pending blocked");
        check(c.onUiConfigAck(dynSplit2.serial) && !c.isInputBlocked(), "latest ACK unblocks touch");
        check(near(c.clampTouchX(1500f), 1240f) && near(c.clampTouchX(800f), 800f),
                "dynamic split touch clamps to active 0..1240");

        // Hidden surface (camera/home) pauses ACK timeout deadline.
        GpmDisplayCoordinator.Decision dynFull = c.onInfoPanelChanged(false, 2000L);
        check(dynFull.rightInset == 0 && dynFull.touchMaxX == 1920 && c.isInputBlocked(), "dynamic return to full inset=0");
        c.onSurfaceVisible(false);
        check(!c.pollTransitionTimeout(5000L), "hidden surface pauses ACK timeout");
        c.onSurfaceVisible(true);
        check(!c.pollTransitionTimeout(5500L), "resumed surface resets deadline");
        check(c.pollTransitionTimeout(7000L) && c.isDynamicTimedOut() && !c.isInputBlocked()
                && !c.sameSessionResizeSupported(),
                "1500 ms visible timeout rolls back cleanly to static fallback");

        c.configureDynamic(false, false);

        // 3. Full static fallbacks (1920/1280/800).
        c.beginSession(false);
        check(c.generation() == 3 && !c.splitConfigured(), "new full session increments generation");
        c.onSourceVideoConfig(1920, 1080, 0, 360);
        c.onSurfaceVisible(true);
        check(near(c.clampTouchX(1919f), 1919f) && near(c.clampTouchX(2500f), 1920f),
                "full touch clamp bounds 0..1920");
        c.onSourceVideoConfig(1280, 720, 0, 0);
        check(near(c.touchScaleX(), 0.667f) && !c.lowResFallback(),
                "full 1280 applies 0.667 scale");
        c.onSourceVideoConfig(800, 480, 0, 15);
        check(near(c.touchScaleX(), 0.64f) && c.lowResFallback(),
                "full 800 applies 0.64 scale + lowResFallback");
        c.endSession();
        check(c.activeWidth() == 0 && c.activeHeight() == 0 && !c.isVisible(),
                "endSession clears active video dimensions");

        // 4. Probe hooks + native DisplayNative send invocation when opt-in dynamic is active.
        Hook.targets.clear();
        Hook.replacements.clear();
        Log.lines.clear();
        DisplayNative.resetForTest();
        GpmDisplayProbe.setDynamicOverrideForTest(0);
        Context ctx = new Context();
        ProjectionAdapters.Transaction tx = ProjectionAdapters.beginInstall(ctx);
        check(tx != null, "GPM adapter transaction created");
        tx.commit();
        check(Hook.targets.size() == 18, "expected 18 GPM hooks (startService + NavStatus(4) + TBTManager(7) + GalReceiver(2) + VideoSink + MainActivity(3)): " + Hook.targets.size());

        // 5. Legacy NavigationStatus IMAGE->ENUM, GpmNaviTBTManager suppression, legacy AA_TBT bridge, and GalReceiver focus/destroy clear.
        NavigationStatus navStatus = new NavigationStatus();
        boolean initOk = (Boolean) Hook.call("navigationStatusInit", navStatus, 0, 1L, 0,
                Protos.NavigationStatusService.InstrumentClusterType.IMAGE, 0, 0, 0);
        check(initOk && navStatus.lastType == Protos.NavigationStatusService.InstrumentClusterType.ENUM,
                "NavigationStatus.init converts IMAGE to ENUM");

        GpmNaviTBTManager tbtMgr = new GpmNaviTBTManager();
        Hook.call("suppressGpmClusterWriter", tbtMgr);
        Hook.call("suppressGpmClusterWriterString", tbtMgr, "road");
        Hook.call("suppressGpmClusterWriterBoolean", tbtMgr, false);
        check(tbtMgr.writes == 0, "GpmNaviTBTManager stock cluster writes suppressed");

        int[][] legacyCases = {
            // {event, side, angle, expectedIcon}
            {3, 1, -1, 0x47}, {3, 2, -1, 0x42},
            {4, 1, -1, 0x46}, {4, 2, -1, 0x43},
            {5, 1, -1, 0x45}, {5, 2, -1, 0x44},
            {6, 1, -1, 0x48}, {6, 2, -1, 0x49},
            {7, 1, -1, 0xa2}, {7, 2, -1, 0xa1}, {7, 3, -1, 0xa0},
            {8, 1, -1, 0xa5}, {8, 2, -1, 0xa4}, {8, 3, -1, 0xa3},
            {9, 1, -1, 0xae}, {9, 2, -1, 0xad},
            {11, 2, -1, 0x41}, {12, 2, -1, 0x41},
            {13, 2, 90, 0x63}, {13, 1, 270, 0xc3},
            {16, 3, -1, 0xb0}, {17, 3, -1, 0xb0},
            {19, 1, -1, 0x72}, {19, 2, -1, 0x71}, {19, 3, -1, 0x70},
        };
        for (int[] tc : legacyCases) {
            ctx.broadcasts.clear();
            Hook.call("navigationNextTurnCallback", navStatus, "강남대로", tc[1], tc[0], new byte[0], tc[2], 1);
            Hook.call("navigationNextTurnDistanceCallback", navStatus, 350, 10, 350, 1);
            check(ctx.broadcasts.size() == 1, "legacy turn emits AA_TBT broadcast");
            Intent b = ctx.broadcasts.get(0);
            check("kr.gen5w.action.AA_TBT".equals(b.getAction()) && "kr.gen5w.core".equals(b.pkg), "scoped AA_TBT");
            check(!b.getBooleanExtra("clear", true), "not clear");
            check(b.extras.get("distance") instanceof Long && b.getLongExtra("distance", -1L) == 350L,
                    "distance must be Long 350 for CoreService, got " + b.extras.get("distance"));
            int icon = b.getIntExtra("icon", 0);
            if (icon <= 0) {
                Maneuver m = new Maneuver();
                m.type = b.getIntExtra("type", 3);
                m.drivingSide = b.getIntExtra("driving_side", Maneuver.UNKNOWN_DRIVING_SIDE);
                m.junctionType = b.getIntExtra("junction_type", -1);
                m.exitAngle = b.getIntExtra("exit_angle", Maneuver.UNKNOWN_ANGLE);
                m.afterRoad = b.getStringExtra("road");
                icon = ClusterIcon.of(m);
            } else {
                icon = ClusterIcon.refineManeuver(icon, b.getStringExtra("road"), null);
            }
            check(icon == tc[3], "legacy event=" + tc[0] + " side=" + tc[1] + " angle=" + tc[2]
                    + " expected=0x" + Integer.toHexString(tc[3]) + " got=0x" + Integer.toHexString(icon));
        }

        // GalReceiver.sendNavigationFocusState(NATIVE) and destroy() emit clear=true.
        GalReceiver gal = new GalReceiver();
        ctx.broadcasts.clear();
        Hook.call("sendNavigationFocusState", gal, GalReceiver.NAVIGATION_FOCUS_STATE_PROJECTED);
        check(ctx.broadcasts.isEmpty() && gal.focusCalls == 1, "projected focus does not clear HUD");
        Hook.call("sendNavigationFocusState", gal, GalReceiver.NAVIGATION_FOCUS_STATE_NATIVE);
        check(ctx.broadcasts.size() == 1 && ctx.broadcasts.get(0).getBooleanExtra("clear", false),
                "native focus clears AA HUD");
        ctx.broadcasts.clear();
        Hook.call("galReceiverDestroy", gal);
        check(gal.destroyCalls == 1 && ctx.broadcasts.size() == 1
                && ctx.broadcasts.get(0).getBooleanExtra("clear", false),
                "GalReceiver.destroy clears AA HUD and delegates");

        VideoSink sink = new VideoSink();
        Hook.call("sourceVideoConfigCallback", sink, 1);
        check(sink.calls == 1 && sink.lastIndex == 1, "VideoSink callback delegates to OEM once");

        MainActivity ui = new MainActivity();
        Hook.call("onLayoutFull", ui);
        Hook.call("onLayoutSplitSs", ui);
        Hook.call("onLayoutSplitInfo", ui);
        check(ui.fullCalls == 1 && ui.splitSsCalls == 1 && ui.splitInfoCalls == 1,
                "MainActivity aE/aF/aG preserve OEM execution");
        check(GpmDisplayProbe.coordinator().splitConfigured()
                && !GpmDisplayProbe.coordinator().isInfoOpen()
                && GpmDisplayProbe.coordinator().isVisible(),
                "probe coordinator mirrors last observed OEM layout");
        check(Log.lines.size() >= 4 && Log.lines.get(0).contains("same_session_resize=false"),
                "probe records non-identifying GAL capability telemetry when opt-in off");

        // Opt-in dynamic ON with full 1920x1080 config triggers aaSendUiConfig(sink, 0, 360, 680).
        GpmDisplayProbe.setDynamicOverrideForTest(1);
        DisplayNative.ready = true;
        Hook.call("sourceVideoConfigCallback", sink, 0);
        GpmDisplayProbe.coordinator().beginSession(false);
        GpmDisplayProbe.coordinator().onSourceVideoConfig(1920, 1080, 0, 360);
        Hook.call("onLayoutSplitSs", ui);
        check(DisplayNative.sentCount == 1 && DisplayNative.lastInset == 680 && DisplayNative.lastMarginH == 360,
                "dynamic opt-in sends 0x8009 rightInset=680 heightMargin=360 via DisplayNative");

        System.out.println("PASS portable GPM display controller and probe");
    }
}
'''

DISPLAY_NATIVE_STUB = '''package kr.gen5w.portable;
public final class DisplayNative {
    public static boolean ready;
    public static int ackCount;
    public static int sentCount;
    public static int lastMarginW, lastMarginH, lastInset;
    public static void resetForTest() {
        ready = false; ackCount = 0; sentCount = 0; lastMarginW = lastMarginH = lastInset = 0;
    }
    public static boolean aaNativeReady() { return ready; }
    public static int aaUiAckCount() { return ackCount; }
    public static boolean aaSendUiConfig(Object sink, int mw, int mh, int inset) {
        if (!ready || sink == null) return false;
        sentCount++; lastMarginW = mw; lastMarginH = mh; lastInset = inset;
        return true;
    }
}'''


def main():
    with tempfile.TemporaryDirectory(dir=ROOT / 'tests') as temporary:
        tmp = Path(temporary)
        sources = []
        stubs = dict(STUBS, **{'GpmDisplayTest.java': HARNESS, 'kr/gen5w/portable/DisplayNative.java': DISPLAY_NATIVE_STUB})
        for rel, content in stubs.items():
            path = tmp / rel
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding='utf-8')
            sources.append(path)
        for name in (
            'app/src/kr/gen5w/hud/ClusterIcon.java',
            'app/src/kr/gen5w/hud/Maneuver.java',
            'tools/portable/adapters/src/kr/gen5w/portable/GpmDisplayCoordinator.java',
            'tools/portable/adapters/src/kr/gen5w/portable/GpmDisplayProbe.java',
            'tools/portable/adapters/src/kr/gen5w/portable/GpmAdapters.java',
            'tools/portable/adapters/src/kr/gen5w/portable/ProjectionAdapters.java',
            'tools/portable/adapters/src/kr/gen5w/gpm/PortableUsbPolicy.java',
            'tools/v039-relay/gpm-src/kr/gen5w/gpm/GpmUsbGuard.java',
        ):
            sources.append(ROOT / name)
        subprocess.run(['javac', '--release', '8', '-Xlint:-options', '-d', str(tmp / 'classes'), *map(str, sources)], check=True)
        subprocess.run(['java', '-cp', str(tmp / 'classes'), 'GpmDisplayTest'], check=True, timeout=30)


if __name__ == '__main__':
    main()
