#!/bin/bash
# Portable USB installer: NEMESIS and the installed package are mocked; the
# installer script itself is production and runs under mksh.
set -euo pipefail
cd "$(dirname "$0")/.."
t=$(mktemp -d /tmp/g5p-usb.XXXXXX)
trap 'rc=$?; rm -rf "$t"; exit $rc' EXIT
mkdir -p "$t/bin" "$t/actions"
printf '#!/bin/sh\nexit 0\n' > "$t/bin/sync"
chmod +x "$t/bin/sync"
# Bound the watchdog fixture without waiting 30 seconds for orphaned Linux
# sleep children; the fixture settings reader itself completes immediately.
printf '#!/bin/sh\nexec /bin/sleep 0.25\n' > "$t/bin/sleep"
chmod +x "$t/bin/sleep"
cat > "$t/bin/md5" <<'SH'
#!/bin/sh
md5sum "$1"
SH
cat > "$t/nemesis" <<'SH'
#!/bin/bash
case "$1" in
pkg-list) cat "$ACTIONS/pkg-list" 2>/dev/null || :;;
install)
 [ "$3" != --update ] || echo update >> "$ACTIONS/log"
 echo "install $2" >> "$ACTIONS/log"
 # NEMESIS extracts with the caller umask; pm (uid system) must read the APKs.
 [ "$(umask)" = 0022 ] || { echo "pkg: $2"; exit 1; }
 cmp -s "$2" "$ACTIONS/expected.zip" || { echo 'staged copy differs'; exit 3; }
 app=$PORTABLE_TEST_ROOT/data/nemesis/apps/gen5w.kr.portable
 if [ -f "$ACTIONS/expect-retirement" ] && [ "$3" = --update ]; then
   "$PORTABLE_TEST_SH" "$app/boot.sh" update-retire || exit 1
   "$PORTABLE_TEST_SH" "$app/boot.sh" status > "$ACTIONS/retirement-status" || exit 1
   grep -qx 'retirement|held' "$ACTIONS/retirement-status" || exit 1
   echo update-retired-and-verified >> "$ACTIONS/log"
 fi
 # pm refused the APKs: NEMESIS rolls back by removing the old folder and
 # its registration (vehicle 2026-12-16); only the first pm line is logged.
 if [ -f "$ACTIONS/remove-package-fail-always" ] || { [ -f "$ACTIONS/remove-package-fail" ] && [ "$3" = --update ]; }; then
   rm -rf "$app"; rm -f "$ACTIONS/pkg-list"
   echo "	pkg: $app/app/gen5w-core.apk"
   echo 'pm install failed'
   exit 1
 fi
 if [ -f "$ACTIONS/inplace-hook-fail" ]; then
   echo 'new package hook' > "$app/package-preun.sh"
   exit 1
 fi
 if [ -f "$ACTIONS/new-hook-fail" ]; then
   echo 'new package hook' > "$app/package-preun.sh.new"
   mv "$app/package-preun.sh.new" "$app/package-preun.sh"
   exit 1
 fi
 [ ! -f "$ACTIONS/refuse" ] || { echo 'portable install: conflicting installation retained'; exit 1; }
 [ ! -f "$ACTIONS/expect-retirement" ] || echo package-replace >> "$ACTIONS/log"
 : > "$ACTIONS/new-package"
 # The package's Wi-Fi check: sees the USB override, records its choice.
 [ ! -f "$PORTABLE_TEST_ROOT/data/nemesis/gen5wkr.force-dongle" ] || echo force-dongle-seen >> "$ACTIONS/log"
 if [ -f "$ACTIONS/wifi" ]; then mkdir -p "$PORTABLE_TEST_ROOT/data/local/gen5w-portable"; cp "$ACTIONS/wifi" "$PORTABLE_TEST_ROOT/data/local/gen5w-portable/wifi-backend"; fi
  if [ -f "$ACTIONS/migration-fail" ]; then
    echo migration-rollback >> "$ACTIONS/log"
    rm -f "$ACTIONS/retirement-held"
    exit 1
  else
   echo retirement-finalize >> "$ACTIONS/log"
   rm -f "$ACTIONS/retirement-held"
   : > "$ACTIONS/migration-ready"
 fi
 app=$PORTABLE_TEST_ROOT/data/nemesis/apps/gen5w.kr.portable
 mkdir -p "$app"
 echo 'new package hook' > "$app/package-preun.sh.new"
 mv "$app/package-preun.sh.new" "$app/package-preun.sh"
 printf '#!/bin/sh\necho enabled\\|1\necho mode\\|auto\n' > "$app/boot.sh"
  printf '#!/bin/sh\necho "snapshot $2" >> "$ACTIONS/log"\n' > "$app/check.sh"
  printf '#!/bin/sh\necho persistent-verify >> "$ACTIONS/log"\necho persistent-payload-and-recovery-verified\n' > "$app/persistent-start.sh"
 echo 'portable install: guarded automatic wireless operation starts on next boot';;
