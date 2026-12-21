#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
t=$(mktemp -d /tmp/gen5w-pp-stock.XXXXXX)
trap 'rm -rf "$t"' EXIT
mkdir -p "$t/root/system/app" "$t/bin"
printf fixture-apk > "$t/root/system/app/PhoneProjection.apk"
printf fixture-odex > "$t/root/system/app/PhoneProjection.odex"
cat > "$t/bin/helper" <<'SH'
#!/bin/sh
[ "$1" = sha256 ] || exit 1
sha256sum "$2" | cut -d' ' -f1
SH
chmod +x "$t/bin/helper"
apk=$(sha256sum "$t/root/system/app/PhoneProjection.apk" | cut -d' ' -f1)
odex=$(sha256sum "$t/root/system/app/PhoneProjection.odex" | cut -d' ' -f1)
check() { mksh -c '. tools/portable/projection-stock.sh; projection_stock "$@"' fixture "$@"; }
check "$t/root" "$t/bin/helper" "$apk" "$odex"
! check "$t/root" "$t/bin/helper" || { echo 'FAIL default stock pair accepted fixture'; exit 1; }
! check "$t/root" "$t/bin/helper" "$odex" "$apk" || { echo 'FAIL wrong stock pair'; exit 1; }
mv "$t/root/system/app/PhoneProjection.odex" "$t/old"
printf changed > "$t/root/system/app/PhoneProjection.odex"
! check "$t/root" "$t/bin/helper" "$apk" "$odex" || { echo 'FAIL changed ODEX'; exit 1; }
rm "$t/root/system/app/PhoneProjection.odex"
ln -s "$t/old" "$t/root/system/app/PhoneProjection.odex"
! check "$t/root" "$t/bin/helper" "$apk" "$odex" || { echo 'FAIL symlink ODEX'; exit 1; }
rm "$t/root/system/app/PhoneProjection.odex"
mv "$t/old" "$t/root/system/app/PhoneProjection.odex"
ln -s "$t/bin/helper" "$t/link-helper"
! check "$t/root" "$t/link-helper" "$apk" "$odex" || { echo 'FAIL symlink helper'; exit 1; }
! check "$t/root/../root" "$t/bin/helper" "$apk" "$odex" || { echo 'FAIL traversal'; exit 1; }
! check "$t/root" "$t/bin/missing" "$apk" "$odex" || { echo 'FAIL missing helper'; exit 1; }
echo 'PASS PhoneProjection exact APK/ODEX pair, changed/symlink/traversal/missing helper and default refusal'
