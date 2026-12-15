package kr.gen5w.portable;

import java.util.concurrent.atomic.AtomicLong;

/** Managed half of the native three-boundary commit. UI calls update on main;
 * the owner serializes this instance with create/Delete and the command thread.
 * JNI remains the authority for frame/crop identity and synchronous HID leases.
 */
public final class DipoDisplayCoordinator {
  public interface NativePort {
    long[] snapshot();
    boolean desire(int area);
    boolean layout(long[] label,int width,int height);
    boolean input(Object service,long generation,long serial,float x,float y,boolean press);
    boolean surface(Object surface,long epoch);
    int poll();
  }
  public interface Presentation {
    int width();
    int height();
    default boolean layoutFits(int w,int h) { return width() == w && height() == h; }
    void resize(int width,int height);
    void failed();
    void recover();
  }
  private static final AtomicLong epochs = new AtomicLong();
  private final NativePort nativePort;
  private final Presentation view;
  private final Object service;
  /** Native fails an unanswered transition after 5 s, but only while frames tick it; a session that is
   * negotiated yet suspended (no display UUID) or silent never ticks. Without a bound, press events
   * would be consumed and dropped for as long as the phase stays "waiting". Native deadline + margin. */
  static final long WAIT_LIMIT_MS = 7000;
  static final int SNAPSHOT_LENGTH = 15;
  private static final int FRAME_READY = 14;
  private boolean visible, intentKnown, negotiated, failed, reported, pressed, liftRequired, reportingFailure;
  private long generation, pressGeneration, pressSerial, lastNow = -1;
  private long waitingSince = -1, waitingGeneration, waitingSerial;
  private boolean timeoutRecovery;
  private long timeoutGeneration, timeoutSerial, timeoutRetrySince = -1;
  private long inputEpoch;
  private float pressX,pressY;

  public DipoDisplayCoordinator(NativePort nativePort,Presentation view,Object service) {
    if (nativePort == null || view == null || service == null) throw new NullPointerException();
    this.nativePort = nativePort; this.view = view; this.service = service;
  }
  private static boolean shape(long[] s) { return s != null && s.length == SNAPSHOT_LENGTH; }
  private static int area(int width,int height) {
    return height == 720 ? (width == 1920 ? 0 : width == 1280 ? 1 : -1) : -1;
  }
  private static boolean header(long[] s) {
    return s[0] > 0 && s[1] > 0 && s[6] == s[0] && s[7] == s[1] &&
        s[5] == 1 && (s[8] == 1280 || s[8] == 1920) && s[9] == 720 &&
        s[10] == 0 && s[11] == 0 && s[13] == 720 &&
        (s[4] == 0 || s[4] == 1) && s[12] == (s[4] == 0 ? 1920 : 1280) && s[12] <= s[8];
  }
  private void reject() {
    failed = true; intentKnown = false; liftRequired = pressed;
    timeoutRecovery = false; timeoutRetrySince = -1;
  }
  /** Presentation adapter could not apply a verified layout; close input too. */
  public void abort() {
    // Presentation.failed() may acknowledge this callback by calling abort().
    // Preserve its qualified timeout retry; an independent UI failure cancels it.
    if (!reportingFailure) reject();
    cancel();
  }
  public long inputEpoch() { return inputEpoch; }
  public boolean isDynamicManaged() { return negotiated && !failed; }
  public boolean blocksStockTouch() { return negotiated && failed; }
  private void reportFailure() {
    if (failed && !reported) {
      reported = true; cancel(); reportingFailure = true;
      try { view.failed(); } finally { reportingFailure = false; }
    }
  }
  public boolean cancel() {
    if (!pressed) { liftRequired = false; return true; }
    if (!nativePort.input(service,pressGeneration,pressSerial,pressX,pressY,false)) {
      liftRequired = true; return false;
    }
    pressed = false; liftRequired = false; inputEpoch++; return true;
  }
  public void surface(Object surface) {
    cancel(); // even a failed lift may be retried while native presentation is suspended
    inputEpoch++;
    long epoch = epochs.incrementAndGet();
    if (epoch <= 0 || !nativePort.surface(surface,epoch)) reject();
    visible = surface != null;
    intentKnown = false;
  }
  public void pause() { surface(null); }

