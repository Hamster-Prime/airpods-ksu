#!/usr/bin/env bash
# Test the actual scripts, substituting only their Android absolute paths.
# All pm/am/getprop/... operations are intercepted; never touch a real phone.
set -euo pipefail
SRC=$(cd "$(dirname "$0")/../module" && pwd)
D=$(mktemp -d)
trap 'rm -rf "$D"' EXIT
export D
M="$D/data/adb/modules/airpods_ksu"; S="$D/data/adb/airpods_ksu"
H="$D/data/adb/service.d/airpods_ksu_cleanup.sh"; A="$M/system/priv-app/AirPodsKsu/AirPodsKsu.apk"
BA="$D/data/app/random/base.apk"
mkdir -p "$D/bin" "${A%/*}" "${BA%/*}" "$D/system/priv-app/AirPodsKsu"
for f in service cleanup uninstall action customize; do
    sed -e "s|/data/adb/|$D/data/adb/|g" -e "s|/data/app/|$D/data/app/|g" \
        -e "s|^        /system/priv-app/|        $D/system/priv-app/|" "$SRC/$f.sh" > "$M/$f.sh"
done
cp "$SRC/module.prop" "$M/"
printf 'canonical v110' > "$A"
cat > "$D/bin/androidstub" <<'STUB'
#!/bin/sh
b=${0##*/}
printf '%s %s\n' "$b" "$*" >> "$D/calls"
case "$b $*" in
    'pm list users') echo 'Users: UserInfo{0:owner:1f} UserInfo{10:test:13}' | tr ' ' '\n' ;;
    'pm list packages --user 0 com.airpodsksu'|'pm list packages -u --user 0 com.airpodsksu')
        [ -s "$D/path0" ] || [ -f "$D/reserved" ] || exit 0
        echo 'package:com.airpodsksu' ;;
    'pm path --user 0 android') echo 'package:/system/framework/framework-res.apk';;
    'pm path --user 0 com.airpodsksu'|'pm path --user 10 com.airpodsksu')
        # Deliberately return exit 0 with NO output if absent: callers must parse.
        [ ! -s "$D/path$3" ] || { printf 'package:'; cat "$D/path$3"; echo; } ;;
    'pm install '*)
        [ "$1 $2 $3 $4 $5" = 'install -r --user 0 -S' ] || exit 50
        # Never pass a file descriptor pointing into /data/adb to system_server.
        [ -p /proc/self/fd/0 ] || exit 52
        if [ -f "$D/conflict" ]; then echo 'Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]'; exit 1; fi
        cat > "$D/data/app/random/base.apk"
        wc -c < "$D/data/app/random/base.apk" | grep -qw "$6" || exit 51
        printf '%s' "$D/data/app/random/base.apk" > "$D/path0"; echo Success ;;
    'pm uninstall --user 0 com.airpodsksu') rm "$D/path0"; echo Success ;;
    'getprop sys.boot_completed') [ -f "$D/early" ] && echo 0 || echo 1 ;;
    'getprop ro.build.version.sdk') echo 37 ;;
    'am get-started-user-state 0') echo RUNNING_UNLOCKED ;;
    'cmd user is-user-unlocked 0') echo 'Unknown command'; exit 1 ;;
    'dumpsys package com.airpodsksu')
        echo '    User 0: installed=true'; echo '      runtime permissions:'
        if [ -f "$D/no-owner-scan" ]; then
            echo '        android.permission.BLUETOOTH_SCAN: granted=false, flags=[]'
            echo '    User 10: installed=true'
        fi
        echo '        android.permission.BLUETOOTH_CONNECT: granted=true, flags=[]'
        echo '        android.permission.BLUETOOTH_SCAN: granted=true, flags=[]' ;;
    'am start-foreground-service '*) [ ! -f "$D/fgsfail" ] || echo 'Error: requires permission' ;;
    'am force-stop --user 0 com.airpodsksu'|'cmd appops set --user 0 com.airpodsksu SYSTEM_ALERT_WINDOW allow'|'pm grant '*|'sleep '*) ;;
    *) echo "unmocked Android command: $b $*" >&2; exit 90 ;;
