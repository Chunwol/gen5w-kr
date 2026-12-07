package kr.gen5w.portable;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import java.io.File;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Optional, observation & opt-in dynamic display probe for HKMC_GPM (Android Auto).
 *
 * Default behavior (opt-in OFF): pure read-only observation preserving stock
 * GAL 1.4.1 immutable display & USB admission.
 * Opt-in behavior (/data/nemesis/gen5wkr.aa-dynamic or debug.gen5wkr.aa_dynamic=1):
 * when running on V039 with DisplayNative.aaNativeReady() == true and a 1920x1080
 * session, transmits UpdateUiConfigRequest (0x8009) right insets on INFO changes
 * and tracks real 0x800A/0x8012 wire ACKs via DisplayNative.aaUiAckCount().
 */
public final class GpmDisplayProbe {
    private static final String TAG = "Gen5wWireless";
    private static final File DYNAMIC_FLAG = new File("/data/nemesis/gen5wkr.aa-dynamic");
    private static final GpmDisplayCoordinator COORDINATOR = new GpmDisplayCoordinator();
    private static final Object LOCK = new Object();
    private static WeakReference<Object> activeVideoSink = new WeakReference<Object>(null);
    private static long flagCheckedMs;
    private static boolean cachedDynamicEnabled;
    private static volatile int testDynamicOverride = -1; // -1=auto, 0=off, 1=on

    private GpmDisplayProbe() {}

    public static GpmDisplayCoordinator coordinator() {
        return COORDINATOR;
    }

    public static void setDynamicOverrideForTest(int state) {
        testDynamicOverride = state;
    }

    static final class HookSpec {
        final Method target;
        final Method replacement;

        HookSpec(Method target, Method replacement) {
            this.target = target;
            this.replacement = replacement;
        }
    }

    /** Attach optional observation hooks only when the exact OEM methods exist. */
    public static void attachOptional(Context context, ProjectionAdapters.Transaction transaction) {
        if (context == null || transaction == null) return;
        for (HookSpec spec : collectOptionalHooks(context)) {
            try {
                transaction.add(spec.target, spec.replacement);
            } catch (Throwable ignored) {
                // Probe hooks must never abort or roll back the primary GPM USB guard.
            }
        }
    }

    static List<HookSpec> collectOptionalHooks(Context context) {
        List<HookSpec> specs = new ArrayList<HookSpec>();
        ClassLoader loader = context.getClassLoader();
        if (loader == null) return specs;

        try {
            Class<?> videoSink = Class.forName(
                    "com.google.android.projection.protocol.VideoSink", false, loader);
            Method m = videoSink.getDeclaredMethod("sourceVideoConfigCallback", Integer.TYPE);
            if (!Modifier.isStatic(m.getModifiers()) && m.getReturnType() == Void.TYPE) {
                specs.add(new HookSpec(m, GpmDisplayProbe.class.getDeclaredMethod(
                        "sourceVideoConfigCallback", Object.class, Integer.TYPE, Integer.TYPE)));
            }
        } catch (Throwable ignored) {
        }

        try {
            Class<?> mainActivity = Class.forName(
                    "com.google.android.projection.sink.ui.MainActivity", false, loader);
            addActivityLayoutHook(specs, mainActivity, "aE", "onLayoutFull");
            addActivityLayoutHook(specs, mainActivity, "aF", "onLayoutSplitSs");
            addActivityLayoutHook(specs, mainActivity, "aG", "onLayoutSplitInfo");
        } catch (Throwable ignored) {
        }
        return specs;
    }