*) exit 2;;
esac
SH
printf '#!/bin/sh
echo "$@" >> "$ACTIONS/toast"
' > "$t/am"
printf '#!/bin/sh
[ ! -f "$ACTIONS/ap-fail" ] || exit 1
if [ "$1 $2 $3" = "put global wifi_ap_on" ]; then
    echo "put $4" >> "$ACTIONS/ap-puts"
    [ -f "$ACTIONS/ap-sticky" ] || echo "$4" > "$ACTIONS/ap"
    exit 0
fi
cat "$ACTIONS/ap" 2>/dev/null || echo 0
' > "$t/settings"
printf '#!/bin/sh
echo reboot >> "$ACTIONS/log"
[ ! -f "$ACTIONS/reboot-fail" ] || exit 1
' > "$t/bin/reboot"
chmod +x "$t/bin/md5" "$t/nemesis" "$t/am" "$t/settings" "$t/bin/reboot"
cat > "$t/test-shell" <<'SH'
#!/bin/sh
case "$1" in
  */boot.sh)
    case "$2" in
      status)
        if [ -f "$ACTIONS/new-package" ]; then
          printf 'enabled|1\nmode|persistent\n'
          [ ! -f "$ACTIONS/migration-ready" ] || printf 'persistent-migration|ready\n'
        elif [ -f "$ACTIONS/legacy-disabled" ]; then
          printf 'enabled|0\nreason|disabled-restored\n'
        elif [ -f "$ACTIONS/retirement-held" ]; then
          printf 'enabled|0\nreason|update-held\nretirement|held\n'
        else
          printf 'enabled|1\n'
          [ ! -f "$ACTIONS/retirement-held" ] || printf 'retirement|held\n'
        fi;;
      update-retire)
        echo update-retire >> "$ACTIONS/log"
        [ ! -f "$ACTIONS/legacy-no-handoff" ] || { echo 'boot: usage: boot.sh status' >&2; exit 2; }
        [ ! -f "$ACTIONS/retire-fail" ] || exit 1
        : > "$ACTIONS/retirement-held";;
      disable)
        echo legacy-disable >> "$ACTIONS/log"
        : > "$ACTIONS/legacy-disabled";;
      update-restore)
        echo update-restore >> "$ACTIONS/log"
        [ ! -f "$ACTIONS/retirement-held" ] || rm "$ACTIONS/retirement-held";;
      *) exit 2;;
    esac;;
  *) exec /bin/sh "$@";;
esac
SH
chmod +x "$t/test-shell"
export PATH=$t/bin:$PATH ACTIONS=$t/actions PORTABLE_TEST_NEM=$t/nemesis PORTABLE_TEST_SH=/bin/sh
printf '#!/bin/sh\necho "12-16 08:52:23.100 W/PackageManager( 512): Package couldn\x27t be installed"\necho "12-16 08:52:23.101 I/Pm      ( 900): Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]"\n' > "$t/logcat"
chmod +x "$t/logcat"
export PORTABLE_TEST_LOGCAT=$t/logcat
export PORTABLE_TEST_AM=$t/am PORTABLE_TEST_SETTINGS=$t/settings PORTABLE_TEST_REBOOT=$t/bin/reboot
new_case() {
    rm -rf "$t/usb" "$t/root"; mkdir -p "$t/usb" "$t/root/data"
    cp tools/portable/usb/NEMESIS.sh tools/portable/usb/NEMESIS.data "$t/usb/"
    head -c 4096 /dev/urandom > "$t/usb/gen5w.kr.portable.zip"
    cp "$t/usb/gen5w.kr.portable.zip" "$ACTIONS/expected.zip"
    printf '%s\r\n' "$(md5sum "$t/usb/gen5w.kr.portable.zip" | cut -d' ' -f1)" > "$t/usb/gen5w.kr.portable.zip.md5"
    rm -f "$ACTIONS/ap-puts" "$ACTIONS/ap-sticky" "$ACTIONS/wifi" "$ACTIONS/log" "$ACTIONS/refuse" "$ACTIONS/pkg-list" "$ACTIONS/ap" "$ACTIONS/toast" "$ACTIONS/ap-fail" "$ACTIONS/new-hook-fail" "$ACTIONS/inplace-hook-fail" "$ACTIONS/remove-package-fail" "$ACTIONS/remove-package-fail-always" "$ACTIONS/retirement-held" "$ACTIONS/retire-fail" "$ACTIONS/new-package" "$ACTIONS/migration-ready" "$ACTIONS/migration-fail" "$ACTIONS/expect-retirement" "$ACTIONS/retirement-status" "$ACTIONS/legacy-no-handoff" "$ACTIONS/legacy-disabled"
export PORTABLE_TEST_ROOT=$t/root
}
# The car's toolbox has no tail or head: shadow them so a use fails here too.
mkdir -p "$t/car-missing"
# ls is shadowed by a toolbox-like one that refuses -t.
printf '#!/bin/sh\nfor a in "$@"; do case "$a" in -*t*) echo "ls: unknown option" >&2; exit 1;; esac; done\nexec /bin/ls "$@"\n' > "$t/car-missing/ls"; chmod +x "$t/car-missing/ls"
for tool in tail head; do printf '#!/bin/sh\necho "%s: not found" >&2\nexit 127\n' "$tool" > "$t/car-missing/$tool"; chmod +x "$t/car-missing/$tool"; done
run() { PATH="$t/car-missing:$PATH" mksh "$t/usb/NEMESIS.sh"; }
result() { head -n 1 "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"; }

