package kr.gen5w.portable;

/**
 * Display and touch geometry controller for HKMC_GPM (Android Auto).
 *
 * Supports two clean modes:
 * 1. Stock V039 GAL 1.4.1 static mode (default when dynamic resize is disabled or
 *    unconfirmed): enforces immutable session geometry (split=1240x720 + rightMargin 680,
 *    full=1920x720) and never stretches or silently reconnects on INFO toggles.
 * 2. GAL 1.6+ dynamic UpdateUiConfigRequest (0x8009/0x800A) mode (opt-in): on a
 *    1920x1080 coded session, keeps 1920x720 1:1 non-stretched projection while
 *    negotiating right insets (0 <-> 680) across INFO toggles, blocking touch input
 *    until ACK arrives and rolling back to static behavior on 1500 ms timeout.
 */
public final class GpmDisplayCoordinator {
    public enum Capability {
        GAL_1_4_1_STATIC_ONLY,
        GAL_1_6_UI_CONFIG_DYNAMIC
    }

    public static final int SPLIT_ACTIVE_W = 1240;
    public static final int FULL_ACTIVE_W = 1920;
    public static final int ACTIVE_H = 720;
    public static final int SPLIT_RIGHT_MARGIN = 680;

    public static final int SPLIT_CODED_W = 1280;
    public static final int SPLIT_CODED_H = 720;
    public static final int SPLIT_WIDTH_MARGIN = 40;

    public static final int FULL_CODED_W = 1920;
    public static final int FULL_CODED_H = 1080;
    public static final int FULL_HEIGHT_MARGIN = 360;

    public static final long ACK_TIMEOUT_MS = 1500L;

    public static final String REASON_STATIC_ONLY = "gal_1_4_1_static_only";
    public static final String REASON_DYNAMIC_ACTIVE = "gal_1_6_dynamic_ui_config";
    public static final String REASON_DYNAMIC_TIMEOUT = "gal_1_6_ack_timeout";

    public static final class Decision {
        public final long generation;
        public final long serial;
        public final boolean sameSessionResize;
        public final Capability capability;
        public final String reason;
        public final int surfaceWidth;
        public final int surfaceHeight;
        public final int rightMargin;
        public final int rightInset;
        public final int touchMaxX;
        public final boolean sendUiConfig;
        public final boolean inputBlocked;

        Decision(long generation, long serial, boolean sameSessionResize, Capability capability,
                String reason, int surfaceWidth, int surfaceHeight, int rightMargin,
                int rightInset, int touchMaxX, boolean sendUiConfig, boolean inputBlocked) {
            this.generation = generation;
            this.serial = serial;
            this.sameSessionResize = sameSessionResize;
            this.capability = capability;
            this.reason = reason;
            this.surfaceWidth = surfaceWidth;
            this.surfaceHeight = surfaceHeight;
            this.rightMargin = rightMargin;
            this.rightInset = rightInset;
            this.touchMaxX = touchMaxX;
            this.sendUiConfig = sendUiConfig;
            this.inputBlocked = inputBlocked;
        }
    }

    private long generation;
    private long serial;
    private long pendingSerial;
    private long ackedSerial;
    private long transitionStartMs = -1L;
    private boolean splitConfigured;
    private int codedW;
    private int codedH;
    private int widthMargin;
    private int heightMargin;
    private int activeW;
    private int activeH;
    private boolean visible;
    private boolean infoOpen;
    private float touchScaleX = 1.0f;
    private float touchScaleY = 1.0f;
    private boolean lowResFallback;
    private boolean dynamicRequested;
    private boolean nativeReady;
    private boolean dynamicTimedOut;
    private boolean inputBlocked;

    public synchronized void configureDynamic(boolean enabled, boolean nativeAvailable) {
        this.dynamicRequested = enabled;
        this.nativeReady = nativeAvailable;
        if (!enabled || !nativeAvailable) {
            this.inputBlocked = false;
            this.pendingSerial = this.ackedSerial;
            this.transitionStartMs = -1L;
        }
    }

