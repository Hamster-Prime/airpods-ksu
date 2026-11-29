#!/system/bin/sh
# KernelSU late_start service. Operates on the owner (user 0) ONLY.
MODDIR=${0%/*}
STATE=/data/adb/airpods_ksu
HOOK=/data/adb/service.d/airpods_ksu_cleanup.sh
PKG=com.airpodsksu
APK="$MODDIR/system/priv-app/AirPodsKsu/AirPodsKsu.apk"
STATUS="$MODDIR/cache/service-status"
umask 077
mkdir -p "$MODDIR/cache" || exit 1
note() { printf '%s\n' "SERVICE_STATUS=$1" "MODE=${MODE:-unknown}" "${2:-}" > "$STATUS"; }
fail() { note "$1" "${2:-}"; exit 1; }
active() { [ -f "$MODDIR/module.prop" ] && [ ! -f "$MODDIR/remove" ] && [ ! -f "$MODDIR/disable" ]; }
path0() { pm path --user 0 "$PKG" 2>/dev/null | sed -n '1s/^package://p'; }
hash() { sha256sum "$1" 2>/dev/null | cut -d' ' -f1; }
owner_unlocked() {
    # AOSP android-17.0.0_r1: ActivityManagerService.getStartedUserState()
    # returns UserState.stateToString(), including literal RUNNING_UNLOCKED.
    [ "$(am get-started-user-state 0 2>/dev/null)" = RUNNING_UNLOCKED ] ||
        [ "$(cmd user is-user-unlocked 0 2>/dev/null)" = true ]
}

note WAIT_ANDROID
n=0
while [ "$(getprop sys.boot_completed)" != 1 ] ||
      ! pm path --user 0 android 2>/dev/null | grep -q '^package:'; do
    active || exit 0
    [ "$n" -lt 150 ] || fail ANDROID_NOT_READY
    sleep 2; n=$((n + 1))
done
active || exit 0
[ -s "$APK" ] || fail APK_MISSING
DIGEST=$(hash "$APK"); [ "${#DIGEST}" = 64 ] || fail APK_UNREADABLE
P=$(path0)
MODE=manual
if [ -n "$P" ]; then
    case "$P" in
        /system/priv-app/AirPodsKsu/*) MODE=priv-app ;;
        /data/app/*)
            # Both path AND contents must still match our last owned install.
            if [ -f "$STATE/owner" ] &&
               [ "$(cat "$STATE/owner")" = "$P $(hash "$P")" ]; then MODE=fallback; fi
            ;;
        *) fail PACKAGE_CONFLICT '包名已存在于非本模块的系统路径；未修改。' ;;
    esac
fi

if [ "$MODE" = priv-app ]; then
    cmp -s "$APK" "$P" || fail STALE_MOUNT '系统挂载的 APK 与当前模块不一致。请检查挂载组件并重启。'
else
    # Install/refresh only if necessary. Do not let system_server read a file
    # under /data/adb: SELinux can deny that even though THIS shell is root.
    # PM validates the signing lineage and version; never uninstall on conflict.
    if [ -z "$P" ] || ! cmp -s "$APK" "$P"; then
        # PM replaces package code globally, even with --user 0. Do not replace
        # code used by another profile or resurrect a user-uninstalled package.
        USERS=$(pm list users 2>/dev/null | sed -n 's/.*UserInfo{\([0-9][0-9]*\):.*/\1/p')
        printf '%s\n' "$USERS" | grep -qx 0 || fail USERS_UNAVAILABLE
        for U in $USERS; do
            [ "$U" = 0 ] && continue
            if pm path --user "$U" "$PKG" 2>/dev/null | grep -q '^package:'; then
                fail OTHER_USER_HAS_PACKAGE '其他用户使用同名包；为避免替换其代码，没有安装。'
            fi
        done
        if [ -z "$P" ]; then
            INVENTORY=$(pm list packages -u --user 0 "$PKG") || fail PACKAGE_QUERY_FAILED
            if printf '%s\n' "$INVENTORY" | grep -Fxq "package:$PKG"; then
                fail PACKAGE_RESERVED '已有隐藏或对机主卸载的同名包；未覆盖。'
            fi
            MODE=fallback
        fi
    fi

    # A disabled module has NO service.sh/uninstall.sh on that boot. Arrange
    # deferred cleanup *before* installing anything. Global hook exits
    # immediately while enabled and removes itself after successful cleanup.
    active || exit 0
    mkdir -p "$STATE" "${HOOK%/*}" || fail CLEANUP_INIT_FAILED
    cp "$MODDIR/cleanup.sh" "$HOOK.tmp" &&
        chmod 0700 "$HOOK.tmp" && mv -f "$HOOK.tmp" "$HOOK" || fail CLEANUP_INIT_FAILED

    if [ -z "$P" ] || ! cmp -s "$APK" "$P"; then
        note INSTALLING
        SIZE=$(wc -c < "$APK")
        OUT=$(cat "$APK" | pm install -r --user 0 -S "$SIZE" 2>&1)
        RC=$?
        if [ "$RC" != 0 ] || ! printf '%s\n' "$OUT" | grep -qx 'Success'; then
            fail INSTALL_FAILED "$OUT"
        fi
        P=$(path0)
    fi
    case "$P" in /data/app/*) ;; *) fail UNEXPECTED_INSTALLED_PATH ;; esac
    cmp -s "$APK" "$P" || fail INSTALLED_APK_MISMATCH
    if [ "$MODE" = fallback ]; then
        # Installed bytes are byte-for-byte verified above.
        printf '%s %s\n' "$P" "$DIGEST" > "$STATE/owner.tmp" &&
            mv -f "$STATE/owner.tmp" "$STATE/owner" || fail CANNOT_RECORD_OWNER
    else
        # A user-installed matching package may be upgraded in place so a
        # manual 1.0.0 can be fixed. Never claim ownership/uninstall its data.
        printf '%s %s\n' "$P" "$DIGEST" > "$STATE/manual.tmp" &&
            mv -f "$STATE/manual.tmp" "$STATE/manual" || fail CANNOT_RECORD_MANUAL
    fi
fi

# SharedPreferences and other credential-protected data are unavailable before
# the first unlock. late_start is non-blocking; the launcher is still usable.
note WAIT_OWNER_UNLOCK
n=0
until owner_unlocked; do
    active || exit 0
    [ "$n" -lt 900 ] || fail OWNER_LOCKED '请解锁机主账户后从桌面打开应用。'
    sleep 2; n=$((n + 1))
done
active || exit 0
[ "$(path0)" = "$P" ] && cmp -s "$APK" "$P" || fail PACKAGE_CHANGED

# Never pm-grant signature permissions. In particular /data/app cannot acquire
# BLUETOOTH_PRIVILEGED this way. Preserve pre-existing manual app permissions.
SDK=$(getprop ro.build.version.sdk)
case "$SDK" in ''|*[!0-9]*) fail UNKNOWN_SDK ;; esac
if [ "$SDK" -ge 31 ]; then
    PERMS="BLUETOOTH_CONNECT BLUETOOTH_SCAN"
else
    PERMS="ACCESS_FINE_LOCATION"
fi
if [ "$MODE" != manual ]; then
    for PERM in $PERMS; do
        pm grant --user 0 "$PKG" "android.permission.$PERM" >/dev/null 2>&1 ||
            fail PERMISSION_DENIED "打开应用授权：$PERM"
    done
    WARN=""
    if [ "$SDK" -ge 33 ]; then
        pm grant --user 0 "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 ||
            WARN="通知需手动授权。"
    fi
    cmd appops set --user 0 "$PKG" SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1 ||
        WARN="$WARN 悬浮窗需手动授权。"
else
    # Don't send a foreground launch to an app that cannot legally promote
    # its connectedDevice service. Read user 0's grant section only; if an
    # OEM formats it differently, defer safely to the visible activity.
    GRANTS=$(dumpsys package "$PKG" 2>/dev/null |
        awk '/^[[:space:]]*User [0-9]+:/ { owner=($2=="0:") }
             owner && /: granted=true/ { print $1, $2 }')
    for PERM in $PERMS; do
        if ! printf '%s\n' "$GRANTS" | grep -Eq "android\\.permission\\.$PERM(:|[[:space:]])[[:space:]]*granted=true"; then
            fail MANUAL_NEEDS_PERMISSION "请打开手装应用授予附近设备/定位权限；系统未确认：$PERM"
        fi
    done
    WARN="已保留手装应用的授权。若无弹窗，请手动允许悬浮窗。"
fi
OUT=$(am start-foreground-service --user 0 -a com.airpodsksu.action.MODULE_BOOT \
    -n "$PKG/.service.AirPodsForegroundService" 2>&1)
RC=$?
if [ "$RC" != 0 ] || printf '%s\n' "$OUT" | grep -Ei 'error|exception|not allowed' >/dev/null; then
    fail START_FAILED "$OUT"
fi
# am returning success is a launch request, not proof of a live connection.
note START_REQUESTED "$WARN"
