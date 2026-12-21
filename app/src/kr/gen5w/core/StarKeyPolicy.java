package kr.gen5w.core;

/**
 * Decides whether the Star (★) key binding must be re-applied after boot.
 * Stock V039 ModeManagerService runs ModeKeyDispatcher.restoreCustomKeyCode() at systemReady
 * and on user-profile change; it re-sets persist.sys.key.custom from
 * /oem_data/mode/<user>_persist.sys.key.custom and falls back to CUSTOM_SHORTCUT (stock
 * assign screen) when that file is missing. Only that default is overridden: any other
 * value is a choice the driver made in the stock settings.
 */
public final class StarKeyPolicy {
    public static final String ACTION = "kr.gen5w.action.STAR_SHORTCUT";
    public static final String STOCK_DEFAULT = "com.mobis.intent.action.CUSTOM_SHORTCUT";
    public static final String MARKER = "/data/nemesis/gen5wkr.star-key";

    public static final int OFF = 0;       // switch off: leave the key alone
    public static final int OK = 1;        // already bound to us
    public static final int APPLY = 2;     // reverted to the stock default: bind again
    public static final int USER_CHOICE = 3; // driver picked another function: keep it

    private StarKeyPolicy() {}

    public static int decide(boolean markerPresent, String prop) {
        if (!markerPresent) return OFF;
        if (ACTION.equals(prop)) return OK;
        if (prop == null || prop.length() == 0 || STOCK_DEFAULT.equals(prop)) return APPLY;
        return USER_CHOICE;
    }

    public static String name(int d) {
        switch (d) {
            case OFF: return "off";
            case OK: return "ok";
            case APPLY: return "apply";
            default: return "user-choice";
        }
    }
}