    public synchronized void beginSession(boolean splitConfigured) {
        this.generation++;
        this.serial = 0L;
        this.pendingSerial = 0L;
        this.ackedSerial = 0L;
        this.transitionStartMs = -1L;
        this.splitConfigured = splitConfigured;
        this.activeW = splitConfigured ? SPLIT_ACTIVE_W : FULL_ACTIVE_W;
        this.activeH = ACTIVE_H;
        this.codedW = splitConfigured ? SPLIT_CODED_W : FULL_CODED_W;
        this.codedH = splitConfigured ? SPLIT_CODED_H : FULL_CODED_H;
        this.widthMargin = splitConfigured ? SPLIT_WIDTH_MARGIN : 0;
        this.heightMargin = splitConfigured ? 0 : FULL_HEIGHT_MARGIN;
        this.visible = false;
        this.infoOpen = false;
        this.touchScaleX = 1.0f;
        this.touchScaleY = 1.0f;
        this.lowResFallback = false;
        this.dynamicTimedOut = false;
        this.inputBlocked = false;
    }

    public synchronized void onSourceVideoConfig(int codedW, int codedH, int widthMargin, int heightMargin) {
        if (generation == 0L) return;
        this.codedW = Math.max(0, codedW);
        this.codedH = Math.max(0, codedH);
        this.widthMargin = Math.max(0, widthMargin);
        this.heightMargin = Math.max(0, heightMargin);
        int derivedW = this.codedW - this.widthMargin;
        int derivedH = this.codedH - this.heightMargin;
        if (derivedW > 0 && derivedH > 0) {
            this.activeW = Math.min(derivedW, splitConfigured ? SPLIT_ACTIVE_W : FULL_ACTIVE_W);
            this.activeH = Math.min(derivedH, ACTIVE_H);
        } else {
            this.activeW = splitConfigured ? SPLIT_ACTIVE_W : FULL_ACTIVE_W;
            this.activeH = ACTIVE_H;
        }

        // Matches V039 GalConnectionSession.onSourceVideoConfigChanged scaling table.
        if (splitConfigured) {
            if (this.codedW >= 1280) {
                touchScaleX = 1.0f;
                touchScaleY = 1.0f;
            } else if (this.codedW >= 800) {
                touchScaleX = 0.64f;
                touchScaleY = 0.64f;
            }
        } else {
            if (this.codedW >= 1920) {
                touchScaleX = 1.0f;
                touchScaleY = 1.0f;
            } else if (this.codedW >= 1280) {
                touchScaleX = 0.667f;
                touchScaleY = 0.667f;
            } else if (this.codedW >= 800) {
                touchScaleX = 0.64f;
                touchScaleY = 0.64f;
                lowResFallback = true;
            }
        }
    }

    public synchronized Decision onInfoPanelChanged(boolean infoOpen) {
        return onInfoPanelChanged(infoOpen, -1L);
    }

    public synchronized Decision onInfoPanelChanged(boolean infoOpen, long nowMs) {
        this.serial++;
        this.infoOpen = infoOpen;
        if (sameSessionResizeSupported()) {
            int inset = infoOpen ? SPLIT_RIGHT_MARGIN : 0;
            this.pendingSerial = this.serial;
            this.transitionStartMs = nowMs;
            this.inputBlocked = true;
            return new Decision(
                    generation,
                    serial,
                    true,
                    Capability.GAL_1_6_UI_CONFIG_DYNAMIC,
                    REASON_DYNAMIC_ACTIVE,
                    FULL_ACTIVE_W,
                    ACTIVE_H,
                    0,
                    inset,
                    infoOpen ? SPLIT_ACTIVE_W : FULL_ACTIVE_W,
                    true,
                    true);
        }
        int surfaceWidth = splitConfigured ? SPLIT_ACTIVE_W : FULL_ACTIVE_W;
        int rightMargin = (splitConfigured && infoOpen) ? SPLIT_RIGHT_MARGIN : 0;
        String reason = dynamicTimedOut ? REASON_DYNAMIC_TIMEOUT : REASON_STATIC_ONLY;
        return new Decision(
                generation,
                serial,
                false,
                Capability.GAL_1_4_1_STATIC_ONLY,
                reason,
                surfaceWidth,
                ACTIVE_H,
                rightMargin,
                0,
                surfaceWidth,
                false,
                false);
    }

