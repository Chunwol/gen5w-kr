package kr.gen5w.wireless;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Small, bounded reads of /proc/net tables and "ip neigh" (V039 has /system/bin/ip). */
final class ProcNet {
    private ProcNet() {}

    static String read(String path) {
        InputStream in = null;
        try {
            in = new FileInputStream(path);
            return readAll(in);
        } catch (IOException e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    static String ipNeigh() {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[] {"/system/bin/ip", "neigh", "show"});
            p.getOutputStream().close();
            return readAll(p.getInputStream());
        } catch (IOException e) {
            return null;
        } catch (RuntimeException e) {
            return null;
        } finally {
            if (p != null) p.destroy();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0 && out.size() < 262144) out.write(buf, 0, n);
        return new String(out.toByteArray(), "US-ASCII");
    }
}
