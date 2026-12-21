#!/system/bin/sh
# boot.sh retains its rescue outside this package before any maintenance begins.
BASE=${0%/*}; [ "$BASE" != "$0" ] || BASE=.
/system/bin/sh "$BASE/debug.sh" off || exit 1
# Give the Bluelink reminder its own values back (settings file only).
/system/bin/sh "$BASE/bluelink/preun.sh" || :
# Restore the dashboard Star (★) custom key if we bound it to Gen5W KR.
if [ -z "${PORTABLE_TEST_ROOT:-}" ] && [ "$(getprop persist.sys.key.custom 2>/dev/null)" = "kr.gen5w.action.STAR_SHORTCUT" ]; then
    prev_star=
    [ -f /data/nemesis/gen5wkr.star-key.prev ] && [ ! -L /data/nemesis/gen5wkr.star-key.prev ] && IFS= read -r prev_star < /data/nemesis/gen5wkr.star-key.prev 2>/dev/null || :
    [ -n "$prev_star" ] && [ "$prev_star" != "kr.gen5w.action.STAR_SHORTCUT" ] || prev_star=com.mobis.intent.action.CUSTOM_SHORTCUT
    # Stock setter also rewrites the per-user backup that restoreCustomKeyCode() replays at boot.
    "$BASE/bin/dex-patch" supervise 8 /system/bin/true /system/bin/service call com.hkmc.micom.mode 37 s16 "$prev_star" >/dev/null 2>&1 || :
    [ "$(getprop persist.sys.key.custom 2>/dev/null)" = "$prev_star" ] || /system/bin/setprop persist.sys.key.custom "$prev_star" >/dev/null 2>&1 || :
fi
rm -f /data/nemesis/gen5wkr.star-key /data/nemesis/gen5wkr.star-key.prev 2>/dev/null || :
# Restore only our owned network-ADB values before disabling startup.
/system/bin/sh "$BASE/network-adb.sh" restore || exit 1
/system/bin/sh "$BASE/boot.sh" disable || exit 1
# If live persistent /system files were restored while stock apps still held
# the old inodes open, /system remains rw-until-reboot. Wait in a detached
# background watcher until NEMESIS finishes removing this package (and its
# APKs), then sync and reboot cleanly into read-only stock.
RESULT=/data/local/gen5w-portable/persistent/bootguard/GEN5W-RECOVERY-RESULT.txt
if [ -z "${PORTABLE_TEST_ROOT:-}" ] && [ "${GEN5W_SKIP_PREUN_REBOOT:-0}" != 1 ] &&
   [ -f "$RESULT" ] && [ ! -L "$RESULT" ] && grep -qx 'reboot=required' "$RESULT" 2>/dev/null; then
    (
        trap '' HUP INT TERM
        waited=0
        while [ -e /data/nemesis/apps/gen5w.kr.portable/NEMESIS.data ] && [ "$waited" -lt 45 ]; do
            sleep 1
            waited=$((waited + 1))
        done
        if [ -x /system/bin/am ]; then
            /system/bin/am broadcast -a com.hkmc.intent.action.TOAST \
                -e com.hkmc.intent.extra.TOAST_MESSAGE "Gen5W 삭제 완료. 순정 적용을 위해 자동 재부팅합니다." \
                --ez com.hkmc.intent.extra.TOAST_POPUPSHOWING true </dev/null >/dev/null 2>&1 || :
        fi
        sleep 2
        sync
        /system/bin/reboot
    ) </dev/null >/dev/null 2>&1 &
fi
exit 0
