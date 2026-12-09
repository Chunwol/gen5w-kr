package kr.gen5w.portable;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import java.util.WeakHashMap;
import java.lang.reflect.Method;
import kr.gen5w.gpm.PortableUsbPolicy;
/** GPM adapter loads independently from DiPO classes. */
public final class GpmAdapters {
  private static ProjectionAdapters.Transaction transaction;
  private static Context navigationContext;
  private static volatile int nativeFocusState = 1;
  private static final WeakHashMap<Object, LegacyNavigation> LEGACY =
      new WeakHashMap<Object, LegacyNavigation>();
  private GpmAdapters() {}
  public static synchronized boolean install(Context context) throws Exception {
    beginInstall(context).commit();
    return true;
  }
  public static synchronized ProjectionAdapters.Transaction beginInstall(Context context) throws Exception {
    if (context == null) throw new NullPointerException("context");
    if (transaction != null && !transaction.isRolledBack()) {
      if (transaction.isCommitted()) return transaction;
      throw new ProjectionAdapters.RollbackFailure(
          new IllegalStateException("previous adapter transaction is unresolved"));
    }
    Method target =
        Class.forName("android.app.ContextImpl", false, Context.class.getClassLoader())
            .getDeclaredMethod("startService", Intent.class);
    Method replacement = GpmAdapters.class.getDeclaredMethod(
        "startService", Object.class, Object.class, Integer.TYPE);
    transaction = new ProjectionAdapters.Transaction();
    try {
      navigationContext = context;
      transaction.add(target, replacement);
      attachNavigationStatusTypeHook(context, transaction);
      attachGpmNavigationWriterGuard(context, transaction);
      GpmDisplayProbe.attachOptional(context, transaction);
      return transaction;
    } catch (RuntimeException failure) {
      try { transaction.rollback(); }
      catch (ProjectionAdapters.RollbackFailure rollback) {
        rollback.addSuppressed(failure);
        throw rollback;
      }
      throw failure;
    } catch (Error failure) {
      try { transaction.rollback(); }
      catch (ProjectionAdapters.RollbackFailure rollback) {
        rollback.addSuppressed(failure);
        throw rollback;
      }
      throw failure;
    }
  }

  /**
   * The gpm() ODEX patch is retained because the stock constructor is also the
   * V039 path that starts NavigationStatus.  Once it exists, however,
   * GpmNaviTBTManager writes the same cluster fields as CoreService and also
   * claims alive/operation ownership.  Suppress only those exact manager
   * methods; keep NavigationStatus callbacks alive for the CoreService bridge.
   */
  private static void attachGpmNavigationWriterGuard(Context context,
                                                      ProjectionAdapters.Transaction tx) {
    try {
      ClassLoader loader = context.getClassLoader();
      if (loader == null) return;
      Class<?> manager = Class.forName(
          "com.google.android.projection.sink.navigation.GpmNaviTBTManager", false, loader);
      addVoid(manager, "updateTBTInfo", new Class<?>[0], "suppressGpmClusterWriter", tx);
      addVoid(manager, "updateTBTSubInfo", new Class<?>[0], "suppressGpmClusterWriter", tx);
      addVoid(manager, "updateTPCrossroadName", new Class<?>[] {String.class},
          "suppressGpmClusterWriterString", tx);
      addVoid(manager, "updateTPFlexibleDestinationName", new Class<?>[] {String.class},
          "suppressGpmClusterWriterString", tx);
      addVoid(manager, "updateTBTTrapInfo", new Class<?>[0], "suppressGpmClusterWriter", tx);
      addVoid(manager, "responseNaviAliveStatus", new Class<?>[] {Boolean.TYPE},
          "suppressGpmClusterWriterBoolean", tx);
      addVoid(manager, "updateOperationStatus", new Class<?>[] {Boolean.TYPE},
          "suppressGpmClusterWriterBoolean", tx);
    } catch (Throwable ignored) {
      // A missing exact V039 manager must not break the independent USB guard.
    }
    attachGalReceiverLifecycleHooks(context, tx);
    attachLegacyNavigationCallbacks(context, tx);
  }