esac
STUB
chmod +x "$D/bin/androidstub"
for c in pm am getprop sleep cmd dumpsys; do ln -s androidstub "$D/bin/$c"; done
export PATH="$D/bin:$PATH"
touch "$D/calls"
run() { sh "$M/service.sh"; }
has() { grep -Fq "$1" "$D/calls"; }
status() { grep -Fxq "SERVICE_STATUS=$1" "$M/cache/service-status"; }
absent() { ! has "$1" || { cat "$D/calls"; echo "unexpected: $1" >&2; exit 1; }; }
no_file() { [ ! -e "$1" ]; }
: > "$D/calls"; touch "$D/early"
if run; then exit 1; fi; status ANDROID_NOT_READY; absent 'pm install'; no_file "$H"
rm "$D/early"

# Fresh, no mount: install actual bytes through PM stdin, scoped grants and start.
: > "$D/calls"; run
cmp "$A" "$BA"; test -s "$S/owner"; test -x "$H"; status START_REQUESTED
has 'pm install -r --user 0 -S'; has 'pm grant --user 0 com.airpodsksu android.permission.BLUETOOTH_SCAN'
has 'am start-foreground-service --user 0 -a com.airpodsksu.action.MODULE_BOOT'
absent 'android.permission.BLUETOOTH_PRIVILEGED'
: > "$D/calls"; run; absent 'pm install'; sh "$H"; absent 'pm uninstall'
# Early KSU uninstall cannot call PM; common hook retries at boot completion.
touch "$M/remove" "$D/early"; sh "$M/uninstall.sh"; absent 'pm uninstall'; test -f "$H"
rm "$D/early"; sh "$H"; has 'pm uninstall --user 0 com.airpodsksu'; no_file "$S"; no_file "$H"; rm "$M/remove"

# Pre-existing matching signer can update in place, but is not owned/granted.
printf '%s' "$BA" > "$D/path0"; echo 'older signed app' > "$BA"
: > "$D/calls"; run; grep -Fxq 'MODE=manual' "$M/cache/service-status"; has 'pm install'
no_file "$S/owner"; test -f "$S/manual"; absent 'pm grant'
touch "$D/no-owner-scan"; : > "$D/calls"
if run; then exit 1; fi; status MANUAL_NEEDS_PERMISSION; absent 'am start-foreground-service'; rm "$D/no-owner-scan"
touch "$M/disable"; sh "$H"; absent 'pm uninstall'; has 'am force-stop --user 0 com.airpodsksu'
test -s "$D/path0"; no_file "$H"; rm "$M/disable"

# Never uninstall on signature conflict, no grants/launch after install failure.
touch "$D/conflict"; echo unsigned > "$BA"; : > "$D/calls"
if run; then exit 1; fi; status INSTALL_FAILED; absent 'pm uninstall'; absent 'pm grant'; absent 'am start-foreground-service'
touch "$M/remove"; sh "$M/uninstall.sh"; absent 'pm uninstall'; rm "$M/remove" "$D/conflict" "$D/path0"

# Never update a package used by another profile or revive a removed package.
echo /foo/another.apk > "$D/path10"; : > "$D/calls"
if run; then exit 1; fi; status OTHER_USER_HAS_PACKAGE; absent 'pm install'; rm "$D/path10"
touch "$D/reserved"; if run; then exit 1; fi; status PACKAGE_RESERVED; absent 'pm install'; rm "$D/reserved"

# Do not delete a replacement APK just because it shares a package name/path.
run; echo replacement > "$BA"; : > "$D/calls"; touch "$M/disable"; sh "$H"
absent 'pm uninstall'; no_file "$H"; rm "$M/disable" "$D/path0"
# Mounted and PM-registered priv-app is verified and used without an install.
P="$D/system/priv-app/AirPodsKsu/AirPodsKsu.apk"
cp "$A" "$P"; printf '%s' "$P" > "$D/path0"
: > "$D/calls"; run; grep -Fxq 'MODE=priv-app' "$M/cache/service-status"
absent 'pm install'; no_file "$H"; status START_REQUESTED
touch "$D/fgsfail"; if run; then exit 1; fi; status START_FAILED
echo stale > "$P"; : > "$D/calls"; if run; then exit 1; fi; status STALE_MOUNT
absent 'pm grant'; absent 'am start-foreground-service'

echo '  PASS: 挂载/无挂载/升级、手装与跨用户冲突、启停失败、禁用及早期卸载、所有权保护（mock PM）。'