new_case
run
[ "$(result)" = '결과: ok' ]
grep -q '자동 재부팅' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
grep -q '화면이 한 번 꺼졌다가 다시 켜질 수 있습니다' "$ACTIONS/toast"
if grep -Eq '시동을 완전히 끈 뒤|콜드 재시작|수동으로 재부팅' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt" "$ACTIONS/toast"; then
    echo 'FAIL successful install instructs manual cold restart'; exit 1
fi
grep -qx "install $t/root/data/gen5w.kr.portable.zip" "$ACTIONS/log"
grep -qx 'persistent-verify' "$ACTIONS/log"
grep -qx reboot "$ACTIONS/log"
[ ! -e "$t/root/data/gen5w.kr.portable.zip" ]
grep -q 'persistent-payload-and-recovery-verified' "$t/usb/GEN5W-PORTABLE-REPORT/status.txt"
grep -q TOAST "$ACTIONS/toast"
echo 'PASS verified ZIP staged, NEMESIS install, staged copy removed, status/baseline recorded'

# The larger dongle payload must be refused before any change when /data is short.
fake_df() { printf '#!/bin/sh\necho "Filesystem Size Used Free Blksize"\necho "/data 1.9G 1.8G %s 4096"\n' "$1" > "$t/df-fake"; chmod +x "$t/df-fake"; }
# 1.9G /data: Android's low threshold is 194 MB, plus 64 MB peak staging (fresh install) = 258 MB,
# raised to the 300 MB floor from the car's install record (refusals up to 272 MB free).
for free in 299M 257M 63.9M 512.0K; do
    new_case; fake_df "$free"
    if PORTABLE_TEST_DF=$t/df-fake run; then echo "FAIL installed with $free free on /data"; exit 1; fi
    [ "$(result)" = '결과: refused' ] || { echo "FAIL $free was not refused"; exit 1; }
    grep -q '여유 공간' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
    [ ! -e "$t/root/data/gen5w.kr.portable.zip" ]
    if grep -q '^install ' "$ACTIONS/log" 2>/dev/null; then echo "FAIL install ran with $free free"; exit 1; fi
done
for free in 300M 1.9G; do
    new_case; fake_df "$free"
    PORTABLE_TEST_DF=$t/df-fake run
    [ "$(result)" = '결과: ok' ] || { echo "FAIL $free free was refused"; exit 1; }
done
new_case; printf '#!/bin/sh\necho "/data ? ? unknown 4096"\n' > "$t/df-fake"
PORTABLE_TEST_DF=$t/df-fake run
[ "$(result)" = '결과: ok' ] || { echo 'FAIL unreadable df blocked the install'; exit 1; }
grep -q 'data free MB: unknown' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"
# Leftover whole-package copies of failed updates are reclaimed first.
new_case; mkdir -p "$t/root/data/gen5w-portable-update-backup.123/package" "$t/root/data/local/gen5w-portable/retired/old" "$t/root/data/local/gen5w-portable/retired/new"
touch -d '2026-12-01' "$t/root/data/local/gen5w-portable/retired/old"
printf '#!/bin/sh\nif [ -e "%s" ]; then f=240M; else f=310M; fi\necho "/data 1.9G 1.6G $f 4096"\n' "$t/root/data/gen5w-portable-update-backup.123" > "$t/df-fake"; chmod +x "$t/df-fake"
PORTABLE_TEST_DF=$t/df-fake run
[ "$(result)" = '결과: ok' ] || { echo 'FAIL reclaim did not admit the install'; cat "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"; exit 1; }
[ ! -e "$t/root/data/gen5w-portable-update-backup.123" ]
[ -d "$t/root/data/local/gen5w-portable/retired/new" ] && [ ! -e "$t/root/data/local/gen5w-portable/retired/old" ]
grep -q 'android-low MB: 194 (need 300)' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"
grep -q '== after-reclaim' "$t/usb/GEN5W-PORTABLE-REPORT/space.txt"
# Old retired generations are trimmed before every install, even with plenty of space.
new_case; fake_df 1.9G; mkdir -p "$t/root/data/local/gen5w-portable/retired/old" "$t/root/data/local/gen5w-portable/retired/new"
mkdir -p "$t/root/data/local/gen5w-portable/retired/older/sub"; touch -d '2026-11-01' "$t/root/data/local/gen5w-portable/retired/older"
touch -d '2026-12-01' "$t/root/data/local/gen5w-portable/retired/old"
PORTABLE_TEST_DF=$t/df-fake run
[ "$(result)" = '결과: ok' ] || { echo 'FAIL install with plenty of space'; exit 1; }
[ ! -e "$t/root/data/local/gen5w-portable/retired/older" ] || { echo 'FAIL older retired state kept'; exit 1; }
grep -q 'reclaimed 2 old retired states (kept new)' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt" || { echo 'FAIL reclaim not reported'; exit 1; }
[ -d "$t/root/data/local/gen5w-portable/retired/new" ] && [ ! -e "$t/root/data/local/gen5w-portable/retired/old" ] ||
    { echo 'FAIL old retired state kept although nothing reads it'; exit 1; }
