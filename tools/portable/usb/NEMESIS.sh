#!/system/bin/sh
# Portable USB installer. Stage a verified ZIP, preserve the active package
# during updates, and let NEMESIS and the package hooks own installation.
# Rollback is limited to the two Gen5W APKs and the held Gen5W configuration.
umask 077
case "$0" in */*) cd "${0%/*}" || exit 1;; esac
USB=$(pwd) || exit 1
ROOT=${PORTABLE_TEST_ROOT:-}
NEM=${PORTABLE_TEST_NEM:-/system/xbin/nemesis}
SH=${PORTABLE_TEST_SH:-/system/bin/sh}
AM=${PORTABLE_TEST_AM:-/system/bin/am}
SETTINGS=${PORTABLE_TEST_SETTINGS:-/system/bin/settings}
REBOOT=${PORTABLE_TEST_REBOOT:-/system/bin/reboot}
GETPROP=${PORTABLE_TEST_GETPROP:-/system/bin/getprop}
PM=/system/bin/pm
ZIP=gen5w.kr.portable.zip
STAGE=$ROOT/data/gen5w.kr.portable.zip
APP=$ROOT/data/nemesis/apps/gen5w.kr.portable
REPORT=$USB/GEN5W-PORTABLE-REPORT
LOCAL_REPORT=$ROOT/data/local/tmp/gen5w-usb-report
[ ! -L "$REPORT" ] || exit 1
mkdir -p "$REPORT" 2>/dev/null || :
if [ -d "$REPORT" ] && [ ! -L "$REPORT" ]; then
    for file in LOG.txt RESULT.txt nemesis-install.txt status.txt baseline.txt status-before.txt nemesis-uninstall.txt nemesis-install-2.txt update-retire.txt legacy-disable.txt space.txt nemesis-logcat.txt; do
        [ ! -L "$REPORT/$file" ] || exit 1
    done
fi
p_rep=$LOCAL_REPORT
while [ "$p_rep" != / ] && [ -n "$p_rep" ]; do [ ! -L "$p_rep" ] || exit 1; p_rep=${p_rep%/*}; [ -n "$p_rep" ] || p_rep=/; done
mkdir -p "$LOCAL_REPORT" && chmod 700 "$LOCAL_REPORT" || exit 1
for file in LOG.txt RESULT.txt nemesis-install.txt status.txt baseline.txt status-before.txt nemesis-uninstall.txt nemesis-install-2.txt update-retire.txt legacy-disable.txt space.txt nemesis-logcat.txt; do
    [ ! -L "$LOCAL_REPORT/$file" ] || exit 1
done
LOG=$LOCAL_REPORT/LOG.txt
mirror_report() {
    local name=$1
    [ -d "$REPORT" ] && [ ! -L "$REPORT" ] && [ -f "$LOCAL_REPORT/$name" ] && [ ! -L "$REPORT/$name" ] &&
        cp "$LOCAL_REPORT/$name" "$REPORT/$name" 2>/dev/null || :
}
say() {
    local up rest line
    read -r up rest < /proc/uptime
    line="${up:-?} $*"
    print -r -- "$line" >> "$LOG"
    if [ -d "$REPORT" ] && [ ! -L "$REPORT" ] && [ ! -L "$REPORT/LOG.txt" ]; then
        print -r -- "$line" >> "$REPORT/LOG.txt" 2>/dev/null || :
    fi
}
# On-screen notice, same stock broadcast the integrated installer uses on this car.
alert() {
    say "alert: $1"
    [ -x "$AM" ] || return 0
    # A toast is advisory: never let a busy or absent system_server stall the install.
    "$AM" broadcast -a com.hkmc.intent.action.TOAST -e com.hkmc.intent.extra.TOAST_MESSAGE "Gen5W 범용판: $1" \
        --ez com.hkmc.intent.extra.TOAST_POPUPSHOWING true </dev/null >/dev/null 2>&1 &
    local toast=$! waited=0
    while kill -0 "$toast" 2>/dev/null && [ "$waited" -lt 10 ]; do sleep 1; waited=$((waited + 1)); done
    kill "$toast" 2>/dev/null
    wait "$toast" 2>/dev/null || :
}
# Restore only the hook we published, including on signals and early failures.
# NEMESIS may replace the entire app or overwrite the hook in place, so compare
# both inode ownership and authored bytes before restoring anything.
transaction=
update_retired=0
legacy_disable_attempted=0
legacy_disabled=0
wifi_note=
restore_update() {
    recovery_state=$ROOT/data/local/gen5w-portable/persistent/recovery
    if [ "$update_retired" != 1 ] &&
       [ ! -e "$recovery_state/transaction-committed" ] && [ ! -L "$recovery_state/transaction-committed" ] &&
       [ ! -e "$recovery_state/transaction-in-progress" ] && [ ! -L "$recovery_state/transaction-in-progress" ] &&
       [ ! -e "$recovery_state/transaction-needs-recovery" ] && [ ! -L "$recovery_state/transaction-needs-recovery" ]; then
        return 0
    fi
    if [ -f "$APP/boot.sh" ] && [ ! -L "$APP/boot.sh" ]; then
        "$SH" "$APP/boot.sh" update-restore >> "$LOG" 2>&1 || return 1
        update_retired=0
        say 'held update view restored after installer failure'
        return 0
    fi
    # NEMESIS removed the old package folder. Its held marker belongs to this
    # boot only; there is no copy to put back (by design since 0.3.152). An
    # interrupted persistent /system transaction is still a restore failure.
    for marker in transaction-in-progress transaction-needs-recovery; do
        if [ -e "$recovery_state/$marker" ] || [ -L "$recovery_state/$marker" ]; then
            say "old package folder is gone with persistent $marker"
            return 1
        fi
    done
    say 'old package folder is gone; nothing to restore'
    update_retired=0
    return 0
}
settle_preun() {
    [ -n "$transaction" ] || return 0
    if [ -f "$transaction/neutral" ] && [ "$preun" -ef "$transaction/neutral" ] &&
            [ "$(digest "$preun")" = "$neutral_digest" ]; then
        if [ -f "$transaction/original" ]; then
            mv "$transaction/original" "$preun" || return 1
        else
            rm "$preun" || return 1
        fi
        say 'original preuninstall restored'
    fi
    rm -f "$transaction/original" "$transaction/neutral" "$transaction/publish" && rmdir "$transaction" || return 1
    transaction=
}
trap 'settle_preun || say "preun restoration failed; recovery files retained at $transaction"' EXIT
trap 'exit 1' HUP INT TERM
finish() {
    # $1 = ok|refused|failed, rest = Korean summary for the driver.
    local state=$1; shift
    if [ "$state" != ok ] && ! restore_update; then
        state=failed
        set -- '설치가 중단됐고 이전 화면 구성을 복원하지 못했습니다. 재시동하지 말고 즉시 보고서를 PC로 가져오세요.'
    fi
    if [ "$state" != ok ] && [ "$legacy_disable_attempted" = 1 ]; then
        state=failed
        set -- '구버전 해제를 시도했지만 기존 상태를 안전하게 확인하지 못했습니다. 다시 재시동하지 말고 USB 보고서를 가져오세요.'
    elif [ "$state" != ok ] && [ "$legacy_disabled" = 1 ]; then
        state=failed
        set -- '기존 범용판은 안전하게 꺼졌지만 새 버전 설치는 완료되지 않았습니다. 다시 재시동하지 말고 USB 보고서를 가져오세요.'
    fi
    if ! settle_preun; then
        state=failed
        set -- "기존 해제 스크립트 복원이 실패했습니다. 보관 경로: $transaction. 재시동하지 말고 보고서를 PC로 가져오세요."
    fi
    { print -r -- "결과: $state"; print -r -- "$*"; } > "$LOCAL_REPORT/RESULT.txt"
    mirror_report RESULT.txt
    say "result $state: $*"
    sync
    case "$state" in
    ok)
        # The Wi-Fi choice gets its own notice: a toast is too short for both.
        [ -z "$wifi_note" ] || { alert "$wifi_note"; sleep 5; }
        alert '정상 설치 후 자동 재부팅됩니다. 이때 화면이 한 번 꺼졌다가 다시 켜질 수 있습니다. USB를 빼지 마세요.'
        sleep 3
        if ! "$REBOOT" >> "$LOG" 2>&1; then
            state=failed
            set -- '설치는 완료됐지만 자동 재부팅 요청에 실패했습니다. USB를 빼고 수동으로 재부팅하세요. 보고서를 PC로 가져오세요.'
            { print -r -- "결과: $state"; print -r -- "$*"; } > "$LOCAL_REPORT/RESULT.txt"
            mirror_report RESULT.txt
            say "result $state: $*"
            sync
            alert "$*"
            exit 1
        fi
        say 'automatic reboot requested'
        ;;
    *) alert "설치 중단($state): $*";; esac
    mirror_report LOG.txt
    [ "$state" = ok ]; exit $?
}
digest() { local line; line=$(md5 "$1" 2>/dev/null) || return 1; set -- $line; print -r -- "$1"; }
say 'portable usb installer start'
alert '설치를 시작합니다. 1~2분 걸립니다. USB를 빼지 마세요.'
[ ! -e GEN5W-PORTABLE-RESCUE ] || finish refused '복구 표식(GEN5W-PORTABLE-RESCUE)이 있는 USB로는 설치하지 않습니다. 표식을 지우고 다시 하세요.'
if [ -z "$ROOT" ]; then
    case "$(id)" in uid=0\(*) :;; *) finish refused 'root 권한이 아니라 설치하지 않았습니다.';; esac
fi
[ -f "$ZIP" ] && [ ! -L "$ZIP" ] && [ -f "$ZIP.md5" ] || finish refused 'USB에 설치 파일이 없습니다.'
expected=; IFS= read -r expected < "$ZIP.md5" || [ -n "$expected" ]
expected=${expected%%[!0-9a-f]*}
[ "${#expected}" = 32 ] || finish refused '설치 파일 확인값이 손상됐습니다.'
[ "$(digest "$ZIP")" = "$expected" ] || finish refused 'USB의 설치 파일이 손상됐습니다. PC에서 USB를 다시 만드세요.'
packages=$("$NEM" pkg-list 2>/dev/null) || finish refused 'NEMESIS 패키지 목록을 읽지 못했습니다.'
update=0
while IFS='|' read -r package rest; do
    case "$package" in
    gen5w.kr.portable) update=1;;
    gen5w.kr.*|wireless.projection|enhanced.projection|projection.tbt)
        finish refused "기존 패키지($package)가 남아 있습니다. 1단계(통합판 제거)를 먼저 끝내세요.";;
    esac
done <<EOF
$packages
EOF
# An earlier persistent install whose NEMESIS package was deleted keeps its
# /system changes (build.prop wrapper and patched files). Installing over it is
# refused; restoring it is a separate recovery step, never part of installing.
if [ "$update" = 0 ]; then
    for key in wrap.com.daudio.app.dipo wrap.com.google.android.project wrap.com.mnsoft.navi; do
        if [ -n "$("$GETPROP" "$key" 2>/dev/null)" ]; then
            say "leftover persistent install without package: $key"
            finish refused '이전 설치가 차에 남아 있습니다. 기존 설치를 업데이트하거나 삭제(순정 복구)한 뒤 다시 꽂아 주세요. 아무것도 바꾸지 않았습니다.'
        fi
    done
fi
# Same on-disk evidence the integrated installer uses on this vehicle; does not
# depend on the pkg-list output format.
for meta in "$ROOT"/data/nemesis/apps/*/NEMESIS.data; do
    [ -e "$meta" ] || continue
    package=${meta%/NEMESIS.data}; package=${package##*/}
    case "$package" in
    gen5w.kr.portable) update=1;;
    gen5w.kr.*|wireless.projection|enhanced.projection|projection.tbt)
        finish refused "기존 패키지($package)가 남아 있습니다. 1단계(통합판 제거)를 먼저 끝내세요.";;
    esac
