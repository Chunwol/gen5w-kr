package kr.gen5w.hud;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import kr.gen5w.probe.Item;

/** One serialized route-guidance session. No Android dependencies. Only explicit
 * current-index selections are displayed; transitions invalidate cached turns.
 */
public final class GuidanceSession {
    public interface Sink { boolean turns(byte[] frame); }
    public interface LaneSink extends Sink { boolean lanes(byte[] frame); }
    public interface TbtSink extends LaneSink { boolean tbt(int icon, int secondIcon, long distanceMeters); }
    public interface StockSink extends TunnelSink { boolean tbt(Maneuver maneuver, int icon, int secondIcon, long distanceMeters); }
    /** Optional: remaining distance to the destination; -1 clears. */
    public interface RemainSink extends TbtSink { boolean remaining(long distanceMeters); }
    /** Optional: destination name; empty string clears. */
    public interface DestinationSink extends RemainSink { boolean destination(String name); }
    /** Optional: seconds until arrival, -1 clears. Sent when the minute changes. */
    public interface TimeSink extends DestinationSink { boolean timeRemaining(long seconds); }
    /** Optional: auxiliary tunnel HVAC/ADASIS signal (PE_00). Clear is emitted only after an active tunnel was sent. */
    public interface TunnelSink extends TimeSink { boolean tunnel(boolean active, long distanceMeters); }
    public interface Clock { long nowMs(); }
    public static final int STATE_LOCATING = 4;
    /** Maximum hold across tunnel/underpass GPS loss before clearing cluster/HUD output. */
    public static final long LOCATING_GRACE_MS = 60000L;
    /** Clear an unclosed CarPlay route when DiPO stops delivering 0x78/0x79/0x7a updates. */
    public static final long STALE_ROUTE_EXPIRE_MS = 180000L;
    public static final long TUNNEL_MAX_DISTANCE_M = 1000L;
    public static final long STOCK_IDLE_LANE_FALLBACK_DELAY_MS = 8000L;
    public static final long STOCK_IDLE_LANE_EXPIRE_MS = 15000L;
    private static final Clock DEFAULT_CLOCK = new Clock() {
        public long nowMs() { return System.nanoTime() / 1000000L; }
    };
    private final Sink sink;
    private final Clock clock;
    private boolean outputAllowed = true;
    private boolean holdingLocating;
    private boolean phoneRoute;
    private long locatingSinceMs = -1L;
    private long lastActivityMs = -1L;
    private final Map<Long, Maneuver> maneuvers = new LinkedHashMap<Long, Maneuver>();
    private int component = -1, state = -1;
    private String source;
    private int[] current = new int[0];
    private byte[] lastFrame;
    private byte[] lastLanes;
    private byte[] desiredFrame, desiredLanes;
    private boolean desiredTbt;
    private int desiredIcon, desiredSecondIcon;
    private long desiredDistance;
    private Maneuver desiredManeuver;
    private String sentManeuverSig;
    private boolean desiredTunnelActive, sentTunnelActive, requestedTunnelActive;
    private long desiredTunnelBucket = -1L, sentTunnelBucket = Long.MIN_VALUE;
    private final Map<Long, GuidanceParser.Lanes> laneSets = new LinkedHashMap<Long, GuidanceParser.Lanes>();
    private int laneIndex = -1, laneTotal = -1;
    private boolean laneVisible;
    private boolean laneVisibleExplicit;
    private long distance = -1, sentDistance = Long.MIN_VALUE;
    private long distanceUpdatedAtMs = -1L;
    private long previousTurnDistance = -1;
    /**
     * CarPlay selects the next turn first and sends its distance 0.7-4 s later (car 2026-12-14/16). Without a
     * distance the HUD can only draw the phone's generic arrow, which the map-shaped arrow replaces once the
     * distance arrives: a 1-4 s flash of another arrow (9 of 1315 turn updates). The shown turn is kept for up to
     * TURN_HOLD_MS instead.
     */
    public static final long TURN_HOLD_MS = 5000L;
    /** The arrival clock is rewritten when the received arrival moved this far from the one shown. */
    static final long ARRIVAL_RESEND_MS = 60000L;
    private long turnHoldSinceMs = -1L;
    private long remaining = -1, sentRemaining = Long.MIN_VALUE;
    private String destination = "", sentDestination;
    private long timeLeft = -1, sentTimeMinute = Long.MIN_VALUE, timeLeftAtMs = System.currentTimeMillis();
    /** Wall-clock arrival of the duration as received, and of the one last written (MIN_VALUE: none). */
    private long timeArrivalMs = -1L, sentArrivalMs = Long.MIN_VALUE;
    private int sentIcon = Integer.MIN_VALUE, sentSecondIcon = Integer.MIN_VALUE;
    private long lastPhoneLaneAtMs = -1L;
    private byte[] stockIdleLanes;
    private long stockIdleLaneAtMs = -1L;
    private long phoneRouteStartedAtMs = -1L;

