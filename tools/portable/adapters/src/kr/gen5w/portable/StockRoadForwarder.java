package kr.gen5w.portable;

import android.content.Context;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.SystemClock;
import java.io.File;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;

/**
 * Sends the road the stock navigation engine has matched the car to from com.mnsoft.navi to CoreService, over the
 * local socket the stock lanes use: "SRD1" + be32(length) + be64(capture ms) + be32(status) [+ 14 x be64, status 0].
 *
 * Runs only while the phone guides and the core asks for it, and not before the engine has talked to the cluster for a
 * while: the engine must have made its position object itself. If the process ever dies inside the query, the note kept
 * in a mapped file (it outlives a crash) switches the query off until another build is installed.
 */
final class StockRoadForwarder {
  static final int SWITCHED_OFF = -10;
  private static final String SOCKET = "gen5wkr.aa.tbt";
  private static final long POLL_MS = 250L, REPEAT_MS = 1000L, STATUS_REPEAT_MS = 10000L, ENGINE_SETTLE_MS = 15000L;
  /** {magic, build, inside a query, crashes}. */
  private static final int NOTE_MAGIC = 0x47355244, NOTE_BYTES = 16;

  private static final Object LOCK = new Object();
  private static long wantedUntilMs;
  private static long engineSeenMs = -1L;
  private static boolean started;

  private StockRoadForwarder() {}

  /** Any call the engine makes to the cluster shows that it is up. */
  static void engineSeen() {
    if (engineSeenMs >= 0L) return;
    synchronized (LOCK) {
      if (engineSeenMs < 0L) engineSeenMs = SystemClock.elapsedRealtime();
    }
  }

  /** The engine is starting or has ended (the unit goes off, the map card dropped out): it gets its settle time again. */
  static void engineGone() {
    synchronized (LOCK) { engineSeenMs = -1L; }
  }

  /** The core's lease: ask the engine until {@code untilMs}; 0 stops. */
  static void want(final Context context, long untilMs, final int build) {
    synchronized (LOCK) {
      wantedUntilMs = untilMs;
      if (untilMs <= 0L || context == null) return;
      if (!started) {
        started = true;
        Thread t = new Thread(new Runnable() {
          public void run() { loop(openNote(context, build)); }
        }, "gen5w-stock-road");
        t.setDaemon(true);
        t.start();
      }
      LOCK.notifyAll();
    }
  }

  /** Mapped crash note, or null when it cannot be kept (then nothing is asked). */
  static MappedByteBuffer openNote(Context context, int build) {
    RandomAccessFile file = null;
    try {
      file = new RandomAccessFile(new File(context.getFilesDir(), "gen5wkr-stock-road"), "rw");
      if (file.length() != NOTE_BYTES) {
        // Written, not only made longer: on a full disk that fails here, the first write into a mapped hole would
        // kill the process (SIGBUS).
        file.setLength(0);
        file.write(new byte[NOTE_BYTES]);
        file.getFD().sync();
      }
      MappedByteBuffer note = file.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, NOTE_BYTES);
      checkNote(note, build);
      return note;
    } catch (Throwable unavailable) {
      return null;
    } finally {
      try { if (file != null) file.close(); } catch (Throwable ignored) {}
    }
  }

  static void checkNote(java.nio.ByteBuffer note, int build) {
    if (note.getInt(0) != NOTE_MAGIC || note.getInt(4) != build) {
      note.putInt(0, NOTE_MAGIC); note.putInt(4, build); note.putInt(8, 0); note.putInt(12, 0);
    } else if (note.getInt(8) != 0) {
      note.putInt(8, 0); note.putInt(12, note.getInt(12) + 1);
    }
  }

  static boolean allowed(java.nio.ByteBuffer note) { return note != null && note.getInt(12) == 0; }

  private static void loop(MappedByteBuffer note) {
    long[] now = new long[NaviPosition.VALUES], sent = null;
    long sentMs = 0L;
    int sentStatus = Integer.MIN_VALUE;
    boolean ended = !allowed(note);
    while (true) {
      try {
        long t = waitForWork();
        int status = SWITCHED_OFF;
        if (!ended) {
          note.putInt(8, 1);
          try { status = NaviPosition.query(now); }
          finally { note.putInt(8, 0); }
          ended = status == NaviPosition.OTHER_ENGINE || status == NaviPosition.OVERRUN;
        }
        boolean ok = status == NaviPosition.OK;
        if (due(ok, status, now, sentStatus, sent, t - sentMs) && send(packet(t, status, ok ? now : null))) {
          sentMs = t;
          sentStatus = status;
          sent = ok ? now.clone() : null;
        }
        if (status == NaviPosition.NOT_READY) engineGone();
        Thread.sleep(ended ? STATUS_REPEAT_MS : POLL_MS);
      } catch (UnsatisfiedLinkError old) {
        ended = true;
      } catch (Throwable again) {
        try { Thread.sleep(STATUS_REPEAT_MS); } catch (InterruptedException ignored) {}
      }
    }
  }

  /** At once for another road, direction or status, else once a second (a status alone: every 10 s). */
  static boolean due(boolean ok, int status, long[] now, int sentStatus, long[] sent, long sinceMs) {
    if (status != sentStatus) return true;
    if (!ok) return sinceMs >= STATUS_REPEAT_MS;
    return sent == null || sinceMs >= REPEAT_MS || now[NaviPosition.LINK] != sent[NaviPosition.LINK]
        || now[NaviPosition.PARCEL] != sent[NaviPosition.PARCEL]
        || now[NaviPosition.DIRECTION] != sent[NaviPosition.DIRECTION];
  }

  private static long waitForWork() throws InterruptedException {
    synchronized (LOCK) {
      while (true) {
        long t = SystemClock.elapsedRealtime();
        if (wantedUntilMs <= t) LOCK.wait();
        else if (engineSeenMs < 0L) LOCK.wait(1000L);
        else if (t - engineSeenMs < ENGINE_SETTLE_MS) LOCK.wait(ENGINE_SETTLE_MS - (t - engineSeenMs));
        else return t;
      }
    }
  }

  static byte[] packet(long captureMs, int status, long[] values) {
    java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(8 + 12 + (values == null ? 0 : 8 * values.length));
    b.put((byte) 'S').put((byte) 'R').put((byte) 'D').put((byte) '1').putInt(b.capacity() - 8);
    b.putLong(captureMs).putInt(status);
    if (values != null) for (long v : values) b.putLong(v);
    return b.array();
  }

  private static boolean send(byte[] packet) {
    LocalSocket socket = new LocalSocket();
    try {
      socket.connect(new LocalSocketAddress(SOCKET)); // before setSoTimeout, see StockLaneForwarder
      socket.setSoTimeout(300);
      OutputStream out = socket.getOutputStream();
      out.write(packet);
      out.flush();
      return true;
    } catch (Throwable ignored) {
      return false;
    } finally {
      try { socket.close(); } catch (Throwable ignored) {}
    }
  }
}
