#!/system/bin/sh
# Portable USB drive log (simple log, on by default).
# While a verified removable USB is mounted at /storage/usb0 this records, on
# that USB only, under GEN5W-DRIVELOG/:
#   drive-NN.log  numeric Gen5wDrive records (HUD, ownership, connection events)
#   wire-NN.log   the wireless/projection/navigation tags, minus periodic bookkeeping (see DL_WIRE_SEGMENTS)
#   pin-NN.log    CarPlay display/negotiation and connection lines, kept apart so they outlive the wire ring
# Nothing is written to internal storage. A USB with GEN5W-LOG-OFF (or the older
# GEN5W-DEBUG-OFF) in its root is never written. The detailed full log is the
# separate debug switch in the in-car UI (debug.sh).
# Background work yields the CPU to Android (see debug.sh).
renice 10 $$ >/dev/null 2>&1
HOLD_SCRIPT=${0%/*}/install-hold.sh
. "$HOLD_SCRIPT"
install_hold && exit 0
SCRIPT_DIR=${0%/*}
[ "$SCRIPT_DIR" != "$0" ] || SCRIPT_DIR=.
. "$SCRIPT_DIR/common.sh"
USB=${DL_USB:-/storage/usb0}
# /proc/mounts is a symlink on Android 4.4; the table guard refuses symlinks.
MOUNTS=${DL_MOUNTS:-/proc/self/mounts}
SYS=${DL_SYS:-/sys}
GETPROP=${DL_GETPROP:-getprop}
LOGCAT=${DL_LOGCAT:-logcat}
DF=${DL_DF:-df}
AM=${DL_AM:-am}
NEMDIR=${IT_DATA:-/data}/nemesis
DL_DIR=GEN5W-DRIVELOG
# The 2026-12-10 18:42-19:16 drive wrote 278,495 lines / 33.3 MB, so 32 x 1 MB held only 33 minutes
# (the 0.3.126 note that said "about 90 minutes" was wrong). Iap2SendNotiThread bookkeeping (33 %),
# SplitScreenViewConnectivity/isSSOsdShowig polling (20 %), Bluetooth debug twins (12 %) and Iap2Service
# transportSendData / audio-thread lines filled the ring. The drops below keep 11.1 MB of those 33.3 MB
# (same drive replayed through the same rules), i.e. about 100 minutes for 32 segments.
DL_WIRE_SEGMENTS=32
# Session-start and display evidence goes to its own small ring (pin-NN.log) so the CarPlay/SETUP lines
# written once per connection are not rotated out of the wire ring minutes later. The same 2026-12-10 drive
# would have put about 150 KB per 33 minutes there, so 2 segments hold several hours of driving.
DL_PIN_SEGMENTS=2
# A full STOCK updateTBTTrapInfoNew line is about 480 characters; 300 cut off speedLimitType/Unit, warningZone*
# and tollGate* in the 2026-12-10 logs.
DL_WIRE_LINE=700
# Free space is read once per this many written lines (df is a process spawn).
DL_FREE_EVERY=200
if [ "${DL_TESTING:-0}" = 1 ]; then
    DL_WIRE_SEGMENTS=${DL_WIRE_SEGMENTS_OVERRIDE:-$DL_WIRE_SEGMENTS}
    DL_FREE_EVERY=${DL_FREE_EVERY_OVERRIDE:-$DL_FREE_EVERY}
fi
# Our tags, the stock wireless/projection tags, crashes. Everything else silent.
# V039 CarPlayLogger.java:8 uses CarPlayService (CarPlay_ does not match).
# Stock tags: SplitScreenManager.java:109; ModeManagerService.java:323,12737-12740;
# MicomAudioService.java:149; PgsService.java:111; CameraEventLogger.java:9;
# Iap2SendNotiThread.java:19; MobisExternalCommunicator.java:158.
# RightScreenHome (split INFO panel) logs as SplitScreen (t/a.java:65-80, t/b.java:55-70)
# and SplitScreenBase (k/r.java:1397).
# Camera / BT delete / BT music (Codex-8 audit): RearCamera CameraPreviewReceiver/Launcher
# (RearCamera-Receiver, RearCamera-App), HKMC_BtSettings BluetoothDeleteDevicesActivity,
# PhoneProjection WirelessPhoneProjectionService (getSimpleName tag).
DL_FILTER='Gen5wDrive:I Gen5wDisplay:I Gen5wCore:V Gen5wNavi:V Gen5wWireless:V gen5w-wireless:V PhoneProjection:V AAProjection:V GalReceiver:V GPM:V Gen5wPortable:I Iap2Service:V CarPlay_:V CarPlayService:V DipoService:D SplitScreenManager:D SplitScreen:D SplitScreenBase:D ModeManagerService:V MicomAudioService:I PgsService:I CameraEventLogger:I Iap2SendNotiThread:D MobisExternalCommunicator:D DiPOManager:V BTCMService:V BTCMStateMachine:V HfDeviceService:V BluetoothHfDevice:V A2dpStateMachine:V BluetoothA2dp:D BluetoothManagerService:I BluetoothDeleteDevicesActivity:I WirelessPhoneProjectionService:V HfDeviceBTCMSppApi:V BluetoothSocket:V BluetoothServerSocket:V RearCamera-App:I RearCamera-Receiver:I WifiService:I WifiStateMachine:I SoftapController:V NetworkManagementService:I Tethering:I iAP2:V IAP2:V AndroidRuntime:E libc:F DEBUG:I ActivityManager:I lowmemorykiller:I dalvikvm:W TccCarPlay:I TccCarPlay_iAP:I System.err:W *:S'

if [ -n "${DL_GETPROP:-}" ] || [ "${DL_TESTING:-0}" = 1 ]; then
    until [ "$("$GETPROP" sys.boot_completed 2>/dev/null)" = 1 ]; do sleep 5; done
else
    gen5w_bid= gen5w_m= gen5w_elapsed=0 gen5w_n=0 gen5w_line= gen5w_l1= gen5w_rest= gen5w_waited=0
    IFS= read -r gen5w_bid < /proc/sys/kernel/random/boot_id 2>/dev/null || gen5w_bid=
    while :; do
        gen5w_m=
        [ -r /data/nemesis/gen5wkr.boot-ready ] && [ ! -L /data/nemesis/gen5wkr.boot-ready ] && IFS= read -r gen5w_m < /data/nemesis/gen5wkr.boot-ready 2>/dev/null || gen5w_m=
        [ -n "$gen5w_bid" ] && [ "$gen5w_m" = "$gen5w_bid" ] && break
        if [ "$gen5w_elapsed" -gt 0 ] && [ $((gen5w_elapsed % 30)) = 0 ]; then
            [ "$("$GETPROP" sys.boot_completed 2>/dev/null)" = 1 ] && break
        fi
        sleep 10; gen5w_elapsed=$((gen5w_elapsed + 10))
    done
    while IFS= read -r gen5w_line; do case "$gen5w_line" in processor*) gen5w_n=$((gen5w_n+1));; esac; done < /proc/cpuinfo 2>/dev/null
    [ "$gen5w_n" -gt 0 ] || gen5w_n=1
    while [ "$gen5w_waited" -lt 600 ]; do
        IFS=' ' read -r gen5w_l1 gen5w_rest < /proc/loadavg 2>/dev/null || break
        gen5w_l1=${gen5w_l1%%.*}
        case "$gen5w_l1" in ''|*[!0-9]*) break;; esac
        [ "$gen5w_l1" -ge $((gen5w_n * 2)) ] || break
        sleep 10; gen5w_waited=$((gen5w_waited + 10))
    done
    [ "$gen5w_waited" = 0 ] || sleep 45
    unset gen5w_bid gen5w_m gen5w_elapsed gen5w_n gen5w_line gen5w_l1 gen5w_rest gen5w_waited
fi

_dl_note=
dl_note() {
    [ "$1" != "$_dl_note" ] || return 0
    _dl_note=$1
    print -r -- "drive-log: $1"
}
dl_toast() {
    "$AM" broadcast -a com.hkmc.intent.action.TOAST -e com.hkmc.intent.extra.TOAST_MESSAGE "Gen5W KR: $1" --ez com.hkmc.intent.extra.TOAST_POPUPSHOWING true >/dev/null 2>&1 || :
}
# Default on; an explicit marker on the USB or in UI flags turns it off.
dl_enabled() {
    [ ! -e "$NEMDIR/gen5wkr.ui-drivelog-off" ] && [ ! -L "$NEMDIR/gen5wkr.ui-drivelog-off" ] || return 1
    [ -d "$1" ] && [ ! -L "$1" ] || return 1
    [ ! -e "$1/GEN5W-LOG-OFF" ] && [ ! -L "$1/GEN5W-LOG-OFF" ] || return 1
    [ ! -e "$1/GEN5W-DEBUG-OFF" ] && [ ! -L "$1/GEN5W-DEBUG-OFF" ] || return 1
}
# Drops any line that could carry an identifier or media text. Builtins only:
# an external grep would block-buffer and lose the newest lines on unplug.
dl_seg_name() {
    case "$2" in [0-9]) print -r -- "$DL_DIR/$1-0$2.log";; *) print -r -- "$DL_DIR/$1-$2.log";; esac
}
# The same name without a command substitution. $(...) forks, and the writer runs once per logged line;
# the 2026-12-10 wire log lost about 7% of the app's own lines while the reader (niced, one fork per
# helper call) lagged behind bursts of the car's debug tags.
dl_seg_set() {
    case "$2" in [0-9]) _dl_seg="$DL_DIR/$1-0$2.log";; *) _dl_seg="$DL_DIR/$1-$2.log";; esac
}
# dl_uptime_ms for the per-line path: sets _dl_up instead of printing, so no subshell is forked.
dl_uptime_set() {
    _dl_uptime_file=${DL_PROC_UPTIME:-/proc/uptime}
    [ -f "$_dl_uptime_file" ] && [ ! -L "$_dl_uptime_file" ] || return 1
    IFS=' ' read -r _dl_value _dl_rest < "$_dl_uptime_file" || return 1
    case "$_dl_value" in *.*) _dl_seconds=${_dl_value%%.*}; _dl_fraction=${_dl_value#*.};;
        *) _dl_seconds=$_dl_value; _dl_fraction=0;; esac
    dl_number "$_dl_seconds" || return 1
    case "$_dl_fraction" in ''|*[!0-9]*) return 1;; esac
    _dl_fraction=${_dl_fraction}000
    _dl_fraction=${_dl_fraction%${_dl_fraction#???}}
    _dl_up=${_dl_seconds}${_dl_fraction}
}
# Ring state lives in shell variables; the cursor file only survives restarts.
dl_ring_open() { # kind segments -> sets _dl_<kind>_cursor/_size
    typeset kind=$1 segs=$2 cursor=0 file size=0 line
    if [ -f "$DL_DIR/.$kind" ] && [ ! -L "$DL_DIR/.$kind" ]; then
        IFS= read -r cursor < "$DL_DIR/.$kind" || cursor=0
    fi
    dl_number "$cursor" && [ "$cursor" -lt "$segs" ] || cursor=0
    file=$(dl_seg_name "$kind" "$cursor")
    [ ! -L "$file" ] || return 1
    if [ -f "$file" ]; then
        line=$(LC_ALL=C ls -ln "$file" 2>/dev/null) || return 1
        size=$(dl_size_from_ls "$line") || return 1
    elif [ -e "$file" ]; then return 1
    fi
    eval "_dl_${kind}_cursor=\$cursor _dl_${kind}_size=\$size _dl_${kind}_segs=\$segs"
}
dl_ring_write() { # kind text
    typeset kind=$1 text=$2 cursor size segs file len
    eval "cursor=\$_dl_${kind}_cursor size=\$_dl_${kind}_size segs=\$_dl_${kind}_segs"
    len=$((${#text} + 1))
    if [ $((size + len)) -gt "$DL_SEGMENT_BYTES" ]; then
        cursor=$(((cursor + 1) % segs))
        print -r -- "$cursor" > "$DL_DIR/.$kind" 2>/dev/null || return 1
        dl_seg_set "$kind" "$cursor"; file=$_dl_seg
        [ ! -L "$file" ] || return 1
        : > "$file" 2>/dev/null || return 1
        size=0
    else
        dl_seg_set "$kind" "$cursor"; file=$_dl_seg
    fi
    print -r -- "$text" >> "$file" 2>/dev/null || return 1
    size=$((size + len))
    eval "_dl_${kind}_cursor=\$cursor _dl_${kind}_size=\$size"
}
dl_mount_ro() {
    typeset _s _m _t _opts _rest
    [ -f "$MOUNTS" ] && [ ! -L "$MOUNTS" ] || return 1
    while IFS=' ' read -r _s _m _t _opts _rest; do
        [ "$_m" = "$1" ] || continue
        case ",$_opts," in *,ro,*) return 0;; esac
    done < "$MOUNTS"
    return 1
}
dl_prepare_dir() {
    [ ! -L "$DL_DIR" ] || return 1
    if [ ! -e "$DL_DIR" ]; then
        mkdir "$DL_DIR" 2>/dev/null || return 1
        print -r -- 'gen5w-drive-log-v2' > "$DL_DIR/.owner" 2>/dev/null || return 1
    fi
    [ -d "$DL_DIR" ] && [ -f "$DL_DIR/.owner" ] && [ ! -L "$DL_DIR/.owner" ] || return 1
    case "$(cat "$DL_DIR/.owner" 2>/dev/null)" in gen5w-drive-log-v1|gen5w-drive-log-v2) ;; *) return 1;; esac
}
dl_bounded() {
    typeset max=$1 n=0 line
    while IFS= read -r line; do
        print -r -- "$line"
        n=$((n + 1))
        [ "$n" -lt "$max" ] || break
    done
    return 0
}
dl_snapshot() {
    typeset file=$1
    [ ! -L "$file" ] || return 1
    [ ! -e "$file" ] || [ -f "$file" ] || return 1
    {
        print -r -- 'gen5w-aa-diag-v1'
        print -r -- '--- iptables -S (bounded) ---'
        iptables -S 2>/dev/null | dl_bounded 200
        print -r -- '--- ip addr (bounded) ---'
        ip addr 2>/dev/null | dl_bounded 120
        print -r -- '--- dumpsys wifi (bounded) ---'
        dumpsys wifi 2>/dev/null | dl_bounded 240
    } > "$file" 2>/dev/null || return 1
}

_dl_toasted=
dl_note started
while :; do
    if ! dl_enabled "$USB"; then dl_note 'waiting: no USB, or GEN5W-LOG-OFF on it'; sleep 5; continue; fi
    _dl_identity=$(dl_mount_info "$USB" "$MOUNTS" "$SYS")
    case "$_dl_identity" in
        '!'*|'')
            _dl_reason=${_dl_identity#!}
            # No USB plugged in is the normal state; only a USB that is present
            # but cannot be verified is worth a notice.
            case "$_dl_reason" in
                unmounted|no-usb-directory) :;;
                *) [ "$_dl_toasted" = "$_dl_reason" ] || { _dl_toasted=$_dl_reason; dl_toast "USB 로그 대기 - USB 확인 안 됨 ($_dl_reason)"; };;
            esac
            dl_note "waiting: USB not verified reason=$_dl_reason"; sleep 5; continue;;
    esac
    _dl_source=${_dl_identity%%\|*}
    _dl_path=${_dl_identity##*\|}
    (
        # Pin the verified mount as cwd so writes never land under the bare mount point.
        cd "$_dl_path" || exit 2
        _dl_after_cd=$(dl_mount_info "$USB" "$MOUNTS" "$SYS") || exit 5
        [ "$_dl_after_cd" = "$_dl_identity" ] && dl_enabled "$USB" || exit 5
        _dl_start_uptime=$(dl_uptime_ms) || exit 2
        dl_prepare_dir || exit 2
        dl_snapshot "$DL_DIR/aa-diag-latest.txt" || dl_note 'snapshot skipped (non-fatal)'
        dl_ring_open drive "$DL_SEGMENTS" || exit 2
        dl_ring_open wire "$DL_WIRE_SEGMENTS" || exit 2
        dl_ring_open pin "$DL_PIN_SEGMENTS" || exit 2
        _dl_free=$(DL_DF="$DF" dl_free_kb "$_dl_path" "$_dl_source") || exit 3
        [ "$_dl_free" -ge "$DL_MIN_FREE_KB" ] || exit 3
        print -r -- 'drive-log: recording'
        dl_toast 'USB에 주행 로그 기록 중 (끄기: USB에 GEN5W-LOG-OFF 파일)'
        # Marks where one recording starts, in both rings, so a reader can tell which lines belong to which boot.
        _dl_marker="-- drive-log start uptime_ms=$_dl_start_uptime $(date '+%m-%d %H:%M:%S' 2>/dev/null)"
        dl_ring_write pin "$_dl_marker" || exit 4
        dl_ring_write wire "$_dl_marker" || exit 4
        _dl_pin_last= _dl_focus= _dl_focus_act= _dl_focus_pkg= _dl_focus_got=
        _dl_lines=0 _dl_checked=${_dl_start_uptime%???}
        # DL_FILTER is split into arguments; never glob-expand its '*:S'.
        set -f
        # -v time keeps the wall clock on wire lines; Gen5wDrive records carry uptime.
        "$LOGCAT" -v time -b main -b system $DL_FILTER 2>/dev/null | while :; do
            dl_uptime_set || exit 5
            _dl_wait_start=$_dl_up
            _dl_line=
            if IFS= read -t 2 -r _dl_line; then
                # Re-verify the mount once per uptime second, not per line.
                dl_uptime_set || exit 5
                _dl_now_ms=$_dl_up
                if [ "${_dl_now_ms%???}" != "$_dl_checked" ]; then
                    dl_enabled "$USB" || exit 5
                    _dl_now=$(dl_mount_info "$USB" "$MOUNTS" "$SYS") || exit 5
                    [ "$_dl_now" = "$_dl_identity" ] || exit 5
                    _dl_checked=${_dl_now_ms%???}
                fi
                case "$_dl_line" in
                    *'/Gen5wDrive('*)
                        _dl_record=${_dl_line#*): }
                        dl_validate_record "$_dl_record" || continue
                        dl_record_after "$_dl_start_uptime" "$_dl_record" || continue
                        dl_ring_write drive "$_dl_record" || exit 4;;
                    *)
                        # V039 ModeManagerService.java:6263,7129,12737-12740: mode changes and split status.
                        # Preserve split status and mode transitions before dropping polls.
                        case "$_dl_line" in
                            *'/ModeManagerService('*split_screen_status*|*'/ModeManagerService('*'splitscreen status'*|*'/ModeManagerService('*changeMode*|*'/ModeManagerService('*ChangeMode*|*'/ModeManagerService('*notifyModeChanged*|*'/ModeManagerService('*'mode change'*|*'/ModeManagerService('*setMode*|*'W/ModeManagerService('*|*'E/ModeManagerService('*) ;;
                            *'/ModeManagerService('*getTopPackageName*|*'/ModeManagerService('*getCurrentMode*|*'/ModeManagerService('*getTopActivity*) continue;;
                            *'/ModeManagerService('*) continue;;
                        esac
                        # Bookkeeping that filled the ring in 33 minutes (see DL_WIRE_SEGMENTS). Every pattern
                        # below was counted in the 2026-12-10 drive; nothing in it carried a decision.
                        case "$_dl_line" in
                            *'/Iap2SendNotiThread('*) case "$_dl_line" in *notiType*) ;; *) continue;; esac;;
                            *'/SplitScreen('*) case "$_dl_line" in *SplitScreenViewConnectivity*|*isSSOsdShowig*|*'CircleView ] doDraw. bitmap is null'*) continue;; esac;;
                            # 2026-12-20..23 drives: these iAP2 echoes were 24% of the wire ring. dispatchNotiMsg
                            # (notiType) and the iAPSendMessage size line stay; a failed send keeps its code.
                            *'/Iap2Service('*) case "$_dl_line" in *transportSendData*|*'add notiEvent to noti Q'*|*Iap2SvcTransportReadDone*) continue;; esac;;
                            *'/TccCarPlay('*) case "$_dl_line" in *AudioTinyALSA*|*'iAPSendMessage Command Received'*|*'iAPSendMessage() : done with (0x00)'*) continue;; esac;;
                            # 87% of the pin ring in the same drives: one line per received byte block, no content.
                            *'/HfDeviceBTCMSppApi('*'Valid byte'*) continue;;
                            # Three lines per focus query, 7% of the ring: keep only a changed answer.
                            *'/CarPlay_('*'isActivityAudioFocusGained() '*)
                                _dl_focus=${_dl_line##*'isActivityAudioFocusGained() '}
                                case "$_dl_focus" in
                                    activity:*) [ "$_dl_focus" != "$_dl_focus_act" ] || continue; _dl_focus_act=$_dl_focus;;
                                    focusedPackageName:*) [ "$_dl_focus" != "$_dl_focus_pkg" ] || continue; _dl_focus_pkg=$_dl_focus;;
                                    isGained:*) [ "$_dl_focus" != "$_dl_focus_got" ] || continue; _dl_focus_got=$_dl_focus;;
                                esac;;
                            *' D/BTCMStateMachine('*|*' V/BTCMStateMachine('*|*' D/BTCMService('*|*' V/BTCMService('*) continue;;
                            *' D/HfDeviceService('*|*' V/HfDeviceService('*|*' D/BluetoothHfDevice('*|*' V/BluetoothHfDevice('*) continue;;
                            *' D/BluetoothA2dp('*|*' V/BluetoothA2dp('*) continue;;
                        esac
                        # Session-start evidence also goes to the small pin ring, which the wire ring's churn
                        # cannot rotate away (the 2026-12-10 ring began 4 minutes after the CarPlay session did).
                        case "$_dl_line" in
                            *'/HfDeviceBTCMSppApi('*'BEGIN mConnectedThread mSocket'*|*'/HfDeviceBTCMSppApi('*broadcastSppInPutStreamChanged*|*'/HfDeviceBTCMSppApi('*onTransportReadDone*) ;;
                            *'Gen5wTrace code=cp.display.state '*)
                                # One line per second while nothing changes: keep only the changes.
                                _dl_pin_vals=${_dl_line##*values=}
                                if [ "$_dl_pin_vals" != "$_dl_pin_last" ]; then
                                    _dl_pin_last=$_dl_pin_vals
                                    dl_ring_write pin "${_dl_line:0:$DL_WIRE_LINE}" || exit 4
                                fi;;
                            *'/Gen5wDisplay('*|*'Gen5wTrace code=cp.'*|*'/Gen5wWireless('*|*'/CarPlayService('*|*'/AAProjection('*|*'/Gen5wPortable('*|*'/Gen5wCore('*|*'/HfDeviceBTCMSppApi('*)
                                dl_ring_write pin "${_dl_line:0:$DL_WIRE_LINE}" || exit 4;;
                        esac
                        dl_ring_write wire "${_dl_line:0:$DL_WIRE_LINE}" || exit 4;;
                esac
                _dl_lines=$((_dl_lines + 1))
                if [ "$_dl_lines" -ge "$DL_FREE_EVERY" ]; then
                    _dl_lines=0
                    _dl_free=$(DL_DF="$DF" dl_free_kb "$_dl_path" "$_dl_source") || exit 3
                    [ "$_dl_free" -ge "$DL_MIN_FREE_KB" ] || exit 3
                fi
            else
                _dl_wait_end=$(dl_uptime_ms) || exit 5
                dl_read_timeout "$_dl_wait_start" "$_dl_wait_end" || exit 6
                dl_enabled "$USB" || exit 5
                _dl_idle_mount=$(dl_mount_info "$USB" "$MOUNTS" "$SYS") || exit 5
                [ "$_dl_idle_mount" = "$_dl_identity" ] || exit 5
                _dl_checked=${_dl_wait_end%???}
            fi
        done
    )
    _dl_rc=$?
    _dl_note= _dl_toasted=
    if [ "$_dl_rc" = 2 ] || [ "$_dl_rc" = 4 ]; then
        if [ -n "$("$GETPROP" sys.powerctl 2>/dev/null)" ]; then
            _dl_rc=7
        elif ! dl_mount_info "$USB" "$MOUNTS" "$SYS" >/dev/null 2>&1; then
            _dl_rc=5
        elif dl_mount_ro "$_dl_path" || dl_mount_ro "$USB"; then
            _dl_rc=8
        fi
    fi
    case "$_dl_rc" in
        2) dl_note 'stopped: cannot prepare GEN5W-DRIVELOG on the USB';;
        3) dl_note 'stopped: USB free space unknown or below 64 MiB';;
        4) dl_note 'stopped: write to USB failed';;
        5) dl_note 'stopped: USB removed, changed or turned off';;
        6) dl_note 'stopped: log reader ended';;
        7) dl_note 'stopped: system shutting down';;
        8) dl_note 'stopped: USB mounted read-only';;
        *) dl_note "stopped: rc=$_dl_rc";;
    esac
    case "$_dl_rc" in
        2|4) dl_toast 'USB 로그 중단 - USB에 쓸 수 없음';;
        3) dl_toast 'USB 로그 중단 - USB 여유 공간 부족(64MB 미만)';;
        6) dl_toast 'USB 로그 중단 - 로그 읽기 종료';;
    esac
    # A USB that stopped for a fault is retried only after it is re-plugged (or remounted rw).
    if [ "$_dl_rc" = 2 ] || [ "$_dl_rc" = 3 ] || [ "$_dl_rc" = 4 ]; then
        while _dl_again=$(dl_mount_info "$USB" "$MOUNTS" "$SYS") && [ "$_dl_again" = "$_dl_identity" ]; do sleep 5; done
    elif [ "$_dl_rc" = 8 ]; then
        while _dl_again=$(dl_mount_info "$USB" "$MOUNTS" "$SYS") && [ "$_dl_again" = "$_dl_identity" ] && { dl_mount_ro "$_dl_path" || dl_mount_ro "$USB"; }; do sleep 5; done
    fi
    sleep 5
done
