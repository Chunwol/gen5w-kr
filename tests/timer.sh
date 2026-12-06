#!/bin/bash
# Consent timer service: follows the stock SystemUI log and closes only when the stock timer would.
set -u
. "$(dirname "$0")/lib.sh" 2>/dev/null || true
ROOT=$(cd "$(dirname "$0")/.." && pwd)
pass=0; fail=0
check() { local name=$1; shift; if "$@"; then pass=$((pass+1)); else fail=$((fail+1)); echo "FAIL $name"; fi; }
W=$(mktemp -d); trap 'rc=$?; rm -rf "$W"; exit $rc' EXIT
PKG=$W/pkg; mkdir -p "$PKG/bin" "$W/sys/priv-app"
cp -r "$ROOT/packages/consent-timer/scripts" "$ROOT/packages/consent-timer/NEMESIS.data" "$PKG/"
printf '#!/bin/sh\n[ "$1" = verify ] && grep -qx stock "$2" && [ "$3" = 97e7e258df34d76ed61a714f83de4bf0fbc3d6b6188055c941ad2689f72595af ]\n' > "$PKG/bin/sha256-check"
echo stock > "$W/sys/priv-app/SystemUI.odex"
cat > "$W/am" <<'A'
#!/bin/sh
echo "$*" >> "$TIMER_AM_LOG"
echo 'Broadcast completed: result=0'
exit "${TIMER_AM_EXIT:-0}"
A
chmod 755 "$W/am"
# Boot state: $W/booted holds sys.boot_completed (1 unless a test changes it).
echo 1 > "$W/booted"
printf '#!/bin/sh
cat "%s/booted"
' "$W" > "$W/getprop"; chmod 755 "$W/getprop"
export TIMER_TEST_GETPROP=$W/getprop
OK='D/ConsentScreen(  1): mScreenEnabled : true, mIsEarlyCamOn : false, mIsReverseOn : false, mIsPowerOn : true, mIsCalling : false, mIsBtCalling : false, mAccStatus : 0, mShowLocaleDialog : false, mIsUpdateCompleteViewOn : false mIsValet : false, mIsEmergency : false, mInitDriverIdx : 0, mIsDipoCalling : false'
# Feed lines with gaps; $1.. are "line|seconds-before-next".
feed() {
    printf '#!/bin/bash\n' > "$W/logcat"
    for item in "$@"; do printf 'echo %q; sleep %s\n' "${item%|*}" "${item##*|}" >> "$W/logcat"; done
    chmod 755 "$W/logcat"
}
run() {
    rm -rf "$PKG/run"; : > "$W/am.log"
    TIMER_TEST_DATA=$W/data TIMER_TEST_SYS=$W/sys TIMER_TEST_DELAY=1 TIMER_TEST_LOGCAT=$W/logcat TIMER_TEST_AM=$W/am \
    TIMER_BOOT_WAIT=${TEST_OLD_BOOT_WAIT-3} TIMER_TEST_BOOT_WAIT=${TEST_BOOT_WAIT-3} \
    TIMER_TEST_ONCE=1 TIMER_AM_LOG=$W/am.log mksh "$PKG/scripts/timer.sh" > "$W/timer.log" 2>&1
}
closed() { grep -q CLOSE_CONSENTSCREEN_FORCE "$W/am.log"; }
mkdir -p "$W/data/nemesis"