    public GuidanceSession(Sink sink) { this(sink, DEFAULT_CLOCK); }
    public GuidanceSession(Sink sink, Clock clock) {
        this.sink = sink;
        this.clock = clock != null ? clock : DEFAULT_CLOCK;
    }
    /** Yield without emitting clears; retain only the latest desired CarPlay data. */
    public void setOutputAllowed(boolean allowed) {
        if (outputAllowed == allowed) return;
        outputAllowed = allowed;
        invalidateOutput();
    }
    public void message(int what, List<Item> fields) {
        List<Item> selected = GuidanceParser.forComponent(fields, component);
        if (selected == null) { disconnect(); return; }
        if (what == GuidanceParser.STATUS) status(GuidanceParser.status(selected));
        else if (what == GuidanceParser.MANEUVER) {
            int[] address = GuidanceParser.address(selected);
            Maneuver old = address == null ? null : maneuvers.get(key(address[0], address[1]));
            maneuver(GuidanceParser.maneuver(selected, old));
        } else if (what == GuidanceParser.LANES) {
            int[] address = GuidanceParser.address(selected);
            GuidanceParser.Lanes old = address == null ? null : laneSets.get(key(address[0], address[1]));
            GuidanceParser.Lanes next = GuidanceParser.lanes(selected, old);
            if (next == null) { clearLaneState(); emitLanes(LaneFrame.clear()); return; }
            if (laneSets.size() >= MAX_LISTED && !laneSets.containsKey(key(next.component,next.index))) {
                Long victim = null;
                int worst = Integer.MIN_VALUE;
                for (Map.Entry<Long, GuidanceParser.Lanes> e : laneSets.entrySet()) {
                    int rank = dropRank(e.getValue().component, e.getValue().index, laneIndex);
                    if (rank > worst) { worst = rank; victim = e.getKey(); }
                }
                if (dropRank(next.component, next.index, laneIndex) >= worst) return;
                laneSets.remove(victim);
            }
            laneSets.put(key(next.component,next.index), next);
            lastPhoneLaneAtMs = clock.nowMs();
            if (component >= 0) renderLanes();
        }
    }
    /**
     * The phone lists a whole route up front (80 maneuvers on a 45 minute drive, car log 2026-12-29), so the table
     * must hold a long trip; the limit only bounds a phone that never stops listing.
     */
    public static final int MAX_LISTED = 1024;