done
orphan=0
if [ "$update" = 1 ] && [ ! -e "$APP" ] && [ ! -L "$APP" ]; then
    # NEMESIS --update removes the old folder, hooks and APKs before the new
    # preinstall and keeps the registration if that preinstall fails (vehicle
    # 2026-11-19). Nothing of the old package can run any more; admit only a
    # recorded disabled state, then let --update replace the stale record.
    orphan=1
    old_state=$ROOT/data/local/gen5w-portable/boot
    [ ! -L "$old_state" ] && [ ! -L "$old_state/enabled" ] || finish refused '기존 범용판 상태 경로가 안전하지 않습니다. 설치하지 않았습니다.'
    old_enabled=$(cat "$old_state/enabled" 2>/dev/null)
    { print -r -- "enabled|$old_enabled"; print -r -- "reason|$(cat "$old_state/reason" 2>/dev/null)"; print -r -- 'registered-without-folder|1'; } > "$LOCAL_REPORT/status-before.txt" ||
        finish refused '기존 범용판 상태를 기록하지 못했습니다. 설치하지 않았습니다.'
    mirror_report status-before.txt
    [ "$old_enabled" != 1 ] || finish refused '범용판 폴더가 없는데 자동 적용이 켜진 기록이 있습니다. 설치하지 않았습니다. 보고서를 PC로 가져오세요.'
