#!/system/bin/sh
# Background work yields the CPU to Android (zygote, system_server, stock apps);
# children inherit it. VM 2026-11-21: polling at normal priority starved a stock
# provider until the system_server watchdog reset the unit.
renice 10 $$ >/dev/null 2>&1
HOLD_SCRIPT=${0%/*}/install-hold.sh
. "$HOLD_SCRIPT"
install_hold && exit 0
# Closes the stock start-up warning as soon as its confirm button becomes
# active (instead of the stock 10 seconds), without changing SystemUI.
# SystemUI enables the screen and button in enableScreen(), which ends by
# running its timer check; that check writes the state line below. SystemUI logs its own timer decision (Slog, system buffer):
#   "mScreenEnabled : ..."   state line, written each time it (re)arms the timer
#   "ConsentScreenTimeout is not executed ..."   the check failed, timer cancelled
#   "Locale Setting Button pressed ..."          timer cancelled
#   "confirm() : ConsentScreen is going to close"  closed
# We arm only when the state line passes the same check SystemUI uses and no
# failure line follows, cancel on everything that cancels the stock timer, and
# then send the stock close request, which runs the same confirm() as the stock
# timer. If we miss anything, the stock 10 second timer still applies.
SCRIPT_DIR=${0%/*}
[ "$SCRIPT_DIR" != "$0" ] || SCRIPT_DIR=.
. "$SCRIPT_DIR/common.sh"
DELAY=${TIMER_TEST_DELAY:-0}
LOGCAT=${TIMER_TEST_LOGCAT:-logcat}
AM=${TIMER_TEST_AM:-am}
GETPROP=${TIMER_TEST_GETPROP:-getprop}
RUN=$PKG/run
GEN=$RUN/generation
# Production does nothing until boot completes: the SystemUI hash check and a
# logcat reader during boot compete with zygote and system_server. Without -T a
# later reader still replays the whole buffer, so no consent line is missed.
# Tests drive boot state themselves.
if [ -z "${TIMER_TEST_GETPROP:-}" ]; then
    # Wait on persistent-start's boot-ready marker (0 forks during boot, 1 s granularity),
    # falling back to getprop every 30 s, then let 1-vCPU load settle before logcat/md5.
    gen5w_bid= gen5w_m= gen5w_elapsed=0 gen5w_n=0 gen5w_line= gen5w_l1= gen5w_rest= gen5w_waited=0
    IFS= read -r gen5w_bid < /proc/sys/kernel/random/boot_id 2>/dev/null || gen5w_bid=
    while :; do
        gen5w_m=
        [ -r /data/nemesis/gen5wkr.boot-ready ] && [ ! -L /data/nemesis/gen5wkr.boot-ready ] && IFS= read -r gen5w_m < /data/nemesis/gen5wkr.boot-ready 2>/dev/null || gen5w_m=
        [ -n "$gen5w_bid" ] && [ "$gen5w_m" = "$gen5w_bid" ] && break
        if [ "$gen5w_elapsed" -gt 0 ] && [ $((gen5w_elapsed % 30)) = 0 ]; then
            [ "$("$GETPROP" sys.boot_completed 2>/dev/null)" = 1 ] && break
        fi
        sleep 1; gen5w_elapsed=$((gen5w_elapsed + 1))
    done
    while IFS= read -r gen5w_line; do case "$gen5w_line" in processor*) gen5w_n=$((gen5w_n+1));; esac; done < /proc/cpuinfo 2>/dev/null
    [ "$gen5w_n" -gt 0 ] || gen5w_n=1
    while [ "$gen5w_waited" -lt 600 ]; do
        IFS=' ' read -r gen5w_l1 gen5w_rest < /proc/loadavg 2>/dev/null || break
        gen5w_l1=${gen5w_l1%%.*}
        case "$gen5w_l1" in ''|*[!0-9]*) break;; esac
        [ "$gen5w_l1" -ge $((gen5w_n * 2)) ] || break
        sleep 5; gen5w_waited=$((gen5w_waited + 5))
    done
    [ "$gen5w_waited" = 0 ] || sleep 15
    unset gen5w_bid gen5w_m gen5w_elapsed gen5w_n gen5w_line gen5w_l1 gen5w_rest gen5w_waited
fi
stock_systemui || { log 'timer: SystemUI.odex is not a recognised stock file; stock 10 second timer kept'; exit 0; }
[ ! -L "$RUN" ] || exit 1
mkdir -p "$RUN" || exit 1
log 'timer: started, listening for ConsentScreen state'
# Each event takes the next number; a pending close fires only if no event followed it.
bump() {
    gen=$(cat "$GEN" 2>/dev/null)
    case "$gen" in ''|*[!0-9]*) gen=0;; esac
    gen=$((gen + 1)); echo "$gen" > "$GEN"
}
# The same conditions as SystemUI's own check, read from its state line.
passes() {
    local field profile
    case "$1" in *'mScreenEnabled : true,'*) ;; *) return 1;; esac
    for field in 'mIsEarlyCamOn : false,' 'mIsReverseOn : false,' 'mAccStatus : 0,' \
        'mShowLocaleDialog : false,' 'mIsUpdateCompleteViewOn : false ' 'mIsValet : false,'; do
        case "$1" in *"$field"*) ;; *) return 1;; esac
    done
    case "$1" in
        *'mIsPowerOn : true,'*|*'mIsCalling : true,'*|*'mIsBtCalling : true,'*|\
        *'mIsEmergency : true,'*|*'mIsDipoCalling : true'*) ;;
        *) return 1;;
    esac
    # SystemUI also refuses while no driver profile is chosen (index -1) on units
    # with user profiles. Its failure line comes after the state line, too late
    # for an immediate close, so refuse here on -1 regardless.
    case "$1" in *'mInitDriverIdx : '*) ;; *) return 1;; esac
    profile=${1#*'mInitDriverIdx : '}
    case "$profile" in *,*) profile=${profile%%,*};; *) return 1;; esac
    case "$profile" in ''|*[!0-9]*) return 1;; esac
    return 0
}
# Fixed reason labels only; do not retain the SystemUI state line.
reject_reason() {
    case "$1" in
        *'mScreenEnabled : true,'*) ;;
        *'mScreenEnabled : false,'*) echo screen-off; return;;
        *) echo screen-format; return;;
    esac
    case "$1" in *'mIsEarlyCamOn : false,'*) ;; *) echo camera; return;; esac
    case "$1" in *'mIsReverseOn : false,'*) ;; *) echo reverse; return;; esac
    case "$1" in *'mAccStatus : 0,'*) ;; *) echo accessory; return;; esac
    case "$1" in *'mShowLocaleDialog : false,'*) ;; *) echo locale; return;; esac
    case "$1" in *'mIsUpdateCompleteViewOn : false '*) ;; *) echo update; return;; esac
    case "$1" in *'mIsValet : false,'*) ;; *) echo valet; return;; esac
    case "$1" in *'mIsPowerOn : true,'*|*'mIsCalling : true,'*|*'mIsBtCalling : true,'*|*'mIsEmergency : true,'*|*'mIsDipoCalling : true'*) ;; *) echo power; return;; esac
    echo profile
}
# Android refuses broadcasts before boot completes ("Cannot broadcast before
# boot completed"), and a cold start can show the screen that early. Wait for
# boot, then send only if no event came in meanwhile.
booted() { [ "$("$GETPROP" sys.boot_completed 2>/dev/null)" = 1 ]; }
send_close() {
    local output rc
    # am broadcast is ordered (it waits for the result). On the background
    # queue it waited 31 s behind the ordered BOOT_COMPLETED dispatch (car
    # 2026-11-21), so send it on the foreground queue: FLAG_RECEIVER_FOREGROUND.
    output=$(err_run timer runtime close-consent "$AM" broadcast -f 268435456 -a com.hkmc.intent.action.CLOSE_CONSENTSCREEN_FORCE)
    rc=$?
    case "$output" in
        *'Broadcast completed'*) log 'timer: close broadcast command completed';;
        *) log "timer: close broadcast incomplete exit=$rc";;
    esac
}
arm() {
    bump
    if [ -f "$UI_OFF" ]; then log 'timer: turned off from the screen; stock timer kept'; return; fi
    if ! booted; then
        (
            mine=$gen; n=0
            while ! booted; do
                [ "$(cat "$GEN" 2>/dev/null)" = "$mine" ] || exit 0
                # Production waits until boot completes. A timeout here could
                # abandon an already-visible consent screen on a slow boot.
                # The optional limit exists only to keep the shell test bounded.
                if [ -n "${TIMER_TEST_BOOT_WAIT:-}" ]; then
                    n=$((n + 1)); [ "$n" -le "$TIMER_TEST_BOOT_WAIT" ] || exit 0
                fi
                sleep 1
            done
            sleep "$DELAY"
            [ "$(cat "$GEN" 2>/dev/null)" = "$mine" ] || exit 0
            log 'timer: sending close request after boot'
            send_close
        ) &
        return
    fi
    if [ "$DELAY" = 0 ]; then
        log 'timer: sending close request'
        send_close
        return
    fi
    (
        mine=$gen
        sleep "$DELAY"
        [ "$(cat "$GEN" 2>/dev/null)" = "$mine" ] || exit 0
        log 'timer: sending delayed close request'
        send_close
    ) &
}
# logcat has no -T on this unit, so a restarted logcat replays the whole buffer.
# Lines carry their time (-v time: "MM-DD HH:MM:SS.mmm ..."); after a restart we
# skip every line not newer than the last one already handled, so an old state
# line can never close a screen that the current state would keep open. If the
# clock moves back we only miss an early close; the stock timer still applies.
LAST=$RUN/last
passes=0
rm -f "$LAST"
newer() {
    local d t rest last
    case "$1" in [0-9][0-9]-[0-9][0-9]' '[0-9][0-9]:*) ;; *) return 0;; esac
    d=${1%% *}; rest=${1#* }; t=${rest%% *}
    last=$(cat "$LAST" 2>/dev/null)
    [ -z "$last" ] || [[ "$d $t" > "$last" ]] || return 1
    echo "$d $t" > "$LAST"
}
while :; do
    bump
    "$LOGCAT" -b system -v time -s ConsentScreen:V 2>/dev/null | { last_decision=; while IFS= read -r line; do
        newer "$line" || continue
        case "$line" in
            *'mScreenEnabled : '*)
                if passes "$line"; then
                    [ "$last_decision" = accepted ] || log 'timer: state accepted'
                    last_decision=accepted; arm
                else
                    reason=$(reject_reason "$line")
                    [ "$last_decision" = "rejected:$reason" ] || log "timer: state rejected reason=$reason"
                    last_decision="rejected:$reason"; bump
                fi;;
            *'ConsentScreenTimeout is not executed'*|*'Locale Setting Button pressed'*|\
            *'confirm() : ConsentScreen is going to close'*|*'handleMessage : MSG_CLOSE_CONSENT'*|\
            *'Not auto-close specification'*|*'ConsentScreen is null'*) bump;;
        esac
    done; }
    passes=$((passes + 1))
    [ -z "$TIMER_TEST_ONCE" ] || [ "$passes" -lt "$TIMER_TEST_ONCE" ] || { wait; exit 0; }
    sleep "${TIMER_TEST_PAUSE:-5}"
done
