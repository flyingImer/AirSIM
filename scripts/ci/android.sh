#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
export ANDROID_SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set ANDROID_HOME or ANDROID_SDK_ROOT}}"
export PATH="$ANDROID_SDK_ROOT/cmdline-tools/latest/bin:$PATH"
tools="$ANDROID_SDK_ROOT/build-tools/35.0.0"
if [[ ! -f "$ANDROID_SDK_ROOT/platforms/android-35/android.jar" || ! -x "$tools/apksigner" ]]; then
  sdkmanager --sdk_root="$ANDROID_SDK_ROOT" 'platforms;android-35' 'build-tools;35.0.0'
fi
export AIRSIM_ANDROID_BUILD_VARIANT=debug
bash android-standalone/test.sh

# Never upload the build directories wholesale. They may contain a local keystore.
apk=AirSIM-Android-Standalone-debug.apk
src="android-standalone/build/android/$apk"
"$tools/apksigner" verify --verbose --print-certs "$src"
test "$(apkanalyzer manifest application-id "$src")" = com.airsim.phonecontrol.standalone
out=android-standalone/build/ci
mkdir -p "$out"
cp "$src" LICENSE NOTICE THIRD_PARTY_NOTICES.md "$out/"
(
  cd "$out"
  shasum -a 256 "$apk" > SHA256SUMS
  shasum -a 256 -c SHA256SUMS
)
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  {
    echo '### Android Standalone · 非官方调试包'
    echo '仅供测试。每次全新构建使用独立调试签名，可能无法覆盖安装。'
    echo
    echo '本次 APK 的 SHA-256'
    echo
    sed 's/^/    /' "$out/SHA256SUMS"
  } >> "$GITHUB_STEP_SUMMARY"
fi
