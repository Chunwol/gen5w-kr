package kr.gen5w.portable;

import android.content.Context;
import android.os.Handler;
import java.io.File;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import kr.gen5w.diag.DebugTrace;

/** V039 app-local auto-entry. Never sets consent, pairing, audio or camera state. */
public final class DipoAutoLaunch {
  private static WeakReference<Object> session = new WeakReference<Object>(null);
  private static long generation;
  private static boolean active, done;
  private DipoAutoLaunch() {}

  private static Object call(Object owner, String method) throws Exception {
    // V039 fL() is private in actual dex despite JADX widening it to public.
    for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
      try {
        java.lang.reflect.Method target = type.getDeclaredMethod(method);
        target.setAccessible(true);
        return target.invoke(owner);
      } catch (NoSuchMethodException inherited) { }
    }
    throw new NoSuchMethodException(method);
  }
  private static boolean yes(Object owner, String method) throws Exception {
    return Boolean.TRUE.equals(call(owner, method));
  }
  private static synchronized boolean current(long ticket) {
    return active && !done && generation == ticket && session.get() != null;
  }
  static boolean enabled(File directory) {
    return !new File(directory, "gen5wkr.ui-cp-autolaunch-off").exists() &&
        !new File(directory, "gen5w-hooks-off").exists();
  }
  public static void started(Object nativeService) {
    if (nativeService == null || !enabled(new File("/data/nemesis"))) return;
    final long ticket;
    synchronized (DipoAutoLaunch.class) {
      if (active && session.get() == nativeService) return;
      session = new WeakReference<Object>(nativeService);
      active = true;
      done = false;
      ticket = ++generation;
    }
    try {
      ClassLoader loader = nativeService.getClass().getClassLoader();
      if (loader == null) loader = DipoAutoLaunch.class.getClassLoader();
      Object service = Class.forName("com.daudio.app.dipo.service.DipoService", false, loader)
          .getMethod("bC").invoke(null);
      if (!(service instanceof Context)) return;
      final WeakReference<Object> weakService = new WeakReference<Object>(service);
      final Handler main = new Handler(((Context)service).getMainLooper());
      main.postDelayed(new Runnable() {
        int remaining = 120;
        public void run() {
          if (!current(ticket)) return;
          Object target = weakService.get();
          if (target == null) return;
          try {
            // Native callback precedes the OEM service's asynchronous activation.
            // Wait for actual service state; do not infer readiness from Bluetooth.
            Field utilsField = target.getClass().getDeclaredField("in");
            utilsField.setAccessible(true);
            Object utils = utilsField.get(target), mode = call(target, "fL");
            if (utils != null && mode != null && yes(target, "er") && yes(utils, "ix") &&
                !yes(utils, "ji") && !yes(target, "dX") && !yes(target, "eF") &&
                !yes(mode, "isRearViewOn")) {
              boolean foreground = Boolean.TRUE.equals(mode.getClass()
                  .getMethod("isForegroundActivity", String.class)
                  .invoke(mode, "com.daudio.app.dipo.ui.DipoActivity"));
              synchronized (DipoAutoLaunch.class) {
                if (!current(ticket)) return;
                done = true; // one request, including OEM rejection; never steal focus later
              }
              if (!foreground && enabled(new File("/data/nemesis"))) {
                // ModeManagerService checks isExecutableMode and the power key.
                // Keep the OEM shortcut path instead of directly starting Activity.
                mode.getClass().getMethod("launchMode", Integer.TYPE, Boolean.TYPE)
                    .invoke(mode, 115, true);
                DebugTrace.event("cp.auto.entry", 1);
              }
              return;
            }
          } catch (Exception unknownShape) {
            DebugTrace.event("cp.auto.entry", -1);
            return; // unsupported firmware: stock behavior, not a blind launch
          }
          if (--remaining > 0 && current(ticket)) main.postDelayed(this, 250);
          else DebugTrace.event("cp.auto.entry", 0);
        }
      }, 0);
    } catch (Exception unavailable) {
      DebugTrace.event("cp.auto.entry", -2);
    }
  }
  public static synchronized void finalized(Object nativeService) {
    if (session.get() != nativeService) return;
    active = false;
    done = true;
    session.clear();
    generation++;
  }
  public static synchronized void resumed() {
    if (active) done = true;
  }
}
