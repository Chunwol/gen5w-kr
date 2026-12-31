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
    /** An answer for the same turn stays good this long; the junction does not move. */
    static final long KEEP_MS = 6000L;
    /** A search that never came back does not stop the next ones for ever. */
    static final long LOST_MS = 20000L;

    /** One question: everything the search needs, copied. */
    public static final class Ask {
        public final long seq, askedMs, distanceM;
        public final String key;
        public final VehiclePose pose;
        public final Maneuver maneuver;
        public final int icon;
        public final StockRoad stockRoad;

        Ask(long seq, long askedMs, String key, VehiclePose pose, Maneuver maneuver, int icon, long distanceM, StockRoad stockRoad) {
            this.seq = seq;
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
    private HudMapMatcher.MatchResult answer;

    /** What tells one turn from another: the phone's turn, its icon, and whether the turns after it are known yet. */
    static String key(Maneuver m, int icon) {
        Maneuver next = m == null ? null : m.next;
        return m == null ? "-|" + icon : m.component + "|" + m.index + "|" + m.type + "|" + icon + "|" + m.exitAngle + "|"
                + m.junctionType + "|" + m.afterRoad + "|" + (next == null ? "" : next.index + "|" + next.type
                + (next.next == null ? "" : "|" + next.next.index));
    }

    /** @return the search to start now, or null when one is running or the last answer is new enough */
    public Ask ask(long nowMs, VehiclePose pose, Maneuver maneuver, int icon, long distanceM, StockRoad stockRoad) {
        if (pose == null) return null;
        String key = key(maneuver, icon);
        if (answer != null && key.equals(answerKey) && nowMs >= answerMs
                && nowMs - answerMs < (answer.confident ? SURE_EVERY_MS : UNSURE_EVERY_MS)) return null;
        Ask ask = new Ask(nextSeq++, nowMs, key, pose, maneuver == null ? null : maneuver.copy(), icon, distanceM, stockRoad);
        if (running != null && nowMs >= startedMs && nowMs - startedMs < LOST_MS) {
            waiting = key.equals(running.key) ? null : ask;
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
        /** The answer draws something else than the one before it. */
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
        boolean same = answer != null && ask.key.equals(answerKey) && sameDrawing(answer, result);
        answer = result;
        answerKey = ask.key;
        answerMs = ask.askedMs;
        return new Done(!same, next);
    }

    /** The answer to use for this turn, or null while there is none. */
    public HudMapMatcher.MatchResult answer(Maneuver maneuver, int icon, long nowMs) {
        return answer != null && nowMs >= answerMs && nowMs - answerMs <= KEEP_MS && key(maneuver, icon).equals(answerKey)
                ? answer : null;
    }

    /** The guidance ended or its options changed: nothing found before counts, a search under way is dropped. */
    public void reset() {
        answer = null;
        answerKey = null;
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
