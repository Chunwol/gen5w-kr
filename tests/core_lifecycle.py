"""Run the production CoreService lifecycle methods with host boundary fakes."""
from pathlib import Path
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
    'private static NavigationCluster.CrossroadName crossroadName(',
    'private boolean sendTunnelPe00(', 'private boolean syncAaTunnel(',
    'private boolean applyTunnelPe00()', 'private boolean syncCarPlayTunnel(',
    'private void maintainTunnelPe00()', 'private void yieldAaToCarPlay()',
    'private void finalTunnelClear()', 'private void shutdownOutputs()', 'private void yieldToStock(', 'private int smoothOwnership(',
    'private void flushAaClear()', 'private void renderAaTbt(', 'private void renderAaTbtWithTunnel(final int icon, final int secondIcon, final long dist, final String road, final boolean tunnel) {',
    'private void renderAaTbtWithTunnel(final int icon, final int secondIcon, final long dist, final String road, final boolean tunnel, final Maneuver maneuver) {',
    'private void renderAaLaneNow(byte[] frame)', 'private void renderAaLane(', 'private void writeAaLanes(', 'private void writeAaRoute()',
    'private void retryAaOutput()', 'private void expireAaRoute()',
    'private void acceptModernAa(']).replace('kr.gen5w.diag.DebugTrace', 'DebugTrace').replace('kr.gen5w.hud.', '')