    private static void addActivityLayoutHook(List<HookSpec> specs, Class<?> activityType,
            String oemName, String replacementName) {
        try {
            Method target = activityType.getDeclaredMethod(oemName);
            if (!Modifier.isStatic(target.getModifiers()) && target.getReturnType() == Void.TYPE) {
                Method replacement = GpmDisplayProbe.class.getDeclaredMethod(
                        replacementName, Object.class, Integer.TYPE);
                specs.add(new HookSpec(target, replacement));
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean dynamicOptInEnabled() {
        int over = testDynamicOverride;
        if (over >= 0) return over == 1;
        long now = System.nanoTime() / 1000000L;
        synchronized (LOCK) {
            if (flagCheckedMs != 0L && now >= flagCheckedMs && now - flagCheckedMs < 500L) {
                return cachedDynamicEnabled;
            }
            flagCheckedMs = now;
            boolean on = false;
            try {
                on = DYNAMIC_FLAG.isFile() && DYNAMIC_FLAG.getCanonicalFile().equals(DYNAMIC_FLAG.getAbsoluteFile());
            } catch (Throwable ignored) {
            }
            if (!on) {
                try {
                    Object value = Class.forName("android.os.SystemProperties")
                            .getMethod("get", String.class, String.class)
                            .invoke(null, "debug.gen5wkr.aa_dynamic", "0");
                    on = "1".equals(value);
                } catch (Throwable ignored) {
                }
            }
            cachedDynamicEnabled = on;
            return on;
        }
    }

    private static boolean aaNativeReadySafe() {
        try {
            Object res = Class.forName("kr.gen5w.portable.DisplayNative")
                    .getMethod("aaNativeReady")
                    .invoke(null);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int aaUiAckCountSafe() {
        try {
            Object res = Class.forName("kr.gen5w.portable.DisplayNative")
                    .getMethod("aaUiAckCount")
                    .invoke(null);
            return res instanceof Number ? ((Number) res).intValue() : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static boolean aaSendUiConfigSafe(Object sink, int marginW, int marginH, int rightInset) {
        if (sink == null) return false;
        try {
            Object res = Class.forName("kr.gen5w.portable.DisplayNative")
                    .getMethod("aaSendUiConfig", Object.class, Integer.TYPE, Integer.TYPE, Integer.TYPE)
                    .invoke(null, sink, Integer.valueOf(marginW), Integer.valueOf(marginH), Integer.valueOf(rightInset));
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void syncCapability() {
        boolean enabled = dynamicOptInEnabled();
        COORDINATOR.configureDynamic(enabled, enabled && aaNativeReadySafe());
    }

    public static void sourceVideoConfigCallback(Object receiver, int index, int handle) throws Throwable {
        synchronized (LOCK) {
            activeVideoSink = new WeakReference<Object>(receiver);
        }
        syncCapability();
        if (COORDINATOR.generation() == 0L) COORDINATOR.beginSession(false);
        log("event=display action=video-config-callback index=" + index
                + " cap=" + (COORDINATOR.sameSessionResizeSupported()
                    ? GpmDisplayCoordinator.Capability.GAL_1_6_UI_CONFIG_DYNAMIC.name()
                    : GpmDisplayCoordinator.Capability.GAL_1_4_1_STATIC_ONLY.name())
                + " same_session_resize=" + COORDINATOR.sameSessionResizeSupported());
        Hook.original(handle, receiver, new Object[]{Integer.valueOf(index)});
    }

    public static void onLayoutFull(Object receiver, int handle) throws Throwable {
        syncCapability();
        if (COORDINATOR.generation() == 0L
                || (!COORDINATOR.sameSessionResizeSupported() && COORDINATOR.splitConfigured())) {
            COORDINATOR.beginSession(false);
        }
        handleLayout("full", false);
        Hook.original(handle, receiver, new Object[0]);
    }

    public static void onLayoutSplitSs(Object receiver, int handle) throws Throwable {
        syncCapability();
        if (COORDINATOR.generation() == 0L
                || (!COORDINATOR.sameSessionResizeSupported() && !COORDINATOR.splitConfigured())) {
            COORDINATOR.beginSession(true);
        }
        handleLayout("split-ss", true);
        Hook.original(handle, receiver, new Object[0]);
    }

    public static void onLayoutSplitInfo(Object receiver, int handle) throws Throwable {
        syncCapability();
        if (COORDINATOR.generation() == 0L
                || (!COORDINATOR.sameSessionResizeSupported() && !COORDINATOR.splitConfigured())) {
            COORDINATOR.beginSession(true);
        }
        handleLayout("split-info", false);
        Hook.original(handle, receiver, new Object[0]);
    }

    private static void handleLayout(final String name, boolean infoOpen) {
        COORDINATOR.onSurfaceVisible(true);
        long nowMs = nowMs();
        final GpmDisplayCoordinator.Decision d = COORDINATOR.onInfoPanelChanged(infoOpen, nowMs);
        log("event=display layout=" + name + " w=" + d.surfaceWidth + " h=" + d.surfaceHeight
                + " margin=" + d.rightMargin + " inset=" + d.rightInset
                + " resize=" + d.sameSessionResize);
        if (!d.sendUiConfig) return;

        Object sink;
        synchronized (LOCK) {
            sink = activeVideoSink.get();
        }
        if (sink == null) return;
        final int baselineAck = aaUiAckCountSafe();
        if (!aaSendUiConfigSafe(sink, 0, GpmDisplayCoordinator.FULL_HEIGHT_MARGIN, d.rightInset)) {
            return;
        }
        log("event=display action=send-ui-config serial=" + d.serial + " inset=" + d.rightInset);
        scheduleAckCheck(d.serial, baselineAck);
    }

    private static void scheduleAckCheck(final long targetSerial, final int baselineAck) {
        try {
            final Handler h = new Handler(Looper.getMainLooper());
            for (final long delay : new long[]{150L, 400L, 900L, 1550L}) {
                h.postDelayed(new Runnable() {
                    public void run() {
                        if (COORDINATOR.ackedSerial() >= targetSerial) return;
                        int curAck = aaUiAckCountSafe();
                        if (baselineAck >= 0 && curAck > baselineAck) {
                            COORDINATOR.onUiConfigAck(targetSerial);
                            log("event=display action=ui-config-ack serial=" + targetSerial);
                            return;
                        }
                        if (COORDINATOR.pollTransitionTimeout(nowMs())) {
                            log("event=display action=ui-config-timeout serial=" + targetSerial);
                        }
                    }
                }, delay);
            }
        } catch (Throwable ignored) {
            // Host unit test stubs without Looper ignore async ACK poll scheduling cleanly.
        }
    }

    private static long nowMs() {
        try {
            return SystemClock.elapsedRealtime();
        } catch (Throwable ignored) {
            return System.nanoTime() / 1000000L;
        }
    }

    private static void log(String message) {
        try { Log.i(TAG, "path=gpm " + message); }
        catch (Throwable ignored) { }
    }
}