# Work folders of earlier installs go too; one a live overlay still names stays.
new_case; fake_df 1.9G; base=$t/root/data/local/gen5w-portable; mkdir -p "$base/plan-a-1/files" "$base/plan-b-2/files" "$base/plan-b-22" "$base/overlay" "$base/planned" "$t/elsewhere"
ln -s "$t/elsewhere" "$base/plan-link"
echo 'dipo|/data/local/gen5w-portable/plan-b-2/files/x|/system/x|hash|0|0|644|static' > "$base/overlay/manifest"
PORTABLE_TEST_DF=$t/df-fake run
[ "$(result)" = '결과: ok' ] || { echo 'FAIL install with leftover plans'; exit 1; }
[ ! -e "$base/plan-a-1" ] && [ ! -e "$base/plan-b-22" ] || { echo 'FAIL finished plan kept'; exit 1; }
[ -d "$base/plan-b-2/files" ] && [ -d "$base/planned" ] && [ -L "$base/plan-link" ] && [ -d "$t/elsewhere" ] || { echo 'FAIL removed a plan in use or a foreign entry'; exit 1; }
grep -q 'reclaimed 2 finished install work folders' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt" || { echo 'FAIL plan reclaim not reported'; exit 1; }
new_case; fake_df 1.9G
PORTABLE_TEST_DF=$t/df-fake run
[ "$(result)" = '결과: ok' ] || { echo 'FAIL install after the plan case'; exit 1; }
grep -q 'storage threshold percentage:' "$t/usb/GEN5W-PORTABLE-REPORT/space.txt" || { echo 'FAIL threshold not recorded'; exit 1; }
# The car's toolbox has no tail/head/sed/awk: the installer must not pipe into them.
if grep -nE '\|[[:space:]]*(tail|head|sed|awk)\b' tools/portable/usb/NEMESIS.sh; then echo 'FAIL installer uses a command missing on the car'; exit 1; fi
# The driver's explicit override still installs on a short /data.
new_case; fake_df 100M; : > "$t/usb/GEN5W-IGNORE-SPACE"
PORTABLE_TEST_DF=$t/df-fake run
[ "$(result)" = '결과: ok' ] || { echo 'FAIL GEN5W-IGNORE-SPACE did not override'; exit 1; }
grep -q 'GEN5W-IGNORE-SPACE: continuing' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"
echo 'PASS short /data refused before any change; Android low threshold counted; own leftovers reclaimed; unreadable df left to later checks'

# A hung system_server (am never returns) must not stall the installer.
new_case
printf '#!/bin/sh\nexec sleep 600\n' > "$t/am-hang"; chmod +x "$t/am-hang"
start=$(date +%s)
PORTABLE_TEST_AM=$t/am-hang run
[ "$(result)" = '결과: ok' ]
[ $(( $(date +%s) - start )) -lt 200 ] || { echo 'FAIL installer waited on a hung toast'; exit 1; }
echo 'PASS hung toast broadcast is bounded; install still completes'

for pkg in gen5w.kr.core gen5w.kr.bluelink wireless.projection; do
    new_case; echo "$pkg|1.0|installed" > "$ACTIONS/pkg-list"
    if run; then echo "FAIL installed alongside $pkg"; exit 1; fi
    [ "$(result)" = '결과: refused' ]
    [ ! -f "$ACTIONS/log" ] && [ ! -e "$t/root/data/gen5w.kr.portable.zip" ]
