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
if [ -n "${BL_TEST_GETPROP:-}" ]; then
    until [ "$($GETPROP sys.boot_completed)" = 1 ]; do sleep 5; done
else
    gen5w_bid= gen5w_m= gen5w_elapsed=0 gen5w_n=0 gen5w_line= gen5w_l1= gen5w_rest= gen5w_waited=0
    IFS= read -r gen5w_bid < /proc/sys/kernel/random/boot_id 2>/dev/null || gen5w_bid=
    while :; do
        gen5w_m=
        [ -r /data/nemesis/gen5wkr.boot-ready ] && [ ! -L /data/nemesis/gen5wkr.boot-ready ] && IFS= read -r gen5w_m < /data/nemesis/gen5wkr.boot-ready 2>/dev/null || gen5w_m=
        [ -n "$gen5w_bid" ] && [ "$gen5w_m" = "$gen5w_bid" ] && break
        if [ "$gen5w_elapsed" -gt 0 ] && [ $((gen5w_elapsed % 30)) = 0 ]; then
            [ "$($GETPROP sys.boot_completed 2>/dev/null)" = 1 ] && break
        fi
        sleep 10; gen5w_elapsed=$((gen5w_elapsed + 10))
    done
    while IFS= read -r gen5w_line; do case "$gen5w_line" in processor*) gen5w_n=$((gen5w_n+1));; esac; done < /proc/cpuinfo 2>/dev/null
    [ "$gen5w_n" -gt 0 ] || gen5w_n=1
    while [ "$gen5w_waited" -lt 600 ]; do
        IFS=' ' read -r gen5w_l1 gen5w_rest < /proc/loadavg 2>/dev/null || break
        gen5w_l1=${gen5w_l1%%.*}
        case "$gen5w_l1" in ''|*[!0-9]*) break;; esac
        [ "$gen5w_l1" -ge $((gen5w_n * 2)) ] || break
        sleep 10; gen5w_waited=$((gen5w_waited + 10))
    done
    [ "$gen5w_waited" = 0 ] || sleep 30
    unset gen5w_bid gen5w_m gen5w_elapsed gen5w_n gen5w_line gen5w_l1 gen5w_rest gen5w_waited
fi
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