  private static void attachGalReceiverLifecycleHooks(Context context,
                                                      ProjectionAdapters.Transaction tx) {
    try {
      ClassLoader loader = context.getClassLoader();
      if (loader == null) return;
      Class<?> gal = Class.forName(
          "com.google.android.projection.protocol.GalReceiver", false, loader);
      try {
        nativeFocusState = gal.getField("NAVIGATION_FOCUS_STATE_NATIVE").getInt(null);
      } catch (Throwable ignored) {}
      addVoid(gal, "sendNavigationFocusState", new Class<?>[] {Integer.TYPE},
          "sendNavigationFocusState", tx);
      addVoid(gal, "destroy", new Class<?>[0], "galReceiverDestroy", tx);
    } catch (Throwable ignored) {
      // Optional on test/minimal builds lacking GalReceiver.
    }
  }

  private static void addVoid(Class<?> owner, String name, Class<?>[] args,
                              String replacementName,
                              ProjectionAdapters.Transaction tx) throws Exception {
    Method target = owner.getDeclaredMethod(name, args);
    if (target.getReturnType() != Void.TYPE) return;
    Method replacement = GpmAdapters.class.getDeclaredMethod(replacementName,
        replacementName.endsWith("Boolean")
            ? new Class<?>[] {Object.class, Boolean.TYPE, Integer.TYPE}
            : replacementName.endsWith("String")
                ? new Class<?>[] {Object.class, String.class, Integer.TYPE}
                : args.length == 1 && args[0] == Integer.TYPE
                    ? new Class<?>[] {Object.class, Integer.TYPE, Integer.TYPE}
                    : new Class<?>[] {Object.class, Integer.TYPE});
    tx.add(target, replacement);
  }

  private static void attachLegacyNavigationCallbacks(Context context,
                                                       ProjectionAdapters.Transaction tx) {
    try {
      ClassLoader loader = context.getClassLoader();
      if (loader == null) return;
      Class<?> status = Class.forName(
          "com.google.android.projection.protocol.NavigationStatus", false, loader);
      tx.add(status.getDeclaredMethod("navigationNextTurnCallback", String.class, Integer.TYPE,
          Integer.TYPE, byte[].class, Integer.TYPE, Integer.TYPE),
          GpmAdapters.class.getDeclaredMethod("navigationNextTurnCallback", Object.class,
              String.class, Integer.TYPE, Integer.TYPE, byte[].class, Integer.TYPE,
              Integer.TYPE, Integer.TYPE));
      tx.add(status.getDeclaredMethod("navigationNextTurnDistanceCallback", Integer.TYPE,
          Integer.TYPE, Integer.TYPE, Integer.TYPE),
          GpmAdapters.class.getDeclaredMethod("navigationNextTurnDistanceCallback", Object.class,
              Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE));
      tx.add(status.getDeclaredMethod("navigationStatusCallback", Integer.TYPE),
          GpmAdapters.class.getDeclaredMethod("navigationStatusCallback", Object.class,
              Integer.TYPE, Integer.TYPE));
    } catch (Throwable ignored) {
      // Legacy callbacks are optional on builds that expose only the native AA producer.
    }
  }

  public static void suppressGpmClusterWriter(Object receiver, int handle) {}
  public static void suppressGpmClusterWriterString(Object receiver, String value, int handle) {}
  public static void suppressGpmClusterWriterBoolean(Object receiver, boolean value, int handle) {}

  public static void sendNavigationFocusState(Object receiver, int state, int handle)
      throws Throwable {
    Hook.original(handle, receiver, new Object[] {Integer.valueOf(state)});
    try {
      if (state == nativeFocusState) {
        synchronized (LEGACY) { LEGACY.clear(); }
        sendLegacy(receiver, new LegacyNavigation(), true);
      }
    } catch (Throwable ignored) {}
  }

