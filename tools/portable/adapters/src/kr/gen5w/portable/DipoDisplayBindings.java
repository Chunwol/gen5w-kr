package kr.gen5w.portable;

import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;
import java.io.File;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import kr.gen5w.diag.DebugTrace;

/** V039 lifecycle binding. Reflection is confined to reviewed OEM/UI seams;
 * the coordinator and JNI own geometry/identity, not reflected private flags.
 */
public final class DipoDisplayBindings {
  private static final Object LOCK = new Object();
  private static final Object[] NONE = new Object[0];
  private static final ThreadLocal<CreateScope> createScope = new ThreadLocal<CreateScope>();
  private static boolean installed, active, unsafe;
  private static long activityGeneration;
  private static long lifecycleGeneration;
  private static long createInFlightTicket = -1L, deleteInFlightTicket = -1L;
  private static WeakReference<Object> visibleScreen = new WeakReference<Object>(null);
  private static Object nativeService;
  private static Handler worker;
  private static WeakReference<UiSession> current = new WeakReference<UiSession>(null);
  private DipoDisplayBindings() {}
  private static void logInfo(String message) {
    try {
      platform("android.util.Log").getMethod("i", String.class, String.class)
          .invoke(null, "Gen5wDisplay", message);
    } catch (Throwable ignored) { }
  }
  private static final class CreateScope {
    final Object config;
    final int stockWidth;
    int reads;
    int widthReads;
    CreateScope(Object config,int stockWidth) {
      this.config = config;
      this.stockWidth = stockWidth;
    }
  }
  private static Field field(Object owner,String name) throws Exception {
    for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
      try { Field f = type.getDeclaredField(name); f.setAccessible(true); return f; }
      catch (NoSuchFieldException absent) { }
    }
    throw new NoSuchFieldException(name);
  }
  private static Object call(Object owner,String name,Class<?>[] types,Object... args) throws Exception {
    for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) {
      try {
        Method method = type.getDeclaredMethod(name,types); method.setAccessible(true);
        return method.invoke(owner,args);
      } catch (NoSuchMethodException inherited) { }
    }
    throw new NoSuchMethodException(name);
  }
  private static Object call(Object owner,String name) throws Exception {
    return call(owner,name,new Class<?>[0]);
  }
  private static Object nativeCall(String name,Class<?>[] types,Object... args) throws Exception {
    Class<?> type = Class.forName("kr.gen5w.portable.DisplayNative",false,DipoDisplayBindings.class.getClassLoader());
    return type.getMethod(name,types).invoke(null,args);
  }
  private static Object nativeCall(String name) throws Exception { return nativeCall(name,new Class<?>[0]); }
  private static String enumName(Object value) {
    return value instanceof Enum<?> ? ((Enum<?>)value).name() : String.valueOf(value);
  }
  private static boolean supported(Object screen) {
    String name = enumName(screen);
    return name.equals("VideoStream_1280x720_30fps") || name.equals("VideoStream_1280x720_60fps") ||
        name.equals("VideoStream_1920x720_30fps") || name.equals("VideoStream_1920x720_60fps");
  }
  /** Root-owned marker directory; non-final only so host tests can point it at a fixture. */
  private static File controlDirectory = new File("/data/nemesis");
  static boolean enabled(File directory) {
    return !new File(directory, "gen5wkr.ui-cp-display-off").exists() &&
        !new File(directory, "gen5w-hooks-off").exists();
  }
  /** Opt-in marker: restore the 0.3.117-0.3.124 stock passthrough for an OEM 1280
   * split stream. One bounded stat; an absent, unreadable or failing marker means the
   * default managed (dynamic) path, never passthrough.
   */
  static boolean stockSplit(File directory) {
    try { return new File(directory, "gen5wkr.ui-cp-split-stock").exists(); }
    catch (RuntimeException unreadable) { return false; }
  }
  public static boolean create(Object owner,int handle) throws Throwable {
    long ticket;
    int width = 0,height = 0;
    CreateScope scope;
    // An OEM 1280 split stream takes the managed path by default (starts in area 1 on a
    // 1920 coded stream, so closing the panel can maximise). Only the opt-in marker
    // keeps the stock passthrough, which must not enter the native negotiation path.
    // Do this observation before taking LOCK so OEM create can re-enter lifecycle code.
    boolean splitPassthrough = false;
    int splitWidth = 0;
    try {
      Object config = field(owner,"aj").get(owner);
      if (config != null && ((Number)call(config,"mU")).intValue() == 1280
          && supported(call(config,"mW")) && stockSplit(controlDirectory)) {
        splitPassthrough = true; splitWidth = 1280;
      }
    } catch (Exception ignored) { }
    if (splitPassthrough) {
      synchronized (LOCK) {
        DebugTrace.event("cp.display.mode", 0, splitWidth, installed ? 1 : 0, 0);
        if (unsafe || createScope.get() != null) return false;
        if (installed) {
          UiSession old = current.get();
          if (old != null) { old.close(); current.clear(); }
          active = false;
          int legacy;
          try { legacy = ((Number)nativeCall("prepareLegacy")).intValue(); }
          catch (Exception failure) {
            unsafe = true;
            logInfo("create split legacy=-3");
            DebugTrace.event("cp.display.prepare",-3);
            return false;
          }
          if (legacy < 0) {
            unsafe = true;
            logInfo("create split legacy=" + legacy);
            DebugTrace.event("cp.display.prepare",legacy);
            return false;
          }
        }
      }
      logInfo("create split passthrough w=1280");
      return (Boolean)Hook.original(handle, owner, NONE);
    }
    boolean passthrough = false;
    Object service = null, config = null;
    scope = null;
    ticket = -1L;
    synchronized (LOCK) {
      if (unsafe || createScope.get() != null) return false;
      if (!installed && !enabled(controlDirectory)) {
        logInfo("create dec=3 off=1");
        DebugTrace.event("cp.display.skip", 3);
        passthrough = true;
      } else {
        int decision = 0;
        try {
          service = field(owner,"al").get(owner); config = field(owner,"aj").get(owner);
          if (service == null || config == null) decision = 1;
          // Duplicate create already handled by the OEM; do not reset a live session.
          else if (field(service,"created").getBoolean(service)) decision = 1;
          else {
            width = ((Number)call(config,"mU")).intValue(); height = ((Number)call(config,"mV")).intValue();
            if ((width != 1280 && width != 1920) || height != 720 || !supported(call(config,"mW"))) decision = 2;
          }
        } catch (Exception unknown) {
          DebugTrace.event("cp.display.prepare",-2);
          if (installed) return false;
          passthrough = true;
        }
        // Never invoke OEM code inside the inspection catch: an exception from
        // the original must propagate once, not be mistaken for failed inspection.
        if (!passthrough) {
          if (decision == 1) {
            logInfo("create dec=1 w=" + width + " h=" + height);
            DebugTrace.event("cp.display.skip", 1, width, height);
            passthrough = true;
          } else if (decision == 2) {
            logInfo("create dec=2 w=" + width + " h=" + height);
            DebugTrace.event("cp.display.skip", 2, width, height);
            if (installed) return false;
            passthrough = true;
          } else {
            int status;
            logInfo("create mode=dynamic w=" + width + " installed=" + (installed ? 1 : 0));
            DebugTrace.event("cp.display.mode", 1, width, installed ? 1 : 0, 0);
            try { status = ((Number)nativeCall("prepare",new Class<?>[]{Integer.TYPE},width == 1280 ? 1 : 0)).intValue(); }
            catch (Exception failure) {
              unsafe = true;
              logInfo("create dec=0 w=" + width + " h=" + height + " prep=-3 reason=0");
              DebugTrace.event("cp.display.prepare",-3);
              return false;
            }
            if (status < 0) {
              unsafe = true;
              logInfo("create dec=0 w=" + width + " h=" + height + " prep=-1 reason=0");
              DebugTrace.event("cp.display.prepare",-1);
              return false;
            }
            if (status == 0) {
              int reason = 0;
              try { reason = ((Number)nativeCall("lastPrepareReason")).intValue(); } catch (Exception ignored) { }
              logInfo("create dec=0 w=" + width + " h=" + height + " prep=0 reason=" + reason);
              DebugTrace.event("cp.display.prepare", 0, reason, width);
              if (installed) return false;
              passthrough = true;
            }
          }
        }
      }
      if (!passthrough) {
        installed = active = true;
        nativeService = service;
        scope = new CreateScope(config,width); createScope.set(scope);
        ticket = ++lifecycleGeneration; createInFlightTicket = ticket;
      }
    }
    if (passthrough) return (Boolean)Hook.original(handle, owner, NONE);
    boolean result = false;
    try {
      result = (Boolean)Hook.original(handle,owner,NONE);
      if (result) scheduleScene();
      return result;
    }
    finally {
      createScope.remove();
      restoreSplitWidth(owner,scope);
      synchronized (LOCK) {
        if (createInFlightTicket == ticket) createInFlightTicket = -1L;
        logInfo("create ok=" + (result ? 1 : 0) + " w=" + width + " h=" + height + " reads=" + scope.reads);
        if (scope.reads != 2) { unsafe = true; DebugTrace.event("cp.display.enum",scope.reads); }
      }
    }
  }
  /* V039 createCarPlay passes screenProperties (ay=mU(), mV(), mX(), na()) next to the
   * stream enum. libCarPlay builds the displays widthPhysical/heightPhysical and the HID
   * single-touch logical range from screenProperties. With the panel open the OEM gives
   * 1280 px / 163 mm (getLCDPhysicalSize "SS On") while screen() promotes the stream to
   * 1920: vehicle 2026-12-16 logged stream 1920x720 with screenProperties 1280x720 163x92 mm,
   * the iPhone drew its dock at the bottom and touches did not line up. A managed 1280
   * create therefore announces the full panel the 1920 stream covers: 1920 px (first
   * width read = the ay assignment) and the OEM's own split-off width mY(). */
  public static int width(Object config,int stock) {
    CreateScope scope = createScope.get();
    if (scope == null || scope.config != config || scope.stockWidth != 1280 || stock != 1280 ||
        scope.widthReads++ != 0) return stock;
    logInfo("screen width=1920 stock=" + stock);
    return 1920;
  }
  public static int physicalWidth(Object config,int stock) {
    CreateScope scope = createScope.get();
    if (scope == null || scope.config != config || scope.stockWidth != 1280) return stock;
    int full;
    try { full = ((Number)call(config,"mY")).intValue(); }
    catch (Exception unavailable) { full = -1; }
    // getLCDPhysicalSize: the split width is floor(full*0.67); accept only a wider panel.
    if (full <= stock || full > 400) { logInfo("screen physical unavailable full=" + full + " stock=" + stock); return stock; }
    logInfo("screen physical=" + full + " stock=" + stock);
    return full;
  }
  /* ay also answers DipoService.fw() (isCPResolutionFullScreenMode) for OEM layout.
   * Restore the split value once Create has consumed it. */
  private static void restoreSplitWidth(Object owner,CreateScope scope) {
    if (scope == null || scope.stockWidth != 1280 || scope.widthReads == 0) return;
    try {
      Field ay = field(owner,"ay");
      if (ay.getType() == Integer.TYPE && ay.getInt(owner) == 1920) ay.setInt(owner,1280);
    } catch (Exception absent) { logInfo("screen width restore failed"); }
  }
  @SuppressWarnings({"unchecked","rawtypes"})
  public static Object screen(Object config,Object stock) {
    CreateScope scope = createScope.get();
    if (scope == null || scope.config != config || scope.reads++ != 0 || !supported(stock)) return stock;
    // A create scope exists only for a managed (dynamic) create, so a 1280 request is
    // promoted to the 1920 coded stream like a 1920 one; the opt-in stock-split marker
    // never opens a scope and therefore keeps the stock enum.
    logInfo("screen mode=dynamic w=" + scope.stockWidth + " stock=" + enumName(stock));
    DebugTrace.event("cp.display.mode", 1, scope.stockWidth, installed ? 1 : 0, 1);
    return Enum.valueOf((Class)stock.getClass(),enumName(stock).endsWith("30fps") ?
        "VideoStream_1920x720_30fps" : "VideoStream_1920x720_60fps");
  }
  public static Object delete(Object service,int handle) throws Throwable {
    long ticket = -1L;
    UiSession ui;
    boolean passthrough = false;
    synchronized (LOCK) {
      if (!installed || nativeService != service) {
        passthrough = true;
      } else {
        ui = current.get();
        if (ui != null) ui.coordinator.pause();
        ticket = ++lifecycleGeneration; deleteInFlightTicket = ticket;
      }
    }
    if (passthrough) return Hook.original(handle,service,NONE);
    boolean canDelete;
    try { canDelete = Boolean.TRUE.equals(nativeCall("beforeDelete")); }
    catch (Throwable failure) {
      synchronized (LOCK) { if (deleteInFlightTicket == ticket) deleteInFlightTicket = -1L; }
      throw failure;
    }
    if (!canDelete) {
      synchronized (LOCK) { if (deleteInFlightTicket == ticket) deleteInFlightTicket = -1L; }
      logInfo("delete before=0 res=NOT_READY");
      return errorReturn(service);
    }
    Object result;
    try {
      result = Hook.original(handle,service,NONE);
    } finally {
      synchronized (LOCK) {
        if (deleteInFlightTicket == ticket) deleteInFlightTicket = -1L;
      }
    }
    String resName = enumName(result);
    synchronized (LOCK) {
      if (lifecycleGeneration == ticket && resName.equals("OK")) {
        active = false;
        // Stock delete already returned OK; a native cleanup failure must not replace that result.
        try { nativeCall("afterDelete"); }
        catch (Exception failure) { unsafe = true; DebugTrace.event("cp.display.prepare",-4); }
      }
    }
    logInfo("delete before=1 res=" + resName);
    return result;
  }
  private static Object errorReturn(Object service) throws Exception {
    Class<?> type = service.getClass().getMethod("deleteCarPlay").getReturnType();
    return type.getField("NOT_READY").get(null);
  }
  /** true means consumed, even when a transition intentionally drops a press. */
  public static boolean touch(Object owner,float x,float y,boolean press) {
    synchronized (LOCK) {
      if (!active) return false;
      try { if (field(owner,"al").get(owner) != nativeService) return false; }
      catch (Exception absent) {
        DebugTrace.event("cp.display.touch.fallback", 1);
        return false;
      }
      UiSession ui = current.get();
      if (ui == null || ui.closed || !ui.coordinator.isDynamicManaged()) {
        if (ui == null || ui.closed) return false;
        ui.coordinator.cancel();
        return ui.coordinator.blocksStockTouch();
      }
      if (press && (ui.blockedGesture || ui.gestureEpoch != ui.coordinator.inputEpoch())) {
        ui.blockedGesture = true; ui.coordinator.cancel();
      } else if (!ui.coordinator.touch(x,y,press) && press) ui.blockedGesture = true;
      return true;
    }
  }
  private static final DipoDisplayCoordinator.NativePort NATIVE = new DipoDisplayCoordinator.NativePort() {
    public long[] snapshot() { try { return (long[])nativeCall("snapshot"); } catch (Exception e) { return null; } }
    public boolean desire(int area) { try { return Boolean.TRUE.equals(nativeCall("desire",new Class<?>[]{Integer.TYPE},area)); } catch (Exception e) { return false; } }
    public boolean layout(long[] s,int w,int h) { try { return Boolean.TRUE.equals(nativeCall("layout",new Class<?>[]{long[].class,Integer.TYPE,Integer.TYPE},s,w,h)); } catch (Exception e) { return false; } }
    public boolean input(Object svc,long g,long serial,float x,float y,boolean press) {
      try { return Boolean.TRUE.equals(nativeCall("input",new Class<?>[]{Object.class,Long.TYPE,Long.TYPE,Float.TYPE,Float.TYPE,Boolean.TYPE},svc,g,serial,x,y,press)); }
      catch (Exception e) { return false; }
    }
    public boolean surface(Object surface,long epoch) {
      try { return Boolean.TRUE.equals(nativeCall("bindSurface",new Class<?>[]{Object.class,Long.TYPE},surface,epoch)); }
      catch (Exception e) { return false; }
    }
    public int poll() { try { return ((Number)nativeCall("poll")).intValue(); } catch (Exception e) { return -1; } }
  };
  private static Class<?> platform(String name) throws ClassNotFoundException {
    return Class.forName(name,false,DipoDisplayBindings.class.getClassLoader());
  }
  private static Handler worker() throws Exception {
    if (worker == null) {
      Object thread = platform("android.os.HandlerThread").getConstructor(String.class,Integer.TYPE)
          .newInstance("Gen5wDisplay",10);
      call(thread,"start");
      worker = (Handler)Handler.class.getConstructor(platform("android.os.Looper")).newInstance(call(thread,"getLooper"));
    }
    return worker;
  }
  private static void scheduleScene() {
    final Object screen = visibleScreen.get(),service = nativeService;
    final long ticket = activityGeneration;
    if (!(screen instanceof Context)) return;
    new Handler(((Context)screen).getMainLooper()).postDelayed(new Runnable() { public void run() {
      synchronized (LOCK) {
        if (unsafe || nativeService != service || visibleScreen.get() != screen || activityGeneration != ticket) return;
        try { if (active) resumed(screen); }
        catch (Exception failed) { unsafe = true; DebugTrace.event("cp.display.scene",-1); }
      }
    }},0);
  }
  public static void resumed(Object screen) {
    synchronized (LOCK) {
      activityGeneration++;
      visibleScreen = new WeakReference<Object>(screen);
      logInfo("ui.resumed active=" + (active ? 1 : 0) + " unsafe=" + (unsafe ? 1 : 0));
      observe(1);
      if (unsafe || !active) return;
      UiSession ui = null;
      try {
        UiSession old = current.get();
        if (old != null) old.close();
        ui = new UiSession(screen); current = new WeakReference<UiSession>(ui);
        ui.open();
      } catch (Exception failure) {
        if (ui != null) { ui.failed(); ui.close(); }
        current.clear(); DebugTrace.event("cp.display.bind",-1);
      }
    }
  }
  public static void paused(Object screen) {
    synchronized (LOCK) {
      activityGeneration++;
      if (visibleScreen.get() == screen) visibleScreen.clear();
      UiSession ui = current.get();
      if (ui != null && ui.screen.get() == screen) {
        logInfo("ui.paused");
        ui.close(); current.clear();
      }
    }
  }
  private static void observe(int boundary) {
    if (!DebugTrace.enabled()) return;
    long[] s = active ? NATIVE.snapshot() : null;
    DebugTrace.event("cp.display.state",boundary,active ? 1 : 0,unsafe ? 1 : 0,
        s == null ? -1 : s[0],s == null ? -1 : s[2],s == null ? -1 : s[5],
        s == null ? -1 : s[3],s == null ? -1 : s[4]);
  }
  public static void changed() { panelChanged(-1); }

  public static void panelChanged(int panel) {
    synchronized (LOCK) {
      observe(2);
      final UiSession ui = current.get();
      if (ui != null) ui.main.postDelayed(new Runnable() { public void run() {
        synchronized (LOCK) { if (!ui.closed && current.get() == ui) {
          if (panel >= 0) ui.panelState = panel;
          ui.update();
        } }
      }},0);
    }
  }
  private static final class UiSession implements DipoDisplayCoordinator.Presentation {
    final WeakReference<Object> screen;
    final Object surface,holder,observer,decor,originalTouch;
    final ArrayList<Object> videoAncestors = new ArrayList<Object>();
    final IdentityHashMap<Object,LayoutOverride> layouts = new IdentityHashMap<Object,LayoutOverride>();
    final Class<?> callbackType,layoutType,touchType;
    final Object callback,layout,touch;
    final Handler main;
    final DipoDisplayCoordinator coordinator;
    final Runnable mainTick,commandTick;
    boolean closed,errorShown,layoutFailed,blockedGesture = true;
    int lastResizeW = -1, lastResizeH = -1;
    int lastSurfaceW = -1, lastVideoW = -1, lastWindowW = -1;
    long gestureEpoch;
    int panelState = -1;
    UiSession(Object activity) throws Exception {
      screen = new WeakReference<Object>(activity);
      surface = field(activity,"kL").get(activity);
      Object root = field(activity,"kR").get(activity);
      Object node = surface;
      for (int depth = 0; depth < 12 && platform("android.view.View").isInstance(node); depth++) {
        videoAncestors.add(node);
        if (node == root) break;
        node = call(node,"getParent");
      }
      if (videoAncestors.isEmpty() || videoAncestors.get(videoAncestors.size()-1) != root) {
        throw new IllegalStateException("unreviewed video ancestry");
      }
      holder = call(surface,"getHolder"); observer = call(surface,"getViewTreeObserver");
      decor = call(call(activity,"getWindow"),"getDecorView");
      main = new Handler(((Context)activity).getMainLooper());
      coordinator = new DipoDisplayCoordinator(NATIVE,this,nativeService);
      callbackType = platform("android.view.SurfaceHolder$Callback");
      layoutType = platform("android.view.ViewTreeObserver$OnGlobalLayoutListener");
      touchType = platform("android.view.View$OnTouchListener");
      Method infoMethod = platform("android.view.View").getDeclaredMethod("getListenerInfo");
      infoMethod.setAccessible(true); Object info = infoMethod.invoke(surface);
      originalTouch = field(info,"mOnTouchListener").get(info);
      final WeakReference<UiSession> weak = new WeakReference<UiSession>(this);
      InvocationHandler events = new InvocationHandler() {
        public Object invoke(Object proxy,Method method,Object[] args) throws Throwable {
          if (method.getDeclaringClass() == Object.class) {
            if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
            if (method.getName().equals("equals")) return proxy == args[0];
            return "Gen5wDisplayListener";
          }
          synchronized (LOCK) {
            // The View owns this listener, and therefore the UI session. Only
            // queued periodic tasks/global lookup are weak; an all-weak cycle
            // could otherwise disappear while its Activity is still visible.
            UiSession ui = UiSession.this;
            if (ui.closed) return method.getReturnType() == Boolean.TYPE ? true : null;
            String name = method.getName();
            if (name.equals("surfaceDestroyed")) ui.coordinator.pause();
            else if (name.equals("surfaceCreated")) ui.bindSurface();
            else if (name.equals("surfaceChanged")) {
              // Size changes use the same Surface lifetime. Rebinding here
              // would invalidate the header/frame serial we are committing.
              ui.coordinator.cancel(); ui.blockedGesture = true; ui.update();
            }
            else if (name.equals("onGlobalLayout")) ui.update();
            else if (name.equals("onTouch")) {
              if (args[1] == null) return false;
              int action = ((Number)call(args[1],"getAction")).intValue() & 255;
              if (action == 3 || action == 5 || action == 6) {
                ui.coordinator.cancel(); ui.blockedGesture = true;
                Object owner = ui.screen.get();
                if (owner != null) call(owner,"W",new Class<?>[]{Boolean.TYPE},false);
                return true;
              }
              if (!ui.coordinator.isDynamicManaged()) {
                ui.blockedGesture = true;
                return ui.coordinator.blocksStockTouch() ||
                    (ui.originalTouch != null && (Boolean)method.invoke(ui.originalTouch,args));
              }
              if (action == 0) {
                ui.blockedGesture = false; ui.gestureEpoch = ui.coordinator.inputEpoch();
              } else if (action == 1) {
                ui.coordinator.cancel(); ui.blockedGesture = true;
              } else if (action == 2 && (ui.blockedGesture || ui.gestureEpoch != ui.coordinator.inputEpoch())) {
                ui.blockedGesture = true; ui.coordinator.cancel(); return true;
              }
              return ui.originalTouch == null ? true : method.invoke(ui.originalTouch,args);
            }
          }
          return null;
        }
      };
      ClassLoader loader = DipoDisplayBindings.class.getClassLoader();
      callback = Proxy.newProxyInstance(loader,new Class<?>[]{callbackType},events);
      layout = Proxy.newProxyInstance(loader,new Class<?>[]{layoutType},events);
      touch = Proxy.newProxyInstance(loader,new Class<?>[]{touchType},events);
      mainTick = new Runnable() { public void run() {
        synchronized (LOCK) { UiSession ui = weak.get();
          if (ui == null || ui.closed || current.get() != ui || !active) return;
          ui.update(); ui.main.postDelayed(this,100);
        }
      }};
      commandTick = new Runnable() { public void run() {
        synchronized (LOCK) { UiSession ui = weak.get();
          if (ui == null || ui.closed || current.get() != ui || !active) return;
          ui.coordinator.poll(); worker.postDelayed(this,50);
        }
      }};
    }
    void open() throws Exception {
      call(holder,"addCallback",new Class<?>[]{callbackType},callback);
      call(observer,"addOnGlobalLayoutListener",new Class<?>[]{layoutType},layout);
      call(surface,"setOnTouchListener",new Class<?>[]{touchType},touch);
      worker(); bindSurface(); main.postDelayed(mainTick,0); worker.postDelayed(commandTick,0);
    }
    void bindSurface() throws Exception {
      Object value = call(holder,"getSurface");
      coordinator.surface(Boolean.TRUE.equals(call(value,"isValid")) ? value : null);
      update();
    }
    void update() {
      try {
        int width = ((Number)call(decor,"getWidth")).intValue();
        int height = ((Number)call(decor,"getHeight")).intValue();
        int surfaceWidth = ((Number)call(surface,"getWidth")).intValue();
        int videoWidth = videoExtent("getWidth");
        if (surfaceWidth != lastSurfaceW || videoWidth != lastVideoW || width != lastWindowW) {
          lastSurfaceW = surfaceWidth; lastVideoW = videoWidth; lastWindowW = width;
          logInfo("ui.geometry window=" + width + " surface=" + surfaceWidth + " video=" + videoWidth
              + " height=" + height);
        }
        // The service can report the panel hidden while DiPO is still entering.
        // Seed from the user's panel state until the visible activity gets an on/off event.
        if (width == 1920 && height == 720) {
          if (panelState < 0) {
            try {
              Object panel = field(screen.get(),"iO").get(screen.get());
              Object wanted = call(panel,"isSSUserOn",
                  new Class<?>[]{Boolean.TYPE,Boolean.TYPE},false,false);
              if (wanted instanceof Boolean) panelState = Boolean.TRUE.equals(wanted) ? 1 : 0;
            } catch (Exception unavailable) { /* wait for a panel report */ }
          }
          width = panelState < 0 ? 0 : panelState == 1 ? 1280 : 1920;
        }
        coordinator.update(width,height,SystemClock.elapsedRealtime());
        observe(3);
      }
      catch (Exception failure) { failed(); }
    }
    private int videoExtent(String getter) {
      try {
        int result = Integer.MAX_VALUE;
        for (Object view : videoAncestors) result = Math.min(result, ((Number)call(view,getter)).intValue());
        return result;
      } catch (Exception e) { return -1; }
    }
    private int surfaceExtent(String getter) {
      try { return ((Number)call(surface,getter)).intValue(); }
      catch (Exception e) { return -1; }
    }
    public int width() { return surfaceExtent("getWidth"); }
    public int height() { return surfaceExtent("getHeight"); }
    public boolean layoutFits(int w,int h) {
      return width() == w && height() == h && videoExtent("getWidth") >= w && videoExtent("getHeight") >= h;
    }
    public void resize(int w,int h) {
      try {
        Object activity = screen.get(); if (activity == null) return;
        // The OEM layout can shrink a video ancestor independently of the Surface.
        for (Object view : videoAncestors) size(view,w,h,true);
        Object cover = field(activity,"kU").get(activity);
        if (cover != null) size(cover,w,h,false);
        layoutFailed = false;
        if (w != lastResizeW || h != lastResizeH) {
          lastResizeW = w; lastResizeH = h;
          logInfo("ui.resize w=" + w + " h=" + h + " dyn=" + (coordinator.isDynamicManaged() ? 1 : 0));
        }
      } catch (Exception failure) {
        layoutFailed = true;
        logInfo("ui.resize.fail w=" + w + " h=" + h + " err=" + failure.getClass().getSimpleName());
        if (coordinator.isDynamicManaged()) failed();
      }
    }
    private static final class LayoutOverride {
      final Object params;
      final Field width, height, weight;
      final int originalWidth, originalHeight;
      final float originalWeight;
      int appliedWidth, appliedHeight;

      LayoutOverride(Object params, boolean fixedWeight) throws Exception {
        this.params = params;
        width = params.getClass().getField("width");
        height = params.getClass().getField("height");
        Field candidate = null;
        if (fixedWeight) {
          try { candidate = params.getClass().getField("weight"); }
          catch (NoSuchFieldException notLinear) { }
        }
        weight = candidate;
        originalWidth = width.getInt(params);
        originalHeight = height.getInt(params);
        originalWeight = weight == null ? 0f : weight.getFloat(params);
      }

      boolean matches(int w, int h) throws IllegalAccessException {
        return width.getInt(params) == w && height.getInt(params) == h
            && (weight == null || weight.getFloat(params) == 0f);
      }

      void apply(int w, int h) throws IllegalAccessException {
        width.setInt(params,w);
        height.setInt(params,h);
        if (weight != null) weight.setFloat(params,0f);
        appliedWidth = w;
        appliedHeight = h;
      }

      boolean restore() throws IllegalAccessException {
        if (!matches(appliedWidth,appliedHeight)) return false;
        width.setInt(params,originalWidth);
        height.setInt(params,originalHeight);
        if (weight != null) weight.setFloat(params,originalWeight);
        return true;
      }
    }
    void size(Object target,int w,int h,boolean fixedWeight) throws Exception {
      Object params = call(target,"getLayoutParams");
      if (params == null) throw new IllegalStateException("missing layout");
      LayoutOverride change = layouts.get(target);
      if (change == null || change.params != params) {
        change = new LayoutOverride(params,fixedWeight);
        if (change.matches(w,h)) return;
        layouts.put(target,change);
      } else if (change.matches(w,h)) {
        return;
      }
      change.apply(w,h);
      call(target,"setLayoutParams",new Class<?>[]{platform("android.view.ViewGroup$LayoutParams")},params);
    }
    void restoreLayouts() {
      for (Map.Entry<Object,LayoutOverride> entry : layouts.entrySet()) {
        Object view = entry.getKey();
        LayoutOverride change = entry.getValue();
        try {
          if (call(view,"getLayoutParams") == change.params && change.restore()) {
            call(view,"setLayoutParams",new Class<?>[]{platform("android.view.ViewGroup$LayoutParams")},change.params);
          }
        } catch (Exception failure) {
          logInfo("ui.restore.fail " + failure.getClass().getSimpleName());
        }
      }
      layouts.clear();
    }
    public void failed() {
      coordinator.abort();
      if (errorShown) return;
      errorShown = true;
      // A timeout has not renegotiated the phone's canvas. Retain the current
      // presentation until native recovery; close() restores OEM layouts only
      // after this Surface has been unbound. Input remains blocked meanwhile.
      long[] s = NATIVE.snapshot();
      if (s != null && s.length == DipoDisplayCoordinator.SNAPSHOT_LENGTH) {
        logInfo("ui.degraded gen=" + s[0] + " ser=" + s[1] + " ph=" + s[2] +
            " des=" + s[3] + " pend=" + s[4] + " neg=" + s[5] +
            " w=" + width() + " h=" + height());
        DebugTrace.event("cp.display.failed", 1, s[0], s[1], s[2], s[5]);
      } else {
        logInfo("ui.degraded snap=null w=" + width() + " h=" + height());
        DebugTrace.event("cp.display.failed", 1);
      }
    }
    public void recover() {
      errorShown = layoutFailed = false; blockedGesture = true;
      logInfo("ui.recover");
    }
    void close() {
      if (closed) return; closed = true; coordinator.pause();
      try { call(holder,"removeCallback",new Class<?>[]{callbackType},callback); } catch (Exception absent) { }
      try { call(observer,"removeOnGlobalLayoutListener",new Class<?>[]{layoutType},layout); } catch (Exception absent) { }
      try { call(surface,"setOnTouchListener",new Class<?>[]{touchType},originalTouch); } catch (Exception absent) { }
      restoreLayouts();
    }
  }
}
