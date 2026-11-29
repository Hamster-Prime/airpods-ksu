#!/system/bin/sh
HOOK=/data/adb/service.d/airpods_ksu_cleanup.sh
# KernelSU may run uninstall during early boot; do not block boot waiting for
# Android/PM. The common service.d hook will finish after boot_completed.
if [ -f "$HOOK" ] && [ "$(getprop sys.boot_completed)" = 1 ]; then
    sh "$HOOK" --remove-now
fi
# Module directory/cache/system mount are managed by KernelSU at reboot.