elif [ "$update" = 1 ]; then
    # Read-only admission first. No old package state is changed until the
    # staged ZIP and stock hotspot condition have both been verified.
    [ -f "$APP/boot.sh" ] || finish refused '범용판 등록은 있지만 설치 폴더가 불완전합니다. 보고서를 PC로 가져오세요.'
    if ! "$SH" "$APP/boot.sh" status > "$LOCAL_REPORT/status-before.txt" 2>&1; then
        mirror_report status-before.txt
        err_detail=; IFS= read -r err_detail < "$LOCAL_REPORT/status-before.txt" 2>/dev/null || :
        finish refused "기존 범용판 상태를 읽지 못했습니다(${err_detail:-unknown}). 설치하지 않았습니다."
    fi
    mirror_report status-before.txt
    this_boot=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null)
    [ -n "$this_boot" ] && grep -qx "attempt|$this_boot|pending" "$LOCAL_REPORT/status-before.txt" &&
        finish refused '이번 부팅에서 범용판 적용이 아직 끝나지 않았습니다. 시동을 완전히 껐다 켠 뒤 다시 하세요.'
fi
if [ -z "$ROOT" ]; then
    [ "$("$GETPROP" sys.boot_completed)" = 1 ] &&
        [ "$("$GETPROP" init.svc.zygote)" = running ] &&
        ( "$PM" path android 2>/dev/null | grep -q '^package:' ) ||
        finish refused '차량 시스템과 앱 설치 서비스가 준비된 뒤 USB를 다시 연결해 주세요.'
fi
say 'zip verified; no conflicting package'
# The stock hotspot flag (wifi_ap_on) is recorded in the report only. An earlier
# version refused to install unless it read exactly 0 on the theory that stock
# boot restoring the hotspot could break boot; no log or test ever showed that,
# stock restores it on every unmodified car, and an update during wireless
# CarPlay (flag 1) was refused for no demonstrated reason. V039 settings has no
# #! line, so it is run through sh, bounded like check.sh.
ap=$( ( "$SH" "$SETTINGS" get global wifi_ap_on 2>/dev/null & reader=$!
        ( sleep 30; kill -TERM "$reader" ) >/dev/null 2>&1 & guard=$!
        wait "$reader"; status=$?
        kill "$guard" 2>/dev/null
        exit "$status" ) ) || ap='(읽기 실패)'
