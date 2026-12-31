#!/bin/bash
# Runs every mock test. The shell-package tests need mksh: used directly when
# present, otherwise run through WSL automatically (Git Bash on Windows has no
# mksh). Python and JVM tests run on the host at the same time.
# TEST_JOBS sets the parallelism (default: CPU count).
# Usage: run.sh [shell|python|java]...  (default: all three)
cd "$(dirname "$0")/.."
# This value names a Linux executable used by a Windows Python subprocess.
# Git Bash must not rewrite /mnt/d/... to C:/Program Files/Git/mnt/d/....
export MSYS2_ENV_CONV_EXCL="${MSYS2_ENV_CONV_EXCL:+$MSYS2_ENV_CONV_EXCL;}PORTABLE_BOOTSTRAP_LINUX_JAVA"
out=$(mktemp -d "${TMPDIR:-/tmp}/gen5w-run.XXXXXX") || exit 1

[ $# -gt 0 ] || set -- shell python java
want() { case " $suites " in *" $1 "*) return 0 ;; esac; return 1; }
suites=$*
for suite in $suites; do case $suite in shell|python|java) ;; *) echo "unknown suite $suite" >&2; exit 2 ;; esac; done

shell_mode=skip
if ! want shell; then
    shell_mode=off
elif command -v mksh >/dev/null 2>&1; then
    shell_mode=local
elif command -v wsl.exe >/dev/null 2>&1 && wsl.exe -e sh -c 'command -v mksh' >/dev/null 2>&1; then
    shell_mode=wsl
fi

case $shell_mode in
local) ( bash tests/run-shell.sh >"$out/shell.out" 2>&1; echo $? >"$out/shell.rc" ) & ;;
wsl)
    root=$(pwd -W 2>/dev/null || pwd)
    wslroot=$(printf '%s' "$root" | sed 's#^\([A-Za-z]\):#/mnt/\L\1#')
    ( wsl.exe -e bash -c "cd '$wslroot' && ${TEST_JOBS:+TEST_JOBS=$TEST_JOBS} bash tests/run-shell.sh" 2>&1 | tr -d '\r\0' >"$out/shell.out"
      echo "${PIPESTATUS[0]}" >"$out/shell.rc" ) & ;;
esac

python_tests="tests/unit_commands.py tests/source_revision.py tests/mkpkg_import.py tests/usb_wifi_targets.py tests/usb_wifi_profiles.py tests/iap2_control.py tests/bt_recipe.py tests/dipo_control.py tests/dipo_relay_structure.py tests/dipo_relay_builder.py tests/v039_bt_adapter.py tests/gpm_control.py tests/fastboot_recovery.py tests/recovery_usb.py"
python_tests="$python_tests tests/portable_display_crop.py tests/portable_candidate.py tests/release_package.py tests/test_audio_regions.py tests/hotspot_control.py tests/gpm_guard_builder.py tools/diagnostics/sync.py"
have_jdk=0
command -v javac >/dev/null 2>&1 && command -v java >/dev/null 2>&1 && have_jdk=1
[ "$have_jdk" = 1 ] && python_tests="tests/portable_projection_consent.py tests/portable_display_coordinator.py tests/portable_display_bindings.py tests/portable_display_ui.py tests/portable_auto_launch.py tests/portable_display_probe.py tests/portable_gpm_display.py tests/portable_host_guard.py tests/portable_adapters.py tests/stock_road.py tests/navi_trap_bar.py tests/test_portable_dalvik.py tests/core_lifecycle.py tests/core_route_confirmation.py tests/core_recovery.py tests/dipo_relay_runtime.py tests/gpm_usb_guard_runtime.py $python_tests"

want python && ( bash tests/par.sh python3 $python_tests >"$out/py.out" 2>&1; echo $? >"$out/py.rc" ) &
want java && ( bash tests/java.sh >"$out/jvm.out" 2>&1; echo $? >"$out/jvm.rc" ) &
wait

rc=0
echo "== shell package tests ($shell_mode)"
if [ "$shell_mode" = off ]; then :
elif [ "$shell_mode" = skip ]; then
    echo "SKIP (environment): mksh not found locally or in WSL; shell tests did not run"
    rc=1
else
    cat "$out/shell.out"
    [ "$(cat "$out/shell.rc")" = 0 ] || rc=1
fi
if want python; then
    echo "== Python tests"
    [ "$have_jdk" = 1 ] || echo "SKIP core_lifecycle.py (need both javac and java)"
    cat "$out/py.out"
    [ "$(cat "$out/py.rc")" = 0 ] || rc=1
fi
jvm_rc=0
if want java; then
    echo "== JVM tests (HUD and probe)"
    cat "$out/jvm.out"
    jvm_rc=$(cat "$out/jvm.rc")
    [ "$jvm_rc" = 0 ] || [ "$jvm_rc" = 77 ] || rc=1
fi
rm -rf "$out"

if [ $rc != 0 ]; then echo "SOME TESTS FAILED"
elif [ "$jvm_rc" = 77 ]; then echo "SHELL TESTS PASSED; JVM TESTS SKIPPED (run tests/java.sh with a JDK)"
else echo "ALL TESTS PASSED ($suites)"
fi
exit $rc