done
# pkg-list format is unverified on the car: on-disk app dirs refuse too.
new_case; mkdir -p "$t/root/data/nemesis/apps/gen5w.kr.timer"; : > "$t/root/data/nemesis/apps/gen5w.kr.timer/NEMESIS.data"
if run; then echo 'FAIL installed alongside on-disk gen5w.kr.timer'; exit 1; fi
[ "$(result)" = '결과: refused' ] && [ ! -f "$ACTIONS/log" ]
new_case; mkdir -p "$t/root/data/nemesis/apps/other.vendor"; : > "$t/root/data/nemesis/apps/other.vendor/NEMESIS.data"
run; [ "$(result)" = '결과: ok' ]
echo 'PASS existing integrated packages refuse before staging'
# Vehicle 2026-11-19: a failed NEMESIS --update preinstall leaves the portable
# registration without its folder. Disabled state reinstalls with --update.
new_case; echo 'gen5w.kr.portable|0.3.72|installed' > "$ACTIONS/pkg-list"
mkdir -p "$t/root/data/local/gen5w-portable/boot"; echo 0 > "$t/root/data/local/gen5w-portable/boot/enabled"
run; [ "$(result)" = '결과: ok' ]; grep -qx update "$ACTIONS/log"
grep -qx 'registered-without-folder|1' "$t/usb/GEN5W-PORTABLE-REPORT/status-before.txt"
[ -z "$(find "$t/root/data" -maxdepth 1 -name 'gen5w-portable-usb-preun.*' -print)" ]
new_case; echo 'gen5w.kr.portable|0.3.72|installed' > "$ACTIONS/pkg-list"
mkdir -p "$t/root/data/local/gen5w-portable/boot"; echo 1 > "$t/root/data/local/gen5w-portable/boot/enabled"
if run; then echo 'FAIL reinstalled a stale registration recorded as enabled'; exit 1; fi
[ "$(result)" = '결과: refused' ] && [ ! -f "$ACTIONS/log" ]
echo 'PASS stale portable registration without folder: disabled reinstalls with --update, enabled refuses'


new_case; printf x >> "$t/usb/gen5w.kr.portable.zip"
if run; then echo 'FAIL corrupted ZIP accepted'; exit 1; fi
[ "$(result)" = '결과: refused' ] && [ ! -f "$ACTIONS/log" ]
new_case; : > "$t/usb/GEN5W-PORTABLE-RESCUE"
if run; then echo 'FAIL installed from a rescue-token USB'; exit 1; fi
[ "$(result)" = '결과: refused' ] && [ ! -f "$ACTIONS/log" ]
echo 'PASS corrupted ZIP and rescue-token USB refuse before staging'

new_case; touch "$ACTIONS/refuse"
if run; then echo 'FAIL hid NEMESIS refusal'; exit 1; fi
[ "$(result)" = '결과: failed' ]
grep -q 'conflicting installation' "$t/usb/GEN5W-PORTABLE-REPORT/nemesis-install.txt"
[ ! -e "$t/root/data/gen5w.kr.portable.zip" ]
if grep -q snapshot "$ACTIONS/log"; then echo 'FAIL continued after refusal'; exit 1; fi
echo 'PASS NEMESIS refusal is reported and leaves no staged copy'

# wifi_ap_on is recorded in the report; no value (or a failed read) refuses the install.
for value in 1 null '' 0; do
    new_case; printf '%s
' "$value" > "$ACTIONS/ap"; run
    [ "$(result)" = '결과: ok' ] && grep -q 'wifi_ap_on=' "$t/usb/GEN5W-PORTABLE-REPORT/"*.txt
done
new_case; touch "$ACTIONS/ap-fail"; run; [ "$(result)" = '결과: ok' ]
update_setup() {
    new_case; app=$t/root/data/nemesis/apps/gen5w.kr.portable; mkdir -p "$app"; : > "$app/NEMESIS.data"
    printf '#!/bin/sh
echo enabled\|
echo attempt\|
' > "$app/boot.sh"
    echo 'gen5w.kr.portable|0.3.65|installed' > "$ACTIONS/pkg-list"
}
update_setup; printf '1
' > "$ACTIONS/ap"; run
[ "$(result)" = '결과: ok' ] && grep -qx update "$ACTIONS/log" && [ ! -f "$ACTIONS/ap-puts" ]
echo 'PASS wifi_ap_on 1/null/empty/unreadable is recorded, never refuses; update during CarPlay (flag 1) installs without touching the setting'

# Car state 2026-11-13: package registered, postinstall failed, never armed.
new_case; app=$t/root/data/nemesis/apps/gen5w.kr.portable; mkdir -p "$app"; : > "$app/NEMESIS.data"
printf '#!/bin/sh
echo enabled\|
echo attempt\|
' > "$app/boot.sh"
echo 'gen5w.kr.portable|0.3.65|installed' > "$ACTIONS/pkg-list"
run; [ "$(result)" = '결과: ok' ]; grep -qx update "$ACTIONS/log"
new_case; mkdir -p "$app"; : > "$app/NEMESIS.data"; printf '#!/bin/sh
echo enabled\|1
' > "$app/boot.sh"
if run; then echo 'FAIL reinstalled over an armed package'; exit 1; fi
[ "$(result)" = '결과: refused' ] && [ ! -f "$ACTIONS/log" ]
echo 'PASS unarmed leftover is replaced with --update; armed install is refused'

