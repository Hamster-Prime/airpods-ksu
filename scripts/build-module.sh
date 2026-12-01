#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
flags=(--no-daemon)
if [[ ${GRADLE_OFFLINE:-0} == 1 ]]; then flags+=(--offline); fi
# Only package the KSU companion here; the independent Xposed release requires its own release policy.
./gradlew :core:testDebugUnitTest :app:testDebugUnitTest :app:assembleRelease "${flags[@]}"

mod="$ROOT/module"
version=$(sed -n 's/^version=//p' "$mod/module.prop")
[[ $version =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]
mkdir -p "$ROOT/dist" "$ROOT/build"
work=$(mktemp -d "$ROOT/build/package.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
stage="$work/module"
xml=system/etc/permissions/privapp-permissions-com.airpodsksu.xml
apk=system/priv-app/AirPodsKsu/AirPodsKsu.apk
mkdir -p "$stage/${xml%/*}" "$stage/${apk%/*}"
# Explicit manifest: never include signing material, stale APKs, runtime/cache
# directories or a previous version's optional Bluetooth library modifications.
install -m 0644 "$mod/module.prop" "$stage/module.prop"
install -m 0644 "$mod/$xml" "$stage/$xml"
install -m 0644 app/build/outputs/apk/release/app-release.apk "$stage/$apk"
for script in customize service cleanup action uninstall; do
    install -m 0755 "$mod/$script.sh" "$stage/$script.sh"
done
out="airpods-ksu-$version.zip"
(cd "$stage" && zip -q -X -r "$work/$out" .)
"$ROOT/scripts/test-module-scripts.sh" "$work/$out"
mv -f "$work/$out" "$ROOT/dist/$out"
(cd dist && sha256sum "$out" | tee "$out.sha256")
