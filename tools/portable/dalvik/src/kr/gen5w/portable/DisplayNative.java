package kr.gen5w.portable;

/** Process-local display bridge. No static initializer loads or installs it.
 * Caller serializes prepare/create, input/poll, and before/Delete/after.
 * prepare: 1 ready, 0 unchanged stock fallback, -1 ABORT native create.
 */
public final class DisplayNative {
    private DisplayNative() {}
    public static native int prepare(int initialArea);
    public static native int lastPrepareReason();
    /** Only for one-time initial negotiation fallback after completed Delete.
     * 1=stock passthrough ready, 0=not installed, -1=unsafe to change mode. */
    public static native int prepareLegacy();
    /** generation, serial, phase, desired, pending, negotiated,
     * headerGeneration, headerSerial, codedW,H, originX,Y, activeW,H. */
    public static native long[] snapshot();
    public static native boolean desire(int area);
    public static native boolean bindSurface(Object surface,long monotonicallyIncreasingTicket);
    public static native boolean layout(long[] immutableSnapshot,int observedWidth,int observedHeight);
    public static native boolean input(Object carPlayService,long generation,long serial,
                                        float localX,float localY,boolean press);
    public static native int poll();
    /** Screen streams the phone tore down so far; -1 when the native hooks are not active. */
    public static native int screenTeardowns();
    public static native boolean beforeDelete();
    public static native void afterDelete();

    /** AA dynamic display (GAL 1.6+ 0x8009/0x800A) process-local bindings. */
    public static native boolean aaNativeReady();
    public static native int aaUiAckCount();
    public static native boolean aaSendUiConfig(Object videoSink, int marginWidth, int marginHeight, int rightInset);
}
