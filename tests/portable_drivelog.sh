#!/bin/bash
# Mock-only tests for the portable USB drive log (simple log, default on).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
W=$(mktemp -d)
trap 'rc=$?; chmod -R u+w "$W" 2>/dev/null || :; rm -rf "$W"; exit $rc' EXIT
fail() { echo "FAIL $1"; exit 1; }
ok() { echo "PASS $1"; }
command -v mksh >/dev/null 2>&1 || { echo 'SKIP portable drive log: mksh missing'; exit 0; }

PKG=$W/pkg/drivelog
mkdir -p "$PKG" "$W/data/nemesis"
cp "$ROOT/tools/portable/drivelog.sh" "$PKG/service.sh"
cp "$ROOT/packages/drive-log/scripts/common.sh" "$ROOT/packages/drive-log/scripts/install-hold.sh" "$PKG/"

USB=$W/usb
MOUNTS=$W/mounts
SYS=$W/sys
mkdir -p "$USB" "$SYS/dev/block" "$SYS/devices/platform/soc/usb1/1-1/host0/target0:0:0/block/sda/sda1"
ln -s ../../devices/platform/soc/usb1/1-1/host0/target0:0:0/block/sda/sda1 "$SYS/dev/block/8:1"
printf 'MAJOR=8\nMINOR=1\nDEVNAME=sda1\nDEVTYPE=partition\nPARTN=1\n' > "$SYS/devices/platform/soc/usb1/1-1/host0/target0:0:0/block/sda/sda1/uevent"
printf '/dev/block/vold/8:1 %s vfat rw,relatime 0 0\n' "$USB" > "$MOUNTS"
printf '100.00 1.00\n' > "$W/uptime"
printf '#!/bin/sh\n[ "$1" = sys.boot_completed ] && echo 1\n' > "$W/getprop"
printf '#!/bin/sh\necho "Filesystem Size Used Free Blksize"\necho "$1 14G 1G 13G 4096"\n' > "$W/df"
printf '#!/bin/sh\nfor a in "$@"; do case "$a" in "Gen5W KR: "*) echo "$a" >> "%s";; esac; done\n' "$W/toasts" > "$W/am"
# -v time format, as on the unit.
cat > "$W/logcat" <<'EOF'
#!/bin/sh
echo "11-26 10:00:00.100 I/Gen5wDrive( 1234): D1|99999999|2|36|5000|600|10|10|0|0"
echo "11-26 10:00:00.200 I/Gen5wDrive( 1234): D1|99999999|3|38|2|1|-3|0|0|0"
echo "11-26 10:00:00.250 I/Gen5wDrive( 1234): D1|99999999|3|42|87|1|0|350|0|1"
echo "11-26 10:00:00.300 I/Gen5wDrive( 1234): not a record"
echo "11-26 10:00:00.400 I/Gen5wWireless( 2222): path=cp5 event=iap2-connected component=5"
echo "11-26 10:00:00.500 I/BTCMService( 3333): connect device 00:11:22:33:44:55"
echo "11-26 10:00:00.600 I/PhoneProjection( 4444): media Title=My Song"
echo "11-26 10:00:00.700 I/WifiService( 5555): SSID=home"
echo "11-26 10:00:00.800 E/AndroidRuntime( 6666): FATAL EXCEPTION: main"
echo "11-26 10:00:00.801 I/CarPlayService( 6666): onSessionFinalized()"
echo "11-26 10:00:00.802 D/ModeManagerService( 6666): getTopPackageName poll"
echo "11-26 10:00:00.803 D/ModeManagerService( 6666): split_screen_status=1"
echo "11-26 10:00:00.804 D/ModeManagerService( 6666): changeMode=115"
echo "11-26 10:00:00.805 I/Gen5wDrive( 6666): D1|99999999|1|40|7|1|0|0|0|0"
echo "11-26 10:00:00.806 I/Gen5wDrive( 6666): D1|99999999|1|41|8|1|99999998|2|7|0"
echo "11-26 10:00:00.807 D/ModeManagerService( 6666): setMode deviceName=private"
echo "11-26 10:00:00.808 V/ModeManagerService( 6666): ChangeModeAndBroadcast() Mode(1->115)"
echo "11-26 10:00:00.809 D/ModeManagerService( 6666): task-stack polling"
echo "11-26 10:00:00.810 D/ModeManagerService( 6666): splitscreen status : true 1"
# A STOCK trap-frame line is about 480 characters; the wire log must not cut it (it used to stop at 300).
_long=$(printf 'k%.0s' $(seq 1 450))
echo "11-26 10:00:00.815 I/Gen5wNavi( 6666): STOCK updateTBTTrapInfoNew idle NaviTbtTrapInfo{$_long,tollGate=7}"
_huge=$(printf 'z%.0s' $(seq 1 900))
echo "11-26 10:00:00.816 I/Gen5wNavi( 6666): HUGE $_huge"
# Periodic bookkeeping the wire ring drops (2026-12-10: these filled 32 MiB in 33 minutes).
echo "11-26 10:00:00.820 D/Iap2SendNotiThread( 1111): run() waiting for a message"
echo "11-26 10:00:00.821 D/Iap2SendNotiThread( 1111): notiType=3 payload=1"
echo "11-26 10:00:00.822 D/SplitScreen( 2222): [ SplitScreenViewConnectivity[APP] ] onConnectivityStatusUpdate album length :226139"
echo "11-26 10:00:00.823 D/SplitScreen( 2222): [ [APP]SplitScreenService ] isSSOsdShowig type = -1, ret = false"
echo "11-26 10:00:00.824 D/SplitScreen( 2222): [ SplitScreenManager ] panel opened"
echo "11-26 10:00:00.825 D/Iap2Service( 3333): transportSendData len=12"
echo "11-26 10:00:00.826 D/Iap2Service( 3333): link up"
echo "11-26 10:00:00.826 D/Iap2Service( 3333): add notiEvent to noti Q(what 81)"
echo "11-26 10:00:00.826 D/Iap2Service( 3333):  Iap2SvcTransportReadDone data.length 28 length 28"
echo "11-26 10:00:00.826 I/TccCarPlay( 4444):  [TccCarPlayCBSession] iAPSendMessage Command Received"
echo "11-26 10:00:00.826 I/TccCarPlay( 4444):  [TccCarPlay] TccCarPlay_iAPSendMessage() : done with (0x00)"
echo "11-26 10:00:00.826 I/TccCarPlay( 4444):  [TccCarPlay] TccCarPlay_iAPSendMessage() : done with (0x05)"
echo "11-26 10:00:00.826 W/SplitScreen( 2222): [ CircleView ] doDraw. bitmap is null"
echo "11-26 10:00:00.826 D/HfDeviceBTCMSppApi( 5555): Valid byte: [B@41c5c0d8"
echo "11-26 10:00:00.826 D/HfDeviceBTCMSppApi( 5555): onTransportReadDone 12"
echo "11-26 10:00:00.826 D/HfDeviceBTCMSppApi( 5555): setSppState : AA status : 2"
for _focus in android android com.android.phone android; do
    echo "11-26 10:00:00.826 I/CarPlay_( 6666): [ DipoService ] isActivityAudioFocusGained() activity: $_focus"
    echo "11-26 10:00:00.826 I/CarPlay_( 6666): [ DipoService ] isActivityAudioFocusGained() isGained:false"
