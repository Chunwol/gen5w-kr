#!/usr/bin/env bash
# Build the portable package from a fresh checkout of HEAD.
#   GEN5W_STOCK_SYSTEM=<private /system copy> JAVA_HOME=<jdk> \
#     tools/release/build-portable.sh OUTPUT_DIR
# Git-ignored files left in this checkout cannot reach the package: everything is
# compiled again in a temporary worktree (#15: a stale audio-patch shipped in
# v0.3.172-v0.3.174). Result: OUTPUT_DIR/gen5w.kr.portable-<ver>.zip
set -euo pipefail
out=${1:?output directory}
: "${JAVA_HOME:?set JAVA_HOME}" "${GEN5W_STOCK_SYSTEM:?set GEN5W_STOCK_SYSTEM (private build input)}"
sdk=${ANDROID_SDK_ROOT:-$HOME/AppData/Local/Android/Sdk}
ndk=${ANDROID_NDK_HOME:-$sdk/ndk/27.2.12479018}
py=${PYTHON:-python}
root=$(git rev-parse --show-toplevel); cd "$root"
[ -z "$(git status --porcelain --untracked-files=no)" ] || { echo 'tracked changes present' >&2; exit 1; }
[ ! -e "$out" ] || { echo "$out exists" >&2; exit 1; }
[ -f "$GEN5W_STOCK_SYSTEM/lib/libdvm.so" ] || { echo 'GEN5W_STOCK_SYSTEM has no lib/libdvm.so' >&2; exit 1; }
stock=$(cd "$GEN5W_STOCK_SYSTEM" && pwd)
mkdir -p "$out"; out=$(cd "$out" && pwd)
src=$out/src
# Capture the code: an EXIT trap alone hides a failure on some bash versions.
cleanup() { rc=$?; trap - EXIT; cd "$root"; git worktree remove --force "$src" >/dev/null 2>&1 || true; exit "$rc"; }
trap cleanup EXIT
git worktree add -q --detach "$src" HEAD
cd "$src"
inputs=.build/release/inputs
mkdir -p "$inputs" "$out/log"
pids=()
"$py" tools/audio/build.py --ndk "$ndk" > "$out/log/audio.log" 2>&1 & pids+=($!)
"$py" tools/portable/build.py --ndk "$ndk" > "$out/log/patcher.log" 2>&1 & pids+=($!)
"$py" tools/portable/dalvik/build.py --java-home "$JAVA_HOME" --ndk "$ndk" --d8 "$sdk/build-tools/36.0.0/lib/d8.jar" \
  --stock-system "$stock" --android-jar "$sdk/platforms/android-36/android.jar" --output "$inputs/dalvik" > "$out/log/dalvik.log" 2>&1 & pids+=($!)
"$py" tools/portable/build_apps.py --sdk "$sdk" --output "$inputs/apps" > "$out/log/apps.log" 2>&1 & pids+=($!)
for pid in "${pids[@]}"; do
  wait "$pid" || { tail -n 20 "$out"/log/*.log >&2; echo 'build step failed' >&2; exit 1; }
done
cp .build/portable/dex-patch "$inputs/dex-patch"
ver=$(sed -n 's/^package-version=//p' tools/portable/NEMESIS.data | tr -d '\r')
zip=$out/gen5w.kr.portable-$ver.zip
"$py" tools/portable/candidate.py --runtime --inputs "$inputs" --output .build/release/candidate
"$py" tools/portable/artifact.py .build/release/candidate --zip "$zip"
"$py" tools/release/check_package.py "$zip"
mv "$inputs" "$out/inputs"
echo "built $zip"
