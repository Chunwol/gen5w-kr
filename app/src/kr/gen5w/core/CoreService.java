package kr.gen5w.core;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.ServiceConnection;
import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;
import com.hkmc.cluster.NavigationCluster;
import com.tcc.iap2.IIap2Listener;
import com.tcc.iap2.IIap2Service;
import com.tcc.iap2.Iap2ListenerInfo;
import com.tcc.iap2.Iap2NotiMsg;
import java.util.List;
import kr.gen5w.hud.CameraFrame;
import kr.gen5w.hud.ClusterIcon;
import kr.gen5w.hud.AaRouteCache;
import kr.gen5w.hud.GuidanceParser;
import kr.gen5w.hud.GuidanceDiagnostics;
import kr.gen5w.hud.GuidanceSession;
import kr.gen5w.hud.GuidanceRequest;
import kr.gen5w.hud.HudVariant;
import kr.gen5w.hud.LaneFrame;
import kr.gen5w.hud.Maneuver;
import kr.gen5w.hud.MapFrameLatch;
import kr.gen5w.map.CameraBridge;
import kr.gen5w.map.RearCameraHold;
import kr.gen5w.hud.NotificationEpoch;
import kr.gen5w.hud.StockIdleLaneMerger;
import kr.gen5w.hud.TimeFrame;
import kr.gen5w.hud.TollText;
import kr.gen5w.hud.NativeWarningSupport;
import kr.gen5w.hud.TurnFrame;
import kr.gen5w.hud.SectionSpeed;
import kr.gen5w.hud.ZoneWarning;
import kr.gen5w.hud.StockTurn;
import kr.gen5w.map.CompactMapPackReader;
import kr.gen5w.map.HafAdasSpeedReader;
import kr.gen5w.map.HafAipCameraReader;
import kr.gen5w.map.HafMapReader;
import kr.gen5w.map.HudMapMatcher;
import kr.gen5w.map.RoadGraphSource;
import kr.gen5w.map.RoadTracker;
import kr.gen5w.map.StockRoad;
import kr.gen5w.map.VehiclePose;
import kr.gen5w.probe.Convert;
import kr.gen5w.probe.Item;

/** Receives route guidance under our own listener name and submits TP frames
 * through the stock cluster API. Requests the advertised route stream after
 * registration, without stopping shared stock guidance. No raw CAN or route
 * names/phone identifiers in logs. All route state is serialized on io.
 */
public final class CoreService extends Service {
    private static final String TAG = "Gen5wCore";
    private static final String PERM_HUD_INPUT = "kr.gen5w.permission.HUD_INPUT";
    private static final String ACTION_PHONE_GUIDING = "kr.gen5w.action.PHONE_GUIDING";
    private static final String ACTION_CAMERA = "kr.gen5w.action.CAMERA";
    public static final String ACTION_HUD_PREFS_CHANGED = "kr.gen5w.action.HUD_PREFS_CHANGED";
    private static final long PHONE_GUIDING_RENEW_MS = 2000L;
    private static final long RETRY_MS = 5000;
    private static final int AA_SOCKET_TIMEOUT_MS = 1000;
    private static final int AA_SOCKET_MAX_LINES = 16;
    private static final int UNKNOWN_YIELD_THRESHOLD = 3;
    private static final int NOTI_LIMIT_MAX_RESEND = 53;
    private HandlerThread worker;
    private Handler io, main;
    private HandlerThread mapWorker;
    private Handler mapHandler;
    private final IoDelayWatch ioDelayWatch = new IoDelayWatch(); // io thread only
    private final MapLookHandover mapLook = new MapLookHandover(); // io thread only
    private final ThreadLocal<Integer> nextIoTag = new ThreadLocal<Integer>();
    private static final int IO_TAG_CP_STATUS = 1;
    private static final int IO_TAG_CP_MANEUVER = 2;
    private static final int IO_TAG_CP_LANES = 3;
    private static final int IO_TAG_AA_TBT = 4;
    private static final int IO_TAG_AA_LANE = 5;

    /** Named io runnable for GUIDELATE reporting without affecting existing extracted test methods. */
    private static abstract class IoJob implements Runnable {
        final String name;
        final boolean guidance;
        IoJob(String name, boolean guidance) { this.name = name; this.guidance = guidance; }
    }
    private volatile boolean stopping;
    /** Per-thread state of {@link #keepCpuShare}; used only on the thread it describes. */
    private static final class ShareState { long checkedMs = Long.MIN_VALUE; String seen; int failed; }
    private static final long CPU_SHARE_CHECK_MS = 5000L;
    private final ShareState ioShare = new ShareState(), mapShare = new ShareState();
    private String statOlder, statNewer; // io thread only: first line of /proc/stat at the last two checks
    private boolean switchedOff; // set once in onCreate; nothing else is initialised then
    private boolean bound;
    private boolean registered;
    private IIap2Service iap2;
    private GuidanceSession session;
    private NavigationCluster cluster;
    private StockGuidance stockGuidance;
    private final AaRouteCache aaRoute = new AaRouteCache();
    private final kr.gen5w.hud.AaNavigationState aaModern = new kr.gen5w.hud.AaNavigationState();
    private String ownerState; // worker thread only
    private int lastConfirmedOwner = StockGuidance.UNKNOWN; // io thread only
    private int unknownStreak; // io thread only
    private String lastCrossroadSent; // io thread only
    private boolean lastPhoneGuidingSent; // io thread only
    private long lastPhoneGuidingSentMs = -PHONE_GUIDING_RENEW_MS; // io thread only
    private boolean lastPhonePrioritySent; // io thread only
    private int lastPhoneBarLevel; // io thread only; 0 when phone guidance is inactive
    private final NotificationEpoch epoch = new NotificationEpoch();
    /** Swallowed logNaviDebug failures reported so far (only the first few are logged). */
    private int logDebugErrors;
    private long outputEpoch = -1; // accessed only on io
    private int routeSourceCode; // worker thread; numeric diagnostics only
    private final GuidanceRequest guidanceRequest = new GuidanceRequest(); // synchronized internally
    private volatile boolean stockOwnsHud;
    private boolean cpStockNear;
    private String cpNearManeuverKey;
    private long cpNearGuideDist;
    private boolean aaStockNear;
    private String aaNearManeuverKey;
    private long aaNearGuideDist;
    private long aaPhoneLaneAtMs = -1L;
    private boolean aaLanesFromPhone;
    private byte[] lastStockIdleLane;
    private long lastStockIdleLaneMs = -1L;
    private VehiclePoseTracker poseTracker;
    /** Used only on io (HudMapMatcher); mapWorker has its own separate HafMapReader. */
    private volatile HafMapReader hafMapReader;
    /** Owned exclusively by mapWorker: road graph, route matcher, camera/notice/hump/ADAS readers, tracker. */
    private HafMapReader mapRoads;
    private HudMapMatcher mapRouteMatcher;
    private HafAipCameraReader cameraReader;
    private HafAdasSpeedReader roadLimitReader;
    /** Stock notice (school zones) and hump (speed bumps) layers; same record layout as the TP cameras. */
    private HafAipCameraReader noticeReader, humpReader;
    private final RoadTracker roadTracker = new RoadTracker(); // mapWorker thread only
    /** Our own estimate is only kept up for comparison and as a fallback while the engine names the road. */
    private static final int OWN_ROAD_EVERY = 3;
    private int ownRoadSkipped; // mapWorker thread only
    /** The junction of the phone's turn as last found on mapWorker, for the warnings along the same route. */
    private String foundRouteKey; // mapWorker thread only
    private boolean stockAgainstGps; // mapWorker thread only: the last stockEdge ran against the car
    private long foundRouteM; // mapWorker thread only: the distance it was found at
    private long foundRouteMs;
    private RoadGraphSource.RouteStep foundRoute;
    /** The road the stock engine has the car on, as last sent from com.mnsoft.navi. */
    private volatile StockRoad stockRoad;
    private String stockRoadLogged = "";
    private long stockRoadLogMs = -1L;
    private int versionCode; // set in onCreate
    private final JunctionLook cpJunction = new JunctionLook(), aaJunction = new JunctionLook(),
            rotaryJunction = new JunctionLook(); // io thread only
    private VehiclePose prevMapTrackPose; // mapWorker thread only
    private int prevMapLinkId, agreedSchoolId = Integer.MIN_VALUE; // mapWorker thread only: EntryRoad
    private final ZoneWarning zoneWarning = new ZoneWarning();
    private int zoneLogged;
    private static final HafAipCameraReader.AheadFilter SCHOOL_FILTER = new HafAipCameraReader.AheadFilter() {
        public boolean accepts(HafAipCameraReader.Camera c, double distanceM) {
            return c.grp == 1 && c.type == 4 && c.sub == 0;
        }
    };
    private static final HafAipCameraReader.AheadFilter BUMP_FILTER = new HafAipCameraReader.AheadFilter() {
        public boolean accepts(HafAipCameraReader.Camera c, double distanceM) {
            return c.grp == 1 && c.type == 10 && c.sub == 0;
        }
    };
    /** Road limit accepted after two equal readings; cleared after three blank ones. */
    private int roadLimitShown, roadLimitCandidate, roadLimitCandidateCount, roadLimitBlankCount;
    private String roadLimitLogged = "";
    private long roadLimitLogMs = -1L;
    /** HUD display items and start distances chosen on the in-car screen (HudOptions); io thread reads. */
    private volatile HudOptions hudOpts = HudOptions.defaults();
    private int cameraShadowId = Integer.MIN_VALUE;
    /** Camera shown on the last moving tick and its distance then; kept while the car stands. */
    private HafAipCameraReader.Camera shownCamera;
    private double shownCameraDistM = Double.NaN;
    private VehiclePose lastAppliedPose;
    private long lastAppliedPoseMs = -1L;
    private final SectionSpeed sectionSpeed = new SectionSpeed();
    private long sectionTickMs = -1L;
    private boolean sectionLogged;
    private long sectionAvgLogMs = -1L;
    private long cameraShadowLogMs = -1L;
    private static final long SLOW_MAP_WORK_MS = 400L;
    private boolean lastMapPhoneGuiding;
    private boolean lastMapCpActive;
    private boolean lastMapAaActive;
    private long lastMapOutputEpoch = -1L;
    private HudOptions lastMapHudOpts = HudOptions.defaults();
    private boolean lastMapMatchEnabled = true;
    private final Runnable cameraShadowTick = new Runnable() {
        public void run() {
            if (stopping) return;
            try { onCameraShadowTick(); } catch (RuntimeException e) { writeDebugLog("CAMERA_SHADOW: error=" + e.getClass().getSimpleName()); }
            if (!stopping && io != null) io.postDelayed(this, 1000L);
        }
    };
    private volatile HudMapMatcher mapMatcher;
    private volatile boolean mapMatchEnabled = true;
    private volatile boolean stockIdleLaneEnabled = true;
    /**
     * Stock idle lane frames never reached this service on the car before 0.3.193 (the forwarder set a socket
     * timeout before connecting, which Android 4.4 refuses), so what the merger makes of real frames has never
     * been seen. The 12-28/29 car log has frames with direction codes the merger does not know (0x09, 0x0c, 0x10,
     * 0x12). Until its result is compared with the phone's own lanes the frames are logged, not drawn.
     */
    private static final boolean STOCK_IDLE_LANE_SHADOW = true;
    private void logStockIdleLane(byte[] frame) {
        if (!stockIdleLaneEnabled || frame == null || frame.length != StockIdleLaneMerger.FRAME_LEN) return;
        int n = Math.min(frame[1] & 0xff, 8);
        StringBuilder lanes = new StringBuilder(), dirs = new StringBuilder();
        for (int i = 0; i < n; i++) {
            lanes.append(Integer.toHexString(0x100 | (frame[2 + i] & 0xff)).substring(1));
            if (i > 0) dirs.append(' ');
            for (int s = 0; s < 3; s++) {
                dirs.append(Integer.toHexString(0x100 | (frame[0x13 + 3 * i + s] & 0xff)).substring(1));
            }
        }
        writeDebugLog("IDLELANE: n=" + (frame[1] & 0xff) + " lanes=" + lanes + " dirs=" + dirs
                + " known=" + StockIdleLaneMerger.isValidStockIdleFrame(frame));
    }
    private volatile boolean hafLaneEnabled = true;
    private byte[] lastMapMatchedLanes;
    private String matchedStockLabel = ""; // last applyMapMatch call, io thread only
    private int matchedMapTunnel = -1; // -1 unknown/disabled, 0 map non-tunnel, 1 map ATTR_TUNNEL
    private String cpStockLabel = "", aaStockLabel = "";
    private int cpStockIcon = ClusterIcon.NONE, aaStockIcon = ClusterIcon.NONE;
    private int cpMapTunnel = -1, aaMapTunnel = -1;
    private volatile String mapMatchInitSummary = "";
    private long lastMapMatchLogMs = -1L;
    private int stockLaneUid = -1;

