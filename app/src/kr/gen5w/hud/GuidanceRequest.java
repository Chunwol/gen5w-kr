package kr.gen5w.hud;

import java.util.Arrays;

/** Native route-component discovery, initial settle, and bounded Stop+Start
 * recovery if CarPlay sends no 0x78/0x79/0x7a data. Serialized internally
 * so binder callbacks and the main retry loop cannot race.
 */
public final class GuidanceRequest {
    public static final long INITIAL_SETTLE_MS = 1000L;
    public static final long STOP_TO_START_DELAY_MS = 200L;
    public static final long DISCOVERY_RETRY_MS = 500L;
    private static final long[] DISCOVERY_BACKOFF_MS = { 1000L, 2000L, 5000L, 15000L, 30000L };
    public static final long[] RETRY_BACKOFF_MS = { 2000L, 6000L, 15000L };

    public interface Backend {
        int count() throws Exception;
        int components(int[] ids, String[] names) throws Exception;
        boolean start(String[] names) throws Exception;
    }
    public interface LookupBackend extends Backend {
        int componentId(String name) throws Exception;
    }
    public interface ReviewedOemBackend extends LookupBackend {
        boolean canonicalFallbackAllowed() throws Exception;
    }
    public interface StopBackend extends ReviewedOemBackend {
        boolean stop(String[] names) throws Exception;
    }
    public static final class Step {
        public final boolean done;
        public final long nextDelayMs;
        public final int attempt;
        public Step(boolean done, long nextDelayMs, int attempt) {
            this.done = done;
            this.nextDelayMs = nextDelayMs;
            this.attempt = attempt;
        }
    }
    public static boolean reviewedCanonicalProfile(String product) {
        if (product == null) return false;
        // Shared V039 policy: model, market and build date do not restrict this fallback.
        for (String part : product.split("\\.", -1)) {
            if ("V039".equals(part)) return true;
        }
        return false;
    }
    private long successfulEpoch = -1;
    private long confirmedEpoch = -1;
    private long recoveryEpoch = -1;
    private long freshStartEpoch = -1;
    private String[] lastNames;
    private int retryCount;
    private int discoveryRetryCount;
    private boolean pendingStartAfterStop;
    private boolean stopAccepted;

    private long nextDiscoveryRetryMs() {
        int index = Math.min(discoveryRetryCount, DISCOVERY_BACKOFF_MS.length - 1);
        discoveryRetryCount++;
        return DISCOVERY_BACKOFF_MS[index];
    }