  public static void galReceiverDestroy(Object receiver, int handle) throws Throwable {
    try {
      synchronized (LEGACY) { LEGACY.clear(); }
      sendLegacy(receiver, new LegacyNavigation(), true);
    } catch (Throwable ignored) {}
    Hook.original(handle, receiver, new Object[0]);
  }

  private static final class LegacyNavigation {
    String road;
    int side, event, angle, number;
    int distance = -1;
  }

  private static LegacyNavigation legacy(Object receiver) {
    synchronized (LEGACY) {
      LegacyNavigation state = LEGACY.get(receiver);
      if (state == null) {
        state = new LegacyNavigation();
        LEGACY.put(receiver, state);
      }
      return state;
    }
  }

  private static void sendLegacy(Object receiver, LegacyNavigation state, boolean clear) {
    Context context = navigationContext;
    if (context == null) return;
    Intent intent = new Intent("kr.gen5w.action.AA_TBT");
    intent.setPackage("kr.gen5w.core");
    intent.putExtra("clear", clear);
    if (!clear && state != null) {
      intent.putExtra("distance", (long) state.distance);
      intent.putExtra("road", state.road);
      populateLegacyExtras(intent, state);
    }
    context.sendBroadcast(intent);
  }

  private static final int[] ROUNDABOUT_CCW_ICONS = {
      0x60, 0x61, 0x63, 0x64, 0x66, 0x68, 0x69, 0x6b};

  /** Maps legacy Protos.NavigationNextTurnEvent (NextTurnEnum + TurnSide) to CoreService/ClusterIcon fields. */
  private static void populateLegacyExtras(Intent intent, LegacyNavigation state) {
    int type = 3;
    int drivingSide = 0;
    int junctionType = 0;
    int exitAngle = Integer.MIN_VALUE; // Maneuver.UNKNOWN_ANGLE
    int icon = 0;
    int side = state.side; // Protos.NavigationNextTurnEvent.TurnSide: 1=LEFT, 2=RIGHT, 3=UNSPECIFIED
    switch (state.event) {
      case 1:  // DEPART
      case 10: // MERGE
      case 14: // STRAIGHT
        type = 3;
        break;
      case 2:  // NAME_CHANGE
      case 4:  // TURN
        type = side == 1 ? 1 : (side == 2 ? 2 : 3);
        break;
      case 3:  // SLIGHT_TURN
        type = side == 1 ? 49 : (side == 2 ? 50 : 3);
        break;
      case 5:  // SHARP_TURN
        type = side == 1 ? 47 : (side == 2 ? 48 : 3);
        break;
      case 6:  // U_TURN
        type = 4;
        drivingSide = (side == 2) ? 1 : 0;
        break;
      case 7:  // ON_RAMP
        type = 9;
        icon = side == 1 ? 0xa2 : (side == 2 ? 0xa1 : 0xa0);
        break;
      case 8:  // OFF_RAMP
        type = side == 1 ? 22 : (side == 2 ? 23 : 8);
        break;
      case 9:  // FORK
        type = side == 1 ? 52 : (side == 2 ? 53 : 3);
        break;
      case 11: // ROUNDABOUT_ENTER
      case 12: // ROUNDABOUT_EXIT
      case 13: // ROUNDABOUT_ENTER_AND_EXIT
        if (state.event == 13 && state.angle > 0 && state.angle <= 360) {
          boolean cw = (side == 1);
          int dir = cw ? (state.angle + 180) % 360 : ((180 - state.angle) % 360 + 360) % 360;
          int bucket = ((dir + 22) / 45) % 8;
          icon = ROUNDABOUT_CCW_ICONS[bucket] + (cw ? 0x60 : 0);
          type = 3;
          junctionType = 1;
          drivingSide = cw ? 1 : 0;
          exitAngle = dir > 180 ? dir - 360 : dir;
        } else {
          type = 3;
        }
        break;
      case 16: // FERRY_BOAT
      case 17: // FERRY_TRAIN
        type = 15;
        break;
      case 19: // DESTINATION
        type = side == 1 ? 24 : (side == 2 ? 25 : 10);
        break;
      default:
        type = 3;
        break;
    }
    intent.putExtra("type", type);
    intent.putExtra("driving_side", drivingSide);
    intent.putExtra("junction_type", junctionType);
    intent.putExtra("exit_angle", exitAngle);
    if (icon > 0) intent.putExtra("icon", icon);
  }

