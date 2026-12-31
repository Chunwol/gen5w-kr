package kr.gen5w.portable;

import android.bluetooth.BluetoothProfile;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;
import com.daudio.app.dipo.telechips.CarPlayConstraint;
import com.daudio.app.dipo.telechips.CarPlayService;
import com.daudio.app.dipo.telechips.CarPlayTransferPriority;
import com.daudio.app.dipo.telechips.CarPlayScreen;
import com.daudio.app.dipo.telechips.CarPlayReturn;
import com.tcc.iap2.IIap2Listener;
import com.tcc.iap2.IIap2Service;
import com.tcc.iap2.Iap2NotiMsg;
import dalvik.system.DexFile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import kr.gen5w.dipo.RelayBridge;

/** App-local, opt-in adapters. Loading this class installs nothing. */
public final class DipoAdapters {
  private static ProjectionAdapters.Transaction transaction;
  private static volatile boolean restartReceiverRegistered;
  private static volatile boolean apPresenceRegistered;
  private static final kr.gen5w.net.ApPresence AP_PRESENCE = new kr.gen5w.net.ApPresence();
  private static Field binderLocal, localOwner;
  private static Method notifications;
  private static Field detailsService, serviceOwner, serviceBluetooth;
  private static Field iapSendLength, iapSendBytes;
  private static Field splitListenerOwner;
  private static final ThreadLocal<Boolean> splitQuery = new ThreadLocal<Boolean>();
  private static final ThreadLocal<Reconnect> reconnect =
      new ThreadLocal<Reconnect>();
  private static final class Reconnect {
    final Object owner, bluetooth;
    final String session;
    boolean missing;
    Reconnect(Object owner, Object bluetooth, String session) {
      this.owner = owner;
      this.bluetooth = bluetooth;
      this.session = session;
    }
  }
  private static Method uniqueMethod(Class<?> type, Class<?> returns,
                                     Class<?>... parameters) {
    Method selected = null;
    for (Method value : type.getDeclaredMethods()) {
      int flags = value.getModifiers();
      if (Modifier.isPublic(flags) && Modifier.isSynchronized(flags) &&
          !Modifier.isStatic(flags) && value.getReturnType() == returns &&
          java.util.Arrays.equals(value.getParameterTypes(), parameters)) {
        if (selected != null)
          throw new IllegalArgumentException("ambiguous synchronized method");
        selected = value;
      }
    }
    if (selected == null)
      throw new IllegalArgumentException("missing synchronized method");
    return selected;
  }
  private static final Object[] NONE = new Object[0];
  private DipoAdapters() {}

