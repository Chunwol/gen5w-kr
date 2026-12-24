#!/bin/bash
# Shell-package tests. They need mksh, so run.sh starts this under WSL when the
# host shell (Git Bash) has none. Slowest tests come first for shorter wall time.
# Usage: run-shell.sh [serial|portable|parallel-1|parallel-2]...  (default: every part)
# CI runs each part in its own job; the parts do not depend on each other.
cd "$(dirname "$0")/.."
command -v mksh >/dev/null 2>&1 || { echo "mksh not found"; exit 78; }
[ $# -gt 0 ] || set -- serial portable parallel-1 parallel-2
rc=0
limit=
command -v timeout >/dev/null 2>&1 && limit="timeout -k 10 ${TEST_TIMEOUT:-600}"
step() {
    local start=$SECONDS r
    $limit "$@"; r=$?
    echo "== rc=$r $((SECONDS - start))s $*"
    [ "$r" = 0 ]
}
serial() {
    step bash tests/nemesis-minimum.sh || rc=1
    step bash tests/dongle-test-mode.sh || rc=1
    step bash tests/service-quiescence.sh || rc=1
    step bash tests/service-install-hold.sh || rc=1
    step bash tests/logring.sh || rc=1
    step bash tests/entry-auto-reboot.sh || rc=1
    step bash tests/error-persistence.sh || rc=1
    step bash tests/local-hotspot.sh || rc=1
    step bash tests/local-hotspot-remount.sh || rc=1
    step bash tests/usb-rollback-finalize.sh || rc=1
    step bash tests/stock-recover.sh || rc=1
    step bash tests/recovery-cache.sh || rc=1
    step mksh tests/error-journal.sh || rc=1
    step bash tests/error-boundaries.sh || rc=1
    step bash tests/report-history.sh || rc=1
    step bash tests/entry-errors.sh || rc=1
    step mksh tests/bridge-retry.sh || rc=1
    echo "== shell syntax (mksh -n)"
    files=$(find packages probe/package probe/usb tools -name '*.sh')
    for f in $files; do
        mksh -n "$f" || { echo "FAIL syntax $f"; rc=1; }
    done
    for f in $(find packages probe/package probe/usb tools -name '*.sh' -o -name '*.data' -o -name '*.xml'); do
        grep -q $'\r' "$f" && { echo "FAIL CRLF in $f"; rc=1; }
    done
}
portable() {
    step python3 tests/portable_display_state.py || rc=1
    step python3 tests/portable_display_thumb.py || rc=1
    step python3 tests/portable_screen_read.py || rc=1
    step python3 tests/portable_display_stock.py || rc=1
    step python3 tests/portable_display_protocol.py || rc=1
    step python3 tests/portable_display_install.py || rc=1
    step python3 tests/portable_display_provenance.py || rc=1
    step python3 tests/portable_display_memory.py || rc=1
    step python3 tests/portable_display_modules.py || rc=1
    step python3 tests/portable_display_prepare.py || rc=1
    step python3 tests/portable_display_native_prepare.py || rc=1
    step python3 tests/portable_display_session.py || rc=1
    step python3 tests/portable_display_setup_order.py || rc=1
    step python3 tests/portable_lane.py || rc=1
    step bash tests/portable_label.sh || rc=1
    step bash tests/portable_projection_stock.sh || rc=1
    step python3 tests/portable_lock.py || rc=1
    step python3 tests/portable_recovery_usb.py || rc=1
    step python3 tests/portable_recovery_restore.py || rc=1
    step python3 tests/portable_persistent_migrate.py || rc=1
    step python3 tests/portable_recovery_bundle.py || rc=1
    step python3 tests/portable_supervision.py || rc=1
    step python3 tests/portable_startup_cancel.py || rc=1
    step python3 tests/portable_host_start.py || rc=1
    step python3 tests/portable_worker_evidence.py || rc=1
    step bash tests/portable_diagnostics.sh || rc=1
    step bash tests/portable_debug.sh || rc=1
    step python3 tests/portable_commit_order.py || rc=1
    step python3 tests/portable_preflight_retry.py || rc=1
}
parallel_1() {
    bash tests/par.sh bash \
        tests/portable_rescue.sh tests/portable_ap.sh tests/portable_boot.sh tests/portable_persistent_start.sh \
        tests/portable_runtime.sh tests/portable_check.sh tests/portable_state_reset.sh \
        tests/portable_install_cost.sh tests/portable_service.sh tests/portable_dongle.sh tests/integrated.sh#1 \
        tests/bridge.sh tests/timer.sh tests/check.sh tests/wireless.sh tests/bootguard.sh tests/recovery.sh \
        tests/integrated.sh#2 tests/bootguard-runtime.sh tests/relay-gate.sh tests/bootguard-dongle.sh \
        tests/fat32-integrated.sh tests/diag.sh tests/uilog.sh tests/integrated-zip.sh tests/detect.sh \
        tests/stock-projection-source.sh tests/request-envelope.sh || rc=1
    # Python tests that start mksh themselves.
    bash tests/par.sh python3 tests/dongle_runtime.py tests/broker_diagnostics.py tests/diagnostic_concurrency.py tests/portable_dropbox.py || rc=1
}
parallel_2() {
    bash tests/par.sh bash \
        tests/portable_usb.sh tests/portable_framework.sh tests/portable_package.sh tests/portable_overlay.sh \
        tests/portable_session.sh tests/portable_bootguard.sh tests/portable_prepare.sh \
        tests/portable_package_post.sh tests/portable_wifi_backend.sh tests/integrated.sh#3 \
        tests/integrated-edge.sh tests/gpm-relay.sh tests/dongle.sh tests/drivelog.sh tests/audio.sh \
        tests/system-reinstall.sh tests/installation-recovery.sh tests/integrated-build.sh \
        tests/wireless-preserve.sh tests/bootguard-rollback.sh tests/bluelink.sh tests/dongle-snapshot.sh \
        tests/core.sh tests/wireless-legacy.sh tests/hud-variant-report.sh tests/collect.sh tests/standalone.sh \
        tests/adb-health.sh || rc=1
    # This fixture intentionally uses the real authored app cmdline. The legacy
    # installer scans real /proc and correctly refuses a running authored app, so
    # this test must not overlap those tests.
    step bash tests/portable_ui.sh || rc=1
    step bash tests/portable_drivelog.sh || rc=1
}
# portable_recovery_bundle.py packs the ARM helper, so build it where an NDK is known (CI).
if [ -n "${ANDROID_NDK_HOME:-}" ]; then
    python3 tools/portable/build.py || exit 1
else
    python3 tools/portable/build.py --host-only || exit 1
fi
for part in "$@"; do
    case $part in
        serial) serial ;; portable) portable ;; parallel-1) parallel_1 ;; parallel-2) parallel_2 ;;
        *) echo "unknown part $part" >&2; exit 2 ;;
    esac
done
exit $rc
