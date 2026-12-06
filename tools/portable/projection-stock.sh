#!/system/bin/sh
# Read-only admission for the one reviewed vehicle-side CP consent owner.
projection_plain() {
    case "$1" in /*) :;; *) return 1;; esac
    case "$1" in *[!a-zA-Z0-9_./-]*|*/../*|*/./*|*/..|*/.|*//*) return 1;; esac
    local part=$1
    while [ "$part" != / ]; do
        [ ! -L "$part" ] || return 1
        part=${part%/*}; [ -n "$part" ] || part=/
    done
}
projection_stock() {
    local root=$1 helper=$2
    local apk=${3:-24817116ed34e53aafebe445521a2f656c92013afa1c949136f1a3f10e287551}
    local odex=${4:-e147d9be92cdd60cbbe76af5cbcc2decc4d7f8c29a3b27025e40bc9aa2ffabf8}
    local path actual expected
    projection_plain "$helper" && [ -f "$helper" ] && [ -x "$helper" ] || return 1
    for path in PhoneProjection.apk PhoneProjection.odex; do
        projection_plain "$root/system/app/$path" && [ -f "$root/system/app/$path" ] || return 1
        case "$path" in *.apk) expected=$apk;; *) expected=$odex;; esac
        actual=$("$helper" sha256 "$root/system/app/$path") || return 1
        [ "${#actual}" = 64 ] && [ "$actual" = "$expected" ] || return 1
    done
}
