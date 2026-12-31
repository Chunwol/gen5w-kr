package kr.gen5w.portable;

/** The stock navigation engine's own matched position (navi_position.c). Works only inside com.mnsoft.navi. */
public final class NaviPosition {
    public static final int VALUES = 14;
    public static final int OK = 0, NOT_LOADED = -1, OTHER_ENGINE = -2, NOT_READY = -3, NO_ROAD = -4, OVERRUN = -5;
    public static final int LON = 0, LAT = 1, HEADING = 2, SPEED = 3, PARCEL = 4, LINK = 5, DIRECTION = 6, PLACE = 7,
            LENGTH = 8, POSITION_TYPE = 9, OVERPASS = 10, UNDERPASS = 11, ROAD_TYPE = 12, LINK_TYPE = 13;

    private NaviPosition() {}

    /** Fills {@code values} and returns OK, or leaves it alone. OTHER_ENGINE and OVERRUN never change again. */
    public static native int query(long[] values);
}
