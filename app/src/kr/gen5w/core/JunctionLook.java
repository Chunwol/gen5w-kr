package kr.gen5w.core;

import kr.gen5w.hud.Maneuver;
import kr.gen5w.map.HudMapMatcher;
import kr.gen5w.map.StockRoad;
import kr.gen5w.map.VehiclePose;

/**
 * Finds the phone's junction in the map away from the guidance thread. One search took up to 2.3 s of processor time
 * there (car 2026-12-31 09:32:26, job=5748/2284) and every later distance waited for it: 18 late updates of 0.8 to
 * 4.9 s in two days. The guidance thread now draws with the last answer and never waits for the map.
 *
 * One search at a time; a newer question replaces the one still waiting. Used on the io thread only, the
 * {@link Ask} it hands out is immutable. No Android types.
 */
public final class JunctionLook {
    /** The same question again: often enough to catch up with a better position, not with every distance. */
    static final long SURE_EVERY_MS = 1000L, UNSURE_EVERY_MS = 500L;
    /** A turn whose first search is not back after this counts as not found, until the answer comes. */
    static final long PENDING_MS = 3000L;
    /** The phone's distance to one turn falls. More than this above the last one is the next turn, also when it has the
     * same type and road: Android Auto turns carry no number. */
    static final long RISE_M = 10L;
    /** Farther below the last one than the car can have driven (50 m/s) is another route. */
    static final long DROP_M = 60L, MAX_MPS = 50L;
    /** A search that never came back does not stop the next ones for ever. */
    static final long LOST_MS = 20000L;

    /** One question: everything the search needs, copied. */
    public static final class Ask {
        public final long seq, askedMs, distanceM;
        final long turn;
        public final String key;
        public final VehiclePose pose;
        public final Maneuver maneuver;
        public final int icon;
        public final StockRoad stockRoad;

        Ask(long seq, long turn, long askedMs, String key, VehiclePose pose, Maneuver maneuver, int icon, long distanceM,
            StockRoad stockRoad) {
            this.seq = seq;
            this.turn = turn;
            this.askedMs = askedMs;
            this.key = key;
            this.pose = pose;
            this.maneuver = maneuver;
            this.icon = icon;
            this.distanceM = distanceM;
            this.stockRoad = stockRoad;
        }
    }

    private long nextSeq = 1L;
    private Ask running, waiting;
    private long startedMs;
    private String answerKey;
    private long answerMs;
    /** The answer for the turn being shown, and what was last drawn with ({@link #answer()}); null while there is none. */
    private HudMapMatcher.MatchResult answer, drawn;
    /** The turn being shown: counted up whenever another one takes its place. */
    private long turn;
    private String turnKey;
    private long turnMs, lastM = -1L, lastMs;

    /** One turn without its place in the list: Naver re-sends the same turn under a new number (GuidanceSession.sameTurn). */
    private static String turnKey(Maneuver m, int icon) {
        return m == null ? "-|" + icon : m.component + "|" + m.type + "|" + icon + "|" + m.junctionType + "|" + m.afterRoad
                + "|" + m.desc;
    }

    /** @return true when a phone distance can belong to the turn that was at {@code beforeM} */
    static boolean follows(long beforeM, long beforeMs, long meters, long nowMs) {
        return beforeM < 0L || meters < 0L || nowMs >= beforeMs && meters <= beforeM + RISE_M
                && meters >= beforeM - DROP_M - (nowMs - beforeMs) * MAX_MPS / 1000L;
    }

    private void follow(long nowMs, Maneuver maneuver, int icon, long phoneM) {
        String now = turnKey(maneuver, icon);
        if (!now.equals(turnKey) || !follows(lastM, lastMs, phoneM, nowMs)) {
            turn++;
            turnKey = now;
            turnMs = nowMs;
            lastM = -1L;
            answer = null;
            drawn = null;
        }
        if (phoneM >= 0L) {
            lastM = phoneM;
            lastMs = nowMs;
        }
    }

