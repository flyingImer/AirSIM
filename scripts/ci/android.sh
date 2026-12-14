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
# Shared hosted runners can be throttled by Maven Central. Every mirror must
# match the same pinned SHA-256 before the jar/aar is used, including cache hits.
deps=android/phone-control-app/build/dependencies
mkdir -p "$deps"
fetch_pinned() {
  local path=$1 file=$2 sha=$3 base
  if [[ ! -f "$deps/$file" ]]; then
    for base in https://repo.maven.apache.org/maven2 https://maven-central.storage-download.googleapis.com/maven2 https://repo1.maven.org/maven2; do
      if curl --connect-timeout 10 --max-time 90 -fsSL "$base/$path" -o "$deps/$file.tmp"; then
        echo "$sha  $deps/$file.tmp" | shasum -a 256 -c -
        mv "$deps/$file.tmp" "$deps/$file"
        break
      fi
    done
  fi
  echo "$sha  $deps/$file" | shasum -a 256 -c -
}
fetch_pinned org/bouncycastle/bcprov-jdk15to18/1.84/bcprov-jdk15to18-1.84.jar bcprov-jdk15to18-1.84.jar a30777eebbd44aa1713c14ee04547de1df63ef3e383e910ed210e1d0f2c2ef92
fetch_pinned org/json/json/20240303/json-20240303.jar json-20240303.jar 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed
fetch_pinned dev/rikka/shizuku/api/13.1.5/api-13.1.5.aar shizuku-api.aar 4def9bde498ef8626614c2fc5db9af4749c86f16f6c33e3f5658d35e70bab59b
fetch_pinned dev/rikka/shizuku/aidl/13.1.5/aidl-13.1.5.aar shizuku-aidl.aar 33fe7191cdd69fcb66d649264f3b0c47acb2f3d6343afc05b98dbbff6f221963
fetch_pinned dev/rikka/shizuku/shared/13.1.5/shared-13.1.5.aar shizuku-shared.aar 4659642c9339be0a26e9c65bb8648f7ad6d8f4a465f557993ccbc78802381635
fetch_pinned dev/rikka/shizuku/provider/13.1.5/provider-13.1.5.aar shizuku-provider.aar b0f18cd9812464ec171c53cac93a819fe411718a3965c311f01eb4de265381b3
bash scripts/ci/test-direct-wake.sh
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