  public static void navigationNextTurnCallback(Object receiver, String road, int side,
      int event, byte[] image, int angle, int number, int handle) throws Throwable {
    Hook.original(handle, receiver, new Object[] {road, side, event, image, angle, number});
    try {
      LegacyNavigation state = legacy(receiver);
      state.road = road; state.side = side; state.event = event;
      state.angle = angle; state.number = number; state.distance = -1;
    } catch (Throwable ignored) {}
  }

  public static void navigationNextTurnDistanceCallback(Object receiver, int meters,
      int seconds, int displayMeters, int unit, int handle) throws Throwable {
    Hook.original(handle, receiver, new Object[] {meters, seconds, displayMeters, unit});
    try {
      LegacyNavigation state = legacy(receiver);
      state.distance = meters;
      sendLegacy(receiver, state, false);
    } catch (Throwable ignored) {}
  }

  public static void navigationStatusCallback(Object receiver, int status, int handle)
      throws Throwable {
    Hook.original(handle, receiver, new Object[] {status});
    try {
      if (status != 1 && status != 3) {
        synchronized (LEGACY) { LEGACY.remove(receiver); }
        sendLegacy(receiver, new LegacyNavigation(), true);
      }
    } catch (Throwable ignored) {}
  }

  /** V039 stock GalReceiver advertises IMAGE; the verified HMG-API AA path uses ENUM. */
  private static void attachNavigationStatusTypeHook(Context context,
                                                      ProjectionAdapters.Transaction tx) {
    try {
      ClassLoader loader = context.getClassLoader();
      if (loader == null) return;
      Class<?> status = Class.forName(
          "com.google.android.projection.protocol.NavigationStatus", false, loader);
      Class<?> clusterType = Class.forName(
          "com.google.android.projection.proto.Protos$NavigationStatusService$InstrumentClusterType",
          false, loader);
      Method target = status.getDeclaredMethod("init", Integer.TYPE, Long.TYPE, Integer.TYPE,
          clusterType, Integer.TYPE, Integer.TYPE, Integer.TYPE);
      if (!target.getReturnType().equals(Boolean.TYPE)) return;
      Method replacement = GpmAdapters.class.getDeclaredMethod("navigationStatusInit",
          Object.class, Integer.TYPE, Long.TYPE, Integer.TYPE, Object.class,
          Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE);
      tx.add(target, replacement);
    } catch (Throwable ignored) {
      // The optional seam must not prevent the stock USB guard/display probes from loading.
    }
  }

  public static boolean navigationStatusInit(Object receiver, int slot, long nativeReceiver,
                                              int timeout, Object clusterType, int width,
                                              int height, int bpp, int handle) throws Throwable {
    Object advertised = clusterType;
    if (clusterType instanceof Enum<?> && "IMAGE".equals(((Enum<?>)clusterType).name())) {
      advertised = Enum.valueOf((Class)clusterType.getClass(), "ENUM");
    }
    return ((Boolean)Hook.original(handle, receiver, new Object[] {
        Integer.valueOf(slot), Long.valueOf(nativeReceiver), Integer.valueOf(timeout), advertised,
        Integer.valueOf(width), Integer.valueOf(height), Integer.valueOf(bpp)})).booleanValue();
  }
  public static ComponentName startService(Object receiver, Object intent,
                                           int handle) throws Throwable {
    if (PortableUsbPolicy.suppress((Intent)intent))
      return null;
    return (ComponentName)Hook.original(handle, receiver,
                                        new Object[] {intent});
  }
}