ap=${ap%$'\r'}
say "wifi_ap_on=$ap (기록만 합니다. 설치를 막지 않습니다)"
# Space. The ZIP is staged (9 MB), NEMESIS unpacks it (24 MB) and copies the
# package (24 MB) before pm runs. Android 4.4 pm then refuses an APK unless free
# space stays above the low-storage threshold, 10% of /data capped at 500 MB
# (INSTALL_FAILED_INSUFFICIENT_STORAGE). Vehicle 2026-12-15/16: free fell 493 ->
# 230 MB over the updates and pm failed only at 249/272/230 MB, just above that
# threshold plus the staging, never below 258/279 with the same package
# (inferred; the pm reason itself was never captured). Toolbox df prints human
# sizes ("/data 1.9G 46.5M 1.9G 4096").
NEED_DATA_MB=64
data_mb() {
    local filesystem size used free extra value whole tenth
    "${PORTABLE_TEST_DF:-df}" /data 2>/dev/null | while IFS=' ' read -r filesystem size used free extra; do
        [ "$filesystem" = /data ] || continue
        case "$1" in size) value=$size;; *) value=$free;; esac
        whole=${value%?}; tenth=0
        case "$whole" in *.*) tenth=${whole#*.}; whole=${whole%%.*};; esac
        case "$whole:$tenth" in :*|*:|*[!0-9:]*) exit 1;; esac
        case "$value" in
        *G) print -r -- "$((whole * 1024 + ${tenth%"${tenth#?}"} * 102))";;
        *M) print -r -- "$whole";;
        *K) print -r -- "$((whole / 1024))";;
        *) exit 1;;
        esac
        exit 0
    done
}
# Where /data went, for the report: our own state and NEMESIS' trees.
space_report() {
    {
        print -r -- "== $1"
        "${PORTABLE_TEST_DF:-df}" /data 2>&1
        if [ "$1" = before ]; then
            # The install refusals track free space near 260-270 MB, far above 10% of /data:
            # record the threshold Android really uses.
            print -r -- "storage threshold percentage: $("${PORTABLE_TEST_SETTINGS:-/system/bin/settings}" get global sys_storage_threshold_percentage 2>&1)"
            print -r -- "storage threshold max bytes: $("${PORTABLE_TEST_SETTINGS:-/system/bin/settings}" get global sys_storage_threshold_max_bytes 2>&1)"
            "${PORTABLE_TEST_DUMPSYS:-/system/bin/dumpsys}" devicestoragemonitor 2>&1
        fi
        for dir in "$ROOT"/data/local/gen5w-portable "$ROOT"/data/local/gen5w-portable/* "$ROOT"/data/local/gen5w-portable/retired/* \
                   "$ROOT"/data/nemesis/apps/* "$ROOT"/data/nemesis/logs "$ROOT"/data/nemesis/gen5wkr.logs "$ROOT"/data/nemesis/update \
                   "$ROOT"/data/local/tmp/nemesis "$ROOT"/data/gen5w-portable-update-backup.* "$ROOT"/data/dalvik-cache "$ROOT"/data/app; do
            [ -e "$dir" ] || continue
            du -sk "$dir" 2>/dev/null || print -r -- "? $dir"
        done
    } >> "$LOCAL_REPORT/space.txt" 2>&1
    mirror_report space.txt
}
# Only what this installer and earlier failed runs of it left behind, never
# live state: whole-package copies of failed updates (24 MB each, kept by
# 0.3.151 and older) and NEMESIS' unpacked copy of this package from an
# aborted install. Earlier state-reset generations are trimmed to the newest.
# Runs before every install since 0.3.155: retired/ had grown to 565 MB of a
# 991 MB /data (car 2026-12-16), about 13 MB per install, and nothing reads it.
reclaim_space() {
    local entry
    for entry in "$ROOT"/data/gen5w-portable-update-backup.*; do
        [ -d "$entry" ] && [ ! -L "$entry" ] || continue
        rm -r "$entry" && say "reclaimed failed-update copy ${entry##*/}" || say "could not remove ${entry##*/}"
    done
    entry=$ROOT/data/local/tmp/nemesis/stage/gen5w.kr.portable
    if [ -d "$entry" ] && [ ! -L "$entry" ]; then
        rm -r "$entry" && say 'reclaimed leftover NEMESIS stage of this package' || say 'could not remove leftover NEMESIS stage'
    fi
    # Newest by mtime with the shell's own -nt: the car's toolbox ls has no -t
    # (0.3.155 kept all 565 MB because of that).
    local dir=$ROOT/data/local/gen5w-portable/retired newest= removed=0
    if [ -d "$dir" ] && [ ! -L "$dir" ]; then
        for entry in "$dir"/*; do
            [ -d "$entry" ] && [ ! -L "$entry" ] || continue
            if [ -z "$newest" ] || [ "$entry" -nt "$newest" ]; then newest=$entry; fi
        done
        for entry in "$dir"/*; do
            [ -d "$entry" ] && [ ! -L "$entry" ] && [ "$entry" != "$newest" ] || continue
            if rm -r "$entry"; then removed=$((removed + 1)); else say "could not remove ${entry##*/}"; fi
        done
        [ "$removed" = 0 ] || say "reclaimed $removed old retired states (kept ${newest##*/})"
    fi
    # Work folders of earlier installs, 13 MB each: package-post.sh makes one per
    # install, and the migration copies what it needs into persistent/ (9 folders,
    # 115 MB on the car 2026-12-23). One named by a live-overlay manifest is still
    # a mount source or an update-restore input and stays.
    local base=$ROOT/data/local/gen5w-portable state line used
    removed=0
    if [ -d "$base" ] && [ ! -L "$base" ]; then
        for entry in "$base"/plan-*; do
            [ -d "$entry" ] && [ ! -L "$entry" ] || continue
            used=0
            for state in "$base/boot/manifest" "$base/boot/manifest.new" "$base/boot/boot-manifest" "$base/boot/boot-manifest.new" "$base/overlay/manifest" "$base/overlay/manifest.new"; do
                [ -e "$state" ] || [ -L "$state" ] || continue
                [ -f "$state" ] && [ ! -L "$state" ] && [ -r "$state" ] || { used=1; break; }
                while IFS= read -r line || [ -n "$line" ]; do
                    case "$line" in *"/${entry##*/}/"*) used=1; break;; esac
                done < "$state"
                [ "$used" = 0 ] || break
            done
            [ "$used" = 0 ] || { say "kept ${entry##*/}: still named by a live overlay"; continue; }
            if rm -r "$entry"; then removed=$((removed + 1)); else say "could not remove ${entry##*/}"; fi
        done
        [ "$removed" = 0 ] || say "reclaimed $removed finished install work folders"
    fi
    sync
}
: > "$LOCAL_REPORT/space.txt" 2>/dev/null
space_report before
reclaim_space
space_report after-reclaim
data_size=$(data_mb size) || data_size=
data_free=$(data_mb free) || data_free=
low_mb=
if [ -n "$data_size" ]; then
    # Peak before pm: ZIP + NEMESIS stage + new folder (57 MB) for a fresh
    # install; an update first removes the old folder (about 33 MB).
    low_mb=$((data_size / 10)); [ "$low_mb" -le 500 ] || low_mb=500
    if [ "$update" = 1 ]; then NEED_DATA_MB=$((low_mb + 40)); else NEED_DATA_MB=$((low_mb + 64)); fi