done
echo "11-26 10:00:00.827 I/TccCarPlay( 4444): AudioTinyALSA write 1920"
echo "11-26 10:00:00.828 I/TccCarPlay( 4444): video config 1920x720"
echo "11-26 10:00:00.829 D/BTCMStateMachine( 5555): state check"
echo "11-26 10:00:00.830 I/BTCMStateMachine( 5555): state change"
echo "11-26 10:00:00.831 D/BluetoothHfDevice( 5555): hf poll"
echo "11-26 10:00:00.832 D/BluetoothA2dp( 5555): a2dp poll"
echo "11-26 10:00:00.833 D/BTCMService( 5555): service poll"
echo "11-26 10:00:00.834 D/HfDeviceService( 5555): hf service poll"
# Session-start evidence: pinned in pin-00.log (and still in the wire log).
echo "11-26 10:00:00.840 I/Gen5wDisplay( 915): setup gen=1 rc=0 dyn=1 root=1 uuid=1 ft=18 fc=1 views=1 st=18 sc=1 resp=1 chg=1 beg=1"
echo "11-26 10:00:00.841 W/System.err( 915): Gen5wTrace code=cp.display.state monotonicMs=100 values=3,1,0,1,0,0,1,0"
echo "11-26 10:00:00.842 W/System.err( 915): Gen5wTrace code=cp.display.state monotonicMs=1100 values=3,1,0,1,0,0,1,0"
echo "11-26 10:00:00.843 W/System.err( 915): Gen5wTrace code=cp.display.state monotonicMs=2100 values=3,1,0,1,1,1,1,1"
echo "11-26 10:00:00.844 W/System.err( 915): Gen5wTrace code=cp.audio.start monotonicMs=2200 values=1"
case " $* " in *' libc:F '*) echo '11-26 10:00:00.811 F/libc( 6666): Fatal signal 11 (SIGSEGV) at 0x00000000';; esac
case " $* " in *' DEBUG:I '*) echo '11-26 10:00:00.812 I/DEBUG( 7777): backtrace: #00 pc 00001234 libgen5whook.so';; esac
case " $* " in *' ActivityManager:I '*) echo '11-26 10:00:00.813 I/ActivityManager( 8888): Process com.daudio.app.dipo (pid 6666) has died';; esac
case " $* " in *' lowmemorykiller:I '*) echo '11-26 10:00:00.814 I/lowmemorykiller( 9999): Killing com.daudio.app.dipo';; esac

