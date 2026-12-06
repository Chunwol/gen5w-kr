#!/system/bin/sh
# Background work yields the CPU to Android (zygote, system_server, stock apps);
# children inherit it. VM 2026-11-21: polling at normal priority starved a stock
# provider until the system_server watchdog reset the unit.
renice 10 $$ >/dev/null 2>&1
HOLD_SCRIPT=${0%/*}/install-hold.sh
. "$HOLD_SCRIPT"
install_hold && exit 0
# Runs as system (the Bluelink apps' own uid). After boot, keeps the reminder
# time far in the future; the stock service can restore an older time from a
# driver profile, so it is checked again every 15 seconds (cheap grep only).
SCRIPT_DIR=${0%/*}
[ "$SCRIPT_DIR" != "$0" ] || SCRIPT_DIR=.
# Runs as uid=system and cannot write root-owned /data/nemesis/gen5wkr.errors.
ERR_PERSIST=no; export ERR_PERSIST
. "$SCRIPT_DIR/common.sh"
GETPROP=${BL_TEST_GETPROP:-getprop}
# Nothing to do before boot; hashing during boot competes with system_server.
until [ "$($GETPROP sys.boot_completed)" = 1 ]; do sleep 5; done
stock_apps || { log 'bluelink: apps are not the checked stock build; reminder left stock'; exit 0; }
orig_missing=
failed=
while [ ! -e "$STOPPING" ]; do
    if [ ! -f "$ORIG" ]; then
        if [ -z "$orig_missing" ]; then
            log 'bluelink: original values not saved; reminder left stock'
            orig_missing=1
        fi
        [ -z "$BL_TEST_ONCE" ] || break
        sleep 15
        continue
    fi
    orig_missing=
    if [ -d "$PREFS_DIR" ]; then
        if [ -f "$UI_OFF" ]; then
            # Turned off from the in-car screen: give the car its own reminder values back once.
            if hidden; then
                if write_prefs restore "$ORIG"; then
                    log 'bluelink: turned off from the screen; original reminder values restored'; failed=
                elif [ -z "$failed" ]; then
                    log 'bluelink: settings file not in the expected shape; left unchanged'; failed=1
                fi
            fi
        elif ! hidden; then
            if write_prefs hide; then
                log 'bluelink: monthly reminder hidden'; failed=
            elif [ -z "$failed" ]; then
                log 'bluelink: settings file not in the expected shape; left unchanged'; failed=1
            fi
        fi
    fi
    [ -z "$BL_TEST_ONCE" ] || break
    sleep 15
done
exit 0