fi
# df counts blocks Android cannot use: at df 232 MB free the car's
# DeviceStorageMonitor saw 114 MB against its 99 MB threshold (2026-12-16).
# pm refused at df 230-272 MB and accepted from 258 MB. Require 300 MB by df.
[ "$NEED_DATA_MB" -ge 300 ] || NEED_DATA_MB=300
say "data free MB: ${data_free:-unknown} size MB: ${data_size:-unknown} android-low MB: ${low_mb:-unknown} (need $NEED_DATA_MB)"
if [ -n "$data_free" ] && [ "$data_free" -lt "$NEED_DATA_MB" ] && [ -f GEN5W-IGNORE-SPACE ] && [ ! -L GEN5W-IGNORE-SPACE ]; then
    say "GEN5W-IGNORE-SPACE: continuing with ${data_free} MB free (need $NEED_DATA_MB)"
elif [ -n "$data_free" ] && [ "$data_free" -lt "$NEED_DATA_MB" ]; then
    finish refused "/data 여유 공간이 ${data_free}MB입니다. 안드로이드 설치 하한(${low_mb:-?}MB)을 포함해 ${NEED_DATA_MB}MB 이상 필요합니다. 설치하지 않았고 범용판 상태는 바뀌지 않았습니다. 보고서(space.txt)를 PC로 가져오세요. 그래도 시도하려면 USB에 빈 파일 GEN5W-IGNORE-SPACE를 만드세요."
fi
# Stage under the fixed name the package documentation uses.
if [ -e "$STAGE" ] || [ -L "$STAGE" ]; then
    [ -f "$STAGE" ] && [ ! -L "$STAGE" ] || finish failed '/data의 임시 파일 경로가 안전하지 않아 중단했습니다.'
    rm -f "$STAGE" || finish failed '/data 임시 파일을 지우지 못했습니다.'