    /**
     * Which listed entry to give up first when the table is full, highest first: another route component's, then
     * one already behind the car (the oldest first), then the one farthest ahead. Never the turn being shown.
     *
     * @param here index the phone says is current, or -1 before it said
     */
    private int dropRank(int entryComponent, int index, int here) {
        if (component >= 0 && entryComponent != component) return Integer.MAX_VALUE;
        if (here >= 0 && index < here) return Integer.MAX_VALUE - 1 - index;
        return index;
    }
    public void maneuver(Maneuver m) {
        if (m == null) { disconnect(); return; }
        if (m.appSource == null) m.appSource = this.source;
        long newKey = key(m.component, m.index);
        if (!maneuvers.containsKey(newKey) && maneuvers.size() >= MAX_LISTED) {
            int here = current.length == 0 ? -1 : current[0];
            Long victim = null;
            int worst = Integer.MIN_VALUE;
            for (Map.Entry<Long, Maneuver> e : maneuvers.entrySet()) {
                int rank = dropRank(e.getValue().component, e.getValue().index, here);
                if (rank > worst) { worst = rank; victim = e.getKey(); }
            }
            if (dropRank(m.component, m.index, here) >= worst) return;
            maneuvers.remove(victim);
        }
        maneuvers.put(newKey, m);
        if (component >= 0) render();
    }
    public void status(GuidanceParser.Status update) {
        if (update == null) { disconnect(); return; }
        boolean wasActive = isDisplayActive();
        boolean changed = component >= 0 && component != update.component;
        if (changed) { phoneRoute = false; maneuvers.clear(); clearLaneState(); current = new int[0]; state = -1; holdingLocating = false; locatingSinceMs = -1L; source = null; distance = -1; previousTurnDistance = -1; turnHoldSinceMs = -1L; remaining = -1; destination = ""; timeLeft = -1; wasActive = false; }
        component = update.component;
        if (update.hasSource) {
            if (source != null && !source.equals(update.source)) {
                phoneRoute = false;
                maneuvers.clear(); current = new int[0];
                clearLaneState();
                holdingLocating = false; locatingSinceMs = -1L;
                distance = -1; previousTurnDistance = -1; turnHoldSinceMs = -1L; remaining = -1; destination = ""; timeLeft = -1;
                wasActive = false;
            }
            source = update.source;
        }
        if (update.hasState) {
            state = update.state;
            // Route ownership is independent of a selected/loaded turn. States 4/5 are
            // locating/rerouting; only retain a previously established route there.
            if (isNavigating(state)) {
                if (!phoneRoute) {
                    phoneRouteStartedAtMs = clock.nowMs();
                    stockIdleLanes = null;
                    stockIdleLaneAtMs = -1L;
                }
                else if (state == 5) {
                    phoneRouteStartedAtMs = clock.nowMs();
                    stockIdleLanes = null;
                    stockIdleLaneAtMs = -1L;
                }
                phoneRoute = true;
            }
            else if (state != STATE_LOCATING && state != 5) phoneRoute = false;
            if (isNavigating(state)) {
                holdingLocating = false;
                locatingSinceMs = -1L;
            } else if (state == STATE_LOCATING && wasActive) {
                holdingLocating = true;
            } else {
                holdingLocating = false;
                locatingSinceMs = -1L;
            }
        }
        boolean keepEmptyLocatingCurrent = holdingLocating && update.hasCurrent && update.current.length == 0;
        if (update.hasCurrent && !Arrays.equals(current,update.current) && !update.hasLaneIndex && !keepEmptyLocatingCurrent) {
            clearLaneSelection();
        }
        if (update.hasCurrent && !keepEmptyLocatingCurrent) {
            if (current.length == 0 || update.current.length == 0) {
                distance = -1;
                previousTurnDistance = -1; turnHoldSinceMs = -1L;
            } else if (current[0] != update.current[0]
                    && !sameTurn(maneuvers.get(key(component, current[0])), maneuvers.get(key(component, update.current[0])))) {
                // CarPlay can select the next turn while still repeating the
                // previous turn's distance, including in distance-only updates.
                if (distance >= 0) previousTurnDistance = distance;
                distance = -1;
                // Hold only a turn shown with a distance; a turn without one has nothing to keep.
                if (sentIcon > 0 && sentDistance >= 0) turnHoldSinceMs = clock.nowMs();
            }
            current = update.current.clone();
        }
        if (update.hasDistance && (previousTurnDistance < 0 || update.distanceToNext != previousTurnDistance)) {
            distance = update.distanceToNext;
            distanceUpdatedAtMs = clock.nowMs();
            if (distance >= 0) { previousTurnDistance = -1; turnHoldSinceMs = -1L; }
        }
        if (update.hasRemaining && (update.distanceRemaining >= 0 || !phoneRoute)) remaining = update.distanceRemaining;
        if (update.hasTime && (update.timeRemaining >= 0 || !phoneRoute)) {
            timeLeft = update.timeRemaining; timeLeftAtMs = System.currentTimeMillis();
            timeArrivalMs = timeLeft < 0 ? -1L : timeLeftAtMs + timeLeft * 1000L;
        }
        // Naver CarPlay sends no TimeRemaining (-1) but a valid EstimatedTimeOfArrival (id 5, Unix
        // seconds; 2026-11-26 car log: 19:28 start -> ETA 20:04, arrived 20:05). Use it only then.
        if ((!update.hasTime || update.timeRemaining < 0) && update.etaRaw > 0) {
            long now = System.currentTimeMillis();
            long left = update.etaRaw - now / 1000L;
            if (left >= 0 && left <= 48L * 3600L) { timeLeft = left; timeLeftAtMs = now; timeArrivalMs = now + left * 1000L; }
        }
        if (update.hasDestination) destination = update.destination == null ? "" : update.destination;
        if (update.hasLaneIndex) {
            if (update.laneIndex != laneIndex) laneVisibleExplicit = false;
            laneIndex = update.laneIndex;
            if (!update.hasLaneVisible && !laneVisibleExplicit) laneVisible = true;
        }
        if (update.hasLaneTotal) laneTotal = update.laneTotal;
        if (update.hasLaneVisible) {
            laneVisible = update.laneVisible;
            laneVisibleExplicit = true;
        }
        if (!isDisplayActive()) {
            // A long tunnel outlives the locating grace: the phone still owns its route (state 4)
            // and only resends maneuver definitions when they change, so keep them for the GPS
            // recovery and hide the output instead (0.3.93 car log: HUD stayed blank after tunnels).
            // Rerouting (5) and every other state still drop the old route's maneuvers.
            if (!(phoneRoute && state == STATE_LOCATING)) { maneuvers.clear(); current = new int[0]; }
            clearLaneState();
            distance = -1;
            previousTurnDistance = -1; turnHoldSinceMs = -1L;
            if (!phoneRoute) { remaining = -1; destination = ""; timeLeft = -1; }
        }
        render();
    }
    public static boolean isNavigating(int s) { return s == 1 || s == 6; }
    private boolean isDisplayActive() { return isNavigating(state) || holdingLocating; }
    /** Clears held underpass/tunnel locating state once LOCATING_GRACE_MS elapses without recovery. */
    public void expireLocating(long nowMs) {
        if (!holdingLocating) return;
        if (locatingSinceMs < 0L || nowMs < locatingSinceMs) {
            locatingSinceMs = nowMs;
            return;
        }
        if (nowMs - locatingSinceMs < LOCATING_GRACE_MS) return;
        holdingLocating = false;
        locatingSinceMs = -1L;
        if (!(phoneRoute && state == STATE_LOCATING)) { maneuvers.clear(); current = new int[0]; }
        clearLaneState();
        distance = -1;
        previousTurnDistance = -1; turnHoldSinceMs = -1L;
        // Expire stale maneuver output, not route totals, ownership or the route's maneuver list.
        render();
    }
    /** Record live iAP2 route activity so expireStale can bound an abrupt DiPO crash. */
    public void recordActivity(long nowMs) {
        if (nowMs >= 0L) lastActivityMs = nowMs;
    }
    /** Clears active CarPlay guidance if no 0x78/0x79/0x7a activity arrives within STALE_ROUTE_EXPIRE_MS. */
    public boolean expireStale(long nowMs) {
        if (!phoneRoute && !isDisplayActive()) {
            lastActivityMs = -1L;
            return false;
        }
        if (lastActivityMs < 0L || nowMs < lastActivityMs) {
            lastActivityMs = nowMs;
            return false;
        }
        if (nowMs - lastActivityMs < STALE_ROUTE_EXPIRE_MS) return false;
        disconnect();
        return true;
    }
    public void disconnect() {
        phoneRoute = false;
        component = -1; state = -1; source = null;
        holdingLocating = false; locatingSinceMs = -1L; lastActivityMs = -1L;
        current = new int[0]; maneuvers.clear();
        clearLaneState();
        lastPhoneLaneAtMs = -1L;
        phoneRouteStartedAtMs = -1L;
        stockIdleLanes = null;
        stockIdleLaneAtMs = -1L;
        distance = -1; previousTurnDistance = -1; turnHoldSinceMs = -1L; remaining = -1; destination = ""; timeLeft = -1;
        emit(TurnFrame.clear());
        emitLanes(LaneFrame.clear());
        emitTbt(null, 0, 0, -1);
        emitRemaining(-1);
        emitDestination("");
        emitTime(-1);
        emitTunnel(false, -1L);
    }
    /** Ends an expired turn hold (called about once a second). */
    public void expireTurnHold(long nowMs) {
        if (turnHoldSinceMs < 0L || nowMs - turnHoldSinceMs < TURN_HOLD_MS) return;
        turnHoldSinceMs = -1L;
        render();
    }
    private boolean holdingTurn() {
        if (turnHoldSinceMs < 0L) return false;
        // Only for a known next turn: an unknown selection still clears the old arrow.
        if (distance >= 0 || !isDisplayActive() || current.length == 0
                || maneuvers.get(key(component, current[0])) == null
                || clock.nowMs() - turnHoldSinceMs >= TURN_HOLD_MS || clock.nowMs() < turnHoldSinceMs) {
            turnHoldSinceMs = -1L;
            return false;
        }
        return true;
    }
    private void render() {
        if (holdingTurn()) {
            // Keep the shown turn, its distance and the turn list; lanes and route totals still update.
            renderLanes();
            emitRemaining(phoneRoute ? remaining : -1);
            emitDestination(phoneRoute ? destination : "");
            emitTime(phoneRoute ? timeLeft : -1);
            return;
        }
        boolean active = isDisplayActive();
        Maneuver selected = current.length == 0 ? null : maneuvers.get(key(component,current[0]));
        int rawIcon = active ? ClusterIcon.of(selected) : ClusterIcon.NONE;
        int selectedIcon = TurnFrame.effectiveIcon(rawIcon, distance);
        boolean farStraight = rawIcon > 0 && distance > TurnFrame.farStraightThresholdMeters();
        int secondIcon = ClusterIcon.NONE;
        if (!farStraight && active && current.length > 1) {
            Maneuver second = maneuvers.get(key(component, current[1]));
            secondIcon = ClusterIcon.of(second);
        }
        int firstCode = selectedIcon < 0 ? 0 : selectedIcon;
        int secondCode = secondIcon < 0 ? 0 : secondIcon;
        // Keep the distance for a structured rotary whose angle is missing:
        // Core can resolve its explicit exit number against the offline graph.
        boolean mapRotary = active && ClusterIcon.isRoundabout(selected);
        emitTbt(active ? withNext(selected) : null, firstCode, secondCode,
                selectedIcon < 0 && !mapRotary ? -1 : distance);
        renderLanes();
        emitRemaining(phoneRoute ? remaining : -1);
        emitDestination(phoneRoute ? destination : "");
        emitTime(phoneRoute ? timeLeft : -1);
        boolean tunnelAhead = active && selected != null && ClusterIcon.tunnelAhead(rawIcon, selected.afterRoad, selected.desc);
        boolean inTunnelRange = distance >= 0 && distance <= TUNNEL_MAX_DISTANCE_M;
        // GPS loss only keeps a tunnel that was already near (active before the loss); an unknown
        // distance never promotes a distant tunnel to an active 0m tunnel.
        boolean tunnelActive = tunnelAhead && (inTunnelRange || (holdingLocating && desiredTunnelActive));
        emitTunnel(tunnelActive, tunnelActive ? (holdingLocating ? 0L : distance) : -1L);
        if (!active || current.length == 0) { emit(TurnFrame.clear()); return; }
        Maneuver first = maneuvers.get(key(component, current[0]));
        if (first == null) { emit(TurnFrame.clear()); return; }
        int[] icons;
        if (farStraight) {
            icons = new int[]{TurnFrame.ICON_STRAIGHT};
        } else {
            icons = new int[Math.min(3, current.length)];
            for (int i = 0; i < icons.length; i++) icons[i] = ClusterIcon.of(maneuvers.get(key(component, current[i])));
        }
        emit(TurnFrame.encode(icons, first.afterRoad));
    }
    private void emit(byte[] frame) {
        desiredFrame = frame;
        if (outputAllowed && !Arrays.equals(lastFrame, frame) && sink.turns(frame.clone())) lastFrame = frame;
    }
    private void emitTbt(Maneuver maneuver, int icon, int secondIcon, long meters) {
        desiredTbt = true;
        desiredManeuver = maneuver == null ? null : maneuver.copy();
        desiredIcon = icon;
        desiredSecondIcon = secondIcon;
        desiredDistance = meters;
        if (!outputAllowed) return;
        String sig = maneuverSig(desiredManeuver);
        boolean changed = icon != sentIcon || secondIcon != sentSecondIcon || meters != sentDistance
                || (sink instanceof StockSink && !sig.equals(sentManeuverSig));
        if (!changed) return;
        boolean ok = false;
        if (sink instanceof StockSink) {
            ok = ((StockSink) sink).tbt(desiredManeuver == null ? null : desiredManeuver.copy(), icon, secondIcon, meters);
        } else if (sink instanceof TbtSink) {
            ok = ((TbtSink) sink).tbt(icon, secondIcon, meters);
        }
        if (ok) {
            sentIcon = icon;
            sentSecondIcon = secondIcon;
            sentDistance = meters;
            sentManeuverSig = sig;
        }
    }
    private static String maneuverSig(Maneuver m) {
        if (m == null) return "";
        return m.component + "|" + m.index + "|" + m.type + "|" + m.drivingSide + "|" + m.junctionType
                + "|" + m.roundaboutExit + "|" + m.exitAngle + "|" + m.hasJunctionElementAngles
                + "|" + Arrays.toString(m.junctionElementAngles) + "|" + m.afterRoad + "|" + m.desc;
    }
    private long desiredTime = Long.MIN_VALUE;
    private void emitTime(long seconds) {
        desiredTime = seconds;
        // The duration was received at timeLeftAtMs; a later send (retry, resume after stock) must not restart that countdown.
        long left = seconds < 0 ? -1 : Math.max(0L, seconds - Math.max(0L, System.currentTimeMillis() - timeLeftAtMs) / 1000L);
        // Only new source data (or ownership/failure invalidation) causes a write.
        // The cluster displays an arrival clock, not a countdown needing minute ticks.
        long minute = seconds < 0 ? -1 : seconds / 60;
        // Standing in traffic the phone repeats the same duration later: that is a later arrival.
        long arrival = seconds < 0 ? -1L : timeArrivalMs;
        boolean arrivalMoved = seconds >= 0 && arrival >= 0 && sentArrivalMs >= 0
                && Math.abs(arrival - sentArrivalMs) >= ARRIVAL_RESEND_MS;
        if (outputAllowed && sink instanceof TimeSink && (minute != sentTimeMinute || arrivalMoved)
                && ((TimeSink)sink).timeRemaining(left)) { sentTimeMinute = minute; sentArrivalMs = arrival; }
    }
    private String desiredDestination;
    private void emitDestination(String name) {
        desiredDestination = name;
        if (outputAllowed && sink instanceof DestinationSink && !name.equals(sentDestination)
                && ((DestinationSink)sink).destination(name)) sentDestination = name;
    }
    private long desiredRemaining = Long.MIN_VALUE;
    private void emitRemaining(long meters) {
        desiredRemaining = meters;
        if (outputAllowed && sink instanceof RemainSink && meters != sentRemaining
                && ((RemainSink)sink).remaining(meters)) sentRemaining = meters;
    }
    private void emitTunnel(boolean active, long meters) {
        long bucket = !active ? -1L : (meters < 50L ? 0L : Math.min(TUNNEL_MAX_DISTANCE_M, (meters / 50L) * 50L));
        desiredTunnelActive = active;
        desiredTunnelBucket = bucket;
        // A failed activation still reached the sink, so its clear must be delivered as well.
        if (!active && !sentTunnelActive && !requestedTunnelActive) {
            sentTunnelBucket = -1L;
            return;
        }
        if (outputAllowed && sink instanceof TunnelSink && (active != sentTunnelActive || bucket != sentTunnelBucket
                || (!active && requestedTunnelActive))) {
            if (active) requestedTunnelActive = true;
            if (((TunnelSink) sink).tunnel(active, bucket)) {
                sentTunnelActive = active;
                sentTunnelBucket = bucket;
                if (!active) requestedTunnelActive = false;
            }
        }
    }
    private void clearLaneState() {
        laneSets.clear(); clearLaneSelection();
    }
    private void clearLaneSelection() {
        laneIndex = -1; laneTotal = -1; laneVisible = false; laneVisibleExplicit = false;
    }
    /** Accept a passive 81-byte 0xF1 stock lane frame recorded while phone guidance holds the cluster. */
    public void onStockIdleLane(byte[] frame, long nowMs) {
        if (!StockIdleLaneMerger.isValidStockIdleFrame(frame)) return;
        if (phoneRouteStartedAtMs >= 0L && nowMs < phoneRouteStartedAtMs) return;
        if ((frame[1] & 0xff) == 0) {
            stockIdleLanes = null;
            stockIdleLaneAtMs = -1L;
            if (isDisplayActive()) renderLanes();
            return;
        }
        stockIdleLanes = frame.clone();
        stockIdleLaneAtMs = nowMs;
        if (isDisplayActive()) renderLanes();
    }
    private void renderLanes() {
        Maneuver first = current.length == 0 ? null : maneuvers.get(key(component,current[0]));
        int laneIcon = TurnFrame.effectiveIcon(ClusterIcon.of(first), distance);
        if (isDisplayActive() && laneVisible && laneIndex >= 0 && laneTotal != 0) {
            GuidanceParser.Lanes set = laneSets.get(key(component, laneIndex));
            if (set != null) {
                lastPhoneLaneAtMs = clock.nowMs();
                emitLanes(LaneFrame.encode(set, laneIcon));
                return;
            }
        }
        long nowMs = clock.nowMs();
        if (isDisplayActive()
                && stockIdleLanes != null
                && stockIdleLaneAtMs >= 0L
                && nowMs - stockIdleLaneAtMs < STOCK_IDLE_LANE_EXPIRE_MS
                && (lastPhoneLaneAtMs < 0L || nowMs - lastPhoneLaneAtMs >= STOCK_IDLE_LANE_FALLBACK_DELAY_MS)) {
            byte[] merged = StockIdleLaneMerger.mergeWithPhoneTurn(stockIdleLanes, laneIcon, first);
            if (merged != null) {
                emitLanes(merged);
                return;
            }
        }
        emitLanes(LaneFrame.clear());
    }
    private void emitLanes(byte[] frame) {
        desiredLanes = frame;
        if (outputAllowed && sink instanceof LaneSink && !Arrays.equals(lastLanes,frame)
                && ((LaneSink)sink).lanes(frame.clone())) lastLanes = frame;
    }
    /** Retry the most recent desired outputs, including clears, without route input. */
    public void retryOutput() {
        if (desiredTbt) emitTbt(desiredManeuver, desiredIcon, desiredSecondIcon, desiredDistance);
        if (desiredFrame != null) emit(desiredFrame);
        if (desiredLanes != null) emitLanes(desiredLanes);
        if (desiredRemaining != Long.MIN_VALUE) emitRemaining(desiredRemaining);
        if (desiredDestination != null) emitDestination(desiredDestination);
        if (desiredTime != Long.MIN_VALUE) emitTime(desiredTime);
        if (desiredTunnelActive || sentTunnelActive || requestedTunnelActive) emitTunnel(desiredTunnelActive, desiredTunnelBucket);
    }
    public boolean hasActiveGuidance() {
        return desiredFrame != null && !Arrays.equals(desiredFrame, TurnFrame.clear());
    }
    /** A live phone route may have no displayable turn (rerouting, locating, or input ordering). */
    public boolean hasPhoneRoute() { return phoneRoute; }

