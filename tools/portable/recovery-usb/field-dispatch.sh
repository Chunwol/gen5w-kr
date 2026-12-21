#!/system/bin/sh
# Combined field USB: wrapper absence is not proof of a completed restore.
# Verified healthy persistent installs update in 1 step unless GEN5W-FORCE-RECOVER is set.
umask 022
case "$0" in */*) cd "${0%/*}" || exit 1;; esac
USB=$(pwd) || exit 1
GUARD=/data/local/gen5w-portable/persistent/bootguard
REC=/data/local/gen5w-portable/persistent/recovery
APP=/data/nemesis/apps/gen5w.kr.portable
if [ -e "$USB/GEN5W-FORCE-RECOVER" ] || [ -e "$USB/GEN5W-PORTABLE-RESCUE" ]; then
    exec /system/bin/sh "$USB/NEMESIS-recover.sh"
fi
has_wrap=0
for key in wrap.com.daudio.app.dipo wrap.com.google.android.project wrap.com.mnsoft.navi; do
    if [ -n "$(getprop "$key")" ]; then
        has_wrap=1
        break
    fi
done
if [ "$has_wrap" = 1 ]; then
    if [ -f "$USB/gen5w.kr.portable.zip" ] && [ ! -L "$USB/gen5w.kr.portable.zip" ] &&
       [ -f "$USB/NEMESIS-install.sh" ] && [ ! -L "$USB/NEMESIS-install.sh" ] &&
       [ -f "$APP/persistent-start.sh" ] && [ ! -L "$APP/persistent-start.sh" ] &&
       [ -x "$GUARD/bin/dex-patch" ] && [ ! -L "$GUARD/bin/dex-patch" ] &&
       "$GUARD/bin/dex-patch" is-ro >/dev/null 2>&1 &&
       /system/bin/sh "$APP/persistent-start.sh" verify >/dev/null 2>&1; then
        exec /system/bin/sh "$USB/NEMESIS-install.sh"
    fi
    exec /system/bin/sh "$USB/NEMESIS-recover.sh"
fi
if [ -e "$REC/manifest" ] || [ -L "$REC/manifest" ]; then
    LOCAL_VERIFY=/data/local/tmp/gen5w-preinstall-verify.txt
    mkdir -p "${LOCAL_VERIFY%/*}" 2>/dev/null || :
    [ ! -L "$LOCAL_VERIFY" ] || exit 1
    OUT=$USB/GEN5W-PREINSTALL-VERIFY
    [ ! -L "$OUT" ] || exit 1
    mkdir -p "$OUT" 2>/dev/null || :
    if [ -d "$OUT" ] && [ ! -L "$OUT" ]; then
        for name in verify.txt GEN5W-RECOVERY-RESULT.txt manifest restore.done; do
            [ ! -L "$OUT/$name" ] || exit 1
        done
        [ -f "$REC/manifest" ] && [ ! -L "$REC/manifest" ] && cp "$REC/manifest" "$OUT/manifest" 2>/dev/null || :
        [ ! -f "$REC/restore.done" ] || { [ ! -L "$REC/restore.done" ] && cp "$REC/restore.done" "$OUT/restore.done" 2>/dev/null || :; }
    fi
    GEN5W_RECOVERY_USB_ROOT=$GUARD GEN5W_RECOVERY_RESTORE_SETTINGS=1 /system/bin/sh "$USB/recovery-restore.sh" --verify-only > "$LOCAL_VERIFY" 2>&1
    rc=$?
    if [ -d "$OUT" ] && [ ! -L "$OUT" ]; then
        cp "$LOCAL_VERIFY" "$OUT/verify.txt" 2>/dev/null || :
        [ ! -f "$GUARD/GEN5W-RECOVERY-RESULT.txt" ] || { [ ! -L "$GUARD/GEN5W-RECOVERY-RESULT.txt" ] && cp "$GUARD/GEN5W-RECOVERY-RESULT.txt" "$OUT/" 2>/dev/null || :; }
    fi
    sync
    if [ "$rc" != 0 ]; then
        echo 'field USB: original state incomplete; run recovery, not installation' >&2
        exec /system/bin/sh "$USB/NEMESIS-recover.sh"
    fi
fi
exec /system/bin/sh "$USB/NEMESIS-install.sh"
