package kr.gen5w.wireless;

import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Requests and observes V039 OEM PhoneProjection; it owns no CarPlay transport. */
public final class WirelessBridge implements StockProjectionSession.Port, V039RelayCoordinator.Events {
    static final String TAG = "Gen5wWireless";
    static final long SCAN_INTERVAL_MS = 15000L;
    static final UUID APPLE_CAFF = UUID.fromString("00000000-deca-fade-deca-deafdecacaff");
    static final UUID APPLE_CAFE = UUID.fromString("00000000-deca-fade-deca-deafdecacafe");
    /** Android Auto wireless RFCOMM service (stock HKMC_GPM connects to it). */
    static final UUID AA_WIRELESS = UUID.fromString("4de17a00-52cb-11e6-bdf4-0800200c9a66");
    final Context context;
    final Handler main;
    final BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
    final StockProjectionSession session = new StockProjectionSession(this);
    final SdpRefresh sdpRefresh = new SdpRefresh();
    final V039RelayCoordinator relay;
    final Set<String> unpaired = new LinkedHashSet<String>();
    final Set<String> linked = new LinkedHashSet<String>();
    final Set<String> sdpDeferredMusic = new LinkedHashSet<String>();
    final Map<String, Long> falseConnectionSince = new LinkedHashMap<String, Long>();
    final Map<String, Boolean> appleCarPlay = new LinkedHashMap<String, Boolean>();
    /** Phones whose SDP record lists the Android Auto wireless service. */
    final Set<String> aaWireless = new LinkedHashSet<String>();
    /** Bluetooth Device ID vendor per connected phone (76 = Apple, 117 = Samsung). */
    final Map<String, Integer> btVendor = new LinkedHashMap<String, Integer>();
    /** Connected phones, kept to read the vendor again: on the car (12/19 13:06) the Device ID
     * record that carries it arrived after ACL/HFP/A2DP, so every connected() read 0. */
    final Map<String, BluetoothDevice> linkedDevice = new LinkedHashMap<String, BluetoothDevice>();
    static final long VENDOR_RECHECK_MS = 2000L;
    private long vendorCheckedAt = -VENDOR_RECHECK_MS;
    /** Wireless AA needs the AP before stock GPM talks to the phone; none of the working
     * references (stock GPM, korea-projection, WirelessAndroidAutoDongle) waits for the
     * phone's SDP record, and the Galaxy S23 never answered ours (car log 2026-12-19). */
    static final long AA_JOIN_TIMEOUT_MS = 120000L;
    private long aaApReadyAt = -1L;
    private boolean aaJoined;
    private String aaGaveUpFor;
    /** The phone whose AA access point was last held back for a live CarPlay session (logged once per phone). */
    private String aaSkippedFor;
    private String aaSppResentFor;
    static final String AP_STATIONS = "android.net.wifi.WIFI_AP_STATION_CONNECTED_CHANGED_ACTION";
    /** Stock PP WirelessAlertDialogActivity.putInitConnect: answer to the AA first-use popup. */
    static final String AA_FIRST_CONNECTED = "com.android.app.PhoneProjection.AA_FIRST_CONNECTED";
    static final long AA_PHONE_POLL_MS = 5000L;
    // The phone keeps the car's AA RFCOMM link about 38 s while stock waits for our AP
    // (car 12/20 16:36:05-43), so the first check after the AP is up must come early.
    static final long AA_CONNECT_KICK_FIRST_MS = 5000L;
    static final long AA_CONNECT_KICK_EVERY_MS = 10000L;
    static final int AA_CONNECT_KICK_TRIES = 12;
    /** Identifies the wireless AA phone on the hotspot (stock GPM accepts it on port 40515). */
    final kr.gen5w.net.ApPresence aaPresence = new kr.gen5w.net.ApPresence();
    private String aaConnectSentFor;
    private long aaPhonePolledAt = Long.MIN_VALUE;
    private boolean aaPhoneCheckPending;
    private long aaKickGeneration;
    final ExecutorService oemCalls = Executors.newFixedThreadPool(2);
    volatile boolean cable;
    volatile boolean shuttingDown;
    volatile ProjectionWifiAccess.ApProgress apProgress = ProjectionWifiAccess.ApProgress.UNKNOWN;
    boolean eventsRegistered;
    boolean stopRegistered;
    boolean relayInspectPending;
    boolean relayEnabled;
    long relayCandidateGeneration = -1;
    long lastScanMs = -SCAN_INTERVAL_MS;

    final StockApGuard apGuard;

    WirelessBridge(Context context) {
        this(context, null);
    }

    /** guard == null selects the production guard in the host's files directory. */
    WirelessBridge(Context context, StockApGuard guard) {
        this.context = context;
        this.main = new Handler(Looper.getMainLooper());
        this.relay = new V039RelayCoordinator(context, main, this);
        if (guard == null) {
            java.io.File files = null;
            try { files = context.getFilesDir(); } catch (RuntimeException ignored) {}
            // A missing files directory or boot id makes every AP request fail closed.
            guard = new StockApGuard(files, StockApGuard.readBootId());
        }
        this.apGuard = guard;
    }

    void run() {
        registerAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        registerAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        registerAction("android.bluetooth.device.action.BOND_STATE_CHANGED");
        registerAction(BluetoothDevice.ACTION_UUID);
        registerAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        registerAction("android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED");
        registerAction("android.hardware.usb.action.CARPLAY_DEVICE_ATTACHED");
        registerAction("android.hardware.usb.action.CARPLAY_DEVICE_DETACHED");
        registerAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        registerAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        registerAction("android.hardware.usb.action.USB_STATE");
        registerAction("android.net.wifi.WIFI_AP_STATE_CHANGED");
        registerAction("com.hkmc.intent.action.SYSTEM_POWERON");
        registerAction(AP_STATIONS);
        registerAction(AA_FIRST_CONNECTED);
        // Only the patched stock DiPO (android.uid.system) sends these. The system
        // user passes every permission check; ordinary apps lack SHUTDOWN.
        registerAction("kr.gen5w.wireless.RELAY_HANDOVER_REQUESTED", RELAY_SENDER_PERMISSION);
        registerAction("kr.gen5w.wireless.RELAY_HANDOVER_CONNECTED", RELAY_SENDER_PERMISSION);
        registerAction("kr.gen5w.wireless.RELAY_HANDOVER_DISCONNECTED", RELAY_SENDER_PERMISSION);
        registerAction("kr.gen5w.wireless.RETRY_CARPLAY", RELAY_SENDER_PERMISSION);
        IntentFilter stop = new IntentFilter("kr.gen5w.wireless.STOP_BRIDGE");
        stop.addAction(Intent.ACTION_SHUTDOWN);
        try {
            context.registerReceiver(stopReceiver, stop, "android.permission.SHUTDOWN", main);
            stopRegistered = true;
        } catch (RuntimeException e) {
            log("path=stock event=receiver result=stop-unavailable");
        }
        refreshWired();
        scan();
        startedAt = now();
        main.post(tick);
        log("path=stock event=service result=started");
    }

    void enableRelay() {
        if (relayEnabled || shuttingDown) return;
        relayEnabled = true;
        relay.open();
        maintainRelay();
    }

    static final String RELAY_SENDER_PERMISSION = "android.permission.SHUTDOWN";

    void registerAction(String action) { registerAction(action, null); }

    void registerAction(String action, String senderPermission) {
        try {
            context.registerReceiver(events, new IntentFilter(action), senderPermission, main);
            eventsRegistered = true;
        } catch (RuntimeException e) {
            // One protected/unsupported action must not restart the whole bridge.
            log("path=stock event=receiver result=action-unavailable");
        }
    }