    public synchronized void confirmData(long epoch) {
        if (epoch >= 0) confirmedEpoch = epoch;
    }
    public synchronized boolean isConfirmed(long epoch) {
        return epoch >= 0 && confirmedEpoch == epoch && freshStartEpoch != epoch && !pendingStartAfterStop;
    }
    public synchronized boolean isStarted(long epoch) {
        return epoch >= 0 && successfulEpoch == epoch;
    }
    public synchronized boolean isRestartPending(long epoch) {
        return epoch >= 0 && recoveryEpoch == epoch && pendingStartAfterStop;
    }
    /** Authentication or expiry invalidates a prior subscription confirmation.
     * Preserve an outstanding Stop obligation: it must still be paired with Start. */
    public synchronized void requestAgain(long epoch) {
        if (epoch < 0 || epoch < successfulEpoch || epoch < recoveryEpoch
                || epoch < confirmedEpoch || epoch < freshStartEpoch) return;
        freshStartEpoch = epoch;
        discoveryRetryCount = 0;
        if (confirmedEpoch == epoch) confirmedEpoch = -1;
        if (recoveryEpoch == epoch) {
            retryCount = 0;
            if (pendingStartAfterStop) return;
        }
        if (successfulEpoch == epoch) successfulEpoch = -1;
        if (recoveryEpoch == epoch) { retryCount = 0; lastNames = null; }
    }
    public synchronized void reset() {
        successfulEpoch = -1;
        confirmedEpoch = -1;
        recoveryEpoch = -1;
        freshStartEpoch = -1;
        lastNames = null;
        retryCount = 0;
        discoveryRetryCount = 0;
        pendingStartAfterStop = false;
        stopAccepted = false;
    }
    public synchronized boolean ensure(long epoch, Backend backend) throws Exception {
        if (epoch < 0) return false;
        if (successfulEpoch == epoch && freshStartEpoch != epoch) return true;
        int count = backend.count();
        if (count <= 0 || count > 16) return false;
        int[] ids = new int[count]; Arrays.fill(ids,-1);
        String[] names = new String[count];
        int received = backend.components(ids,names);
        // V039's stock DiPO requests this canonical component directly.
        // Its native-list parser can return zero despite count=1. A zero from
        // name->id is also ambiguous (component zero or unavailable). Request
        // only the single advertised OEM component and require start acceptance;
        // never select a fallback for an absent or ambiguous advertisement.
        if (received == 0 && count == 1 && backend instanceof LookupBackend) {
            String name = "RouteGuidanceComponent0";
            int id = ((LookupBackend)backend).componentId(name);
            boolean reviewed = id == 0 && backend instanceof ReviewedOemBackend
                    && ((ReviewedOemBackend)backend).canonicalFallbackAllowed();
            if ((id > 0 && id <= 65535) || (id == 0 && reviewed)) {
                ids[0] = id;
                names[0] = name;
                received = 1;
            }
        }
        if (received <= 0 || received > count) return false;
        for (int i = 0; i < received; i++) {
            if (ids[i] < 0 || ids[i] > 65535 || names[i] == null
                    || names[i].length() == 0 || names[i].length() > 128) return false;
            for (int j = 0; j < i; j++) if (ids[j] == ids[i] || names[j].equals(names[i])) return false;
        }
        String[] selected = Arrays.copyOf(names, received);
        if (!backend.start(selected)) return false;
        successfulEpoch = epoch;
        if (freshStartEpoch == epoch) freshStartEpoch = -1;
        lastNames = selected;
        return true;
    }
    public synchronized Step step(long epoch, Backend backend) throws Exception {
        if (epoch < 0) return new Step(true, -1L, 0);
        if (isConfirmed(epoch)) {
            return new Step(true, -1L, retryCount);
        }
        if (recoveryEpoch != epoch) {
            recoveryEpoch = epoch;
            lastNames = null;
            retryCount = 0;
            discoveryRetryCount = 0;
            pendingStartAfterStop = false;
            stopAccepted = false;
        }
        if (successfulEpoch != epoch) {
            if (!ensure(epoch, backend)) return new Step(false, nextDiscoveryRetryMs(), 0);
            discoveryRetryCount = 0;
            return new Step(false, RETRY_BACKOFF_MS[0], 0);
        }
        if (pendingStartAfterStop) {
            // Stop creates an obligation to restore the subscription. A late
            // notification, rejected Start or exception must not abandon it.
            if (lastNames == null) return new Step(false, DISCOVERY_RETRY_MS, retryCount);
            if (!stopAccepted) {
                if (!(backend instanceof StopBackend)) {
                    stopAccepted = true;
                } else if (!((StopBackend) backend).stop(lastNames)) {
                    return new Step(false, DISCOVERY_RETRY_MS, retryCount);
                }
                stopAccepted = true;
                return new Step(false, STOP_TO_START_DELAY_MS, retryCount);
            }
            if (!backend.start(lastNames))
                return new Step(false, DISCOVERY_RETRY_MS, retryCount);
            pendingStartAfterStop = false;
            stopAccepted = false;
            if (freshStartEpoch == epoch) freshStartEpoch = -1;
            if (confirmedEpoch == epoch) return new Step(true, -1L, retryCount);
            long nextDelay = retryCount < RETRY_BACKOFF_MS.length ? RETRY_BACKOFF_MS[retryCount] : -1L;
            return new Step(nextDelay < 0, nextDelay, retryCount);
        }
        if (retryCount >= RETRY_BACKOFF_MS.length || lastNames == null) {
            return new Step(true, -1L, retryCount);
        }
        retryCount++;
        // Binder may throw after the remote Stop already took effect.
        // Publish the restoration obligation before crossing that boundary.
        pendingStartAfterStop = true;
        stopAccepted = false;
        if (backend instanceof StopBackend) {
            try {
                stopAccepted = ((StopBackend) backend).stop(lastNames);
            } catch (Exception stopReplyLost) {
                // Stop may have reached the OEM before its binder reply was lost.
                // Keep the restoration obligation, but never issue a second Stop.
                stopAccepted = true;
            }
        }
        return new Step(false, stopAccepted ? STOP_TO_START_DELAY_MS : DISCOVERY_RETRY_MS, retryCount);
    }
}