fi
cp "$ZIP" "$STAGE" && chmod 600 "$STAGE" && sync || { rm -f "$STAGE"; finish failed '/data로 복사하지 못했습니다(공간 부족 가능).'; }
[ "$(digest "$STAGE")" = "$expected" ] || { rm -f "$STAGE"; finish failed '/data에 복사된 파일이 USB와 다릅니다.'; }
# Retire an active old package only after all read-only admissions. New builds
# use the no-zygote update handoff; older builds fall back to their own disable
# command, which can restart the framework once before the install reboot.
persistent_inplace_ready() {
    local manifest=$ROOT/data/local/gen5w-portable/persistent/recovery/manifest key val
    [ "${orphan:-0}" = 0 ] && [ -f "$manifest" ] && [ ! -L "$manifest" ] || return 1
    [ -f "$APP/persistent-start.sh" ] && [ ! -L "$APP/persistent-start.sh" ] || return 1
    [ -x "$APP/bin/dex-patch" ] && [ ! -L "$APP/bin/dex-patch" ] || return 1
    "$APP/bin/dex-patch" is-ro >/dev/null 2>&1 || return 1
    "$SH" "$APP/persistent-start.sh" verify >/dev/null 2>&1 || return 1
    [ -n "$ROOT" ] && return 0
    for key in wrap.com.daudio.app.dipo wrap.com.daudio.app.phoneprojec wrap.com.google.android.project wrap.com.mnsoft.navi; do
        val=$("$GETPROP" "$key" 2>/dev/null)
        [ -n "$val" ] || continue
        case "$val" in
        'W=/data/nemesis/apps/gen5w.kr.portable/wrap-'*'.sh;[ -f $W ]||W=;exec ${W:+sh $W}') :;;
        *) return 1;;
        esac
    done
}
if [ "$update" = 1 ]; then
    if grep -qx 'enabled|1' "$LOCAL_REPORT/status-before.txt"; then
        # No whole-package copy is kept for a rollback any more: it cost 24 MB of
        # /data right when pm needs the space, and a failed update now retries
        # as a fresh install in the same run instead (2026-12-16).
        "$SH" "$APP/boot.sh" update-retire > "$LOCAL_REPORT/update-retire.txt" 2>&1
        retire_rc=$?
        mirror_report update-retire.txt
        if [ "$retire_rc" = 0 ]; then
            update_retired=1
            "$SH" "$APP/boot.sh" status > "$LOCAL_REPORT/status-before.txt" 2>&1
            mirror_report status-before.txt
            grep -qx 'enabled|0' "$LOCAL_REPORT/status-before.txt" && grep -qx 'reason|update-held' "$LOCAL_REPORT/status-before.txt" ||
                finish refused '기존 범용판 업데이트 보류 상태를 확인하지 못했습니다.'
            say 'active portable installation safely retired for update without zygote restart'
        elif grep -q 'usage: boot.sh' "$LOCAL_REPORT/update-retire.txt"; then
            legacy_disable_attempted=1
            alert '구버전 적용을 먼저 안전하게 해제합니다. 이때 화면이 한 번 전환되고, 설치 완료 후 자동 재부팅됩니다.'
            "$SH" "$APP/boot.sh" disable > "$LOCAL_REPORT/legacy-disable.txt" 2>&1
            disable_rc=$?
            mirror_report legacy-disable.txt
            [ "$disable_rc" = 0 ] || finish refused '구버전 범용판을 안전하게 해제하지 못했습니다.'
            "$SH" "$APP/boot.sh" status > "$LOCAL_REPORT/status-before.txt" 2>&1
            mirror_report status-before.txt
            grep -qx 'enabled|0' "$LOCAL_REPORT/status-before.txt" ||
                finish refused '구버전 해제 뒤 비활성 상태를 확인하지 못했습니다.'
            legacy_disable_attempted=0; legacy_disabled=1
            say 'legacy active portable installation disabled through its owning path'
        else
            finish refused '기존 범용판이 켜져 있지만 안전한 업데이트 인계를 확인하지 못했습니다. 설치하지 않았습니다.'
        fi
    fi
    [ -r "$ROOT/proc/mounts" ] || [ -n "$ROOT" ] || finish refused '마운트 상태를 읽지 못했습니다. 설치하지 않았습니다.'
    if grep -q '/data/local/gen5w-portable' "$ROOT/proc/mounts" 2>/dev/null; then
        finish refused '범용판 마운트가 아직 남아 있습니다. 기존 화면 구성을 안전하게 내리지 못했습니다.'
    fi
    if [ -z "$ROOT" ]; then
        if persistent_inplace_ready; then
            say 'verified healthy persistent install; allowing 1-step in-place update'
        else
            for key in wrap.com.daudio.app.dipo wrap.com.google.android.project wrap.com.mnsoft.navi; do
                [ -z "$("$GETPROP" "$key" 2>/dev/null)" ] || finish refused "범용판 실행 설정($key)이 남아 있습니다. 기존 wrapper를 안전하게 내리지 못했습니다: $key"
            done
        fi
    fi
    preun=$APP/package-preun.sh
    [ ! -L "$preun" ] && { [ ! -e "$preun" ] || [ -f "$preun" ]; } || finish refused '기존 해제 스크립트 경로가 안전하지 않습니다.'
    if [ "$orphan" = 1 ]; then say 'stale registration without folder (interrupted update); replacing with --update'
    else say 'portable present but not armed; replacing with --update'; fi
fi
# Only after every read-only admission and staged-ZIP check may the old package
# be touched. Hard links preserve its original inode, metadata and bytes. A
# second link identifies only our temporary hook; a new NEMESIS hook is retained.
if [ "$update" = 1 ] && [ "$orphan" = 0 ]; then
    claim=$ROOT/data/gen5w-portable-usb-preun.$$
    [ ! -e "$claim" ] && [ ! -L "$claim" ] && mkdir "$claim" || finish failed '기존 해제 스크립트 보관 폴더를 만들지 못했습니다.'
    transaction=$claim
    if [ -e "$preun" ]; then
        ln "$preun" "$transaction/original" || finish failed '기존 해제 스크립트를 보관하지 못했습니다.'
    fi
    { print -r -- '#!/system/bin/sh'; print -r -- "echo 'preun: never armed in this boot; nothing to undo (USB installer)'"; } > "$transaction/neutral" || finish failed '임시 해제 스크립트를 만들지 못했습니다.'
    neutral_digest=$(digest "$transaction/neutral") || finish failed '임시 해제 스크립트를 확인하지 못했습니다.'
    ln "$transaction/neutral" "$transaction/publish" && mv "$transaction/publish" "$preun" && sync || finish failed '임시 해제 스크립트를 적용하지 못했습니다. 보고서를 PC로 가져오세요.'
    # The old package's preuninstall (boot.sh disable) refuses while our own apps
    # run, and NEMESIS 1.16.7 then aborts the update (vehicle 2026-11-13, rc=5:
    # kr.gen5w.core had started on its own in the stock boot). Not armed, so
    # nothing depends on them; stop both explicitly first.
    if [ -x "$AM" ]; then
        for app in kr.gen5w.core kr.gen5w.wirelesshost; do
            "$AM" force-stop "$app" >/dev/null 2>&1 || say "force-stop $app failed"
        done
    fi
    say 'own apps stopped before update'
    say 'old preuninstall temporarily neutralized (not armed, no mounts/wrap)'
