package kr.gen5w.portable;

import android.content.Context;
import android.content.Intent;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Method;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the stock navigation's speed-camera alert distance settings inside the com.mnsoft.navi process and sends
 * the raw values to the Core app (kr.gen5w.action.STOCK_CAMERA_SETTING).
 *
 * libExSLNavi.so (V039) stores them under the property keys below as small decimal strings. The file that holds
 * them depends on a variant field that is not readable on the PC (configSaveStyle): the NEng_Property SQLite file
 * {@code <UserData>/<userid>/EngineProperty.db} or {@code CommonProperty.db} (columns key/intValue/strValue), and/or
 * the profile JSON {@code /mnt/user_profile/<dir>/NavigationSetup_*.json}. {@code <UserData>} is
 * /rw_data/navi_data on STD5W or /data/data/com.mnsoft.navi/UserData. All candidates are read; every hit is logged
 * (Gen5wNavi "STOCK_CAMERA_SETTING") and the newest file wins. Read only; nothing is written.
 */
final class StockCameraSettingProbe {
  static final String ACTION = "kr.gen5w.action.STOCK_CAMERA_SETTING";
  static final String KEY_DEPEND = "speedDependentCameraGuideDistance";
  static final String KEY_GENERAL = "cameraAlertDistanceGeneral";
  static final String KEY_HIGHWAY = "cameraAlertDistanceHighway";
  private static final long FIRST_DELAY_MS = 20000L, PERIOD_MS = 120000L;
  private static final String[] USER_DATA = {"/rw_data/navi_data", "/data/data/com.mnsoft.navi/UserData",
      "/navi_data", "/securedata/com.mnsoft.navi", "/oem_data/mnsoft"};
  private static final String[] PROFILE_DIRS = {"/mnt/user_profile/system_on_profile",
      "/mnt/user_profile/system_off_profile", "/mnt/user_profile/activation_profile"};

  private static volatile boolean started;
  private static String lastLogged = "";
  private static int sends;

  private StockCameraSettingProbe() {}

  static void start(final Context context) {
    if (context == null || started) return;
    started = true;
    Thread t = new Thread(new Runnable() {
      public void run() {
        try { Thread.sleep(FIRST_DELAY_MS); } catch (InterruptedException e) { return; }
        while (true) {
          try { probeAndSend(context); } catch (Throwable ignored) {}
          try { Thread.sleep(PERIOD_MS); } catch (InterruptedException e) { return; }
        }
      }
    }, "gen5w-stock-camera-setting");
    t.setDaemon(true);
    t.setPriority(Thread.MIN_PRIORITY);
    t.start();
  }

  /** One hit: the three raw values (null = key absent) read from one file. */
  static final class Hit {
    final String path; final long modified; String depend, general, highway;
    Hit(String path, long modified) { this.path = path; this.modified = modified; }
    boolean any() { return depend != null || general != null || highway != null; }
    String describe() { return path + " depend=" + depend + " general=" + general + " highway=" + highway; }
  }

  static void probeAndSend(Context context) {
    java.util.ArrayList<Hit> hits = new java.util.ArrayList<Hit>();
    StringBuilder seen = new StringBuilder();
    for (String base : USER_DATA) {
      File dir = new File(base);
      File[] list = dir.listFiles();
      if (list == null) continue;
      seen.append(' ').append(base);
      readDb(new File(dir, "CommonProperty.db"), hits);
      for (File sub : list) {
        if (sub.isDirectory()) readDb(new File(sub, "EngineProperty.db"), hits);
      }
    }
    for (String base : PROFILE_DIRS) {
      File[] list = new File(base).listFiles();
      if (list == null) continue;
      seen.append(' ').append(base);
      for (File f : list) {
        String n = f.getName();
        if (f.isFile() && (n.startsWith("NavigationSetup_") || n.equals("naviSetup.json")) && n.endsWith(".json")) {
          readJson(f, hits);
        }
      }
    }
    Hit best = null;
    StringBuilder all = new StringBuilder();
    for (Hit h : hits) {
      if (!h.any()) continue;
      all.append(" | ").append(h.describe());
      if (best == null || h.modified > best.modified) best = h;
    }
    String line = "dirs=" + (seen.length() == 0 ? " none" : seen.toString())
        + " used=" + (best == null ? "none" : best.path) + all;
    synchronized (StockCameraSettingProbe.class) {
      // The USB recorder starts later than the first send (12-20..23 recordings had no line at all):
      // repeat on the 2nd send and then about every 10 minutes.
      if (!line.equals(lastLogged) || sends++ % 5 == 0) {
        lastLogged = line;
        try { android.util.Log.i("Gen5wNavi", "STOCK_CAMERA_SETTING " + line); } catch (Throwable ignored) {}
      }
    }
    Intent intent = new Intent(ACTION);
    intent.setPackage("kr.gen5w.core");
    intent.putExtra("found", best != null);
    if (best != null) {
      if (best.depend != null) intent.putExtra("depend", best.depend);
      if (best.general != null) intent.putExtra("general", best.general);
      if (best.highway != null) intent.putExtra("highway", best.highway);
    }
    context.sendBroadcast(intent);
  }

  // android.database is used through reflection so the host-JVM adapter tests (Android stubs) still compile.
  private static final int OPEN_READONLY = 0x1, NO_LOCALIZED_COLLATORS = 0x10;
  private static final int FIELD_TYPE_INTEGER = 1, FIELD_TYPE_STRING = 3;

