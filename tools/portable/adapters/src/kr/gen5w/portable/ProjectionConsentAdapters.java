package kr.gen5w.portable;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import java.io.File;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.WeakHashMap;

/** Only the reviewed vehicle-side CP initial-use popup; no database/broadcast forgery. */
public final class ProjectionConsentAdapters {
  private static final String OWNER =
      "com.daudio.app.phoneprojection.wireless.popup.WirelessAlertDialogActivity";
  private static final String INIT_OWNER =
      "com.daudio.app.phoneprojection.popup.AlertDialogActivity";
  private static final String INIT_WRAPPER =
      "com.daudio.app.phoneprojection.popup.ad";
  private static final String INIT_CONFIG =
      "com.daudio.app.phoneprojection.a.b";
  private static ProjectionAdapters.Transaction transaction;
  private static Field dialogField, selectedField;
  private static Method popupType;
  private static Field initWrapperField, initDialogField, initFlagField, initTypeField;
  private static Method wirelessCarPlayMethod;
  // Weak keys: completed/dismissed dialogs never retain their Activity.
  private static final WeakHashMap<AlertDialog, Boolean> scheduled =
      new WeakHashMap<AlertDialog, Boolean>();
  private ProjectionConsentAdapters() {}
  private static void logInfo(String message) {
    try {
      Class.forName("android.util.Log").getMethod("i", String.class, String.class)
          .invoke(null, "Gen5wDisplay", message);
    } catch (Throwable ignored) { }
  }
  private static boolean hasDialogFocus(Activity activity, AlertDialog dialog) {
    if (dialog != null) {
      try {
        Object window = AlertDialog.class.getMethod("getWindow").invoke(dialog);
        if (window != null) {
          Object decor = window.getClass().getMethod("getDecorView").invoke(window);
          if (decor != null && Boolean.TRUE.equals(decor.getClass().getMethod("hasWindowFocus").invoke(decor))) {
            return true;
          }
        }
      } catch (Throwable ignored) { }
    }
    return activity != null && activity.hasWindowFocus();
  }
  static boolean enabled(File directory) {
    return !new File(directory, "gen5wkr.ui-cp-consent-off").exists() &&
        !new File(directory, "gen5w-hooks-off").exists();
  }