    /** Route intent for the offline camera walk; callers must enforce age. */
    public Maneuver cameraManeuver() {
        if (!phoneRoute || !isDisplayActive() || current.length == 0) return null;
        Maneuver m = maneuvers.get(key(component, current[0]));
        return withNext(m);
    }
    /** Copy of the current maneuver with the one the phone lists after it (its distance is measured from this one). */
    private Maneuver withNext(Maneuver m) {
        if (m == null) return null;
        Maneuver out = m.copy();
        Maneuver after = maneuvers.get(key(component, m.index + 1));
        out.next = after == null ? null : after.copy();
        after = maneuvers.get(key(component, m.index + 2));
        if (out.next != null && after != null) out.next.next = after.copy();
        return out;
    }
    public long cameraDistance() { return phoneRoute && isDisplayActive() ? distance : -1L; }
    public long cameraDistanceUpdatedAt() { return distanceUpdatedAtMs; }
    /** Next maneuver's road name if available, otherwise empty string. */
    public String currentRoad() {
        if (!isDisplayActive() || current.length == 0) return "";
        Maneuver first = maneuvers.get(key(component, current[0]));
        return first != null && first.afterRoad != null ? first.afterRoad : "";
    }
    /** Resend the same turn icons when the independently matched map label changes. */
    public void invalidateTurnList() { lastFrame = null; }

