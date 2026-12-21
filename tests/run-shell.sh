#!/bin/bash
# Shell-package tests. They need mksh, so run.sh starts this under WSL when the
# host shell (Git Bash) has none. Slowest tests come first for shorter wall time.
cd "$(dirname "$0")/.."
command -v mksh >/dev/null 2>&1 || { echo "mksh not found"; exit 78; }
rc=0
bash tests/nemesis-minimum.sh || rc=1
bash tests/dongle-test-mode.sh || rc=1
bash tests/service-quiescence.sh || rc=1
bash tests/service-install-hold.sh || rc=1
bash tests/logring.sh || rc=1
bash tests/entry-auto-reboot.sh || rc=1
bash tests/error-persistence.sh || rc=1
bash tests/local-hotspot.sh || rc=1
bash tests/local-hotspot-remount.sh || rc=1
bash tests/usb-rollback-finalize.sh || rc=1
bash tests/stock-recover.sh || rc=1
bash tests/recovery-cache.sh || rc=1
mksh tests/error-journal.sh || rc=1
bash tests/error-boundaries.sh || rc=1
bash tests/report-history.sh || rc=1
bash tests/entry-errors.sh || rc=1
mksh tests/bridge-retry.sh || rc=1
echo "== shell syntax (mksh -n)"
files=$(find packages probe/package probe/usb tools -name '*.sh')
for f in $files; do
    mksh -n "$f" || { echo "FAIL syntax $f"; rc=1; }
done
for f in $(find packages probe/package probe/usb tools -name '*.sh' -o -name '*.data' -o -name '*.xml'); do
    grep -q $'\r' "$f" && { echo "FAIL CRLF in $f"; rc=1; }
done
python3 tools/portable/build.py --host-only || exit 1
python3 tests/portable_display_state.py || exit 1
python3 tests/portable_display_thumb.py || exit 1
python3 tests/portable_display_stock.py || exit 1
python3 tests/portable_display_protocol.py || exit 1
python3 tests/portable_display_install.py || exit 1
python3 tests/portable_display_provenance.py || exit 1
python3 tests/portable_display_memory.py || exit 1
python3 tests/portable_display_modules.py || exit 1
python3 tests/portable_display_prepare.py || exit 1
python3 tests/portable_display_native_prepare.py || exit 1
python3 tests/portable_display_session.py || exit 1
python3 tests/portable_display_setup_order.py || exit 1
python3 tests/portable_lane.py || exit 1
bash tests/portable_label.sh || exit 1
bash tests/portable_projection_stock.sh || exit 1
python3 tests/portable_lock.py || exit 1
python3 tests/portable_recovery_usb.py || exit 1
python3 tests/portable_recovery_restore.py || exit 1
python3 tests/portable_persistent_migrate.py || exit 1
python3 tests/portable_recovery_bundle.py || exit 1
python3 tests/portable_supervision.py || exit 1
python3 tests/portable_startup_cancel.py || exit 1
python3 tests/portable_host_start.py || exit 1
python3 tests/portable_worker_evidence.py || exit 1
bash tests/portable_diagnostics.sh || exit 1
bash tests/portable_debug.sh || exit 1
python3 tests/portable_commit_order.py || exit 1
python3 tests/portable_preflight_retry.py || exit 1
echo "== shell package tests (parallel)"
bash tests/par.sh bash \
    tests/portable_rescue.sh tests/portable_usb.sh tests/portable_ap.sh tests/portable_framework.sh tests/portable_boot.sh tests/portable_package.sh tests/portable_persistent_start.sh tests/portable_overlay.sh tests/portable_runtime.sh tests/portable_session.sh tests/portable_check.sh \
    tests/portable_bootguard.sh tests/portable_state_reset.sh tests/portable_prepare.sh tests/portable_install_cost.sh tests/portable_package_post.sh tests/portable_service.sh tests/portable_wifi_backend.sh tests/portable_dongle.sh \
    tests/integrated.sh#3 tests/integrated.sh#1 tests/integrated-edge.sh tests/bridge.sh tests/gpm-relay.sh tests/timer.sh tests/dongle.sh tests/check.sh \
    tests/drivelog.sh tests/wireless.sh tests/audio.sh tests/bootguard.sh tests/system-reinstall.sh \
    tests/recovery.sh tests/installation-recovery.sh tests/integrated.sh#2 tests/integrated-build.sh tests/bootguard-runtime.sh tests/wireless-preserve.sh \
    tests/relay-gate.sh tests/bootguard-rollback.sh tests/bootguard-dongle.sh tests/bluelink.sh \
    tests/fat32-integrated.sh tests/dongle-snapshot.sh tests/diag.sh tests/core.sh tests/uilog.sh tests/wireless-legacy.sh \
    tests/integrated-zip.sh tests/hud-variant-report.sh tests/detect.sh tests/collect.sh \
    tests/stock-projection-source.sh tests/standalone.sh tests/request-envelope.sh tests/adb-health.sh || rc=1
# Python tests that start mksh themselves.
bash tests/par.sh python3 tests/dongle_runtime.py tests/broker_diagnostics.py tests/diagnostic_concurrency.py tests/portable_dropbox.py || rc=1
# This fixture intentionally uses the real authored app cmdline. The legacy
# installer scans real /proc and correctly refuses a running authored app, so
# this test must not overlap those tests.
bash tests/portable_ui.sh || rc=1
bash tests/portable_drivelog.sh || rc=1
exit $rc