    final Runnable tick = new Runnable() {
        public void run() {
            if (shuttingDown) return;
            refreshWired();
            if (now() - lastScanMs >= SCAN_INTERVAL_MS) scan();
            session.environment(cable, false, now());
            session.tick(now());
            apGuard.observe(session.phase(), now());
            relay.tick();
            maintainRelay();
            if (relay.aaApActive() && kr.gen5w.net.ApPresence.due(now(), aaPhonePolledAt, AA_PHONE_POLL_MS)) checkAaPhone(0L);
            logAlive();
            main.postDelayed(this, 1000L);
        }
    };

    private final Runnable splitRetryTask = new Runnable() {
        public void run() {
            if (shuttingDown) return;
            relay.retryNow();
            scan();
            offerCandidate();
            session.tick(now());
            relay.tick();
            maintainRelay();
        }
    };

    final BroadcastReceiver stopReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) { shutdown(); }
    };

    final BroadcastReceiver events = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            String action = i.getAction();
            if ("android.net.wifi.WIFI_AP_STATE_CHANGED".equals(action)) {
                apProgress = ProjectionWifiAccess.classifyApState(i.getIntExtra("wifi_state", -1));
                event("wifi", apResult(apProgress));
                if (apProgress == ProjectionWifiAccess.ApProgress.READY) relay.apObservedReady();
            }
            BluetoothDevice device = (BluetoothDevice) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                connected(device);
            } else if ("android.bluetooth.device.action.BOND_STATE_CHANGED".equals(action)) {
                int bond = i.getIntExtra("android.bluetooth.device.extra.BOND_STATE", 10);
                if (device != null && bond == BluetoothDevice.BOND_BONDED) {
                    unpaired.remove(device.getAddress().toUpperCase(java.util.Locale.US));
                    connected(device);
                }
                else if (device != null && bond == 10) bondRemoved(device);
            } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                disconnected(device);
            } else if (BluetoothDevice.ACTION_UUID.equals(action)) {
                acceptFreshSdp(device);
            } else if (action != null && action.endsWith("profile.action.CONNECTION_STATE_CHANGED")) {
                int state = i.getIntExtra("android.bluetooth.profile.extra.STATE", -1);
                if (device != null && state == 2) connected(device);
            } else if ("android.hardware.usb.action.CARPLAY_DEVICE_ATTACHED".equals(action)) {
                refreshWired();
            } else if ("android.hardware.usb.action.CARPLAY_DEVICE_DETACHED".equals(action)) {
                refreshWired();
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action) ||
                    UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                UsbDevice usb = (UsbDevice) i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (usb != null && (usb.getVendorId() == 0x05ac || usb.getVendorId() == 0x18d1) &&
                        UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) cable = true;
                refreshWired();
            } else if ("android.hardware.usb.action.USB_STATE".equals(action)) {
                refreshWired();
            } else if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action) &&
                    i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) != BluetoothAdapter.STATE_ON) {
                linked.clear();
                sdpDeferredMusic.clear();
                falseConnectionSince.clear();
                sdpRefresh.clear();
                appleCarPlay.clear();
                aaWireless.clear();
                session.lost(null, now());
                relay.candidateLost();
                relay.stopAa("bluetooth-off");
                log("path=stock event=cancel reason=bluetooth-off");
            } else if ("com.hkmc.intent.action.SYSTEM_POWERON".equals(action)) {
                linked.clear();
                sdpDeferredMusic.clear();
                falseConnectionSince.clear();
                sdpRefresh.clear();
                appleCarPlay.clear();
                aaWireless.clear();
                session.lost(null, now());
                relay.candidateLost();
                relay.stopAa("system-power-on");
                log("path=stock event=reset reason=system-power-on");
            } else if ("kr.gen5w.wireless.RELAY_HANDOVER_REQUESTED".equals(action)) {
                log("path=relay event=dipo-handover result=requested");
                relay.handoverRequested();
            } else if ("kr.gen5w.wireless.RELAY_HANDOVER_CONNECTED".equals(action)) {
                log("path=relay event=dipo-handover result=connected");
                relay.handoverConnected();
            } else if ("kr.gen5w.wireless.RELAY_HANDOVER_DISCONNECTED".equals(action)) {
                log("path=relay event=dipo-handover result=disconnected");
                long sentAt = i.getLongExtra("sent_at", -1L);
                long sourceGeneration = i.getLongExtra("dipo_generation", -1L);
                log("path=relay event=handover-receive generation=" + relay.generation()
                        + " dipo-generation=" + sourceGeneration + " time=" + now() + " sent-at=" + sentAt
                        + " disconnect-delivery=received");
                DriveLog.bridge(41, relay.generation(), 1, sentAt, 2, sourceGeneration, 0);
                relay.handoverDisconnected(sentAt);
            } else if (AP_STATIONS.equals(action)) {
                int num = i.getIntExtra("station_num", -1);
                Map<String, String> list = stationList(i);
                if (num >= 0 || list != null) {
                    aaPresence.stations(list, num, now());
                    if (relay.aaApActive()) {
                        log("path=relay event=aa-stations num=" + num + " listed=" + (list == null ? -1 : list.size()));
                        checkAaPhone(0L);
                        checkAaPhone(kr.gen5w.net.ApPresence.CONFIRM_MS + 100L);
                    }
                }
            } else if (AA_FIRST_CONNECTED.equals(action)) {
                aaFirstConnected(i.getBooleanExtra("initPopupDone", false), i.getStringExtra("deviceAddress"));
            } else if ("kr.gen5w.wireless.RETRY_CARPLAY".equals(action)) {
                log("path=relay event=split-retry result=requested");
                relay.retryNow();
                scan();
                offerCandidate();
                main.removeCallbacks(splitRetryTask);
                main.postDelayed(splitRetryTask, 3000L);
            }
            refreshWired();
            session.environment(cable, false, now());
            if (isBluetoothOrResetAction(action)) scan();
            session.tick(now());
            relay.tick();
            maintainRelay();
        }
    };

    private static boolean isBluetoothOrResetAction(String action) {
        if (action == null) return false;
        return BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)
                || BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)
                || "android.bluetooth.device.action.BOND_STATE_CHANGED".equals(action)
                || BluetoothDevice.ACTION_UUID.equals(action)
                || BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)
                || action.endsWith("profile.action.CONNECTION_STATE_CHANGED")
                || "com.hkmc.intent.action.SYSTEM_POWERON".equals(action);
    }

    private static boolean containsIgnoreCase(Set<String> values, String target) {
        for (String value : values) if (target.equalsIgnoreCase(value)) return true;
        return false;
    }

    void scan() {
        lastScanMs = now();
        if (adapter == null || !adapter.isEnabled()) {
            for (String previous : linked) {
                sdpRefresh.reset(previous);
                appleCarPlay.remove(previous);
                aaWireless.remove(previous);
            }
            linked.clear();
            sdpDeferredMusic.clear();
            falseConnectionSince.clear();
            if (session.candidate() != null) session.lost(null, now());
            relay.stopAa("adapter-offline");
            return;
        }
        String hfp = null;
        try { hfp = (String) adapter.getClass().getMethod("getConnectedHfpAddr").invoke(adapter); }
        catch (Exception ignored) {}
        Set<BluetoothDevice> bondedDevices = adapter.getBondedDevices();
        List<BluetoothCandidateScan.Device> devices = new ArrayList<BluetoothCandidateScan.Device>();
        if (bondedDevices != null) {
            for (BluetoothDevice device : bondedDevices) {
                if (device == null || device.getBondState() != BluetoothDevice.BOND_BONDED
                        || unpaired.contains(device.getAddress().toUpperCase(java.util.Locale.US))) continue;
                final BluetoothDevice bonded = device;
                devices.add(new BluetoothCandidateScan.Device() {
                    public String address() { return bonded.getAddress(); }
                    public Boolean isConnected() {
                        try {
                            return (Boolean) bonded.getClass().getMethod("isConnected").invoke(bonded);
                        } catch (Exception ignored) {
                            return null;
                        }
                    }
                });
            }
        }
        Set<String> previouslyLinked = new LinkedHashSet<String>(linked);
        BluetoothCandidateScan.reconcile(linked, falseConnectionSince, devices, hfp, session, now());
        for (String previous : previouslyLinked) {
            if (!containsIgnoreCase(linked, previous)) {
                sdpRefresh.reset(previous);
                appleCarPlay.remove(previous);
                aaWireless.remove(previous);
                sdpDeferredMusic.remove(previous);
            }
        }
        if (bondedDevices != null) {
            for (BluetoothDevice device : bondedDevices) {
                if (device != null && linked.contains(device.getAddress())) requestFreshSdp(device);
            }
        }
    }

    void connected(BluetoothDevice device) {
        if (device == null || device.getBondState() != BluetoothDevice.BOND_BONDED
                || unpaired.contains(device.getAddress().toUpperCase(java.util.Locale.US))) return;
        DriveLog.bridge(2, 1, 0, 0, 0, 0, 0);
        String address = device.getAddress();
        boolean fresh = linked.add(address);
        linkedDevice.put(address, device);
        falseConnectionSince.remove(address.toUpperCase(java.util.Locale.US));
        noteVendor(address, device);
        if (fresh) log("path=stock event=acl result=connected vendor=" + btVendor.get(address));
        requestFreshSdp(device);
        offerCandidate();
    }

    void disconnected(BluetoothDevice device) {
        if (device == null) return;
        DriveLog.bridge(2, 0, 0, 0, 0, 0, 0);
        String address = device.getAddress();
        boolean relayCandidate = address.equals(session.candidate());
        BluetoothCandidateScan.disconnected(linked, falseConnectionSince, address, session, now());
        sdpRefresh.reset(address);
        sdpDeferredMusic.remove(address);
        appleCarPlay.remove(address);
        aaWireless.remove(address);
        btVendor.remove(address);
        linkedDevice.remove(address);
        if (address.equalsIgnoreCase(aaGaveUpFor)) aaGaveUpFor = null;
        if (relayCandidate && relay.aaApActive()) endAaSession(address, "bluetooth-disconnected");
        if (relayCandidate) relay.bluetoothLost();
        if (relayCandidate) relay.stopAa("bluetooth-disconnected");
    }

    /** Stock WPP wireless/service/d.java:30-46 handles BOND_NONE=10 as deletion.
     * Delete our address caches only; WPP's databases remain owned by stock. */
    void bondRemoved(BluetoothDevice device) {
        String address = device.getAddress();
        boolean current = address.equalsIgnoreCase(session.candidate()) || relay.hasCandidate(address);
        // Fence late ACL/SDP and stale bonded-device snapshots until a real BOND_BONDED event.
        unpaired.add(address.toUpperCase(java.util.Locale.US));
        Set<String> cachedAddresses = new LinkedHashSet<String>(linked);
        cachedAddresses.addAll(appleCarPlay.keySet());
        cachedAddresses.addAll(sdpDeferredMusic);
        cachedAddresses.add(address);
        for (String cached : cachedAddresses) if (address.equalsIgnoreCase(cached)) {
            linked.remove(cached);
            appleCarPlay.remove(cached);
            aaWireless.remove(cached);
            btVendor.remove(cached);
            linkedDevice.remove(cached);
            sdpDeferredMusic.remove(cached);
            sdpRefresh.reset(cached);
        }
        falseConnectionSince.remove(address.toUpperCase(java.util.Locale.US));
        if (current) {
            session.lost(null, now());
            relay.candidateLost(); // deletion must bypass bluetoothLost's Wi-Fi preservation exception.
            relay.stopAa("bond-removed");
            relayCandidateGeneration = session.generation();
        }
        log("path=relay event=bond-none generation=" + relay.generation() + " time=" + now() + " result=deleted");
    }

    static Integer vendorOf(BluetoothDevice device) {
        if (device == null) return null;
        try {
            Object vendor = BluetoothDevice.class.getMethod("getVendor").invoke(device);
            return vendor instanceof Integer ? (Integer) vendor : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Seconds after start at which the bridge state is written once each. At boot the drive
     * log reader starts about 24 s after the bridge and catches up on a burst of stock lines;
     * every boot-time start in 12/19-12/20 is missing its "service started" line, so a boot
     * test needs a later line that shows whether the bridge was up and what it held. */
    static final long[] ALIVE_AT_MS = {30000L, 60000L, 90000L};
    private long startedAt = -1L;
    private int aliveLogged;

    private void logAlive() {
        if (startedAt < 0 || aliveLogged >= ALIVE_AT_MS.length || now() - startedAt < ALIVE_AT_MS[aliveLogged]) return;
        aliveLogged++;
        String candidate = session.candidate();
        log("path=stock event=service result=alive after=" + (now() - startedAt)
                + " relay=" + relayEnabled + " linked=" + linked.size()
                + " candidate=" + (candidate != null)
                + " vendor=" + (candidate == null ? "-" : String.valueOf(btVendor.get(candidate)))
                + " profile=" + session.observedProfileType()
                + " aa-ap=" + (relay.aaApActive() ? "on" : relay.aaApPending() ? "pending" : "off"));
    }

    private boolean repairHintShown;
    static final String REPAIR_HINT = "\uBB34\uC120 Android Auto\uAC00 \uC5F0\uACB0\uB418\uC9C0 \uC54A\uC558\uC2B5\uB2C8\uB2E4. "
            + "\uCC98\uC74C \uD55C \uBC88\uC740 \uCC28\uC640 \uD3F0 \uC591\uCABD\uC5D0\uC11C \uBE14\uB8E8\uD22C\uC2A4 \uB4F1\uB85D\uC744 \uC9C0\uC6B0\uACE0 "
            + "\uB2E4\uC2DC \uB4F1\uB85D\uD574 \uC8FC\uC138\uC694(\uC544\uC774\uD3F0 \uBE14\uB8E8\uD22C\uC2A4\uB294 \uC7A0\uC2DC \uB044\uAE30).";

    /** The phone never entered the car's AA Bluetooth channel within the join window.
     * korea-projection's remedy: delete and re-pair once on both sides. Once per boot. */
    private void repairHint() {
        if (repairHintShown) return;
        repairHintShown = true;
        log("path=relay event=aa-hint result=re-pair");
        try {
            Class<?> toast = Class.forName("android.widget.Toast");
            Object t = toast.getMethod("makeText", Context.class, CharSequence.class, int.class)
                    .invoke(null, context, REPAIR_HINT, Integer.valueOf(1));
            toast.getMethod("show").invoke(t);
        } catch (Throwable ignored) { }
    }

    private void noteVendor(String address, BluetoothDevice device) {
        Integer vendor = vendorOf(device);
        if (address == null || vendor == null || vendor.intValue() <= 0) return;
        Integer old = btVendor.put(address, vendor);
        if (!vendor.equals(old)) log("path=stock event=vendor result=" + vendor);
    }

    /** A known Bluetooth vendor that is not Apple: the stock GPM test (getVendor() != 76). */
    boolean nonAppleVendor(String address) {
        Integer vendor = address == null ? null : btVendor.get(address);
        return vendor != null && vendor.intValue() > 0 && vendor.intValue() != 76;
    }

    static boolean isAppleVendor(BluetoothDevice device) {
        if (device == null) return false;
        try {
            Object vendor = BluetoothDevice.class.getMethod("getVendor").invoke(device);
            return Integer.valueOf(76).equals(vendor);
        } catch (Throwable ignored) {
            return false;
        }
    }

    boolean isBluetoothMusicActive() {
        try {
            Object am = context.getSystemService("audio");
            if (am == null) return false;
            Object active = am.getClass().getMethod("isMusicActive").invoke(am);
            return Boolean.TRUE.equals(active);
        } catch (Exception ignored) {
            return false;
        }
    }

    void requestFreshSdp(BluetoothDevice device) {
        if (device == null) return;
        String address = device.getAddress();
        long time = now();
        ParcelUuid[] cached = null;
        try { cached = device.getUuids(); }
        catch (RuntimeException ignored) { }
        noteAaWireless(address, cached);
        if (cached != null) {
            for (ParcelUuid value : cached) {
                UUID uuid = value == null ? null : value.getUuid();
                if (APPLE_CAFF.equals(uuid) || APPLE_CAFE.equals(uuid)) {
                    appleCarPlay.put(address, Boolean.TRUE);
                    sdpRefresh.complete(address, time, true);
                    sdpDeferredMusic.remove(address);
                    return;
                }
            }
        }
        if (isAppleVendor(device)) {
            appleCarPlay.put(address, Boolean.TRUE);
            sdpRefresh.complete(address, time, true);
            sdpDeferredMusic.remove(address);
            return;
        }
        if (!sdpRefresh.canBegin(address, time)) return;
        if (isBluetoothMusicActive()) {
            if (sdpDeferredMusic.add(address)) {
                log("path=stock event=sdp result=deferred-music-active");
            }
            return;
        }
        sdpDeferredMusic.remove(address);
        if (!sdpRefresh.begin(address, time)) return;
        boolean requested = false;
        try { requested = device.fetchUuidsWithSdp(); }
        catch (RuntimeException ignored) { }
        if (!requested) {
            sdpRefresh.rejected(address, time);
            log("path=stock event=sdp result=rejected");
        } else {
            log("path=stock event=sdp result=requested");
        }
    }

    void acceptFreshSdp(BluetoothDevice device) {
        if (device == null || !linked.contains(device.getAddress())) return;
        boolean apple = isAppleVendor(device);
        ParcelUuid[] values;
        try { values = device.getUuids(); }
        catch (RuntimeException e) { values = null; }
        boolean hasUuids = values != null && values.length > 0;
        if (!apple && hasUuids) for (ParcelUuid value : values) {
            UUID uuid = value == null ? null : value.getUuid();
            if (APPLE_CAFF.equals(uuid) || APPLE_CAFE.equals(uuid)) { apple = true; break; }
        }
        noteAaWireless(device.getAddress(), values);
        noteVendor(device.getAddress(), device);
        sdpRefresh.complete(device.getAddress(), now(), apple || hasUuids);
        if (apple || hasUuids) appleCarPlay.put(device.getAddress(), Boolean.valueOf(apple));
        maintainRelay();
    }

    private void noteAaWireless(String address, ParcelUuid[] values) {
        if (address == null || values == null) return;
        for (ParcelUuid value : values) {
            if (value != null && AA_WIRELESS.equals(value.getUuid())) {
                if (aaWireless.add(address)) log("path=stock event=sdp result=aa-wireless");
                return;
            }
        }
    }

    /** Android phone with no stock wireless profile (Korean V039 never registers one:
     * getPPWLDInfo "Not Exist device info"): a known non-Apple vendor or the AA wireless
     * service in its SDP record. Not again after its AP went unused (until it reconnects). */
    private boolean unregisteredAaPhone(String address, int profileType) {
        return profileType == 0 && address != null
                && (aaWireless.contains(address) || nonAppleVendor(address))
                && !Boolean.TRUE.equals(appleCarPlay.get(address))
                && !address.equalsIgnoreCase(aaGaveUpFor);
    }

    void offerCandidate() {
        if (session.candidate() != null || linked.isEmpty()) return;
        for (String address : linked) {
            session.candidate(address, now());
            break;
        }
    }

    void refreshWired() {
        boolean present = false;
        try {
            UsbManager usb = (UsbManager) context.getSystemService(Context.USB_SERVICE);
            if (usb != null) for (UsbDevice device : usb.getDeviceList().values()) {
                if (device != null && (device.getVendorId() == 0x05ac || device.getVendorId() == 0x18d1)) {
                    present = true;
                    break;
                }
            }
        } catch (RuntimeException ignored) {}
        try {
            Method get = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            present |= wiredConfiguration((String) get.invoke(null, "sys.usb.config"));
            present |= wiredConfiguration((String) get.invoke(null, "sys.usb.state"));
        } catch (Exception ignored) {}
        cable = present;
        if (present) {
            relay.stopAa("wired");
            relay.cancel(BtRelaySession.CancelReason.WIRED);
        }
    }

    private void maintainRelay() {
        if (!relayEnabled || shuttingDown) return;
        if (relayCandidateGeneration != session.generation()) {
            relay.bluetoothLost();
            relayCandidateGeneration = session.generation();
        }
        String address = session.candidate();
        if (address == null) return;
        if (!btVendor.containsKey(address) && now() - vendorCheckedAt >= VENDOR_RECHECK_MS) {
            vendorCheckedAt = now();
            noteVendor(address, linkedDevice.get(address));
        }
        // Same rule as the bootstrap skip, for an SDP answer that came after the bootstrap.
        if (relay.adapterReady() && Boolean.TRUE.equals(appleCarPlay.get(address)) && !cable)
            session.relayTakeover(address);
        boolean eligible = relayEligible(address);
        String why = eligible ? "eligible" : relayBlockReason(address);
        if (!why.equals(lastRelayGate)) { lastRelayGate = why; log("path=relay event=gate result=" + why); }
        if (eligible || relay.active() || androidAutoCandidate(address)) inspectRelayProjection(address);
        if (!relay.active()) return;
        // Credentials are read with the projection state, off this thread (see inspectRelayProjection).
        if (apProgress == ProjectionWifiAccess.ApProgress.READY) relay.apObservedReady();
    }

    /** An Android Auto row that is switched on but has auto-connection off. */
    static boolean aaAutoOffOnly(StockProjectionSession.Observation state) {
        return state != null && state.profileType == PhoneProjectionAccess.TYPE_ANDROID_AUTO
                && state.profileState == StockProjectionSession.ProfileState.AUTO_CONNECT_DISABLED;
    }

    private boolean androidAutoCandidate(String address) {
        return !cable && !shuttingDown && address != null && address.equals(session.candidate())
                && (session.observedProfileType() == PhoneProjectionAccess.TYPE_ANDROID_AUTO
                    || unregisteredAaPhone(address, session.observedProfileType()));
    }

    private String lastRelayGate = "";

    /** Why the relay may not start yet; logged only when it changes. */
    private String relayBlockReason(String address) {
        if (cable) return "wired";
        if (!address.equals(session.candidate())) return "candidate-changed";
        int type = session.observedProfileType();
        if (type != PhoneProjectionAccess.TYPE_CARPLAY && !(type == 0 && Boolean.TRUE.equals(appleCarPlay.get(address))))
            return "not-carplay profile=" + type + " apple=" + appleCarPlay.get(address);
        return "stock-phase-" + session.phase().name().toLowerCase();
    }

    private boolean relayEligible(String address) {
        StockProjectionSession.Phase phase = session.phase();
        boolean carPlay = session.observedProfileType() == PhoneProjectionAccess.TYPE_CARPLAY ||
                (session.observedProfileType() == 0 && Boolean.TRUE.equals(appleCarPlay.get(address)));
        return !cable && !shuttingDown && address != null && address.equals(session.candidate()) && carPlay &&
                (phase == StockProjectionSession.Phase.BLOCKED || phase == StockProjectionSession.Phase.FAILED);
    }

    private void inspectRelayProjection(final String address) {
        if (relayInspectPending || address == null) return;
        final long candidateGeneration = session.generation();
        final long relayGeneration = relay.generation();
        relayInspectPending = true;
        try {
            oemCalls.execute(new Runnable() { public void run() {
                StockProjectionSession.Observation read = null;
                try {
                    read = PhoneProjectionAccess.inspect(
                            new PhoneProjectionAccess.ServiceProvider() {
                                public Object get(String name) { return context.getSystemService(name); }
                            }, context, address);
                } catch (Throwable e) {
                    // Any failure still reaches the main thread below, which clears the
                    // pending flag; a null read never starts or cancels a relay.
                    log("path=relay event=inspect result=error type=" + e.getClass().getName() + " message=" + e.getMessage());
                }
                // getWifiApConfiguration waits for the Wi-Fi state machine thread, which is
                // busy for 1.5-2 s while the driver loads or unloads (car 2026-11-12: the
                // main thread, and the relay with it, stopped exactly that long). Read it here.
                final ProjectionWifiAccess.CredentialStatus credentials = inspectWifiCredentials();
                final StockProjectionSession.Observation state = read;
                main.post(new Runnable() { public void run() {
                    relayInspectPending = false;
                    if (shuttingDown || !session.current(candidateGeneration) ||
                            !address.equals(session.candidate()) || relay.generation() != relayGeneration) return;
                    if (cable) { relay.stopAa("wired"); relay.cancel(BtRelaySession.CancelReason.WIRED); return; }
                    refreshWired();
                    if (cable) return;
                    if (relay.active() && credentials == ProjectionWifiAccess.CredentialStatus.PRESENT) relay.credentialsReady();
                    // Once DiPO runs our wireless session, a state naming no (or an old) phone is ours.
                    if (StockProjectionSession.foreignOwner(state) && !relay.carPlayOwned()) {
                        relay.stopAa("foreign-owner");
                        relay.cancel(BtRelaySession.CancelReason.FOREIGN_OWNER);
                        return;
                    }
                    // The stock settings say this phone must not connect wirelessly
                    // (or not automatically): never start, and stop a running attempt.
                    // Android Auto: only the device OFF switch stops us. Stock itself goes on with
                    // AUTO_CONNECTION=false for the phone whose Bluetooth just connected (PP
                    // WirelessPhoneProjectionService.connectivityConnectPP, di() check) and a new AA
                    // row reads Auto=false while the first-use popup is up (car 12/20 16:33:35); our
                    // AP is only the precondition stock checks, so stock still makes the decision.
                    // A second phone that became the Bluetooth candidate is not the phone of a live CarPlay session.
                    final boolean ours = StockProjectionSession.concernsRelay(relay.carPlayOwned(), relay.hasCandidate(address));
                    if (StockProjectionSession.userDisabled(state) && !aaAutoOffOnly(state)) {
                        if (relay.active() && ours) relay.cancel(BtRelaySession.CancelReason.REQUESTED);
                        if (state != null && state.profileType == PhoneProjectionAccess.TYPE_ANDROID_AUTO)
                            relay.stopAa("stock-setting-disabled");
                        return;
                    }
                    // Any station is not proof: the paired iPhone rejoins the same saved SSID on
                    // its own (car 12/19 13:06:22). Only stock AA connecting counts as joined.
                    if (state != null && state.profileType == PhoneProjectionAccess.TYPE_ANDROID_AUTO
                            && (state.active || state.connecting)) aaJoined = true;
                    if (relay.aaApActive() && aaApReadyAt >= 0 && !aaJoined
                            && now() - aaApReadyAt >= AA_JOIN_TIMEOUT_MS
                            && state != null && !state.active && !state.connecting) {
                        aaGaveUpFor = address;
                        log("path=relay event=aa-ap result=unused waited=" + (now() - aaApReadyAt));
                        relay.stopAa("no-phone-joined");
                        repairHint();
                        return;
                    }
                    if (state != null && (state.profileType == PhoneProjectionAccess.TYPE_ANDROID_AUTO
                            || unregisteredAaPhone(address, state.profileType))
                            && !state.otherActive && (state.connecting || state.active || state.result == StockProjectionSession.Result.INVOKED)) {
                        // Our relay bypasses stock PhoneProjection, so otherActive does not show a live CarPlay
                        // session; the AA access point would replace its Wi-Fi and stop it after 120 s unused.
                        if (!relay.carPlayOwned()) relay.ensureAa(address, candidateGeneration);
                        else if (!address.equalsIgnoreCase(aaSkippedFor)) {
                            aaSkippedFor = address;
                            log("path=relay event=aa-ap decision=skip reason=carplay-session-live");
                        }
                    } else if (state != null && state.profileType == PhoneProjectionAccess.TYPE_CARPLAY) {
                        relay.stopAa("carplay-owns-projection");
                    }
                    if (state != null && state.active && state.profileType == PhoneProjectionAccess.TYPE_CARPLAY)
                        relay.projectionActive();
                    // An idle, successful OEM read is required for every attempt, including retries.
                    if (!relay.active() && relayEligible(address) && state != null &&
                            state.result == StockProjectionSession.Result.INVOKED && state.serviceAvailable &&
                            !state.active && !state.connecting && !state.otherActive) {
                        relay.start(address);
                        // Event, not the next 1 s tick: the AP starts as soon as SPP is up.
                        if (relay.active() && credentials == ProjectionWifiAccess.CredentialStatus.PRESENT)
                            relay.credentialsReady();
                    }
                }});
            }});
        } catch (RuntimeException e) { relayInspectPending = false; }
    }

    public void inspect(final long generation, final String address) {
        try {
            oemCalls.execute(new Runnable() {
                public void run() {
                    StockProjectionSession.Observation projection = PhoneProjectionAccess.inspect(
                            new PhoneProjectionAccess.ServiceProvider() {
                                public Object get(String name) { return context.getSystemService(name); }
                            }, context, address);
                    final ProjectionWifiAccess.InterfaceStatus interfaceStatus = ProjectionWifiAccess.inspectInterface();
                    ProjectionWifiAccess.CredentialStatus status = inspectWifiCredentials();
                    StockProjectionSession.WifiCredentialState credentials =
                            status == ProjectionWifiAccess.CredentialStatus.PRESENT
                            ? StockProjectionSession.WifiCredentialState.PRESENT
                            : status == ProjectionWifiAccess.CredentialStatus.MISSING
                            ? StockProjectionSession.WifiCredentialState.MISSING
                            : StockProjectionSession.WifiCredentialState.UNKNOWN;
                    final StockProjectionSession.Observation state = new StockProjectionSession.Observation(
                            projection.result, projection.serviceAvailable, projection.profileType,
                            projection.profileState, projection.active, projection.connecting,
                            projection.otherActive, credentials, apState(apProgress));
                    main.post(new Runnable() {
                        public void run() {
                            if (!session.current(generation) || shuttingDown) return;
                            event("wifi", interfaceStatus == ProjectionWifiAccess.InterfaceStatus.PRESENT
                                    ? "wifi-interface-present" : interfaceStatus == ProjectionWifiAccess.InterfaceStatus.MISSING
                                    ? "wifi-interface-missing" : "wifi-interface-unknown");
                            event("platform", state.profileType == PhoneProjectionAccess.TYPE_CARPLAY
                                    ? "platform-carplay" : state.profileType == PhoneProjectionAccess.TYPE_ANDROID_AUTO
                                    ? "platform-android-auto" : "platform-unknown");
                            event("profile", profileResult(state.profileState));
                            event("wifi", state.credentials == StockProjectionSession.WifiCredentialState.PRESENT
                                    ? "wifi-credentials-present" : state.credentials == StockProjectionSession.WifiCredentialState.MISSING
                                    ? "wifi-credentials-missing" : "wifi-credentials-unknown");
                            session.inspected(generation, state, now());
                        }
                    });
                }
            });
        } catch (RuntimeException e) {
            main.post(new Runnable() {
                public void run() { session.inspected(generation, new StockProjectionSession.Observation(
                        StockProjectionSession.Result.INVOCATION, false, false, false), now()); }
            });
        }
    }

    public void bootstrap(final long generation, final String address) {
        // With the V039 relay ready, the stock profile path never completes on this
        // car (it timed out every time). Skip it so the relay starts as soon as the
        // CarPlay phone is ready, instead of after the 60 s stock timeout.
        // Only when the relay can take over right away: adapter ready and the phone
        // known as a CarPlay iPhone. Otherwise keep the stock path (and its timeout)
        // so a phone is never left with neither path running.
        if (relayEnabled && relay.adapterReady() && Boolean.TRUE.equals(appleCarPlay.get(address))) {
            log("path=stock event=bootstrap result=skipped-relay-ready");
            main.post(new Runnable() {
                public void run() {
                    session.bootstrapped(generation, StockProjectionSession.BootstrapResult.METHOD_UNAVAILABLE, now());
                    maintainRelay(); // start now, not on the next 1 s tick
                }
            });
            return;
        }
        try {
            oemCalls.execute(new Runnable() {
                public void run() {
                    final StockProjectionSession.BootstrapResult result = PhoneProjectionAccess.bootstrap(
                            new PhoneProjectionAccess.ServiceProvider() {
                                public Object get(String name) { return context.getSystemService(name); }
                            }, context, new PhoneProjectionAccess.ActionSender() {
                                public boolean send(String action, String packageName, String extra, String value) {
                                    if (!refreshOemOwnership(generation, address) ||
                                            !session.claimBootstrapBroadcast(generation, address, now()) ||
                                            shuttingDown || cable) return false;
                                    return sendOemAction(action, packageName, extra, value);
                                }
                            }, address, new PhoneProjectionAccess.BootstrapAdmission() {
                                public boolean claim() {
                                    return refreshOemOwnership(generation, address) &&
                                            session.claimBootstrapInvocation(generation, address, now()) &&
                                            !shuttingDown && !cable;
                                }
                            });
                    main.post(new Runnable() {
                        public void run() { session.bootstrapped(generation, result, now()); }
                    });
                }
            });
        } catch (RuntimeException e) {
            main.post(new Runnable() {
                public void run() { session.bootstrapped(generation,
                        StockProjectionSession.BootstrapResult.INVOCATION, now()); }
            });
        }
    }

    public void requestConnect(final long generation, final String address, final int profileType) {
        try {
            oemCalls.execute(new Runnable() {
                public void run() {
                    final StockProjectionSession.RequestResult result = PhoneProjectionAccess.requestCurrentProfile(
                            new PhoneProjectionAccess.ServiceProvider() {
                                public Object get(String name) { return context.getSystemService(name); }
                            }, context, new PhoneProjectionAccess.ActionSender() {
                                public boolean send(final String action, final String packageName,
                                        final String extra, final String value) {
                                    if (!refreshOemOwnership(generation, address) ||
                                            !session.claimRequest(generation, address, now()) ||
                                            shuttingDown || cable) return false;
                                    return sendOemAction(action, packageName, extra, value);
                                }
                            }, address);
                    main.post(new Runnable() {
                        public void run() { session.requested(generation, result, now()); }
                    });
                }
            });
        } catch (RuntimeException e) {
            main.post(new Runnable() {
                public void run() { session.requested(generation,
                        StockProjectionSession.RequestResult.INVOCATION, now()); }
            });
        }
    }

    /** Executor-only fresh ownership read; no external work is performed under the session monitor. */
    private boolean refreshOemOwnership(long generation, String address) {
        if (shuttingDown || !session.current(generation)) return false;
        StockProjectionSession.Observation owner = PhoneProjectionAccess.inspect(
                new PhoneProjectionAccess.ServiceProvider() {
                    public Object get(String name) { return context.getSystemService(name); }
                }, context, address);
        boolean blocked = owner.result != StockProjectionSession.Result.INVOKED ||
                !owner.serviceAvailable || owner.otherActive;
        return session.refreshOwnership(generation, cable, blocked, now()) && !shuttingDown;
    }

    private ProjectionWifiAccess.CredentialStatus inspectWifiCredentials() {
        try {
            return ProjectionWifiAccess.inspect(context.getSystemService("wifi")).status;
        } catch (RuntimeException e) {
            return ProjectionWifiAccess.CredentialStatus.UNKNOWN;
        }
    }

    /**
     * Either action can lead the OEM stack to start the AP, so a durable restart
     * record must exist first. Returns false, having sent nothing, when it does not.
     */
    private boolean sendOemAction(String action, String packageName, String extra, String value) {
        final Intent intent = new Intent(action);
        intent.setPackage(packageName);
        intent.putExtra(extra, value);
        if (apGuard.admit(new Runnable() { public void run() { context.sendBroadcast(intent); } })) return true;
        log("path=stock event=ap-guard result=record-failed");
        return false;
    }

    /**
     * Car 2026-12-17 20:36:43: the stock SPP request for an Android phone ran while the
     * AP was still off, and GPM (WirelessExplorer needs AP enabled, mode 2) never went
     * on. Ask stock PhoneProjection for the SPP connection once more after our AA AP is up.
     */
    private void resendAaSpp() {
        final String address = session.candidate();
        if (address == null || cable || shuttingDown || address.equals(aaSppResentFor)) return;
        aaSppResentFor = address;
        main.postDelayed(new Runnable() { public void run() {
            if (cable || shuttingDown || !address.equals(session.candidate())) return;
            try {
                oemCalls.execute(new Runnable() { public void run() {
                    StockProjectionSession.BootstrapResult result = PhoneProjectionAccess.bootstrap(
                            new PhoneProjectionAccess.ServiceProvider() {
                                public Object get(String name) { return context.getSystemService(name); }
                            }, context, new PhoneProjectionAccess.ActionSender() {
                                public boolean send(String action, String packageName, String extra, String value) {
                                    if (shuttingDown || cable || !address.equals(session.candidate())) return false;
                                    return sendOemAction(action, packageName, extra, value);
                                }
                            }, address, new PhoneProjectionAccess.BootstrapAdmission() {
                                public boolean claim() { return !shuttingDown && !cable && address.equals(session.candidate()); }
                            });
                    log("path=relay event=aa-spp result=" + result.name().toLowerCase(java.util.Locale.US));
                }});
            } catch (RuntimeException e) {
                log("path=relay event=aa-spp result=executor");
            }
        }}, 1500L);
    }

    private StockProjectionSession.Observation inspectOem(String address) {
        return PhoneProjectionAccess.inspect(new PhoneProjectionAccess.ServiceProvider() {
            public Object get(String name) { return context.getSystemService(name); }
        }, context, address);
    }

    private static boolean aaActive(StockProjectionSession.Observation state) {
        return state != null && state.profileType == PhoneProjectionAccess.TYPE_ANDROID_AUTO && state.active;
    }

    /**
     * Wireless AA counterpart of DiPO's phone-left-AP check. GPM's socket has no
     * keep-alive and a wireless ping timeout only flags setHUDisconnectAA (analysis
     * aa-teardown-20261218), so a vanished phone is ended through stock disconnectPP
     * once its own MAC has been missing from the hotspot for ApPresence.CONFIRM_MS.
     * The MAC is learned from the stock AA connection (port 40515) while it runs.
     */
    void checkAaPhone(long delayMs) {
        if (shuttingDown) return;
        if (delayMs <= 0L) {
            runAaPhoneCheck();
            return;
        }
        main.postDelayed(new Runnable() { public void run() { runAaPhoneCheck(); } }, delayMs);
    }

    private void runAaPhoneCheck() {
        final String address = session.candidate();
        if (shuttingDown || address == null || !relay.aaApActive() || aaPhoneCheckPending) return;
        aaPhoneCheckPending = true;
        aaPhonePolledAt = now();
        try {
            oemCalls.execute(new Runnable() { public void run() {
                try {
                    evaluateAaPhone(address);
                } catch (RuntimeException e) {
                    log("path=relay event=aa-phone result=error type=" + e.getClass().getSimpleName());
                } finally {
                    main.post(new Runnable() { public void run() { aaPhoneCheckPending = false; } });
                }
            }});
        } catch (RuntimeException e) {
            aaPhoneCheckPending = false;
        }
    }

    private void evaluateAaPhone(String address) {
        if (!aaActive(inspectOem(address))) {
            aaPresence.sessionEnded();
            return;
        }
        Set<String> peers = kr.gen5w.net.ApPresence.peers(ProcNet.read("/proc/net/tcp"),
                ProcNet.read("/proc/net/tcp6"), kr.gen5w.net.ApPresence.AA_PORT);
        Map<String, String> neigh = kr.gen5w.net.ApPresence.neighbors(ProcNet.read("/proc/net/arp"), null);
        if (!peers.isEmpty() && !neigh.keySet().containsAll(peers))
            neigh.putAll(kr.gen5w.net.ApPresence.neighbors(null, ProcNet.ipNeigh()));
        aaPresence.learn(peers, neigh);
        boolean act = aaPresence.shouldDisconnect(true, now());
        log("path=relay event=aa-phone peers=" + peers.size() + " " + aaPresence.describe() + " act=" + act);
        if (!act) return;
        aaPresence.acted();
        log("path=relay event=aa-phone-left action=disconnect result="
                + PhoneProjectionAccess.disconnectWirelessAa(new PhoneProjectionAccess.ServiceProvider() {
                    public Object get(String name) { return context.getSystemService(name); }
                }, context, address));
    }

    /** The AA phone's Bluetooth is gone and our AP is about to stop: end stock AA cleanly. */
    private void endAaSession(final String address, final String reason) {
        try {
            oemCalls.execute(new Runnable() { public void run() {
                if (!aaActive(inspectOem(address))) return;
                log("path=relay event=aa-end reason=" + reason + " result="
                        + PhoneProjectionAccess.disconnectWirelessAa(new PhoneProjectionAccess.ServiceProvider() {
                            public Object get(String name) { return context.getSystemService(name); }
                        }, context, address));
            }});
        } catch (RuntimeException e) {
            log("path=relay event=aa-end result=executor");
        }
        aaPresence.sessionEnded();
    }

    /**
     * Stock answers "yes" on the AA first-use popup by writing init_popup=1 and dropping
     * the SPP link; it reconnects only a CarPlay-flagged address (PP wireless/service/h,
     * analysis aa-firstconnect-20261218), so an AA phone stops there. Send the stock
     * "connect this device" action once, as the PP device list does.
     */
    void aaFirstConnected(boolean done, String address) {
        String candidate = session.candidate();
        if (!done || address == null || candidate == null || !candidate.equalsIgnoreCase(address)) {
            log("path=relay event=aa-first-connected result=ignored done=" + done);
            return;
        }
        log("path=relay event=aa-first-connected result=accepted");
        if (aaApReadyAt >= 0) aaApReadyAt = now(); // the phone joins after the popup answer
        // Stock starts the wireless AA connection on this answer only while the AP is on in
        // mode 2 (PP wireless/service/h: f.b(ctx,"CONNECTIVITY") = isWifiApEnabled && mode 2).
        // Car 12/20 16:33:36-40: our AP was off at the answer and nothing followed. The user
        // just chose to use AA: bring the AP back for this phone, then ask stock to connect.
        if (address.equalsIgnoreCase(aaGaveUpFor)) aaGaveUpFor = null;
        if (!relay.aaApActive()) {
            log("path=relay event=aa-ap result=rearm reason=first-connected");
            relay.ensureAa(candidate, session.generation());
        }
        sendAaConnect(address, 4000L, "first-connected");
    }

    /** Fallback when the popup answer is not visible to us, and for a stock path that
     * stalls: once per AP session, only for a row the user already accepted. */
    private void scheduleAaConnectKick(long delayMs, final int triesLeft) {
        if (triesLeft <= 0) return;
        final long generation = aaKickGeneration;
        main.postDelayed(new Runnable() { public void run() {
            final String address = session.candidate();
            if (shuttingDown || cable || generation != aaKickGeneration || address == null
                    || !relay.aaApActive() || address.equalsIgnoreCase(aaConnectSentFor)) return;
            try {
                oemCalls.execute(new Runnable() { public void run() {
                    PhoneProjectionAccess.Profile profile = null;
                    try {
                        profile = PhoneProjectionAccess.readCurrentProfile(new PhoneProjectionAccess.ServiceProvider() {
                            public Object get(String name) { return context.getSystemService(name); }
                        }, context, address);
                    } catch (RuntimeException ignored) { }
                    StockProjectionSession.Observation state = inspectOem(address);
                    final boolean ready = profile != null && profile.type == PhoneProjectionAccess.TYPE_ANDROID_AUTO
                            && profile.enabled && profile.initPopup && state != null && !state.active && !state.connecting && !state.otherActive;
                    main.post(new Runnable() { public void run() {
                        if (generation != aaKickGeneration) return;
                        if (ready) sendAaConnect(address, 0L, "stalled");
                        else scheduleAaConnectKick(AA_CONNECT_KICK_EVERY_MS, triesLeft - 1);
                    }});
                }});
            } catch (RuntimeException ignored) { }
        }}, delayMs);
    }

    static final long AA_CONNECT_AP_WAIT_MS = 1000L;
    static final int AA_CONNECT_AP_WAIT_TRIES = 15;

    private void sendAaConnect(final String address, long delayMs, final String why) {
        if (address.equalsIgnoreCase(aaConnectSentFor)) return;
        aaConnectSentFor = address;
        sendAaConnectWhenApUp(address, delayMs, why, AA_CONNECT_AP_WAIT_TRIES);
    }

    /** Stock needs the AP on when it connects; an AP still starting is waited for, bounded. */
    private void sendAaConnectWhenApUp(final String address, long delayMs, final String why, final int triesLeft) {
        main.postDelayed(new Runnable() { public void run() {
            String candidate = session.candidate();
            if (shuttingDown || cable || candidate == null || !candidate.equalsIgnoreCase(address)) {
                log("path=relay event=aa-connect why=" + why + " result=skipped");
                return;
            }
            if (!relay.aaApActive()) {
                if (triesLeft > 0 && relay.aaApPending()) {
                    sendAaConnectWhenApUp(address, AA_CONNECT_AP_WAIT_MS, why, triesLeft - 1);
                    return;
                }
                log("path=relay event=aa-connect why=" + why + " result=skipped");
                return;
            }
            try {
                oemCalls.execute(new Runnable() { public void run() {
                    boolean sent = sendOemAction(PhoneProjectionAccess.OEM_CONNECT_ACTION,
                            PhoneProjectionAccess.OEM_PACKAGE, PhoneProjectionAccess.OEM_DEVICE_ADDRESS_EXTRA, address);
                    log("path=relay event=aa-connect why=" + why + " result=" + (sent ? "sent" : "guard"));
                }});
            } catch (RuntimeException e) {
                log("path=relay event=aa-connect why=" + why + " result=executor");
            }
        }}, delayMs);
    }

    /** "connected devices" = ArrayList of stock android.net.wifi.ClientScanResult (hidden; read reflectively). */
    static Map<String, String> stationList(Intent intent) {
        try {
            Object raw = intent.getClass().getMethod("getParcelableArrayListExtra", String.class)
                    .invoke(intent, "connected devices");
            if (!(raw instanceof List)) return null;
            Map<String, String> out = new java.util.HashMap<String, String>();
            for (Object o : (List<?>) raw) {
                if (o == null) continue;
                String mac = kr.gen5w.net.ApPresence.mac((String) o.getClass().getMethod("getHWAddr").invoke(o));
                if (mac == null) continue;
                out.put(mac, kr.gen5w.net.ApPresence.addrKey((String) o.getClass().getMethod("getIpAddr").invoke(o)));
            }
            return out;
        } catch (Exception e) {
            return null;
        } catch (LinkageError e) {
            return null;
        }
    }

    private static int apState(ProjectionWifiAccess.ApProgress progress) {
        switch (progress) {
            case OFF: return 11;
            case ENABLING: return 12;
            case READY: return 13;
            case FAILED: return 14;
            default: return 0;
        }
    }

    private static String apResult(ProjectionWifiAccess.ApProgress progress) {
        switch (progress) {
            case OFF: return "wifi-ap-off";
            case ENABLING: return "wifi-ap-enabling";
            case READY: return "wifi-ap-ready";
            case FAILED: return "wifi-ap-failed";
            default: return "wifi-ap-unknown";
        }
    }

    private static String profileResult(StockProjectionSession.ProfileState profile) {
        switch (profile) {
            case READY: return "profile-ready";
            case MISSING: return "profile-missing";
            case DISABLED: return "profile-disabled";
            case AUTO_CONNECT_DISABLED: return "auto-connect-disabled";
            case UNSUPPORTED: return "profile-unsupported";
            default: return "profile-unknown";
        }
    }

    public void event(String name, String result) {
        log("path=stock event=" + name + " result=" + result);
        int nameCode = eventCode(name);
        int resultCode = resultCode(result);
        if (nameCode != 0 && resultCode != 0) DriveLog.bridge(1, nameCode, resultCode, 0, 0, 0, 0);
    }

    public void relayEvent(String name, String result) {
        // Logged unfiltered: a filter turned every relay step into "other" and
        // hid where the Bluetooth/iAP2 handshake stopped on the car.
        log("path=relay event=" + name + " result=" + result);
        if ("relay".equals(name) && "adapter-ready".equals(result)) {
            maintainRelay();
        }
        if ("aa-ap".equals(name) && result != null && result.startsWith("result=ready")) {
            aaApReadyAt = now();
            aaJoined = false;
            resendAaSpp();
            scheduleAaConnectKick(AA_CONNECT_KICK_FIRST_MS, AA_CONNECT_KICK_TRIES);
        } else if ("aa-ap".equals(name) && result != null && result.startsWith("decision=stop")) {
            aaApReadyAt = -1L;
            aaJoined = false;
            aaSppResentFor = null;
            aaConnectSentFor = null;
            aaKickGeneration++;
            aaPresence.sessionEnded();
        }
    }

    private static int eventCode(String name) {
        if ("candidate".equals(name)) return 1;
        if ("cancel".equals(name)) return 2;
        if ("result".equals(name)) return 3;
        if ("service".equals(name)) return 4;
        if ("progress".equals(name)) return 5;
        if ("request".equals(name)) return 6;
        if ("bootstrap".equals(name)) return 7;
        if ("platform".equals(name)) return 8;
        if ("profile".equals(name)) return 9;
        if ("wifi".equals(name)) return 10;
        return 0;
    }

    private static int resultCode(String result) {
        if ("ready".equals(result)) return 1;
        if ("acl-lost".equals(result)) return 2;
        if ("wired".equals(result)) return 3;
        if ("foreign".equals(result)) return 4;
        if ("timeout".equals(result)) return 5;
        if ("unavailable".equals(result)) return 6;
        if ("projection-active".equals(result)) return 7;
        if ("connecting".equals(result)) return 8;
        if ("foreign-active".equals(result)) return 9;
        if ("stale-request".equals(result)) return 10;
        if ("oem-action-sent".equals(result)) return 11;
        if ("shutdown".equals(result)) return 12;
        if ("invocation".equals(result)) return 13;
        if ("service-unavailable".equals(result)) return 14;
        if ("method-unavailable".equals(result)) return 15;
        if ("security".equals(result)) return 16;
        if ("profile-unavailable".equals(result)) return 17;
        if ("profile-mismatch".equals(result)) return 18;
        if ("profile-disabled".equals(result)) return 19;
        if ("auto-connect-disabled".equals(result)) return 20;
        if ("cancelled".equals(result)) return 21;
        if ("platform-carplay".equals(result)) return 22;
        if ("platform-android-auto".equals(result)) return 23;
        if ("platform-unknown".equals(result)) return 24;
        if ("profile-ready".equals(result)) return 25;
        if ("profile-missing".equals(result)) return 26;
        if ("profile-unknown".equals(result)) return 27;
        if ("profile-unsupported".equals(result)) return 28;
        if ("oem-requested".equals(result)) return 29;
        if ("profile-bootstrap-timeout".equals(result)) return 30;
        if ("wifi-ap-timeout".equals(result)) return 31;
        if ("projection-timeout".equals(result)) return 32;
        if ("request-timeout".equals(result)) return 33;
        if ("wifi-credentials-unavailable".equals(result)) return 34;
        if ("wifi-credentials-present".equals(result)) return 35;
        if ("wifi-credentials-missing".equals(result)) return 36;
        if ("wifi-credentials-unknown".equals(result)) return 37;
        if ("wifi-ap-off".equals(result)) return 38;
        if ("wifi-ap-enabling".equals(result)) return 39;
        if ("wifi-ap-ready".equals(result)) return 40;
        if ("wifi-ap-failed".equals(result)) return 41;
        if ("wifi-ap-unknown".equals(result)) return 42;
        if ("wifi-interface-unknown".equals(result)) return 43;
        if ("wifi-interface-missing".equals(result)) return 44;
        if ("wifi-interface-present".equals(result)) return 45;
        if ("retry-scheduled".equals(result)) return 46;
        return 0;
    }

    void shutdown() {
        if (shuttingDown) return;
        shuttingDown = true;
        session.shutdown();
        relay.close();
        linked.clear();
        falseConnectionSince.clear();
        main.removeCallbacks(tick);
        main.removeCallbacks(splitRetryTask);
        aaKickGeneration++;
        oemCalls.shutdownNow();
        if (eventsRegistered) try { context.unregisterReceiver(events); } catch (RuntimeException ignored) {}
        if (stopRegistered) try { context.unregisterReceiver(stopReceiver); } catch (RuntimeException ignored) {}
        if (context instanceof Service) ((Service) context).stopSelf();
    }

    static long now() { return SystemClock.elapsedRealtime(); }
    static boolean wiredConfiguration(String value) {
        if (value == null) return false;
        for (String token : value.split(",")) if ("carplay_connect".equals(token.trim())) return true;
        return false;
    }
    static void log(String message) { Log.i(TAG, message); }
}
