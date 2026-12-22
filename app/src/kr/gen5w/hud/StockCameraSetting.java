package kr.gen5w.hud;

/**
 * The stock navigation's speed-camera alert distance settings, as read in the navigation process
 * (StockCameraSettingProbe) and used when the in-car HUD option "camera distance" is left at stock (0).
 *
 * V039 libExSLNavi.so: the settings menu offers three choices per road kind and stores the choice index as a decimal
 * string; ConfigEngine::setNaviSetting turns it into metres with CProductVariant::getSetting{General,Highway}DistanceValue
 * (metric, non-commercial, not a connect platform: general 100/300/500 m, highway 300/700/1000 m; defaults: linked to
 * speed on, general index 1, highway index 2). Linked to speed on = the limit table (CameraFrame.startDistanceM);
 * off = the general or highway value. Free of Android types (unit tested).
 */
public final class StockCameraSetting {
    public static final int[] GENERAL_M = {100, 300, 500};
    public static final int[] HIGHWAY_M = {300, 700, 1000};

    /** Nothing read yet: behave as the stock default (linked to speed). */
    public static final StockCameraSetting UNKNOWN = new StockCameraSetting(null, 0, 0, "", "", "");

    /** TRUE/FALSE when read, null when unknown or not a recognised value. */
    public final Boolean linkedToSpeed;
    /** Metres, 0 when unknown. */
    public final int generalM, highwayM;
    public final String rawDepend, rawGeneral, rawHighway;

    private StockCameraSetting(Boolean linked, int generalM, int highwayM, String d, String g, String h) {
        this.linkedToSpeed = linked; this.generalM = generalM; this.highwayM = highwayM;
        this.rawDepend = d; this.rawGeneral = g; this.rawHighway = h;
    }

    public static StockCameraSetting parse(String depend, String general, String highway) {
        Boolean linked = null;
        Integer d = number(depend);
        if (d != null && d == 1) linked = Boolean.TRUE;
        else if (d != null && d == 0) linked = Boolean.FALSE;
        return new StockCameraSetting(linked, metres(general, GENERAL_M), metres(highway, HIGHWAY_M),
                depend == null ? "" : depend, general == null ? "" : general, highway == null ? "" : highway);
    }

    /** A choice index 0..2, or the metre value itself when the store already holds metres; 0 when neither. */
    static int metres(String raw, int[] choices) {
        Integer v = number(raw);
        if (v == null) return 0;
        if (v >= 0 && v < choices.length) return choices[v];
        for (int c : choices) if (c == v) return c;
        return 0;
    }

    private static Integer number(String raw) {
        if (raw == null) return null;
        try { return Integer.valueOf(raw.trim()); } catch (NumberFormatException e) { return null; }
    }

    /**
     * Start distance override for CameraFrame.of: the user's in-car choice when set (userM &gt; 0); otherwise the
     * stock setting: 0 (= limit table) while linked to speed or unknown, else the general or highway metres.
     */
    public int startOverrideM(int userM, boolean highway) {
        if (userM > 0) return userM;
        if (!Boolean.FALSE.equals(linkedToSpeed)) return 0;
        int m = highway ? highwayM : generalM;
        return m > 0 ? m : 0;
    }

    public String describe() {
        return "linked=" + (linkedToSpeed == null ? "?" : linkedToSpeed.booleanValue() ? "1" : "0")
                + " general=" + generalM + " highway=" + highwayM
                + " raw=" + rawDepend + "/" + rawGeneral + "/" + rawHighway;
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof StockCameraSetting)) return false;
        StockCameraSetting x = (StockCameraSetting) o;
        return (linkedToSpeed == null ? x.linkedToSpeed == null : linkedToSpeed.equals(x.linkedToSpeed))
                && generalM == x.generalM && highwayM == x.highwayM;
    }

    @Override public int hashCode() {
        return ((linkedToSpeed == null ? 2 : linkedToSpeed ? 1 : 0) * 31 + generalM) * 31 + highwayM;
    }
}