fi
# An empty GEN5W-FORCE-DONGLE on this USB: use a USB Wi-Fi dongle even where
# built-in Wi-Fi exists. The package reads the marker once and clears it.
FORCE=$ROOT/data/nemesis/gen5wkr.force-dongle
[ ! -L "$FORCE" ] && { [ ! -e "$FORCE" ] || [ -f "$FORCE" ]; } || finish failed '동글 지정 표식 경로가 안전하지 않아 중단했습니다.'
if [ -f GEN5W-FORCE-DONGLE ] && [ ! -L GEN5W-FORCE-DONGLE ]; then
    mkdir -p "${FORCE%/*}" && : > "$FORCE" || finish failed '동글 지정 표식을 만들지 못했습니다.'
    say 'GEN5W-FORCE-DONGLE: USB Wi-Fi dongle requested'
else
    rm -f "$FORCE" || finish failed '이전 동글 지정 표식을 지우지 못했습니다.'
fi
say 'staged; nemesis install begins'
# NEMESIS extracts the package with the caller's umask. Under 077 the APKs end
# up 0600 in a 0700 directory and pm (uid system) cannot read them (vehicle,
# 2026-11-13). Use the same 022 as ADB and the integrated installer.
alert '패키지를 설치하는 중입니다. 1분 정도 걸립니다. USB를 빼지 마세요.'
if [ "$update" = 1 ]; then
    (umask 022; exec "$NEM" install "$STAGE" --update) > "$LOCAL_REPORT/nemesis-install.txt" 2>&1; rc=$?
else
    (umask 022; exec "$NEM" install "$STAGE") > "$LOCAL_REPORT/nemesis-install.txt" 2>&1; rc=$?
fi
mirror_report nemesis-install.txt
say "nemesis install rc=$rc"
# NEMESIS logs only the first line pm prints ("pkg: <path>"); the reason
# (Failure [INSTALL_FAILED_...]) and PackageManagerService's own lines go to
# the system log buffer. Save that whole tail at once, before it rotates.
LOGCAT=${PORTABLE_TEST_LOGCAT:-/system/bin/logcat}
capture_failure() {
    local tag=$1
    {
        print -r -- "== $tag rc=$rc"
        if [ -x "$LOGCAT" ]; then
            # The whole dump: the car's toolbox has no tail (0.3.153 lost this capture).
            "$LOGCAT" -d -v time -b main -b system 2>&1
        else
            print -r -- 'logcat unavailable'
        fi
        if [ -z "$ROOT" ]; then
            for package in kr.gen5w.core kr.gen5w.wirelesshost; do
                print -r -- "pm path $package: $("$PM" path "$package" 2>&1)"
            done
        fi
    } >> "$LOCAL_REPORT/nemesis-logcat.txt" 2>&1
    mirror_report nemesis-logcat.txt
    # Last 20 matching lines, in the shell (no tail on the car).
    set -A reasons
    local n=0 i
    while IFS= read -r line; do
        reasons[n%20]=$line; n=$((n + 1))
    done <<EOF_REASONS
$(grep -E 'INSTALL_FAILED_|Failure \[|[Ii]nsufficient|[Nn]o space|[Ll]ow storage|DexOpt.*(fail|error)|installd.*(fail|error)|PackageManager.*(fail|Fail|error)' \
        "$LOCAL_REPORT/nemesis-logcat.txt" 2>/dev/null)
EOF_REASONS
    i=$((n > 20 ? n - 20 : 0))
    while [ "$i" -lt "$n" ]; do
        [ -z "${reasons[i % 20]}" ] || say "pm reason: ${reasons[i % 20]}"
        i=$((i + 1))
    done
    space_report "$tag"
}
registered() { "$NEM" pkg-list 2>/dev/null | grep -q '^gen5w\.kr\.portable|'; }
# A fresh install in this same run, after NEMESIS removed the old package and
# its registration. The old package's update hold (same boot) is then
# continued by the new package only through this one-boot marker.
RETRY_MARKER=$ROOT/data/local/gen5w-portable/boot/update-retry
fresh_install() {
    local out=$1 boot
    boot=$(cat "${PORTABLE_TEST_BOOT_ID_FILE:-/proc/sys/kernel/random/boot_id}" 2>/dev/null)
    if [ "$update_retired" = 1 ] && [ -n "$boot" ] && [ -d "${RETRY_MARKER%/*}" ] && [ ! -L "${RETRY_MARKER%/*}" ] && [ ! -L "$RETRY_MARKER" ]; then
        print -r -- "$boot" > "$RETRY_MARKER" || say 'could not record the same-run retry'
    fi
    (umask 022; exec "$NEM" install "$STAGE") > "$LOCAL_REPORT/$out" 2>&1; rc=$?
    rm -f "$RETRY_MARKER"
    mirror_report "$out"
}
if [ "$rc" = 5 ] && [ "$update" = 1 ] && grep -q 'old version could not be removed' "$LOCAL_REPORT/nemesis-install.txt"; then
    # Never armed in this or a later boot (checked above): remove it plainly and
    # install fresh. Uninstall does not depend on the old hook succeeding.
    alert '이전 범용판을 지우고 다시 설치합니다. USB를 빼지 마세요.'
    (umask 022; exec "$NEM" uninstall gen5w.kr.portable) > "$LOCAL_REPORT/nemesis-uninstall.txt" 2>&1; urc=$?
    mirror_report nemesis-uninstall.txt
    say "nemesis uninstall rc=$urc"
    if [ "$urc" = 0 ] && [ ! -e "$APP" ]; then
        fresh_install nemesis-install-2.txt
        say "nemesis fresh install rc=$rc"
    fi
