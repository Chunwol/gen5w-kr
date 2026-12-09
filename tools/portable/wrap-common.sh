#!/system/bin/sh
# Sourced only by authored app wrappers. No global preload or zygote hook.
# A failed check runs the stock command (no LD_PRELOAD, no engine) instead of exiting.
case "$GEN5W_PACKAGE" in com.daudio.app.dipo|com.google.android.projection.sink|com.mnsoft.navi|com.daudio.app.phoneprojection) :;; *) exec "$@";; esac
case "$BASE" in /data/*) :;; *) exec "$@";; esac
case "$BASE" in *[!a-zA-Z0-9_./-]*|*/../*|*/./*|*//*) exec "$@";; esac
if [ "$GEN5W_PACKAGE" = com.daudio.app.phoneprojection ]; then
    path=$BASE/projection-stock.sh
    [ -f "$path" ] || exec "$@"
    while [ "$path" != / ]; do
        [ ! -L "$path" ] || exec "$@"
        path=${path%/*}; [ -n "$path" ] || path=/
    done
    . "$BASE/projection-stock.sh"
    # Never consume fixture/env hash overrides in an actual app process.
    projection_stock '' "$BASE/bin/dex-patch" || exec "$@"
fi
GEN5W_ENGINE_JAR=$BASE/dalvik/engine.jar
GEN5W_ADAPTER_JAR=$BASE/dalvik/adapter.jar
GEN5W_HOOK_LIBRARY=$BASE/dalvik/libgen5whook.so
# App-private optimized DEX for the engine (created by the app uid itself). The
# engine is never added to the bootclasspath: V039 dex cache deps record the
# exact bootclasspath and a mismatch rewrote shared caches under other apps.
GEN5W_ENGINE_CACHE=/data/data/$GEN5W_PACKAGE/app_gen5w-engine
for path in "$GEN5W_ENGINE_JAR" "$GEN5W_ADAPTER_JAR" "$GEN5W_HOOK_LIBRARY"; do
    [ -f "$path" ] || exec "$@"
    while [ "$path" != / ]; do
        [ ! -L "$path" ] || exec "$@"
        path=${path%/*}; [ -n "$path" ] || path=/
    done
done
export GEN5W_PACKAGE GEN5W_ENGINE_JAR GEN5W_ENGINE_CACHE GEN5W_ADAPTER_JAR GEN5W_HOOK_LIBRARY
case "${GEN5W_WRAPPER_PID_FD:-}" in ''|0|*[!0-9]*) unset GEN5W_WRAPPER_PID_FD;; *)
    export GEN5W_WRAPPER_PID_FD
    gen5w_prev=
    for gen5w_a do
        shift
        if [ "$gen5w_prev" = com.android.internal.os.WrapperInit ]; then set -- "$@" 0; else set -- "$@" "$gen5w_a"; fi
        gen5w_prev=$gen5w_a
    done
    unset gen5w_prev gen5w_a;;
esac
LD_PRELOAD="$GEN5W_HOOK_LIBRARY${LD_PRELOAD:+:$LD_PRELOAD}"
export LD_PRELOAD
# This is the original app_process command supplied by WrapperInit.
[ "$#" -gt 0 ] || exit 1
exec "$@"
