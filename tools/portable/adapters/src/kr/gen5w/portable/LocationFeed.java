package kr.gen5w.portable;

import com.tcc.iap2.IIap2Listener;
import com.tcc.iap2.Iap2NotiMsg;
import kr.gen5w.dipo.RelayBridge;

/**
 * Keeps the car's GPS going to the phone after wireless CarPlay has moved to Wi-Fi.
 *
 * The phone asks for it (notification 10) on the first Bluetooth link only. In the car's logs
 * (2026-12-20 to 12-31) the stock feed survived the move in some connections and then ran for the
 * whole drive; in the others the request was cancelled (11) at the move or never came, and nothing
 * started it again, so a phone without a fix of its own got no position from the car.
 *
 * Three seconds after the Wi-Fi link is identified, a feed that is not running is started once
 * through the stock listener, exactly as the phone's own request would do it. A later stop from the
 * phone is obeyed, the stock code ends the feed with the session, and wired CarPlay is untouched.
 */
public final class LocationFeed {
  static final int IDENTIFIED = 0, START = 10, STOP = 11;
  static final long SETTLE_MS = 3000L;
  /** What the car offers in its identification: GPGGA, GPRMC, PASCD. */
  private static final int[] SENTENCES = {1, 2, 4};

  /** Mirrors the stock feed: only a start, a stop or the end of a session changes it. */
  private static boolean running;
  /** The running feed was started here, so the phone may still ask for its own. */
  private static boolean ours;
  private static Iap2NotiMsg asked;
  private static long checkedSession = -1L;

  private LocationFeed() {}

  /** The stock code ends the feed with the session. */
  static synchronized void finalized() { running = false; ours = false; }

  /**
   * The phone asks although the feed started here is running. The stock start does not expect that: it would add its
   * vehicle listener a second time and take only one away at the end, so that feed has to be stopped first.
   */
  static synchronized boolean stopsFirst(int what, Object message) {
    if (what != START || message == null || !running || !ours) return false;
    ours = false;
    return true;
  }

  /** Every notification for DiPO's listener, after the stock code has had it. */
  static void notified(final Object listener, int what, boolean dropped, Object message) {
    if (what != START && what != STOP && !(what == IDENTIFIED && dropped)) return;
    try {
      if (what == IDENTIFIED) { later(listener); return; }
      synchronized (LocationFeed.class) {
        // The stock handler ignores a start without a message.
        if (what == START && message == null) return;
        running = what == START;
        if (!running) ours = false;
        if (running) asked = (Iap2NotiMsg)message;
      }
      log(what == START ? "started" : "stopped");
    } catch (Throwable failure) {
      kr.gen5w.diag.SafeDiagnostic.failure("dipo.location", failure);
    }
  }

  private static void later(final Object listener) {
    final long session = RelayBridge.wirelessSession();
    synchronized (LocationFeed.class) {
      if (session < 0 || session == checkedSession) return;
      checkedSession = session;
    }
    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
      public void run() { check(listener, session); }
    }, SETTLE_MS);
  }

  private static void check(Object listener, long session) {
    try {
      if (RelayBridge.wirelessSession() != session) { log("session-over"); return; }
      Iap2NotiMsg request;
      synchronized (LocationFeed.class) {
        if (running) { log("kept"); return; }
        ours = true;
        request = asked;
      }
      log(request == null ? "resume-default" : "resume-asked");
      if (request == null) {
        request = new Iap2NotiMsg();
        for (int id : SENTENCES) request.getItemGroup().addObject(id);
      }
      ((IIap2Listener)listener).notify(START, 0, 0, request);
    } catch (Throwable failure) {
      kr.gen5w.diag.SafeDiagnostic.failure("dipo.location", failure);
    }
  }

  private static void log(String result) {
    android.util.Log.i("Gen5wWireless", "path=dipo event=location result=" + result);
  }
}
