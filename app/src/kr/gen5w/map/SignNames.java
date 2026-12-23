package kr.gen5w.map;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Compares what the phone calls a turn ("부천, 영등포역, 구로역", "과천, 서울 방면") with what the map's signs say over an exit
 * ("영등포역,구로역,부천"). On the 12-04..12-23 drives 49 of the 64 named turns carried a name of the exit the car took,
 * and 18 of the 569 other exits on the way did.
 */
public final class SignNames {
    private static final Set<String> SAYS_NOTHING = new HashSet<String>(Arrays.asList(
            "우회전", "좌회전", "직진", "유턴", "교차로", "목적지", "도착지", "도착지주변", "경유지"));

    private SignNames() {}

    /** The single names in a sign or phone text; empty when it names no place ("우회전", "386m"). */
    public static Set<String> parts(String text) {
        Set<String> out = new HashSet<String>();
        if (text == null) return out;
        for (String raw : text.split("[,·ㆍ/.()\\[\\]]")) {
            String t = raw.replaceAll("\\s", "").toLowerCase(java.util.Locale.ROOT);
            if (t.endsWith("방면") || t.endsWith("방향")) t = t.substring(0, t.length() - 2);
            t = t.replace("도로", "로"); // "서부간선로" and "서부간선도로" are one road
            if (t.length() >= 2 && !SAYS_NOTHING.contains(t) && !t.matches("[0-9.]+k?m?")) out.add(t);
        }
        return out;
    }

    /** True when the exit's signs or its road carry one of the phone's names. */
    public static boolean match(Set<String> phone, String signs, String road) {
        if (phone.isEmpty()) return false;
        for (String t : parts(signs)) if (phone.contains(t)) return true;
        for (String t : parts(road)) if (phone.contains(t)) return true;
        return false;
    }
}