new_case; touch "$ACTIONS/refuse"; mkdir -p "$app"; : > "$app/NEMESIS.data"; printf '#!/bin/sh
echo enabled\|
' > "$app/boot.sh"
echo 'gen5w.kr.portable|0.3.65|installed' > "$ACTIONS/pkg-list"
if run; then echo 'FAIL hid postinstall failure'; exit 1; fi
grep -q '자동 적용은 켜지지 않았습니다' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
echo 'PASS registered-but-unarmed failure is reported as such'

# Refusal must preserve the original inode and avoid stopping existing apps.
old_package() {
    app=$t/root/data/nemesis/apps/gen5w.kr.portable
    mkdir -p "$app"
    : > "$app/NEMESIS.data"
    printf '#!/bin/sh\necho enabled\\|\necho attempt\\|\n' > "$app/boot.sh"
    printf '#!/bin/sh\necho old-hook\n' > "$app/package-preun.sh"
    chmod 750 "$app/package-preun.sh"
    ln "$app/package-preun.sh" "$t/root/old-hook"
    echo 'gen5w.kr.portable|old|installed' > "$ACTIONS/pkg-list"
}
new_case; old_package; touch "$ACTIONS/refuse"
if run; then echo 'FAIL hid update refusal'; exit 1; fi
[ "$app/package-preun.sh" -ef "$t/root/old-hook" ] || { echo 'FAIL refused update lost old hook'; exit 1; }
[ "$(stat -c %a "$app/package-preun.sh")" = 750 ]
echo 'PASS failed update restores original hook inode and mode'
for outcome in success postinstall-failure inplace-failure; do
    new_case; old_package
    if [ "$outcome" != success ]; then
        if [ "$outcome" = inplace-failure ]; then touch "$ACTIONS/inplace-hook-fail"; else touch "$ACTIONS/new-hook-fail"; fi
        if run; then echo 'FAIL hid new package failure'; exit 1; fi
    else run; fi
    grep -qx 'new package hook' "$app/package-preun.sh"
    [ ! "$app/package-preun.sh" -ef "$t/root/old-hook" ]
    [ -z "$(find "$t/root/data" -maxdepth 1 -name 'gen5w-portable-usb-preun.*' -print)" ]
done
echo 'PASS successful update and failed new-package postinstall retain the new hook'

# Active update retires the currently enabled package overlay before NEMESIS
# can replace APKs/hooks. On NEMESIS failure the held overlay is restored; on
# success package migration owns finalization and USB requests one reboot.
new_case; old_package; touch "$ACTIONS/refuse" "$ACTIONS/expect-retirement"; export PORTABLE_TEST_SH=$t/test-shell
if run; then echo 'FAIL hid active update refusal'; exit 1; fi
[ "$(result)" = '결과: failed' ]
grep -qx update-retire "$ACTIONS/log"
grep -qx update-restore "$ACTIONS/log"
retire_line=$(grep -n '^update-retire$' "$ACTIONS/log" | head -n 1 | cut -d: -f1)
[ "$retire_line" -lt "$(grep -n '^update-retired-and-verified$' "$ACTIONS/log" | head -n 1 | cut -d: -f1)" ]
! grep -q 'install ' "$ACTIONS/log"
! grep -q '^package-replace$' "$ACTIONS/log"
[ ! -e "$ACTIONS/retirement-held" ]
[ "$(grep -c '^reboot$' "$ACTIONS/log" || : )" = 0 ]
! grep -q 'zygote' "$ACTIONS/log"
! grep -q 'zygote' "$ACTIONS/toast"

new_case; old_package; touch "$ACTIONS/remove-package-fail"; export PORTABLE_TEST_SH=$t/test-shell
run || { echo 'FAIL same-run fresh retry did not finish the install'; cat "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"; exit 1; }
[ "$(result)" = '결과: ok' ]
grep -q 'retrying as a fresh install' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"
grep -q 'pm reason: .*INSTALL_FAILED_INSUFFICIENT_STORAGE' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"
grep -q 'Package couldn' "$t/usb/GEN5W-PORTABLE-REPORT/nemesis-logcat.txt"
if grep -q 'not found' "$t/usb/GEN5W-PORTABLE-REPORT/nemesis-logcat.txt"; then echo 'FAIL failure capture used a command missing on the car'; exit 1; fi
[ "$(grep -c '^install ' "$ACTIONS/log")" = 2 ]
[ -z "$(find "$t/root/data" -maxdepth 1 -name 'gen5w-portable-update-backup.*' -print)" ]
[ "$(grep -c '^reboot$' "$ACTIONS/log")" = 1 ]
new_case; old_package; touch "$ACTIONS/remove-package-fail-always"; export PORTABLE_TEST_SH=$t/test-shell
if run; then echo 'FAIL hid install failure after package deletion'; exit 1; fi
[ "$(result)" = '결과: failed' ]
grep -q '설치되지 않은 상태' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
! grep -q '복원하지 못했습니다' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
grep -q '== fresh-retry' "$t/usb/GEN5W-PORTABLE-REPORT/nemesis-logcat.txt"
[ ! -e "$t/root/data/gen5w.kr.portable.zip" ]
! grep -q '^reboot$' "$ACTIONS/log"
echo 'PASS pm refusal after NEMESIS removed the package: logcat saved, fresh retry in the same run, honest result'