    /** A map result can change the transmitted lanes without changing the phone frame. */
    public void invalidateLanes() { lastLanes = null; }
    /** A failed cluster binding may have lost all output channels. */
    public void invalidateOutput() {
        lastFrame = null; lastLanes = null;
        sentIcon = Integer.MIN_VALUE; sentSecondIcon = Integer.MIN_VALUE; sentDistance = Long.MIN_VALUE;
        sentManeuverSig = null;
        sentRemaining = Long.MIN_VALUE; sentDestination = null; sentTimeMinute = Long.MIN_VALUE; sentArrivalMs = Long.MIN_VALUE;
        sentTunnelBucket = Long.MIN_VALUE;
    }
    /** Re-evaluates and emits the active route with current display preferences. */
    public void rerender() {
        invalidateOutput();
        render();
    }
    /**
     * Naver re-sends its maneuver list every few minutes and gives the selected turn a new index with the same
     * definition (car 2026-12-22: 11 times in 43 min, e.g. 87 -> 90, both type 2 to the same road). That is the same
     * turn, not the next one: its distance stays valid. Treating it as a new turn withheld the repeated distance
     * of a car standing 32 m before the turn for 76 s.
     */
    public static boolean sameTurn(Maneuver a, Maneuver b) {
        if (a == null || b == null || a == b) return false;
        return a.type == b.type && a.drivingSide == b.drivingSide && a.exitAngle == b.exitAngle
                && a.junctionType == b.junctionType && a.roundaboutExit == b.roundaboutExit
                && a.afterRoad != null && a.afterRoad.length() > 0 && a.afterRoad.equals(b.afterRoad)
                && (a.desc == null ? b.desc == null : a.desc.equals(b.desc));
    }
    private static long key(int component, int index) { return ((long)component << 32) | (index & 0xffffffffL); }
}
