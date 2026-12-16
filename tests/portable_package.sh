#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
t=$(mktemp -d /tmp/g5p-package.XXXXXX)
trap 'rc=$?; rm -rf "$t"; exit $rc' EXIT
mkdir -p "$t/package/bin" "$t/actions"
cp tools/portable/package-pre.sh "$t/package/"
cp .build/portable/dex-patch-host "$t/package/bin/dex-patch"
echo authored > "$t/package/payload"
(cd "$t/package"; sha256sum payload package-pre.sh bin/dex-patch > SHA256SUMS)
cat > "$t/adapter" <<'SH'
#!/bin/bash
case "$1" in
 version) cat "$ACTIONS/version";;
 packages) cat "$ACTIONS/packages";;
 healthy) [ ! -f "$ACTIONS/unhealthy" ];;
 installed) [ -f "$ACTIONS/existing" ];;
 retirement) cat "$ACTIONS/retirement" 2>/dev/null || echo none;;
 overlay-state) cat "$ACTIONS/overlay-state" 2>/dev/null || echo absent;;
 state-reset) echo state-reset >> "$ACTIONS/log"; [ ! -f "$ACTIONS/reset-fail" ];;
 *) exit 1;;
esac
SH
chmod +x "$t/adapter"
export PORTABLE_TEST_PACKAGE_ADAPTER=$t/adapter ACTIONS=$t/actions
run() { mksh "$t/package/package-pre.sh"; }
# Native NEMESIS extracts all regular ZIP members as 0644, ignoring ZIP modes.
chmod 644 "$t/package/bin/dex-patch" "$t/package/package-pre.sh"
: > "$ACTIONS/packages"
echo 1.16.7 > "$ACTIONS/version"; run
[ -x "$t/package/bin/dex-patch" ] && [ -x "$t/package/package-pre.sh" ]
for version in 1.14 1.16.6 unknown 01.16.7 1.16.7.1; do
 echo "$version" > "$ACTIONS/version"
 if run >/dev/null 2>&1; then echo "FAIL accepted NEMESIS $version"; exit 1; fi
done
echo 1.16.10 > "$ACTIONS/version"; run
touch "$ACTIONS/existing"
if run >/dev/null 2>&1; then echo 'FAIL replaced another installation'; exit 1; fi
rm "$ACTIONS/existing"
for package in gen5w.kr.bridge gen5w.kr.core wireless.projection enhanced.projection projection.tbt; do
 echo "$package|existing|0|service" > "$ACTIONS/packages"
 if run >/dev/null 2>&1; then echo "FAIL ignored package conflict $package"; exit 1; fi