# The production route cache and stock turn builder, nested so the harness stays self-contained.
cache = (root/'app/src/kr/gen5w/hud/AaRouteCache.java').read_text(encoding='utf-8')
cache = cache[cache.index('public final class AaRouteCache'):].replace('public final class', 'static final class', 1)
maneuver_src = (root/'app/src/kr/gen5w/hud/Maneuver.java').read_text(encoding='utf-8')
maneuver_src = maneuver_src[maneuver_src.index('public final class Maneuver'):].replace('public final class', 'static final class', 1)
stockturn_src = (root/'app/src/kr/gen5w/hud/StockTurn.java').read_text(encoding='utf-8')
stockturn_src = stockturn_src[stockturn_src.index('public final class StockTurn'):].replace('public final class', 'static final class', 1)
harness = r'''
import java.util.*;
public class CoreLifecycleTest {
    static class Handler { void post(Runnable r) { r.run(); } }
    static class ClusterIcon {
        static final int OVERPASS_ENTRY_LC=0x58, OVERPASS_ENTRY_R=0x57, OVERPASS_SIDE_L=0x52, OVERPASS_SIDE_R=0x51;
        static final int UNDERPASS_ENTRY_LC=0x5b, UNDERPASS_ENTRY_R=0x5a, UNDERPASS_SIDE_L=0x55, UNDERPASS_SIDE_R=0x54;
        static final int IC_ENTER_C=0xa0, IC_ENTER_R=0xa1, IC_ENTER_L=0xa2, IC_EXIT_C=0xa3, IC_EXIT_R=0xa4, IC_EXIT_L=0xa5;
        static final int TOLL=0xb2, REST_AREA=0xb7, TUNNEL=0xb0;
        static int of(Maneuver m) { return -1; }
        static boolean tunnelAhead(int icon, String a, String b) {
            return (icon == 0x41 || icon == 0xac || icon == 0x42 || icon == 0x47 || icon == 0x90 || icon == 0x91 || icon == TUNNEL) && isTunnelText(a, b);
        }
        static boolean isTunnelText(String a, String b) {
            return (a != null && a.contains("터널")) || (b != null && b.contains("터널"));
        }
    }
    static class AaNavigationParser {
        static final int FORK_RIGHT=0xad, FORK_LEFT=0xae;
        static class Step { int aaType; Maneuver maneuver=new Maneuver(); int icon(){return 0;} }
        static class Event { int messageId, distanceMeters; java.util.List<Step> steps=new java.util.ArrayList<Step>(); }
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
        static int subWrites, subError; static float subDistance;
        void updateTBTSubInfo(float d,int err,int unit,int h,int m,int type,int format,float compass,int compassErr) {
            subWrites++; subDistance=d; subError=err;
        }
        // Static: production code replaces a failed binding with a new instance.
        static int clears, turns, laneWrites, failTbt, failLanes, lastIcon, lastSideStreet, lastCombi, lastDistErr, lastBarLevel, lastBarErr, pe00Writes, pe00Exist, failPe00, pe00Background, laneClears, trapWrites; static long lastDist, pe00Dist; static float lastDirection;
        static void reset() { clears=turns=laneWrites=failTbt=failLanes=lastIcon=lastSideStreet=lastCombi=lastDistErr=lastBarLevel=lastBarErr=pe00Writes=pe00Exist=failPe00=pe00Background=laneClears=trapWrites=0; lastDist=0; pe00Dist=-1; lastDirection=0f; }
        NavigationCluster(Object ctx) {}
        void updateTPCrossroadName(CrossroadName name) {}
        void updateTBTInfo(int i,int side,float a,float b,int c,int d,int e,int f,int g) {
            if (failTbt > 0) { failTbt--; throw new IllegalStateException("cluster binder died"); }
            if (i == 0) throw new AssertionError("displayType 0 is invalid/spinner on V039");
            lastSideStreet = side; lastDirection = a; lastCombi = d; lastDistErr = c; lastBarLevel = f; lastBarErr = g;
            if (i == TurnFrame.TBT_DISPLAY_IDLE) clears++; else { turns++; lastIcon = i; lastDist = (long) b; }
        }
        void updateTPTurnListNew(byte[] frame) {}
        void updateLaneInfo(byte[] frame) {
            if (failLanes > 0) { failLanes--; throw new IllegalStateException("cluster binder died"); }
            if (frame != null && frame.length == 1 && frame[0] == 0) laneClears++; else if (frame != null) laneWrites++;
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
    static class LaneFrame { static byte[] clear() { return new byte[]{0}; } }
    static class TurnFrame {
        static final int ICON_STRAIGHT = 0x41, TBT_DISPLAY_IDLE = 8, DIST_ERR_OK = 0, DIST_ERR_UNKNOWN = -3, SCALE_METER = 0, BAR_ERR_OK = 0, BAR_ERR_INVALID = -1;
        static final long FAR_STRAIGHT_THRESHOLD_M = Long.MAX_VALUE;
        static long farStraightThresholdMeters() { return FAR_STRAIGHT_THRESHOLD_M; }
        static byte[] clear() { return null; }
        static byte[] encode(int[] icons, String road) { return null; }
        static int effectiveIcon(int icon, long d) { return icon > 0 && d > FAR_STRAIGHT_THRESHOLD_M ? ICON_STRAIGHT : icon; }
        static float tbtDistanceValue(long d) { return d; }
        static int tbtDistanceError(long d) { return d < 0 ? DIST_ERR_UNKNOWN : DIST_ERR_OK; }
        static int tbtDistanceScale(long d) { return 0; }
        static int tbtDisplayType(int icon) { return icon > 0 ? icon : TBT_DISPLAY_IDLE; }
        static int tbtBarGraphLevel(int icon, long d, boolean near, long guide) {
            if (icon <= 0 || !near || d < 0) return 0;
            int r = StockTurn.remainRatio(d, near, guide);
            return (r >= 1 && r <= 10) ? r * 10 : 0;
        }
        static int tbtBarGraphError(int icon, long d, boolean near) { return (icon <= 0 || !near || d < 0) ? BAR_ERR_INVALID : BAR_ERR_OK; }
    }
    static class Session {
        static final long STOCK_IDLE_LANE_FALLBACK_DELAY_MS = 8000L;
        boolean active; int retries;
        boolean hasPhoneRoute() { return active; }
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
    byte[] lastMapMatchedLanes, stubMapMatchedLanes, lastStockIdleLane;
    String matchedStockLabel = "", cpStockLabel = "", aaStockLabel = "", stubStockLabel = "";
    StockTurn.Frame applyMapMatch(StockTurn.Frame base, Maneuver maneuver, int displayIcon, long dist, String tag) {
        if (stubMapMatchedLanes != null) lastMapMatchedLanes = stubMapMatchedLanes;
        matchedStockLabel = stubStockLabel;
        return base;
    }
    boolean pe00Missing, phoneTunnelSent;
    long lastPe00Bucket = Long.MIN_VALUE, lastPe00Ms = Long.MIN_VALUE;
    boolean cpTunnelWant, aaTunnelWant;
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
        check(r.shared.lastIcon==66 && r.shared.lastSideStreet==0 && r.shared.lastDist==6000 && r.shared.lastDistErr==0 && r.shared.lastBarErr==-1 && r.shared.lastBarLevel==0, "AA far maneuver keeps its real icon, sideStreet=0, barErr=-1");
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
        check(totals.sendSubInfo() && NavigationCluster.subDistance==5000, "known distance and clock sent together");
        totals.session.active=false; totals.subMeters=-1; totals.subSeconds=-1; totals.subArrivalMs=-1;
        check(totals.sendSubInfo() && NavigationCluster.subDistance==-1, "explicit route end still clears totals");
        // Successful PE_00 packets never repeat, including shutdown clears.
        CoreLifecycleTest q=new CoreLifecycleTest(); q.clock=10000;
        q.maintainTunnelPe00(); check(NavigationCluster.pe00Writes==0, "idle maintenance never touches PE_00");
        q.syncCarPlayTunnel(true,300); int w=NavigationCluster.pe00Writes;
        for(int i=0;i<10;i++){q.clock+=4000; q.maintainTunnelPe00();}
        check(NavigationCluster.pe00Writes==w, "successful tunnel never reasserted on timer");
        q.finalTunnelClear(); check(NavigationCluster.pe00Writes==w+1 && NavigationCluster.pe00Exist==0, "shutdown clears once");
        q.maintainTunnelPe00(); check(NavigationCluster.pe00Writes==w+1, "successful clear never repeats");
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

        System.out.println("PASS Core lifecycle: stock ownership, deferred AA clear, CarPlay preservation, AA retry, expiry, and PE_00");
    }
'''
with tempfile.TemporaryDirectory(prefix='gen5w-core-lifecycle-') as tmp:
    path = Path(tmp)/'CoreLifecycleTest.java'
    matcher = (Path(__file__).resolve().parents[1] / 'app/src/kr/gen5w/map/HudMapMatcher.java').read_text(encoding='utf-8')
    label_body = matcher.split('    public static String displayLabel(', 1)[1].split('\n    }', 1)[0]
    label_stub = '\nclass HudMapMatcher { public static String displayLabel(' + label_body + '\n    } }\n'
    path.write_bytes((harness+'\n'+maneuver_src+'\n'+stockturn_src+'\n'+cache+'\n'+methods+'\n}\n'+label_stub).encode('utf-8'))
    subprocess.run(['javac','--release','8','-d',tmp,str(path)], check=True)
    subprocess.run(['java','-cp',tmp,'CoreLifecycleTest'], check=True)