elif [ "$rc" != 0 ]; then
    capture_failure first-install
    # An update whose APKs pm refused: NEMESIS rolled back by removing the old
    # folder and the registration too (vehicle 2026-12-15/16), so the old
    # package cannot be put back. Install once more as a fresh package with
    # the same staged ZIP rather than leave the car without one.
    if [ "$update" = 1 ] && [ ! -e "$APP" ] && [ ! -L "$APP" ] && ! registered; then
        alert '설치가 한 번 실패해 새로 한 번 더 설치합니다. USB를 빼지 마세요.'
        say 'old package and registration removed by NEMESIS; retrying as a fresh install'
        fresh_install nemesis-install-2.txt
        say "nemesis fresh install rc=$rc"
        [ "$rc" = 0 ] || capture_failure fresh-retry
    fi
fi
rm -f "$STAGE"; sync
if [ "$rc" != 0 ]; then
    # NEMESIS keeps the package registered when only its postinstall hook fails.
    if [ -f "$APP/NEMESIS.data" ]; then
        "$SH" "$APP/boot.sh" status > "$LOCAL_REPORT/status.txt" 2>&1 || {
            mirror_report status.txt
            finish failed "NEMESIS 설치가 실패했고(rc=$rc) 현재 자동 적용 상태를 읽지 못했습니다. 재시동하지 말고 보고서를 PC로 가져오세요."
        }
        mirror_report status.txt
        grep -qx 'enabled|1' "$LOCAL_REPORT/status.txt" &&
            finish failed "설치 마무리가 실패했는데(rc=$rc) 자동 적용이 켜져 있습니다. 재시동하지 말고 보고서를 PC로 가져오세요."
        finish failed "범용판 등록이 남아 있지만 자동 적용은 켜지지 않았습니다(rc=$rc). 설치 상태를 확인해야 합니다. 보고서를 PC로 가져오세요."
    fi
    finish failed "NEMESIS 설치가 거부/실패했습니다(rc=$rc). 범용판은 설치되지 않은 상태입니다. 시동을 껐다 켠 뒤 다시 꽂으면 새로 설치합니다. 보고서(LOG.txt, nemesis-logcat.txt, space.txt)를 PC로 가져오세요."
fi
"$SH" "$APP/persistent-start.sh" verify > "$LOCAL_REPORT/status.txt" 2>&1 || {
    mirror_report status.txt
    finish failed '설치는 끝났지만 영구 적용 상태와 복구 원본 manifest를 검증하지 못했습니다. 재시동하지 말고 보고서를 PC로 가져오세요.'
}
mirror_report status.txt
update_retired=0
# Which Wi-Fi the package chose (wifi-backend.sh, during the install).
wifi=; IFS= read -r wifi < "$ROOT/data/local/gen5w-portable/wifi-backend" 2>/dev/null
wifi_why=; IFS= read -r wifi_why < "$ROOT/data/local/gen5w-portable/wifi-backend-why" 2>/dev/null
say "wifi backend=${wifi:-unknown} why=${wifi_why:-none}"
case "$wifi:$wifi_why" in
builtin:*) wifi_note='Wi-Fi: 내장 Wi-Fi를 씁니다.';;
dongle:*) wifi_note='Wi-Fi: USB Wi-Fi 동글 방식으로 설치했습니다(내장 Wi-Fi는 쓰지 않음). 5GHz 지원 동글을 꽂아 두세요.';;
none:2g-only) wifi_note='Wi-Fi: 꽂힌 USB 동글이 2.4GHz 전용이라 무선 CarPlay는 동작하지 않습니다. 5GHz 지원 동글을 꽂고 다시 설치하세요.';;
none:*) wifi_note='Wi-Fi: 내장 Wi-Fi와 지원 동글을 찾지 못해 무선 CarPlay는 동작하지 않습니다. 5GHz 지원 동글을 꽂고 다시 설치하면 동글 방식으로 설치됩니다.';;
*) wifi_note='Wi-Fi: 설치 때 고른 방식을 읽지 못했습니다.';;
esac
if [ "$legacy_disabled" = 1 ]; then
    finish ok "구버전 해제 중 화면이 한 번 전환된 뒤 설치가 끝나면 자동 재부팅됩니다. USB를 빼지 마세요. $wifi_note"
else
    finish ok "정상 설치 후 자동 재부팅되며, 이때 화면이 한 번 꺼졌다가 다시 켜질 수 있습니다. USB를 빼지 마세요. $wifi_note"
fi
