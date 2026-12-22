package kr.gen5w.portable;

/**
 * Diagnostic only. The stock AirPlay receiver logs a SETUP request's stream list
 * ("Setting up session ... {streams ...}") only when its AirPlayReceiverCore log
 * category is at verbose (20); the compiled default is notice (50), so a session in
 * which the phone never asks for an audio stream leaves no trace (2026-12-22 drive).
 * TccCarPlayAudioFeatures (default trace) logs at verbose the transport type and the
 * audio formats offered to the phone; the Wi-Fi formats are offered only for transport 1.
 * AirPlayReceiverServerHTTP at info logs one start line per request, never the body.
 * Raise only these for the life of a CarPlay session and restore the stock defaults
 * when the session ends. Never touches screen or jitter categories. Every failure is
 * reported and otherwise ignored.
 */
final class CarPlaySetupLog {
  /** The formats are built soon after the session is created, so that category goes first. */
  private static final String[] RAISED = {"TccCarPlayAudioFeatures:level=verbose",
      "AirPlayReceiverCore:level=verbose", "AirPlayReceiverServerHTTP:level=info"};
  private static final String[] STOCK = {"TccCarPlayAudioFeatures:level=trace",
      "AirPlayReceiverCore:level=notice", "AirPlayReceiverServerHTTP:level=notice"};
  private static boolean raised;
  private CarPlaySetupLog() {}

  static synchronized void sessionCreated() {
    if (raised) return;
    int rc = applyAll(RAISED);
    // A partly applied set must still be restored; only a missing bridge leaves nothing to undo.
    raised = rc != MISSING;
    kr.gen5w.diag.DebugTrace.event("cp.log.setup", 1, rc);
  }

  static synchronized void sessionFinalized() {
    if (!raised) return;
    int rc = applyAll(STOCK);
    raised = false;
    kr.gen5w.diag.DebugTrace.event("cp.log.setup", 0, rc);
  }

  private static final int MISSING = -100;

  /** Applies every rule; returns the first failure, or 0. */
  private static int applyAll(String[] rules) {
    int first = 0;
    for (String rule : rules) {
      int rc = apply(rule);
      if (rc == MISSING) return MISSING;
      if (first == 0) first = rc;
    }
    return first;
  }

  private static int apply(String rule) {
    try { return Hook.logControlNative(rule); }
    catch (Throwable unavailable) {
      // Older hook library without the bridge: keep stock logging.
      kr.gen5w.diag.SafeDiagnostic.failure("cp.log.setup", unavailable);
      return MISSING;
    }
  }
}