    public synchronized boolean onUiConfigAck(long ackedRequestSerial) {
        if (generation == 0L || ackedRequestSerial <= 0L) return false;
        if (ackedRequestSerial > serial) return false;
        if (ackedRequestSerial > ackedSerial) ackedSerial = ackedRequestSerial;
        if (ackedSerial >= pendingSerial) {
            inputBlocked = false;
            transitionStartMs = -1L;
            return true;
        }
        return false;
    }

    public synchronized boolean onUiConfigAckLatest() {
        return onUiConfigAck(pendingSerial);
    }

    /** Returns true if an in-flight dynamic UI config request timed out and rolled back to static mode. */
    public synchronized boolean pollTransitionTimeout(long nowMs) {
        if (generation == 0L || pendingSerial <= ackedSerial) return false;
        if (!visible) {
            // Hidden Surface (rear camera / home): pause deadline rather than spuriously failing.
            transitionStartMs = nowMs;
            return false;
        }
        if (transitionStartMs < 0L) {
            transitionStartMs = nowMs;
            return false;
        }
        if (nowMs - transitionStartMs >= ACK_TIMEOUT_MS) {
            dynamicTimedOut = true;
            inputBlocked = false;
            pendingSerial = ackedSerial;
            transitionStartMs = -1L;
            return true;
        }
        return false;
    }

    public synchronized void onSurfaceVisible(boolean visible) {
        this.visible = visible;
    }

    public synchronized void endSession() {
        this.visible = false;
        this.infoOpen = false;
        this.lowResFallback = false;
        this.touchScaleX = 1.0f;
        this.touchScaleY = 1.0f;
        this.codedW = 0;
        this.codedH = 0;
        this.widthMargin = 0;
        this.heightMargin = 0;
        this.activeW = 0;
        this.activeH = 0;
        this.pendingSerial = 0L;
        this.ackedSerial = 0L;
        this.transitionStartMs = -1L;
        this.dynamicTimedOut = false;
        this.inputBlocked = false;
    }

    public synchronized float clampTouchX(float x) {
        if (generation == 0L || !visible || inputBlocked || Float.isNaN(x) || Float.isInfinite(x)) return 0.0f;
        float limit;
        if (sameSessionResizeSupported()) {
            limit = infoOpen ? (float) SPLIT_ACTIVE_W : (float) FULL_ACTIVE_W;
        } else {
            limit = splitConfigured ? (float) SPLIT_ACTIVE_W : (float) FULL_ACTIVE_W;
        }
        float scaled = x * touchScaleX;
        if (scaled < 0.0f) return 0.0f;
        return scaled > limit ? limit : scaled;
    }

    public synchronized float clampTouchY(float y) {
        if (generation == 0L || !visible || inputBlocked || Float.isNaN(y) || Float.isInfinite(y)) return 0.0f;
        float scaled = y * touchScaleY;
        if (scaled < 0.0f) return 0.0f;
        return scaled > (float) ACTIVE_H ? (float) ACTIVE_H : scaled;
    }

    public synchronized long generation() { return generation; }
    public synchronized long serial() { return serial; }
    public synchronized long pendingSerial() { return pendingSerial; }
    public synchronized long ackedSerial() { return ackedSerial; }
    public synchronized boolean splitConfigured() { return splitConfigured; }
    public synchronized int codedWidth() { return codedW; }
    public synchronized int codedHeight() { return codedH; }
    public synchronized int widthMargin() { return widthMargin; }
    public synchronized int heightMargin() { return heightMargin; }
    public synchronized int activeWidth() { return activeW; }
    public synchronized int activeHeight() { return activeH; }
    public synchronized boolean isVisible() { return visible; }
    public synchronized boolean isInfoOpen() { return infoOpen; }
    public synchronized boolean isInputBlocked() { return inputBlocked; }
    public synchronized boolean isDynamicTimedOut() { return dynamicTimedOut; }
    public synchronized float touchScaleX() { return touchScaleX; }
    public synchronized float touchScaleY() { return touchScaleY; }
    public synchronized boolean lowResFallback() { return lowResFallback; }

    public synchronized boolean sameSessionResizeSupported() {
        return dynamicRequested && nativeReady && !dynamicTimedOut
                && codedW == FULL_CODED_W && codedH == FULL_CODED_H;
    }
}
