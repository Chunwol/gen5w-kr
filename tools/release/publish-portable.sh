#!/usr/bin/env bash
# Publish a portable release from main.
#   tools/release/publish-portable.sh GPL_TARBALL [--draft] [--accept MEMBER]...
# The package is always built here from a fresh checkout (build-portable.sh; needs
# JAVA_HOME and GEN5W_STOCK_SYSTEM) and compared with the previous release.
# --accept    compiled member that changed without a source change, reviewed by hand
# GPL_TARBALL gen5w-kr-dongle-gpl-source.tar.xz (pinned in tools/usb-wifi/gpl-source.sha256)
# Run from a clean main checkout whose HEAD is the merged release commit.
set -euo pipefail
gpl=${1:?gpl source tarball}; shift
gpl=$(cd "$(dirname "$gpl")" && pwd)/$(basename "$gpl")
draft=; accept=()
while [ $# -gt 0 ]; do
  case $1 in
    --draft) draft=--draft; shift ;;
    --accept) accept+=(--accept "${2:?member}"); shift 2 ;;
    *) echo "unknown argument $1" >&2; exit 2 ;;
  esac
done
root=$(git rev-parse --show-toplevel); cd "$root"
[ "$(git branch --show-current)" = main ] || { echo 'run on main' >&2; exit 1; }
[ -z "$(git status --porcelain --untracked-files=no)" ] || { echo 'tracked changes present' >&2; exit 1; }
git fetch -q origin main
[ "$(git rev-parse HEAD)" = "$(git rev-parse origin/main)" ] || { echo 'HEAD is not origin/main' >&2; exit 1; }
ver=$(sed -n 's/^package-version=//p' tools/portable/NEMESIS.data | tr -d '\r')
manifest=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' app/AndroidManifest.xml | head -1)
[ "$ver" = "$manifest" ] || { echo "version mismatch NEMESIS.data=$ver manifest=$manifest" >&2; exit 1; }
grep -q "^## $ver\b\|^## $ver " CHANGELOG.md || { echo "CHANGELOG has no $ver section" >&2; exit 1; }
want=$(awk '{print $1}' tools/usb-wifi/gpl-source.sha256)
[ "$(sha256sum "$gpl" | awk '{print $1}')" = "$want" ] || { echo 'GPL tarball hash differs from pin' >&2; exit 1; }
tag=v$ver
git rev-parse -q --verify "refs/tags/$tag" >/dev/null && { echo "tag $tag exists" >&2; exit 1; }

out=$(mktemp -d)
cleanup() { rc=$?; trap - EXIT; rm -rf "$out"; exit "$rc"; }
trap cleanup EXIT
build=.build/release-$ver
bash tools/release/build-portable.sh "$build"
zip=$build/gen5w.kr.portable-$ver.zip
previous=$(gh release view --json tagName --jq .tagName)
gh release download "$previous" -p gen5w.kr.portable.zip -O "$out/previous.zip"
echo "comparing with $previous"
"${PYTHON:-python}" tools/release/check_package.py "$zip" --previous "$out/previous.zip" ${accept[@]+"${accept[@]}"}
mkdir "$out/usb"
cp "$zip" "$out/usb/gen5w.kr.portable.zip"
( cd "$out/usb" && md5sum gen5w.kr.portable.zip | awk '{print $1" *gen5w.kr.portable.zip"}' > gen5w.kr.portable.zip.md5 )
cp tools/portable/usb/NEMESIS.data tools/portable/usb/NEMESIS.sh "tools/portable/usb/USB사용안내.txt" "$out/usb/"
"${PYTHON:-python}" - "$out/usb" "$out/gen5w-kr-usb.zip" <<'PY2'
import sys, zipfile, os
src, dst = sys.argv[1], sys.argv[2]
names = ['NEMESIS.data', 'NEMESIS.sh', 'gen5w.kr.portable.zip', 'gen5w.kr.portable.zip.md5', 'USB사용안내.txt']
with zipfile.ZipFile(dst, 'w', zipfile.ZIP_DEFLATED) as z:
    for n in names:
        info = zipfile.ZipInfo(n, (1980, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        info.flag_bits |= 0x800  # UTF-8 names
        info.external_attr = (0o755 if n.endswith('.sh') else 0o644) << 16
        with open(os.path.join(src, n), 'rb') as f:
            z.writestr(info, f.read())
PY2
cp "$zip" "$out/gen5w.kr.portable.zip"
git archive --format=zip -o "$out/gen5w-kr-source.zip" HEAD
cp "$gpl" "$out/gen5w-kr-dongle-gpl-source.tar.xz"
( cd "$out" && sha256sum gen5w-kr-usb.zip gen5w.kr.portable.zip gen5w-kr-source.zip gen5w-kr-dongle-gpl-source.tar.xz > RELEASE-SHA256SUMS && cat RELEASE-SHA256SUMS )

notes=$out/notes.md
{
  echo "설치 방법: \`gen5w-kr-usb.zip\`의 압축을 풀어 안의 파일 5개를 USB 맨 바깥에 복사하고, 차가 켜진 뒤 꽂아 NEMESIS 실행에 **예**를 누릅니다. 자세한 순서는 [설치 가이드](https://github.com/Chunwol/gen5w-kr/blob/main/docs/beginner-guide.md)를 보세요."
  echo
  awk -v v="$ver" '$0 ~ "^## "v"( |$)" {p=1; next} p && /^## / {exit} p' CHANGELOG.md
} > "$notes"
args=(--target "$(git rev-parse HEAD)" --title "Gen5W KR $tag" --notes-file "$notes" --latest)
[ "$draft" = --draft ] && args+=(--draft)
gh release create "$tag" "${args[@]}" "$out/gen5w-kr-usb.zip" "$out/gen5w.kr.portable.zip" \
  "$out/gen5w-kr-source.zip" "$out/gen5w-kr-dongle-gpl-source.tar.xz" "$out/RELEASE-SHA256SUMS"
git fetch -q --tags origin
echo "published $tag"