new_case; old_package; touch "$ACTIONS/expect-retirement"; export PORTABLE_TEST_SH=$t/test-shell
touch "$ACTIONS/retire-fail"
if run; then echo 'FAIL continued after owned overlay retirement failed'; exit 1; fi
[ "$(result)" = '결과: refused' ]
! grep -q 'install ' "$ACTIONS/log"
! grep -q update-restore "$ACTIONS/log"

new_case; old_package; touch "$ACTIONS/expect-retirement"; export PORTABLE_TEST_SH=$t/test-shell
run
[ "$(result)" = '결과: ok' ]
grep -qx update-retire "$ACTIONS/log"
! grep -q update-restore "$ACTIONS/log"
grep -q '^install .*gen5w.kr.portable.zip$' "$ACTIONS/log"
[ "$(grep -n '^update-retire$' "$ACTIONS/log" | head -n 1 | cut -d: -f1)" -lt "$(grep -n '^package-replace$' "$ACTIONS/log" | cut -d: -f1)" ]
[ "$(grep -c '^retirement-finalize$' "$ACTIONS/log")" = 1 ]
[ -f "$ACTIONS/migration-ready" ]
[ ! -f "$ACTIONS/retirement-held" ]
[ "$(grep -c '^reboot$' "$ACTIONS/log")" = 1 ]
! grep -q 'zygote' "$ACTIONS/log"
! grep -q 'zygote' "$ACTIONS/toast"
echo 'PASS enabled update holds owned retirement before replacement, restores on failure, and reboots once on success'

# The deployed 0.3.70 package has no no-zygote update handoff. Its own disable
# path is used only after read-only admission and the staged ZIP have passed.
new_case; old_package; touch "$ACTIONS/legacy-no-handoff"; export PORTABLE_TEST_SH=$t/test-shell
run
[ "$(result)" = '결과: ok' ]
grep -qx legacy-disable "$ACTIONS/log"
grep -q '구버전 적용을 먼저 안전하게 해제합니다.' "$ACTIONS/toast"
grep -q '정상 설치 후 자동 재부팅됩니다. 이때 화면이 한 번 꺼졌다가 다시 켜질 수 있습니다.' "$ACTIONS/toast"
[ "$(grep -c '^reboot$' "$ACTIONS/log")" = 1 ]
echo 'PASS legacy update warns about the transition, disables through its owning path, then reboots after install'

new_case; old_package; touch "$ACTIONS/expect-retirement" "$ACTIONS/migration-fail"; export PORTABLE_TEST_SH=$t/test-shell
if run; then echo 'FAIL accepted update without persistent migration readiness'; exit 1; fi
[ "$(result)" = '결과: failed' ]
[ ! -f "$ACTIONS/migration-ready" ]
[ "$(grep -c '^reboot$' "$ACTIONS/log" || : )" = 0 ]
grep -qx migration-rollback "$ACTIONS/log"
echo 'PASS update without persistent migration readiness does not request reboot'

new_case; touch "$ACTIONS/reboot-fail"
if run; then echo 'FAIL hid automatic reboot request failure'; exit 1; fi
[ "$(result)" = '결과: failed' ]
grep -q '자동 재부팅 요청에 실패' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
grep -qx reboot "$ACTIONS/log"
echo 'PASS successful install reports automatic reboot command failure for manual recovery'

