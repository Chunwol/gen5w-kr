package kr.gen5w.portable;

/**
 * Diagnostic only. The stock AirPlay receiver logs a SETUP request's stream list
 * ("Setting up session ... {streams ...}") only when its AirPlayReceiverCore log
 * category is at verbose (20); the compiled default is notice (50), so a session in
 * which the phone never asks for an audio stream leaves no trace (2026-12-22 drive).
 * Raise only that one category for the life of a CarPlay session and restore the
 * stock default when the session ends. Never touches screen, jitter or HTTP
 * categories. Every failure is reported and otherwise ignored.
 */
final class CarPlaySetupLog {
  private static final String VERBOSE = "AirPlayReceiverCore:level=verbose";
  private static final String STOCK = "AirPlayReceiverCore:level=notice";
  private static boolean raised;
  private CarPlaySetupLog() {}

  static synchronized void sessionCreated() {
    if (raised) return;
    int rc = apply(VERBOSE);
    raised = rc == 0;
    kr.gen5w.diag.DebugTrace.event("cp.log.setup", 1, rc);
  }

  static synchronized void sessionFinalized() {
    if (!raised) return;
    int rc = apply(STOCK);
    raised = false;
    kr.gen5w.diag.DebugTrace.event("cp.log.setup", 0, rc);
  }

  private static int apply(String rule) {
    try { return Hook.logControlNative(rule); }
    catch (Throwable unavailable) {
      // Older hook library without the bridge: keep stock logging.
      kr.gen5w.diag.SafeDiagnostic.failure("cp.log.setup", unavailable);
      return -100;
    }
  }
}