    @Override public void onCreate() {
        super.onCreate();
        restoreStarKey("create"); // independent of the HUD switch below
        // Switched off from the in-car screen: start nothing and end at once.
        if (HudSwitch.isOff(new java.io.File(getApplicationInfo().dataDir))) {
            switchedOff = true;
            stopSelf();
            return;
        }
        syncHudPreferences();
        lastMapHudOpts = hudOpts;
        lastMapMatchEnabled = mapMatchEnabled;
        main = new Handler(getMainLooper());
        worker = new HandlerThread("gen5w-route"); worker.start();
        io = new Handler(worker.getLooper()) {
            @Override public boolean sendMessageAtTime(android.os.Message msg, long uptimeMillis) {
                Integer tag = nextIoTag.get();
                if (tag != null && msg.arg1 == 0) msg.arg1 = tag.intValue();
                return super.sendMessageAtTime(msg, uptimeMillis);
            }
            @Override public void dispatchMessage(android.os.Message msg) {
                long startMs = android.os.SystemClock.uptimeMillis();
                long cpu0 = android.os.Debug.threadCpuTimeNanos();
                Runnable cb = msg.getCallback();
                String name = ioJobName(cb, msg.arg1);
                if (isGuidanceIoJob(cb, msg.arg1) && msg.getWhen() > 0L) {
                    String late = ioDelayWatch.checkGuidanceWait(msg.getWhen(), startMs);
                    if (late != null) writeDebugLog(late + cpuShareNote());
                }
                try {
                    super.dispatchMessage(msg);
                } finally {
                    long endMs = android.os.SystemClock.uptimeMillis();
                    long cpu1 = android.os.Debug.threadCpuTimeNanos();
                    ioDelayWatch.recordJob(name, startMs, endMs,
                            cpu0 < 0L || cpu1 < cpu0 ? -1L : (cpu1 - cpu0) / 1000000L);
                    syncMapLookState();
                    if (keepCpuShare("io", ioShare, endMs)) {
                        statOlder = statNewer;
                        statNewer = firstLine(readSmallFile("/proc/stat", 256));
                    }
                }
            }
        };
        mapWorker = new HandlerThread("gen5w-map"); mapWorker.start();
        mapHandler = new Handler(mapWorker.getLooper());
        scheduleStarKeyChecks();
        poseTracker = new VehiclePoseTracker(getApplicationContext(), worker.getLooper());
        try { versionCode = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; }
        catch (Throwable e) { Log.i(TAG, "own version unavailable"); }
        try {
            ApplicationInfo navi = getPackageManager().getApplicationInfo("com.mnsoft.navi", 0);
            if ((navi.flags & ApplicationInfo.FLAG_SYSTEM) != 0) stockLaneUid = navi.uid;
        } catch (Throwable e) { Log.i(TAG, "SLN1 peer lookup unavailable"); }
        io.post(new IoJob("init", false) {
            public void run() {
                purgeLegacyDebugLogs();
                recordWarningCapability();
                recordHudVariant();
                CompactMapPackReader pack = CompactMapPackReader.openDefault(
                        new java.io.File("/data/nemesis/gen5wkr/map-pack.g5m"));
                final HafMapReader haf = HafMapReader.probeDefault();
                hafMapReader = haf;
                final CompactMapPackReader fallback = pack;
                mapMatchInitSummary = "MAPMATCH_INIT: haf=" + haf.getProbeSummary() + " pack=" + pack.getStatus();
                writeDebugLog(mapMatchInitSummary);
                if (!stopping && mapHandler != null) {
                    mapHandler.post(new Runnable() {
                        public void run() { initMapWorkerReaders(haf, fallback); }
                    });
                }
            }
        });
        stockGuidance = new StockGuidance();
        session = new GuidanceSession(new GuidanceSession.StockSink() {
            public boolean tbt(int icon, int secondIcon, long meters) {
                return tbt(null, icon, secondIcon, meters);
            }
            public boolean tbt(Maneuver maneuver, int icon, int secondIcon, long meters) {
                if (!refreshOwnership()) return false;
                if (icon <= 0) {
                    Maneuver resolved = resolveMapRoundabout(maneuver, meters);
                    if (resolved != null) {
                        maneuver = resolved;
                        icon = ClusterIcon.of(resolved);
                    } else if (rotaryPending) {
                        return false; // not known yet is not "no turn": what is shown stays until applyJunction draws it
                    }
                }
                long tollMeters = StockTurn.tollBeforeManeuver(posTollWant, posTollDist, icon, meters);
                cpTollIcon = icon; cpTollMeters = meters; cpTollDrawn = tollMeters >= 0L;
                if (tollMeters >= 0L) {
                    maneuver = null;
                    secondIcon = icon;
                    icon = ClusterIcon.TOLL;
                    meters = tollMeters;
                }
                int previousStockIcon = cpStockIcon;
                byte[] previousMapLanes = lastMapMatchedLanes;
                cpStockIcon = ClusterIcon.NONE;
                try {
                    if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
                    boolean clearing = icon <= 0;
                    StockTurn.Frame frame;
                    if (clearing) {
                        cpStockNear = false;
                        cpNearManeuverKey = null;
                        cpFrameLatch.reset();
                        cpNearGuideDist = 0L;
                        lastMapMatchedLanes = null;
                        matchedStockLabel = "";
                        matchedMapTunnel = -1;
                        frame = new StockTurn.Frame(TurnFrame.TBT_DISPLAY_IDLE, 0, 0, 0, false);
                    } else {
                        String key = StockTurn.maneuverKey(maneuver, icon, maneuver != null ? maneuver.afterRoad : null);
                        if (cpNearManeuverKey == null || !cpNearManeuverKey.equals(key)) {
                            cpStockNear = false;
                            cpNearManeuverKey = key;
                            cpNearGuideDist = 0L;
                            lastMapMatchedLanes = null;
                        }
                        boolean wasNear = cpStockNear;
                        frame = StockTurn.build(maneuver, icon, meters, cpStockNear);
                        if (frame.near) {
                            long candidate = StockTurn.guideDistance(meters);
                            cpNearGuideDist = !wasNear ? candidate : Math.max(cpNearGuideDist, candidate);
                        } else {
                            cpNearGuideDist = 0L;
                        }
                        cpStockNear = frame.near;
                        if (tollMeters >= 0L) {
                            cpFrameLatch.reset();
                            frame = frame.withRoadFeatureIcon(ClusterIcon.TOLL);
                        } else {
                            frame = latchMapFrame(cpFrameLatch, frame, applyMapMatch(frame, maneuver, icon, meters, "CP"),
                                    MapFrameLatch.key(maneuver, icon), meters, "CP");
                        }
                    }
                    if (!cpStockLabel.equals(matchedStockLabel)) {
                        cpStockLabel = matchedStockLabel;
                        session.invalidateTurnList();
                    }
                    cpMapTunnel = clearing ? -1 : matchedMapTunnel;
                    float distVal = clearing ? 0f : TurnFrame.tbtDistanceValue(meters);
                    int distErr = clearing ? TurnFrame.DIST_ERR_UNKNOWN : TurnFrame.tbtDistanceError(meters);
                    int distScale = clearing ? TurnFrame.SCALE_METER : TurnFrame.tbtDistanceScale(meters);
                    int barLevel = TurnFrame.tbtBarGraphLevel(clearing ? 0 : icon, clearing ? -1L : meters, frame.near, cpNearGuideDist);
                    int barErr = TurnFrame.tbtBarGraphError(clearing ? 0 : icon, clearing ? -1L : meters, frame.near);
                    if (!clearing) notifyNaviPhoneGuiding(true, barLevel);
                    cluster.updateTBTInfo(
                            frame.displayType,
                            frame.sideStreet,
                            frame.directionDegrees,
                            distVal,
                            distErr,
                            frame.combiSideStreet,
                            distScale,
                            barLevel,
                            barErr);
                    if (!sendHudDistance2C(clearing ? -1L : meters)) return false;
                    cpStockIcon = frame.roadFeatureIcon;
                    if (clearing && !session.hasPhoneRoute() && !isAaGuidanceActive()) notifyNaviPhoneGuiding(false);
                    DriveLog.core(24, icon, secondIcon, meters, 1, 0, 0);
                    kr.gen5w.diag.DebugTrace.event("hud.output.tbt", icon, secondIcon, meters);
                    writeDebugLog("OURS updateTBTInfo " + frame.displayType + " " + frame.sideStreet + " " + frame.directionDegrees + " " + distVal
                            + " " + distErr + " " + frame.combiSideStreet + " " + distScale + " " + barLevel + " " + barErr);
                    writeDebugLog("TBT: 1st=0x" + Integer.toHexString(frame.displayType)
                            + " 2nd=0x" + Integer.toHexString(clearing ? 0 : secondIcon)
                            + " dist=" + (clearing ? -1L : meters) + "m"
                            + (maneuver != null && !clearing ? " idx=" + maneuver.index + " type=" + maneuver.type : "")
                            + (frame.near ? " near mask=0x" + Integer.toHexString(frame.sideStreet) + " dir=" + frame.directionType : " far"));
                    return true;
                } catch (RuntimeException e) { return outputError(e); }
                  catch (LinkageError e) { return outputError(e); }
                  finally {
                      if (session != null) {
                          if (previousStockIcon != cpStockIcon) session.invalidateTurnList();
                          if (previousStockIcon != cpStockIcon || !java.util.Arrays.equals(previousMapLanes, lastMapMatchedLanes)) {
                              session.invalidateLanes();
                          }
                      }
                  }
            }
            public boolean remaining(long meters) {
                subMeters = meters;
                return sendSubInfo();
            }
            public boolean timeRemaining(long seconds) {
                subSeconds = seconds;
                subArrivalMs = (seconds < 0 || seconds > TimeFrame.MAX_SECONDS) ? -1L : System.currentTimeMillis() + seconds * 1000L;
                return sendSubInfo();
            }
            /** Stock DiPO sends type 0 plus the name to updateTPFlexibleDestinationName. */
            public boolean destination(String name) {
                if (destMissing) return true;
                if (!refreshOwnership()) return false;
                try {
                    if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
                    NavigationCluster.DestinationName d = new NavigationCluster.DestinationName();
                    d.type = 0;
                    d.name = name;
                    cluster.updateTPFlexibleDestinationName(d);
                    writeDebugLog("DEST: \"" + name + "\"");
                    return true;
                } catch (NoSuchMethodError e) { destMissing = true; return true; }
                  catch (RuntimeException e) { return outputError(e); }
                  catch (LinkageError e) { return outputError(e); }
            }
            public boolean lanes(byte[] frame) {
                if (!refreshOwnership()) return false;
                try {
                    if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
                    byte[] out = hudOpts.lanes ? frame : LaneFrame.clear();
                    if (hudOpts.lanes && mapMatchEnabled && hafLaneEnabled && lastMapMatchedLanes != null
                            && session != null && session.hasPhoneRoute()
                            && java.util.Arrays.equals(frame, LaneFrame.clear())) {
                        out = lastMapMatchedLanes;
                    }
                    out = LaneFrame.withRoadFeature(out, cpStockIcon);
                    cluster.updateLaneInfo(out);
                    writeDebugLog("OURS updateLaneInfo " + hex(out));
                    logLaneBits(out);
                    return true;
                } catch (RuntimeException e) { return outputError(e); }
                  catch (LinkageError e) { return outputError(e); }
            }
            public boolean turns(byte[] frame) {
                if (!refreshOwnership()) return false;
                try {
                    if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
                    String phoneLabel = session == null || frame.length <= 5 ? "" : session.currentRoad();
                    String stockLabel = frame.length <= 5 ? "" : cpStockLabel;
                    int listIcon = frame.length <= 5 ? 0
                            : (mapMatchEnabled && cpStockIcon > 0 ? cpStockIcon : (frame[2] & 0xff));
                    String road = frame.length <= 5 ? ""
                            : TurnFrame.displayRoadName(
                                    HudMapMatcher.displayLabel(phoneLabel, stockLabel, mapMatchEnabled),
                                    listIcon, cpTunnelWant);
                    byte[] output = frame.length <= 5 ? frame
                            : TurnFrame.withRoadName(
                                    mapMatchEnabled ? TurnFrame.withFirstIcon(frame, cpStockIcon) : frame, road);
                    cluster.updateTPTurnListNew(output);
                    writeDebugLog("OURS updateTPTurnListNew " + hex(output));
                    if (!road.equals(lastCrossroadSent)) {
                        try {
                            cluster.updateTPCrossroadName(crossroadName(road));
                            writeDebugLog("OURS updateTPCrossroadName \"" + road + "\"");
                            lastCrossroadSent = road;
                        } catch (NoSuchMethodError ignored) { }
                    }
                    DriveLog.core(26, output.length > 1 ? output[1] & 255 : -1,
                            output.length > 2 ? output[2] & 255 : -1,
                            output.length > 3 ? output[3] & 255 : -1, 1, output.length,
                            output.length > 4 ? output[4] & 255 : -1);
                    return true;
                } catch (RuntimeException e) { return outputError(e); }
                  catch (LinkageError e) { return outputError(e); }
            }
            public boolean tunnel(boolean active, long distanceMeters) {
                return syncCarPlayTunnel(active, distanceMeters);
            }
        }, new GuidanceSession.Clock() {
            public long nowMs() { return now(); }
        });
        session.setOutputAllowed(false);
        io.postDelayed(outputRetry, 1000);
        IntentFilter filter = new IntentFilter();
        filter.addAction("kr.gen5w.action.AA_TBT");
        filter.addAction("kr.gen5w.action.AA_LANE");
        filter.addAction("com.google.android.apps.auto.navigation.TBT");
        registerReceiver(aaReceiver, filter, PERM_HUD_INPUT, null);

        IntentFilter mediaFilter = new IntentFilter();
        mediaFilter.addAction("com.android.music.metachanged");
        mediaFilter.addAction("com.android.music.playstatechanged");
        mediaFilter.addAction("com.spotify.music.metadatachanged");
        mediaFilter.addAction("com.google.android.music.metachanged");
        mediaFilter.addAction("kr.gen5w.action.MEDIA_TRACK");
        registerReceiver(mediaReceiver, mediaFilter);

        IntentFilter sysFilter = new IntentFilter();
        sysFilter.addAction(AaRouteCache.GPM_FINISH);
        registerReceiver(systemReceiver, sysFilter);

        startAaSocketServer();
        bind();
    }
    private void syncHudPreferences() {
        java.io.File dataDir = new java.io.File(getApplicationInfo().dataDir);
        boolean limit3km = HudSwitch.isFarStraight3km(dataDir);
        TurnFrame.setFarStraightThresholdMeters(
                limit3km ? TurnFrame.STOCK_FAR_STRAIGHT_THRESHOLD_M : TurnFrame.FAR_STRAIGHT_THRESHOLD_M);
        mapMatchEnabled = HudSwitch.isMapMatchEnabled(dataDir);
        stockIdleLaneEnabled = HudSwitch.isStockIdleLaneEnabled(dataDir);
        hafLaneEnabled = HudSwitch.isHafLaneEnabled(dataDir);
        HudOptions previous = hudOpts;
        hudOpts = HudOptions.read(dataDir);
        if (!mapMatchEnabled || !hafLaneEnabled) lastMapMatchedLanes = null;
        writeDebugLog("HUD_PREFS: far3km=" + limit3km + " mapMatch=" + mapMatchEnabled
                + " idleLane=" + stockIdleLaneEnabled + " hafLane=" + hafLaneEnabled + " " + hudOpts.summary());
        if (io != null && !previous.format().equals(hudOpts.format())) {
            io.post(new IoJob("prefs", false) { public void run() { reapplyHudOptions(); } });
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (switchedOff) return START_NOT_STICKY;
        if (intent != null && ACTION_HUD_PREFS_CHANGED.equals(intent.getAction())) {
            syncHudPreferences();
            io.post(new IoJob("prefs", false) {
                public void run() {
                    if (!refreshOwnership()) return;
                    if (session != null && session.hasPhoneRoute()) {
                        session.invalidateOutput();
                        session.rerender();
                    }
                    else if (isAaGuidanceActive()) {
                        aaRoute.invalidateOutput();
                        writeAaRoute();
                    }
                }
            });
            return START_STICKY;
        }
        if (intent != null && (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                || "com.hkmc.intent.action.SYSTEM_POWERON".equals(intent.getAction()))) {
            disconnected();
            io.post(new IoJob("variant", false) { public void run() { recordHudVariant(); } });
            scheduleStarKeyChecks();
            main.removeCallbacks(registerRetry); register();
        }
        return START_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }

    /** A late user-profile restore (stock onUserTypeChanged) can revert the key again after boot. */
    private void scheduleStarKeyChecks() {
        final long[] delays = {20000L, 90000L};
        for (final long d : delays) {
            io.postDelayed(new IoJob("starKey", false) { public void run() { restoreStarKey("t+" + (d / 1000) + "s"); } }, d);
        }
    }

    /**
     * Re-binds the Star key when the in-car switch is on but stock restoreCustomKeyCode() put
     * the default back. Uses the stock setter (IModeManager.setCustomKey, transaction 37), which
     * also rewrites the per-user backup in /oem_data/mode, exactly like the stock settings app.
     */
    static void restoreStarKey(String why) {
        String prop = null;
        try {
            prop = (String) Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class).invoke(null, "persist.sys.key.custom");
        } catch (Throwable ignored) {}
        int d = StarKeyPolicy.decide(new java.io.File(StarKeyPolicy.MARKER).isFile(), prop);
        if (d != StarKeyPolicy.APPLY) {
            if (d != StarKeyPolicy.OFF) Log.i(TAG, "STAR_KEY: " + why + " " + StarKeyPolicy.name(d) + " prop=" + prop);
            return;
        }
        String result;
        android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
        try {
            IBinder b = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "com.hkmc.micom.mode");
            if (b == null) {
                result = "no-service";
            } else {
                data.writeInterfaceToken("com.hkmc.mode.IModeManager");
                data.writeString(StarKeyPolicy.ACTION);
                b.transact(37, data, reply, 0);
                reply.readException();
                result = "set=" + (reply.readInt() != 0);
            }
        } catch (Throwable e) {
            result = "error=" + e.getClass().getSimpleName() + ":" + e.getMessage();
        } finally {
            data.recycle(); reply.recycle();
        }
        String after = null;
        try {
            after = (String) Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class).invoke(null, "persist.sys.key.custom");
        } catch (Throwable ignored) {}
        Log.i(TAG, "STAR_KEY: " + why + " apply was=" + prop + " " + result + " now=" + after);
    }
    @Override public void onDestroy() {
        if (switchedOff) { super.onDestroy(); return; }
        stopping = true;
        try { unregisterReceiver(aaReceiver); } catch (Exception ignored) {}
        try { unregisterReceiver(mediaReceiver); } catch (Exception ignored) {}
        try { unregisterReceiver(systemReceiver); } catch (Exception ignored) {}
        if (poseTracker != null) poseTracker.stop();
        if (io != null) io.removeCallbacks(cameraShadowTick);
        // Close mapWorker's readers on mapWorker after any in-flight look finishes, then quit cleanly.
        if (mapHandler != null) {
            mapHandler.removeCallbacksAndMessages(null);
            mapHandler.post(new Runnable() { public void run() { closeMapReaders(); } });
        }
        if (mapWorker != null) mapWorker.quitSafely();
        stopAaSocketServer();
        epoch.close();
        main.removeCallbacksAndMessages(null);
        if (iap2 != null) {
            try { iap2.Iap2SvcStopMain(listener); }
            catch (Exception e) { Log.w(TAG, "listener cleanup unavailable"); }
            catch (LinkageError e) { Log.w(TAG, "listener cleanup API unavailable"); }
        }
        if (bound) { unbindService(connection); bound = false; }
        io.removeCallbacksAndMessages(null);
        io.post(new IoJob("shutdown", false) { public void run() {
            sendCameraFrame(null, Integer.MIN_VALUE);
            shutdownOutputs();
            closeIoReaders();
        } });
        worker.quitSafely();
        super.onDestroy();
    }
    private int smoothOwnership(int observed) {
        if (observed == StockGuidance.ACTIVE) {
            unknownStreak = 0;
            lastConfirmedOwner = StockGuidance.ACTIVE;
            return StockGuidance.ACTIVE;
        }
        if (observed == StockGuidance.IDLE) {
            unknownStreak = 0;
            lastConfirmedOwner = StockGuidance.IDLE;
            return StockGuidance.IDLE;
        }
        if (!stopping && lastConfirmedOwner == StockGuidance.IDLE && ++unknownStreak < UNKNOWN_YIELD_THRESHOLD) {
            kr.gen5w.diag.DebugTrace.event("hud.owner.transient", unknownStreak, epoch.ticket());
            return StockGuidance.IDLE;
        }
        lastConfirmedOwner = StockGuidance.UNKNOWN;
        return StockGuidance.UNKNOWN;
    }

    /** Check again at each write, including clears and retries. No OEM stop calls. */
    private boolean refreshOwnership() {
        int raw = stockGuidance.read();
        int next = smoothOwnership(raw);
        kr.gen5w.diag.DebugTrace.event("hud.owner", next, epoch.ticket());
        // A stock route that stays set (CarPlay/AA connected mid-route) must not hide
        // live phone guidance: with the phone-first option the phone keeps the HUD and
        // the navi hook holds back the stock frames until the phone route ends.
        boolean phoneFirst = phoneTakesHud(next, stopping, hudOpts.phoneFirst, phoneGuidanceLive());
        if (phoneFirst != phoneFirstState) {
            phoneFirstState = phoneFirst;
            Log.i(TAG, "HUD phone-first=" + (phoneFirst ? 1 : 0) + " stock=" + next);
            kr.gen5w.diag.DebugTrace.event("hud.phone.first", phoneFirst ? 1 : 0, next);
        }
        stockOwnsHud = (next == StockGuidance.ACTIVE) && !phoneFirst;
        boolean allowed = (next == StockGuidance.IDLE) || phoneFirst;
        // AA updates are intentionally not accepted while stock ownership is
        // active or unknown. Do not let an older cached turn reappear through
        // media OSD restoration after a newer, suppressed update was dropped.
        aaRoute.setOutputAllowed(allowed);
        if (!allowed) yieldToStock(next == StockGuidance.ACTIVE);
        session.setOutputAllowed(aaRoute.allowCarPlay(allowed));
        String owner = allowed ? (aaRoute.isActive() || (phoneFirst && !session.hasPhoneRoute()) ? "AA" : "CARPLAY")
                : next == StockGuidance.ACTIVE ? "STOCK" : "UNKNOWN";
        if (!stopping) {
            boolean guiding = ("CARPLAY".equals(owner) && session != null && session.hasPhoneRoute())
                    || ("AA".equals(owner) && isAaGuidanceActive());
            notifyNaviPhoneGuiding(guiding, guiding ? lastPhoneBarLevel : 0);
        }
        if (!owner.equals(ownerState)) {
            ownerState = owner;
            DriveLog.core(20, "STOCK".equals(owner) ? 1 : "CARPLAY".equals(owner) ? 2
                    : "AA".equals(owner) ? 3 : 4, 0, 0, 0, 0, 0);
            Log.i(TAG, "HUD owner=" + owner);
            try {
                java.io.FileOutputStream out = openFileOutput("hud-owner.status", MODE_PRIVATE);
                try { out.write((owner + "\n").getBytes("US-ASCII")); }
                finally { out.close(); }
            } catch (java.io.IOException e) { kr.gen5w.diag.SafeDiagnostic.failure("core.hud.owner.write",e);Log.w(TAG, "HUD owner status unavailable"); }
        }
        return allowed;
    }
    /** Phone guidance keeps the HUD over a stock route that is set or unreadable, only with the phone-first option. */
    static boolean phoneTakesHud(int owner, boolean stopping, boolean phoneFirstOption, boolean phoneLive) {
        return owner != StockGuidance.IDLE && !stopping && phoneFirstOption && phoneLive;
    }
    /** io thread: a phone route is live (CarPlay parsed maneuver, or an AA turn seen recently). */
    private boolean phoneGuidanceLive() {
        if (session != null && session.hasPhoneRoute()) return true;
        return aaPhoneSeenMs >= 0L && now() - aaPhoneSeenMs < AaRouteCache.EXPIRE_MS;
    }
    private boolean phoneFirstState; // io thread only
    /** Last AA turn received, accepted or not; -1 after an AA clear (io thread only). */
    private long aaPhoneSeenMs = -1L;
    /** Stock guidance is active or unknown: AA state was dropped with aaRoute, including its tunnel request. */
    private void yieldToStock(boolean stockActive) {
        aaModern.reset();
        // Anything the phone sessions showed is stale once stock owns the cluster; the session re-sends its desired values.
        subMeters = -1; subSeconds = -1; subArrivalMs = -1L;
        lastCrossroadSent = null;
        aaTunnelWant = false;
        aaTunnelDist = -1L;
        if (stockActive) {
            // Reset near-view gauge baselines only on confirmed stock guidance, not transient UNKNOWN flickers.
            cpStockNear = false;
            cpNearManeuverKey = null;
            cpNearGuideDist = 0L;
            cpStockIcon = ClusterIcon.NONE;
            aaStockNear = false;
            aaNearManeuverKey = null;
            aaFrameLatch.reset();
            aaNearGuideDist = 0L;
            aaStockIcon = ClusterIcon.NONE;
            // Stock guidance owns PE_00 now; never clear over it later.
            phoneTunnelSent = false;
            lastPe00Bucket = Long.MIN_VALUE;
        }
    }
    private void purgeLegacyDebugLogs() {
        try {
            java.io.File dir = getFilesDir();
            if (dir == null) return;
            new java.io.File(dir, "navi-debug.log").delete();
            new java.io.File(dir, "navi-debug.log.1").delete();
        } catch (Throwable ignored) {}
    }
    private long subMeters = -1, subSeconds = -1;
    private long subArrivalMs = -1L; // io thread only
    /** Stock mnsoft 0x4D sub-info layout: distance + unit (0 m, 1 km); hours/minutes are the arrival clock with
     * time type 1 and 24-hour format (2); hours and minutes 0xff with type 0 mean "none". */
    private boolean sendSubInfo() {
        if (subInfoMissing) return true;
        if (!refreshOwnership()) return false;
        // SubInfo is an atomic distance+clock packet. A time-only update before the
        // first route distance must not send an invalid distance over the current one.
        // Return false so the session retains the pending time until distance arrives.
        if (session.hasPhoneRoute() && subMeters < 0) return false;
        try {
            if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
            // The arrival clock is fixed when the duration arrived, so a re-send does not move it later.
            int[] clock = subArrivalMs < 0 || !hudOpts.arrival ? null
                    : TimeFrame.arrival(subArrivalMs, 0L, java.util.TimeZone.getDefault());
            cluster.updateTBTSubInfo(
                    TurnFrame.tbtDistanceValue(subMeters),
                    TurnFrame.tbtDistanceError(subMeters),
                    TurnFrame.tbtDistanceScale(subMeters),
                    clock == null ? 0xff : clock[0], clock == null ? 0xff : clock[1],
                    clock == null ? 0 : 1, clock == null ? 0 : 2, 0f, -1);
            writeDebugLog("SUB: remaining=" + subMeters + "m time=" + subSeconds + "s");
            writeDebugLog("OURS updateTBTSubInfo9 " + TurnFrame.tbtDistanceValue(subMeters) + " " + TurnFrame.tbtDistanceError(subMeters) + " " + TurnFrame.tbtDistanceScale(subMeters) + " " + (clock == null ? 255 : clock[0]) + " " + (clock == null ? 255 : clock[1]) + " " + (clock == null ? 0 : 1) + " " + (clock == null ? 0 : 2) + " 0.0 -1");
            // 36: requested distance/arrival packet (-1 = clear); void API does not acknowledge delivery.
            DriveLog.core(36, subMeters, subSeconds, clock == null ? -1 : clock[0], clock == null ? -1 : clock[1], 0, 0);
            return true;
        } catch (NoSuchMethodError e) { subInfoMissing = true; return true; }
          catch (RuntimeException e) { return outputError(e); }
          catch (LinkageError e) { return outputError(e); }
    }
    /** Set when this head unit's cluster API lacks an optional method; the output is then skipped. */
    private boolean subInfoMissing, destMissing, subInfo2cMissing, pe00Missing;
    private boolean phoneTunnelSent; // io thread only
    private long lastPe00Bucket = Long.MIN_VALUE; // io thread only
    /** One PE_00 owner for both phone sources: CarPlay (session) wins over AA; io thread only. */
    private boolean cpTunnelWant, aaTunnelWant;
    private long cpTunnelDist = -1L, aaTunnelDist = -1L;
    /**
     * Low-level PE_00 writer. ClusterService replaces the complete packet, so only the tunnel
     * fields are set: parking/air-condition fields stay 0 exactly as the stock 4-argument
     * NavigationCluster.updateSTD_NAVI_PE_00_Info(dist, roadClass, exist, parkingLot) sends them.
     * A clear is sent only after this app asserted a tunnel, never as a blind background write.
     */
    private boolean sendTunnelPe00(boolean active, long meters) {
        if (pe00Missing) return true;
        if (!active && !phoneTunnelSent) return true;
        if (!refreshOwnership()) return false;
        long bucket = !active ? -1L : (meters < 50L ? 0L : Math.min(1000L, (meters / 50L) * 50L));
        if (active == phoneTunnelSent && bucket == lastPe00Bucket) return true;
        try {
            if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
            if (active) {
                int dist = (int) Math.min(1023L, Math.max(0L, bucket));
                cluster.updateSTD_NAVI_PE_00_Info(dist, 0, 1, 0, 0, 0);
                phoneTunnelSent = true;
                lastPe00Bucket = bucket;
            } else {
                cluster.updateSTD_NAVI_PE_00_Info(0, 0, 0, 0, 0, 0);
                phoneTunnelSent = false;
                lastPe00Bucket = -1L;
            }
            // 39: requested PE_00 packet (b = distance bucket, -1 = clear; repeat field is zero).
            DriveLog.core(39, active ? 1 : 0, active ? bucket : -1L, 0, 0, 0, 0);
            writeDebugLog("PE00: active=" + active + " dist=" + (active ? bucket : -1L) + "m");
            return true;
        } catch (NoSuchMethodError e) {
            pe00Missing = true;
            phoneTunnelSent = false;
            lastPe00Bucket = -1L;
            return true;
        } catch (RuntimeException e) { return outputError(e); }
          catch (LinkageError e) { return outputError(e); }
    }
    /**
     * Writes the merged phone tunnel state: active CarPlay guidance owns the maneuver tunnel, otherwise AA.
     * A map tunnel on the road ahead of the car (position based, {@link #positionTunnel}) also counts; the
     * nearer of the two distances is sent.
     */
    private boolean applyTunnelPe00() {
        boolean carPlayGuiding = session != null && session.hasPhoneRoute();
        boolean any = false;
        long dist = -1L;
        if (cpTunnelWant) { any = true; dist = cpTunnelDist; }
        else if (aaTunnelWant && !carPlayGuiding) { any = true; dist = aaTunnelDist; }
        if (posTunnelWant && (!any || posTunnelDist < dist)) { any = true; dist = posTunnelDist; }
        HudOptions opts = hudOpts;
        if (!opts.tunnel || (any && dist > opts.tunnelM)) any = false;
        return sendTunnelPe00(any, any ? dist : -1L);
    }

    /** Map tunnel ahead of the car on the phone route; io thread only. */
    private boolean posTunnelWant;
    private long posTunnelDist = -1L;
    /** While the pose is unusable (GPS is lost in tunnels) the last state holds until this time. */
    private long posTunnelHoldUntil = -1L;
    private long posTunnelLogged = Long.MIN_VALUE;
    /** Stock PE_00 carries a 10-bit distance; this app announces tunnels within 1 km, as for maneuvers. */
    static final double POS_TUNNEL_START_M = 1000.0;
    /** GPS is often lost before the mouth and long Korean tunnels take minutes: hold up to 10 min without a fix. */
    static final long POS_TUNNEL_HOLD_MS = 600000L;
    /** Last map fix: distance, time and speed, so the distance counts down while the pose is unusable. */
    private long posTunnelFixDist = -1L, posTunnelFixMs = -1L;
    private float posTunnelFixSpeed;

    /** Applies a map-thread tunnel distance on io, accounting for look latency. */
    private void applyPositionTunnel(boolean hasRoadStats, boolean roadConfident, double rawDistM,
            String error, boolean hasRoute, double drivenM, float speedMps, long t) {
        boolean enabled = lastPhoneGuidingSent && mapMatchEnabled && hasRoadStats;
        if (!enabled) { setPositionTunnel(false, -1L, t, "off"); return; }
        if (error != null) { writeDebugLog("TUNNEL_POS: error=" + error); return; }
        if (!roadConfident) { holdPositionTunnel(t, "snap_miss"); return; }
        if (Double.isNaN(rawDistM)) { setPositionTunnel(false, -1L, t, "none"); return; }
        long meters = Math.max(0L, Math.round(rawDistM - drivenM));
        posTunnelHoldUntil = t + POS_TUNNEL_HOLD_MS;
        posTunnelFixDist = meters;
        posTunnelFixMs = t;
        posTunnelFixSpeed = speedMps;
        setPositionTunnel(true, meters, t, hasRoute ? "route" : "road");
    }

    /** No usable fix: keep an announced tunnel, counting the distance down at the last speed, until the hold ends. */
    private void holdPositionTunnel(long t, String why) {
        if (!posTunnelWant) return;
        if (t > posTunnelHoldUntil || posTunnelFixMs < 0L) { setPositionTunnel(false, -1L, t, why); return; }
        setPositionTunnel(true, estimatedTunnelDistance(posTunnelFixDist, posTunnelFixSpeed, t - posTunnelFixMs), t, "hold");
    }

    static long estimatedTunnelDistance(long fixMeters, float speedMps, long elapsedMs) {
        if (fixMeters <= 0L || elapsedMs <= 0L || !(speedMps > 0f)) return Math.max(0L, fixMeters);
        return Math.max(0L, fixMeters - Math.round(speedMps * elapsedMs / 1000.0));
    }

    private void setPositionTunnel(boolean want, long meters, long t, String why) {
        if (!want && !posTunnelWant) return;
        posTunnelWant = want;
        posTunnelDist = want ? meters : -1L;
        if (!want) { posTunnelHoldUntil = -1L; posTunnelFixMs = -1L; }
        long bucket = want ? (meters < 50L ? 0L : (meters / 50L) * 50L) : -1L;
        if (bucket != posTunnelLogged) {
            posTunnelLogged = bucket;
            writeDebugLog("TUNNEL_POS: " + (want ? "dist=" + bucket + "m via=" + why : "clear why=" + why));
        }
        applyTunnelPe00();
    }
    /** Map toll plaza ahead of the car on the phone route (stock guide code -> 0xb2); io thread only. */
    private boolean posTollWant;
    private long posTollDist = -1L;
    /** io thread: the phone turn of the last CarPlay turn write, and whether the toll was drawn instead of it. */
    private int cpTollIcon;
    private long cpTollMeters = -1L;
    private boolean cpTollDrawn;
    private long posTollLogged = Long.MIN_VALUE;
    static final double POS_TOLL_START_M = 1000.0;

    /** Applies a map-thread toll-plaza distance on io, accounting for look latency. */
    private void applyPositionToll(boolean hasRoadStats, boolean roadConfident, double rawDistM,
            String error, boolean hasRoute, double drivenM) {
        boolean enabled = lastPhoneGuidingSent && mapMatchEnabled && hudOpts.toll && hasRoadStats;
        if (!enabled) { setPositionToll(-1L, "off"); return; }
        if (error != null) { writeDebugLog("TOLL_POS: error=" + error); return; }
        if (!roadConfident) { setPositionToll(-1L, "snap_miss"); return; }
        if (Double.isNaN(rawDistM)) { setPositionToll(-1L, "none"); return; }
        double adjusted = rawDistM - drivenM;
        setPositionToll(adjusted >= 0.0 ? Math.max(0L, Math.round(adjusted)) : -1L, hasRoute ? "route" : "road");
    }

    private void setPositionToll(long meters, String why) {
        boolean want = meters >= 0L;
        if (!want && !posTollWant) return;
        posTollWant = want;
        posTollDist = want ? meters : -1L;
        long bucket = want ? (meters / 10L) * 10L : -1L;
        if (bucket == posTollLogged) return;
        if (want ? (posTollLogged < 0L || Math.abs(bucket - posTollLogged) >= 50L) : true) {
            writeDebugLog("TOLL_POS: " + (want ? "dist=" + bucket + "m via=" + why : "clear why=" + why));
        }
        posTollLogged = bucket;
        if (session != null && session.hasPhoneRoute()) {
            // A toll behind the phone turn is not drawn: car 12/29 08:42 rewrote every channel per 10 m for it.
            if (StockTurn.tollRedrawNeeded(cpTollDrawn, posTollWant, posTollDist, cpTollIcon, cpTollMeters)) session.rerender();
        }
        else if (isAaGuidanceActive()) { aaRoute.invalidateOutput(); writeAaRoute(); }
    }

    /** io thread: the in-car HUD options changed; rewrite what is on the HUD now instead of waiting for the next update. */
    private void reapplyHudOptions() {
        syncMapLookState();
        applyTunnelPe00();
        if (session != null && session.hasPhoneRoute()) session.rerender();
        else if (isAaGuidanceActive()) { aaRoute.invalidateOutput(); writeAaRoute(); }
    }

    private boolean syncCarPlayTunnel(boolean active, long meters) {
        boolean effective = cpMapTunnel >= 0 ? (cpMapTunnel == 1 && meters >= 0L && meters <= 1000L) : active;
        cpTunnelWant = effective;
        cpTunnelDist = effective ? meters : -1L;
        return applyTunnelPe00();
    }
    private boolean syncAaTunnel(boolean tunnel, long dist) {
        boolean active = (aaMapTunnel >= 0 ? (aaMapTunnel == 1) : tunnel) && dist >= 0 && dist <= 1000L;
        aaTunnelWant = active;
        aaTunnelDist = active ? dist : -1L;
        return applyTunnelPe00();
    }
    /** Retry only an observed local failure; successful packets are deduplicated. */
    private void maintainTunnelPe00() { applyTunnelPe00(); }
    /** io thread, service shutdown: clear what AA and CarPlay still show (while stock is idle), then the tunnel flag. */
    private void shutdownOutputs() {
        aaClearPending |= isAaGuidanceActive();
        resetAaState();
        refreshOwnership();      // re-enables CarPlay output now that the AA route is gone
        flushAaClear();
        session.disconnect();
        session.retryOutput();
        finalTunnelClear();
        refreshOwnership();
        notifyNaviPhoneGuiding(false);
    }
    /** io thread. Final clears at shutdown: the delayed maintenance tick will not run again once the worker quits. */
    private void finalTunnelClear() {
        cpTunnelWant = false;
        aaTunnelWant = false;
        posTunnelWant = false;
        posTunnelDist = -1L;
        posTunnelHoldUntil = -1L;
        posTunnelFixMs = -1L;
        cpMapTunnel = -1;
        aaMapTunnel = -1;
        sendTunnelPe00(false, -1L);
    }
    private boolean sendHudDistance2C(long meters) {
        if (subInfo2cMissing || cluster == null) return true;
        try {
            if (meters < 0) {
                cluster.updateTBTSubInfo2C(
                        TurnFrame.SUB2C_UNIT_INVALID, TurnFrame.SUB2C_FRAC_INVALID, TurnFrame.SUB2C_INT_INVALID,
                        TurnFrame.SUB2C_UNIT_INVALID, TurnFrame.SUB2C_FRAC_INVALID, TurnFrame.SUB2C_INT_INVALID,
                        TurnFrame.SUB2C_UNIT_INVALID, TurnFrame.SUB2C_FRAC_INVALID, TurnFrame.SUB2C_INT_INVALID);
                return true;
            }
            cluster.updateTBTSubInfo2C(
                    TurnFrame.subInfo2CUnit(meters), TurnFrame.subInfo2CTenths(meters), TurnFrame.subInfo2CWhole(meters),
                    TurnFrame.SUB2C_UNIT_INVALID, TurnFrame.SUB2C_FRAC_INVALID, TurnFrame.SUB2C_INT_INVALID,
                    TurnFrame.SUB2C_UNIT_INVALID, TurnFrame.SUB2C_FRAC_INVALID, TurnFrame.SUB2C_INT_INVALID);
            return true;
        } catch (NoSuchMethodError e) { subInfo2cMissing = true; return true; }
          catch (RuntimeException e) { return outputError(e); }
          catch (LinkageError e) { return outputError(e); }
    }
    private boolean outputError(Throwable e) {
        boolean report=kr.gen5w.diag.SafeDiagnostic.failure("core.hud.output",e);
        cluster = null;
        lastCrossroadSent = null;
        lastPe00Bucket = Long.MIN_VALUE;
        session.invalidateOutput();
        aaRoute.invalidateOutput();
        DriveLog.core(27, e instanceof LinkageError ? 2 : 1, 0, 0, 0, 0, 0);
        if(report)Log.w(TAG, "cluster output failed: " + e.getClass().getSimpleName());
        return false;
    }
    private void recordWarningCapability() {
        String status;
        try { status = NativeWarningSupport.inspect(NavigationCluster.class); }
        catch (LinkageError e) { status = "APIS_UNAVAILABLE_SOURCE_UNOBSERVED"; }
        Log.i(TAG, "native warning capability=" + status);
        try {
            java.io.FileOutputStream out = openFileOutput("hud-native-warning.status", MODE_PRIVATE);
            try { out.write((status + "\n").getBytes("US-ASCII")); }
            finally { out.close(); }
        } catch (java.io.IOException e) { kr.gen5w.diag.SafeDiagnostic.failure("core.warning.status.write",e);Log.w(TAG, "native warning status unavailable"); }
    }
    private void recordHudVariant() {
        String status = "UNKNOWN";
        try {
            status = HudVariant.inspect(Class.forName("com.hkmc.device.VariantCoding"),
                    Class.forName("com.hkmc.device.VariantCoding$HUD_CODES"));
        } catch (Exception e) { Log.w(TAG, "HUD configuration unavailable"); }
          catch (LinkageError e) { Log.w(TAG, "HUD configuration API unavailable"); }
        try {
            java.io.FileOutputStream out = openFileOutput("hud-variant.status", MODE_PRIVATE);
            try { out.write((status + "\n").getBytes("US-ASCII")); }
            finally { out.close(); }
        } catch (java.io.IOException e) { kr.gen5w.diag.SafeDiagnostic.failure("core.hud.config.write",e);Log.w(TAG, "HUD configuration status unavailable"); }
    }
    private final Runnable outputRetry = new Runnable() { public void run() {
        if (stopping) return;
        refreshOwnership();
        recordHudHealth();
        expireAaRoute();
        flushAaClear();
        retryAaOutput();
        session.expireLocating(now());
        session.expireTurnHold(now());
        if (session.expireStale(now())) {
            Log.i(TAG, "CarPlay guidance expired without a disconnect signal");
            rearmGuidanceRequest();
            if (!isAaGuidanceActive()) notifyNaviPhoneGuiding(false);
        }
        session.retryOutput();
        maintainTunnelPe00();
        io.postDelayed(this, 1000);
    }};
    private static final long HUD_HEALTH_WRITE_MS = 3000L;
    private String hudHealthOwner;
    private long hudHealthAtMs = -1L;
    /** Fresh ownership observation only; this does not assert HUD delivery. */
    private void recordHudHealth() {
        long atMs = android.os.SystemClock.elapsedRealtime();
        String owner = ownerState == null ? "UNKNOWN" : ownerState;
        // Each write is an fsync on the guidance thread. Only the settings screen reads the file and it accepts
        // an observation up to 5 s old, so an unchanged owner is written every 3 s, not every second.
        if (owner.equals(hudHealthOwner) && hudHealthAtMs >= 0L && atMs >= hudHealthAtMs
                && atMs - hudHealthAtMs < HUD_HEALTH_WRITE_MS) return;
        android.util.AtomicFile target = new android.util.AtomicFile(
                new java.io.File(getFilesDir(), "hud-health.status"));
        java.io.FileOutputStream out = null;
        try {
            String status = (atMs / 1000) + " " + owner + "\n";
            out = target.startWrite();
            out.write(status.getBytes("US-ASCII"));
            target.finishWrite(out);
            hudHealthOwner = owner;
            hudHealthAtMs = atMs;
        } catch (java.io.IOException e) {
            boolean report=kr.gen5w.diag.SafeDiagnostic.failure("core.hud.heartbeat.write",e);
            if (out != null) target.failWrite(out);
            if(report)Log.w(TAG, "HUD health status unavailable");
        }
    }
    private void bind() {
        if (stopping || bound) return;
        Intent intent = new Intent("com.remote.service.IAP2SERVICE");
        intent.setPackage("com.tcc.iap2server");
        try { bound = bindService(intent, connection, Context.BIND_AUTO_CREATE); }
        catch (RuntimeException e) { kr.gen5w.diag.SafeDiagnostic.failure("core.iap.bind",e);bound = false; }
        Log.i(TAG, "iap2 binding=" + bound);
        if (!bound) main.postDelayed(bindRetry, RETRY_MS);
    }
    private final Runnable bindRetry = new Runnable() { public void run() { bind(); } };
    private final Runnable registerRetry = new Runnable() { public void run() { register(); } };
    private final Runnable routeRetry = new Runnable() { public void run() { requestGuidance(); } };
    private final kr.gen5w.hud.MediaSubscription mediaSubscription = new kr.gen5w.hud.MediaSubscription();
    private boolean requestMedia(final IIap2Service service, final long ticket) {
        try {
            return mediaSubscription.ensure(ticket, new kr.gen5w.hud.MediaSubscription.Backend() {
                public boolean start() throws Exception {
                    boolean accepted = service.Iap2SvcNowPlayingStart();
                    kr.gen5w.diag.DebugTrace.event("media.subscribe", ticket, accepted ? 1 : 0);
                    return accepted;
                }
            });
        } catch (Exception e) {
            kr.gen5w.diag.SafeDiagnostic.failure("core.media.subscribe",e);
            return false;
        } catch (LinkageError unavailable) {
            // The optional media API must never disable guidance on another OEM ABI.
            kr.gen5w.diag.SafeDiagnostic.failure("core.media.api",unavailable);
            return true;
        }
    }
    private void rearmGuidanceRequest() {
        long ticket = epoch.ticket();
        if (ticket >= 0) guidanceRequest.requestAgain(ticket);
        queueGuidanceRequest(0L);
    }
    private void queueGuidanceRequest(long delayMs) {
        main.removeCallbacks(routeRetry);
        if (stopping) return;
        long ticket = epoch.ticket();
        if (ticket >= 0 && guidanceRequest.isConfirmed(ticket)) return;
        if (delayMs <= 0L) main.post(routeRetry);
        else main.postDelayed(routeRetry, delayMs);
    }
    private void requestGuidance() {
        if (stopping || !registered || iap2 == null) return;
        final long ticket = epoch.ticket();
        kr.gen5w.diag.DebugTrace.event("route.request", ticket, registered ? 1 : 0);
        if (ticket < 0) return;
        final IIap2Service service = iap2;
        // OEM DiPO skips its Now Playing start on Wireless transport. The
        // relayed component-5 iAP2 link still needs this shared native feed
        // for stock INFO. Accept/retry independently of route-list discovery.
        final boolean mediaReady = requestMedia(service, ticket);
        if (guidanceRequest.isConfirmed(ticket)) {
            if (!mediaReady && !stopping && registered && iap2 == service && epoch.isCurrent(ticket)) {
                main.postDelayed(routeRetry, RETRY_MS);
            }
            return;
        }
        if (stockOwnsHud && !hudOpts.phoneFirst && !guidanceRequest.isRestartPending(ticket)) {
            if (!stopping && registered && iap2 == service && epoch.isCurrent(ticket)) {
                main.postDelayed(routeRetry, RETRY_MS);
            }
            return;
        }
        long nextDelay = RETRY_MS;
        boolean needRetry = !mediaReady;
        try {
            GuidanceRequest.Step step = guidanceRequest.step(ticket, new GuidanceRequest.StopBackend() {
                public boolean canonicalFallbackAllowed() throws Exception {
                    Object product = Class.forName("android.os.SystemProperties")
                            .getMethod("get", String.class).invoke(null, "ro.build.product");
                    return GuidanceRequest.reviewedCanonicalProfile((String)product);
                }
                public int count() throws Exception {
                    int count = service.Iap2SvcGetRouteGuidanceRegisteredComponentCount();
                    kr.gen5w.diag.DebugTrace.event("route.components", ticket, count);
                    return count;
                }
                public int components(int[] ids,String[] names) throws Exception {
                    int received = service.Iap2SvcGetRouteGuidanceComponentNameIdList(ids,names);
                    kr.gen5w.diag.DebugTrace.event("route.list", ticket, received,
                        ids.length > 0 ? ids[0] : -1,
                        names.length > 0 && names[0] != null ? names[0].length() : -1);
                    return received;
                }
                public int componentId(String name) throws Exception {
                    int id = service.Iap2SvcGetRouteGuidanceComponentIdByName(name);
                    kr.gen5w.diag.DebugTrace.event("route.lookup", ticket, id);
                    return id;
                }
                public boolean start(String[] names) throws Exception {
                    boolean accepted = service.Iap2SvcStartRouteGuidanceUpdate(names,true,true);
                    Log.i(TAG, "route.start ticket=" + ticket + " accepted=" + accepted);
                    kr.gen5w.diag.DebugTrace.event("route.start", ticket, names.length, accepted ? 1 : 0);
                    if (!mapMatchInitSummary.isEmpty()) writeDebugLog(mapMatchInitSummary);
                    return accepted;
                }
                public boolean stop(String[] names) throws Exception {
                    boolean accepted = service.Iap2SvcStopRouteGuidanceUpdate(names);
                    Log.i(TAG, "route.stop ticket=" + ticket + " accepted=" + accepted);
                    kr.gen5w.diag.DebugTrace.event("route.stop", ticket, names.length, accepted ? 1 : 0);
                    return accepted;
                }
            });
            if (!step.done) {
                needRetry = true;
                nextDelay = !mediaReady && step.nextDelayMs > RETRY_MS && guidanceRequest.isStarted(ticket)
                        ? RETRY_MS : step.nextDelayMs;
            }
        } catch (Exception e) {
            needRetry = true;
            Log.w(TAG,"route request not ready: " + e.getClass().getSimpleName());
        } catch (LinkageError e) {
            Log.w(TAG,"route request API unavailable");
            return;
        }
        if (needRetry && !stopping && registered && iap2 == service && epoch.isCurrent(ticket)) {
            main.postDelayed(routeRetry, nextDelay > 0L ? nextDelay : RETRY_MS);
        }
    }
    private void register() {
        if (stopping || iap2 == null) return;
        registered = false;
        try {
            Iap2ListenerInfo info = new Iap2ListenerInfo();
            info.onSetListenerName("gen5wkr.core"); info.onSetSupportType(0x1001);
            // Init can immediately replay cached guidance for an existing link.
            // Accept that replay before making the registration call.
            if (iap2.Iap2SvcIsIap2Connected()) epoch.open();
            if (iap2.Iap2SvcInit(listener, info)) {
                registered = true;
                // Init may replay authentication synchronously. Do not replace
                // its immediate subscription with another settle interval.
                queueGuidanceRequest(0L);
                Log.i(TAG, "route listener registered"); return;
            }
        } catch (Exception e) { Log.w(TAG, "route registration failed: " + e.getClass().getSimpleName()); }
          catch (LinkageError e) { disconnected(); Log.w(TAG, "route API unavailable"); return; }
        disconnected();
        registered = false;
        main.postDelayed(registerRetry, RETRY_MS);
    }
    private final ServiceConnection connection = new ServiceConnection() {
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (stopping) return;
            iap2 = IIap2Service.Stub.asInterface(binder); register();
        }
        public void onServiceDisconnected(ComponentName name) {
            registered = false;
            iap2 = null; main.removeCallbacks(registerRetry);
            disconnected();
        }
    };
    private final IIap2Listener listener = new IIap2Listener.Stub() {
        public void connected(int type, String name) {
            if (!stopping && type > 0 && type <= 5) {
                long ticket = epoch.open(type);
                kr.gen5w.diag.DebugTrace.event("route.connected", type, ticket);
                io.post(new IoJob("connected", false) { public void run() { routeSourceCode = 0; resetAaState(); } });
                queueGuidanceRequest(type == 5 ? 0L : GuidanceRequest.INITIAL_SETTLE_MS);
            }
        }
        public void disconnected(int type) {
            if (!stopping) {
                long closed = epoch.close(type);
                kr.gen5w.diag.DebugTrace.event("route.disconnected", type, closed);
                if (closed >= 0) finishDisconnect(closed);
            }
        }
        public void notify(final int what, int a, int b, Iap2NotiMsg message) {
            kr.gen5w.diag.DebugTrace.event("route.notify", what, epoch.ticket());
            // Stock NotiType: IdentificationAccepted=0, AuthenticationSuccess=5.
            if (!stopping && (what == 0 || what == 5)) { rearmGuidanceRequest(); return; }
            if (!stopping && what == NOTI_LIMIT_MAX_RESEND) {
                final long stalled = epoch.ticket();
                if (stalled >= 0) clear(stalled);
                return;
            }
            if (stopping || (what != GuidanceParser.STATUS && what != GuidanceParser.MANEUVER
                    && what != GuidanceParser.LANES)) return;
            final long ticket = epoch.ticket();
            if (ticket < 0) return;
            final List<Item> fields;
            try { fields = Convert.of(message); }
            catch (RuntimeException e) {
                Log.w("Gen5wNavi", "NOTIFY_DROP: what=" + what + " convert=" + e.getClass().getSimpleName());
                clear(ticket); return;
            }
            int tag = what == GuidanceParser.STATUS ? IO_TAG_CP_STATUS
                    : what == GuidanceParser.MANEUVER ? IO_TAG_CP_MANEUVER : IO_TAG_CP_LANES;
            nextIoTag.set(Integer.valueOf(tag));
            try { deliverCarPlayFields(ticket, what, fields); }
            finally { nextIoTag.remove(); }
        }
    };
    /** Raw remaining-time, ETA and distance values for the USB drive log (events 33 and 35). */
    private void logRouteEstimates(GuidanceParser.Status s, List<Item> fields) {
        if (!s.hasTime && s.etaRaw < 0 && !s.hasRemaining && !s.hasDestination) return;
        long cap = 9999999999L;
        int[] clock = TimeFrame.arrival(System.currentTimeMillis(), s.timeRemaining, java.util.TimeZone.getDefault());
        long etaHigh = s.etaRaw < 0 ? -1 : s.etaRaw >>> 32;
        long etaLow = s.etaRaw < 0 ? -1 : s.etaRaw & 0xffffffffL;
        DriveLog.core(33, Math.min(s.timeRemaining, cap), etaHigh, etaLow, s.distanceRemaining,
                clock == null ? -1 : clock[0] * 100 + clock[1], (s.hasTime ? 1 : 0) | (s.etaRaw >= 0 ? 2 : 0));
        DriveLog.core(35, s.remainUnits, s.remainStrLength, s.maneuverCount,
                s.hasDestination && s.destination != null ? s.destination.length() : -1, s.state, 0);
    }
    private void logNaviDebug(int what, List<Item> fields) {
            try {
                if (what == GuidanceParser.MANEUVER) {
                    int[] address = GuidanceParser.address(fields);
                    Maneuver m = GuidanceParser.maneuver(fields, null);
                    int icon = m == null ? -1 : ClusterIcon.of(m);
                    DriveLog.core(28, routeSourceCode, GuidanceDiagnostics.fieldMask(fields),
                            address == null ? -1 : address[0], address == null ? -1 : address[1],
                            m == null ? -1 : m.type, icon);
                    if (m != null) {
                        DriveLog.core(22, m.type, m.exitAngle, m.drivingSide,
                                m.junctionType, m.distanceMeters, icon);
                        String line = "MANEUVER: comp=" + m.component + " idx=" + m.index + " type=" + m.type
                                + " angle=" + m.exitAngle + " side=" + m.drivingSide + " junc=" + m.junctionType
                                + (m.hasJunctionElementAngles ? " angles=" + java.util.Arrays.toString(m.junctionElementAngles) : "")
                                + " -> icon=0x" + Integer.toHexString(icon)
                                + " road=\"" + m.afterRoad + "\" desc=\"" + m.desc + "\"";
                        writeDebugLog(line);
                        String tollText = (m.desc == null ? "" : m.desc) + " " + (m.afterRoad == null ? "" : m.afterRoad);
                        if (TollText.mentionsToll(tollText)) {
                            DriveLog.core(34, TollText.amount(tollText), tollText.length(),
                                    m.type, m.exitAngle, icon, 0);
                        }
                    } else {
                        writeDebugLog("MANEUVER_DROP: comp=" + (address == null ? -1 : address[0])
                                + " idx=" + (address == null ? -1 : address[1])
                                + " mask=0x" + Long.toHexString(GuidanceDiagnostics.fieldMask(fields))
                                + " fields=" + fields.size());
                    }
                } else if (what == GuidanceParser.STATUS) {
                    GuidanceParser.Status s = GuidanceParser.status(fields);
                    if (s != null) {
                        if (s.hasSource) routeSourceCode = GuidanceDiagnostics.sourceCode(s.source);
                        DriveLog.core(21, s.state, s.distanceToNext, s.laneIndex,
                                s.laneTotal, s.laneVisible ? 1 : 0, s.hasDistance ? 1 : 0);
                        DriveLog.core(23, routeSourceCode, GuidanceDiagnostics.fieldMask(fields),
                                s.component, s.state, s.current.length, 0);
                        logRouteEstimates(s, fields);
                        String line = "STATUS: comp=" + s.component + " state=" + s.state
                                + (s.hasSource ? " src=\"" + s.source + "\"" : "")
                                + " dist=" + s.distanceToNext
                                + " curr=" + java.util.Arrays.toString(s.current)
                                + (s.hasLaneIndex || s.hasLaneTotal || s.hasLaneVisible
                                    ? " lane=" + s.laneIndex + "/" + s.laneTotal + " vis=" + s.laneVisible : "");
                        writeDebugLog(line);
                    }
                } else if (what == GuidanceParser.LANES) {
                    int[] address = GuidanceParser.address(fields);
                    DriveLog.core(29, routeSourceCode, GuidanceDiagnostics.fieldMask(fields),
                            address == null ? -1 : address[0], address == null ? -1 : address[1],
                            0, 0);
                    GuidanceParser.Lanes ls = GuidanceParser.lanes(fields, null);
                    if (ls != null) {
                        StringBuilder sb = new StringBuilder("LANES: comp=").append(ls.component)
                                .append(" idx=").append(ls.index).append(" n=").append(ls.lanes.size());
                        for (int li = 0; li < ls.lanes.size(); li++) {
                            GuidanceParser.Lane gl = ls.lanes.get(li);
                            sb.append(' ').append(gl.index).append(':').append(gl.status)
                              .append('/').append(java.util.Arrays.toString(gl.angles))
                              .append('*').append(java.util.Arrays.toString(gl.highlights));
                        }
                        writeDebugLog(sb.toString());
                    } else {
                        writeDebugLog("LANES: comp=" + (address == null ? -1 : address[0])
                                + " idx=" + (address == null ? -1 : address[1])
                                + " fields=" + fields.size());
                    }
                }
            } catch (Throwable e) {
                // Diagnostics must never stop guidance, but a swallowed error hid the MANEUVER lines of 2026-12-10.
                if (logDebugErrors++ < 5) Log.w("Gen5wNavi", "LOGDBG_ERR: what=" + what + " " + e.getClass().getSimpleName());
            }
        }
        private void clear(final long ticket) {
            if (!stopping) io.post(new IoJob("clear", false) {
                public void run() {
                    if (epoch.isCurrent(ticket)) {
                        refreshOwnership();
                        session.disconnect();
                        if (!isAaGuidanceActive()) notifyNaviPhoneGuiding(false);
                    }
                }
            });
        }

    private void writeDebugLog(String line) {
        Log.i("Gen5wNavi", line);
    }
    private void logLaneBits(byte[] frame) {
        if (frame == null || frame.length != 81) return;
        for (int i = 1; i <= 10; i++) {
            int value = frame[i] & 255;
            if (value != 0) DriveLog.core(25, i, value, 0, 0, 0, 0);
        }
        for (int i = 0x13; i < 0x2b; i++) {
            int value = frame[i] & 255;
            if (value != 0) DriveLog.core(25, i, value, 0, 0, 0, 0);
        }
        for (int i = 0x43; i <= 0x46; i++) {
            int value = frame[i] & 255;
            if (value != 0) DriveLog.core(25, i, value, 0, 0, 0, 0);
        }
        DriveLog.core(25, 81, frame[1] & 255, frame[2] & 255, frame[3] & 255,
                frame[4] & 255, 0);
    }
    private void disconnected() {
        finishDisconnect(epoch.close());
    }
    private void finishDisconnect(final long closed) {
        main.removeCallbacks(routeRetry);
        guidanceRequest.reset();
        io.post(new IoJob("disconnect", false) {
            public void run() {
                if (outputEpoch <= closed) {
                    refreshOwnership();
                    session.disconnect(); cluster = null; lastCrossroadSent = null; outputEpoch = closed; routeSourceCode = 0;
                    notifyNaviPhoneGuiding(false);
                }
            }
        });
    }

    private volatile boolean mediaOsdActive = false;
    private boolean aaClearPending; // io thread: keep a clear until stock guidance yields

    private boolean isAaGuidanceActive() {
        return aaRoute.isActive();
    }

    /** io thread. CarPlay guidance took over: drop AA state, and an AA tunnel must not outlive AA guidance. */
    private void yieldAaToCarPlay() {
        boolean aaTunnel = aaTunnelWant;
        resetAaState();
        if (aaTunnel) applyTunnelPe00();
    }

    private void resetAaState() {
        aaPhoneSeenMs = -1L;
        aaModern.reset();
        aaStockNear = false;
        aaNearManeuverKey = null;
        aaFrameLatch.reset();
        aaNearGuideDist = 0L;
        aaRoute.clear();
        aaStockLabel = "";
        aaStockIcon = ClusterIcon.NONE;
        aaTunnelWant = false;
        aaTunnelDist = -1L;
        aaPhoneLaneAtMs = -1L;
        aaLanesFromPhone = false;
        lastStockIdleLane = null;
        lastStockIdleLaneMs = -1L;
        lastMapMatchedLanes = null;
    }

    private static String hex(byte[] a) {
        if (a == null) return "null";
        StringBuilder b = new StringBuilder("bytes[").append(a.length).append("]=");
        for (byte x : a) { b.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16)); }
        return b.toString();
    }
    private static NavigationCluster.CrossroadName crossroadName(String name) {
        NavigationCluster.CrossroadName cr = new NavigationCluster.CrossroadName();
        cr.name = name != null ? name : "";
        return cr;
    }

    private static String sanitizeText(String raw, int maxLen) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        String trimmed = raw.trim();
        for (int i = 0; i < trimmed.length() && sb.length() < maxLen; i++) {
            char c = trimmed.charAt(i);
            sb.append(Character.isISOControl(c) ? ' ' : c);
        }
        return sb.toString().trim();
    }

    private void renderMediaOsd(final String track, final String artist) {
        final String safeTitle = sanitizeText(track, 32);
        if (safeTitle.isEmpty()) return;
        final String safeArtist = sanitizeText(artist, 32);
        io.post(new IoJob("mediaOsd", false) {
            public void run() {
                if (!refreshOwnership()) return;
                try {
                    if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
                    String line = "[음악] " + safeTitle;
                    if (!safeArtist.isEmpty()) {
                        line += " - " + safeArtist;
                    }
                    boolean cpActive = session != null && session.hasPhoneRoute();
                    // A CarPlay route owns the turn list: the title used to replace its arrow with a straight
                    // one for three seconds.
                    if (cpActive) return;
                    mediaOsdActive = true;
                    boolean aaActive = isAaGuidanceActive();
                    int icon = aaActive ? TurnFrame.effectiveIcon(aaRoute.icon(), aaRoute.distance()) : 0x41;
                    int second = (aaActive && aaRoute.distance() <= TurnFrame.farStraightThresholdMeters()) ? aaRoute.secondIcon() : 0;
                    cluster.updateTPTurnListNew(TurnFrame.encode(new int[]{icon, second}, line));
                    cluster.updateTPCrossroadName(crossroadName(line));
                    lastCrossroadSent = line;
                    writeDebugLog("MEDIA_OSD: shown");
                } catch (Throwable e) {
                    outputError(e);
                } finally {
                    // Also after a failed write: without the restore the flag stayed set and held back every
                    // later AA turn list.
                    if (mediaOsdActive) {
                        io.removeCallbacks(restoreNaviRunnable);
                        io.postDelayed(restoreNaviRunnable, 3000);
                    }
                }
            }
        });
    }

    private final Runnable restoreNaviRunnable = new Runnable() {
        public void run() {
            mediaOsdActive = false;
            if (!refreshOwnership()) return;
            try {
                if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
                if (session != null && session.hasPhoneRoute()) {
                    resetAaState();
                    cluster.updateTPCrossroadName(crossroadName(""));
                    lastCrossroadSent = "";
                    session.invalidateOutput();
                    session.retryOutput();
                } else if (isAaGuidanceActive()) {
                    int aaIcon = mapMatchEnabled && aaStockIcon > 0 ? aaStockIcon
                            : TurnFrame.effectiveIcon(aaRoute.icon(), aaRoute.distance());
                    String cross = TurnFrame.displayRoadName(
                            HudMapMatcher.displayLabel(aaRoute.road(), aaStockLabel, mapMatchEnabled),
                            aaIcon, aaTunnelWant);
                    int aaSecond = aaRoute.distance() > TurnFrame.farStraightThresholdMeters() ? 0 : aaRoute.secondIcon();
                    cluster.updateTPTurnListNew(TurnFrame.encode(new int[]{aaIcon, aaSecond}, cross));
                    cluster.updateTPCrossroadName(crossroadName(cross));
                    lastCrossroadSent = cross;
                } else {
                    cluster.updateTPTurnListNew(TurnFrame.clear());
                    cluster.updateTPCrossroadName(crossroadName(""));
                    lastCrossroadSent = "";
                }
                writeDebugLog("MEDIA_OSD: restored navi");
            } catch (Throwable e) { outputError(e); }
        }
    };

    private final BroadcastReceiver systemReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (AaRouteCache.endsGuidance(action)) {
                nextIoTag.set(Integer.valueOf(IO_TAG_AA_TBT));
                try { renderAaTbt(0, 0, -1, null); }
                finally { nextIoTag.remove(); }
            }
        }
    };

    private final BroadcastReceiver mediaReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String track = intent.getStringExtra("track");
            if (track == null) track = intent.getStringExtra("title");
            if (track == null) track = intent.getStringExtra("track_name");
            String artist = intent.getStringExtra("artist");
            if (artist == null) artist = intent.getStringExtra("artist_name");
            if (track != null && !track.trim().isEmpty()) {
                renderMediaOsd(track, artist);
            }
        }
    };

    /** Encodes on the io thread so the masks use the maneuver icon of the queued turn updates, not a stale cached one. */
    private void renderAaLaneSimple(final int laneCount, final int[] dirs, final boolean[] rec) {
        io.post(new IoJob("aaLane", true) {
            public void run() {
                renderAaLaneNow(LaneFrame.encodeSimple(laneCount, dirs, rec, aaRoute.icon()));
            }
        });
    }

    private void renderAaLane(final byte[] frame) {
        io.post(new Runnable() { public void run() { renderAaLaneNow(frame); } });
    }

    /** io thread. */
    private void renderAaLaneNow(byte[] frame) {
        if (!refreshOwnership()) return;
        if (session != null && session.hasPhoneRoute()) return;
        byte[] next = frame != null ? frame : LaneFrame.clear();
        boolean hasPhone = !java.util.Arrays.equals(next, LaneFrame.clear());
        if (hasPhone) {
            aaPhoneLaneAtMs = now();
        }
        aaLanesFromPhone = hasPhone;
        byte[] held = aaRoute.lanes();
        // Nothing to clear: no lane frame was ever shown for this route, or the clear is already current.
        if (java.util.Arrays.equals(next, LaneFrame.clear())
                && (held == null || java.util.Arrays.equals(held, next))) return;
        aaRoute.updateLanes(next, now());
        writeAaLanes(next);
    }

    /** io thread. A failed lane write stays pending in aaRoute and is retried with the turn. */
    private void writeAaLanes(byte[] frame) {
        if (frame == null) return;
        byte[] out = LaneFrame.withRoadFeature(hudOpts.lanes ? frame : LaneFrame.clear(), aaStockIcon);
        try {
            if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
            cluster.updateLaneInfo(out);
            aaRoute.laneSent();
            writeDebugLog("OURS updateLaneInfo " + hex(out));
            logLaneBits(out);
            writeDebugLog("AA_LANE: updated " + out.length + " bytes");
        } catch (Throwable e) { outputError(e); }
    }

    private void updateAaLaneOutput(int icon, Maneuver maneuver, long t, int previousStockIcon) {
        byte[] held = aaRoute.lanes();
        byte[] next = held;
        if (!aaLanesFromPhone) {
            byte[] clear = LaneFrame.clear();
            next = null;
            if (stockIdleLaneEnabled && lastStockIdleLane != null && lastStockIdleLaneMs >= 0L
                    && t >= lastStockIdleLaneMs && t - lastStockIdleLaneMs < 5000L) {
                next = StockIdleLaneMerger.mergeWithPhoneTurn(lastStockIdleLane, icon, maneuver);
            }
            if ((next == null || java.util.Arrays.equals(next, clear)) && mapMatchEnabled && hafLaneEnabled
                    && (aaPhoneLaneAtMs < 0L || t - aaPhoneLaneAtMs >= GuidanceSession.STOCK_IDLE_LANE_FALLBACK_DELAY_MS)) {
                next = lastMapMatchedLanes;
            }
            if (next == null) next = clear;
            if (held == null && java.util.Arrays.equals(next, clear)) return;
        }
        boolean featureChanged = previousStockIcon != aaStockIcon && !aaRoute.lanePending()
                && !java.util.Arrays.equals(LaneFrame.withRoadFeature(held, previousStockIcon),
                        LaneFrame.withRoadFeature(held, aaStockIcon));
        if ((!java.util.Arrays.equals(held, next) || featureChanged) && aaRoute.updateDerivedLanes(next)) writeAaLanes(next);
    }

    /** The last resolveMapRoundabout has no answer yet; io thread. */
    private boolean rotaryPending;

    private Maneuver resolveMapRoundabout(Maneuver maneuver, long meters) {
        rotaryPending = false;
        if (meters < 0 || !mapMatchEnabled || mapMatcher == null || poseTracker == null
                || !ClusterIcon.isRoundabout(maneuver) || maneuver.drivingSide != 0) return null;
        try {
            HudMapMatcher.MatchResult rotary = junction(rotaryJunction, poseTracker.latestPose(), maneuver, 0, meters, now(), "CP");
            rotaryPending = rotary == null && rotaryJunction.pending(now());
            if (rotary == null || !rotary.confident || !rotary.roundabout) return null;
            Maneuver resolved = maneuver.copy();
            resolved.junctionType = 1;
            resolved.exitAngle = rotary.mainExitAngleDeg;
            return resolved;
        } catch (RuntimeException e) {
            writeDebugLog("MAPMATCH[CP]: rotary_reject=" + e.getClass().getSimpleName());
            return null;
        }
    }

    private StockTurn.Frame applyMapMatch(StockTurn.Frame base, Maneuver maneuver, int displayIcon, long dist, String tag) {
        matchedStockLabel = "";
        matchedMapTunnel = -1;
        matchedErrM = Double.NaN;
        matchedOnRoute = false;
        matchPending = false;
        if (poseTracker == null || mapMatcher == null || base == null) return base;
        boolean junctionType = base.displayType == StockTurn.DISPLAY_TURN
                || base.displayType == StockTurn.DISPLAY_FORK
                || base.displayType == StockTurn.DISPLAY_FORK_Y
                || base.displayType == StockTurn.DISPLAY_ROTARY_CCW
                || base.displayType == StockTurn.DISPLAY_ROTARY_CW;
        boolean underpassType = base.displayType == StockTurn.DISPLAY_UNDERPASS_LEFT
                || base.displayType == StockTurn.DISPLAY_UNDERPASS_RIGHT;
        boolean geometryEligible = base.near && (junctionType || underpassType);
        boolean nameEligible = mapMatchEnabled && !StockTurn.isDestWaypoint(maneuver, displayIcon)
                && dist >= 0 && dist <= HudMapMatcher.MAX_MATCH_DIST_M;
        if (!geometryEligible && !nameEligible) { lastMapMatchedLanes = null; return base; }
        long t = now();
        String poseLine = poseTracker.pollPoseLogLine(t);
        if (poseLine != null) writeDebugLog(poseLine);
        VehiclePose pose = poseTracker.latestPose();
        HudMapMatcher.MatchResult res = junction("AA".equals(tag) ? aaJunction : cpJunction, pose, maneuver, displayIcon, dist, t, tag);
        if (res == null) { // asked; drawn again when the answer is here
            matchPending = true;
            lastMapMatchedLanes = null;
            return base;
        }
        if (res.confident) {
            matchedErrM = res.distanceErrorM;
            matchedOnRoute = res.routeConfirmed;
        }
        if (nameEligible && res.confident) matchedStockLabel = res.stockLabel;
        if (mapMatchEnabled && res.confident) {
            matchedMapTunnel = (res.exitTunnel && ClusterIcon.tunnelEntranceIcon(displayIcon)) ? 1 : 0;
        }
        int guideIcon = mapMatchEnabled && res.confident ? acceptedGuideIcon(res, maneuver, displayIcon, tag) : ClusterIcon.NONE;
        if (guideIcon != ClusterIcon.NONE) {
            lastMapMatchedLanes = (geometryEligible && hafLaneEnabled) ? res.synthesizedLanes : null;
            return guideFrame(maneuver, guideIcon, dist, base.near, res);
        }
        if (!geometryEligible) { lastMapMatchedLanes = null; return base; }
        if (underpassType) {
            // The map may say the exit is a tunnel, but no stock evidence names a tunnel glyph: 0xb0, which
            // 0.3.123-0.3.126 drew here and for straight tunnel mouths, is the FERRY glyph (the car showed a
            // boat, 2026-12-10). The phone's own underpass icon stays.
            lastMapMatchedLanes = null;
            if (!res.confident) writeDebugLog("MAPMATCH[" + tag + "]: reject=" + res.diagnostic);
            return base;
        }
        if (mapMatchEnabled && res.roadFeatureIcon != ClusterIcon.NONE) {
            lastMapMatchedLanes = (hafLaneEnabled && res.confident) ? res.synthesizedLanes : null;
            StockTurn.Frame feature = StockTurn.build(maneuver, res.roadFeatureIcon, dist, base.near);
            writeDebugLog("MAPMATCH[" + tag + "]: roadFeature=0x" + Integer.toHexString(res.roadFeatureIcon)
                    + " display=0x" + Integer.toHexString(feature.displayType) + " " + res.diagnostic);
            return feature.withRoadFeatureIcon(res.roadFeatureIcon);
        }
        boolean appliedSide = mapMatchEnabled && res.confident && res.sideStreetMask != 0;
        boolean appliedDir = appliedSide
                && res.directionType >= 0 && res.directionType < 48;
        boolean forkKept = base.displayType == StockTurn.DISPLAY_FORK_Y && res.confident
                && !StockTurn.forkSideAgrees(base.directionType, res.sideStreetMask, res.mainExitAngleDeg);
        boolean rampKept = res.confident && ((displayIcon == ClusterIcon.IC_ENTER_R && res.mainExitAngleDeg < 12)
                || (displayIcon == ClusterIcon.IC_ENTER_L && res.mainExitAngleDeg > -12));
        if (forkKept || rampKept) {
            appliedSide = false;
            appliedDir = false;
            writeDebugLog("MAPMATCH[" + tag + "]: " + (forkKept ? "fork_side_kept" : "ramp_side_kept")
                    + " baseDir=" + base.directionType + " mainRel=" + res.mainExitAngleDeg);
        }
        // A drawn fork needs a mask and arrow from the same exit. Keep the
        // generic phone fork when map geometry cannot establish its side.
        if (base.displayType == StockTurn.DISPLAY_FORK_Y) appliedDir = appliedSide;
        int outDisplayType = (base.displayType == StockTurn.DISPLAY_FORK_Y && appliedSide)
                ? StockTurn.DISPLAY_TURN : base.displayType;
        int outMask = appliedSide ? res.sideStreetMask : base.sideStreet;
        int outDir = appliedDir ? res.directionType : base.directionType;
        lastMapMatchedLanes = (mapMatchEnabled && hafLaneEnabled && res.confident && !forkKept && !rampKept)
                ? res.synthesizedLanes : null;
        if (!res.confident) writeDebugLog("MAPMATCH[" + tag + "]: reject=" + res.diagnostic);
        if (pose != null && (lastMapMatchLogMs < 0L || t - lastMapMatchLogMs >= 1000L)) {
            lastMapMatchLogMs = t;
            writeDebugLog("MAPMATCH[" + tag + "]: en=" + (mapMatchEnabled ? 1 : 0)
                    + " ok=" + (res.confident ? 1 : 0)
                    + " appliedSide=" + (appliedSide ? 1 : 0)
                    + " appliedDir=" + (appliedDir ? 1 : 0)
                    + " baseMask=0x" + Integer.toHexString(base.sideStreet)
                    + " matchMask=0x" + Integer.toHexString(res.sideStreetMask)
                    + " baseDir=" + base.directionType
                    + " matchDir=" + res.directionType
                    + " label=" + res.stockLabel
                    + " " + res.diagnostic);
        }
        if (!appliedSide && !appliedDir) return base;
        return new StockTurn.Frame(outDisplayType, outMask, outDir, base.combiSideStreet, true);
    }

    /** io: asks for the turn's junction when due and returns the last answer for this turn, null while there is none. */
    private HudMapMatcher.MatchResult junction(JunctionLook look, VehiclePose pose, Maneuver maneuver, int icon, long dist,
                                               long t, String tag) {
        long since = "AA".equals(tag) ? aaRoute.distanceUpdatedAt() : session == null ? -1L : session.cameraDistanceUpdatedAt();
        startJunction(look, look.ask(t, pose, maneuver, icon, dist, drivenOn(dist, since, pose, t),
                hudOpts.stockRoad ? stockRoad : null), tag);
        return look.answer();
    }

    /** The phone's distance less what the car has driven since: a turn drawn again long after it came is searched from
     * where the car is now. */
    private static long drivenOn(long dist, long sinceMs, VehiclePose pose, long t) {
        if (dist <= 0L || sinceMs < 0L || t <= sinceMs || pose == null || !pose.hasSpeed() || Float.isInfinite(pose.speedMps)) return dist;
        return Math.max(0L, dist - Math.round(Math.max(0f, pose.speedMps) * Math.min(5000L, t - sinceMs) / 1000.0));
    }

    private void startJunction(final JunctionLook look, final JunctionLook.Ask ask, final String tag) {
        final Handler h = mapHandler;
        if (ask == null || h == null) return;
        h.post(new Runnable() { public void run() { runJunction(look, ask, tag); } });
    }

    /** mapWorker thread only. */
    private void runJunction(final JunctionLook look, final JunctionLook.Ask ask, final String tag) {
        if (stopping) return;
        long beginMs = now(), cpu0 = android.os.Debug.threadCpuTimeNanos();
        HudMapMatcher.MatchResult found;
        HudMapMatcher matcher = mapMatcher;
        try {
            HafMapReader roads = mapRoads;
            RoadGraphSource.EdgeMatch stock = roads == null ? null : stockEdge(roads, ask.stockRoad, ask.pose, ask.askedMs);
            found = matcher == null ? HudMapMatcher.MatchResult.failed("no_map")
                    : matcher.match(ask.pose, ask.maneuver, ask.icon, ask.distanceM, ask.askedMs, roads, stock);
        } catch (RuntimeException e) {
            found = HudMapMatcher.MatchResult.failed("exception:" + e.getClass().getSimpleName());
        }
        if (look != rotaryJunction) {
            foundRouteKey = ask.key;
            foundRouteMs = ask.askedMs;
            foundRouteM = ask.distanceM;
            foundRoute = found.confident ? found.routeStep : null;
        }
        final HudMapMatcher.MatchResult out = found;
        final long tookMs = now() - beginMs, cpu1 = android.os.Debug.threadCpuTimeNanos();
        final long cpuMs = cpu0 < 0L || cpu1 < cpu0 ? -1L : (cpu1 - cpu0) / 1000000L;
        if (!stopping && io != null) {
            io.post(new IoJob("junction", false) {
                public void run() { applyJunction(look, ask, out, tag, tookMs, cpuMs); }
            });
        }
    }

    /** mapWorker: the engine's road in our map, moved on by what the car has driven since; null = not usable. */
    private RoadGraphSource.EdgeMatch stockEdge(HafMapReader roads, StockRoad at, VehiclePose pose, long t) {
        stockAgainstGps = false;
        if (at == null || !at.fresh(t)) return null;
        double mps = pose != null && pose.hasSpeed() && !Float.isInfinite(pose.speedMps) ? Math.max(0f, pose.speedMps) : 0.0;
        RoadGraphSource.EdgeMatch road = roads.stockEdge(at, mps * (t - at.captureMs) / 1000.0);
        stockAgainstGps = road != null && StockRoad.against(road.headingDeg, pose);
        return stockAgainstGps ? null : road;
    }

    private void applyJunction(JunctionLook look, JunctionLook.Ask ask, HudMapMatcher.MatchResult found, String tag,
                               long tookMs, long cpuMs) {
        if (tookMs >= SLOW_MAP_WORK_MS && !stopping) writeDebugLog("JUNCTION: ms=" + tookMs + " cpu=" + cpuMs + " " + found.diagnostic);
        JunctionLook.Done done = look.done(ask, found, now());
        if (stopping) return;
        startJunction(look, done.next, tag);
        if (!done.changed) return;
        if (session != null && session.hasPhoneRoute()) {
            if (look != aaJunction) session.rerender();
        } else if (look == aaJunction && isAaGuidanceActive()) {
            aaRoute.invalidateOutput();
            writeAaRoute();
        }
    }

    /** One drawn junction per maneuver (see MapFrameLatch); io thread only. */
    private final MapFrameLatch cpFrameLatch = new MapFrameLatch(), aaFrameLatch = new MapFrameLatch();
    private String lastLatchLog = "";
    /** |junction walk - phone distance| of the last confident applyMapMatch result, NaN otherwise; io thread. */
    private double matchedErrM = Double.NaN;
    /** That result was confirmed by the phone's next maneuver; io thread. */
    private boolean matchedOnRoute;
    /** The last applyMapMatch had no answer yet; io thread. */
    private boolean matchPending;

    private StockTurn.Frame latchMapFrame(MapFrameLatch latch, StockTurn.Frame base, StockTurn.Frame mapped,
                                          String key, long dist, String tag) {
        StockTurn.Frame shown = latch.choose(key, base, mapped, lastMapMatchedLanes, dist, matchedErrM, matchedOnRoute,
                matchPending);
        lastMapMatchedLanes = latch.lanes();
        String log = MapFrameLatch.sameFrame(shown, mapped) ? "" : tag + "|" + key + "|" + frameText(shown) + "|" + frameText(mapped);
        if (!log.equals(lastLatchLog)) {
            lastLatchLog = log;
            if (!log.isEmpty()) {
                writeDebugLog("MAPLATCH[" + tag + "]: kept " + frameText(shown) + " over " + frameText(mapped) + " dist=" + dist);
            }
        }
        return shown;
    }

    private static String frameText(StockTurn.Frame f) {
        return f == null ? "null" : f.displayType + "/0x" + Integer.toHexString(f.sideStreet) + "/" + f.directionType
                + (f.near ? "n" : "f");
    }

    private int lastGuideLogIcon = Integer.MIN_VALUE;
    private String lastGuideLogKey = "";

    /**
     * The stock cluster code the map stores for the confirmed junction (HAF v4 guide record, see HafGuideCodes)
     * replaces the phone-derived icon, as the stock navigation would send it. Destination, waypoint and ferry
     * icons are not junction guidance and stay; a map code that contradicts the phone's maneuver (side, U-turn,
     * entry or side road of an over/underpass) is refused.
     */
    private int acceptedGuideIcon(HudMapMatcher.MatchResult res, Maneuver maneuver, int displayIcon, String tag) {
        int guide = res.guideIcon;
        if (guide == ClusterIcon.NONE || guide == displayIcon) return ClusterIcon.NONE;
        if (StockTurn.isDestWaypoint(maneuver, displayIcon) || displayIcon == ClusterIcon.FERRY) return ClusterIcon.NONE;
        String key = tag + "|" + displayIcon + "|" + res.guideValue;
        boolean conflict = !ClusterIcon.guideCompatible(displayIcon, guide);
        // The code replaces the whole icon, so the junction must be the phone's. Car log 2026-12-22 08:26: the
        // underpass code of a junction 447 m ahead was drawn for a fork the phone put at 550 m (103 m apart; the
        // car never entered the underpass), and 400 m later the matcher rejected that node. The seven correct
        // applications logged so far (12-17..12-22) were 2-23 m apart.
        boolean offset = !HudMapMatcher.guideAligned(res.distanceErrorM);
        if (!key.equals(lastGuideLogKey)) {
            lastGuideLogKey = key;
            writeDebugLog("MAPGUIDE[" + tag + "]: " + (conflict ? "conflict" : offset ? "offset" : "apply")
                    + " rg=0x" + Integer.toHexString(res.guideValue)
                    + " map=0x" + Integer.toHexString(guide)
                    + " phone=0x" + Integer.toHexString(displayIcon) + " " + res.diagnostic);
        }
        return conflict || offset ? ClusterIcon.NONE : guide;
    }

    /** Frame for a map guide code: stock near geometry for that code, with the map's side streets and arrow on a
     * near turn (the same exit the code belongs to). The type of the phone maneuver is not used: it must not turn
     * the stock code into a phone fork or U-turn frame. */
    private static StockTurn.Frame guideFrame(Maneuver maneuver, int guideIcon, long dist, boolean near,
                                              HudMapMatcher.MatchResult res) {
        Maneuver neutral = maneuver == null ? null : maneuver.copy();
        if (neutral != null) neutral.type = -1;
        StockTurn.Frame g = StockTurn.build(neutral, guideIcon, dist, near);
        if (g.near && g.displayType == StockTurn.DISPLAY_TURN && res.sideStreetMask != 0
                && res.directionType >= 0 && res.directionType < 48) {
            g = new StockTurn.Frame(g.displayType, res.sideStreetMask, res.directionType, g.combiSideStreet, true);
        }
        return g.withRoadFeatureIcon(guideIcon);
    }

    /** io thread. Writes the cached AA turn; it stays pending until a write succeeds. */
    private void writeAaRoute() {
        if (!aaRoute.routePending()) return;
        int icon = aaRoute.icon(), secondIcon = aaRoute.secondIcon();
        long dist = aaRoute.distance();
        String road = aaRoute.road();
        boolean tunnel = aaRoute.tunnel();
        Maneuver maneuver = aaRoute.maneuver();
        int displayIcon = TurnFrame.effectiveIcon(icon, dist);
        int displaySecond = dist > TurnFrame.farStraightThresholdMeters() ? 0 : secondIcon;
        long phoneDist = dist;
        long tollMeters = StockTurn.tollBeforeManeuver(posTollWant, posTollDist, displayIcon, dist);
        if (tollMeters >= 0L) {
            maneuver = null;
            displaySecond = displayIcon;
            displayIcon = ClusterIcon.TOLL;
            dist = tollMeters;
            road = "";
        }
        int previousStockIcon = aaStockIcon;
        String key = StockTurn.maneuverKey(maneuver, displayIcon, road);
        if (aaNearManeuverKey == null || !aaNearManeuverKey.equals(key)) {
            aaStockNear = false;
            aaNearManeuverKey = key;
            aaNearGuideDist = 0L;
            aaStockIcon = ClusterIcon.NONE;
            lastMapMatchedLanes = null;
        }
        boolean wasNear = aaStockNear;
        StockTurn.Frame frame = StockTurn.build(maneuver, displayIcon, dist, aaStockNear);
        if (frame.near) {
            long candidate = StockTurn.guideDistance(dist);
            aaNearGuideDist = !wasNear ? candidate : Math.max(aaNearGuideDist, candidate);
        } else {
            aaNearGuideDist = 0L;
        }
        aaStockNear = frame.near;
        if (tollMeters >= 0L) {
            aaFrameLatch.reset();
            frame = frame.withRoadFeatureIcon(ClusterIcon.TOLL);
        } else {
            frame = latchMapFrame(aaFrameLatch, frame, applyMapMatch(frame, maneuver, displayIcon, dist, "AA"),
                    MapFrameLatch.key(maneuver, displayIcon), dist, "AA");
        }
        aaStockLabel = matchedStockLabel;
        aaMapTunnel = matchedMapTunnel;
        try {
            if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
            float distVal = TurnFrame.tbtDistanceValue(dist);
            int distErr = TurnFrame.tbtDistanceError(dist);
            int distScale = TurnFrame.tbtDistanceScale(dist);
            int barLevel = TurnFrame.tbtBarGraphLevel(displayIcon, dist, frame.near, aaNearGuideDist);
            int barErr = TurnFrame.tbtBarGraphError(displayIcon, dist, frame.near);
            notifyNaviPhoneGuiding(true, barLevel);
            cluster.updateTBTInfo(
                    frame.displayType,
                    frame.sideStreet,
                    frame.directionDegrees,
                    distVal,
                    distErr,
                    frame.combiSideStreet,
                    distScale,
                    barLevel,
                    barErr);
            if (!sendHudDistance2C(dist)) return;
            aaStockIcon = frame.roadFeatureIcon;
            if (!mediaOsdActive) {
                int listIcon = aaStockIcon > 0 ? aaStockIcon : displayIcon;
                String cross = TurnFrame.displayRoadName(
                        HudMapMatcher.displayLabel(road, aaStockLabel, mapMatchEnabled),
                        listIcon, tunnel);
                cluster.updateTPTurnListNew(TurnFrame.encode(new int[]{listIcon, displaySecond}, cross));
                cluster.updateTPCrossroadName(crossroadName(cross));
                lastCrossroadSent = cross;
            }
            if (!syncAaTunnel(tunnel, phoneDist)) return;
            aaRoute.routeSent();
            updateAaLaneOutput(displayIcon, maneuver, now(), previousStockIcon);
            writeDebugLog("OURS updateTBTInfo " + frame.displayType + " " + frame.sideStreet + " " + frame.directionDegrees + " " + distVal
                    + " " + distErr + " " + frame.combiSideStreet + " " + distScale + " " + barLevel + " " + barErr);
            writeDebugLog("AA_TBT: 1st=0x" + Integer.toHexString(frame.displayType)
                    + " (icon=0x" + Integer.toHexString(displayIcon) + ")"
                    + " 2nd=0x" + Integer.toHexString(displaySecond)
                    + " dist=" + dist + "m"
                    + (frame.near ? " near mask=0x" + Integer.toHexString(frame.sideStreet) + " dir=" + frame.directionType : " far"));
        } catch (Throwable e) { outputError(e); }
    }

    /** io thread, once a second. CarPlay has its own retry; it also owns the display when active. */
    private void retryAaOutput() {
        if (session != null && session.hasPhoneRoute()) return;
        if (aaRoute.routePending()) writeAaRoute();
        if (aaRoute.lanePending()) writeAaLanes(aaRoute.lanes());
    }

    /** io thread. A turn with no update for AaRouteCache.EXPIRE_MS is cleared as if it had ended. */
    private void expireAaRoute() {
        if (!aaRoute.expired(now())) return;
        Log.i(TAG, "AA guidance expired without an end signal");
        aaClearPending |= isAaGuidanceActive();
        resetAaState();
        flushAaClear();
    }

    private long now() { return android.os.SystemClock.elapsedRealtime(); }

    /**
     * Runs on the thread it is about and keeps that thread out of the background CPU group (see {@link CpuShare}).
     * Android puts the whole process back there whenever it re-ranks it, so this looks again every few seconds.
     * A thread that returns from background priority is moved to the foreground group by the platform itself;
     * nothing else about the process changes. Gives up after three moves that did not take.
     *
     * @return true when a check was done now
     */
    private boolean keepCpuShare(String who, ShareState st, long uptimeMs) {
        if (st.checkedMs != Long.MIN_VALUE && uptimeMs >= st.checkedMs && uptimeMs - st.checkedMs < CPU_SHARE_CHECK_MS) {
            return false;
        }
        st.checkedMs = uptimeMs;
        int tid = Process.myTid();
        String was = readCpuGroup(tid), now = was;
        if (!CpuShare.FG.equals(was) && st.failed < 3) {
            try {
                Process.setThreadPriority(tid, Process.THREAD_PRIORITY_BACKGROUND);
                Process.setThreadPriority(tid, Process.THREAD_PRIORITY_DEFAULT);
            } catch (RuntimeException e) {
                kr.gen5w.diag.SafeDiagnostic.failure("core.cpu.share", e);
            } finally {
                // Never leave the thread at background priority, whatever the group move did.
                try {
                    if (Process.getThreadPriority(tid) != Process.THREAD_PRIORITY_DEFAULT) {
                        Process.setThreadPriority(tid, Process.THREAD_PRIORITY_DEFAULT);
                    }
                } catch (RuntimeException ignored) { }
            }
            now = readCpuGroup(tid);
            st.failed = CpuShare.FG.equals(now) ? 0 : st.failed + 1;
        }
        if (st.seen == null || !was.equals(st.seen) || !now.equals(was)) {
            writeDebugLog("CPUSHARE: thread=" + who + " was=" + was + " now=" + now);
        }
        st.seen = now;
        return true;
    }
    private static String readCpuGroup(int tid) {
        return CpuShare.groupOf(readSmallFile("/proc/self/task/" + tid + "/cgroup", 256));
    }
    /** io thread: the group this thread is in now and how busy all cores were since the check before last. */
    private String cpuShareNote() {
        int busy = CpuShare.busyPercent(statOlder != null ? statOlder : statNewer,
                firstLine(readSmallFile("/proc/stat", 256)));
        return " grp=" + readCpuGroup(Process.myTid()) + (busy < 0 ? "" : " busy=" + busy);
    }
    private static String firstLine(String text) {
        if (text == null) return null;
        int end = text.indexOf('\n');
        return end < 0 ? text : text.substring(0, end);
    }
    /** At most {@code max} bytes of a small /proc file, or null. */
    private static String readSmallFile(String path, int max) {
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(path);
            byte[] buf = new byte[max];
            int n = in.read(buf);
            return n <= 0 ? null : new String(buf, 0, n, "US-ASCII");
        } catch (java.io.IOException e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (java.io.IOException ignored) { }
        }
    }

    private String ioJobName(Runnable cb, int tag) {
        if (cb instanceof IoJob) return ((IoJob) cb).name;
        if (cb == outputRetry) return "outputRetry";
        if (cb == cameraShadowTick) return "cameraTick";
        if (cb == restoreNaviRunnable) return "restoreNavi";
        switch (tag) {
            case IO_TAG_CP_STATUS: return "cpStatus";
            case IO_TAG_CP_MANEUVER: return "cpManeuver";
            case IO_TAG_CP_LANES: return "cpLanes";
            case IO_TAG_AA_TBT: return "aaTbt";
            case IO_TAG_AA_LANE: return "aaLane";
            default: return "io";
        }
    }

    private boolean isGuidanceIoJob(Runnable cb, int tag) {
        if (cb instanceof IoJob) return ((IoJob) cb).guidance;
        return tag == IO_TAG_CP_STATUS || tag == IO_TAG_CP_MANEUVER || tag == IO_TAG_CP_LANES
                || tag == IO_TAG_AA_TBT || tag == IO_TAG_AA_LANE;
    }

    /** mapWorker thread: opens its own readers (and separate HafMapReader sharing the decoded parcel store). */
    private void initMapWorkerReaders(HafMapReader baseHaf, CompactMapPackReader pack) {
        if (stopping) return;
        HafMapReader roads = baseHaf != null && baseHaf.isAvailable()
                ? baseHaf.openSeparate() : null;
        if (roads != null && roads.isAvailable()) {
            mapRoads = roads;
            mapRouteMatcher = new HudMapMatcher(roads);
        }
        // Searched on this thread only, over the same reader the warnings use, so both name roads alike.
        mapMatcher = roads != null && roads.isAvailable() ? new HudMapMatcher(roads, pack) : new HudMapMatcher(baseHaf, pack);
        HafAipCameraReader cam = HafAipCameraReader.openDefault();
        cameraReader = cam;
        writeDebugLog("CAMERA_INIT: tp=" + cam.getStatus());
        HafAdasSpeedReader adas = HafAdasSpeedReader.openDefault();
        roadLimitReader = adas;
        writeDebugLog("ROAD_LIMIT_INIT: adas=" + adas.getStatus());
        HafAipCameraReader nt = HafAipCameraReader.openDefault(HafAipCameraReader.NT_FILE_NAME,
                HafAipCameraReader.NOTICE_VERSION);
        HafAipCameraReader hm = HafAipCameraReader.openDefault(HafAipCameraReader.HM_FILE_NAME,
                HafAipCameraReader.NOTICE_VERSION);
        noticeReader = nt;
        humpReader = hm;
        writeDebugLog("ZONE_INIT: nt=" + nt.getStatus() + " hm=" + hm.getStatus());
        if (!stopping && io != null
                && (cam.isAvailable() || adas.isAvailable() || nt.isAvailable() || hm.isAvailable())) {
            io.postDelayed(cameraShadowTick, 1000L);
        }
    }

    /** mapWorker thread only: close readers after any in-flight look finishes. */
    private void closeMapReaders() {
        if (mapRoads != null) { mapRoads.close(); mapRoads = null; }
        mapRouteMatcher = null;
        if (cameraReader != null) { cameraReader.close(); cameraReader = null; }
        if (roadLimitReader != null) { roadLimitReader.close(); roadLimitReader = null; }
        if (noticeReader != null) { noticeReader.close(); noticeReader = null; }
        if (humpReader != null) { humpReader.close(); humpReader = null; }
        prevMapTrackPose = null;
        prevMapLinkId = 0;
        agreedSchoolId = Integer.MIN_VALUE;
    }

    /** io thread only: close io's own HafMapReader after shutdownOutputs. */
    private void closeIoReaders() {
        HafMapReader haf = hafMapReader;
        hafMapReader = null;
        if (haf != null) haf.close();
    }

    /** io thread: detect route/guidance/option transitions and invalidate any in-flight map look at once. */
    private void syncMapLookState() {
        if (stopping) {
            mapLook.invalidate();
            return;
        }
        boolean cpActive = session != null && session.hasPhoneRoute();
        boolean aaActive = isAaGuidanceActive();
        boolean guiding = lastPhoneGuidingSent;
        HudOptions opts = hudOpts;
        boolean mm = mapMatchEnabled;
        boolean routeChanged = cpActive != lastMapCpActive || aaActive != lastMapAaActive
                || outputEpoch != lastMapOutputEpoch || guiding != lastMapPhoneGuiding;
        boolean optsChanged = opts != lastMapHudOpts || mm != lastMapMatchEnabled;
        if (!routeChanged && !optsChanged) return;
        lastMapCpActive = cpActive;
        lastMapAaActive = aaActive;
        lastMapOutputEpoch = outputEpoch;
        lastMapPhoneGuiding = guiding;
        lastMapHudOpts = opts;
        lastMapMatchEnabled = mm;
        mapLook.invalidate();
        // Not at the start of a route: that would throw away the search its first turn has just asked for.
        if (optsChanged || !guiding || !cpActive) { cpJunction.reset(); rotaryJunction.reset(); }
        if (optsChanged || !guiding || !aaActive) aaJunction.reset();
        if (!guiding) {
            resetZoneWithLog("off");
            setPositionTunnel(false, -1L, now(), "off");
            setPositionToll(-1L, "off");
            if (lastCameraSent != null && lastCameraSent.warningZone != 0) {
                sendCameraFrame(null, Integer.MIN_VALUE);
            }
        } else if (optsChanged) {
            if (!opts.school && (zoneWarning.schoolActive() || zoneWarning.shown() == ZoneWarning.SCHOOL)) {
                resetZoneWithLog("off");
            }
            if (!opts.toll) setPositionToll(-1L, "off");
            if (lastCameraSent != null && !optionAllowsSentFrame(opts, lastCameraSent, lastCameraSentId)) {
                sendCameraFrame(null, Integer.MIN_VALUE);
            }
        }
    }

    private boolean optionAllowsSentFrame(HudOptions opts, CameraFrame.Out sent, int id) {
        if (sent.warningZone == ZoneWarning.SCHOOL) return opts.school;
        if (sent.warningZone == ZoneWarning.BUMP) return opts.bump;
        if (id == ROAD_LIMIT_FRAME_ID) return CameraFrame.ROAD_LIMIT_OUTPUT;
        if (sectionSpeed.active() && id == sectionSpeed.endId()) return opts.section;
        return opts.camera;
    }

    /** Immutable output of one background look on mapWorker, applied back on io. */
    private static final class MapLookResult {
        final MapLookHandover.Request req;
        final long tookMs;
        final boolean hasRoadStats;
        final int scans, loads;
        final boolean onRoad, roadConfident, underpass, hasRoute;
        final int roadLinkId;
        final double sure, crossTrackErrorM, distToNodeToM;
        final String roadName, routePath;
        final double passThroughM;
        final double tunnelDistM, tollDistM;
        final String routeError, trackError, tunnelError, tollError, zoneError, roadLimitError, error;
        final HafAipCameraReader.Ahead cameraAhead, schoolAhead, bumpAhead;
        final HafAipCameraReader.SchoolZonePass schoolPass;
        final boolean hasNoticeReader, hasHumpReader;
        final HafAdasSpeedReader.Limit roadLimit;
        /** CPU time the look itself used; set on mapWorker before the result is posted, -1 unknown. */
        long cpuMs = -1L;
        /** Who named the road, and how our own estimate compares; for the log. Set like cpuMs. */
        String roadSource = "none";

        MapLookResult(MapLookHandover.Request req, long tookMs, boolean hasRoadStats, int scans, int loads,
                boolean onRoad, boolean roadConfident, boolean underpass, boolean hasRoute, int roadLinkId,
                double sure, double crossTrackErrorM, double distToNodeToM, String roadName, String routePath,
                double passThroughM, double tunnelDistM, double tollDistM,
                String routeError, String trackError, String tunnelError, String tollError,
                String zoneError, String roadLimitError, String error,
                HafAipCameraReader.Ahead cameraAhead, HafAipCameraReader.Ahead schoolAhead,
                HafAipCameraReader.Ahead bumpAhead, HafAipCameraReader.SchoolZonePass schoolPass,
                boolean hasNoticeReader, boolean hasHumpReader, HafAdasSpeedReader.Limit roadLimit) {
            this.req = req; this.tookMs = tookMs; this.hasRoadStats = hasRoadStats;
            this.scans = scans; this.loads = loads;
            this.onRoad = onRoad; this.roadConfident = roadConfident; this.underpass = underpass;
            this.hasRoute = hasRoute; this.roadLinkId = roadLinkId;
            this.sure = sure; this.crossTrackErrorM = crossTrackErrorM; this.distToNodeToM = distToNodeToM;
            this.roadName = roadName; this.routePath = routePath; this.passThroughM = passThroughM;
            this.tunnelDistM = tunnelDistM; this.tollDistM = tollDistM;
            this.routeError = routeError; this.trackError = trackError;
            this.tunnelError = tunnelError; this.tollError = tollError;
            this.zoneError = zoneError; this.roadLimitError = roadLimitError; this.error = error;
            this.cameraAhead = cameraAhead; this.schoolAhead = schoolAhead; this.bumpAhead = bumpAhead;
            this.schoolPass = schoolPass;
            this.hasNoticeReader = hasNoticeReader; this.hasHumpReader = hasHumpReader;
            this.roadLimit = roadLimit;
        }
    }

    /** Junctions this much before the phone's maneuver point are never taken for it (GPS and phone distance error). */
    private static final double PASS_THROUGH_MARGIN_M = 60.0;

    private static boolean isFreshPose(VehiclePose pose, long t) {
        return pose != null && t >= pose.elapsedMs && t - pose.elapsedMs <= 3000L
                && (Float.isNaN(pose.accuracyM) || pose.accuracyM <= 25f)
                && pose.hasSpeed() && !Float.isInfinite(pose.speedMps);
    }

    /**
     * io thread, 1 Hz: snapshots inputs and hands map work to mapWorker without blocking turn guidance.
     * While a slow look is still in flight, refreshes/extrapolates the active lease (bounded) instead of queuing.
     */
    private void onCameraShadowTick() {
        if (poseTracker == null) return;
        VehiclePose pose = poseTracker.latestPose();
        long t = now();
        boolean fresh = isFreshPose(pose, t);
        if (mapLook.isInFlight()) {
            handleSlowLookTick(pose, fresh, t);
            return;
        }
        if (!fresh || pose.speedMps < 2f) {
            handleNoPoseOrStanding(pose, fresh, t);
            return;
        }
        Maneuver maneuver = null;
        long routeDist = -1L, routeUpdated = -1L;
        int routeIcon = 0;
        if (session != null && session.hasPhoneRoute()) {
            maneuver = session.cameraManeuver();
            routeDist = session.cameraDistance();
            routeUpdated = session.cameraDistanceUpdatedAt();
            routeIcon = ClusterIcon.of(maneuver);
        } else if (isAaGuidanceActive()) {
            maneuver = aaRoute.maneuver();
            routeDist = aaRoute.distance();
            routeUpdated = aaRoute.distanceUpdatedAt();
            routeIcon = aaRoute.icon();
        }
        final MapLookHandover.Request req = mapLook.tryStart(
                t, pose, lastPhoneGuidingSent, mapMatchEnabled, hudOpts,
                maneuver, routeDist, routeUpdated, routeIcon, zoneWarning.schoolActive(),
                hudOpts.stockRoad ? stockRoad : null);
        if (req != null && mapHandler != null) {
            mapHandler.post(new Runnable() {
                public void run() { runMapLook(req); }
            });
        }
    }

    /** io thread: while a slow look runs on mapWorker, keep a still-ahead item from blinking off (bounded). */
    private void handleSlowLookTick(VehiclePose pose, boolean fresh, long t) {
        MapLookHandover.SlowHold hold = mapLook.slowTick(t, pose, fresh, stopping);
        if (!fresh) {
            if (!lastPhoneGuidingSent || !mapMatchEnabled) setPositionTunnel(false, -1L, t, "off");
            else holdPositionTunnel(t, "hold_expired");
            setPositionToll(-1L, (!lastPhoneGuidingSent || !mapMatchEnabled || !hudOpts.toll) ? "off" : "no_fix");
            roadLimitBlankCount = 3; roadLimitShown = 0; roadLimitCandidateCount = 0;
            cameraBridge.reset();
            shownCamera = null;
            resetZoneWithLog("no_pose");
            sectionTickMs = -1L;
            sectionClockMs = t; sectionPoseLost = true;
            sendCameraFrame(null, Integer.MIN_VALUE);
            return;
        }
        if (hold.action == MapLookHandover.SlowHold.CLEAR) {
            shownCamera = null;
            sendCameraFrame(null, Integer.MIN_VALUE);
            return;
        }
        HudOptions opts = hudOpts;
        int speedKmh = pose.speedMps < 2f ? 0 : Math.round(pose.speedMps * 3.6f);
        boolean schoolActive = lastPhoneGuidingSent && opts.school && zoneWarning.schoolActive();
        if (hold.action == MapLookHandover.SlowHold.KEEP_CAMERA && hold.camera != null && opts.camera) {
            HafAipCameraReader.Camera c = hold.camera.camera;
            CameraFrame.Out out = CameraFrame.inSchoolZone(
                    CameraFrame.of(c.grp, c.type, c.sub, c.speedKmh, hold.camera.distM, speedKmh, opts.cameraM),
                    schoolActive);
            if (out != null) {
                shownCamera = c;
                shownCameraDistM = hold.camera.distM;
                sendCameraFrame(out, c.id);
                return;
            }
        }
        sectionClock(t);
        shownCamera = null;
        if (sectionSpeed.active() && opts.section) {
            sendCameraFrame(CameraFrame.inSchoolZone(sectionSpeed.frame(speedKmh), schoolActive), sectionSpeed.endId());
            return;
        }
        if (lastPhoneGuidingSent && zoneWarning.shown() != ZoneWarning.NONE) {
            int z = zoneWarning.shown();
            if ((z == ZoneWarning.SCHOOL && opts.school) || (z == ZoneWarning.BUMP && opts.bump)) {
                sendCameraFrame(CameraFrame.zone(z), ZONE_FRAME_ID - z);
                return;
            }
        }
        sendCameraFrame(null, Integer.MIN_VALUE);
    }

    /** io thread: standing still or lost pose requires no map I/O. */
    private void handleNoPoseOrStanding(VehiclePose pose, boolean fresh, long t) {
        if (!fresh) mapLook.invalidate();
        // Standing still keeps the tunnel state (a queue at the mouth); a lost pose holds it for a while.
        if (!fresh || !lastPhoneGuidingSent) {
            if (!lastPhoneGuidingSent || !mapMatchEnabled) setPositionTunnel(false, -1L, t, "off");
            else holdPositionTunnel(t, "hold_expired");
            setPositionToll(-1L, (!lastPhoneGuidingSent || !mapMatchEnabled || !hudOpts.toll) ? "off" : "no_fix");
        }
        // Standing still (red light) keeps the road's limit: the heading is unreliable, the road is not.
        if (!fresh) { roadLimitBlankCount = 3; roadLimitShown = 0; roadLimitCandidateCount = 0; }
        HudOptions opts = hudOpts;
        if (!fresh) resetZoneWithLog("no_pose");
        else if (!lastPhoneGuidingSent || (!opts.school && (zoneWarning.schoolActive() || zoneWarning.shown() == ZoneWarning.SCHOOL))) {
            resetZoneWithLog("off");
        }
        boolean schoolActive = fresh && lastPhoneGuidingSent && opts.school && zoneWarning.schoolActive();
        CameraFrame.Out hold = roadLimitShown > 0 && lastPhoneGuidingSent ? CameraFrame.road(roadLimitShown, 0) : null;
        int holdId = hold != null ? ROAD_LIMIT_FRAME_ID : Integer.MIN_VALUE;
        if (fresh) cameraBridge.standing(t); else cameraBridge.reset();
        // A rear camera already passed ends here; it is not ahead any more.
        if (fresh && rearCameraHold.standing()) shownCamera = null;
        // Standing before a camera keeps it: the camera is still ahead and the stock engine keeps its item
        // (car 2026-12-22 08:33: stock kept a 60 km/h camera through a 47 s stop 65 m before it; we dropped it).
        HafAipCameraReader.Camera stand = fresh && opts.camera && shownCamera != null
                && !(sectionSpeed.active() && shownCamera.id == sectionSpeed.endId()) ? shownCamera : null;
        CameraFrame.Out standOut = stand == null ? null : CameraFrame.inSchoolZone(
                CameraFrame.of(stand.grp, stand.type, stand.sub, stand.speedKmh, shownCameraDistM, 0, opts.cameraM),
                schoolActive);
        if (standOut == null) {
            if (cameraShadowId != Integer.MIN_VALUE) writeDebugLog("CAMERA_SHADOW: clear");
            shownCamera = null;
            cameraShadowId = Integer.MIN_VALUE;
            mapLook.clearHeldCamera();
        } else {
            mapLook.rememberCamera(new HafAipCameraReader.Ahead(stand, shownCameraDistM, 0.0),
                    pose.hasBearing() ? pose.bearingDeg : Float.NaN, t, false);
            if (cameraShadowLogMs < 0 || t - cameraShadowLogMs >= 10000L) {
                cameraShadowLogMs = t;
                writeDebugLog("CAMERA_SHADOW: stand id=" + stand.id + " dist=" + (int) shownCameraDistM);
            }
        }
        // A stop inside an enforcement section (traffic) keeps the section item, as the section is still open.
        // Without a position no road is counted, so that time is left out as well: counting it made the
        // section average read low after an outage.
        if (fresh) sectionClock(t); else { sectionClockMs = t; sectionPoseLost = true; }
        if (fresh && sectionSpeed.active() && opts.section) {
            hold = CameraFrame.inSchoolZone(sectionSpeed.frame(Math.round(pose.speedMps * 3.6f)), schoolActive);
            holdId = sectionSpeed.endId();
        }
        // Stopped inside a school zone or before a bump: keep the zone item (the heading is unreliable now).
        else if (fresh && lastPhoneGuidingSent && zoneWarning.shown() != ZoneWarning.NONE) {
            int z = zoneWarning.shown();
            if ((z == ZoneWarning.SCHOOL && opts.school) || (z == ZoneWarning.BUMP && opts.bump)) {
                hold = CameraFrame.zone(z);
                holdId = ZONE_FRAME_ID - z;
            }
        }
        sectionTickMs = -1L;
        // A spot camera ahead has priority over the section and zone items, as while moving.
        if (standOut != null) { hold = standOut; holdId = stand.id; }
        sendCameraFrame(hold, holdId);
    }

    /** mapWorker thread only: executes all parcel reads and graph walks for one snapshot, then posts back to io. */
    private void runMapLook(final MapLookHandover.Request req) {
        if (stopping) return;
        HafMapReader roads = mapRoads;
        boolean hasRoads = roads != null && roads.isAvailable();
        int scans0 = hasRoads ? roads.outgoingScans : 0;
        int loads0 = hasRoads ? roads.parcelLoads : 0;
        keepCpuShare("map", mapShare, android.os.SystemClock.uptimeMillis());
        long beginMs = now();
        long cpu0 = android.os.Debug.threadCpuTimeNanos();
        MapLookResult result;
        try {
            HafAipCameraReader cam = cameraReader;
            if (cam != null && !cam.isAvailable()) cam = null;
            HafAipCameraReader nt = req.opts.school ? noticeReader : null;
            if (nt != null && !nt.isAvailable()) nt = null;
            HafAipCameraReader hm = req.opts.bump ? humpReader : null;
            if (hm != null && !hm.isAvailable()) hm = null;
            boolean zones = req.phoneGuiding && (nt != null || hm != null);
            boolean tunnels = req.phoneGuiding && req.mapMatchEnabled && hasRoads;
            VehiclePose pose = req.pose.extrapolate(req.capturedMs);

            double passThroughM = 0.0;
            RoadGraphSource.RouteStep route = null;
            String routeError = null;
            if ((cam != null || zones || tunnels) && req.mapMatchEnabled && mapRouteMatcher != null
                    && req.routeManeuver != null && req.routeDistanceM >= 0L && req.routeUpdatedMs >= 0L
                    && req.capturedMs >= req.routeUpdatedMs && req.capturedMs - req.routeUpdatedMs <= 5000L) {
                long remaining = Math.max(0L, req.routeDistanceM
                        - Math.round(req.pose.speedMps * (req.capturedMs - req.routeUpdatedMs) / 1000.0));
                passThroughM = Math.max(0.0, remaining - PASS_THROUGH_MARGIN_M);
                if (foundRouteKey != null && req.capturedMs >= foundRouteMs && req.capturedMs - foundRouteMs <= 1500L
                        && JunctionLook.follows(foundRouteM, foundRouteMs, remaining, req.capturedMs)
                        && foundRouteKey.equals(JunctionLook.key(req.routeManeuver, req.routeIcon))) {
                    route = foundRoute; // the junction shown for this turn, found a moment ago
                } else try {
                    HudMapMatcher.MatchResult mr = mapRouteMatcher.match(req.pose, req.routeManeuver, req.routeIcon, remaining,
                            req.capturedMs, roads, hasRoads ? stockEdge(roads, req.stockRoad, req.pose, req.capturedMs) : null);
                    if (mr.confident) route = mr.routeStep;
                } catch (RuntimeException e) {
                    routeError = e.getClass().getSimpleName();
                }
            }

            // The stock engine's road first; our own estimate only without it, and now and then to compare.
            RoadTracker.Fix on = null;
            String trackError = null, ownRoad = "";
            RoadGraphSource.EdgeMatch engine = null;
            if (hasRoads) {
                try {
                    engine = stockEdge(roads, req.stockRoad, req.pose, req.capturedMs);
                    if (stockAgainstGps) trackError = "stock:against_gps";
                } catch (RuntimeException e) {
                    trackError = "stock:" + e.getClass().getSimpleName();
                }
                if (engine != null) on = RoadTracker.Fix.known(engine);
                if (engine == null || ++ownRoadSkipped >= OWN_ROAD_EVERY) {
                    ownRoadSkipped = 0;
                    try {
                        RoadTracker.Fix own = roadTracker.update(roads, pose, req.capturedMs, route,
                                req.mapMatchEnabled ? passThroughM : 0.0);
                        if (engine == null) on = own;
                        else ownRoad = own == null ? " own=none" : " own=" + Integer.toHexString(roads.recordLinkId(own.road))
                                + " same=" + (own.road.edgeId == engine.edgeId ? 1 : 0) + " ownsure=" + (int) (own.sure * 100);
                    } catch (RuntimeException e) {
                        roadTracker.reset();
                        trackError = e.getClass().getSimpleName();
                    }
                }
            }
            boolean onRoad = on != null && on.road != null;
            boolean roadConfident = onRoad && on.road.confidence >= 0.5f;
            boolean underpass = onRoad && (on.road.linkAttrs & RoadGraphSource.ATTR_UNDERPASS) != 0;
            int roadLinkId = onRoad && hasRoads ? roads.recordLinkId(on.road) : 0;
            String roadName = roadConfident && on.road.roadName != null ? on.road.roadName : "";
            double sure = on == null ? 0.0 : on.sure;
            double xte = onRoad ? on.road.crossTrackErrorM : 0.0;
            double endM = onRoad ? on.road.distanceToNodeToM : 0.0;

            double tunnelDistM = Double.NaN;
            String tunnelError = null;
            if (tunnels && roadConfident) {
                try {
                    tunnelDistM = roads.tunnelOnApproach(on.road, Math.min(POS_TUNNEL_START_M, req.opts.tunnelM),
                            route, passThroughM);
                } catch (RuntimeException e) {
                    tunnelError = e.getClass().getSimpleName();
                }
            }

            double tollDistM = Double.NaN;
            String tollError = null;
            if (tunnels && req.opts.toll && roadConfident) {
                try {
                    tollDistM = roads.tollOnApproach(on.road, Math.min(POS_TOLL_START_M, req.opts.tollM),
                            route, passThroughM);
                } catch (RuntimeException e) {
                    tollError = e.getClass().getSimpleName();
                }
            }

            final int startM = req.opts.cameraM;
            HafAipCameraReader.AheadFilter camFilter = new HafAipCameraReader.AheadFilter() {
                public boolean accepts(HafAipCameraReader.Camera camera, double distanceM) {
                    return CameraFrame.of(camera.grp, camera.type, camera.sub, camera.speedKmh,
                            Double.isNaN(distanceM) ? 0.0 : distanceM, -1, startM) != null;
                }
            };
            HafAipCameraReader.Ahead camAhead = cam == null || !hasRoads ? null : cam.nearestOnApproach(
                    pose, Math.max(CameraFrame.MIN_SEARCH_M, startM), roads, camFilter, route,
                    req.mapMatchEnabled ? passThroughM : 0.0, onRoad ? on.road : null);

            // Always track school zones even while a camera is shown, so Fix 2 switches alert 1/2->5 and 3->6 at entry.
            HafAipCameraReader.Ahead schoolAhead = null, bumpAhead = null;
            HafAipCameraReader.SchoolZonePass schoolPass = HafAipCameraReader.SchoolZonePass.NONE;
            String zoneError = null;
            if (zones && hasRoads) {
                if (nt != null) {
                    try {
                        schoolAhead = nt.nearestAgreed(pose, req.opts.schoolM, roads, SCHOOL_FILTER, route,
                                req.mapMatchEnabled ? passThroughM : 0.0, on, ZONE_MIN_SHARE);
                        schoolPass = nt.schoolZonePass(prevMapTrackPose, pose, SCHOOL_FILTER,
                                new HafAipCameraReader.EntryRoad(prevMapLinkId, roadLinkId, agreedSchoolId));
                        if (schoolAhead != null) agreedSchoolId = schoolAhead.camera.id;
                    } catch (RuntimeException e) {
                        zoneError = e.getClass().getSimpleName();
                    }
                }
                boolean cameraLikelyShown = camAhead != null && req.opts.camera && camAhead.distM < startM
                        && camAhead.distM >= 40.0;
                if (hm != null && !cameraLikelyShown && schoolAhead == null && !schoolPass.entryPassed
                        && (!req.schoolZoneActive || schoolPass.exitPassed)) {
                    try {
                        bumpAhead = hm.nearestAgreed(pose, req.opts.bumpM, roads, BUMP_FILTER, route,
                                req.mapMatchEnabled ? passThroughM : 0.0, on, ZONE_MIN_SHARE);
                    } catch (RuntimeException e) {
                        zoneError = e.getClass().getSimpleName();
                    }
                }
            }

            HafAdasSpeedReader.Limit roadLimit = null;
            String roadLimitError = null;
            HafAdasSpeedReader adas = roadLimitReader;
            if (adas != null && adas.isAvailable()) {
                try { roadLimit = adas.limitAt(pose); }
                catch (RuntimeException e) { roadLimitError = e.getClass().getSimpleName(); }
            }

            prevMapTrackPose = pose;
            prevMapLinkId = roadLinkId;
            long tookMs = now() - beginMs;
            int scans = hasRoads ? roads.outgoingScans - scans0 : 0;
            int loads = hasRoads ? roads.parcelLoads - loads0 : 0;
            String path = route == null ? "approach" : route.roundabout ? "rotary" : "turn";
            result = new MapLookResult(req, tookMs, hasRoads, scans, loads,
                    onRoad, roadConfident, underpass, route != null, roadLinkId,
                    sure, xte, endM, roadName, path, passThroughM,
                    tunnelDistM, tollDistM, routeError, trackError, tunnelError, tollError,
                    zoneError, roadLimitError, null,
                    camAhead, schoolAhead, bumpAhead, schoolPass,
                    nt != null, hm != null, roadLimit);
            result.roadSource = (engine != null ? "stock" : req.stockRoad == null ? "own"
                    : req.stockRoad.fresh(req.capturedMs) ? "own:not_in_map" : req.stockRoad.status == StockRoad.OK ? "own:old"
                    : "own:" + req.stockRoad.statusName()) + ownRoad;
        } catch (RuntimeException e) {
            long tookMs = now() - beginMs;
            int scans = hasRoads ? roads.outgoingScans - scans0 : 0;
            int loads = hasRoads ? roads.parcelLoads - loads0 : 0;
            result = new MapLookResult(req, tookMs, hasRoads, scans, loads,
                    false, false, false, false, 0, 0.0, 0.0, 0.0, "", "approach", 0.0,
                    Double.NaN, Double.NaN, null, null, null, null, null, null,
                    e.getClass().getSimpleName(), null, null, null, HafAipCameraReader.SchoolZonePass.NONE,
                    false, false, null);
        }
        long cpu1 = android.os.Debug.threadCpuTimeNanos();
        if (cpu0 >= 0L && cpu1 >= cpu0) result.cpuMs = (cpu1 - cpu0) / 1000000L;
        final MapLookResult out = result;
        if (!stopping && io != null) {
            io.post(new IoJob("mapApply", false) {
                public void run() { applyMapLookResult(out); }
            });
        }
    }

    /** io thread: applies a completed map look if still fresh/current, adjusting distances for look latency. */
    private void applyMapLookResult(MapLookResult res) {
        if (!stopping && res.tookMs >= SLOW_MAP_WORK_MS) {
            writeDebugLog("MAPWORK: ms=" + res.tookMs + (res.cpuMs < 0L ? "" : " cpu=" + res.cpuMs) + (res.hasRoadStats
                    ? " scans=" + res.scans + " loads=" + res.loads : ""));
        }
        if (!mapLook.acceptResult(res.req.seq, res.req.epoch, stopping)) {
            if (!stopping) mapLook.keepLostPass(res.schoolPass, now());
            return;
        }
        if (res.error != null) {
            writeDebugLog("CAMERA_SHADOW: error=" + res.error);
            return;
        }
        if (res.routeError != null) writeDebugLog("CAMERA_ROUTE: reject=" + res.routeError);
        if (res.trackError != null) writeDebugLog("TRACK: error=" + res.trackError);
        if (res.zoneError != null) writeDebugLog("ZONE: error=" + res.zoneError);

        long t = now();
        VehiclePose currentPose = poseTracker == null ? null : poseTracker.latestPose();
        boolean currentFresh = isFreshPose(currentPose, t);
        if (!currentFresh) {
            handleNoPoseOrStanding(currentPose, false, t);
            return;
        }
        VehiclePose effectivePose = currentPose.extrapolate(t);
        boolean movingNow = currentPose.speedMps >= 2f;
        double drivenDuringLookM = MapLookHandover.drivenSince(res.req.pose, res.req.capturedMs, currentPose, t);
        boolean turnedDuringLook = movingNow && currentPose.hasBearing() && res.req.pose.hasBearing()
                && (t - res.req.capturedMs) >= 500L
                && VehiclePose.angularDiffDeg(currentPose.bearingDeg, res.req.pose.bearingDeg)
                        > MapLookHandover.SLOW_LOOK_MAX_TURN_DEG;

        if (lastPhoneGuidingSent && res.hasRoadStats) {
            String pose1Hz = poseTracker.pollPoseLogLine(t);
            if (pose1Hz != null) writeDebugLog(pose1Hz);
            String link = !res.onRoad ? "none" : Integer.toHexString(res.roadLinkId);
            boolean differs = res.roadSource.indexOf(" same=0") >= 0;
            if (!link.equals(trackLogged) || differs || trackLogMs < 0 || t - trackLogMs >= 5000L) {
                trackLogged = link;
                trackLogMs = t;
                writeDebugLog("TRACK: link=" + link + (!res.onRoad ? "" : " under=" + (res.underpass ? 1 : 0)
                        + " sure=" + (int) (res.sure * 100) + " off=" + (int) res.crossTrackErrorM
                        + " end=" + (int) res.distToNodeToM + " route=" + (res.hasRoute ? 1 : 0)) + " src=" + res.roadSource);
            }
            logStockRoad(res.req.stockRoad, t);
        }

        applyPositionTunnel(res.hasRoadStats, res.roadConfident,
                turnedDuringLook ? Double.NaN : res.tunnelDistM, res.tunnelError,
                res.hasRoute, drivenDuringLookM, currentPose.speedMps, t);
        applyPositionToll(res.hasRoadStats, res.roadConfident,
                turnedDuringLook ? Double.NaN : res.tollDistM, res.tollError,
                res.hasRoute, drivenDuringLookM);

        double movedM;
        if (sectionPoseLost && sectionClockMs >= 0 && t > sectionClockMs) {
            // First position after an outage: only the time since the last tick is counted, so only that road.
            movedM = currentPose.speedMps * Math.min(5000L, t - sectionClockMs) / 1000.0;
        } else if (sectionTickMs >= 0 && t > sectionTickMs) {
            movedM = currentPose.speedMps * Math.min(10000L, t - sectionTickMs) / 1000.0;
        } else if (lastAppliedPose != null && lastAppliedPoseMs >= 0 && t > lastAppliedPoseMs
                && t - lastAppliedPoseMs <= 10000L) {
            movedM = Math.min(80.0, VehiclePose.haversineMeters(
                    lastAppliedPose.latDeg, lastAppliedPose.lonDeg, effectivePose.latDeg, effectivePose.lonDeg));
        } else {
            movedM = 0.0;
        }
        sectionTickMs = t;
        sectionPoseLost = false;
        lastAppliedPose = effectivePose;
        lastAppliedPoseMs = t;
        sectionClock(t);

        // Update school-zone / speed-bump state before camera frame formatting so Fix 2 applies right at entry/exit.
        HudOptions opts = hudOpts;
        boolean zones = lastPhoneGuidingSent && ((opts.school && res.hasNoticeReader) || (opts.bump && res.hasHumpReader));
        int zone = ZoneWarning.NONE;
        if (zones) {
            double schoolM = Double.NaN;
            if (opts.school && res.schoolAhead != null && !turnedDuringLook) {
                double rem = res.schoolAhead.distM - drivenDuringLookM;
                if (rem >= 0.0) schoolM = rem;
            }
            HafAipCameraReader.SchoolZonePass pass = mapLook.passToApply(res.schoolPass, t);
            boolean entryPassed = opts.school && pass != null && pass.entryPassed;
            int entryId = entryPassed ? pass.entryId : Integer.MIN_VALUE;
            boolean exitPassed = opts.school && pass != null && pass.exitPassed;
            double bumpM = Double.NaN;
            if (opts.bump && res.bumpAhead != null && !turnedDuringLook) {
                double rem = res.bumpAhead.distM - drivenDuringLookM;
                if (rem > 0.0) bumpM = rem;
            }
            if (!opts.school && zoneWarning.schoolActive()) resetZoneWithLog("off");
            float zoneHeading = movingNow && effectivePose.hasBearing() ? effectivePose.bearingDeg
                    : (res.req.pose.hasBearing() ? res.req.pose.bearingDeg : Float.NaN);
            zone = zoneWarning.tick(schoolM, entryPassed, entryId, bumpM, exitPassed, movedM,
                    opts.schoolM, opts.bumpM, res.roadName, zoneHeading, res.onRoad);
            logZoneTransition(zone, schoolM, bumpM, res);
        } else {
            resetZoneWithLog(lastPhoneGuidingSent ? "off" : "no_guide");
        }

        int startM = opts.cameraM;
        HafAipCameraReader.Ahead adjusted = MapLookHandover.adjustCamera(
                res.cameraAhead, res.req.pose, res.req.capturedMs, currentPose, t);
        boolean seen = adjusted != null;
        VehiclePose bridgePose = movingNow ? currentPose : res.req.pose;
        HafAipCameraReader.Ahead a = cameraBridge.apply(adjusted, bridgePose, t);
        boolean bridged = !seen && a != null;
        // A rear-photographing camera stays 50 m past its pole like the stock engine (RearCameraHold).
        a = rearCameraHold.apply(a, effectivePose, t);
        int speedKmh = !movingNow ? 0 : Math.round(currentPose.speedMps * 3.6f);
        boolean schoolActive = lastPhoneGuidingSent && opts.school && zoneWarning.schoolActive();
        // A camera switched off on the in-car screen is still tracked (section detection, CAMERA_SHADOW log).
        CameraFrame.Out out = a == null || !opts.camera ? null : CameraFrame.inSchoolZone(
                CameraFrame.of(a.camera.grp, a.camera.type, a.camera.sub, a.camera.speedKmh, a.distM, speedKmh, startM),
                schoolActive);
        shownCamera = out != null ? a.camera : null;
        shownCameraDistM = out != null ? a.distM : Double.NaN;
        if (out != null) {
            float holdBrg = bridgePose.hasBearing() ? bridgePose.bearingDeg : Float.NaN;
            mapLook.rememberCamera(a, holdBrg, t, rearCameraHold.holding());
        } else {
            mapLook.clearHeldCamera();
        }
        if (a == null) sectionSpeed.tick(Integer.MIN_VALUE, 0, 0, 0, 0, 0.0, res.roadName, movedM);
        else sectionSpeed.tick(a.camera.id, a.camera.grp, a.camera.type, a.camera.sub, a.camera.speedKmh, a.distM, res.roadName, movedM);
        int sectionId = Integer.MIN_VALUE;
        if (opts.section && sectionSpeed.active() && (out == null || a.camera.id == sectionSpeed.endId())) {
            // Stock shows the section-end item for the whole section; a spot camera ahead keeps priority.
            out = CameraFrame.inSchoolZone(sectionSpeed.frame(speedKmh), schoolActive);
            sectionId = sectionSpeed.endId();
            mapLook.clearHeldCamera();
        }
        if (sectionSpeed.active() != sectionLogged) {
            sectionLogged = sectionSpeed.active();
            writeDebugLog("SECTION: " + (sectionLogged ? "start end=" + sectionSpeed.endId() + " limit=" + sectionSpeed.limit()
                    : "end"));
        }
        if (sectionSpeed.active() && (sectionAvgLogMs < 0 || t - sectionAvgLogMs >= 10000L)) {
            sectionAvgLogMs = t;
            writeDebugLog("SECTION: avg=" + sectionSpeed.averageKmh() + " speed=" + speedKmh + " limit=" + sectionSpeed.limit());
        }
        CameraFrame.Out zoneOut = out == null ? CameraFrame.zone(zone) : null;
        if (zoneOut != null) {
            sendCameraFrame(zoneOut, ZONE_FRAME_ID - zone);
            if (cameraShadowId != Integer.MIN_VALUE) writeDebugLog("CAMERA_SHADOW: clear");
            cameraShadowId = Integer.MIN_VALUE;
            return;
        }
        int road = applyRoadLimit(res.roadLimit, res.roadLimitError, t, speedKmh);
        // A camera owns the frame while it is shown; otherwise the posted limit of the current road, if any.
        CameraFrame.Out roadOut = out == null && road > 0 && lastPhoneGuidingSent ? CameraFrame.road(road, speedKmh) : null;
        sendCameraFrame(out != null ? out : roadOut, sectionId != Integer.MIN_VALUE ? sectionId
                : out != null ? a.camera.id : roadOut != null ? ROAD_LIMIT_FRAME_ID : Integer.MIN_VALUE);
        if (a == null) {
            if (cameraShadowId != Integer.MIN_VALUE) writeDebugLog("CAMERA_SHADOW: clear");
            cameraShadowId = Integer.MIN_VALUE;
            return;
        }
        HafAipCameraReader.Camera c = a.camera;
        if (c.id == cameraShadowId && cameraShadowLogMs >= 0 && t - cameraShadowLogMs < 1000L) return;
        cameraShadowId = c.id;
        cameraShadowLogMs = t;
        writeDebugLog("CAMERA_SHADOW: grp=" + c.grp + " type=" + c.type + " sub=" + c.sub + " id=" + c.id
                + " rear=" + (c.rear ? 1 : 0) + (rearCameraHold.holding() ? " hold=1" : "") + (bridged ? " bridge=1" : "")
                + " path=" + res.routePath
                + " pass=" + (int) res.passThroughM
                + " limit=" + c.speedKmh + " dist=" + (int) a.distM + " off=" + (int) a.bearingOffsetDeg
                + " speed=" + speedKmh
                + (out == null ? " out=none" : " out=spd" + out.speedInfoType + "/alert" + out.cameraSafetyAlert
                + "/over" + out.overSpeedAlarm));
    }

    private void logZoneTransition(int zone, double schoolM, double bumpM, MapLookResult res) {
        String zev = zoneWarning.lastEvent();
        if (!zev.isEmpty()) {
            int colon = zev.indexOf(':');
            String kind = colon > 0 ? zev.substring(0, colon) : zev;
            String why = colon > 0 ? zev.substring(colon + 1) : "";
            if ("enter".equals(kind)) {
                int eid = zoneWarning.lastEventId();
                writeDebugLog("ZONE: enter why=" + why
                        + (eid != Integer.MIN_VALUE ? " id=" + eid : "")
                        + " sure=" + (int) (res.sure * 100));
            } else if ("exit".equals(kind)) {
                writeDebugLog("ZONE: exit why=" + why
                        + " driven=" + Math.round(zoneWarning.lastExitDrivenM()) + "m");
            }
        }
        if (zone != zoneLogged) {
            zoneLogged = zone;
            HafAipCameraReader.Ahead item = zone == ZoneWarning.SCHOOL ? res.schoolAhead
                    : zone == ZoneWarning.BUMP ? res.bumpAhead : null;
            writeDebugLog("ZONE: " + (zone == ZoneWarning.SCHOOL
                    ? (Double.isNaN(schoolM) ? "school active" : "school d=" + (int) schoolM)
                    : zone == ZoneWarning.BUMP ? "bump d=" + (int) bumpM : "none")
                    + (item == null ? "" : " id=" + item.camera.id + " link=" + Integer.toHexString(item.camera.linkId))
                    + " sure=" + (int) (res.sure * 100));
        }
    }

    private void resetZoneWithLog(String why) {
        if (zoneWarning.schoolActive()) {
            long driven = Math.round(zoneWarning.activeDrivenM());
            zoneWarning.reset();
            writeDebugLog("ZONE: exit why=" + why + " driven=" + driven + "m");
        } else {
            zoneWarning.reset();
        }
        zoneLogged = ZoneWarning.NONE;
    }

    private long sectionClockMs = -1L;
    /** The last tick had no position; see handleNoPoseOrStanding. */
    private boolean sectionPoseLost;

    /** Wall time for the section average, stops included (the movement tick restarts after a stop). */
    private void sectionClock(long t) {
        if (sectionClockMs >= 0 && t > sectionClockMs) sectionSpeed.elapse(Math.min(5000L, t - sectionClockMs));
        sectionClockMs = t;
    }

    /** Frame id of a road-limit frame (camera ids are record ids). */
    private static final int ROAD_LIMIT_FRAME_ID = -2;
    /** Zone frame ids are ZONE_FRAME_ID - warningZone (-12 school zone, -18 speed bump). */
    private static final int ZONE_FRAME_ID = -10;

    /** A school zone or bump is shown only when the roads the car could be on agree on it to this share. */
    private static final double ZONE_MIN_SHARE = 0.8;

    /** io: what the engine said, on a change of its road or state and every 5 s; no place, only numbers of roads. */
    private void logStockRoad(StockRoad at, long t) {
        if (at == null) return;
        String key = at.statusName() + (at.status == StockRoad.OK ? "|" + at.parcel + "|" + at.link + "|" + at.forward : "");
        if (key.equals(stockRoadLogged) && stockRoadLogMs >= 0L && t - stockRoadLogMs < 5000L) return;
        stockRoadLogged = key;
        stockRoadLogMs = t;
        writeDebugLog("STOCKROAD: " + at.statusName() + (at.status != StockRoad.OK ? "" : " p=" + Long.toHexString(at.parcel)
                + " l=" + Long.toHexString(at.link) + " fwd=" + (at.forward ? 1 : 0) + " under=" + (at.underpass ? 1 : 0)
                + " over=" + (at.overpass ? 1 : 0) + " pt=" + at.positionType + " rt=" + at.roadType + " lt=" + at.linkType
                + " hd=" + at.heading + " sp=" + at.speed) + " age=" + (t - at.captureMs));
    }

    private String trackLogged = "";
    private long trackLogMs = -1L;

    /**
     * Smooths and logs the posted road limit returned from mapWorker. Two equal readings are needed to show
     * or change it and three blank ones to clear it. Logged on change and every 5 s (ROAD_LIMIT), no coordinates.
     */
    private int applyRoadLimit(HafAdasSpeedReader.Limit l, String error, long t, int speedKmh) {
        if (error != null) writeDebugLog("ROAD_LIMIT: error=" + error);
        if (l == null && error == null) return 0;
        int nowVal = l != null && l.known() ? l.limitKmh : 0;
        if (nowVal == 0) {
            if (++roadLimitBlankCount >= 3) roadLimitShown = 0;
            roadLimitCandidateCount = 0;
        } else {
            roadLimitBlankCount = 0;
            if (nowVal == roadLimitCandidate) roadLimitCandidateCount++;
            else { roadLimitCandidate = nowVal; roadLimitCandidateCount = 1; }
            if (roadLimitCandidateCount >= 2) roadLimitShown = nowVal;
        }
        String line = "shown=" + roadLimitShown + " read=" + nowVal + " reason=" + (l == null ? "error" : l.reason)
                + (l != null && !Double.isNaN(l.distanceM) ? " d=" + (int) l.distanceM : "")
                + " n=" + (l == null ? 0 : l.candidates);
        String key = roadLimitShown + "/" + nowVal + "/" + (l == null ? "error" : l.reason);
        if (!key.equals(roadLimitLogged) || roadLimitLogMs < 0 || t - roadLimitLogMs >= 5000L) {
            roadLimitLogged = key;
            roadLimitLogMs = t;
            writeDebugLog("ROAD_LIMIT: " + line + " speed=" + speedKmh + " out=" + (CameraFrame.ROAD_LIMIT_OUTPUT ? 1 : 0));
        }
        return roadLimitShown;
    }

    private final RearCameraHold rearCameraHold = new RearCameraHold(); // io thread only
    private final CameraBridge cameraBridge = new CameraBridge(); // io thread only
    private CameraFrame.Out lastCameraSent;
    private int lastCameraSentId = Integer.MIN_VALUE;
    private long lastCameraSentMs = -1L;
    private boolean cameraEverSent;

    /** Lease for the navi-process hook: refreshed every tick while a camera is active, one clear afterwards. */
    private void sendCameraFrame(CameraFrame.Out out, int id) {
        long t = now();
        if (out == null && !cameraEverSent) return;
        boolean same = out == null ? lastCameraSent == null : id == lastCameraSentId && out.equals(lastCameraSent);
        if (same && lastCameraSentMs >= 0 && t - lastCameraSentMs < 900L) return;
        if (same && out == null) return;
        try {
            Intent intent = new Intent(ACTION_CAMERA);
            intent.setPackage("com.mnsoft.navi");
            intent.putExtra("active", out != null);
            if (out != null) {
                intent.putExtra("id", id);
                intent.putExtra("spd", out.speedInfoType);
                intent.putExtra("alert", out.cameraSafetyAlert);
                intent.putExtra("limit", out.speedLimit);
                intent.putExtra("over", out.overSpeedAlarm);
                intent.putExtra("wz", out.warningZone);
            }
            intent.putExtra("ts", t);
            sendBroadcast(intent);
            lastCameraSent = out;
            lastCameraSentId = id;
            lastCameraSentMs = t;
            cameraEverSent = out != null;
        } catch (RuntimeException ignored) { }
    }

    /**
     * com.mnsoft.navi hears of the lease by broadcast and writes its sub-info every 0.6 s until then (one came 136 ms
     * after the lease, car log 2026-12-31): remaining distance and arrival time written first are blank under it until
     * they change, up to 46 s. So all is written once more a second later.
     */
    private final Runnable repeatOutput = new IoJob("repeat", false) {
        public void run() {
            if (stopping || !lastPhoneGuidingSent || !refreshOwnership()) return;
            if (session != null && session.hasPhoneRoute()) session.rerender();
            else if (isAaGuidanceActive()) {
                aaRoute.invalidateOutput();
                writeAaRoute();
            }
        }
    };

    /** Broadcast active phone guidance lease to wrapped com.mnsoft.navi on io thread. */
    private void notifyNaviPhoneGuiding(boolean active) {
        notifyNaviPhoneGuiding(active, active ? lastPhoneBarLevel : 0);
    }
    private void notifyNaviPhoneGuiding(boolean active, int barGraphLevel) {
        if (active && stopping) return;
        long t = now();
        int boundedBar = Math.max(0, Math.min(100, barGraphLevel));
        boolean barChanged = active && boundedBar != lastPhoneBarLevel;
        boolean priorityChanged = active && hudOpts.phoneFirst != lastPhonePrioritySent;
        if (active == lastPhoneGuidingSent && !priorityChanged
                && (!active || (!barChanged && t - lastPhoneGuidingSentMs < PHONE_GUIDING_RENEW_MS))) {
            return;
        }
        // An unleased interval allows stock to replace every packet. Restore all
        // unchanged desired outputs once ownership is reacquired, rather than on a timer.
        if (active && (!lastPhoneGuidingSent || t - lastPhoneGuidingSentMs >= 15000L)) {
            session.invalidateOutput();
            lastPe00Bucket = Long.MIN_VALUE;
        }
        // 37: stock-navigation suppression lease changed (renewals are not logged).
        if (active != lastPhoneGuidingSent) {
            DriveLog.core(37, active ? 1 : 0, 0, 0, 0, 0, 0);
            if (io != null) {
                io.removeCallbacks(repeatOutput);
                if (active) io.postDelayed(repeatOutput, 1000L);
            }
        }
        lastPhoneGuidingSent = active;
        lastPhonePrioritySent = active && hudOpts.phoneFirst;
        lastPhoneBarLevel = active ? boundedBar : 0;
        lastPhoneGuidingSentMs = t;
        try {
            Intent intent = new Intent(ACTION_PHONE_GUIDING);
            intent.setPackage("com.mnsoft.navi");
            intent.putExtra("active", active);
            intent.putExtra("bar", active ? boundedBar : 0);
            intent.putExtra("priority", active && hudOpts.phoneFirst);
            intent.putExtra("road", active && hudOpts.stockRoad);
            intent.putExtra("build", versionCode);
            intent.putExtra("ts", t);
            sendBroadcast(intent);
        } catch (RuntimeException ignored) { }
    }

    private void flushAaClear() {
        if (!aaClearPending || !refreshOwnership()) return;
        try {
            if (cluster == null) cluster = new NavigationCluster(getApplicationContext());
            if (session != null && session.hasPhoneRoute()) {
                cluster.updateTPCrossroadName(crossroadName(""));
                lastCrossroadSent = null;
                aaTunnelWant = false;
                aaTunnelDist = -1L;
                if (!applyTunnelPe00()) return;
                session.invalidateOutput();
                session.retryOutput();
            } else {
                cluster.updateTBTInfo(
                        TurnFrame.TBT_DISPLAY_IDLE, 0, 0f, 0f,
                        TurnFrame.DIST_ERR_UNKNOWN, 0, TurnFrame.SCALE_METER, 0, TurnFrame.BAR_ERR_INVALID);
                writeDebugLog("OURS updateTBTInfo " + TurnFrame.TBT_DISPLAY_IDLE + " 0 0.0 0.0 "
                        + TurnFrame.DIST_ERR_UNKNOWN + " 0 " + TurnFrame.SCALE_METER + " 0 " + TurnFrame.BAR_ERR_INVALID);
                if (!sendHudDistance2C(-1L)) return;
                if (!mediaOsdActive) {
                    cluster.updateTPTurnListNew(TurnFrame.clear());
                    cluster.updateTPCrossroadName(crossroadName(""));
                    lastCrossroadSent = "";
                }
                cpStockLabel = "";
                aaStockLabel = "";
                cpStockIcon = aaStockIcon = ClusterIcon.NONE;
                cluster.updateLaneInfo(LaneFrame.clear());
                aaTunnelWant = false;
                aaTunnelDist = -1L;
                if (!applyTunnelPe00()) return;
                notifyNaviPhoneGuiding(false);
            }
            aaClearPending = false;
        } catch (Throwable e) { outputError(e); }
    }

    private void renderAaTbt(final int icon, final int secondIcon, final long dist, final String road) {
        renderAaTbtWithTunnel(icon, secondIcon, dist, road, false);
    }

    /** Legacy GPM turn updates carry no lane-clear instruction. */
    private void renderAaTbtWithTunnel(final int icon, final int secondIcon, final long dist, final String road, final boolean tunnel) {
        renderAaTbtWithTunnel(icon, secondIcon, dist, road, tunnel, null);
    }

    private void renderAaTbtWithTunnel(final int icon, final int secondIcon, final long dist, final String road, final boolean tunnel, final Maneuver maneuver) {
        io.post(new Runnable() {
            public void run() {
                if (dist < 0 || icon <= 0) {
                    aaClearPending |= isAaGuidanceActive();
                    resetAaState();
                    flushAaClear();
                    return;
                }
                aaPhoneSeenMs = now();
                if (!refreshOwnership()) return;
                if (session != null && session.hasPhoneRoute()) return;
                if (!aaRoute.update(icon, secondIcon, dist, road, tunnel, maneuver, now())) return;
                aaClearPending = false;
                session.setOutputAllowed(false);
                writeAaRoute();
            }
        });
    }

    private final BroadcastReceiver aaReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if ("kr.gen5w.action.AA_TBT".equals(action)
                    || "com.google.android.apps.auto.navigation.TBT".equals(action)) {
                boolean clear = intent.getBooleanExtra("clear", false);
                long dist = -1L;
                android.os.Bundle extras = intent.getExtras();
                Object rawDist = extras != null ? extras.get("distance") : null;
                if (rawDist instanceof Number) dist = ((Number) rawDist).longValue();
                else dist = intent.getLongExtra("distance", intent.getIntExtra("dist", -1));
                int icon = intent.getIntExtra("icon", 0);
                int second = intent.getIntExtra("second_icon", 0);
                String road = intent.getStringExtra("road");
                String desc = intent.getStringExtra("desc");
                int type = intent.getIntExtra("type", 3);
                int drivingSide = intent.getIntExtra("driving_side", Maneuver.UNKNOWN_DRIVING_SIDE);
                int junctionType = intent.getIntExtra("junction_type", -1);
                int exitAngle = intent.getIntExtra("exit_angle", Maneuver.UNKNOWN_ANGLE);
                DriveLog.core(32, type, icon, second, dist,
                        road == null ? 0 : 1, desc == null ? 0 : 1);
                writeDebugLog("AA_IN: type=" + type + " icon=0x" + Integer.toHexString(icon) + " dist=" + dist
                        + " road=\"" + road + "\" desc=\"" + desc + "\"");
                if (clear || dist < 0) {
                    nextIoTag.set(Integer.valueOf(IO_TAG_AA_TBT));
                    try { renderAaTbt(0, 0, -1, null); }
                    finally { nextIoTag.remove(); }
                    return;
                }
                Maneuver m = new Maneuver();
                m.type = type; m.drivingSide = drivingSide; m.junctionType = junctionType;
                m.exitAngle = exitAngle; m.afterRoad = road; m.desc = desc; m.appSource = "AndroidAuto";
                if (icon <= 0) {
                    icon = ClusterIcon.of(m);
                } else {
                    icon = ClusterIcon.refineManeuver(icon, road, desc);
                }
                // The next icon has no road metadata here; preserve it as received.
                int laneCount = intent.getIntExtra("lane_count", 0);
                nextIoTag.set(Integer.valueOf(IO_TAG_AA_TBT));
                try { renderAaTbtWithTunnel(icon, second, dist, road, ClusterIcon.tunnelAhead(icon, road, desc), m); }
                finally { nextIoTag.remove(); }

                if (laneCount > 0) {
                    int[] dirs = intent.getIntArrayExtra("lane_dirs");
                    boolean[] rec = intent.getBooleanArrayExtra("lane_rec");
                    byte[] laneFrame = LaneFrame.encodeSimple(laneCount, dirs, rec, icon);
                    nextIoTag.set(Integer.valueOf(IO_TAG_AA_LANE));
                    try { renderAaLane(laneFrame); }
                    finally { nextIoTag.remove(); }
                }
            } else if ("kr.gen5w.action.AA_LANE".equals(action)) {
                byte[] raw = intent.getByteArrayExtra("lane_raw");
                if (raw != null) {
                    nextIoTag.set(Integer.valueOf(IO_TAG_AA_LANE));
                    try { renderAaLane(raw); }
                    finally { nextIoTag.remove(); }
                } else {
                    int laneCount = intent.getIntExtra("lane_count", 0);
                    int[] dirs = intent.getIntArrayExtra("lane_dirs");
                    boolean[] rec = intent.getBooleanArrayExtra("lane_rec");
                    renderAaLaneSimple(laneCount, dirs, rec);
                }
            }
        }
    };

    private final Object aaSocketLock = new Object();
    private volatile LocalServerSocket aaServer;
    private volatile LocalSocket aaClient;
    private Thread aaThread;

    private void stopAaSocketServer() {
        synchronized (aaSocketLock) {
            if (aaClient != null) StockOwner.closeAccepted(aaClient);
            if (aaServer != null) try { aaServer.close(); } catch (java.io.IOException ignored) { }
            aaClient = null;
            aaServer = null;
        }
        if (aaThread != null) aaThread.interrupt();
    }

    private void startAaSocketServer() {
        aaThread = new Thread(new Runnable() {
            public void run() {
                while (!stopping) {
                    LocalServerSocket server = null;
                    try {
                        server = new LocalServerSocket("gen5wkr.aa.tbt");
                        synchronized (aaSocketLock) {
                            if (stopping) return;
                            aaServer = server;
                        }
                        Log.i(TAG, "AA input listener ready");
                        while (!stopping) {
                            LocalSocket client = server.accept();
                            synchronized (aaSocketLock) {
                                if (stopping) {
                                    StockOwner.closeAccepted(client);
                                    break;
                                }
                                aaClient = client;
                            }
                            try { handleAaClient(client); }
                            finally {
                                synchronized (aaSocketLock) {
                                    if (aaClient == client) aaClient = null;
                                }
                            }
                        }
                    } catch (java.io.IOException e) {
                        if (!stopping) Log.w(TAG, "AA input listener unavailable; retry scheduled");
                    } catch (RuntimeException e) {
                        if (!stopping) Log.w(TAG, "AA input listener failed; retry scheduled");
                    } finally {
                        if (server != null) try { server.close(); } catch (java.io.IOException ignored) { }
                        synchronized (aaSocketLock) {
                            if (aaServer == server) aaServer = null;
                        }
                    }
                    if (stopping) return;
                    try { Thread.sleep(RETRY_MS); }
                    catch (InterruptedException e) { return; }
                }
            }
        }, "gen5w-aa-tbt");
        aaThread.start();
    }

    /** io thread: never render distance from an older maneuver or retain reroute arrows. */
    private void acceptModernAa(kr.gen5w.hud.AaNavigationParser.Event event) {
        if (event.clearsGuidance()) aaPhoneSeenMs = -1L;
        else if (!event.steps.isEmpty() || event.distanceMeters >= 0) aaPhoneSeenMs = now();
        if (!refreshOwnership() || (session != null && session.hasPhoneRoute())) {
            aaModern.reset();
            aaStockNear = false;
            aaNearManeuverKey = null;
            aaFrameLatch.reset();
            return;
        }
        kr.gen5w.hud.AaNavigationState.Snapshot next = aaModern.accept(event);
        kr.gen5w.diag.DebugTrace.event("aa.wire", event.messageId, event.steps.size(), event.distanceMeters);
        for (int si = 0; si < event.steps.size(); si++) {
            kr.gen5w.hud.AaNavigationParser.Step st = event.steps.get(si);
            writeDebugLog("AA_STEP: " + si + " aaType=" + st.aaType + " -> icon=0x" + Integer.toHexString(st.icon())
                    + " road=\"" + st.maneuver.afterRoad + "\" desc=\"" + st.maneuver.desc + "\"");
        }
        if (next == null) return;
        if (next.clear) {
            aaClearPending |= isAaGuidanceActive();
            aaRoute.clear(); // keep pending modern step/distance state; reset only the displayed cache
            aaStockNear = false;
            aaNearManeuverKey = null;
            aaFrameLatch.reset();
            aaNearGuideDist = 0L;
            aaPhoneLaneAtMs = -1L;
            aaLanesFromPhone = false;
            lastMapMatchedLanes = null;
            flushAaClear();
            return;
        }
        if (!aaRoute.update(next.icon, next.secondIcon, next.distanceMeters, next.road, next.tunnel, next.maneuver, now())) return;
        aaClearPending = false;
        session.setOutputAllowed(false);
        byte[] aaLanes = next.lanes();
        boolean hasPhoneLanes = aaLanes != null && !java.util.Arrays.equals(aaLanes, LaneFrame.clear());
        boolean clearedPhoneLanes = false;
        if (hasPhoneLanes) {
            aaPhoneLaneAtMs = now();
            aaLanesFromPhone = true;
            aaRoute.updateLanes(aaLanes, aaPhoneLaneAtMs);
        } else if (aaLanesFromPhone) {
            aaPhoneLaneAtMs = -1L;
            aaLanesFromPhone = false;
            aaRoute.updateLanes(LaneFrame.clear(), now());
            clearedPhoneLanes = true;
        }
        writeAaRoute();
        if (hasPhoneLanes) {
            writeAaLanes(aaLanes);
        } else if (clearedPhoneLanes
                && (aaRoute.lanes() == null || java.util.Arrays.equals(aaRoute.lanes(), LaneFrame.clear()))) {
            writeAaLanes(LaneFrame.clear());
        }
    }

    private void handleAaClient(LocalSocket client) {
        if (client == null) return;
        try {
            client.setSoTimeout(AA_SOCKET_TIMEOUT_MS);
            Credentials creds = client.getPeerCredentials();
            int uid = creds != null ? creds.getUid() : -1;
            java.io.PushbackInputStream input = new java.io.PushbackInputStream(client.getInputStream(), 4);
            byte[] prefix = new byte[4];
            int received = 0;
            while (received < 4) {
                int count = input.read(prefix, received, 4-received);
                if (count < 0) break;
                received += count;
            }
            input.unread(prefix, 0, received);
            boolean trusted = uid == 0 || uid == 1000 || uid == Process.myUid();
            if (received == 4 && prefix[0]=='G' && prefix[1]=='A' && prefix[2]=='N' && prefix[3]=='1') {
                if (!trusted) return;
                kr.gen5w.hud.AaWireFrame frame = kr.gen5w.hud.AaWireFrame.read(input);
                final kr.gen5w.hud.AaNavigationParser.Event event;
                try { event = kr.gen5w.hud.AaNavigationParser.parse(frame.type, frame.payload); }
                catch (IllegalArgumentException malformed) {
                    kr.gen5w.diag.DebugTrace.event("aa.wire.invalid", frame.type, frame.payload.length);
                    return;
                }
                io.post(new IoJob("aaModern", true) { public void run() { acceptModernAa(event); } });
                return;
            }
            if (received == 4 && prefix[0]=='C' && prefix[1]=='P' && prefix[2]=='L' && prefix[3]=='1') {
                if (!trusted) return;
                java.io.DataInputStream din = new java.io.DataInputStream(input);
                din.readInt(); // consume "CPL1"
                int msgLen = din.readInt();
                if (msgLen < 6 || msgLen > 4096) return;
                byte[] payload = new byte[msgLen];
                din.readFully(payload);
                final List<Item> fields = kr.gen5w.hud.Iap2WireLaneParser.parse(payload);
                if (fields == null) return;
                final long ticket = epoch.ticket();
                if (ticket < 0) return;
                nextIoTag.set(Integer.valueOf(IO_TAG_CP_LANES));
                try { deliverCarPlayFields(ticket, GuidanceParser.LANES, fields); }
                finally { nextIoTag.remove(); }
                return;
            }
            if (received == 4 && prefix[0]=='S' && prefix[1]=='R' && prefix[2]=='D' && prefix[3]=='1') {
                if (!trusted && uid != stockLaneUid) return;
                java.io.DataInputStream din = new java.io.DataInputStream(input);
                din.readInt(); // consume "SRD1"
                StockRoad at = StockRoad.read(din, din.readInt());
                StockRoad last = stockRoad;
                if (at != null && at.captureMs <= now() && (last == null || at.captureMs >= last.captureMs)) stockRoad = at;
                return;
            }
            if (received == 4 && prefix[0]=='S' && prefix[1]=='L' && prefix[2]=='N' && prefix[3]=='1') {
                if (!trusted && uid != stockLaneUid) return;
                java.io.DataInputStream din = new java.io.DataInputStream(input);
                din.readInt(); // consume "SLN1"
                int msgLen = din.readInt();
                if (msgLen != StockIdleLaneMerger.FRAME_LEN && msgLen != 89) return;
                final long captureMs;
                if (msgLen == 89) {
                    captureMs = din.readLong();
                    if (captureMs < 0L) return;
                } else {
                    captureMs = -1L;
                }
                final byte[] frame = new byte[StockIdleLaneMerger.FRAME_LEN];
                din.readFully(frame);
                if (STOCK_IDLE_LANE_SHADOW) {
                    io.post(new IoJob("sln1", false) { public void run() { logStockIdleLane(frame); } });
                    return;
                }
                if (!StockIdleLaneMerger.isValidStockIdleFrame(frame)) return;
                io.post(new IoJob("sln1", false) {
                    public void run() {
                        if (!stockIdleLaneEnabled) return;
                        long t = captureMs >= 0L ? captureMs : now();
                        if ((frame[1] & 0xff) == 0) {
                            lastStockIdleLane = null;
                            lastStockIdleLaneMs = -1L;
                        } else {
                            lastStockIdleLane = frame;
                            lastStockIdleLaneMs = t;
                        }
                        if (session != null && session.hasPhoneRoute()) {
                            session.onStockIdleLane(frame, t);
                        } else if (isAaGuidanceActive() && refreshOwnership()) {
                            int icon = TurnFrame.effectiveIcon(aaRoute.icon(), aaRoute.distance());
                            updateAaLaneOutput(icon, aaRoute.maneuver(), now(), aaStockIcon);
                        }
                    }
                });
                return;
            }
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(input, "UTF-8"), 1024);
            String line;
            String road = null, desc = null;
            long dist = -1;
            int type = 3, icon = 0, second = 0;
            int drivingSide = Maneuver.UNKNOWN_DRIVING_SIDE, junctionType = -1;
            int exitAngle = Maneuver.UNKNOWN_ANGLE;
            boolean clear = false;
            String mediaTrack = null, mediaArtist = null;
            int laneCount = 0;
            int[] laneDirs = null;
            boolean[] laneRec = null;
            int linesRead = 0;
            while (linesRead < AA_SOCKET_MAX_LINES && (line = reader.readLine()) != null) {
                linesRead++;
                line = line.trim();
                if (line.isEmpty()) break;
                if (line.startsWith("ROAD:")) road = line.substring(5).trim();
                else if (line.startsWith("DESC:")) desc = line.substring(5).trim();
                else if (line.startsWith("DIST:")) try { dist = Long.parseLong(line.substring(5).trim()); } catch (Exception ignored) {}
                else if (line.startsWith("TYPE:")) try { type = Integer.parseInt(line.substring(5).trim()); } catch (Exception ignored) {}
                else if (line.startsWith("DRIVING_SIDE:")) try { drivingSide = Integer.parseInt(line.substring(13).trim()); } catch (Exception ignored) {}
                else if (line.startsWith("JUNCTION_TYPE:")) try { junctionType = Integer.parseInt(line.substring(14).trim()); } catch (Exception ignored) {}
                else if (line.startsWith("EXIT_ANGLE:")) try { exitAngle = Integer.parseInt(line.substring(11).trim()); } catch (Exception ignored) {}
                else if (line.startsWith("ICON:")) try { icon = Integer.decode(line.substring(5).trim()); } catch (Exception ignored) {}
                else if (line.startsWith("2ND:")) try { second = Integer.decode(line.substring(4).trim()); } catch (Exception ignored) {}
                else if (line.startsWith("TRACK:")) mediaTrack = line.substring(6).trim();
                else if (line.startsWith("ARTIST:")) mediaArtist = line.substring(7).trim();
                else if (line.startsWith("LANE:")) {
                    try {
                        String[] parts = line.substring(5).trim().split(":");
                        laneCount = Integer.parseInt(parts[0]);
                        if (parts.length > 1) {
                            String[] lTokens = parts[1].split("\\|");
                            laneDirs = new int[lTokens.length];
                            laneRec = new boolean[lTokens.length];
                            for (int i = 0; i < lTokens.length; i++) {
                                String tok = lTokens[i];
                                if (tok.contains("#")) {
                                    String[] sub = tok.split("#");
                                    laneDirs[i] = Integer.parseInt(sub[0]);
                                    laneRec[i] = true;
                                } else {
                                    laneDirs[i] = Integer.parseInt(tok);
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                }
                else if (line.equalsIgnoreCase("CLEAR")) clear = true;
            }
            if (mediaTrack != null) {
                renderMediaOsd(mediaTrack, mediaArtist);
            }
            DriveLog.core(32, type, icon, second, dist,
                    road == null ? 0 : 1, desc == null ? 0 : 1);
            writeDebugLog("AA_IN: type=" + type + " icon=0x" + Integer.toHexString(icon) + " dist=" + dist
                    + " road=\"" + road + "\" desc=\"" + desc + "\"");
            if (!clear && dist >= 0) {
                if (icon <= 0) {
                    Maneuver m = new Maneuver();
                    m.type = type; m.drivingSide = drivingSide; m.junctionType = junctionType;
                    m.exitAngle = exitAngle; m.afterRoad = road; m.desc = desc; m.appSource = "AndroidAuto";
                    icon = ClusterIcon.of(m);
                } else {
                    icon = ClusterIcon.refineManeuver(icon, road, desc);
                }
            }
            if (laneCount > 0) {
                byte[] lf = LaneFrame.encodeSimple(laneCount, laneDirs, laneRec, icon > 0 ? icon : aaRoute.icon());
                nextIoTag.set(Integer.valueOf(IO_TAG_AA_LANE));
                try { renderAaLane(lf); }
                finally { nextIoTag.remove(); }
            }
            Maneuver parsed = new Maneuver();
            parsed.type = type; parsed.drivingSide = drivingSide; parsed.junctionType = junctionType;
            parsed.exitAngle = exitAngle; parsed.afterRoad = road; parsed.desc = desc; parsed.appSource = "AndroidAuto";
            if (clear || dist < 0) {
                if (mediaTrack == null) {
                    nextIoTag.set(Integer.valueOf(IO_TAG_AA_TBT));
                    try { renderAaTbt(0, 0, -1, null); }
                    finally { nextIoTag.remove(); }
                }
            } else {
                // The next icon has no road metadata here; preserve it as received.
                nextIoTag.set(Integer.valueOf(IO_TAG_AA_TBT));
                try { renderAaTbtWithTunnel(icon, second, dist, road, ClusterIcon.tunnelAhead(icon, road, desc), parsed); }
                finally { nextIoTag.remove(); }
            }
        } catch (Throwable e) {
            kr.gen5w.diag.SafeDiagnostic.failure("core.aa.receive",e);
        } finally {
            StockOwner.closeAccepted(client);
        }
    }

    private void deliverCarPlayFields(final long ticket, final int what, final List<Item> fields) {
        io.post(new Runnable() {
            public void run() {
                if (!epoch.isCurrent(ticket)) {
                    Log.w("Gen5wNavi", "NOTIFY_STALE: what=" + what + " ticket=" + ticket);
                    return;
                }
                logNaviDebug(what, fields);
                boolean allowedBefore = refreshOwnership();
                if (outputEpoch != ticket) { session.disconnect(); outputEpoch = ticket; }
                session.message(what, fields);
                // The first maneuver over a still-set stock route: take the HUD now, not at the next message.
                if (!allowedBefore && session.hasPhoneRoute() && refreshOwnership()) session.retryOutput();
                // A RouteSet status or a lane-clear is not proof that the
                // phone replayed its pre-existing route. Confirm only after
                // the current maneuver is parsed and selected by the session.
                if (session.hasActiveGuidance()) guidanceRequest.confirmData(ticket);
                session.recordActivity(now());
                kr.gen5w.diag.DebugTrace.event("route.parsed", what, ticket, fields.size(), session.hasPhoneRoute() ? 1 : 0);
                if (session.hasPhoneRoute()) yieldAaToCarPlay();
            }
        });
    }
}
