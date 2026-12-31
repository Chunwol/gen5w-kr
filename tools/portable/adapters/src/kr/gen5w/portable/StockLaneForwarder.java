package kr.gen5w.portable;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * Asynchronous bounded-rate forwarder for idle stock 0xF1 lane frames from com.mnsoft.navi
 * to CoreService over the local abstract socket ("SLN1" + be32(89) + captureMs + bytes81).
 */
final class StockLaneForwarder {
  private static final String SOCKET = "gen5wkr.aa.tbt";
  private static final int FRAME_LEN = 81;
  private static final long MIN_INTERVAL_MS = 180L;
  private static final long REPEAT_SUPPRESS_MS = 1500L;

  private static final Object LOCK = new Object();
  private static byte[] pending;
  private static long pendingCaptureMs;
  private static boolean threadStarted;
  private static byte[] lastSent;
  private static long lastSentMs;

  private StockLaneForwarder() {}

  public static void forward(byte[] frame) {
    if (!isValidFrame(frame)) return;
    byte[] copy = frame.clone();
    synchronized (LOCK) {
      pending = copy;
      pendingCaptureMs = android.os.SystemClock.elapsedRealtime();
      if (!threadStarted) {
        threadStarted = true;
        Thread t = new Thread(new Runnable() {
          public void run() { drainLoop(); }
        }, "gen5w-stock-lane");
        t.setDaemon(true);
        t.start();
      }
      LOCK.notifyAll();
    }
  }

  static boolean isValidFrame(byte[] frame) {
    if (frame == null || frame.length != FRAME_LEN) return false;
    if ((frame[0] & 0xff) != 0xf1) return false;
    int count = frame[1] & 0xff;
    // Stock uses an all-zero lane payload as an explicit idle/clear frame.
    // Dropping it leaves the previous phone-merged lane geometry visible.
    return count <= 8;
  }

  private static void drainLoop() {
    while (true) {
      byte[] next;
      long captureMs;
      synchronized (LOCK) {
        while (pending == null) {
          try {
            LOCK.wait();
          } catch (InterruptedException ignored) {}
        }
        next = pending;
        captureMs = pendingCaptureMs;
        pending = null;
      }
      long now = android.os.SystemClock.elapsedRealtime();
      if (lastSent != null && Arrays.equals(next, lastSent) && now - lastSentMs < REPEAT_SUPPRESS_MS) {
        continue;
      }
      long elapsed = now - lastSentMs;
      if (lastSentMs > 0 && elapsed < MIN_INTERVAL_MS) {
        try {
          Thread.sleep(MIN_INTERVAL_MS - elapsed);
        } catch (InterruptedException ignored) {}
        synchronized (LOCK) {
          if (pending != null) {
            next = pending;
            pending = null;
            captureMs = pendingCaptureMs;
          }
        }
      }
      if (sendFrame(next, captureMs)) {
        lastSent = next;
        lastSentMs = android.os.SystemClock.elapsedRealtime();
      }
    }
  }

  private static boolean sendFrame(byte[] frame, long captureMs) {
    LocalSocket socket = new LocalSocket();
    try {
      // Connect first: on the car (Android 4.4) LocalSocket has no descriptor before connect() and
      // setSoTimeout() throws "socket not created", so in the other order no frame was ever sent.
      socket.connect(new LocalSocketAddress(SOCKET));
      socket.setSoTimeout(300);
      OutputStream out = socket.getOutputStream();
      byte[] pkt = new byte[16 + FRAME_LEN];
      pkt[0] = 'S'; pkt[1] = 'L'; pkt[2] = 'N'; pkt[3] = '1';
      pkt[4] = 0; pkt[5] = 0; pkt[6] = 0; pkt[7] = 89;
      for (int i = 0; i < 8; i++) pkt[8 + i] = (byte)(captureMs >>> (56 - 8 * i));
      System.arraycopy(frame, 0, pkt, 16, FRAME_LEN);
      out.write(pkt);
      out.flush();
      return true;
    } catch (Throwable ignored) {
      return false;
    } finally {
      try { socket.close(); } catch (Throwable ignored) {}
    }
  }
}