  public static synchronized ProjectionAdapters.Transaction beginInstall(Context context) throws Throwable {
    if (!"com.daudio.app.phoneprojection".equals(context.getPackageName()))
      throw new IllegalArgumentException("wrong consent owner");
    if (transaction != null && !transaction.isRolledBack()) {
      if (transaction.isCommitted()) return transaction;
      throw new ProjectionAdapters.RollbackFailure(
          new IllegalStateException("previous consent transaction unresolved"));
    }
    ClassLoader loader = context.getClassLoader();
    Class<?> owner = Class.forName(OWNER, false, loader);
    if (!Activity.class.isAssignableFrom(owner)) throw new IllegalArgumentException("popup Activity missing");
    Method show = owner.getDeclaredMethod("c", Boolean.TYPE, Integer.TYPE);
    Method type = owner.getDeclaredMethod("fK");
    Field dialog = owner.getDeclaredField("mDialog"), selected = owner.getDeclaredField("Hc");
    if (show.getReturnType() != Boolean.TYPE || !Modifier.isPrivate(show.getModifiers()) ||
        Modifier.isStatic(show.getModifiers()) || type.getReturnType() != Integer.TYPE ||
        Modifier.isStatic(type.getModifiers()) || dialog.getType() != AlertDialog.class ||
        selected.getType() != Boolean.TYPE || Modifier.isStatic(dialog.getModifiers()) ||
        Modifier.isStatic(selected.getModifiers()))
      throw new IllegalArgumentException("unreviewed consent popup shape");

    Class<?> initOwner = Class.forName(INIT_OWNER, false, loader);
    if (!Activity.class.isAssignableFrom(initOwner)) throw new IllegalArgumentException("init popup Activity missing");
    Method initShow = initOwner.getDeclaredMethod("a", Boolean.TYPE, Boolean.TYPE, Integer.TYPE);
    Class<?> wrapperType = Class.forName(INIT_WRAPPER, false, loader);
    Field ch = initOwner.getDeclaredField("ch");
    Field io = wrapperType.getDeclaredField("Io");
    Field cl = initOwner.getDeclaredField("cl");
    Field cn = initOwner.getDeclaredField("cn");
    Class<?> configType = Class.forName(INIT_CONFIG, false, loader);
    Method wireless = configType.getDeclaredMethod("isSupportWirelessCarPlay");
    if (initShow.getReturnType() != Boolean.TYPE || !Modifier.isPrivate(initShow.getModifiers()) ||
        Modifier.isStatic(initShow.getModifiers()) || ch.getType() != wrapperType ||
        Modifier.isStatic(ch.getModifiers()) || io.getType() != AlertDialog.class ||
        Modifier.isStatic(io.getModifiers()) || cl.getType() != Boolean.TYPE ||
        Modifier.isStatic(cl.getModifiers()) || cn.getType() != Integer.TYPE ||
        Modifier.isStatic(cn.getModifiers()) || wireless.getReturnType() != Boolean.TYPE ||
        !Modifier.isStatic(wireless.getModifiers()))
      throw new IllegalArgumentException("unreviewed init consent popup shape");

    type.setAccessible(true); dialog.setAccessible(true); selected.setAccessible(true);
    ch.setAccessible(true); io.setAccessible(true); cl.setAccessible(true);
    cn.setAccessible(true); wireless.setAccessible(true);
    ProjectionAdapters.Transaction tx = new ProjectionAdapters.Transaction();
    popupType = type; dialogField = dialog; selectedField = selected;
    initWrapperField = ch; initDialogField = io; initFlagField = cl;
    initTypeField = cn; wirelessCarPlayMethod = wireless;
    transaction = tx;
    try {
      tx.add(show, ProjectionConsentAdapters.class.getDeclaredMethod(
          "show", Object.class, Boolean.TYPE, Integer.TYPE, Integer.TYPE));
      tx.add(initShow, ProjectionConsentAdapters.class.getDeclaredMethod(
          "showInit", Object.class, Boolean.TYPE, Boolean.TYPE, Integer.TYPE, Integer.TYPE));
      logInfo("consent.hooks count=2");
      return tx;
    } catch (Throwable failure) {
      try { tx.rollback(); } catch (Throwable rollback) { rollback.addSuppressed(failure); throw rollback; }
      throw failure;
    }
  }

  public static boolean show(Object owner, boolean update, int kind, int handle) throws Throwable {
    // No catch/retry of the original: preserve result, exception and exactly-one call.
    boolean shown = ((Boolean)Hook.original(handle, owner, new Object[]{update, kind})).booleanValue();
    if (shown && kind == 1) {
      try { schedule(owner); } catch (Throwable ignored) { /* leave the stock manual dialog */ }
    }
    return shown;
  }

  public static boolean showInit(Object owner, boolean update, boolean init, int kind, int handle) throws Throwable {
    boolean shown = ((Boolean)Hook.original(handle, owner, new Object[]{update, init, kind})).booleanValue();
    if (shown && init && kind == 1) {
      try { scheduleInit(owner); } catch (Throwable ignored) { /* leave the stock manual dialog */ }
    }
    return shown;
  }

