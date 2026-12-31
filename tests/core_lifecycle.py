"""Run the production CoreService lifecycle methods with host boundary fakes."""
from pathlib import Path
import os
import subprocess
import repo_tmp as tempfile

root = Path(__file__).resolve().parents[1]
source = (root/'app/src/kr/gen5w/core/CoreService.java').read_text(encoding='utf-8')
# Safety boundary: HUD output must not change the stock navigation mute state.
assert 'com.mnsoft.navi.action.SOUND_ON' not in source, 'HUD must not force stock navigation sound on'
assert 'com.mnsoft.navi.action.SOUND_OFF' not in source, 'HUD must not force stock navigation sound off'

# A successful cluster packet has no expiry in ClusterService. No blind resends.
for guess in ('PE00_REASSERT_MS', 'PE00_CLEAR_REPEATS', 'maintainSubInfo', 'Thread.sleep(250L)', 'session.refreshActive()', 'aaTrapReset'):
    assert guess not in source, 'unjustified output workaround: ' + guess
assert 'session.hasPhoneRoute()' in source
# Current-road metadata does not describe the next maneuver.
assert 'ClusterIcon.refineManeuver(second, road, null)' not in source, 'AA next icon must not use the current road'
# Stock/unknown ownership must drop the AA tunnel request together with the AA route cache.
assert 'if (!allowed) yieldToStock(next == StockGuidance.ACTIVE);' in source, 'refreshOwnership must yield AA PE_00 state to stock'
assert 'maintainTunnelPe00();\n        io.postDelayed(this, 1000);' in source, 'outputRetry must maintain PE_00'
assert 'session.expireStale(now())' in source, 'outputRetry must expire stale CarPlay guidance'
assert 'session.recordActivity(now());' in source, 'notify must record CarPlay activity'
assert 'NOTI_LIMIT_MAX_RESEND = 53' in source, 'notify must clear stalled iAP2 LinkMaxResend (53)'
assert 'new StockTurn.Frame(0, 0, 0, 0, false)' not in source, 'clear must use TBT_DISPLAY_IDLE=8, not 0'

def method(signature):
    start = source.index(signature)
    begin = source.index('{', start)
    level = 1
    end = begin+1
    while level:
        level += (source[end] == '{') - (source[end] == '}')
        end += 1
    return source[start:end]

methods = '\n'.join(method(sig) for sig in [
    'private boolean sendSubInfo()', 'private boolean isAaGuidanceActive()', 'private void resetAaState()',
    'public boolean tbt(Maneuver maneuver, int icon, int secondIcon, long meters)', 'public boolean turns(byte[] frame)', 'public boolean lanes(byte[] frame)',
    'private static NavigationCluster.CrossroadName crossroadName(',
    'private boolean sendTunnelPe00(', 'private boolean syncAaTunnel(',
    'private boolean applyTunnelPe00()', 'private boolean syncCarPlayTunnel(',
    'private void maintainTunnelPe00()', 'private void yieldAaToCarPlay()',
    'private void finalTunnelClear()', 'private void setPositionTunnel(', 'private void holdPositionTunnel(',
    'static long estimatedTunnelDistance(', 'private void shutdownOutputs()', 'private void yieldToStock(', 'private int smoothOwnership(', 'static boolean phoneTakesHud(',
    'private void flushAaClear()', 'private void renderAaTbt(', 'private void renderAaTbtWithTunnel(final int icon, final int secondIcon, final long dist, final String road, final boolean tunnel) {',
    'private void renderAaTbtWithTunnel(final int icon, final int secondIcon, final long dist, final String road, final boolean tunnel, final Maneuver maneuver) {',
    'private void renderAaLaneNow(byte[] frame)', 'private void renderAaLane(', 'private void writeAaLanes(', 'private void updateAaLaneOutput(', 'private void writeAaRoute()',
    'private void retryAaOutput()', 'private void expireAaRoute()',
    'private void acceptModernAa(']).replace('kr.gen5w.diag.DebugTrace', 'DebugTrace').replace('kr.gen5w.hud.', '')
