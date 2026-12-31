package kr.gen5w.portable;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/** App-local adapter for com.mnsoft.navi: suppresses idle stock TBT overwrites while phone guidance is active. */
public final class NaviAdapters {
  static final String ACTION_PHONE_GUIDING = "kr.gen5w.action.PHONE_GUIDING";
  static final String ACTION_CAMERA = "kr.gen5w.action.CAMERA";
  static final String PERM_HUD_INPUT = "kr.gen5w.permission.HUD_INPUT";
  static final long LEASE_MS = 15000L;
  private static final long TRAP_BAR_MAX_AGE_MS = 5000L;
  private static final long MAX_CLOCK_SKEW_MS = 1000L;
  private static final long CAMERA_MAX_AGE_MS = 3000L;

  // Strict lock ordering: always acquire OUTPUT_LOCK before STATE_LOCK; never hold STATE_LOCK across Hook.original().
  private static final Object OUTPUT_LOCK = new Object();
  private static final Object STATE_LOCK = new Object();
  private static final java.util.concurrent.ScheduledExecutorService TRAP_RESEND_EXEC =
      java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
          new java.util.concurrent.ThreadFactory() {
            public Thread newThread(Runnable r) {
              Thread t = new Thread(r, "Gen5wTrapResend");
              t.setDaemon(true);
              return t;
            }
          });
  private static final java.util.concurrent.atomic.AtomicBoolean trapResendQueued =
      new java.util.concurrent.atomic.AtomicBoolean(false);
  private static volatile ProjectionAdapters.Transaction transaction;
  private static volatile Context appContext;
  private static boolean stockActive;
  private static long yieldedAtMs;
  private static long lastSentAtMs;
  private static long guidingUntilMs;
  /** The lease came with the phone-first option: phone guidance keeps the cluster even over an active stock route. */
  private static boolean guidingPriority;
  private static boolean guidingExpiryQueued;
  private static final Runnable GUIDING_EXPIRY = new Runnable() {
    public void run() {
      synchronized (STATE_LOCK) {
        guidingExpiryQueued = false;
        if (guidingUntilMs > SystemClock.elapsedRealtime()) {
          scheduleGuidingExpiryLocked();
          return;
        }
      }
      resendLatestTrap();
      restoreSubInfo();
    }
  };

  /**
   * The stock sub-info frame held back last while the phone guided (heading of the cluster compass), null when the
   * latest one went through. Our own clear carries no heading, and the stock engine sends the next one only when the
   * car has turned: 14 of 22 route ends had none for 5 s and more, so the frame it had meant to show is sent then.
   */
  private static Object[] heldSubInfo;
  private static Object heldSubReceiver;
  private static int heldSubHandle;
  /** The core clears the phone's frames after it gives up the lease, later still when the unit is busy. */
  private static final long[] SUB_RESTORE_MS = {700L, 2500L};

  private static void restoreSubInfo() {
    for (int i = 0; i < SUB_RESTORE_MS.length; i++) {
      final boolean last = i == SUB_RESTORE_MS.length - 1;
      TRAP_RESEND_EXEC.schedule(new Runnable() {
        public void run() { sendHeldSubInfo(last); }
      }, SUB_RESTORE_MS[i], java.util.concurrent.TimeUnit.MILLISECONDS);
    }
  }

  static void sendHeldSubInfo(boolean last) {
    synchronized (OUTPUT_LOCK) {
      if (heldSubInfo == null || isPhoneGuidingLocked()) return;
      try {
        Hook.original(heldSubHandle, heldSubReceiver, heldSubInfo);
      } catch (Throwable ignored) {}
      if (last) { heldSubInfo = null; heldSubReceiver = null; }
    }
  }

  private static void scheduleGuidingExpiryLocked() {
    if (guidingExpiryQueued) return;
    guidingExpiryQueued = true;
    TRAP_RESEND_EXEC.schedule(GUIDING_EXPIRY,
        Math.max(0L, guidingUntilMs - SystemClock.elapsedRealtime()),
        java.util.concurrent.TimeUnit.MILLISECONDS);
  }

  private static boolean ownsMapWarningsLocked() {
    return !stockOwnsLocked() && guidingUntilMs > SystemClock.elapsedRealtime();
  }

  private static boolean priorityLeaseLocked() {
    return guidingPriority && guidingUntilMs > SystemClock.elapsedRealtime();
  }

  /** Stock owns the cluster: an active stock route, unless a valid phone-first lease holds it back. */
  private static boolean stockOwnsLocked() {
    return stockActive && !priorityLeaseLocked();
  }
  private static int phoneBarGraphLevel;
  private static long phoneBarAtMs;
  // Safety-camera lease: speedInfoType, cameraSafetyAlert, speedLimit, overSpeed, map record ID.
  private static long cameraAtMs;
  private static int[] cameraValues;
  private static boolean cameraExpiryQueued;
  private static final Runnable CAMERA_EXPIRY = new Runnable() {
    public void run() {
      synchronized (STATE_LOCK) {
        cameraExpiryQueued = false;
        if (cameraValues == null) return;
        long now = SystemClock.elapsedRealtime();
        if (now - cameraAtMs < CAMERA_MAX_AGE_MS) {
          scheduleCameraExpiryLocked(now);
          return;
        }
        cameraValues = null;
      }
      resendLatestTrap();
    }
  };
  // The stock engine ended its own camera frame (alert -> idle) while our lease was still valid: the car has passed
  // the camera (car log: stock clears at 0-15 m). Wait for the candidate to clear or change to a different camera.
  private static int[] cameraSuppressed;
  private static boolean lastStockHadCamera;
  private static int lastTrapEmittedCamSig;
  private static Object lastTrapStockCopy;
  private static int lastTrapStockBar = Integer.MIN_VALUE;
  private static Object lastTrapReceiver;
  private static int lastTrapHandle = -1;
  private static int lastTrapEmittedBar = Integer.MIN_VALUE;
  private static volatile boolean receiverScheduled;
  private static volatile boolean receiverRegistered;

  private NaviAdapters() {}

  // USB drive log (source 3, event 38): what the stock navigation wrote to the cluster while the
  // phone owned it, and whether it was dropped. Logged on a decision change or every 10 s per kind.
  static final int KIND_TBT = 1, KIND_SUB = 2, KIND_SUB2 = 3, KIND_SUB2C = 4, KIND_REMAIN = 5, KIND_TEXT = 6;
  private static final long[] DRIVE_AT = new long[7];
  private static final int[] DRIVE_STATE = new int[7];

  static void driveLog(int kind, boolean dropped, long a, long b) {
    long now = SystemClock.elapsedRealtime();
    synchronized (DRIVE_AT) {
      int state = dropped ? 2 : 1;
      if (DRIVE_STATE[kind] == state && now - DRIVE_AT[kind] < 10000L) return;
      DRIVE_STATE[kind] = state;
      DRIVE_AT[kind] = now;
    }
    try {
      android.util.Log.i("Gen5wDrive", "D1|" + now + "|3|38|" + kind + "|" + (dropped ? 1 : 0)
          + "|" + a + "|" + b + "|" + (stockActive ? 1 : 0) + "|0");
    } catch (Throwable ignored) {}
  }

  private static int lastIcon = Integer.MIN_VALUE, lastSide = Integer.MIN_VALUE, lastCombi = Integer.MIN_VALUE;

  /** Event 42: every change of the stock navigation icon (code only, no position), so a real-car
   *  drive under/over passes records which stock icon codes the native engine actually sends. */
  static void iconLog(int displayType, int sideStreet, int combiSideStreet, float distance, int distanceErr) {
    synchronized (DRIVE_AT) {
      if (displayType == lastIcon && sideStreet == lastSide && combiSideStreet == lastCombi) return;
      lastIcon = displayType; lastSide = sideStreet; lastCombi = combiSideStreet;
    }
    try {
      long d = Float.isNaN(distance) ? -1L : (long) Math.max(-1f, Math.min(distance, 99999999f));
      android.util.Log.i("Gen5wDrive", "D1|" + SystemClock.elapsedRealtime() + "|3|42|" + displayType + "|"
          + sideStreet + "|" + combiSideStreet + "|" + d + "|" + distanceErr + "|" + (stockActive ? 1 : 0));
    } catch (Throwable ignored) {}
  }


  private static final java.util.HashMap<String, String> RAW_LAST = new java.util.HashMap<String, String>();

  /** Full-value record of every stock cluster call (on change per method) for stock-vs-phone comparison. */
  static void rawLog(String method, Object... args) {
    StockRoadForwarder.engineSeen();
    try {
      StringBuilder b = new StringBuilder();
      for (int i = 0; i < args.length; i++) { if (i > 0) b.append(' '); dumpValue(b, args[i], 0); }
      String v = b.toString();
      synchronized (RAW_LAST) {
        if (v.equals(RAW_LAST.get(method))) return;
        RAW_LAST.put(method, v);
      }
      android.util.Log.i("Gen5wNavi", "STOCK " + method + (stockActive ? " active " : " idle ") + v);
    } catch (Throwable ignored) {}
  }

  static void dumpValue(StringBuilder b, Object o, int depth) {
    if (o == null) { b.append("null"); return; }
    if (o instanceof byte[]) {
      byte[] a = (byte[]) o; b.append("bytes[").append(a.length).append("]=");
      for (int i = 0; i < a.length; i++) { int x = a[i] & 255; b.append(Character.forDigit(x >> 4, 16)).append(Character.forDigit(x & 15, 16)); }
      return;
    }
    if (o instanceof int[]) { b.append(java.util.Arrays.toString((int[]) o)); return; }
    if (o instanceof Number || o instanceof Boolean || o instanceof Character) { b.append(o); return; }
    if (o instanceof CharSequence) { b.append('"').append(o).append('"'); return; }
    if (o.getClass().isArray()) {
      int n = java.lang.reflect.Array.getLength(o); b.append('[');
      for (int i = 0; i < n; i++) { if (i > 0) b.append(','); dumpValue(b, java.lang.reflect.Array.get(o, i), depth + 1); }
      b.append(']'); return;
    }
    if (depth > 2) { b.append(o); return; }
    b.append(o.getClass().getSimpleName()).append('{');
    boolean first = true;
    for (java.lang.reflect.Field f : o.getClass().getDeclaredFields()) {
      if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
      try {
        f.setAccessible(true);
        if (!first) b.append(',');
        first = false;
        b.append(f.getName()).append('=');
        dumpValue(b, f.get(o), depth + 1);
      } catch (Throwable e) { b.append('?'); }
    }
    b.append('}');
  }

  private static void ensureReceiver() {
    if (!receiverRegistered && !receiverScheduled) {
      scheduleReceiver(appContext, transaction);
    }
  }

  private static boolean isPhoneGuidingLocked() {
    synchronized (STATE_LOCK) {
      if (stockOwnsLocked()) return false;
      return guidingUntilMs > 0L && SystemClock.elapsedRealtime() < guidingUntilMs;
    }
  }

  static boolean isPhoneGuiding() {
    ensureReceiver();
    return isPhoneGuidingLocked();
  }

  static void setPhoneGuiding(boolean active) {
    setPhoneGuiding(active, SystemClock.elapsedRealtime());
  }

  static void setPhoneGuiding(boolean active, long sentAtMs) {
    setPhoneGuiding(active, sentAtMs, active ? phoneBarGraphLevel : 0);
  }

  static void setPhoneGuiding(boolean active, long sentAtMs, int barGraphLevel) {
    setPhoneGuiding(active, sentAtMs, barGraphLevel, false);
  }

  static void setPhoneGuiding(boolean active, long sentAtMs, int barGraphLevel, boolean priority) {
    long now = SystemClock.elapsedRealtime();
    boolean resendNeeded = false, released = false;
    synchronized (STATE_LOCK) {
      if (sentAtMs < 0L || sentAtMs > now + MAX_CLOCK_SKEW_MS) return;
      if (lastSentAtMs > 0L && sentAtMs < lastSentAtMs) return;
      if (!active) {
        released = guidingUntilMs > 0L;
        boolean hadPhoneBar = phoneBarAtMs > 0L || guidingUntilMs > 0L;
        lastSentAtMs = sentAtMs;
        guidingUntilMs = 0L;
        guidingPriority = false;
        phoneBarGraphLevel = 0;
        phoneBarAtMs = 0L;
        resendNeeded = hadPhoneBar;
      } else {
        if (stockActive && !priority) return;
        if (!priority && yieldedAtMs > 0L && sentAtMs <= yieldedAtMs) return;
        long expiry = sentAtMs + LEASE_MS;
        if (expiry <= now) return;
        boolean alreadyOwned = ownsMapWarningsLocked();
        lastSentAtMs = sentAtMs;
        guidingUntilMs = expiry;
        guidingPriority = priority;
        cameraSuppressed = null;
        scheduleGuidingExpiryLocked();
        int bounded = Math.max(0, Math.min(100, barGraphLevel));
        resendNeeded = !alreadyOwned || phoneBarAtMs == 0L || phoneBarGraphLevel != bounded;
        phoneBarGraphLevel = bounded;
        phoneBarAtMs = sentAtMs;
      }
    }
    if (resendNeeded) scheduleTrapResend();
    if (released) restoreSubInfo();
  }

  static void setCamera(boolean active, long sentAtMs, int spd, int alert, int limit, int over, int id) {
    setCamera(active, sentAtMs, spd, alert, limit, over, id, 0);
  }

  /** wz != 0 is a zone frame (school zone 2, speed bump 8): no camera, csa 51+wz, overspeed idle. */
  static void setCamera(boolean active, long sentAtMs, int spd, int alert, int limit, int over, int id, int wz) {
    long now = SystemClock.elapsedRealtime();
    boolean changed;
    synchronized (STATE_LOCK) {
      if (sentAtMs < 0L || sentAtMs > now + MAX_CLOCK_SKEW_MS) return;
      if (cameraAtMs > 0L && sentAtMs < cameraAtMs) return;
      boolean camera = wz == 0 && spd >= 1 && spd <= 8 && alert >= 0 && limit >= 0 && limit <= 255
          && over >= 0 && over <= 1;
      boolean zone = (wz == 2 || wz == 8) && spd == 0 && alert == 51 + wz && limit == 0 && over == 0;
      int[] next = !active || !(camera || zone) ? null : new int[] {spd, alert, limit, over, id, wz};
      if (next == null) cameraSuppressed = null;
      else if (cameraSuppressed != null && sameCamera(next, cameraSuppressed)) next = null;
      else cameraSuppressed = null;
      changed = !java.util.Arrays.equals(next, cameraValues);
      cameraValues = next;
      cameraAtMs = sentAtMs;
      scheduleCameraExpiryLocked(now);
    }
    if (changed) scheduleTrapResend();
  }

  private static void scheduleCameraExpiryLocked(long now) {
    if (cameraExpiryQueued || cameraValues == null) return;
    cameraExpiryQueued = true;
    TRAP_RESEND_EXEC.schedule(CAMERA_EXPIRY, Math.max(0L, CAMERA_MAX_AGE_MS - (now - cameraAtMs)),
        java.util.concurrent.TimeUnit.MILLISECONDS);
  }

  private static boolean sameCamera(int[] a, int[] b) {
    // Earlier Core builds sent the static camera fields without a map ID.
    if (a[4] != Integer.MIN_VALUE && b[4] != Integer.MIN_VALUE) return a[4] == b[4];
    return a[0] == b[0] && a[1] == b[1] && a[2] == b[2];
  }

  /** Fresh camera values, or null (stock navigation active, no lease, or lease older than CAMERA_MAX_AGE_MS). */
  private static int[] freshCameraLocked() {
    if (stockOwnsLocked() || cameraValues == null) return null;
    return SystemClock.elapsedRealtime() - cameraAtMs < CAMERA_MAX_AGE_MS ? cameraValues : null;
  }

  private static int trapInt(Object o, String name) throws Exception {
    java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.getInt(o);
  }

  private static void setTrapInt(Object o, String name, int v) throws Exception {
    java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
    f.setAccessible(true);
    f.setInt(o, v);
  }

  /** Phone guidance owns route warnings, including an empty map result. Outside
   * phone guidance retain the stock-idle overlay behavior. Never mutate stock.
   * Returns -1 for map-owned empty, a positive camera signature, or 0 for stock. */
  private static int applyCamera(Object out, Object stock, int[] cam) {
    boolean mapOwned;
    synchronized (STATE_LOCK) { mapOwned = ownsMapWarningsLocked(); }
    if (cam == null && !mapOwned) return 0;
    try {
      if (mapOwned) {
        // These warnings describe the stock engine's route, which may continue
        // straight after the phone has asked for a turn. Never mix the routes.
        String[] fields = {"fixedSpeed", "mobileSpeed", "redlineSpeed", "busSpeed",
            "speedInfoType", "cameraSafetyAlert", "speedLimit", "speedLimitType",
            "nonSpeed", "warningZone", "warningZone2", "warningZone3", "warningZone4",
            "curveWarning", "mergeWarning", "displayTG", "tollGate", "tollGateCurrency"};
        for (String field : fields) setTrapInt(out, field, 0);
        setTrapInt(out, "speedLimitUnit", 1);
        setTrapInt(out, "overSpeedAlarm", 3);
        if (cam == null) return -1;
      } else if (trapInt(stock, "cameraSafetyAlert") != 0 || trapInt(stock, "speedInfoType") != 0 || trapInt(stock, "speedLimit") != 0
          || trapInt(stock, "nonSpeed") != 0 || trapInt(stock, "warningZone") != 0
          || trapInt(stock, "warningZone2") != 0 || trapInt(stock, "warningZone3") != 0
          || trapInt(stock, "warningZone4") != 0 || trapInt(stock, "curveWarning") != 0) return 0;
      setTrapInt(out, "speedInfoType", cam[0]);
      setTrapInt(out, "cameraSafetyAlert", cam[1]);
      setTrapInt(out, "speedLimit", cam[2]);
      setTrapInt(out, "speedLimitUnit", 1);
      int wz = cam.length > 5 ? cam[5] : 0;
      // Stock zone frames keep overSpeedAlarm at its idle value 3 (car logs).
      setTrapInt(out, "overSpeedAlarm", wz != 0 ? 3 : cam[3]);
      if (wz != 0) setTrapInt(out, "warningZone", wz);
      return ((((cam[0] * 31 + cam[1]) * 31 + cam[2]) * 31 + cam[3]) * 31 + wz) * 2 + 1;
    } catch (Throwable ignored) {
      return 0;
    }
  }

  public static synchronized boolean install(Context context) throws Throwable {
    beginInstall(context).commit();
    return true;
  }

  public static synchronized ProjectionAdapters.Transaction beginInstall(
      final Context context) throws Throwable {
    if (context == null) throw new NullPointerException("context");
    appContext = context;
    if (transaction != null && !transaction.isRolledBack()) {
      if (transaction.isCommitted()) {
        scheduleReceiver(context, transaction);
        return transaction;
      }
      throw new ProjectionAdapters.RollbackFailure(
          new IllegalStateException("previous adapter transaction is unresolved"));
    }
    Class<?> nc = Class.forName(
        "com.hkmc.cluster.NavigationCluster", false, context.getClassLoader());
    Method tbtInfo = findVoid(nc, "updateTBTInfo",
        Integer.TYPE, Integer.TYPE, Float.TYPE, Float.TYPE,
        Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE);
    if (tbtInfo == null)
      throw new IllegalStateException("NavigationCluster.updateTBTInfo missing");

    ProjectionAdapters.Transaction tx = new ProjectionAdapters.Transaction();
    try {
      tx.add(tbtInfo, NaviAdapters.class.getDeclaredMethod(
          "updateTBTInfo", Object.class, Integer.TYPE, Integer.TYPE, Float.TYPE,
          Float.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
          Integer.TYPE, Integer.TYPE));

      // V039 com.mnsoft.navi sends live trap frames through updateTBTTrapInfoNew(NaviTbtTrapInfo)
      // (HKMC_Navi_ExSL/com/mnsoft/navi/e/a.java:365,394). The 17-int overload is only called on
      // SD eject teardown with all-zero arguments and must not be hooked as the driving trap frame.
      try {
        Class<?> trapInfo = Class.forName(
            "com.hkmc.cluster.NavigationCluster$NaviTbtTrapInfo", false,
            context.getClassLoader());
        installIfPresent(tx, nc, "updateTBTTrapInfoNew",
            NaviAdapters.class.getDeclaredMethod("updateTBTTrapInfoNew", Object.class,
                Object.class, Integer.TYPE), trapInfo);
      } catch (ClassNotFoundException ignored) {
      } catch (LinkageError ignored) {
      }

      installIfPresent(tx, nc, "updateTBTSubInfo",
          NaviAdapters.class.getDeclaredMethod(
              "dropTbtSubInfo9", Object.class, Float.TYPE, Integer.TYPE,
              Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
              Integer.TYPE, Float.TYPE, Integer.TYPE, Integer.TYPE),
          Float.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
          Integer.TYPE, Integer.TYPE, Float.TYPE, Integer.TYPE);

      installIfPresent(tx, nc, "updateTBTSubInfo",
          NaviAdapters.class.getDeclaredMethod(
              "dropTbtSubInfo10", Object.class, Float.TYPE, Integer.TYPE,
              Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
              Integer.TYPE, Float.TYPE, Integer.TYPE, Integer.TYPE,
              Integer.TYPE),
          Float.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
          Integer.TYPE, Integer.TYPE, Float.TYPE, Integer.TYPE, Integer.TYPE);

      installIfPresent(tx, nc, "updateTBTSubInfo2",
          NaviAdapters.class.getDeclaredMethod(
              "dropTbtSubInfo2_7", Object.class, Float.TYPE, Integer.TYPE,
              Float.TYPE, Integer.TYPE, Float.TYPE, Integer.TYPE, Integer.TYPE,
              Integer.TYPE),
          Float.TYPE, Integer.TYPE, Float.TYPE, Integer.TYPE, Float.TYPE,
          Integer.TYPE, Integer.TYPE);

      installIfPresent(tx, nc, "updateTBTSubInfo2",
          NaviAdapters.class.getDeclaredMethod(
              "dropTbtSubInfo2_9", Object.class, Float.TYPE, Integer.TYPE,
              Integer.TYPE, Float.TYPE, Integer.TYPE, Integer.TYPE, Float.TYPE,
              Integer.TYPE, Integer.TYPE, Integer.TYPE),
          Float.TYPE, Integer.TYPE, Integer.TYPE, Float.TYPE, Integer.TYPE,
          Integer.TYPE, Float.TYPE, Integer.TYPE, Integer.TYPE);

      installIfPresent(tx, nc, "updateTBTSubInfo2C",
          NaviAdapters.class.getDeclaredMethod(
              "dropTbtSubInfo2C", Object.class, Integer.TYPE, Integer.TYPE,
              Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
              Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE),
          Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
          Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE);

      installIfPresent(tx, nc, "updateRemainDis",
          NaviAdapters.class.getDeclaredMethod(
              "dropRemainDis", Object.class, Integer.TYPE, Integer.TYPE,
              Integer.TYPE, Integer.TYPE, Integer.TYPE),
          Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE);

      // Four-argument API delegates to this six-argument method (NavigationCluster:1693).
      installIfPresent(tx, nc, "updateSTD_NAVI_PE_00_Info",
          NaviAdapters.class.getDeclaredMethod("dropPe00", Object.class,
              Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
              Integer.TYPE, Integer.TYPE, Integer.TYPE),
          Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE);

      Method oneArg = NaviAdapters.class.getDeclaredMethod(
          "dropOneArg", Object.class, Object.class, Integer.TYPE);
      installSingleRefIfPresent(tx, nc, "updateTPCrossroadName", oneArg);
      installSingleRefIfPresent(tx, nc, "updateTPFlexibleDestinationName", oneArg);
      installSingleRefIfPresent(tx, nc, "updateTPTurnList", oneArg);
      installSingleRefIfPresent(tx, nc, "updateTPTurnListNew", oneArg);
      installSingleRefIfPresent(tx, nc, "updateTPLaneInfo", oneArg);
      installSingleRefIfPresent(tx, nc, "updateLaneInfo", oneArg);

      scheduleReceiver(context, tx);
      transaction = tx;
      return tx;
    } catch (RuntimeException failure) {
      rollback(tx, failure);
      throw failure;
    } catch (Error failure) {
      rollback(tx, failure);
      throw failure;
    }
  }

  private static void rollback(ProjectionAdapters.Transaction tx, Throwable failure) {
    try {
      tx.rollback();
    } catch (ProjectionAdapters.RollbackFailure r) {
      r.addSuppressed(failure);
      throw r;
    }
  }

  private static synchronized void scheduleReceiver(
      final Context context, final ProjectionAdapters.Transaction tx) {
    if (receiverScheduled || receiverRegistered || context == null || tx == null) return;
    Looper looper = null;
    try {
      looper = context.getMainLooper();
    } catch (Throwable ignored) {}
    if (looper == null) return;
    receiverScheduled = true;
    final Handler handler = new Handler(looper);
    boolean posted = false;
    try {
      posted = handler.post(new Runnable() {
        private int retries;
        public void run() {
          boolean registered = false;
          boolean rescheduled = false;
          try {
            if (tx.isRolledBack()) return;
            if (!tx.isCommitted()) {
              if (retries++ < 20) {
                try {
                  rescheduled = handler.postDelayed(this, 50L);
                } catch (Throwable ignored) {}
              }
              return;
            }
            context.registerReceiver(new BroadcastReceiver() {
              public void onReceive(Context c, Intent intent) {
                if (intent != null && ACTION_PHONE_GUIDING.equals(intent.getAction())) {
                  setPhoneGuiding(
                      intent.getBooleanExtra("active", false),
                      intent.getLongExtra("ts", -1L),
                      intent.getIntExtra("bar", 0),
                      intent.getBooleanExtra("priority", false));
                  boolean road = intent.getBooleanExtra("road", false) && isPhoneGuidingLocked();
                  StockRoadForwarder.want(appContext,
                      road ? intent.getLongExtra("ts", -1L) + LEASE_MS : 0L, intent.getIntExtra("build", 0));
                }
                if (intent != null && ACTION_CAMERA.equals(intent.getAction())) {
                  setCamera(
                      intent.getBooleanExtra("active", false),
                      intent.getLongExtra("ts", -1L),
                      intent.getIntExtra("spd", 0),
                      intent.getIntExtra("alert", 0),
                      intent.getIntExtra("limit", 0),
                      intent.getIntExtra("over", 0),
                      intent.getIntExtra("id", Integer.MIN_VALUE),
                      intent.getIntExtra("wz", 0));
                }
              }
            }, cameraAndPhoneFilter(), PERM_HUD_INPUT, null);
            registered = true;
          } catch (Throwable ignored) {
          } finally {
            synchronized (NaviAdapters.class) {
              if (registered) {
                receiverRegistered = true;
                receiverScheduled = false;
              } else if (!rescheduled) {
                receiverScheduled = false;
              }
            }
          }
        }
      });
    } finally {
      if (!posted) receiverScheduled = false;
    }
  }

  private static Method findVoid(Class<?> type, String name, Class<?>... params) {
    try {
      Method m = type.getDeclaredMethod(name, params);
      if (Modifier.isAbstract(m.getModifiers())
          || Modifier.isNative(m.getModifiers())
          || m.getReturnType() != Void.TYPE) return null;
      return m;
    } catch (NoSuchMethodException e) {
      return null;
    }
  }

  private static void installIfPresent(ProjectionAdapters.Transaction tx,
      Class<?> nc, String name, Method replacement, Class<?>... params) {
    Method m = findVoid(nc, name, params);
    if (m != null) tx.add(m, replacement);
  }

  private static void installSingleRefIfPresent(ProjectionAdapters.Transaction tx,
      Class<?> nc, String name, Method replacement) {
    for (Method m : nc.getDeclaredMethods()) {
      if (!name.equals(m.getName())) continue;
      if (Modifier.isAbstract(m.getModifiers())
          || Modifier.isNative(m.getModifiers())
          || m.getReturnType() != Void.TYPE) continue;
      Class<?>[] p = m.getParameterTypes();
      if (p.length == 1 && !p[0].isPrimitive()) {
        tx.add(m, replacement);
        return;
      }
    }
  }

  public static void updateTBTInfo(Object receiver, int displayType, int sideStreet,
      float direction, float distance, int distanceErr, int combiSideStreet,
      int scale, int barGraphLevel, int barGraphLevelErr, int handle) throws Throwable {
    ensureReceiver();
    boolean restoreTrap = false;
    synchronized (OUTPUT_LOCK) {
      boolean suppress = false;
      synchronized (STATE_LOCK) {
        if (displayType != 8 && displayType != 0) {
          stockActive = true;
          if (priorityLeaseLocked()) {
            // Phone-first: a stock route left set under live phone guidance stays hidden.
            suppress = true;
          } else {
            // Stock navigation began an active route turn; immediately yield cluster control.
            restoreTrap = phoneBarAtMs > 0L || guidingUntilMs > 0L || cameraValues != null;
            guidingUntilMs = 0L;
            guidingPriority = false;
            phoneBarGraphLevel = 0;
            phoneBarAtMs = 0L;
            yieldedAtMs = SystemClock.elapsedRealtime();
          }
        } else {
          stockActive = false;
          suppress = guidingUntilMs > 0L && SystemClock.elapsedRealtime() < guidingUntilMs;
        }
      }
      driveLog(KIND_TBT, suppress, displayType, distanceErr);
      rawLog("updateTBTInfo", displayType, sideStreet, direction, distance, distanceErr, combiSideStreet, scale, barGraphLevel, barGraphLevelErr);
      iconLog(displayType, sideStreet, combiSideStreet, distance, distanceErr);
      if (!suppress) {
        Hook.original(handle, receiver, new Object[] {
            Integer.valueOf(displayType), Integer.valueOf(sideStreet),
            Float.valueOf(direction), Float.valueOf(distance),
            Integer.valueOf(distanceErr), Integer.valueOf(combiSideStreet),
            Integer.valueOf(scale), Integer.valueOf(barGraphLevel),
            Integer.valueOf(barGraphLevelErr)});
      }
    }
    if (restoreTrap) scheduleTrapResend();
  }

  private static IntentFilter cameraAndPhoneFilter() {
    IntentFilter filter = new IntentFilter(ACTION_PHONE_GUIDING);
    filter.addAction(ACTION_CAMERA);
    return filter;
  }

  private static Object cloneTrapInfo(Object src) throws Exception {
    java.lang.reflect.Constructor<?> ctor = src.getClass().getDeclaredConstructor();
    ctor.setAccessible(true);
    Object copy = ctor.newInstance();
    for (java.lang.reflect.Field f : src.getClass().getDeclaredFields()) {
      if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
      f.setAccessible(true);
      f.set(copy, f.get(src));
    }
    return copy;
  }

  public static void updateTBTTrapInfoNew(Object receiver, Object info, int handle)
      throws Throwable {
    ensureReceiver();
    boolean originalStarted = false;
    try {
      if (info == null) { originalStarted = true; Hook.original(handle, receiver, new Object[] {null}); return; }
      java.lang.reflect.Field bar = info.getClass().getDeclaredField("barGraphLevel");
      bar.setAccessible(true);
      int stockBar = bar.getInt(info);
      Object stockCopy = cloneTrapInfo(info);
      Object outCopy = cloneTrapInfo(info);
      synchronized (OUTPUT_LOCK) {
        lastTrapReceiver = receiver;
        lastTrapHandle = handle;
        lastTrapStockCopy = stockCopy;
        lastTrapStockBar = stockBar;
        int outBar = stockBar;
        synchronized (STATE_LOCK) {
          if (isFreshPhoneBarLocked()) outBar = phoneBarGraphLevel;
        }
        bar.setInt(outCopy, outBar);
        lastTrapEmittedBar = outBar;
        int[] cam;
        boolean stockHasCamera = trapInt(info, "cameraSafetyAlert") != 0 || trapInt(info, "speedInfoType") != 0;
        synchronized (STATE_LOCK) {
          if (!ownsMapWarningsLocked() && lastStockHadCamera && !stockHasCamera && cameraValues != null) {
            cameraSuppressed = cameraValues;
            cameraValues = null;
          }
          lastStockHadCamera = stockHasCamera;
          cam = freshCameraLocked();
        }
        lastTrapEmittedCamSig = applyCamera(outCopy, stockCopy, cam);
        rawLog("updateTBTTrapInfoNew", info);
        if (outBar != stockBar) trapLog("OURS trapBar", outBar, stockBar);
        camLog(lastTrapEmittedCamSig, cam);
        originalStarted = true;
        Hook.original(handle, receiver, new Object[] {outCopy});
      }
    } catch (Throwable failure) {
      // Once the stock call has started, never repeat it: surface the stock outcome unchanged.
      if (originalStarted) throw failure;
      Hook.original(handle, receiver, new Object[] {info});
    }
  }

  private static boolean isFreshPhoneBarLocked() {
    long now = SystemClock.elapsedRealtime();
    return !stockOwnsLocked() && guidingUntilMs > 0L && now < guidingUntilMs
        && phoneBarAtMs > 0L && now - phoneBarAtMs < TRAP_BAR_MAX_AGE_MS;
  }

  private static void scheduleTrapResend() {
    if (!trapResendQueued.compareAndSet(false, true)) return;
    try {
      TRAP_RESEND_EXEC.execute(new Runnable() {
        public void run() {
          trapResendQueued.set(false);
          resendLatestTrap();
        }
      });
    } catch (Throwable ignored) {
      trapResendQueued.set(false);
    }
  }

  private static void resendLatestTrap() {
    synchronized (OUTPUT_LOCK) {
      if (lastTrapReceiver == null || lastTrapHandle < 0 || lastTrapStockCopy == null) return;
      int targetBar;
      int[] cam;
      synchronized (STATE_LOCK) {
        targetBar = isFreshPhoneBarLocked() ? phoneBarGraphLevel : lastTrapStockBar;
        cam = freshCameraLocked();
      }
      try {
        Object outCopy = cloneTrapInfo(lastTrapStockCopy);
        int camSig = applyCamera(outCopy, lastTrapStockCopy, cam);
        if (lastTrapEmittedBar == targetBar && lastTrapEmittedCamSig == camSig) return;
        java.lang.reflect.Field bar = outCopy.getClass().getDeclaredField("barGraphLevel");
        bar.setAccessible(true);
        bar.setInt(outCopy, targetBar);
        lastTrapEmittedBar = targetBar;
        lastTrapEmittedCamSig = camSig;
        if (targetBar != lastTrapStockBar) trapLog("OURS trapBar", targetBar, lastTrapStockBar);
        camLog(camSig, cam);
        Hook.original(lastTrapHandle, lastTrapReceiver, new Object[] {outCopy});
      } catch (Throwable ignored) { }
    }
  }

  static void awaitTrapResendForTest() throws Exception {
    TRAP_RESEND_EXEC.submit(new Runnable() {
      public void run() {}
    }).get(2L, java.util.concurrent.TimeUnit.SECONDS);
  }

  private static void trapLog(String prefix, int outBar, int stockBar) {
    try {
      android.util.Log.i("Gen5wNavi", prefix + " outBar=" + outBar + " stockBar=" + stockBar);
    } catch (Throwable ignored) {}
  }

  private static int lastCamLoggedSig;

  /** One line each time the camera values we write into the trap frame change (and once when they stop). */
  private static void camLog(int sig, int[] cam) {
    try {
      synchronized (NaviAdapters.class) {
        if (sig == lastCamLoggedSig) return;
        lastCamLoggedSig = sig;
      }
      if (sig == 0 || cam == null) {
        android.util.Log.i("Gen5wNavi", "OURS trapCamera none");
      } else {
        android.util.Log.i("Gen5wNavi", "OURS trapCamera spd=" + cam[0] + " alert=" + cam[1]
            + " limit=" + cam[2] + " over=" + cam[3] + (cam.length > 5 && cam[5] != 0 ? " wz=" + cam[5] : ""));
      }
    } catch (Throwable ignored) {}
  }

  /** Stock message/a.java:1146-1162 forwards the complete engine packet without
   * a route-state gate. Never suppress parking or HVAC information: it is independent
   * of phone navigation. Such a packet may replace the phone tunnel; no timer fights it. */
  public static void dropPe00(Object receiver, int distance, int roadClass, int exist,
      int parking, int warning, int type, int handle) throws Throwable {
    ensureReceiver();
    rawLog("PE_00", distance, roadClass, exist, parking, warning, type);
    synchronized (OUTPUT_LOCK) {
      if (isPhoneGuidingLocked() && parking == 0 && warning == 0 && type == 0) return;
      Hook.original(handle, receiver, new Object[] {
          Integer.valueOf(distance), Integer.valueOf(roadClass), Integer.valueOf(exist),
          Integer.valueOf(parking), Integer.valueOf(warning), Integer.valueOf(type)});
    }
  }

  public static void dropTbtSubInfo9(Object receiver, float distance, int distanceErr,
      int unit, int hours, int minutes, int timeType, int timeFormat,
      float compassDegree, int compassDegreeErr, int handle) throws Throwable {
    ensureReceiver();
    rawLog("updateTBTSubInfo9", distance, distanceErr, unit, hours, minutes, timeType, timeFormat, compassDegree, compassDegreeErr);
    synchronized (OUTPUT_LOCK) {
      boolean drop = isPhoneGuidingLocked();
      driveLog(KIND_SUB, drop, distanceErr, (long) distance);
      if (drop) return;
      Hook.original(handle, receiver, new Object[] {
          Float.valueOf(distance), Integer.valueOf(distanceErr),
          Integer.valueOf(unit), Integer.valueOf(hours), Integer.valueOf(minutes),
          Integer.valueOf(timeType), Integer.valueOf(timeFormat),
          Float.valueOf(compassDegree), Integer.valueOf(compassDegreeErr)});
    }
  }

  public static void dropTbtSubInfo10(Object receiver, float distance, int distanceErr,
      int unit, int hours, int minutes, int timeType, int timeFormat,
      float compassDegree, int compassDegreeErr, int estPointType,
      int handle) throws Throwable {
    ensureReceiver();
    synchronized (OUTPUT_LOCK) {
      boolean drop = isPhoneGuidingLocked();
      driveLog(KIND_SUB, drop, distanceErr, (long) distance);
      rawLog("updateTBTSubInfo10", distance, distanceErr, unit, hours, minutes, timeType, timeFormat, compassDegree, compassDegreeErr, estPointType);
      Object[] frame = {
          Float.valueOf(distance), Integer.valueOf(distanceErr),
          Integer.valueOf(unit), Integer.valueOf(hours), Integer.valueOf(minutes),
          Integer.valueOf(timeType), Integer.valueOf(timeFormat),
          Float.valueOf(compassDegree), Integer.valueOf(compassDegreeErr),
          Integer.valueOf(estPointType)};
      heldSubInfo = drop ? frame : null;
      heldSubReceiver = drop ? receiver : null;
      heldSubHandle = handle;
      if (drop) return;
      Hook.original(handle, receiver, frame);
    }
  }

  public static void dropTbtSubInfo2_7(Object receiver, float p1, int p1Err,
      float p2, int p2Err, float p3, int p3Err, int unit, int handle) throws Throwable {
    ensureReceiver();
    rawLog("updateTBTSubInfo2_7", p1, p1Err, p2, p2Err, p3, p3Err, unit);
    synchronized (OUTPUT_LOCK) {
      boolean drop = isPhoneGuidingLocked();
      driveLog(KIND_SUB2, drop, p1Err, (long) p1);
      if (drop) return;
      Hook.original(handle, receiver, new Object[] {
          Float.valueOf(p1), Integer.valueOf(p1Err), Float.valueOf(p2),
          Integer.valueOf(p2Err), Float.valueOf(p3), Integer.valueOf(p3Err),
          Integer.valueOf(unit)});
    }
  }

  public static void dropTbtSubInfo2_9(Object receiver, float p1, int p1Err,
      int p1Unit, float p2, int p2Err, int p2Unit, float p3, int p3Err,
      int p3Unit, int handle) throws Throwable {
    ensureReceiver();
    rawLog("updateTBTSubInfo2_9", p1, p1Err, p1Unit, p2, p2Err, p2Unit, p3, p3Err, p3Unit);
    synchronized (OUTPUT_LOCK) {
      boolean drop = isPhoneGuidingLocked();
      driveLog(KIND_SUB2, drop, p1Err, (long) p1);
      if (drop) return;
      Hook.original(handle, receiver, new Object[] {
          Float.valueOf(p1), Integer.valueOf(p1Err), Integer.valueOf(p1Unit),
          Float.valueOf(p2), Integer.valueOf(p2Err), Integer.valueOf(p2Unit),
          Float.valueOf(p3), Integer.valueOf(p3Err), Integer.valueOf(p3Unit)});
    }
  }

  public static void dropTbtSubInfo2C(Object receiver, int u1, int f1, int i1,
      int u2, int f2, int i2, int u3, int f3, int i3, int handle) throws Throwable {
    ensureReceiver();
    synchronized (OUTPUT_LOCK) {
      boolean drop = isPhoneGuidingLocked();
      driveLog(KIND_SUB2C, drop, u1, i1);
      rawLog("updateTBTSubInfo2C", u1, f1, i1, u2, f2, i2, u3, f3, i3);
      if (drop) return;
      Hook.original(handle, receiver, new Object[] {
          Integer.valueOf(u1), Integer.valueOf(f1), Integer.valueOf(i1),
          Integer.valueOf(u2), Integer.valueOf(f2), Integer.valueOf(i2),
          Integer.valueOf(u3), Integer.valueOf(f3), Integer.valueOf(i3)});
    }
  }

  public static void dropRemainDis(Object receiver, int rem, int unit,
      int dec, int tg, int handle) throws Throwable {
    ensureReceiver();
    synchronized (OUTPUT_LOCK) {
      boolean drop = isPhoneGuidingLocked();
      driveLog(KIND_REMAIN, drop, rem, unit);
      rawLog("updateRemainDis", rem, unit, dec, tg);
      if (drop) return;
      Hook.original(handle, receiver, new Object[] {
          Integer.valueOf(rem), Integer.valueOf(unit),
          Integer.valueOf(dec), Integer.valueOf(tg)});
    }
  }

  public static void dropOneArg(Object receiver, Object arg, int handle) throws Throwable {
    ensureReceiver();
    synchronized (OUTPUT_LOCK) {
      boolean drop = isPhoneGuidingLocked();
      driveLog(KIND_TEXT, drop, 0, 0);
      rawLog("oneArg:" + (arg == null ? "null" : arg instanceof byte[] ? "bytes" + ((byte[]) arg).length : arg.getClass().getSimpleName()), arg);
      if (drop) {
        if (arg instanceof byte[]) StockLaneForwarder.forward((byte[]) arg);
        return;
      }
      Hook.original(handle, receiver, new Object[] {arg});
    }
  }
}
