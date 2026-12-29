package kr.gen5w.core;

/**
 * Which scheduler group a thread is in, and how busy the whole unit is.
 *
 * The head unit gives the background group 52 CPU shares against 1024 for the rest (init.rc,
 * /dev/cpuctl/apps/bg_non_interactive), and Android 4.4 puts a process that only runs a started
 * service into that group. When the other group keeps all cores busy, a thread there gets about
 * a twentieth of a core. Pure parsing only; the file reads and the move live in CoreService.
 */
public final class CpuShare {
    public static final String FG = "fg", BG = "bg", UNKNOWN = "?";

    private CpuShare() {}

    /** @param cgroupText contents of /proc/self/task/&lt;tid&gt;/cgroup (lines like "2:cpu:/apps/bg_non_interactive") */
    public static String groupOf(String cgroupText) {
        if (cgroupText == null) return UNKNOWN;
        String[] lines = cgroupText.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            int a = line.indexOf(':');
            int b = a < 0 ? -1 : line.indexOf(':', a + 1);
            if (b < 0) continue;
            // The controller list can name several ("cpu,cpuacct"); cpuacct alone is not the scheduler group.
            String[] controllers = line.substring(a + 1, b).split(",");
            boolean cpu = false;
            for (int k = 0; k < controllers.length; k++) if ("cpu".equals(controllers[k])) cpu = true;
            if (!cpu) continue;
            return line.substring(b + 1).contains("bg_non_interactive") ? BG : FG;
        }
        return UNKNOWN;
    }

    /**
     * Share of non-idle time over all cores between two first lines of /proc/stat
     * ("cpu  user nice system idle iowait irq softirq ...").
     *
     * @return 0..100, or -1 when either line cannot be read or no time passed
     */
    public static int busyPercent(String earlier, String later) {
        long[] a = jiffies(earlier), b = jiffies(later);
        if (a == null || b == null) return -1;
        long total = b[0] - a[0], idle = b[1] - a[1];
        if (total <= 0L || idle < 0L || idle > total) return -1;
        return (int) ((total - idle) * 100L / total);
    }

    /** @return {total, idle + iowait}, or null */
    private static long[] jiffies(String line) {
        if (line == null) return null;
        String[] f = line.trim().split("\\s+");
        if (f.length < 5 || !"cpu".equals(f[0])) return null;
        long total = 0L, idle = 0L;
        try {
            for (int i = 1; i < f.length; i++) {
                long v = Long.parseLong(f[i]);
                if (v < 0L) return null;
                // Fields 9 and 10 (guest time) are already counted in user and nice.
                if (i <= 8) total += v;
                if (i == 4 || i == 5) idle += v;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return new long[] { total, idle };
    }
}