# The production route cache and stock turn builder, nested so the harness stays self-contained.
cache = (root/'app/src/kr/gen5w/hud/AaRouteCache.java').read_text(encoding='utf-8')
cache = cache[cache.index('public final class AaRouteCache'):].replace('public final class', 'static final class', 1)
maneuver_src = (root/'app/src/kr/gen5w/hud/Maneuver.java').read_text(encoding='utf-8')
maneuver_src = maneuver_src[maneuver_src.index('public final class Maneuver'):].replace('public final class', 'static final class', 1)
stockturn_src = (root/'app/src/kr/gen5w/hud/StockTurn.java').read_text(encoding='utf-8')
stockturn_src = stockturn_src[stockturn_src.index('public final class StockTurn'):].replace('public final class', 'static final class', 1)
turnframe_src = (root/'app/src/kr/gen5w/hud/TurnFrame.java').read_text(encoding='utf-8')
turnframe_src = turnframe_src[turnframe_src.index('public final class TurnFrame'):].replace('public final class', 'static final class', 1)
harness = r'''
import java.util.*;
import kr.gen5w.hud.LaneFrame;
import kr.gen5w.core.HudOptions;
public class CoreLifecycleTest {
    static class Handler { void post(Runnable r) { r.run(); } }
    static class ClusterIcon {
        static final int NONE=-1;
        static final int OVERPASS_ENTRY_LC=0x58, OVERPASS_ENTRY_R=0x57, OVERPASS_SIDE_L=0x52, OVERPASS_SIDE_R=0x51;
        static final int UNDERPASS_ENTRY_LC=0x5b, UNDERPASS_ENTRY_R=0x5a, UNDERPASS_SIDE_L=0x55, UNDERPASS_SIDE_R=0x54;
        static final int IC_ENTER_C=0xa0, IC_ENTER_R=0xa1, IC_ENTER_L=0xa2, IC_EXIT_C=0xa3, IC_EXIT_R=0xa4, IC_EXIT_L=0xa5;
        static final int TOLL=0xb2, REST_AREA=0xb7, FERRY=0xb0, DROWSY_SHELTER=0xb6;
        static int of(Maneuver m) { return m != null && m.type == 29 ? 0x63 : -1; }
        static boolean tunnelAhead(int icon, String a, String b) {
            return (icon == 0x41 || icon == 0xac || icon == 0x42 || icon == 0x47 || icon == 0x90 || icon == 0x91) && isTunnelText(a, b);
        }
        static boolean isTunnelText(String a, String b) {
            return (a != null && a.contains("터널")) || (b != null && b.contains("터널"));
        }
    }
    static class AaNavigationParser {
        static final int FORK_RIGHT=0xad, FORK_LEFT=0xae;
        static class Step { int aaType; Maneuver maneuver=new Maneuver(); int icon(){return 0;} }
        static class Event { int messageId, distanceMeters, status=-1; java.util.List<Step> steps=new java.util.ArrayList<Step>(); boolean clearsGuidance(){return status==0||status==2;} }
    }
    static class AaNavigationState {
        static class Snapshot {
            boolean clear; int icon, secondIcon; long distanceMeters; String road; boolean tunnel; Maneuver maneuver;
            byte[] laneBytes;
            byte[] lanes(){ return laneBytes; }
        }
    }
    static class StockIdleLaneMerger {
        static byte[] mergeWithPhoneTurn(byte[] frame, int icon, Maneuver m) { return frame == null ? null : frame.clone(); }
    }
    static class NavigationCluster {
        static class CrossroadName { String name; }
        static int subWrites, subError, lastListIcon, lastListSecond; static float subDistance;
        static byte[] lastLanes;
        void updateTBTSubInfo(float d,int err,int unit,int h,int m,int type,int format,float compass,int compassErr) {
            subWrites++; subDistance=d; subError=err;
        }
        // Static: production code replaces a failed binding with a new instance.
        static int clears, turns, laneWrites, failTbt, failLanes, lastIcon, lastSideStreet, lastCombi, lastDistErr, lastBarLevel, lastBarErr, pe00Writes, pe00Exist, failPe00, pe00Background, laneClears, trapWrites; static long lastDist, pe00Dist; static float lastDirection;
        static void reset() { clears=turns=laneWrites=failTbt=failLanes=lastIcon=lastSideStreet=lastCombi=lastDistErr=lastBarLevel=lastBarErr=pe00Writes=pe00Exist=failPe00=pe00Background=laneClears=trapWrites=lastListIcon=lastListSecond=0; lastDist=0; pe00Dist=-1; lastDirection=0f; }
        NavigationCluster(Object ctx) {}
        void updateTPCrossroadName(CrossroadName name) {}
        void updateTBTInfo(int i,int side,float a,float b,int c,int d,int e,int f,int g) {
            if (failTbt > 0) { failTbt--; throw new IllegalStateException("cluster binder died"); }
            if (i == 0) throw new AssertionError("displayType 0 is invalid/spinner on V039");
            lastSideStreet = side; lastDirection = a; lastCombi = d; lastDistErr = c; lastBarLevel = f; lastBarErr = g;
            if (i == TurnFrame.TBT_DISPLAY_IDLE) clears++; else { turns++; lastIcon = i; lastDist = (long) b; }
        }
        void updateTPTurnListNew(byte[] frame) {
            lastListIcon = frame != null && frame.length > 2 ? frame[2] & 255 : 0;
            lastListSecond = frame != null && frame.length > 3 ? frame[3] & 255 : 0;
        }
        void updateLaneInfo(byte[] frame) {
            if (failLanes > 0) { failLanes--; throw new IllegalStateException("cluster binder died"); }
            lastLanes = frame == null ? null : frame.clone();
            if (java.util.Arrays.equals(frame, LaneFrame.clear())) laneClears++; else if (frame != null) laneWrites++;
        }
        void updateTBTTrapInfo(int a,int b,int c,int d,int e,int f,int g,int h,int i,int j,int k,int l,int m,int n,int o,int p,int q) {
            if (a!=-1||b!=-1||c!=3||d!=-1||i!=15||j!=65535||k!=3||l!=100||m!=255||n!=15||o!=3||p!=3||q!=15) throw new AssertionError("trap reset must match stock GPM");
            trapWrites++;
        }
        void updateSTD_NAVI_PE_00_Info(int tunnelDistance, int tunnelRoadClass, int tunnelExist,
                int parkingLot, int airConditionWarning, int airConditionType) {
            if (failPe00 > 0) { failPe00--; throw new IllegalStateException("pe00 binder died"); }
            pe00Writes++; pe00Exist = tunnelExist; pe00Dist = tunnelDistance;
            // Phone writes must not fabricate the stock parking/air-condition fields.
            pe00Background |= parkingLot | airConditionWarning | airConditionType | tunnelRoadClass;
        }
    }
    static class DriveLog { static void core(int event,long a,long b,long c,long d,long e,long f) {} }
    static class Log { static void i(String tag, String line) {} }
    static final String TAG = "test";
    long clock;
    long now() { return clock; }
    static class TimeFrame { static int[] arrival(long at,long seconds,java.util.TimeZone zone) { return new int[]{12,30}; } }
    static class Session {
        static final long STOCK_IDLE_LANE_FALLBACK_DELAY_MS = 8000L;
        boolean active; int retries, turnListInvalidations, laneInvalidations;
        boolean hasPhoneRoute() { return active; }
        String currentRoad() { return ""; }
        void invalidateTurnList() { turnListInvalidations++; }
        void invalidateLanes() { laneInvalidations++; }
        void invalidateOutput() {}
        void retryOutput() { retries++; }
        int disconnects; void disconnect() { disconnects++; }
        void setOutputAllowed(boolean value) {}
    }
    static class NotificationEpoch { long ticket() { return 1L; } }
    static class DebugTrace { static void event(String c, long... v) {} }
    static class StockGuidance { static final int UNKNOWN = -1, IDLE = 0, ACTIVE = 1; }
    static final int UNKNOWN_YIELD_THRESHOLD = 3;
    boolean stopping;
    int lastConfirmedOwner = StockGuidance.UNKNOWN, unknownStreak = 0;
    NotificationEpoch epoch = new NotificationEpoch();
    Handler io = new Handler(); Session session = new Session();
    static class GuidanceSession { static final long STOCK_IDLE_LANE_FALLBACK_DELAY_MS = 8000L; }
    AaRouteCache aaRoute = new AaRouteCache();
    { aaRoute.setOutputAllowed(true); }
    { NavigationCluster.reset(); }
    NavigationCluster cluster = new NavigationCluster(null);
    NavigationCluster shared = cluster;
    static class AaModern {
        AaNavigationState.Snapshot nextSnap;
        void reset() {}
        AaNavigationState.Snapshot accept(AaNavigationParser.Event e) { return nextSnap; }
    }
    AaModern aaModern = new AaModern();
    String lastCrossroadSent;
    int guidingCalls;
    boolean lastGuiding;
    int lastPhoneBarLevel;
    void notifyNaviPhoneGuiding(boolean a) { notifyNaviPhoneGuiding(a, a ? lastPhoneBarLevel : 0); }
    void notifyNaviPhoneGuiding(boolean a, int bar) { guidingCalls++; lastGuiding = a; lastPhoneBarLevel = a ? bar : 0; }
    boolean failDist2c; int dist2cCalls; long lastDist2c = Long.MIN_VALUE;
    boolean sendHudDistance2C(long m) {
        if (failDist2c) { failDist2c = false; outputError(new IllegalStateException("subInfo2C binder died")); return false; }
        dist2cCalls++; lastDist2c = m;
        return true;
    }
    boolean aaClearPending, mediaOsdActive, allowed=true;
    boolean cpStockNear, aaStockNear; String cpNearManeuverKey, aaNearManeuverKey;
    long cpNearGuideDist, aaNearGuideDist;
    long aaPhoneLaneAtMs = -1L, lastStockIdleLaneMs = -1L;
    boolean aaLanesFromPhone;
    // Lifecycle harness keeps the injectable TBT binder path enabled; C5's
    // stock-GPM single-writer gate is asserted separately in portable_gpm_display.py.
    static final boolean STOCK_GPM_OWNS_AA_TBT = false;
    boolean mapMatchEnabled = true, stockIdleLaneEnabled = true, hafLaneEnabled = true;
    volatile HudOptions hudOpts = HudOptions.defaults();
    long aaPhoneSeenMs = -1L;
    byte[] lastMapMatchedLanes, stubMapMatchedLanes, lastStockIdleLane;
    String matchedStockLabel = "", cpStockLabel = "", aaStockLabel = "", stubStockLabel = "";
    int matchedMapTunnel = -1, cpMapTunnel = -1, aaMapTunnel = -1, stubMapTunnel = -1;
    int cpStockIcon = ClusterIcon.NONE, aaStockIcon = ClusterIcon.NONE;
    int stubRoadFeatureIcon;
    Maneuver stubRotary; boolean rotaryPending;
    Maneuver resolveMapRoundabout(Maneuver maneuver, long meters) { return stubRotary; }
    // Pass-through stand-in: the real hold rules are covered by app/test/MapFrameLatchTest.
    static final class MapFrameLatch {
        byte[] lanes;
        static String key(Maneuver m, int icon) { return String.valueOf(icon); }
        void reset() { lanes = null; }
        StockTurn.Frame choose(String k, StockTurn.Frame base, StockTurn.Frame mapped, byte[] l, long d) { lanes = l; return mapped; }
        StockTurn.Frame choose(String k, StockTurn.Frame base, StockTurn.Frame mapped, byte[] l, long d, double e) { lanes = l; return mapped; }
        byte[] lanes() { return lanes; }
    }
    final MapFrameLatch cpFrameLatch = new MapFrameLatch(), aaFrameLatch = new MapFrameLatch();
    StockTurn.Frame latchMapFrame(MapFrameLatch latch, StockTurn.Frame base, StockTurn.Frame mapped, String key, long dist, String tag) {
        StockTurn.Frame shown = latch.choose(key, base, mapped, lastMapMatchedLanes, dist);
        lastMapMatchedLanes = latch.lanes();
        return shown;
    }
    StockTurn.Frame applyMapMatch(StockTurn.Frame base, Maneuver maneuver, int displayIcon, long dist, String tag) {
        lastMapMatchedLanes = stubMapMatchedLanes;
        matchedStockLabel = stubStockLabel;
        matchedMapTunnel = stubMapTunnel;
        if (stubRoadFeatureIcon > 0) return StockTurn.build(maneuver, stubRoadFeatureIcon, dist, base.near)
                .withRoadFeatureIcon(stubRoadFeatureIcon);
        return base;
    }
    boolean pe00Missing, phoneTunnelSent;
    long lastPe00Bucket = Long.MIN_VALUE, lastPe00Ms = Long.MIN_VALUE;
    boolean cpTunnelWant, aaTunnelWant;
    boolean posTunnelWant; long posTunnelDist = -1L, posTunnelHoldUntil = -1L, posTunnelFixMs = -1L, posTunnelFixDist = -1L, posTunnelLogged = Long.MIN_VALUE;
    float posTunnelFixSpeed; static final long POS_TUNNEL_HOLD_MS = 600000L;
    boolean posTollWant; long posTollDist = -1L; int cpTollIcon; long cpTollMeters = -1L; boolean cpTollDrawn;
    long cpTunnelDist = -1L, aaTunnelDist = -1L;
    int currentIcon1, currentIcon2;
    long currentDist=-1; String currentRoadName;
    boolean refreshOwnership() { return allowed; }
    long subMeters=-1, subSeconds=-1, subArrivalMs=-1L, lastSubMs=Long.MIN_VALUE; boolean subInfoMissing; int subSends;
    Object getApplicationContext() { return null; }
    void writeDebugLog(String s) {}
    static String hex(byte[] a) { return a == null ? "null" : "bytes[" + a.length + "]"; }
    void logLaneBits(byte[] frame) {}
    int outputErrors; boolean expectErrors;
    boolean outputError(Throwable e) { if (!expectErrors) throw new AssertionError(e); outputErrors++; cluster = null; lastPe00Bucket = Long.MIN_VALUE; return false; }
    static void check(boolean condition, String message) { if(!condition) throw new AssertionError(message); }
    public static void main(String[] args) {
        CoreLifecycleTest c=new CoreLifecycleTest();
        c.allowed=true; c.renderAaTbt(65,0,1900,"road");
        c.allowed=false; c.renderAaTbt(0,0,-1,null);
        check(!c.isAaGuidanceActive() && c.aaClearPending && c.cluster.clears==0, "clear state while stock owns display");
        c.flushAaClear(); check(c.cluster.clears==0, "do not clear stock HUD");
        c.allowed=true; c.flushAaClear(); check(c.cluster.clears==1 && !c.aaClearPending && !c.lastGuiding, "flush deferred clear");
        c.renderAaTbt(65,0,1000,"road"); c.session.active=true;
        c.renderAaTbt(0,0,-1,null);
        check(c.cluster.clears==1 && c.session.retries==1, "preserve CarPlay on AA end");
        c.session.active=false; c.renderAaTbt(0,0,-1,null);
        check(c.cluster.clears==1, "unrelated finish must not clear native HUD");
        c.renderAaTbt(65,0,1000,"old"); c.allowed=false; c.renderAaTbt(0,0,-1,null);
        c.allowed=true; c.renderAaTbt(66,0,2000,"new"); c.flushAaClear();
        check(c.cluster.clears==1 && c.aaRoute.icon()==66 && !c.aaClearPending, "new route replaces pending clear");
        // A failed AA turn write is retried once a second until it succeeds.
        CoreLifecycleTest r=new CoreLifecycleTest(); r.expectErrors=true;
        r.shared.failTbt=1; r.renderAaTbt(66,65,700,"road");
        check(r.outputErrors==1 && r.shared.turns==0 && r.aaRoute.routePending(), "failed AA turn stays pending");
        r.retryAaOutput();
        check(r.shared.turns==1 && r.shared.lastIcon==66 && r.shared.lastDist==700 && r.dist2cCalls>=1 && r.lastDist2c==700 && !r.aaRoute.routePending(), "AA turn and SubInfo2C sent with sideStreet=0");
        r.retryAaOutput(); check(r.shared.turns==1, "sent AA turn is not resent");
        r.shared.failLanes=1; r.renderAaLane(new byte[]{1});
        check(r.shared.laneWrites==0 && r.aaRoute.lanePending(), "failed AA lane stays pending");
        r.retryAaOutput(); check(r.shared.laneWrites==1 && !r.aaRoute.lanePending(), "AA lane resent after failure");
        r.shared.failTbt=1; r.renderAaTbt(67,0,500,"road"); r.session.active=true; r.retryAaOutput();
        check(r.shared.turns==1, "AA retry yields to active CarPlay");
        r.session.active=false; r.allowed=false; r.renderAaTbt(68,0,400,"road");
        check(r.shared.turns==1, "no AA write while stock owns display");
        r.allowed=true; r.renderAaTbt(66,65,6000,"far");
        check(r.shared.lastIcon==66 && r.shared.lastSideStreet==0 && r.shared.lastDist==6 && r.shared.lastDistErr==0 && r.shared.lastBarErr==-1 && r.shared.lastBarLevel==0, "AA far maneuver keeps its real icon, 6 km, sideStreet=0, barErr=-1");
        r.renderAaTbt(66,65,400,"near-road");
        check(r.shared.lastIcon==StockTurn.DISPLAY_TURN && r.shared.lastSideStreet==0x0005 && r.shared.lastDirection==45f && r.shared.lastCombi==0 && r.shared.lastDistErr==0 && r.shared.lastBarErr==0 && r.shared.lastBarLevel==100, "AA near maneuver switches to StockTurn 0x0d with bar 100");
        r.renderAaTbt(66,65,200,"near-road");
        check(r.shared.lastBarErr==0 && r.shared.lastBarLevel==50, "AA near maneuver drains bar to 50 at 200m");
        r.renderAaTbt(66,65,30,"near-road");
        check(r.shared.lastBarErr==0 && r.shared.lastBarLevel==10, "AA near maneuver drains bar to 10 at 30m");
        r.renderAaTbt(66,65,500,"near-road");
        check(r.shared.lastIcon==StockTurn.DISPLAY_TURN, "AA hysteresis holds near at 500m");
        r.renderAaTbt(66,65,600,"near-road");
        check(r.shared.lastIcon==66 && r.shared.lastSideStreet==0 && r.shared.lastBarErr==-1 && r.shared.lastBarLevel==0, "AA hysteresis exits to far icon at 600m with barErr=-1");
        // Near-view baseline expands if the same maneuver jumps up in distance (e.g. 10m -> 200m).
        CoreLifecycleTest expand = new CoreLifecycleTest(); expand.allowed = true;
        expand.renderAaTbt(66, 0, 10, "same-road");
        check(expand.shared.lastBarLevel == 100 && expand.aaNearGuideDist == 10L, "initial small near entry anchors baseline at 10m");
        expand.renderAaTbt(66, 0, 200, "same-road");
        check(expand.shared.lastBarLevel == 100 && expand.aaNearGuideDist == 200L, "larger distance within near view expands baseline to 200m");
        expand.renderAaTbt(66, 0, 100, "same-road");
        check(expand.shared.lastBarLevel == 50, "subsequent approach drains against expanded 200m baseline");

        // A turn with no update for EXPIRE_MS is cleared as if it had ended.
        CoreLifecycleTest x=new CoreLifecycleTest(); x.clock=1000;
        x.renderAaTbt(65,0,900,"road");
        x.clock=1000+AaRouteCache.EXPIRE_MS-1; x.expireAaRoute();
        check(x.isAaGuidanceActive() && x.shared.clears==0, "fresh AA turn kept");
        x.clock=1000+AaRouteCache.EXPIRE_MS; x.expireAaRoute();
        check(!x.isAaGuidanceActive() && x.shared.clears==1 && !x.aaClearPending, "stale AA turn cleared from HUD");
        x.expireAaRoute(); check(x.shared.clears==1, "expiry clears once");
        x.renderAaTbt(65,0,900,"road"); x.session.active=true; x.clock+=AaRouteCache.EXPIRE_MS; x.expireAaRoute();
        check(x.shared.clears==1 && x.session.retries==1, "expiry under CarPlay keeps CarPlay");

        // Distance sub-info clear failure keeps AA clear pending until retry succeeds.
        CoreLifecycleTest d=new CoreLifecycleTest(); d.expectErrors=true;
        d.renderAaTbt(65,0,1000,"road"); d.failDist2c=true; d.renderAaTbt(0,0,-1,null);
        check(d.aaClearPending && d.outputErrors==1 && d.cluster==null, "failed distance clear keeps AA clear pending");
        d.flushAaClear();
        check(!d.aaClearPending && !d.lastGuiding, "deferred clear finishes once distance clear succeeds");
        check(NavigationCluster.pe00Writes == 0, "non-tunnel AA routes never touch PE_00");

        // AA tunnel triggers PE_00 within 1000m and clears once on exit/non-tunnel.
        CoreLifecycleTest p=new CoreLifecycleTest(); p.expectErrors=true;
        p.renderAaTbtWithTunnel(0x5b,0,430,"남산1호터널",true);
        check(NavigationCluster.pe00Writes==1 && NavigationCluster.pe00Exist==1 && NavigationCluster.pe00Dist==400 && !p.aaRoute.routePending(), "AA tunnel sends PE_00");
        p.renderAaTbtWithTunnel(0x41,0,300,"일반도로",false);
        check(NavigationCluster.pe00Writes==2 && NavigationCluster.pe00Exist==0 && NavigationCluster.pe00Dist==0, "leaving tunnel clears PE_00 once");
        p.renderAaTbt(0,0,-1,null);
        check(NavigationCluster.pe00Writes==2, "normal AA end after non-tunnel does not repeat PE_00 clear");
        NavigationCluster.failPe00=1;
        p.renderAaTbtWithTunnel(0x5b,0,200,"북악터널",true);
        check(p.outputErrors==1 && p.aaRoute.routePending(), "failed PE_00 keeps route pending");
        p.retryAaOutput();
        check(NavigationCluster.pe00Writes==3 && NavigationCluster.pe00Exist==1 && NavigationCluster.pe00Dist==200 && !p.aaRoute.routePending(), "retry sends pending PE_00");
        p.renderAaTbt(0,0,-1,null);
        check(NavigationCluster.pe00Writes==4 && NavigationCluster.pe00Exist==0, "AA end clears active PE_00");

        // A time-only packet may not erase the distance when this route has none yet.
        CoreLifecycleTest totals=new CoreLifecycleTest(); totals.session.active=true;
        int initialSub=NavigationCluster.subWrites;
        check(!totals.sendSubInfo() && NavigationCluster.subWrites==initialSub, "active route with unknown totals does not blank distance");
        totals.subSeconds=1800; totals.subArrivalMs=123456;
        int sw=NavigationCluster.subWrites;
        check(!totals.sendSubInfo() && NavigationCluster.subWrites==sw, "unknown distance defers time-only packet");
        totals.subMeters=5000;
        check(totals.sendSubInfo() && NavigationCluster.subDistance==5, "known distance in km and clock sent together");
        totals.session.active=false; totals.subMeters=-1; totals.subSeconds=-1; totals.subArrivalMs=-1;
        check(totals.sendSubInfo() && NavigationCluster.subDistance==0 && NavigationCluster.subError==-3,
                "explicit route end still clears totals with the unknown distance code");
        // Successful PE_00 packets never repeat, including shutdown clears.
        CoreLifecycleTest q=new CoreLifecycleTest(); q.clock=10000;
        q.maintainTunnelPe00(); check(NavigationCluster.pe00Writes==0, "idle maintenance never touches PE_00");
        q.syncCarPlayTunnel(true,300); int w=NavigationCluster.pe00Writes;
        for(int i=0;i<10;i++){q.clock+=4000; q.maintainTunnelPe00();}
        check(NavigationCluster.pe00Writes==w, "successful tunnel never reasserted on timer");
        q.finalTunnelClear(); check(NavigationCluster.pe00Writes==w+1 && NavigationCluster.pe00Exist==0, "shutdown clears once");
        q.maintainTunnelPe00(); check(NavigationCluster.pe00Writes==w+1, "successful clear never repeats");
        // Position-based map tunnel merges with the maneuver tunnel: the nearer distance wins, either alone turns PE_00 on.
        CoreLifecycleTest pt=new CoreLifecycleTest(); pt.clock=10000;
        pt.posTunnelWant=true; pt.posTunnelDist=600; pt.applyTunnelPe00();
        check(NavigationCluster.pe00Exist==1 && NavigationCluster.pe00Dist==600, "position tunnel alone sends PE_00");
        pt.syncCarPlayTunnel(true,300);
        check(NavigationCluster.pe00Exist==1 && NavigationCluster.pe00Dist==300, "nearer maneuver tunnel wins");
        pt.posTunnelDist=0; pt.applyTunnelPe00();
        check(NavigationCluster.pe00Exist==1 && NavigationCluster.pe00Dist==0, "inside a position tunnel sends distance 0");
        pt.syncCarPlayTunnel(false,-1); pt.posTunnelWant=false; pt.posTunnelDist=-1; pt.applyTunnelPe00();
        check(NavigationCluster.pe00Exist==0, "both tunnel sources gone clears PE_00");
        pt.posTunnelWant=true; pt.posTunnelDist=100; pt.applyTunnelPe00(); pt.finalTunnelClear();
        check(NavigationCluster.pe00Exist==0 && !pt.posTunnelWant, "shutdown clears the position tunnel");
        // GPS lost before the mouth: the distance counts down at the last speed and the flag holds through the tunnel.
        CoreLifecycleTest gh=new CoreLifecycleTest(); gh.clock=10000;
        gh.posTunnelFixDist=300; gh.posTunnelFixMs=10000; gh.posTunnelFixSpeed=20f; gh.posTunnelHoldUntil=10000+600000;
        gh.setPositionTunnel(true,300,10000,"road");
        gh.holdPositionTunnel(15000,"hold_expired");
        check(gh.posTunnelWant && NavigationCluster.pe00Exist==1 && NavigationCluster.pe00Dist==200, "hold counts 300 m down to 200 m after 5 s at 20 m/s");
        gh.holdPositionTunnel(200000,"hold_expired");
        check(gh.posTunnelWant && NavigationCluster.pe00Dist==0, "inside the tunnel without GPS the flag stays at distance 0");
        gh.holdPositionTunnel(10000+600001,"hold_expired");
        check(!gh.posTunnelWant && NavigationCluster.pe00Exist==0, "the hold ends after 10 min without a fix");
        check(estimatedTunnelDistance(500,0f,9000)==500 && estimatedTunnelDistance(0,30f,9000)==0, "no speed keeps the fix distance");
        // Only an observed local failure remains pending for recovery.
        q.syncAaTunnel(true,400); q.expectErrors=true; NavigationCluster.failPe00=1;
        q.syncAaTunnel(false,-1); check(q.phoneTunnelSent, "failed clear stays pending");
        q.maintainTunnelPe00(); check(!q.phoneTunnelSent, "observed failed clear retried");
        CoreLifecycleTest k=new CoreLifecycleTest(); k.syncAaTunnel(true,300); w=NavigationCluster.pe00Writes;
        k.aaRoute.setOutputAllowed(false); k.yieldToStock(true);
        k.maintainTunnelPe00(); check(NavigationCluster.pe00Writes==w, "no clear over stock guidance");
        // Stale lanes: a new maneuver without lanes clears them once; a clear with nothing shown writes nothing.
        CoreLifecycleTest l=new CoreLifecycleTest(); l.clock=1000;
        l.renderAaLane(LaneFrame.clear()); check(NavigationCluster.laneClears==0, "no lane frame shown: clear writes nothing");
        l.renderAaLane(new byte[]{1,2,3}); check(NavigationCluster.laneWrites>=1, "lane frame written");
        int lc=NavigationCluster.laneClears; l.renderAaLane(LaneFrame.clear());
        check(NavigationCluster.laneClears==lc+1, "stale lanes cleared for a lane-less maneuver");
        l.renderAaLane(LaneFrame.clear()); check(NavigationCluster.laneClears==lc+1, "repeated lane clear is not rewritten");
        // Lane clearing is decided in queue order on the io thread, per new maneuver.
        CoreLifecycleTest m=new CoreLifecycleTest(); m.clock=1000;
        m.renderAaTbtWithTunnel(66,0,900,"road",false); m.renderAaLane(new byte[]{1,2,3});
        int mc=NavigationCluster.laneClears;
        m.renderAaTbtWithTunnel(66,0,800,"road",false); check(NavigationCluster.laneClears==mc, "same maneuver keeps its lanes");
        m.renderAaTbtWithTunnel(67,0,700,"road",false); check(NavigationCluster.laneClears==mc, "new maneuver that supplies lanes does not clear first");
        m.renderAaTbtWithTunnel(68,0,600,"road",false); check(NavigationCluster.laneClears==mc, "GPM turn update without lane data preserves lanes");
        m.renderAaTbtWithTunnel(69,0,500,"road",false); check(NavigationCluster.laneClears==mc, "subsequent turn does not invent lane clear");
        // Shutdown during AA guidance clears the AA outputs (stock idle) and the CarPlay session.
        CoreLifecycleTest sd=new CoreLifecycleTest(); sd.clock=1000; sd.renderAaTbt(66,0,900,"road"); int sdc=NavigationCluster.clears;
        sd.shutdownOutputs();
        check(NavigationCluster.clears==sdc+1 && !sd.aaRoute.isActive(), "shutdown clears active AA guidance");
        // AA must preserve stock trap/speed-limit data; CoreService never writes trap reset frames.
        CoreLifecycleTest t=new CoreLifecycleTest(); t.clock=1000; int tw=NavigationCluster.trapWrites;
        t.renderAaTbt(66,0,900,"road"); check(NavigationCluster.trapWrites==tw, "AA guidance preserves stock trap/speed-limit data");
        t.renderAaTbt(66,0,800,"road"); check(NavigationCluster.trapWrites==tw, "trap remains stock-owned across turn updates");
        t.renderAaTbt(0,0,-1,null); t.renderAaTbt(66,0,700,"road"); check(NavigationCluster.trapWrites==tw, "trap remains stock-owned after release and reacquire");
        check(NavigationCluster.pe00Background==0, "phone PE_00 never fabricates parking/air-condition/road-class fields");
        // Transient UNKNOWN HUD owner flickers must preserve near-view gauge baselines; confirmed STOCK ownership resets them.
        CoreLifecycleTest unk=new CoreLifecycleTest();
        unk.cpStockNear=true; unk.cpNearManeuverKey="m1"; unk.cpNearGuideDist=400L;
        unk.aaStockNear=true; unk.aaNearManeuverKey="a1"; unk.aaNearGuideDist=400L;
        unk.yieldToStock(false);
        check(unk.cpStockNear && "m1".equals(unk.cpNearManeuverKey) && unk.cpNearGuideDist==400L
                && unk.aaStockNear && "a1".equals(unk.aaNearManeuverKey) && unk.aaNearGuideDist==400L,
                "transient UNKNOWN owner must preserve near-view gauge baselines");
        unk.yieldToStock(true);
        check(!unk.cpStockNear && unk.cpNearManeuverKey==null && unk.cpNearGuideDist==0L
                && !unk.aaStockNear && unk.aaNearManeuverKey==null && unk.aaNearGuideDist==0L,
                "confirmed STOCK owner must reset near-view gauge baselines");
        CoreLifecycleTest sm = new CoreLifecycleTest();
        check(sm.smoothOwnership(StockGuidance.UNKNOWN) == StockGuidance.UNKNOWN, "cold start UNKNOWN stays fail-closed");
        check(sm.smoothOwnership(StockGuidance.IDLE) == StockGuidance.IDLE, "IDLE confirmed");
        check(sm.smoothOwnership(StockGuidance.UNKNOWN) == StockGuidance.IDLE, "1st transient UNKNOWN smoothed");
        check(sm.smoothOwnership(StockGuidance.UNKNOWN) == StockGuidance.IDLE, "2nd transient UNKNOWN smoothed");
        check(sm.smoothOwnership(StockGuidance.UNKNOWN) == StockGuidance.UNKNOWN, "3rd consecutive UNKNOWN yields");
        check(sm.smoothOwnership(StockGuidance.IDLE) == StockGuidance.IDLE, "IDLE re-confirmed");
        check(sm.smoothOwnership(StockGuidance.ACTIVE) == StockGuidance.ACTIVE, "STOCK ACTIVE yields immediately");
        check(sm.smoothOwnership(StockGuidance.UNKNOWN) == StockGuidance.UNKNOWN, "UNKNOWN after ACTIVE stays fail-closed");
        check(phoneTakesHud(StockGuidance.ACTIVE, false, true, true), "phone-first: live phone route keeps the HUD over a set stock route");
        check(phoneTakesHud(StockGuidance.UNKNOWN, false, true, true), "phone-first: unreadable stock state does not drop live phone guidance");
        check(!phoneTakesHud(StockGuidance.ACTIVE, false, false, true), "phone-first off: stock route keeps the HUD (old behaviour)");
        check(!phoneTakesHud(StockGuidance.ACTIVE, false, true, false), "phone-first: no phone route, stock keeps the HUD");
        check(!phoneTakesHud(StockGuidance.ACTIVE, true, true, true), "phone-first: never while stopping");
        check(!phoneTakesHud(StockGuidance.IDLE, false, true, true), "phone-first: idle stock needs no override");

        // B5: (1) 0x8007 ticks must not wipe SLN1 merged lanes; (2) Turn 1 phone lanes -> Turn 2 no phone lanes emits HAF immediately.
        CoreLifecycleTest b5 = new CoreLifecycleTest(); b5.clock = 1000L;
        AaNavigationState.Snapshot turn1 = new AaNavigationState.Snapshot();
        turn1.icon = 0x46; turn1.distanceMeters = 500L; turn1.road = "R1";
        turn1.laneBytes = new byte[]{(byte) 0xf1, 1, 0, 2};
        b5.aaModern.nextSnap = turn1;
        b5.acceptModernAa(new AaNavigationParser.Event());
        check(b5.aaLanesFromPhone && b5.aaRoute.lanes()[1] == 1, "Turn 1 AA phone lanes emitted");
        // Now Turn 2 has no phone lanes, and HAF supplies map-matched lanes in applyMapMatch.
        byte[] hafLanes = new byte[]{(byte) 0xf1, 2, 0, 1, 2};
        b5.stubMapMatchedLanes = hafLanes;
        AaNavigationState.Snapshot turn2 = new AaNavigationState.Snapshot();
        turn2.icon = 0x43; turn2.distanceMeters = 400L; turn2.road = "R2";
        turn2.laneBytes = LaneFrame.clear();
        b5.clock = 2000L;
        b5.aaModern.nextSnap = turn2;
        int clearsBefore = NavigationCluster.laneClears;
        int writesBefore = NavigationCluster.laneWrites;
        b5.acceptModernAa(new AaNavigationParser.Event());
        check(!b5.aaLanesFromPhone && NavigationCluster.laneWrites == writesBefore + 1
                && NavigationCluster.laneClears == clearsBefore
                && java.util.Arrays.equals(b5.aaRoute.lanes(), hafLanes),
                "Turn 2 entry without phone lanes clears Turn 1 phone lanes before writeAaRoute and emits HAF immediately");
        // Now SLN1 supplies merged lanes (aaLanesFromPhone=false), and a 1Hz 0x8007 tick arrives with clear phone lanes.
        byte[] slnLanes = new byte[]{(byte) 0xf1, 3, 0, 1, 1, 2};
        b5.aaLanesFromPhone = false;
        b5.aaRoute.updateLanes(slnLanes, 3000L);
        b5.lastStockIdleLane = slnLanes; b5.lastStockIdleLaneMs = 3000L;
        AaNavigationState.Snapshot tick = new AaNavigationState.Snapshot();
        tick.icon = 0x43; tick.distanceMeters = 350L; tick.road = "R2"; tick.laneBytes = LaneFrame.clear();
        b5.clock = 3500L;
        b5.aaModern.nextSnap = tick;
        clearsBefore = NavigationCluster.laneClears;
        b5.acceptModernAa(new AaNavigationParser.Event());
        check(NavigationCluster.laneClears == clearsBefore && java.util.Arrays.equals(b5.aaRoute.lanes(), slnLanes),
                "1Hz 0x8007 update must not wipe SLN1 merged lanes");
        b5.stubMapMatchedLanes = null;
        b5.clock = 8200L;
        b5.acceptModernAa(new AaNavigationParser.Event());
        check(NavigationCluster.laneClears == clearsBefore + 1
                && java.util.Arrays.equals(b5.aaRoute.lanes(), LaneFrame.clear()),
                "AA clears a synthesized lane when both stock and map evidence expire");
        b5.acceptModernAa(new AaNavigationParser.Event());
        check(NavigationCluster.laneClears == clearsBefore + 1, "expired AA fallback is cleared only once");
        b5.clock = 65000L;
        b5.lastMapMatchedLanes = hafLanes;
        b5.updateAaLaneOutput(0x43, null, b5.clock, b5.aaStockIcon);
        b5.clock = 8200L + AaRouteCache.EXPIRE_MS;
        b5.expireAaRoute();
        check(!b5.aaRoute.isActive(), "a synthesized lane update cannot keep a silent AA route alive");

        CoreLifecycleTest feature = new CoreLifecycleTest();
        byte[] phoneLane = LaneFrame.clear();
        phoneLane[1] = 1;
        phoneLane[3] = 2;
        phoneLane[0x13] = 1;
        feature.stubRoadFeatureIcon = 0x5a;
        feature.renderAaTbt(0x42,0x46,250,"ramp");
        check(NavigationCluster.lastIcon == 0x2d && NavigationCluster.lastListIcon == 0x5a
                && NavigationCluster.lastListSecond == 0x46,
                "AA sends stock near underpass frame and matching graphic ID in F2, preserving the next turn");
        feature.renderAaLane(phoneLane);
        check(NavigationCluster.lastLanes[0x45] == 1 && phoneLane[0x45] == 0,
                "AA uses the same underpass feature on the outgoing phone lanes without modifying the original");
        feature.stubRoadFeatureIcon = 0;
        feature.renderAaTbt(0x42,0x43,230,"different turn");
        check(NavigationCluster.lastListIcon == 0x42 && NavigationCluster.lastListSecond == 0x43,
                "next AA maneuver cannot inherit a previous map icon");
        check(NavigationCluster.lastLanes[0x45] == 0 && NavigationCluster.lastLanes[1] == 1,
                "AA refreshes the unchanged phone lanes without the old underpass mask");

        CoreLifecycleTest carplay = new CoreLifecycleTest();
        byte[] originalList = TurnFrame.encode(new int[]{0x42, 0x46}, "");
        carplay.stubRoadFeatureIcon = 0x57;
        check(carplay.tbt(null, 0x42, 0x46, 250) && carplay.turns(originalList)
                && NavigationCluster.lastIcon == 0x2b && NavigationCluster.lastListIcon == 0x57
                && NavigationCluster.lastListSecond == 0x46 && carplay.session.turnListInvalidations == 1,
                "CarPlay sends stock near overpass and invalidates a previously cached F2 list");
        check(carplay.lanes(phoneLane) && NavigationCluster.lastLanes[0x43] == 1,
                "CarPlay uses the same overpass feature in the outgoing phone lane mask");
        phoneLane[0x45] = 1;
        check(carplay.lanes(phoneLane) && NavigationCluster.lastLanes[0x43] == 0
                && NavigationCluster.lastLanes[0x45] == 1, "a native grade mask takes precedence");
        carplay.stubRoadFeatureIcon = 0;
        check(carplay.tbt(null, 0x42, 0x46, 230) && carplay.turns(originalList)
                && NavigationCluster.lastListIcon == 0x42 && carplay.session.turnListInvalidations == 2,
                "CarPlay restores the unmodified F2 icon when the match no longer supplies a feature");
        carplay.session.active = true;
        int laneRefresh = carplay.session.laneInvalidations;
        carplay.stubMapMatchedLanes = hafLanes;
        check(carplay.tbt(null, 0x42, 0x46, 225) && carplay.session.laneInvalidations == laneRefresh + 1,
                "CarPlay re-evaluates an unchanged phone lane frame when new map lanes arrive");
        check(carplay.lanes(LaneFrame.clear()) && java.util.Arrays.equals(NavigationCluster.lastLanes, hafLanes),
                "the unchanged CarPlay clear now sends the map lane frame");
        carplay.tbt(null, 0x42, 0x46, 224);
        check(carplay.session.laneInvalidations == laneRefresh + 1, "identical map lanes do not trigger another CarPlay write");
        carplay.stubMapMatchedLanes = null;
        check(carplay.tbt(null, 0x42, 0x46, 220) && carplay.session.laneInvalidations == laneRefresh + 2,
                "CarPlay re-evaluates lanes once when the map result goes away");
        check(carplay.lanes(LaneFrame.clear()) && java.util.Arrays.equals(NavigationCluster.lastLanes, LaneFrame.clear()),
                "CarPlay clears the old synthetic frame when no maps apply");

        // Map ATTR_TUNNEL governs PE_00 when confident; unmatched falls back to text.
        carplay.stubMapTunnel = 1;
        // A roundabout without an exit angle: nothing is cleared while the map is still being asked.
        int shownTurns = carplay.cluster.turns, clears = carplay.cluster.clears;
        carplay.rotaryPending = true;
        check(!carplay.tbt(null, 0, 0, 300) && carplay.cluster.turns == shownTurns && carplay.cluster.clears == clears,
                "a pending roundabout keeps what is shown");
        carplay.rotaryPending = false;
        carplay.stubRotary = new Maneuver(); carplay.stubRotary.type = 29; carplay.stubRotary.drivingSide = 0; carplay.stubRotary.junctionType = 1; carplay.stubRotary.exitAngle = 90;
        check(carplay.tbt(null, 0, 0, 300) && carplay.cluster.turns == shownTurns + 1,
                "the resolved roundabout is drawn");
        carplay.stubRotary = null;
        check(carplay.tbt(null, 0, 0, 300) && carplay.cluster.clears == clears + 1, "one the map does not know is cleared");
        check(carplay.tbt(null, 0x41, 0, 300) && carplay.syncCarPlayTunnel(false, 300)
                && carplay.cpTunnelWant && carplay.phoneTunnelSent,
                "confident map ATTR_TUNNEL asserts PE_00 even without tunnel text");
        carplay.stubMapTunnel = 0;
        check(carplay.tbt(null, 0x41, 0, 300) && carplay.syncCarPlayTunnel(true, 300)
                && !carplay.cpTunnelWant && !carplay.phoneTunnelSent,
                "confident map non-tunnel suppresses text-only tunnel PE_00");
        carplay.stubMapTunnel = -1;
        check(carplay.tbt(null, 0x41, 0, 300) && carplay.syncCarPlayTunnel(true, 300)
                && carplay.cpTunnelWant && carplay.phoneTunnelSent,
                "unmatched map falls back to phone tunnel text for PE_00");

        System.out.println("PASS Core lifecycle: stock ownership, deferred AA clear, CarPlay preservation, AA retry, expiry, and PE_00");
    }
'''
with tempfile.TemporaryDirectory(prefix='gen5w-core-lifecycle-') as tmp:
    path = Path(tmp)/'CoreLifecycleTest.java'
    matcher = (Path(__file__).resolve().parents[1] / 'app/src/kr/gen5w/map/HudMapMatcher.java').read_text(encoding='utf-8')
    label_body = matcher.split('    public static String displayLabel(', 1)[1].split('\n    }', 1)[0]
    label_stub = '\nclass HudMapMatcher { public static String displayLabel(' + label_body + '\n    } }\n'
    path.write_bytes((harness+'\n'+maneuver_src+'\n'+stockturn_src+'\n'+turnframe_src+'\n'+cache+'\n'+methods+'\n}\n'+label_stub).encode('utf-8'))
    subprocess.run(['javac','--release','8','-d',tmp,'-sourcepath',
                    os.pathsep.join(str(root / p) for p in ('app/src', 'probe/src')),
                    str(path)], check=True)
    subprocess.run(['java','-cp',tmp,'CoreLifecycleTest'], check=True)
