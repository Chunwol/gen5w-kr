package kr.gen5w.portable;

import android.content.Context;
import android.os.Handler;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import kr.gen5w.diag.DebugTrace;

/** Read-only V039 INFO observations; never changes views, settings or sessions. */
public final class DipoDisplayProbe {
  private static WeakReference<Object> activity = new WeakReference<Object>(null);
  private static int generation;
  private DipoDisplayProbe() {}

  private static Object field(Object owner, String name) throws Exception {
    if (owner == null) return null;
    Field value = owner.getClass().getDeclaredField(name);
    value.setAccessible(true);
    return value.get(owner);
  }
  private static Object call(Object owner, String name) throws Exception {
    if (owner == null) return null;
    return owner.getClass().getMethod(name).invoke(owner);
  }
  private static long number(Object owner, String name) {
    try { Object value = call(owner, name); return value instanceof Number ? ((Number)value).longValue() : -1; }
    catch (Exception unavailable) { return -1; }
  }
  // panel, SurfaceView W/H, decor W/H, native configured W, requested W, physical W.
  // V039: DipoActivity.kL; DipoService.fH.m(); DipoService.aj.mU()/mX().
  public static long[] snapshot(Object screen, Object service, int panel) {
    Object surface = null, decor = null, player = null, config = null;
    try { surface = field(screen, "kL"); } catch (Exception unavailable) { }
    try { decor = call(call(screen, "getWindow"), "getDecorView"); } catch (Exception unavailable) { }
    try { player = field(service, "fH"); } catch (Exception unavailable) { }
    try { config = field(service, "aj"); } catch (Exception unavailable) { }
    return new long[] {panel, number(surface, "getWidth"), number(surface, "getHeight"),
        number(decor, "getWidth"), number(decor, "getHeight"), number(player, "m"),
        number(config, "mU"), number(config, "mX")};
  }
  public static synchronized void resumed(Object screen) {
    activity = new WeakReference<Object>(screen);
    generation++;
    if (!DebugTrace.enabled()) return;
    try {
      Object service = screen.getClass().getClassLoader()
          .loadClass("com.daudio.app.dipo.service.DipoService").getMethod("bC").invoke(null);
      changed(service, -1);
    } catch (Exception unavailable) { DebugTrace.event("cp.display.unavailable", 1); }
  }
  public static synchronized void paused(Object screen) {
    if (activity.get() == screen) {
      activity.clear();
      generation++;
    }
  }
  public static synchronized void changed(final Object service, final int panel) {
    if (!DebugTrace.enabled()) return;
    DebugTrace.event("cp.split.panel", panel);
    final Object screen = activity.get();
    if (screen == null || !(service instanceof Context)) return;
    final int ticket = ++generation;
    final WeakReference<Object> weak = new WeakReference<Object>(screen);
    Handler main = new Handler(((Context)service).getMainLooper());
    // The OEM callback precedes layout on some paths. Three bounded samples
    // cover that boundary; no polling or retained Activity reference.
    for (long delay : new long[] {0, 250, 750}) {
      main.postDelayed(new Runnable() {
        public void run() {
          synchronized (DipoDisplayProbe.class) {
            Object current = weak.get();
            if (current == null || ticket != generation || activity.get() != current) return;
            DebugTrace.event("cp.display", snapshot(current, service, panel));
          }
        }
      }, delay);
    }
  }
}