  private static final class Entry {
    final Method target, replacement;
    Entry(Method target, String replacement, Class<?>... parameters)
        throws Exception {
      this.target = target;
      this.replacement =
          DipoAdapters.class.getDeclaredMethod(replacement, parameters);
      if (Modifier.isStatic(target.getModifiers()) ||
          Modifier.isAbstract(target.getModifiers()) ||
          Modifier.isNative(target.getModifiers()) ||
          target.getReturnType() != this.replacement.getReturnType())
        throw new IllegalArgumentException("unsupported target " + target);
    }
  }
  private static Method method(Class<?> type, String name, Class<?> returns,
                               Class<?>... parameters) throws Exception {
    Method value = type.getDeclaredMethod(name, parameters);
    if (value.getReturnType() != returns)
      throw new IllegalArgumentException("return changed: " + value);
    return value;
  }
  private static Class<?> unique(List<Class<?>> candidates, String role) {
    if (candidates.size() != 1)
      throw new IllegalArgumentException("ambiguous/missing " + role + ": " +
                                         candidates.size());
    return candidates.get(0);
  }
  private static Field uniqueField(Class<?> owner, Class<?> type) {
    Field selected = null;
    for (Field field : owner.getDeclaredFields()) {
      if (!Modifier.isStatic(field.getModifiers()) && field.getType() == type) {
        if (selected != null)
          throw new IllegalArgumentException("ambiguous owner link");
        selected = field;
      }
    }
    if (selected == null)
      throw new IllegalArgumentException("missing owner link");
    return selected;
  }
  private static List<Class<?>> classes(Context context) throws Exception {
    List<Class<?>> values = new ArrayList<Class<?>>();
    DexFile dex = new DexFile(context.getPackageCodePath());
    try {
      Enumeration<String> names = dex.entries();
      while (names.hasMoreElements()) {
        String name = names.nextElement();
        if (name.startsWith("com.daudio.app.dipo."))
          values.add(Class.forName(name, false, context.getClassLoader()));
      }
    } finally {
      dex.close();
    }
    return values;
  }
  private static List<Entry> dipo(Context context) throws Exception {
    List<Class<?>> all = classes(context), binder = new ArrayList<Class<?>>(),
                   local = new ArrayList<Class<?>>(),
                   feature = new ArrayList<Class<?>>();
    Class<?> service =
        Class.forName("com.daudio.app.dipo.telechips.CarPlayService", false,
                      context.getClassLoader());
    for (Class<?> type : all) {
      if (type.isInterface() || Modifier.isAbstract(type.getModifiers()))
        continue;
      if (IIap2Listener.Stub.class.isAssignableFrom(type))
        binder.add(type);
      else if (IIap2Listener.class.isAssignableFrom(type))
        local.add(type);
      try {
        Method value = type.getDeclaredMethod("isSupportWirelessCarPlay");
        if (value.getReturnType() == Boolean.TYPE &&
            !Modifier.isStatic(value.getModifiers()))
          feature.add(type);
      } catch (NoSuchMethodException absent) { /* unrelated class */
      }
    }
    Class<?> binderType = unique(binder, "binder listener"),
             localType = unique(local, "local listener");
    Field binderLink = uniqueField(binderType, localType);
    // The local listener's synthetic outer owner also owns its
    // ServiceConnection.
    List<Class<?>> owners = new ArrayList<Class<?>>();
    for (Field field : localType.getDeclaredFields())
      if (field.isSynthetic() && !Modifier.isStatic(field.getModifiers()) &&
          field.getType().getName().startsWith("com.daudio.app.dipo."))
        owners.add(field.getType());
    Class<?> owner = unique(owners, "local listener owner");
    Field ownerLink = uniqueField(localType, owner);
    Method notifySetter = null;
    for (Method candidate : owner.getDeclaredMethods()) {
      Class<?>[] params = candidate.getParameterTypes();
      if (Modifier.isStatic(candidate.getModifiers()) &&
          candidate.isSynthetic() &&
          candidate.getReturnType() == Boolean.TYPE && params.length == 2 &&
          params[0] == owner && params[1] == Boolean.TYPE) {
        if (notifySetter != null)
          throw new IllegalArgumentException("ambiguous notification setter");
        notifySetter = candidate;
      }
    }
    if (notifySetter == null)
      throw new IllegalArgumentException("missing notification setter");
    binderLink.setAccessible(true);
    ownerLink.setAccessible(true);
    notifySetter.setAccessible(true);
    binderLocal = binderLink;
    localOwner = ownerLink;
    notifications = notifySetter;
    List<Class<?>> connections = new ArrayList<Class<?>>();
    for (Class<?> type : all)
      if (!type.isInterface() && !Modifier.isAbstract(type.getModifiers()) &&
          ServiceConnection.class.isAssignableFrom(type)) {
        for (Field field : type.getDeclaredFields())
          if (!Modifier.isStatic(field.getModifiers()) &&
              field.getType() == owner) {
            uniqueField(type, owner);
            connections.add(type);
            break;
          }
      }
    if (connections.isEmpty() || connections.size() > 8)
      throw new IllegalArgumentException(
          "missing/excess owner service connections");
    Class<?> wireless = unique(feature, "wireless capability");
    Class<?> dipoService =
        Class.forName("com.daudio.app.dipo.service.DipoService", false,
                      context.getClassLoader());
    List<Class<?>> bluetoothTypes = new ArrayList<Class<?>>();
    List<Method> detailMethods = new ArrayList<Method>();
    for (Class<?> type : all) {
      if (type.isInterface() || Modifier.isAbstract(type.getModifiers()))
        continue;
      if (BluetoothProfile.ServiceListener.class.isAssignableFrom(type)) {
        try {
          uniqueMethod(type, Void.TYPE, String.class);
          bluetoothTypes.add(type);
        } catch (IllegalArgumentException
                     unsupported) { /* not the saved-address manager */
        }
      }
      for (Method candidate : type.getDeclaredMethods())
        if (!Modifier.isStatic(candidate.getModifiers()) &&
            candidate.getReturnType() == Void.TYPE &&
            java.util.Arrays.equals(candidate.getParameterTypes(),
                                    new Class<?>[] {String.class, String.class,
                                                    String.class,
                                                    String.class}))
          detailMethods.add(candidate);
    }
    Class<?> bluetoothType =
        unique(bluetoothTypes, "Bluetooth address manager");
    if (detailMethods.size() != 1)
      throw new IllegalArgumentException("ambiguous session-details callback");
    Method details = detailMethods.get(0),
           identity = uniqueMethod(owner, String.class),
           saveAddress = uniqueMethod(bluetoothType, Void.TYPE, String.class);
    Field detailsLink = uniqueField(details.getDeclaringClass(), dipoService);
    if (!detailsLink.isSynthetic())
      throw new IllegalArgumentException("unreviewed session-details owner");
    Field ownerInService = uniqueField(dipoService, owner),
          bluetoothInService = uniqueField(dipoService, bluetoothType);
    detailsLink.setAccessible(true);
    ownerInService.setAccessible(true);
    bluetoothInService.setAccessible(true);
    detailsService = detailsLink;
    serviceOwner = ownerInService;
    serviceBluetooth = bluetoothInService;
    List<Entry> plan = new ArrayList<Entry>();
    plan.add(new Entry(method(service, "onSessionCreated", Void.TYPE),
                       "sessionCreated", Object.class, Integer.TYPE));
    plan.add(
        new Entry(method(service, "onSessionStarted", Void.TYPE, Integer.TYPE),
                  "sessionStarted", Object.class, Integer.TYPE, Integer.TYPE));
    plan.add(new Entry(
        method(service, "onSessionFinalized", Void.TYPE, Integer.TYPE),
        "sessionFinalized", Object.class, Integer.TYPE, Integer.TYPE));
    // V039 asks DiPO to disable the phone's Bluetooth link after wireless
    // CarPlay starts; the OEM handler marks the phone as CarPlay-owned in BTCM so
    // HFP/A2DP do not compete with CarPlay. Observe it and keep the OEM handling
    // (0.3.70-0.3.78 suppressed it: car BT and CarPlay stayed connected together).
    try {
      plan.add(new Entry(method(service, "onDisableBluetooth", Void.TYPE,
                                String.class),
                         "disableBluetooth", Object.class, String.class,
                         Integer.TYPE));
    } catch (NoSuchMethodException absent) { }
    plan.add(new Entry(method(service, "oniAPSendMessage", Void.TYPE,
                              byte[].class, Integer.TYPE),
                       "fromCarPlay", Object.class, Object.class, Integer.TYPE,
                       Integer.TYPE));
    plan.add(new Entry(
        method(binderType, "connected", Void.TYPE, Integer.TYPE, String.class),
        "binderConnected", Object.class, Integer.TYPE, Object.class,
        Integer.TYPE));
    plan.add(new Entry(
        method(binderType, "disconnected", Void.TYPE, Integer.TYPE),
        "binderDisconnected", Object.class, Integer.TYPE, Integer.TYPE));
    plan.add(new Entry(method(binderType, "notify", Void.TYPE, Integer.TYPE,
                              Integer.TYPE, Integer.TYPE, Iap2NotiMsg.class),
                       "binderNotify", Object.class, Integer.TYPE, Integer.TYPE,
                       Integer.TYPE, Object.class, Integer.TYPE));
    plan.add(new Entry(
        method(localType, "connected", Void.TYPE, Integer.TYPE, String.class),
        "localConnected", Object.class, Integer.TYPE, Object.class,
        Integer.TYPE));
    plan.add(new Entry(
        method(localType, "disconnected", Void.TYPE, Integer.TYPE),
        "localDisconnected", Object.class, Integer.TYPE, Integer.TYPE));
    for (Class<?> connection : connections)
      plan.add(new Entry(method(connection, "onServiceConnected", Void.TYPE,
                                ComponentName.class, IBinder.class),
                         "serviceConnected", Object.class, Object.class,
                         Object.class, Integer.TYPE));
    plan.add(
        new Entry(method(wireless, "isSupportWirelessCarPlay", Boolean.TYPE),
                  "wirelessSupport", Object.class, Integer.TYPE));
    // The reviewed V039 utility F(Context) checks this same capability before
    // reading the driver's split-screen preference. Limit the capability override
    // to that query; leave mU() and OEM wireless transport handling stock so
    // CarPlay stream dimensions match DiPO's 1280x720 split / 1920x720 full SurfaceView.
    try {
      plan.add(new Entry(method(wireless, "F", Boolean.TYPE, Context.class),
                         "splitScreen", Object.class, Object.class, Integer.TYPE));
    } catch (NoSuchMethodException absent) { }
    // Observe DipoService.fy() split-screen state and both Settings keys for
    // diagnostics while preserving the stock decision (on Kona stepofspec >= 35,
    // both PhoneProjection CarPlayFragment and DipoService.fy() use carplay_ss_osd).
    try {
      plan.add(new Entry(method(dipoService, "fy", Boolean.TYPE),
                         "splitScreenEnabled", Object.class, Integer.TYPE));
    } catch (NoSuchMethodException absent) { }
    // V039 DipoService's SplitListener.onChangeOnOff is empty. Observe the
    // actual panel event without replacing the driver's split preference.
    Field panelOwner = null;
    for (Class<?> type : all) {
      for (Class<?> contract : type.getInterfaces()) {
        if (!"com.hkmc.split.manager.SplitScreenManager$SplitListener".equals(contract.getName())) continue;
        if (panelOwner != null) throw new IllegalArgumentException("ambiguous split listener");
        panelOwner = uniqueField(type, dipoService);
        panelOwner.setAccessible(true);
        plan.add(new Entry(method(type, "onChangeOnOff", Void.TYPE, Boolean.TYPE),
                           "splitPanelChanged", Object.class, Boolean.TYPE, Integer.TYPE));
      }
    }
    splitListenerOwner = panelOwner;
    // All reviewed managed boundaries must exist before any is installed.
    // The native bridge separately validates every loaded ARM module and seam.
    if (owner.getName().equals("com.daudio.app.dipo.e.b")) {
      Class<?> config = owner.getDeclaredField("aj").getType();
      if (owner.getDeclaredField("al").getType() != service ||
          !method(config,"mW",CarPlayScreen.class).getDeclaringClass().equals(config))
        throw new IllegalArgumentException("unreviewed display configuration owner");
      List<Entry> display = new ArrayList<Entry>();
      display.add(new Entry(method(owner,"l",Boolean.TYPE),"displayCreate",Object.class,Integer.TYPE));
      display.add(new Entry(method(config,"mW",CarPlayScreen.class),"displayScreen",Object.class,Integer.TYPE));
      // screenProperties (pixels, physical) of the same managed Create; stock outside it.
      display.add(new Entry(method(config,"mU",Integer.TYPE),"displayPixelWidth",Object.class,Integer.TYPE));
      display.add(new Entry(method(config,"mX",Integer.TYPE),"displayPhysicalWidth",Object.class,Integer.TYPE));
      display.add(new Entry(method(service,"deleteCarPlay",CarPlayReturn.class),"displayDelete",Object.class,Integer.TYPE));
      display.add(new Entry(method(owner,"a",Void.TYPE,Float.TYPE,Float.TYPE,Boolean.TYPE),
          "displayTouch",Object.class,Float.TYPE,Float.TYPE,Boolean.TYPE,Integer.TYPE));
      plan.addAll(display);
    }
    try {
      Class<?> screen = Class.forName("com.daudio.app.dipo.ui.DipoActivity", false, context.getClassLoader());
      plan.add(new Entry(method(screen, "onResume", Void.TYPE), "displayResumed", Object.class, Integer.TYPE));
      plan.add(new Entry(method(screen, "onPause", Void.TYPE), "displayPaused", Object.class, Integer.TYPE));
    } catch (ClassNotFoundException absent) { }
    plan.add(new Entry(details, "sessionDetails", Object.class, Object.class,
                       Object.class, Object.class, Object.class, Integer.TYPE));
    plan.add(
        new Entry(identity, "reconnectIdentity", Object.class, Integer.TYPE));
    plan.add(new Entry(saveAddress, "saveAddress", Object.class, Object.class,
                       Integer.TYPE));
    // V039's async sender tests its int field against impossible int bounds,
    // leaving every packet length at zero. Preserve the OEM worker and native
    // call; repair only the validated packet-length setter before it starts.
    try {
      Class<?> sender = Class.forName(service.getName() + "$1iAPSendMessage",
                                     false, service.getClassLoader());
      if (!Thread.class.isAssignableFrom(sender))
        throw new IllegalArgumentException("unreviewed iAP2 sender");
      Field length = sender.getDeclaredField("len");
      Field bytes = sender.getDeclaredField("msg");
      if (length.getType() != Integer.TYPE || bytes.getType() != byte[].class ||
          Modifier.isStatic(length.getModifiers()) || Modifier.isStatic(bytes.getModifiers()))
        throw new IllegalArgumentException("unreviewed iAP2 sender fields");
      length.setAccessible(true);
      bytes.setAccessible(true);
      iapSendLength = length;
      iapSendBytes = bytes;
      plan.add(new Entry(method(sender, "setMsgDataLen", Void.TYPE, Integer.TYPE),
                         "iapSendLength", Object.class, Integer.TYPE, Integer.TYPE));
    } catch (ClassNotFoundException absent) { }
    // Observe the actual native audio/mode callbacks, then preserve OEM handling.
    // Older firmware without these callbacks retains the existing adapter plan.
    try {
      plan.add(new Entry(method(service, "onAudioStreamStart", Void.TYPE,
                                Integer.TYPE, Integer.TYPE, Integer.TYPE),
                         "audioStreamStart", Object.class, Integer.TYPE,
                         Integer.TYPE, Integer.TYPE, Integer.TYPE));
    } catch (NoSuchMethodException absent) { }
    try {
      plan.add(new Entry(method(service, "onAudioStreamStop", Void.TYPE,
                                Integer.TYPE),
                         "audioStreamStop", Object.class, Integer.TYPE,
                         Integer.TYPE));
    } catch (NoSuchMethodException absent) { }
    try {
      plan.add(new Entry(method(service, "onSetPropertyAudioType", Void.TYPE,
                                Integer.TYPE),
                         "setPropertyAudioType", Object.class, Integer.TYPE,
                         Integer.TYPE));
    } catch (NoSuchMethodException absent) { }
    // Native CarPlaySessionScreenTimeout leaves stock with a frozen screen (car 12/17 08:37:15).
    try {
      plan.add(new Entry(method(service, "onScreenTimeout", Void.TYPE),
                         "screenTimeout", Object.class, Integer.TYPE));
      plan.add(new Entry(method(service, "onScreenStarted", Void.TYPE),
                         "screenStarted", Object.class, Integer.TYPE));
    } catch (NoSuchMethodException absent) { }
    try {
      plan.add(new Entry(method(service, "onModeChanged", Void.TYPE,
                                Integer.TYPE, Integer.TYPE, Integer.TYPE,
                                Integer.TYPE, Integer.TYPE, Integer.TYPE),
                         "modeChanged", Object.class, Integer.TYPE, Integer.TYPE,
                         Integer.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE,
                         Integer.TYPE));
    } catch (NoSuchMethodException absent) { }
    return plan;
  }
  /**
   * Metadata-only dry run: no hook installation and no application class
   * initialization.
   */
  public static int validate(Context context) throws Exception {
    return dipo(context).size();
  }
  /**
   * Discover every target first, then install all or roll back in reverse
   * order.
   */
  public static synchronized boolean install(Context context) throws Throwable {
    ProjectionAdapters.Transaction attempt = beginInstall(context);
    if (attempt == null) return false;
    attempt.commit();
    return true;
  }