# Leftover persistent install whose package was deleted (2026-11-20 car: the
# 0.3.79 install was refused because build.prop still set the DiPO wrapper).
printf '#!/bin/sh\n[ "$1" = wrap.com.daudio.app.dipo ] && [ -f "$ACTIONS/wrap" ] && cat "$ACTIONS/wrap"\nexit 0\n' > "$t/getprop"
chmod +x "$t/getprop"; export PORTABLE_TEST_GETPROP=$t/getprop
leftover() {
    g=$t/root/data/local/gen5w-portable/persistent
    mkdir -p "$g/bootguard/bin" "$g/recovery" "$t/root/data/local/gen5w-portable/boot"
    rm -f "$ACTIONS/reboot-fail"; echo manifest > "$g/recovery/manifest"; echo 1 > "$t/root/data/local/gen5w-portable/boot/enabled"
    printf '#!/bin/sh\nexit 0\n' > "$g/bootguard/bin/dex-patch"; chmod +x "$g/bootguard/bin/dex-patch"
    printf '#!/bin/sh\necho guard-restore >> "$ACTIONS/log"\nprintf "%%s\n" "$(cat "$ACTIONS/restore-result")" > "$GEN5W_RECOVERY_USB_ROOT/GEN5W-RECOVERY-RESULT.txt"\n' > "$g/bootguard/restore.sh"
    echo '/system/bin/sh /data/nemesis/apps/gen5w.kr.portable/wrap-dipo.sh' > "$ACTIONS/wrap"
}
new_case; leftover
if run; then echo 'FAIL installed over a leftover /system install'; exit 1; fi
[ "$(result)" = '결과: refused' ] || { echo 'FAIL leftover not refused'; cat "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"; exit 1; }
grep -q '업데이트하거나 삭제' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt" || { echo 'FAIL refusal does not say what to do'; exit 1; }
if grep -sEq '^guard-restore$|^reboot$|^install ' "$ACTIONS/log"; then echo 'FAIL leftover refusal changed something'; cat "$ACTIONS/log"; exit 1; fi
[ "$(cat "$t/root/data/local/gen5w-portable/boot/enabled")" = 1 ] || { echo 'FAIL leftover refusal changed boot state'; exit 1; }
echo 'PASS leftover /system install without package: refused with update/remove guidance, nothing changed'

# Install-time Wi-Fi choice: the USB override reaches the package, a stale
# override does not, and the result names the Wi-Fi the install chose.
rm -f "$ACTIONS/wrap" "$ACTIONS/reboot-fail"
new_case; echo dongle > "$ACTIONS/wifi"; : > "$t/usb/GEN5W-FORCE-DONGLE"
run
[ "$(result)" = '결과: ok' ] && grep -qx force-dongle-seen "$ACTIONS/log"
grep -q 'USB Wi-Fi 동글 방식으로 설치했습니다' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
grep -q 'alert: Wi-Fi: USB Wi-Fi 동글 방식' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"
new_case; echo builtin > "$ACTIONS/wifi"; mkdir -p "$t/root/data/nemesis"; : > "$t/root/data/nemesis/gen5wkr.force-dongle"
run
[ "$(result)" = '결과: ok' ] && ! grep -q force-dongle-seen "$ACTIONS/log"
grep -q '내장 Wi-Fi를 씁니다' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
grep -q 'alert: Wi-Fi: 내장 Wi-Fi를 씁니다' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"
new_case; echo none > "$ACTIONS/wifi"
run
grep -q '무선 CarPlay는 동작하지 않습니다' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
grep -q 'alert: Wi-Fi: 내장 Wi-Fi와 지원 동글을 찾지 못해' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"
new_case; echo none > "$ACTIONS/wifi"; mkdir -p "$t/root/data/local/gen5w-portable"; echo 2g-only > "$t/root/data/local/gen5w-portable/wifi-backend-why"
run
grep -q 'alert: Wi-Fi: 꽂힌 USB 동글이 2.4GHz 전용' "$t/usb/GEN5W-PORTABLE-REPORT/LOG.txt"
echo 'PASS USB installer passes GEN5W-FORCE-DONGLE once and shows the chosen Wi-Fi on screen and in the report'

# A read-only USB report folder must never cause boot.sh status redirection to
# abort install or lose logs/RESULT in /data/local/tmp/gen5w-usb-report.
new_case; old_package; export PORTABLE_TEST_SH=/bin/sh
printf '#!/bin/sh\necho status-test-error >&2\nexit 1\n' > "$t/root/data/nemesis/apps/gen5w.kr.portable/boot.sh"
if run; then echo 'FAIL accepted broken boot.sh status'; exit 1; fi
[ "$(result)" = '결과: refused' ]
grep -q 'status-test-error' "$t/usb/GEN5W-PORTABLE-REPORT/RESULT.txt"
grep -q 'status-test-error' "$t/root/data/local/tmp/gen5w-usb-report/RESULT.txt"
new_case; mkdir -p "$t/usb/GEN5W-PORTABLE-REPORT"; chmod 555 "$t/usb/GEN5W-PORTABLE-REPORT"
if ! run >/dev/null 2>&1; then
    chmod 755 "$t/usb/GEN5W-PORTABLE-REPORT"
    echo 'FAIL read-only USB report folder aborted install'; exit 1
fi
chmod 755 "$t/usb/GEN5W-PORTABLE-REPORT"
[ "$(cat "$t/root/data/local/tmp/gen5w-usb-report/RESULT.txt" | head -n 1)" = '결과: ok' ]
echo 'PASS USB installer isolates report writes in /data and reports boot.sh status error details'
