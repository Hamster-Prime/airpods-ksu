#!/usr/bin/env bash
# Build, verify, then publish the standalone LSPosed APK (not the KSU ZIP).
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?请设置 ANDROID_HOME 到本机 Android SDK}"
[[ -r keystore.properties ]] || { echo '正式发布需要本机 keystore.properties；不会使用 debug 签名。见 BUILD.md。' >&2; exit 1; }
expected=${AIRPODS_RELEASE_CERT_SHA256:-}
expected=${expected//:/}
expected=${expected,,}
[[ $expected =~ ^[0-9a-f]{64}$ ]] || { echo '请设置可信的正式证书指纹 AIRPODS_RELEASE_CERT_SHA256。' >&2; exit 1; }
bt=${BUILD_TOOLS_DIR:-"$ANDROID_HOME/build-tools/37.0.0"}
flags=()
if [[ ${GRADLE_OFFLINE:-0} == 1 ]]; then flags+=(--offline); fi
./gradlew "${flags[@]}" :core:testDebugUnitTest :xposed:testDebugUnitTest :xposed:assembleRelease

apk=xposed/build/outputs/apk/release/xposed-release.apk
src=xposed/src/main/resources/META-INF/xposed
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# Verify the final manifest + DEX signature, not just the keystore selected by Gradle.
LC_ALL=C "$bt/apksigner" verify --print-certs "$apk" > "$work/certs"
if grep -Eiq 'certificate DN:.*CN[[:space:]]*=[[:space:]]*Android Debug([[:space:],/]|$)' "$work/certs"; then
    echo '拒绝发布 Android Debug 证书签名的 APK。' >&2; exit 1
fi
signers=$(sed -nE 's/^.* certificate SHA-256 digest: ([[:xdigit:]]{64})$/\1/p' "$work/certs" | tr A-F a-f | sort -u)
[[ $signers == "$expected" ]] || { echo 'APK 签名不匹配可信的正式发布证书。' >&2; exit 1; }
echo "Release certificate SHA-256: $signers"
badging=$("$bt/aapt2" dump badging "$apk")
if grep -q '^application-debuggable' <<<"$badging"; then
    echo '拒绝发布可调试的 APK。' >&2; exit 1
fi
pkg=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$badging")
version=$(sed -n "s/^package: .* versionName='\([^']*\)'.*/\1/p" <<<"$badging")
[[ $pkg == com.airpodsksu.xposed && $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
test -s xposed/build/outputs/mapping/release/mapping.txt

for name in java_init.list scope.list module.prop; do
    unzip -p "$apk" "META-INF/xposed/$name" | cmp - "$src/$name"
done
entry=$(cat "$src/java_init.list")
[[ $entry == com.airpodsksu.xposed.ModuleMain && $(LC_ALL=C sort "$src/scope.list") == $'com.android.settings\ncom.android.systemui' ]]
grep -Fxq 'targetApiVersion=102' "$src/module.prop"
grep -Fxq 'minApiVersion=102' "$src/module.prop"
grep -Fxq 'staticScope=true' "$src/module.prop"
"$bt/dexdump" "$apk" > "$work/dex.txt"
grep -Fq "Class descriptor  : 'L${entry//.//};'" "$work/dex.txt"

mkdir -p dist
out=airpods-xposed-v$version.apk
install -m 0644 "$apk" "dist/$out"
(cd dist && sha256sum "$out" > "$out.sha256" && sha256sum -c "$out.sha256")