sleep 3
EOF
chmod +x "$W/getprop" "$W/df" "$W/am" "$W/logcat"

run() { # seconds
    IT_DATA=$W/data DL_USB=$USB DL_MOUNTS=$MOUNTS DL_SYS=$SYS DL_GETPROP=$W/getprop DL_LOGCAT=$W/logcat \
        DL_DF=$W/df DL_AM=$W/am DL_PROC_UPTIME=$W/uptime "$@"
}

# 1. Default on: no marker needed; records and the unfiltered wire log land on the USB.
run timeout 8 mksh "$PKG/service.sh" > "$W/service.log" 2>&1 || true
grep -qx 'drive-log: recording' "$W/service.log" || { cat "$W/service.log"; fail 'records without any marker (default on)'; }
D=$USB/GEN5W-DRIVELOG
grep -qx 'D1|99999999|2|36|5000|600|10|10|0|0' "$D/drive-00.log" || fail 'core record written'
grep -qx 'D1|99999999|3|38|2|1|-3|0|0|0' "$D/drive-00.log" || fail 'navi adapter record (source 3) written'
grep -qx 'D1|99999999|3|42|87|1|0|350|0|1' "$D/drive-00.log" || fail 'stock navi icon change record written'
! grep -q 'not a record' "$D/drive-00.log" "$D/wire-00.log" || fail 'malformed Gen5wDrive line dropped'
grep -q 'event=iap2-connected' "$D/wire-00.log" || fail 'wireless tag line kept'
grep -q 'onSessionFinalized' "$D/wire-00.log" || fail 'CarPlayService lifecycle kept'
! grep -q 'getTopPackageName poll' "$D/wire-00.log" || fail 'mode polling noise dropped'
grep -q 'split_screen_status=1' "$D/wire-00.log" || fail 'split status kept'
grep -q 'ChangeModeAndBroadcast' "$D/wire-00.log" || fail 'verbose mode change kept'
grep -q 'splitscreen status : true 1' "$D/wire-00.log" || fail 'stock split message kept'
! grep -q 'task-stack polling' "$D/wire-00.log" || fail 'unrelated mode chatter dropped'
grep -q 'changeMode=115'  "$D/wire-00.log" || fail 'mode change kept'
grep -q 'deviceName=private' "$D/wire-00.log" || fail 'mode lines kept unfiltered'
grep -qx 'D1|99999999|1|40|7|1|0|0|0|0' "$D/drive-00.log" || fail 'finalize event accepted'
grep -qx 'D1|99999999|1|41|8|1|99999998|2|7|0' "$D/drive-00.log" || fail 'handover event accepted'
grep -q 'FATAL EXCEPTION'  "$D/wire-00.log" || fail 'crash line kept'
grep -q 'Fatal signal 11' "$D/wire-00.log" || fail 'native fatal signal requested and kept'
grep -q 'backtrace: #00 pc' "$D/wire-00.log" || fail 'native backtrace requested and kept'
grep -q 'has died' "$D/wire-00.log" || fail 'process death requested and kept'
grep -q 'Killing com.daudio.app.dipo' "$D/wire-00.log" || fail 'low memory death requested and kept'
grep -q '00:11:22:33:44:55' "$D/wire-00.log" || fail 'MAC address line kept (no privacy filter)'
grep -qi 'title=' "$D/wire-00.log" || fail 'media title line kept'
grep -qi 'ssid' "$D/wire-00.log" || fail 'SSID line kept'
grep -q 'USB에 주행 로그 기록 중' "$W/toasts" || fail 'start toast shown'
grep -q 'tollGate=7}' "$D/wire-00.log" || fail 'a 500-character stock trap line is kept whole'
_hl=$(grep -a 'HUGE' "$D/wire-00.log" | head -1)
[ "${#_hl}" -eq 700 ] || fail "an oversized wire line is cut at 700 characters, got ${#_hl}"
ok 'default-on recording: numeric records + wire log on the USB'

