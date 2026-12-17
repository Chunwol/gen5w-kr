package kr.gen5w.dipo;

/**
 * Decides when the CarPlay phone has left the car's hotspot, from the stock V039
 * WifiStateMachine broadcast WIFI_AP_STATION_CONNECTED_CHANGED_ACTION ("station_num",
 * WifiStateMachine.java:2531-2536: stations in hostapd all_sta.list that also hold a
 * dnsmasq lease). The wireless session is only ended after the phone was seen on the
 * AP and the count then stayed 0 for CONFIRM_MS, so a short re-association or a car
 * where the count never reaches 1 never ends a session.
 */
public final class ApPresence {
    public static final long CONFIRM_MS = 3000L;

    private boolean seenPhone;
    private int last = -1;
    private long zeroSince = -1L;

    public synchronized void stations(int num, long now) {
        if (num < 0) return;
        last = num;
        if (num > 0) {
            seenPhone = true;
            zeroSince = -1L;
        } else if (seenPhone && zeroSince < 0) {
            zeroSince = now;
        }
    }

    public synchronized boolean shouldDisconnect(boolean wirelessActive, long now) {
        return wirelessActive && seenPhone && last == 0 && zeroSince >= 0 && now - zeroSince >= CONFIRM_MS;
    }

    /** After acting once, wait for the phone to be seen again before acting again. */
    public synchronized void acted() {
        seenPhone = false;
        zeroSince = -1L;
    }
}