  private static void registerRestartReceiver(Context context) {
    if (restartReceiverRegistered || context == null) return;
    try {
      android.content.IntentFilter filter = new android.content.IntentFilter("kr.gen5w.dipo.RESTART_CARPLAY");
      context.registerReceiver(new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, android.content.Intent intent) {
          // Stock DipoService.H(true) is asynchronous (V039 :6616); return observed state via ordered result.
          final android.content.BroadcastReceiver.PendingResult pending = goAsync();
          new Thread(new Runnable() {
            public void run() {
              int result = 2;
              try { result = RelayBridge.requestCarPlayRestartAndWait(12000L); }
              finally { if (pending != null) { pending.setResultCode(result); pending.finish(); } }
            }
          }, "gen5w-cp-restart").start();
        }
      }, filter, "kr.gen5w.permission.HUD_INPUT", null);
      restartReceiverRegistered = true;
    } catch (RuntimeException ignored) {
    } catch (LinkageError ignored) {
    }
  }
  /**
   * Ends a wireless CarPlay session soon after the CarPlay phone itself leaves the
   * hotspot. Stock V039 WifiStateMachine broadcasts the station list without a
   * permission; the phone is identified from the stock CarPlay connection (port 7000).
   */
  private static void registerApPresence(Context context) {
    if (apPresenceRegistered || context == null) return;
    try {
      final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
      context.registerReceiver(new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, android.content.Intent intent) {
          if (intent == null) return;
          int num = intent.getIntExtra("station_num", -1);
          java.util.Map<String, String> list = stationList(intent);
          if (num < 0 && list == null) return;
          AP_PRESENCE.stations(list, num, android.os.SystemClock.elapsedRealtime());
          android.util.Log.i("Gen5wWireless", "path=dipo event=ap-stations num=" + num
              + " listed=" + (list == null ? -1 : list.size())
              + " wireless=" + kr.gen5w.dipo.RelayBridge.keepBluetoothForWireless());
          new Thread(new Runnable() {
            public void run() {
              try { Thread.sleep(kr.gen5w.net.ApPresence.CONFIRM_MS + 100L); } catch (InterruptedException e) { return; }
              evaluateApPresence();
            }
          }, "gen5w-ap-presence").start();
        }
      }, new android.content.IntentFilter("android.net.wifi.WIFI_AP_STATION_CONNECTED_CHANGED_ACTION"), null, main);
      apPresenceRegistered = true;
    } catch (RuntimeException ignored) {
    } catch (LinkageError ignored) {
    }
  }

  /** "connected devices" = ArrayList of stock android.net.wifi.ClientScanResult (hidden; read reflectively). */
  private static java.util.Map<String, String> stationList(android.content.Intent intent) {
    try {
      Object raw = intent.getClass().getMethod("getParcelableArrayListExtra", String.class).invoke(intent, "connected devices");
      if (!(raw instanceof java.util.List)) return null;
      java.util.Map<String, String> out = new java.util.HashMap<String, String>();
      for (Object o : (java.util.List<?>) raw) {
        if (o == null) continue;
        String mac = kr.gen5w.net.ApPresence.mac((String) o.getClass().getMethod("getHWAddr").invoke(o));
        if (mac == null) continue;
        out.put(mac, kr.gen5w.net.ApPresence.addrKey((String) o.getClass().getMethod("getIpAddr").invoke(o)));
      }
      return out;
    } catch (Exception e) {
      return null;
    } catch (LinkageError e) {
      return null;
    }
  }

  private static void evaluateApPresence() {
    try {
      if (!kr.gen5w.dipo.RelayBridge.keepBluetoothForWireless()) {
        AP_PRESENCE.sessionEnded();
        return;
      }
      java.util.Set<String> peers = kr.gen5w.net.ApPresence.carPlayPeers(readSmall("/proc/net/tcp"), readSmall("/proc/net/tcp6"));
      java.util.Map<String, String> neigh = kr.gen5w.net.ApPresence.neighbors(readSmall("/proc/net/arp"), null);
      boolean resolved = !peers.isEmpty() && neigh.keySet().containsAll(peers);
      if (!peers.isEmpty() && !resolved) neigh.putAll(kr.gen5w.net.ApPresence.neighbors(null, ipNeigh()));
      AP_PRESENCE.learn(peers, neigh);
      long now = android.os.SystemClock.elapsedRealtime();
      boolean act = AP_PRESENCE.shouldDisconnect(true, now);
      android.util.Log.i("Gen5wWireless", "path=dipo event=ap-phone peers=" + peers.size() + " " + AP_PRESENCE.describe() + " act=" + act);
      if (!act) return;
      AP_PRESENCE.acted();
      kr.gen5w.dipo.RelayBridge.disconnectWirelessPhoneGone();
    } catch (RuntimeException e) {
      android.util.Log.w("Gen5wWireless", "path=dipo event=ap-phone result=error " + e.getClass().getSimpleName());
    } catch (LinkageError ignored) {
    }
  }

  private static String readSmall(String path) {
    java.io.InputStream in = null;
    try {
      in = new java.io.FileInputStream(path);
      return readAll(in);
    } catch (java.io.IOException e) {
      return null;
    } finally {
      if (in != null) try { in.close(); } catch (java.io.IOException ignored) {}
    }
  }

  private static String ipNeigh() {
    Process p = null;
    try {
      p = Runtime.getRuntime().exec(new String[] {"/system/bin/ip", "neigh", "show"});
      p.getOutputStream().close();
      return readAll(p.getInputStream());
    } catch (java.io.IOException e) {
      return null;
    } finally {
      if (p != null) p.destroy();
    }
  }

  private static String readAll(java.io.InputStream in) throws java.io.IOException {
    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
    byte[] buf = new byte[4096];
    int n;
    while ((n = in.read(buf)) > 0 && out.size() < 262144) out.write(buf, 0, n);
    return new String(out.toByteArray(), "US-ASCII");
  }

  /** If DiPO restarted mid-session after an abrupt crash, cancel any orphaned host cp5 relay. */
  private static void notifyProcessStarted(Context context) {
    if (context == null) return;
    try {
      long sentAt = android.os.SystemClock.elapsedRealtime();
      context.sendBroadcast(new android.content.Intent("kr.gen5w.wireless.RELAY_HANDOVER_DISCONNECTED")
          .setPackage("kr.gen5w.wirelesshost")
          .putExtra("sent_at", sentAt)
          .putExtra("dipo_generation", 0L));
    } catch (RuntimeException ignored) {
    } catch (LinkageError ignored) {
    }
  }
  public static synchronized ProjectionAdapters.Transaction beginInstall(final Context context) throws Throwable {
    if (context == null)
      throw new NullPointerException("context");
    if (transaction != null && !transaction.isRolledBack()) {
      if (transaction.isCommitted()) return transaction;
      throw new ProjectionAdapters.RollbackFailure(
          new IllegalStateException("previous adapter transaction is unresolved"));
    }
    List<Entry> plan;
    String name = context.getPackageName();
    if ("com.daudio.app.dipo".equals(name))
      plan = dipo(context);
    else
      return null;
    transaction = new ProjectionAdapters.Transaction();
    try {
      for (Entry entry : plan)
        transaction.add(entry.target, entry.replacement);
      final int hookCount = plan.size();
      transaction.setOnCommit(new Runnable() {
        public void run() {
          registerRestartReceiver(context);
          registerApPresence(context);
          notifyProcessStarted(context);
          try {
            android.util.Log.i("Gen5wDisplay", "dipo.hooks count=" + hookCount +
                " trace=" + (kr.gen5w.diag.DebugTrace.enabled() ? 1 : 0));
          } catch (Throwable ignored) { }
        }
      });
      return transaction;
    } catch (Throwable failure) {
      try { transaction.rollback(); }
      catch (ProjectionAdapters.RollbackFailure rollback) {
        rollback.addSuppressed(failure);
        throw rollback;
      }
      throw failure;
    }
  }
  public static void sessionCreated(Object receiver, int handle)
      throws Throwable {
    kr.gen5w.diag.DebugTrace.event("cp.session.created");
    RelayBridge.sessionCreated((CarPlayService)receiver);
    Hook.original(handle, receiver, NONE);
  }
  public static void sessionStarted(Object receiver, int transport, int handle)
      throws Throwable {
    kr.gen5w.diag.DebugTrace.event("cp.session.started", transport);
    RelayBridge.sessionStarted((CarPlayService)receiver, transport);
    Hook.original(handle, receiver, new Object[] {transport});
    DipoAutoLaunch.started(receiver);
  }
  public static void sessionFinalized(Object receiver, int reason, int handle)
      throws Throwable {
    kr.gen5w.diag.DebugTrace.event("cp.session.finalized", reason);
    SCREEN_RECOVERY.finalized();
    LocationFeed.finalized();
    setMaskedMode(null);
    DipoAutoLaunch.finalized(receiver);
    long[] finalizeTicket = new long[1];
    Object dipoOwner = RelayBridge.finalizeWirelessSession((CarPlayService)receiver, finalizeTicket);
    Hook.original(handle, receiver, new Object[] {reason});
    if (dipoOwner instanceof IIap2Listener) {
      synchronized (RelayBridge.binderCallbackLock()) {
        if (RelayBridge.shouldDeliverFinalizeDisconnect(dipoOwner, finalizeTicket[0])) {
          try { ((IIap2Listener)dipoOwner).disconnected(1); }
          catch (RuntimeException failure) { kr.gen5w.diag.SafeDiagnostic.failure("dipo.finalize.disc", failure); }
        }
      }
    }
  }
  public static void fromCarPlay(Object receiver, Object bytes, int length,
                                 int handle) throws Throwable {
    if (!RelayBridge.fromCarPlay((CarPlayService)receiver, (byte[])bytes, length))
      Hook.original(handle, receiver, new Object[] {bytes, length});
  }
  public static void binderConnected(Object receiver, int component,
                                     Object name, int handle) throws Throwable {
    synchronized (RelayBridge.binderCallbackLock()) {
      String serial = (String)name;
      long[] ticket = new long[1];
      int mapped = RelayBridge.prepareListenerConnected(receiver, component, serial, ticket);
      if (mapped < 0) {
        kr.gen5w.diag.DebugTrace.event("dipo.iap2.conn", component, mapped,
                                       serial != null ? 1 : 0, 0);
        try {
          notifications.invoke(null, localOwner.get(binderLocal.get(receiver)),
                               true);
        } catch (java.lang.reflect.InvocationTargetException failure) {
          throw failure.getCause();
        }
        return;
      }
      boolean syntheticUsb = component != mapped && mapped == 1;
      Boolean previousSynthetic = RelayBridge.enterBinderConnected(syntheticUsb);
      Boolean previousDelivered = RelayBridge.beginLocalDeliveryTracking();
      boolean delivered = false;
      boolean consumed = false;
      try {
        Hook.original(handle, receiver, new Object[] {mapped, name});
        delivered = RelayBridge.consumeLocalDeliveryTracking(previousDelivered);
        consumed = true;
      } finally {
        if (!consumed) RelayBridge.consumeLocalDeliveryTracking(previousDelivered);
        RelayBridge.finishListenerConnected(receiver, mapped, ticket[0], delivered);
        RelayBridge.exitBinderConnected(previousSynthetic);
      }
      kr.gen5w.diag.DebugTrace.event("dipo.iap2.conn", component, mapped,
                                     serial != null ? 1 : 0, delivered ? 1 : 0);
    }
  }
  public static void binderDisconnected(Object receiver, int component,
                                        int handle) throws Throwable {
    synchronized (RelayBridge.binderCallbackLock()) {
      boolean ignored = RelayBridge.ignoreListenerDisconnect(component);
      int mapped = (!ignored && (component == 4 || component == 5) && RelayBridge.isConnectedOwner(receiver))
              ? 1 : component;
      kr.gen5w.diag.DebugTrace.event("dipo.iap2.disc", component, ignored ? 1 : 0);
      if (!ignored) {
        try {
          Hook.original(handle, receiver, new Object[] {mapped});
        } finally {
          RelayBridge.listenerDisconnected(receiver, component);
        }
      }
    }
  }
  public static void binderNotify(Object receiver, int what, int arg1, int arg2,
                                  Object message, int handle) throws Throwable {
    boolean dropped = RelayBridge.dropListenerNotify(what);
    if (!dropped) {
      if (LocationFeed.stopsFirst(what, message))
        Hook.original(handle, receiver, new Object[] {LocationFeed.STOP, 0, 0, null});
      Hook.original(handle, receiver, new Object[] {what, arg1, arg2, message});
    }
    LocationFeed.notified(receiver, what, dropped, message);
  }
  public static void localConnected(Object receiver, int component, Object name,
                                    int handle) throws Throwable {
    if (!RelayBridge.connected(component, (String)name)) {
      Hook.original(handle, receiver, new Object[] {component, name});
      RelayBridge.markLocalConnectedDelivered(component);
    }
  }
  public static void localDisconnected(Object receiver, int component,
                                       int handle) throws Throwable {
    if (!RelayBridge.localDisconnected(component))
      Hook.original(handle, receiver, new Object[] {component});
  }
  public static void serviceConnected(Object receiver, Object name,
                                      Object binder, int handle)
      throws Throwable {
    boolean iap2 = false;
    if (name != null && binder != null) {
      try {
        iap2 = "com.tcc.iap2.IIap2Service".equals(
            ((IBinder)binder).getInterfaceDescriptor());
      } catch (
          android.os.RemoteException unavailable) { /* preserve original path */
      } catch (RuntimeException unavailable) {      /* preserve original path */
      }
    }
    if (iap2)
      RelayBridge.bind(IIap2Service.Stub.asInterface((IBinder)binder));
    Hook.original(handle, receiver, new Object[] {name, binder});
  }
  public static void sessionDetails(Object receiver, Object address,
                                    Object name, Object transport, Object extra,
                                    int handle) throws Throwable {
    Object service = detailsService.get(receiver);
    Reconnect previous = reconnect.get();
    Reconnect current =
        new Reconnect(service == null ? null : serviceOwner.get(service),
                      service == null ? null : serviceBluetooth.get(service),
                      (String)address);
    reconnect.set(current);
    try {
      Hook.original(handle, receiver,
                    new Object[] {address, name, transport, extra});
    } finally {
      if (previous == null)
        reconnect.remove();
      else
        reconnect.set(previous);
    }
  }
  public static String reconnectIdentity(Object receiver, int handle)
      throws Throwable {
    String original = (String)Hook.original(handle, receiver, NONE);
    Reconnect scope = reconnect.get();
    if (scope == null || scope.owner != receiver)
      return original;
    String selected = RelayBridge.reconnectAddress(original, scope.session);
    scope.missing = selected == null;
    return selected == null ? "" : selected;
  }
  public static void saveAddress(Object receiver, Object address, int handle)
      throws Throwable {
    Reconnect scope = reconnect.get();
    if (scope != null && scope.bluetooth == receiver && scope.missing &&
        "".equals(address))
      return;
    Hook.original(handle, receiver, new Object[] {address});
  }
  public static boolean wirelessSupport(Object receiver, int handle) {
    return Boolean.TRUE.equals(splitQuery.get());
  }
  public static boolean splitScreen(Object receiver, Object context, int handle)
      throws Throwable {
    Boolean previous = splitQuery.get();
    splitQuery.set(Boolean.TRUE);
    boolean result = false;
    try {
      result = ((Boolean)Hook.original(handle, receiver, new Object[] {context})).booleanValue();
      return result;
    } finally {
      kr.gen5w.diag.DebugTrace.event("cp.split.query", context != null ? 1 : 0,
                                     result ? 1 : 0);
      if (previous == null) splitQuery.remove(); else splitQuery.set(previous);
    }
  }
  private static int readSplitSetting(android.content.ContentResolver resolver, String key) {
    try {
      return android.provider.Settings.System.getInt(resolver, key, -1);
    } catch (Throwable unavailable) {
      return -2;
    }
  }
  public static boolean splitScreenEnabled(Object receiver, int handle)
      throws Throwable {
    boolean stock = ((Boolean)Hook.original(handle, receiver, NONE)).booleanValue();
    int userType = -1;
    int cpVal = -2;
    int ppVal = -2;
    if (receiver instanceof Context) {
      try {
        userType = 0;
        for (Field f : receiver.getClass().getDeclaredFields()) {
          if (!Modifier.isStatic(f.getModifiers()) &&
              "com.hkmc.userprofile.UserProfileManager".equals(f.getType().getName())) {
            f.setAccessible(true);
            Object mgr = f.get(receiver);
            if (mgr != null) {
              Object val = mgr.getClass().getMethod("getUserType").invoke(mgr);
              if (val instanceof Number) userType = ((Number)val).intValue();
            }
            break;
          }
        }
        android.content.ContentResolver resolver = ((Context)receiver).getContentResolver();
        if (resolver != null) {
          String cpKey = userType == 1 ? "carplay_ss_osd_dr1"
              : userType == 2 ? "carplay_ss_osd_dr2" : "carplay_ss_osd";
          String ppKey = userType == 1 ? "phoneprojection_setting_use_split_screen_dr1"
              : userType == 2 ? "phoneprojection_setting_use_split_screen_dr2"
              : "phoneprojection_setting_use_split_screen";
          cpVal = readSplitSetting(resolver, cpKey);
          ppVal = readSplitSetting(resolver, ppKey);
        }
      } catch (Throwable unavailable) {
        userType = -2;
      }
    }
    kr.gen5w.diag.DebugTrace.event("cp.split.state", stock ? 1 : 0, userType, cpVal, ppVal);
    return stock;
  }
  public static void splitPanelChanged(Object receiver, boolean on, int handle) throws Throwable {
    Hook.original(handle, receiver, new Object[] {on});
    DipoDisplayBindings.panelChanged(on ? 1 : 0);
    try { DipoDisplayProbe.changed(splitListenerOwner.get(receiver), on ? 1 : 0); }
    catch (Exception unavailable) { kr.gen5w.diag.DebugTrace.event("cp.display.unavailable", 2); }
  }
  public static void displayResumed(Object receiver, int handle) throws Throwable {
    Hook.original(handle, receiver, NONE);
    screenResumed = true;
    DipoAutoLaunch.resumed();
    DipoDisplayBindings.resumed(receiver);
    try { DipoDisplayProbe.resumed(receiver); }
    catch (RuntimeException unavailable) { kr.gen5w.diag.DebugTrace.event("cp.display.unavailable", 3); }
  }
  public static void displayPaused(Object receiver, int handle) throws Throwable {
    screenResumed = false;
    if (SCREEN_RECOVERY.paused(android.os.SystemClock.elapsedRealtime())) releaseScreen("paused");
    DipoDisplayBindings.paused(receiver);
    DipoDisplayProbe.paused(receiver);
    Hook.original(handle, receiver, NONE);
  }
  public static void iapSendLength(Object receiver, int length, int handle)
      throws Throwable {
    synchronized (receiver) {
      byte[] bytes = (byte[])iapSendBytes.get(receiver);
      if (bytes == null || length < 0 || length > bytes.length)
        throw new IllegalArgumentException("invalid iAP2 packet length");
      iapSendLength.setInt(receiver, length);
    }
  }
  public static boolean displayCreate(Object receiver,int handle) throws Throwable {
    return DipoDisplayBindings.create(receiver,handle);
  }
  public static CarPlayScreen displayScreen(Object receiver,int handle) throws Throwable {
    return (CarPlayScreen)DipoDisplayBindings.screen(receiver,Hook.original(handle,receiver,NONE));
  }
  public static int displayPixelWidth(Object receiver,int handle) throws Throwable {
    return DipoDisplayBindings.width(receiver,((Number)Hook.original(handle,receiver,NONE)).intValue());
  }
  public static int displayPhysicalWidth(Object receiver,int handle) throws Throwable {
    return DipoDisplayBindings.physicalWidth(receiver,((Number)Hook.original(handle,receiver,NONE)).intValue());
  }
  public static CarPlayReturn displayDelete(Object receiver,int handle) throws Throwable {
    return (CarPlayReturn)DipoDisplayBindings.delete(receiver,handle);
  }
  public static void displayTouch(Object receiver,float x,float y,boolean press,int handle) throws Throwable {
    if (!DipoDisplayBindings.touch(receiver,x,y,press))
      Hook.original(handle,receiver,new Object[]{x,y,press});
  }
  public static void audioStreamStart(Object receiver, int stream, int role,
                                      int rate, int handle) throws Throwable {
    kr.gen5w.diag.DebugTrace.event("cp.audio.start", stream, role, rate);
    Hook.original(handle, receiver, new Object[] {stream, role, rate});
  }
  public static void audioStreamStop(Object receiver, int stream, int handle)
      throws Throwable {
    kr.gen5w.diag.DebugTrace.event("cp.audio.stop", stream);
    Hook.original(handle, receiver, new Object[] {stream});
  }
  public static void setPropertyAudioType(Object receiver, int role, int handle)
      throws Throwable {
    kr.gen5w.diag.DebugTrace.event("cp.audio.type", role);
    Hook.original(handle, receiver, new Object[] {role});
  }
  public static void modeChanged(Object receiver, int screen, int audio,
                                 int speech, int phone, int tbt, int speechMode,
                                 int handle) throws Throwable {
    kr.gen5w.diag.DebugTrace.event("cp.mode.changed", screen, audio, speech, phone, tbt, speechMode);
    // Stock sends DipoActivity to the back when the car owns the screen; our short borrow must not.
    boolean mask = screen == 2 && SCREEN_RECOVERY.held();
    setMaskedMode(mask ? new MaskedMode(receiver, new Object[] {screen, audio, speech, phone, tbt, speechMode}, handle) : null);
    Hook.original(handle, receiver, new Object[] {mask ? 1 : screen, audio, speech, phone, tbt, speechMode});
  }

  private static final ScreenRecoveryPolicy SCREEN_RECOVERY = new ScreenRecoveryPolicy();
  private static final String SCREEN_BORROW_ID = "gen5w-recover";
  private static volatile boolean screenResumed;
  private static android.os.Handler screenHandler;
  private static boolean screenTicking;
  private static CarPlayService screenService;
  private static MaskedMode maskedMode;

  /** The mode event stock saw as "phone owns the screen" while our borrow was active. */
  private static final class MaskedMode {
    final Object receiver; final Object[] mode; final int handle;
    MaskedMode(Object receiver, Object[] mode, int handle) {
      this.receiver = receiver; this.mode = mode; this.handle = handle;
    }
  }

  private static synchronized void setMaskedMode(MaskedMode value) { maskedMode = value; }
  private static synchronized MaskedMode takeMaskedMode() {
    MaskedMode value = maskedMode;
    maskedMode = null;
    return value;
  }

  /** Teardown counter of the native hooks; -1 when they are not active in this process. */
  private static int screenTeardowns() {
    try {
      return ((Integer) Class.forName("kr.gen5w.portable.DisplayNative").getMethod("screenTeardowns").invoke(null)).intValue();
    } catch (Throwable unavailable) { return -1; }
  }

  private static void screenLog(String line) {
    try { android.util.Log.i("Gen5wDisplay", line); } catch (Throwable ignored) { }
  }

  public static void screenTimeout(Object receiver, int handle) throws Throwable {
    Hook.original(handle, receiver, NONE);
    try {
      screenLog("screen.timeout resumed=" + (screenResumed ? 1 : 0));
      kr.gen5w.diag.DebugTrace.event("cp.screen.timeout", screenResumed ? 1 : 0);
      synchronized (DipoAdapters.class) { screenService = (CarPlayService)receiver; }
      SCREEN_RECOVERY.timeout(android.os.SystemClock.elapsedRealtime(), screenTeardowns());
      scheduleScreenRecovery(ScreenRecoveryPolicy.FIRST_DELAY_MS);
    } catch (Throwable unavailable) {
      screenLog("screen.recover unavailable " + unavailable.getClass().getSimpleName());
    }
  }

  public static void screenStarted(Object receiver, int handle) throws Throwable {
    boolean waiting = SCREEN_RECOVERY.pending();
    int attempts = SCREEN_RECOVERY.attempts();
    if (SCREEN_RECOVERY.started()) releaseScreen("started");
    if (waiting) {
      screenLog("screen.recovered attempts=" + attempts + " ms=" + SCREEN_RECOVERY.sinceTimeout(android.os.SystemClock.elapsedRealtime()) + " resumed=" + (screenResumed ? 1 : 0));
      kr.gen5w.diag.DebugTrace.event("cp.screen.recovered", attempts);
    }
    Hook.original(handle, receiver, NONE);
  }

  private static void releaseScreen(String reason) {
    CarPlayService carPlay;
    synchronized (DipoAdapters.class) { carPlay = screenService; }
    try {
      screenLog("screen.recover unborrow " + reason);
      if (carPlay != null) carPlay.changeModeUnborrowScreen(SCREEN_BORROW_ID);
    } catch (Throwable failed) {
      screenLog("screen.recover failed " + failed.getClass().getSimpleName());
    }
  }

  private static synchronized void scheduleScreenRecovery(long delayMs) {
    if (screenTicking) return;
    if (screenHandler == null) screenHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    screenTicking = screenHandler.postDelayed(new Runnable() {
      public void run() {
        synchronized (DipoAdapters.class) { screenTicking = false; }
        try { screenRecoveryTick(); }
        catch (Throwable failed) { screenLog("screen.recover failed " + failed.getClass().getSimpleName()); }
        if (SCREEN_RECOVERY.pending()) scheduleScreenRecovery(ScreenRecoveryPolicy.TICK_MS);
      }
    }, delayMs);
  }

  private static void screenRecoveryTick() throws Throwable {
    long now = android.os.SystemClock.elapsedRealtime();
    if (SCREEN_RECOVERY.pending() && SCREEN_RECOVERY.settled(now)) {
      // Our borrow is gone but the car still owns the screen: stock must learn the real mode.
      MaskedMode masked = takeMaskedMode();
      if (masked != null) {
        SCREEN_RECOVERY.yieldScreen();
        screenLog("screen.recover yield");
        Hook.original(masked.handle, masked.receiver, masked.mode);
        return;
      }
    }
    int teardowns = screenTeardowns();
    int action = SCREEN_RECOVERY.tick(now, screenResumed, teardowns);
    if (action == ScreenRecoveryPolicy.BORROW) {
      CarPlayService carPlay;
      synchronized (DipoAdapters.class) { carPlay = screenService; }
      screenLog("screen.recover borrow attempt=" + SCREEN_RECOVERY.attempts() + " ms=" + SCREEN_RECOVERY.sinceTimeout(now) + " teardowns=" + teardowns);
      carPlay.changeModeBorrowScreen(CarPlayTransferPriority.UserInitiated, CarPlayConstraint.Never, SCREEN_BORROW_ID);
    } else if (action == ScreenRecoveryPolicy.UNBORROW) {
      releaseScreen("attempt=" + SCREEN_RECOVERY.attempts() + " ms=" + SCREEN_RECOVERY.sinceTimeout(now) + " teardowns=" + teardowns);
    } else if (action == ScreenRecoveryPolicy.GIVE_UP) {
      screenLog("screen.recover gave-up attempts=" + SCREEN_RECOVERY.attempts());
    }
  }

  public static void disableBluetooth(Object receiver, String reason,
                                      int handle) throws Throwable {
    kr.gen5w.diag.DebugTrace.event("cp.bluetooth.disable", RelayBridge.keepBluetoothForWireless() ? 1 : 0);
    Hook.original(handle, receiver, new Object[] {reason});
  }
}