# 1b. Periodic bookkeeping is dropped from the wire ring; the same tags' real events stay.
for _noise in 'run() waiting for a message' 'SplitScreenViewConnectivity' 'isSSOsdShowig' 'transportSendData' \
    'add notiEvent to noti Q' 'Iap2SvcTransportReadDone' 'iAPSendMessage Command Received' 'done with (0x00)' \
    'CircleView' 'Valid byte' 'AudioTinyALSA' 'D/BTCMStateMachine' 'D/BluetoothHfDevice' 'D/BluetoothA2dp' 'D/BTCMService' 'D/HfDeviceService'; do
    ! grep -qF "$_noise" "$D/wire-00.log" || fail "wire log drops: $_noise"
done
grep -q 'notiType=3 payload=1' "$D/wire-00.log" || fail 'Iap2SendNotiThread notiType line kept'
grep -q 'SplitScreenManager \] panel opened' "$D/wire-00.log" || fail 'other SplitScreen lines kept'
grep -q 'transportSendData' "$W/logcat" || fail 'fixture sanity: noise lines exist'
grep -q 'D/Iap2Service( 3333): link up' "$D/wire-00.log" || fail 'other Iap2Service lines kept'
grep -q 'TccCarPlay( 4444): video config 1920x720' "$D/wire-00.log" || fail 'other TccCarPlay lines kept'
grep -q 'I/BTCMStateMachine( 5555): state change' "$D/wire-00.log" || fail 'info-level BT lines kept'
grep -qF 'done with (0x05)' "$D/wire-00.log" || fail 'a failed iAP2 send keeps its code'
[ "$(grep -c 'isActivityAudioFocusGained() activity:' "$D/wire-00.log")" = 3 ] || fail 'audio focus activity kept once per change'
[ "$(grep -c 'isActivityAudioFocusGained() isGained:' "$D/wire-00.log")" = 1 ] || fail 'unchanged audio focus answer kept once'
ok 'wire ring drops periodic bookkeeping only'