  private static Object call(Object target, String name, Object... args) throws Exception {
    for (Method m : target.getClass().getMethods()) {
      if (m.getName().equals(name) && m.getParameterTypes().length == args.length) return m.invoke(target, args);
    }
    throw new NoSuchMethodException(name);
  }

  private static void readDb(File f, java.util.List<Hit> hits) {
    if (!f.isFile() || !f.canRead()) return;
    Object db = null;
    try {
      Class<?> sq = Class.forName("android.database.sqlite.SQLiteDatabase");
      Method open = null;
      for (Method m : sq.getMethods()) {
        Class<?>[] p = m.getParameterTypes();
        if (m.getName().equals("openDatabase") && p.length == 3 && p[0] == String.class && p[2] == Integer.TYPE) open = m;
      }
      if (open == null) throw new NoSuchMethodException("openDatabase");
      db = open.invoke(null, f.getPath(), null, Integer.valueOf(OPEN_READONLY | NO_LOCALIZED_COLLATORS));
      Hit h = new Hit(f.getPath(), f.lastModified());
      Object tables = call(db, "rawQuery", "SELECT name FROM sqlite_master WHERE type='table'", null);
      java.util.ArrayList<String> names = new java.util.ArrayList<String>();
      try {
        while (Boolean.TRUE.equals(call(tables, "moveToNext"))) names.add((String) call(tables, "getString", Integer.valueOf(0)));
      } finally { call(tables, "close"); }
      for (String table : names) {
        if (table == null || table.indexOf('"') >= 0) continue;
        Object c = call(db, "rawQuery", "SELECT * FROM \"" + table + "\"", null);
        try {
          int cols = ((Integer) call(c, "getColumnCount")).intValue();
          while (Boolean.TRUE.equals(call(c, "moveToNext"))) {
            String[] text = new String[cols];
            Long[] num = new Long[cols];
            String[] colName = new String[cols];
            String key = null;
            for (int i = 0; i < cols; i++) {
              Integer idx = Integer.valueOf(i);
              int type = ((Integer) call(c, "getType", idx)).intValue();
              colName[i] = (String) call(c, "getColumnName", idx);
              if (type == FIELD_TYPE_STRING) text[i] = (String) call(c, "getString", idx);
              else if (type == FIELD_TYPE_INTEGER) num[i] = (Long) call(c, "getLong", idx);
              if (key == null && text[i] != null && text[i].indexOf("cameraAlertDistance") >= 0) key = text[i];
            }
            if (key != null) assign(h, key, rowValue(colName, text, num, key));
          }
        } finally { call(c, "close"); }
      }
      hits.add(h);
    } catch (Throwable t) {
      try { android.util.Log.i("Gen5wNavi", "STOCK_CAMERA_SETTING read-fail " + f.getPath() + " " + t.getClass().getSimpleName()); } catch (Throwable ignored) {}
    } finally {
      if (db != null) try { call(db, "close"); } catch (Throwable ignored) {}
    }
  }

  /** strValue when it is non-empty, else intValue (columns found by name, then by position). */
  static String rowValue(String[] colName, String[] text, Long[] num, String key) {
    String str = null, n = null;
    for (int i = 0; i < colName.length; i++) {
      String lower = colName[i] == null ? "" : colName[i].toLowerCase(java.util.Locale.US);
      if (lower.indexOf("str") >= 0 && text[i] != null) str = text[i];
      else if (lower.indexOf("int") >= 0 && num[i] != null) n = Long.toString(num[i].longValue());
    }
    if (str != null && str.trim().length() > 0) return str.trim();
    if (n != null) return n;
    for (int i = 0; i < colName.length; i++) {
      if (num[i] != null) return Long.toString(num[i].longValue());
      if (text[i] != null && !text[i].equals(key) && text[i].trim().length() > 0) return text[i].trim();
    }
    return null;
  }

  static void assign(Hit h, String key, String value) {
    if (key.endsWith(KEY_DEPEND)) h.depend = value;
    else if (key.endsWith(KEY_GENERAL)) h.general = value;
    else if (key.endsWith(KEY_HIGHWAY)) h.highway = value;
  }

  private static void readJson(File f, java.util.List<Hit> hits) {
    if (!f.canRead() || f.length() > 4L * 1024 * 1024) return;
    Reader r = null;
    try {
      r = new InputStreamReader(new FileInputStream(f), "UTF-8");
      StringBuilder b = new StringBuilder();
      char[] buf = new char[8192];
      int n;
      while ((n = r.read(buf)) > 0) b.append(buf, 0, n);
      Hit h = new Hit(f.getPath(), f.lastModified());
      String[] keys = {KEY_DEPEND, KEY_GENERAL, KEY_HIGHWAY};
      for (String k : keys) {
        String v = jsonValue(b, k);
        if (v != null) assign(h, k, v);
      }
      hits.add(h);
    } catch (Throwable t) {
      try { android.util.Log.i("Gen5wNavi", "STOCK_CAMERA_SETTING read-fail " + f.getPath() + " " + t.getClass().getSimpleName()); } catch (Throwable ignored) {}
    } finally {
      if (r != null) try { r.close(); } catch (Throwable ignored) {}
    }
  }

  /** Scalar value of the last member named {@code key} (nested or dotted), or null. The key names are unique. */
  static String jsonValue(CharSequence json, String key) {
    Matcher m = Pattern.compile("\"(?:[A-Za-z.]*\\.)?" + Pattern.quote(key) + "\"\\s*:\\s*(\"([^\"]*)\"|-?[0-9]+|true|false)")
        .matcher(json);
    String v = null;
    while (m.find()) v = m.group(2) != null ? m.group(2).trim() : m.group(1);
    return v;
  }

}