    /** What the answer depends on: the phone's turn, its icon, and whether the turns after it are known yet. */
    static String key(Maneuver m, int icon) {
        Maneuver next = m == null ? null : m.next;
        return m == null ? "-|" + icon : m.component + "|" + m.index + "|" + m.type + "|" + icon + "|" + m.exitAngle + "|"
                + m.junctionType + "|" + m.afterRoad + "|" + m.desc + "|" + (next == null ? "" : next.index + "|" + next.type
                + (next.next == null ? "" : "|" + next.next.index));
    }

    /**
     * @param phoneM    the phone's last distance to the turn as it came
     * @param distanceM the same moved on to {@code nowMs}, for the search from {@code pose}
     * @return the search to start now, or null when one is running or the last answer is new enough
     */
    public Ask ask(long nowMs, VehiclePose pose, Maneuver maneuver, int icon, long phoneM, long distanceM, StockRoad stockRoad) {
        follow(nowMs, maneuver, icon, phoneM);
        if (pose == null) return null;
        String key = key(maneuver, icon);
        if (answer != null && key.equals(answerKey) && nowMs >= answerMs
                && nowMs - answerMs < (answer.confident ? SURE_EVERY_MS : UNSURE_EVERY_MS)) return null;
        Ask ask = new Ask(nextSeq++, turn, nowMs, key, pose, maneuver == null ? null : maneuver.copy(), icon, distanceM,
                stockRoad);
        if (running != null && nowMs >= startedMs && nowMs - startedMs < LOST_MS) {
            waiting = running.turn == turn && key.equals(running.key) ? null : ask;
            return null;
        }
        return start(ask, nowMs);
    }

    private Ask start(Ask ask, long nowMs) {
        running = ask;
        waiting = null;
        startedMs = nowMs;
        return ask;
    }

    /** What {@link #done} found out. */
    public static final class Done {
        /** The answer draws something else than what is shown. */
        public final boolean changed;
        /** The search to start next, or null. */
        public final Ask next;
        Done(boolean changed, Ask next) { this.changed = changed; this.next = next; }
    }

    /** io: a search came back. */
    public Done done(Ask ask, HudMapMatcher.MatchResult result, long nowMs) {
        if (running == null || ask.seq != running.seq) return new Done(false, null);
        running = null;
        Ask next = waiting == null ? null : start(waiting, nowMs);
        if (ask.turn != turn) return new Done(false, next); // found for a turn that is over
        boolean same = drawn != null && sameDrawing(drawn, result);
        answer = result;
        answerKey = ask.key;
        answerMs = ask.askedMs;
        return new Done(!same, next);
    }

    /** The answer to draw the last {@link #ask} turn with, or null while there is none. It stays until a newer one
     * replaces it or the turn is over: the junction does not move, also not while the car waits at a red light. */
    public HudMapMatcher.MatchResult answer() {
        return drawn = answer;
    }

    /** True while the first search of this turn is under way: what the map says is not known yet, which is not a no. */
    public boolean pending(long nowMs) {
        return answer == null && running != null && nowMs >= turnMs && nowMs - turnMs < PENDING_MS;
    }

    /** The guidance ended or its options changed: nothing found before counts, a search under way is dropped. */
    public void reset() {
        answer = null;
        drawn = null;
        answerKey = null;
        turnKey = null;
        waiting = null;
        running = null;
    }

    static boolean sameDrawing(HudMapMatcher.MatchResult a, HudMapMatcher.MatchResult b) {
        return a.confident == b.confident && (!a.confident || a.sideStreetMask == b.sideStreetMask
                && a.directionType == b.directionType && a.guideValue == b.guideValue
                && a.mainExitAngleDeg == b.mainExitAngleDeg && a.roadFeatureIcon == b.roadFeatureIcon
                && a.exitTunnel == b.exitTunnel && a.stockLabel.equals(b.stockLabel)
                && java.util.Arrays.equals(a.synthesizedLanes, b.synthesizedLanes));
    }
}