# 1c. The pin ring holds session-start/display evidence, written once per change.
grep -q -- '-- drive-log start uptime_ms=' "$D/pin-00.log" || fail 'pin ring start marker'
grep -q -- '-- drive-log start uptime_ms=' "$D/wire-00.log" || fail 'wire ring start marker'
grep -q 'setup gen=1 rc=0 dyn=1 root=1 uuid=1 ft=18 fc=1 views=1' "$D/pin-00.log" || fail 'setup line pinned'
grep -q 'event=iap2-connected' "$D/pin-00.log" || fail 'wireless event pinned'
grep -q 'onSessionFinalized' "$D/pin-00.log" || fail 'CarPlayService lifecycle pinned'
grep -q 'code=cp.audio.start' "$D/pin-00.log" || fail 'cp.* trace pinned'
[ "$(grep -c 'code=cp.display.state' "$D/pin-00.log")" = 2 ] || fail 'cp.display.state pinned once per change (3 lines, 2 distinct values)'
[ "$(grep -c 'code=cp.display.state' "$D/wire-00.log")" = 3 ] || fail 'wire ring keeps every cp.display.state line'
grep -q 'setSppState' "$D/pin-00.log" || fail 'Bluetooth SPP state pinned'
! grep -q 'Valid byte\|onTransportReadDone' "$D/pin-00.log" || fail 'per-read SPP lines are not pinned'
grep -q 'onTransportReadDone 12' "$D/wire-00.log" || fail 'SPP read size kept in the wire ring'
! grep -q 'tollGate=7' "$D/pin-00.log" || fail 'navigation lines are not pinned'
! grep -q 'FATAL EXCEPTION' "$D/pin-00.log" || fail 'crashes are not pinned'
ok 'pin ring keeps session-start evidence'


# 2. Restart appends after the stored cursor instead of truncating.
before=$(wc -l < "$D/drive-00.log")
run timeout 6 mksh "$PKG/service.sh" > "$W/service.log" 2>&1 || true
after=$(wc -l < "$D/drive-00.log")
[ "$after" -gt "$before" ] || fail 'second run appends'
ok 'restart appends to the existing ring'

# 3. Wire ring rotates within its bound.
rm -rf "$D"
run env DL_TESTING=1 DL_SEGMENT_BYTES_OVERRIDE=120 DL_WIRE_SEGMENTS_OVERRIDE=2 timeout 6 mksh "$PKG/service.sh" > "$W/service.log" 2>&1 || true
[ -f "$D/wire-01.log" ] || fail 'wire ring rotated'
[ ! -e "$D/wire-02.log" ] || fail 'wire ring bounded to its segment count'
[ -f "$D/pin-01.log" ] || fail 'pin ring rotated'
[ ! -e "$D/pin-02.log" ] || fail 'pin ring bounded to its segment count'
ok 'rings rotate and stay bounded'

# 4. GEN5W-LOG-OFF on the USB: nothing written, no toast.
rm -rf "$D" "$W/toasts"
: > "$USB/GEN5W-LOG-OFF"
run timeout 6 mksh "$PKG/service.sh" > "$W/service.log" 2>&1 || true
[ ! -e "$D" ] || fail 'LOG-OFF USB not written'
[ ! -e "$W/toasts" ] || fail 'no toast for an opted-out USB'
rm -f "$USB/GEN5W-LOG-OFF"
ok 'GEN5W-LOG-OFF turns the log off for that USB'

# 4b. UI marker gen5wkr.ui-drivelog-off turns the log off cleanly too.
rm -rf "$D" "$W/toasts"
: > "$W/data/nemesis/gen5wkr.ui-drivelog-off"
run timeout 5 mksh "$PKG/service.sh" > "$W/service.log" 2>&1 || true
[ ! -e "$D" ] || fail 'ui-drivelog-off wrote log dir'
rm -f "$W/data/nemesis/gen5wkr.ui-drivelog-off"
ok 'gen5wkr.ui-drivelog-off turns the log off'

# 5. No USB mounted: silent wait, no toast.
: > "$MOUNTS"
run timeout 6 mksh "$PKG/service.sh" > "$W/service.log" 2>&1 || true
[ ! -e "$W/toasts" ] || fail 'no toast without a USB'
grep -q 'waiting: USB not verified reason=unmounted' "$W/service.log" || fail 'logs the unmounted wait'
ok 'no USB: waits silently'

# 6. Install hold: the service exits immediately during a held install.
printf '/dev/block/vold/8:1 %s vfat rw,relatime 0 0\n' "$USB" > "$MOUNTS"
: > "$W/data/nemesis/gen5wkr.noreboot"
if [ -r /proc/sys/kernel/random/boot_id ]; then
    cat /proc/sys/kernel/random/boot_id > "$W/data/nemesis/gen5wkr.install-hold"
    rm -rf "$D"
    run timeout 6 mksh "$PKG/service.sh" > "$W/service.log" 2>&1 || true
    [ ! -e "$D" ] || fail 'held install: nothing written'
    ok 'install hold defers the service'