  /** A Java wait can expire while native is suspended awaiting /info. A later
   * queued frame with this exact label proves presentation can be completed;
   * it does not yet authorize input or another area command. */
  private void recoverTimedOutPresentation(long[] s,long now) {
    if (!failed || !timeoutRecovery || !visible || !negotiated) return;
    if (s[0] != timeoutGeneration || s[1] != timeoutSerial) {
      timeoutRecovery = false; return;
    }
    if (!header(s) || s[FRAME_READY] != 1 || (s[2] != 1 && s[2] != 2)) return;
    if (!cancel()) return;
    int width = (int)s[12], height = (int)s[13];
    if (s[2] == 2 && view.layoutFits(width,height)) {
      failed = reported = false; timeoutRecovery = false;
      timeoutRetrySince = -1; waitingSince = -1; inputEpoch++;
      view.recover();
      return;
    }
    if (timeoutRetrySince < 0) timeoutRetrySince = now;
    if (now - timeoutRetrySince >= WAIT_LIMIT_MS) {
      timeoutRecovery = false; return;
    }
    if (!view.layoutFits(width,height)) view.resize(width,height);
    else if (s[2] == 1) nativePort.layout(s.clone(),width,height);
  }

  public void update(int parentWidth,int parentHeight,long now) {
    long[] s = nativePort.snapshot();
    if (!shape(s)) { reject(); }
    else {
      if (s[0] > 0 && s[0] != generation) {
        boolean recover = failed;
        generation = s[0];
        // Native new-session ownership discards the previous HID state.
        negotiated = false;
        pressed = liftRequired = false;
        failed = reported = false; inputEpoch++;
        timeoutRecovery = false; timeoutRetrySince = -1;
        if (recover) view.recover();
      }
      negotiated = s[5] == 1;
      if (lastNow >= 0 && now < lastNow) reject();
      lastNow = now;
      if (s[2] == 3) reject();
      // A usable header that never commits (native suspended, or no frames to tick its deadline)
      // must not keep accepting input forever. The presentation retains its
      // last dimensions until a verified recovery or Surface teardown.
      if (!failed && visible && negotiated && s[2] == 1 && header(s)) {
        if (waitingSince < 0 || waitingGeneration != s[0] || waitingSerial != s[1]) {
          waitingSince = now; waitingGeneration = s[0]; waitingSerial = s[1];
        } else if (now - waitingSince >= WAIT_LIMIT_MS) {
          reject();
          timeoutRecovery = true; timeoutGeneration = s[0]; timeoutSerial = s[1];
        }
      } else waitingSince = -1;
      recoverTimedOutPresentation(s,now);
      int desired = area(parentWidth,parentHeight);
      intentKnown = visible && desired >= 0 && !failed;
      if (!intentKnown) cancel();
      if (liftRequired && !cancel()) { reportFailure(); return; }
      if (intentKnown && s[3] != desired) {
        // Failed lift must not permit a view-area command or a new press.
        liftRequired = pressed;
        if (!cancel()) { intentKnown = false; return; }
        nativePort.desire(desired);
      }
      if (visible && !failed && negotiated && header(s) && (s[2] == 1 || s[2] == 2)) {
        int width = (int)s[12], height = (int)s[13];
        // Desired may have changed while the phone still owes the initial area.
        // Commit that pending header first; otherwise the single-flight command
        // can never advance. setLayoutParams itself is NOT a layout ack.
        if (!view.layoutFits(width,height)) {
          // Wait for a frame with the new crop before changing the dimensions of the visible Surface.
          if (s[FRAME_READY] == 1) view.resize(width,height);
        } else if (s[2] == 1) nativePort.layout(s.clone(),width,height);
      }
    }
    reportFailure();
  }
  public boolean touch(float x,float y,boolean press) {
    if (!press) return cancel(); // lift uses the last accepted source coordinates
    if (!visible || !intentKnown || !negotiated || failed || liftRequired ||
        Float.isNaN(x) || Float.isInfinite(x) || Float.isNaN(y) || Float.isInfinite(y)) return false;
    long[] s = nativePort.snapshot();
    if (!shape(s) || s[0] != generation || !header(s) || s[2] != 2 || s[3] != s[4] ||
        !view.layoutFits((int)s[12],(int)s[13]) ||
        x < 0 || y < 0 || x >= s[12] || y >= s[13]) return false;
    if (!nativePort.input(service,s[0],s[1],x,y,true)) return false;
    pressed = true; pressGeneration = s[0]; pressSerial = s[1]; pressX = x; pressY = y;
    return true;
  }
  /** Dedicated worker only. No view mutation and no native Create/Delete. */
  public void poll() {
    if (visible && intentKnown && negotiated && !failed && !liftRequired && nativePort.poll() < 0) reject();
  }
}