done
: > "$ACTIONS/packages"
echo retired-pending > "$ACTIONS/overlay-state"
echo held > "$ACTIONS/retirement"
echo 'gen5w.kr.portable|0.3.72|installed' > "$ACTIONS/packages"
run
echo active > "$ACTIONS/overlay-state"
if run >/dev/null 2>&1; then echo 'FAIL replaced portable package without a held retirement'; exit 1; fi
echo retired-pending > "$ACTIONS/overlay-state"
echo none > "$ACTIONS/retirement"; touch "$ACTIONS/reset-fail"
if run >/dev/null 2>&1; then echo 'FAIL replaced portable package without held retirement or verified state reset'; exit 1; fi
rm -f "$ACTIONS/reset-fail"
: > "$ACTIONS/packages"
echo absent > "$ACTIONS/overlay-state"
touch "$ACTIONS/unhealthy"
if run >/dev/null 2>&1; then echo 'FAIL installed without healthy Android'; exit 1; fi
rm "$ACTIONS/unhealthy"
echo changed > "$t/package/payload"
if run >/dev/null 2>&1; then echo 'FAIL ignored payload checksum'; exit 1; fi
echo authored > "$t/package/payload"
ln -s payload "$t/package/link"
(cd "$t/package"; sha256sum link > SHA256SUMS)
if run >/dev/null 2>&1; then echo 'FAIL accepted symlink payload'; exit 1; fi
# Vehicle 2026-11-19: NEMESIS --update removes the old app folder before this
# preinstall. Without a same-boot handoff, earlier state goes through the
# verified staged state-reset.sh, never through the old package's scripts.
rm -f "$t/package/link"; (cd "$t/package"; sha256sum payload package-pre.sh bin/dex-patch > SHA256SUMS)
echo 'gen5w.kr.portable|0.3.72|installed' > "$ACTIONS/packages"; echo none > "$ACTIONS/retirement"; rm -f "$ACTIONS/log"
run; grep -qx state-reset "$ACTIONS/log"
touch "$ACTIONS/reset-fail"
if run >/dev/null 2>&1; then echo 'FAIL installed although earlier state could not be retired'; exit 1; fi
rm -f "$ACTIONS/reset-fail" "$ACTIONS/log"; echo held > "$ACTIONS/retirement"; echo retired-pending > "$ACTIONS/overlay-state"
run; [ ! -f "$ACTIONS/log" ] || ! grep -q state-reset "$ACTIONS/log"
: > "$ACTIONS/packages"
if run >/dev/null 2>&1; then echo 'FAIL accepted a handoff without an installed package'; exit 1; fi
# The USB installer's same-run fresh retry (NEMESIS removed the old package
# and its registration) continues the handoff only with this boot's marker.
rr=$t/retry-root; mkdir -p "$rr/data/local/gen5w-portable/boot"; echo this-boot > "$t/retry-boot"
echo other-boot > "$rr/data/local/gen5w-portable/boot/update-retry"
if PORTABLE_TEST_ROOT=$rr PORTABLE_TEST_BOOT_ID_FILE=$t/retry-boot run >/dev/null 2>&1; then echo 'FAIL accepted a retry marker from another boot'; exit 1; fi
echo this-boot > "$rr/data/local/gen5w-portable/boot/update-retry"
out=$(PORTABLE_TEST_ROOT=$rr PORTABLE_TEST_BOOT_ID_FILE=$t/retry-boot run); case "$out" in *'continuing the update handoff'*) :;; *) echo 'FAIL same-boot retry marker was not honoured'; exit 1;; esac
[ ! -f "$ACTIONS/log" ] || ! grep -q state-reset "$ACTIONS/log"
echo 'PASS same-boot retry marker continues a handoff after NEMESIS removed the package'
echo none > "$ACTIONS/retirement"; rm -f "$ACTIONS/log"
r=$t/root; stage=$r/data/local/tmp/nemesis/stage/gen5w.kr.portable
mkdir -p "$stage/bin" "$r/data/local/gen5w-portable/boot"
cp tools/portable/package-pre.sh tools/portable/state-reset.sh tools/portable/overlay.sh "$stage/"
cp .build/portable/dex-patch-host "$stage/bin/dex-patch"
(cd "$stage"; sha256sum package-pre.sh state-reset.sh overlay.sh bin/dex-patch > SHA256SUMS)
chmod 644 "$stage"/*.sh "$stage/bin/dex-patch"
cat > "$t/adapter2" <<'SH'
#!/bin/bash
case "$1" in
 version) echo 1.16.7;;
 packages) echo 'gen5w.kr.portable|0.3.72|installed';;
 healthy) :;;
 installed) exit 1;;
 retirement) echo none;;
 state-reset) exit 99;;
 *) exit 1;;
esac
SH
chmod +x "$t/adapter2"; : > "$t/mounts"; echo staged-boot > "$t/boot_id"
run_staged() {
 PORTABLE_TEST_PACKAGE_ADAPTER=$t/adapter2 PORTABLE_TEST_SH=mksh PORTABLE_TEST_MOUNTS=$t/mounts \
 PORTABLE_TEST_ROOT=$r PORTABLE_TEST_BOOT_ID_FILE=$t/boot_id PORTABLE_TEST_GETPROP=true \
 mksh "$stage/package-pre.sh"
}
echo 0 > "$r/data/local/gen5w-portable/boot/enabled"
run_staged || { echo 'FAIL staged state-reset did not retire disabled earlier state'; exit 1; }
[ ! -e "$r/data/local/gen5w-portable/boot" ] && ls -d "$r/data/local/gen5w-portable/retired"/staged-boot-* >/dev/null
mkdir -p "$r/data/local/gen5w-portable/boot"; echo 1 > "$r/data/local/gen5w-portable/boot/enabled"
if run_staged >/dev/null 2>&1; then echo 'FAIL staged state-reset accepted an enabled earlier package'; exit 1; fi
# Vehicle 2026-12-16: an update failed on 2026-12-15 after update-retire wrote
# update-held; the car was then switched off. Every later install read that
# marker with the old boot id and refused ("update-handoff state is
# unreadable") forever. A marker from another boot is no live handoff: the
# reboot already dropped the retired view, so state-reset.sh judges it.
cat > "$t/adapter3" <<'SH'
#!/bin/bash
case "$1" in
 version) echo 1.16.7;;
 packages) echo 'gen5w.kr.portable|0.3.72|installed';;
 healthy) :;;
 installed) exit 1;;
 overlay-state) echo retired-pending;;
 *) exit 99;;
esac
SH
chmod +x "$t/adapter3"
run_real() {
 PORTABLE_TEST_PACKAGE_ADAPTER=$t/adapter3 PORTABLE_TEST_SH=mksh PORTABLE_TEST_MOUNTS=$t/mounts \
 PORTABLE_TEST_ROOT=$r PORTABLE_TEST_BOOT_ID_FILE=$t/boot_id PORTABLE_TEST_GETPROP=true \
 mksh "$stage/package-pre.sh"
}
B=$r/data/local/gen5w-portable/boot
rm -rf "$r/data/local/gen5w-portable"; mkdir -p "$B"
echo 0 > "$B/enabled"; echo update-held > "$B/reason"
echo 'previous-boot|1|committed|committed' > "$B/update-held"
out=$(run_real 2>&1) || { echo "FAIL stale update-held from an earlier boot blocked the install: $out"; exit 1; }
[ ! -e "$B/update-held" ] && ls "$r/data/local/gen5w-portable/retired"/staged-boot-*/boot/update-held >/dev/null ||
 { echo 'FAIL stale update-held was not retired by state-reset'; exit 1; }
rm -rf "$r/data/local/gen5w-portable"; mkdir -p "$B"
echo 1 > "$B/enabled"; echo 'previous-boot|1|committed|committed' > "$B/update-held"
if run_real >/dev/null 2>&1; then echo 'FAIL stale marker bypassed the enabled-package refusal'; exit 1; fi
rm -rf "$r/data/local/gen5w-portable"; mkdir -p "$B"
echo 0 > "$B/enabled"; echo 'staged-boot|1|committed|committed' > "$B/update-held"
run_real >/dev/null 2>&1 && [ -e "$B/update-held" ] || { echo 'FAIL same-boot handoff was not continued'; exit 1; }
echo 'staged-boot|1|committed|committed|extra' > "$B/update-held"
if run_real >/dev/null 2>&1; then echo 'FAIL accepted a malformed update-held marker'; exit 1; fi
echo 'PASS stale update-held from an earlier boot goes through state-reset; same-boot handoff kept; malformed refused'
echo 'PASS earlier state: handoff continued, otherwise retired by the verified staged state-reset (enabled refused)'
echo 'PASS package preflight: version floor, healthy Android, app ownership, retired-pending update gate, exact payload and symlink refusal'
