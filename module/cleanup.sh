#!/system/bin/sh
# Installed (only for /data/app mode) under KernelSU's common service.d. There
# is no per-module hook after disable. Also handles early-boot uninstalls for
# which Package Manager wasn't ready when uninstall.sh ran.
MOD=/data/adb/modules/airpods_ksu
STATE=/data/adb/airpods_ksu
HOOK=/data/adb/service.d/airpods_ksu_cleanup.sh
PKG=com.airpodsksu
enabled() { [ -f "$MOD/module.prop" ] && [ ! -f "$MOD/disable" ] && [ ! -f "$MOD/remove" ]; }
# Common service.d invocation must wait until the module is disabled/removed;
# the explicit uninstall invocation is allowed to run immediately.
if [ "${1:-}" != --remove-now ] && enabled; then exit 0; fi
n=0
while [ "$(getprop sys.boot_completed)" != 1 ] ||
      ! pm path --user 0 android 2>/dev/null | grep -q '^package:'; do
    [ "$n" -lt 150 ] || exit 1   # retry on next boot
    sleep 2; n=$((n + 1))
done
if [ "${1:-}" != --remove-now ] && enabled; then exit 0; fi
# pm sometimes prints no paths on transport or service errors. Check its
# package list as well before retiring the hook.
LIST=$(pm list packages --user 0 "$PKG") || exit 1
if printf '%s\n' "$LIST" | grep -Fxq "package:$PKG"; then
    P=$(pm path --user 0 "$PKG" 2>/dev/null | sed -n '1s/^package://p')
    [ -n "$P" ] || exit 1
    case "$P" in
        /data/app/*)
            SHA=$(sha256sum "$P" 2>/dev/null | cut -d' ' -f1)
            [ "${#SHA}" = 64 ] || exit 1
            if [ -f "$STATE/owner" ] && [ "$(cat "$STATE/owner")" = "$P $SHA" ]; then
                pm uninstall --user 0 "$PKG" | grep -qx Success || exit 1
            elif [ -f "$STATE/manual" ] && [ "$(cat "$STATE/manual")" = "$P $SHA" ]; then
                am force-stop --user 0 "$PKG" || exit 1
            fi
            ;;
    esac
fi
# Delete only our own records & hook, never /data/data or another user's APK.
rm -f "$STATE/owner" "$STATE/manual" "$STATE/owner.tmp" "$STATE/manual.tmp" "$HOOK" "$HOOK.tmp"
rmdir "$STATE" 2>/dev/null || :
