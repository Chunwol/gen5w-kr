package kr.gen5w.core;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * What the HUD shows and how early warnings start, chosen on the in-car screen.
 * Stored as "key=value" lines in the app's own data folder (file {@link #FILE}); a missing
 * file, an unknown key or a value outside the offered choices falls back to the default,
 * which is the behaviour before these options existed. Free of Android types (unit tested).
 */
public final class HudOptions {
    static final String FILE = "hud-options";

    /** Display items (all on by default). */
    public static final String LANES = "lanes", CAMERA = "camera", SECTION = "section", SCHOOL = "school",
            BUMP = "bump", TUNNEL = "tunnel", TOLL = "toll", ARRIVAL = "arrival";
    /** Phone (CarPlay/AA) guidance takes the HUD even while a stock navigation route is still set. */
    public static final String PHONE_FIRST = "phone_first";
    /** The road the stock navigation engine has the car on is used instead of our own estimate. */
    public static final String STOCK_ROAD = "stock_road";
    /** Start distances in metres. A stored camera distance of 0 ("stock", up to 0.3.180) falls back to the default. */
    public static final String CAMERA_M = "camera_m", SCHOOL_M = "school_m", BUMP_M = "bump_m",
            TUNNEL_M = "tunnel_m", TOLL_M = "toll_m";

    public static final int[] CAMERA_CHOICES = {200, 300, 500, 700, 1000};
    public static final int[] SCHOOL_CHOICES = {100, 150, 200, 300, 500};
    public static final int[] BUMP_CHOICES = {50, 100, 150, 200, 300};
    /** PE_00 carries at most 1023 m, and turn distances use the same 1 km horizon. */
    public static final int[] TUNNEL_CHOICES = {300, 500, 1000};
    public static final int[] TOLL_CHOICES = {300, 500, 1000};

    static final String[] FLAGS = {LANES, CAMERA, SECTION, SCHOOL, BUMP, TUNNEL, TOLL, ARRIVAL, PHONE_FIRST, STOCK_ROAD};
    static final String[] DISTANCES = {CAMERA_M, SCHOOL_M, BUMP_M, TUNNEL_M, TOLL_M};

    public final boolean lanes, camera, section, school, bump, tunnel, toll, arrival, phoneFirst, stockRoad;
    public final int cameraM, schoolM, bumpM, tunnelM, tollM;

    private HudOptions(boolean[] f, int[] d) {
        lanes = f[0]; camera = f[1]; section = f[2]; school = f[3];
        bump = f[4]; tunnel = f[5]; toll = f[6]; arrival = f[7]; phoneFirst = f[8]; stockRoad = f[9];
        cameraM = d[0]; schoolM = d[1]; bumpM = d[2]; tunnelM = d[3]; tollM = d[4];
    }

    public static HudOptions defaults() {
        return new HudOptions(new boolean[] {true, true, true, true, true, true, true, true, true, true},
                new int[] {500, 150, 100, 1000, 1000});
    }

    public static int[] choices(String key) {
        if (CAMERA_M.equals(key)) return CAMERA_CHOICES;
        if (SCHOOL_M.equals(key)) return SCHOOL_CHOICES;
        if (BUMP_M.equals(key)) return BUMP_CHOICES;
        if (TUNNEL_M.equals(key)) return TUNNEL_CHOICES;
        if (TOLL_M.equals(key)) return TOLL_CHOICES;
        return null;
    }

    public boolean flag(String key) {
        boolean[] f = flags();
        for (int i = 0; i < FLAGS.length; i++) if (FLAGS[i].equals(key)) return f[i];
        throw new IllegalArgumentException(key);
    }

    public int distance(String key) {
        int[] d = distances();
        for (int i = 0; i < DISTANCES.length; i++) if (DISTANCES[i].equals(key)) return d[i];
        throw new IllegalArgumentException(key);
    }

    /** Copy with one value changed; an unknown key or a value outside the choices is ignored. */
    public HudOptions with(String key, String value) {
        boolean[] f = flags();
        int[] d = distances();
        apply(f, d, key, value);
        return new HudOptions(f, d);
    }

    /** The next offered distance after the current one (wraps around). */
    public HudOptions next(String key) {
        int[] c = choices(key);
        if (c == null) return this;
        int cur = distance(key), at = 0;
        for (int i = 0; i < c.length; i++) if (c[i] == cur) at = i;
        return with(key, Integer.toString(c[(at + 1) % c.length]));
    }

    public static HudOptions parse(String text) {
        HudOptions base = defaults();
        boolean[] f = base.flags();
        int[] d = base.distances();
        if (text != null) {
            for (String line : text.split("\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                apply(f, d, line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        }
        return new HudOptions(f, d);
    }

    public String format() {
        StringBuilder b = new StringBuilder();
        boolean[] f = flags();
        int[] d = distances();
        for (int i = 0; i < FLAGS.length; i++) b.append(FLAGS[i]).append('=').append(f[i] ? "on" : "off").append('\n');
        for (int i = 0; i < DISTANCES.length; i++) b.append(DISTANCES[i]).append('=').append(d[i]).append('\n');
        return b.toString();
    }

    /** One line for the debug log. */
    public String summary() { return format().trim().replace('\n', ' '); }

    public static HudOptions read(File dataDir) {
        if (dataDir == null) return defaults();
        File file = new File(dataDir, FILE);
        if (!file.isFile() || file.length() > 4096) return defaults();
        InputStream in = null;
        try {
            in = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return parse(new String(out.toByteArray(), "UTF-8"));
        } catch (IOException e) {
            return defaults();
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) { }
        }
    }

    /** Writes through a temporary file and a rename, so a reader never sees half a file. */
    public static boolean write(File dataDir, HudOptions options) {
        if (dataDir == null || options == null) return false;
        File tmp = new File(dataDir, FILE + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            out.write(options.format().getBytes("UTF-8"));
            out.getFD().sync();
            out.close();
            out = null;
            if (tmp.renameTo(new File(dataDir, FILE))) return true;
        } catch (IOException e) {
            // fall through
        } finally {
            if (out != null) try { out.close(); } catch (IOException ignored) { }
        }
        tmp.delete();
        return false;
    }

    private boolean[] flags() { return new boolean[] {lanes, camera, section, school, bump, tunnel, toll, arrival, phoneFirst, stockRoad}; }

    private int[] distances() { return new int[] {cameraM, schoolM, bumpM, tunnelM, tollM}; }

    private static void apply(boolean[] f, int[] d, String key, String value) {
        if (key == null || value == null) return;
        for (int i = 0; i < FLAGS.length; i++) {
            if (!FLAGS[i].equals(key)) continue;
            if ("on".equals(value)) f[i] = true;
            else if ("off".equals(value)) f[i] = false;
            return;
        }
        for (int i = 0; i < DISTANCES.length; i++) {
            if (!DISTANCES[i].equals(key)) continue;
            int v;
            try { v = Integer.parseInt(value); } catch (NumberFormatException e) { return; }
            for (int c : choices(key)) if (c == v) { d[i] = v; return; }
            return;
        }
    }
}