fi

# 7. Unmount or read-only remount during shutdown must not spam stderr or trigger the write-error toast.
rm -rf "$D" "$W/toasts" "$W/data/nemesis/gen5wkr.noreboot" "$W/data/nemesis/gen5wkr.install-hold"
printf '/dev/block/vold/8:1 %s vfat ro,relatime 0 0\n' "$USB" > "$MOUNTS"
chmod 555 "$USB"
# root (CI) ignores mode bits: make the directory read-only for real.
_ro=0
if [ "$(id -u)" = 0 ]; then
    mount --bind "$USB" "$USB" && mount -o remount,ro,bind "$USB" || fail 'root cannot make the test USB read-only'
    _ro=1
fi
run timeout 5 mksh "$PKG/service.sh" > "$W/service.log" 2>&1 || true
[ "$_ro" = 0 ] || umount "$USB" || fail 'cannot unmount the read-only test USB'
chmod 755 "$USB"
! grep -q "can't create\|Permission denied" "$W/service.log" || fail "raw shell error leaked on RO USB: $(cat "$W/service.log")"
! grep -q "USB에 쓸 수 없음" "${W}/toasts" 2>/dev/null || fail "RO USB triggered spurious write-error toast"
grep -q 'stopped: USB mounted read-only' "$W/service.log" || fail "RO USB stop note missing: $(cat "$W/service.log")"
ok 'read-only USB stops quietly without spurious shell stderr or toast'

# 8. B11: Missing sed in PATH and failing snapshot must NEVER abort drive/wire logging.
rm -rf "$D" "$W/toasts"
printf '/dev/block/vold/8:1 %s vfat rw,relatime 0 0\n' "$USB" > "$MOUNTS"
mkdir -p "$W/nosed-bin"
for cmd in sleep cat mkdir rm chmod ln ls grep renice; do
    p=$(command -v "$cmd" 2>/dev/null || true)
    [ -n "$p" ] && ln -sf "$p" "$W/nosed-bin/$cmd"
done
ln -sf "$W/getprop" "$W/nosed-bin/getprop"
ln -sf "$W/df" "$W/nosed-bin/df"
ln -sf "$W/am" "$W/nosed-bin/am"
ln -sf "$W/logcat" "$W/nosed-bin/logcat"
printf '#!/bin/sh\ni=0\nwhile [ $i -lt 250 ]; do echo "line-$i"; i=$((i+1)); done\n' > "$W/nosed-bin/iptables"
chmod +x "$W/nosed-bin/iptables"
ln -sf "$(command -v mksh)" "$W/nosed-bin/mksh"
TIMEOUT_BIN=$(command -v timeout)
PATH="$W/nosed-bin" run "$TIMEOUT_BIN" 6 "$W/nosed-bin/mksh" "$PKG/service.sh" > "$W/service.log" 2>&1 || true
[ -f "$D/aa-diag-latest.txt" ] || { cat "$W/service.log"; fail 'snapshot file created without sed'; }
snap_lines=$(wc -l < "$D/aa-diag-latest.txt")
[ "$snap_lines" -le 220 ] || fail "snapshot lines not bounded without sed: $snap_lines"
grep -qx 'D1|99999999|2|36|5000|600|10|10|0|0' "$D/drive-00.log" || fail 'drive log recorded without sed'
grep -q 'event=iap2-connected' "$D/wire-00.log" || fail 'wire log recorded without sed'
rm -rf "$D"
mkdir -p "$D"
printf 'gen5w-drive-log-v2\n' > "$D/.owner"
mkdir "$D/aa-diag-latest.txt"
PATH="$W/nosed-bin" run "$TIMEOUT_BIN" 6 "$W/nosed-bin/mksh" "$PKG/service.sh" > "$W/service.log" 2>&1 || true
grep -qx 'D1|99999999|2|36|5000|600|10|10|0|0' "$D/drive-00.log" || fail 'drive log survives failing snapshot'
grep -q 'event=iap2-connected' "$D/wire-00.log" || fail 'wire log survives failing snapshot'
ok 'missing sed and non-fatal snapshot failure keep drive/wire logging alive'

echo 'portable drive log: all tests passed'
