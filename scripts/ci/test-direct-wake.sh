#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
app=android/phone-control-app
src=$app/src/com/airsim/phonecontrol
test=$app/test
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cp="$app/build/dependencies/json-20240303.jar:$(sh "$app/crypto-dependency.sh"):$ANDROID_SDK_ROOT/platforms/android-35/android.jar"
javac --release 17 -cp "$cp" -d "$out" \
  "$test"/sms-notification/android/content/{Context,SharedPreferences}.java \
  "$test"/android/os/Build.java "$test"/cloud-call/android/os/SystemClock.java \
  "$src"/{DirectWake,DirectWakeWire,DirectWakeProvider,DirectWakeKey,VoWLANControlPolicy}.java \
  experiments/direct-wake/ProviderTest.java
java -cp "$out:$cp" com.airsim.phonecontrol.ProviderTest