  private static void schedule(Object owner) throws Exception {
    final ProjectionAdapters.Transaction tx = transaction;
    if (!enabled(new File("/data/nemesis")) || tx == null || !tx.isCommitted() || tx.isRolledBack() ||
        !OWNER.equals(owner.getClass().getName()) ||
        ((Integer)popupType.invoke(owner)).intValue() != 1 || selectedField.getBoolean(owner)) return;
    final AlertDialog dialog = (AlertDialog)dialogField.get(owner);
    if (dialog == null || !dialog.isShowing()) return;
    synchronized (scheduled) {
      if (scheduled.containsKey(dialog)) return;
      scheduled.put(dialog, Boolean.TRUE);
    }
    final WeakReference<Activity> activityRef = new WeakReference<Activity>((Activity)owner);
    final WeakReference<AlertDialog> dialogRef = new WeakReference<AlertDialog>(dialog);
    final Handler main = new Handler(Looper.getMainLooper());
    main.post(new Runnable() {
      int attempts;
      public void run() {
        try {
          Activity activity = activityRef.get(); AlertDialog current = dialogRef.get();
          if (!enabled(new File("/data/nemesis")) || tx != transaction || !tx.isCommitted() || tx.isRolledBack() || activity == null ||
              current == null || activity.isFinishing() || !current.isShowing() ||
              dialogField.get(activity) != current || selectedField.getBoolean(activity) ||
              ((Integer)popupType.invoke(activity)).intValue() != 1) return;
          // V039 fL(): NEGATIVE is iL()/popup.a (use=true); POSITIVE is rejection.
          Button use = current.getButton(-2);
          if (!hasDialogFocus(activity, current) || use == null || !use.isEnabled() || !use.isShown()) {
            if (++attempts < 20) main.postDelayed(this, 50L);
            return;
          }
          use.performClick(); // original listener + normal dismiss / device-scoped persistence
          logInfo("consent.click kind=wireless btn=-2");
        } catch (Throwable ignored) { /* fail open to the stock manual popup, never force flags */ }
      }
    });
  }

  private static void scheduleInit(Object owner) throws Exception {
    final ProjectionAdapters.Transaction tx = transaction;
    if (!enabled(new File("/data/nemesis")) || tx == null || !tx.isCommitted() || tx.isRolledBack() ||
        !INIT_OWNER.equals(owner.getClass().getName()) ||
        !initFlagField.getBoolean(owner) || initTypeField.getInt(owner) != 1) return;
    final Object wrapper = initWrapperField.get(owner);
    final AlertDialog dialog = wrapper == null ? null : (AlertDialog)initDialogField.get(wrapper);
    if (dialog == null || !dialog.isShowing()) return;
    final boolean wireless = Boolean.TRUE.equals(wirelessCarPlayMethod.invoke(null));
    if (!wireless) return;
    synchronized (scheduled) {
      if (scheduled.containsKey(dialog)) return;
      scheduled.put(dialog, Boolean.TRUE);
    }
    final int buttonId = wireless ? -2 : -1;
    final WeakReference<Activity> activityRef = new WeakReference<Activity>((Activity)owner);
    final WeakReference<Object> wrapperRef = new WeakReference<Object>(wrapper);
    final WeakReference<AlertDialog> dialogRef = new WeakReference<AlertDialog>(dialog);
    final Handler main = new Handler(Looper.getMainLooper());
    main.post(new Runnable() {
      int attempts;
      public void run() {
        try {
          Activity activity = activityRef.get(); AlertDialog current = dialogRef.get();
          Object currentWrapper = wrapperRef.get();
          if (!enabled(new File("/data/nemesis")) || tx != transaction || !tx.isCommitted() || tx.isRolledBack() ||
              activity == null || current == null || currentWrapper == null || activity.isFinishing() ||
              !current.isShowing() || initWrapperField.get(activity) != currentWrapper ||
              initDialogField.get(currentWrapper) != current || !initFlagField.getBoolean(activity) ||
              initTypeField.getInt(activity) != 1) return;
          Button use = current.getButton(buttonId);
          if (!hasDialogFocus(activity, current) || use == null || !use.isEnabled() || !use.isShown()) {
            if (++attempts < 20) main.postDelayed(this, 50L);
            return;
          }
          use.performClick();
          logInfo("consent.click kind=init wireless=" + (wireless ? 1 : 0) + " btn=" + buttonId);
        } catch (Throwable ignored) { /* fail open to the stock manual popup */ }
      }
    });
  }
}
