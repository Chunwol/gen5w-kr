package kr.gen5w.core;

import java.io.File;
import java.io.IOException;

/**
 * The HUD switches of the in-car screen: flag files in this app's own data folder.
 * Both the screen and the HUD service run as this app, so no other privilege is involved.
 * Free of Android types so it can be unit tested.
 */
public final class HudSwitch {
    static final String FLAG = "hud-disabled";
    static final String FAR_STRAIGHT_FLAG = "hud-far-3km";
    static final String AA_DYNAMIC_FLAG = "aa-dynamic-resize";
    static final String MAP_MATCH_OFF_FLAG = "hud-map-match-off";
    static final String STOCK_IDLE_LANE_OFF_FLAG = "hud-idle-lane-off";
    static final String HAF_LANE_OFF_FLAG = "hud-haf-lane-off";

    private HudSwitch() { }

    /** True only when the flag file exists as a regular file in the folder. */
    public static boolean isOff(File dataDir) {
        return readFlag(dataDir, FLAG, "ui.hud.read");
    }

    /** Creates or removes the flag. Returns false when the change could not be made. */
    public static boolean setOff(File dataDir, boolean off) {
        return writeFlag(dataDir, FLAG, off, "ui.hud.write", "ui.hud.permission");
    }

    /** True when turns beyond 3 km collapse to straight-ahead like stock navigation. */
    public static boolean isFarStraight3km(File dataDir) {
        return readFlag(dataDir, FAR_STRAIGHT_FLAG, "ui.hud.far.read");
    }

    /** Enables or disables stock-style 3 km far-straight collapsing. */
    public static boolean setFarStraight3km(File dataDir, boolean on) {
        return writeFlag(dataDir, FAR_STRAIGHT_FLAG, on, "ui.hud.far.write", "ui.hud.far.permission");
    }

    /** True when experimental GAL 1.6+ dynamic AA 1240<->1920 INFO resize is enabled. */
    public static boolean isAaDynamicResize(File dataDir) {
        return readFlag(dataDir, AA_DYNAMIC_FLAG, "ui.aa.dyn.read");
    }

    /** Enables or disables experimental GAL 1.6+ dynamic AA INFO resize. */
    public static boolean setAaDynamicResize(File dataDir, boolean on) {
        return writeFlag(dataDir, AA_DYNAMIC_FLAG, on, "ui.aa.dyn.write", "ui.aa.dyn.permission");
    }

    /** True when offline map-matching side-street/highway-lane enrichment is active (default on). */
    public static boolean isMapMatchEnabled(File dataDir) {
        return !readFlag(dataDir, MAP_MATCH_OFF_FLAG, "ui.map.read");
    }

    /** Enables or disables offline map-matching HUD enrichment. */
    public static boolean setMapMatchEnabled(File dataDir, boolean on) {
        return writeFlag(dataDir, MAP_MATCH_OFF_FLAG, !on, "ui.map.write", "ui.map.permission");
    }

    /** True when passive OEM 0xF1 idle-lane passthrough is enabled (default on). */
    public static boolean isStockIdleLaneEnabled(File dataDir) {
        return !readFlag(dataDir, STOCK_IDLE_LANE_OFF_FLAG, "ui.idlelane.read");
    }

    /** Enables or disables passive OEM 0xF1 idle-lane passthrough. */
    public static boolean setStockIdleLaneEnabled(File dataDir, boolean on) {
        return writeFlag(dataDir, STOCK_IDLE_LANE_OFF_FLAG, !on, "ui.idlelane.write", "ui.idlelane.permission");
    }

    /** True when HAF/OSM map-matched lane arrow synthesis is enabled (default on). */
    public static boolean isHafLaneEnabled(File dataDir) {
        return !readFlag(dataDir, HAF_LANE_OFF_FLAG, "ui.haflane.read");
    }

    /** Enables or disables HAF/OSM map-matched lane arrow synthesis. */
    public static boolean setHafLaneEnabled(File dataDir, boolean on) {
        return writeFlag(dataDir, HAF_LANE_OFF_FLAG, !on, "ui.haflane.write", "ui.haflane.permission");
    }

    private static boolean readFlag(File dataDir, String flagName, String errCode) {
        if (dataDir == null) return false;
        try { return new File(dataDir, flagName).isFile(); }
        catch (SecurityException e) { kr.gen5w.diag.SafeDiagnostic.failure(errCode, e); return false; }
    }

    private static boolean writeFlag(File dataDir, String flagName, boolean enabled, String ioErr, String permErr) {
        if (dataDir == null || !dataDir.isDirectory()) return false;
        File flag = new File(dataDir, flagName);
        try {
            if (enabled) return flag.isFile() || flag.createNewFile();
            return !flag.exists() || flag.delete();
        } catch (IOException e) {
            kr.gen5w.diag.SafeDiagnostic.failure(ioErr, e);
            return false;
        } catch (SecurityException e) {
            kr.gen5w.diag.SafeDiagnostic.failure(permErr, e);
            return false;
        }
    }
}