feed "$OK|2"; run
check 'passing stock check closes after the short delay' closed
check 'timer logs startup and accepted state' eval 'grep -q "timer: started" "$W/timer.log" && grep -q "timer: state accepted" "$W/timer.log"'
check 'timer logs close request' grep -q 'timer: sending delayed close request' "$W/timer.log"
check 'timer records close broadcast command completion' grep -q 'timer: close broadcast command completed' "$W/timer.log"
# Car 2026-11-21: on the background queue the close waited 31 s behind the
# ordered BOOT_COMPLETED dispatch. FLAG_RECEIVER_FOREGROUND (0x10000000).
check 'close request uses the foreground broadcast queue' grep -qx 'broadcast -f 268435456 -a com.hkmc.intent.action.CLOSE_CONSENTSCREEN_FORCE' "$W/am.log"
touch "$W/data/nemesis/gen5wkr.ui-timer-off"
feed "$OK|2"; run
check 'screen switch off: stock check does not close' eval '! closed'
check 'screen switch off is named in the log' grep -q 'timer: turned off from the screen; stock timer kept' "$W/timer.log"
rm -f "$W/data/nemesis/gen5wkr.ui-timer-off"
feed "$OK|2"; run
check 'screen switch on again closes as before' closed
feed "$OK|0" 'D/ConsentScreen(  1): ConsentScreenTimeout is not executed because it shouldn'"'"'t be closed yet|2'; run
check 'stock failure line cancels' eval '! closed'
feed "${OK/mIsReverseOn : false/mIsReverseOn : true}|2"; run
check 'reverse gear never arms' eval '! closed'
check 'unsafe state is logged without the state contents' eval 'grep -q "timer: state rejected reason=reverse" "$W/timer.log" && ! grep -q "mIsReverseOn" "$W/timer.log"'
feed "${OK/mScreenEnabled : true/mScreenEnabled : false}|0"; run
check 'inactive screen never arms and is identified' eval '! closed && grep -q "timer: state rejected reason=screen-off" "$W/timer.log"'
feed "${OK/mAccStatus : 0,/mAccStatus : 10,}|2"; run
check 'non-zero ACC status never arms' eval '! closed'
feed "${OK/mIsPowerOn : true/mIsPowerOn : false}|2"; run
check 'power off without call never arms' eval '! closed'
DIPO=${OK/mIsPowerOn : true/mIsPowerOn : false}; feed "${DIPO/mIsDipoCalling : false/mIsDipoCalling : true}|2"; run
check 'CarPlay call with power off arms like stock' closed
feed "$OK|0.3" 'D/ConsentScreen(  1): Locale Setting Button pressed or refresh dialog|2'; run
check 'language button cancels' eval '! closed'
feed "${OK/mInitDriverIdx : 0,/mInitDriverIdx : -1,}|2"; run
check 'no driver profile chosen never arms' eval '! closed'
feed "${OK/mInitDriverIdx : 0, /}|2"; run
check 'missing driver profile never arms' eval '! closed'
feed "${OK/mIsReverseOn : false/mIsReverseOn : true}|0.2" "$OK|2"; run
check 'safe state after reverse arms again' closed
feed "${OK/mIsValet : false/mIsValet : true}|0.2" "$OK|2"; run
check 'safe state after valet arms again' closed
feed "$OK|0.3" 'D/ConsentScreen(  1): confirm() : ConsentScreen is going to close|2'; run
check 'user agree before the delay sends nothing' eval '! closed'
feed "$OK|0.6" "$OK|0.6" "$OK|2"; run
check 're-armed state lines close once' test "$(grep -c CLOSE "$W/am.log")" = 1
feed 'D/ConsentScreen(  1): mScreenEnabled : true, garbled|2'; run
check 'unknown log format keeps the stock timer' eval '! closed'
echo patched > "$W/sys/priv-app/SystemUI.odex"; feed "$OK|2"; run
check 'non-stock SystemUI keeps the stock timer' eval '! closed'
check 'preinstall refuses non-stock SystemUI' eval '! TIMER_TEST_SYS=$W/sys mksh "$PKG/scripts/pre.sh" >/dev/null'
echo stock > "$W/sys/priv-app/SystemUI.odex"
check 'preinstall accepts stock SystemUI' eval 'TIMER_TEST_SYS=$W/sys mksh "$PKG/scripts/pre.sh" >/dev/null'
check 'no system file changed' grep -qx stock "$W/sys/priv-app/SystemUI.odex"
# Default: close right when the button activates (no added wait).
feed "$OK|0"; rm -rf "$PKG/run"; : > "$W/am.log"
TIMER_TEST_SYS=$W/sys TIMER_TEST_LOGCAT=$W/logcat TIMER_TEST_AM=$W/am TIMER_TEST_ONCE=1 TIMER_AM_LOG=$W/am.log mksh "$PKG/scripts/timer.sh" >/dev/null 2>&1
check 'default closes immediately on a passing state line' closed
feed "${OK/mIsReverseOn : false/mIsReverseOn : true}|0"; rm -rf "$PKG/run"; : > "$W/am.log"
TIMER_TEST_SYS=$W/sys TIMER_TEST_LOGCAT=$W/logcat TIMER_TEST_AM=$W/am TIMER_TEST_ONCE=1 TIMER_AM_LOG=$W/am.log mksh "$PKG/scripts/timer.sh" >/dev/null 2>&1
check 'default never closes while reversing' eval '! closed'
# A restarted logcat replays its buffer: an old passing line must not close again.
cat > "$W/logcat" <<'L'
#!/bin/bash
n=$(cat "$TIMER_CALLS" 2>/dev/null || echo 0); n=$((n+1)); echo "$n" > "$TIMER_CALLS"
echo "01-01 00:00:01.000 $OK"
[ "$n" = 1 ] || echo "01-01 00:00:09.000 ${OK/mIsReverseOn : false/mIsReverseOn : true}"
L
chmod 755 "$W/logcat"; rm -rf "$PKG/run"; : > "$W/am.log"; rm -f "$W/calls"
OK=$OK TIMER_CALLS=$W/calls TIMER_TEST_SYS=$W/sys TIMER_TEST_LOGCAT=$W/logcat TIMER_TEST_AM=$W/am TIMER_TEST_ONCE=2 TIMER_TEST_PAUSE=0 TIMER_AM_LOG=$W/am.log mksh "$PKG/scripts/timer.sh" >/dev/null 2>&1
check 'restarted logcat does not replay an old close' test "$(grep -c CLOSE "$W/am.log")" = 1
check 'restarted logcat ran twice' test "$(cat "$W/calls")" = 2
# Cold start: the screen can come up before Android allows broadcasts.
echo 0 > "$W/booted"; feed "$OK|4"; ( sleep 1; echo 1 > "$W/booted" ) & run; wait
check 'early screen closes once boot completes' closed
echo 0 > "$W/booted"; feed "$OK|5"; run
check 'boot never completing sends nothing' eval '! closed'
echo 0 > "$W/booted"; feed "$OK|0.5" 'D/ConsentScreen(  1): Locale Setting Button pressed or refresh dialog|4'; ( sleep 1.5; echo 1 > "$W/booted" ) & run; wait
check 'event while waiting for boot cancels' eval '! closed'
echo 1 > "$W/booted"
echo 0 > "$W/booted"; feed "$OK|5"; ( sleep 2; echo 1 > "$W/booted" ) & TEST_OLD_BOOT_WAIT=1 TEST_BOOT_WAIT= run; wait
check 'slow boot is not abandoned at the old 30-second limit' closed
echo 1 > "$W/booted"
# Exercise the actual production startup branch, not TIMER_TEST_GETPROP.
mkdir -p "$W/startup-bin"
cp "$W/getprop" "$W/startup-bin/getprop"
cat > "$W/startup-bin/sleep" <<'S'
#!/bin/sh
echo "$1" >> "$TIMER_STARTUP_POLLS"
echo 1 > "$TIMER_STARTUP_BOOT"
S
chmod 755 "$W/startup-bin/sleep" "$W/startup-bin/getprop"
printf '#!/bin/sh\necho %s\n' "\"$OK\"" > "$W/logcat"
chmod 755 "$W/logcat"
echo 0 > "$W/booted"; rm -rf "$PKG/run"; : > "$W/am.log"; : > "$W/startup-polls"
env -u TIMER_TEST_GETPROP PATH="$W/startup-bin:$PATH" TIMER_STARTUP_POLLS="$W/startup-polls" TIMER_STARTUP_BOOT="$W/booted" \
 TIMER_TEST_SYS="$W/sys" TIMER_TEST_LOGCAT="$W/logcat" TIMER_TEST_AM="$W/am" TIMER_TEST_ONCE=1 TIMER_AM_LOG="$W/am.log" \
 mksh "$PKG/scripts/timer.sh" > "$W/startup.log" 2>&1
check 'production boot completion is sampled at one second, not five' grep -qx 1 "$W/startup-polls"
check 'production startup still closes through the stock request' closed

echo "== timer: $pass passed, $fail failed"
[ "$fail" = 0 ]
