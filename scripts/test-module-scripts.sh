#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
MOD="$ROOT/module"
VER=$(sed -n 's/^version=//p' "$MOD/module.prop")
CODE=$(sed -n 's/^versionCode=//p' "$MOD/module.prop")
ZIP=${1:-"$ROOT/dist/airpods-ksu-$VER.zip"}
for f in customize service cleanup uninstall action; do sh -n "$MOD/$f.sh"; done
for f in build-module test-module-scripts test-module-lifecycle; do bash -n "$ROOT/scripts/$f.sh"; done
"$ROOT/scripts/test-module-lifecycle.sh"

DIR=$(mktemp -d); trap 'rm -rf "$DIR"' EXIT
APK=system/priv-app/AirPodsKsu/AirPodsKsu.apk
XML=system/etc/permissions/privapp-permissions-com.airpodsksu.xml
unzip -tq "$ZIP"
unzip -Z1 "$ZIP" | sed '/\/$/d' | LC_ALL=C sort > "$DIR/list"
printf '%s\n' module.prop customize.sh service.sh cleanup.sh uninstall.sh action.sh "$APK" "$XML" \
    | LC_ALL=C sort | diff -u - "$DIR/list"
# Compare what will be flashed, not just what was in the source tree.
for entry in module.prop customize.sh service.sh cleanup.sh uninstall.sh action.sh "$XML"; do
    unzip -p "$ZIP" "$entry" | cmp - "$MOD/$entry"
done
unzip -p "$ZIP" "$APK" > "$DIR/app.apk"

SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [ -z "$SDK" ] && [ -f "$ROOT/local.properties" ]; then SDK=$(sed -n 's/^sdk.dir=//p' "$ROOT/local.properties"); fi
BT=${BUILD_TOOLS_DIR:-"$SDK/build-tools/35.0.0"}
AAPT2=${AAPT2:-"$BT/aapt2"}
APKSIGNER=${APKSIGNER:-"$BT/apksigner"}
[ -x "$AAPT2" ] && [ -x "$APKSIGNER" ] || {
    echo "需要 Android SDK build-tools: 请设置 ANDROID_HOME 或 BUILD_TOOLS_DIR" >&2
    exit 1
}
"$APKSIGNER" verify "$DIR/app.apk"
"$AAPT2" dump permissions "$DIR/app.apk" > "$DIR/permissions"
if grep -Eq 'android\.permission\.(INTERNET|ACCESS_NETWORK_STATE)' "$DIR/permissions"; then
    echo 'ERROR: 发现网络权限。' >&2; exit 1
fi
grep -Fq 'android.permission.BLUETOOTH_PRIVILEGED' "$DIR/permissions"
"$AAPT2" dump badging "$DIR/app.apk" > "$DIR/badging"
grep -Fq "package: name='com.airpodsksu' versionCode='$CODE' versionName='${VER#v}'" "$DIR/badging"
grep -Fq "launchable-activity: name='com.airpodsksu.ui.MainActivity'" "$DIR/badging"
echo "PASS: $ZIP，包内容、签名、版本、桌面入口和零网络权限。"
