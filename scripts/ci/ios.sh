#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
# Xcode 27.1 images may have only the Duo runtime. Prefer the regular iPhone
# simulator from 27.2 when that toolchain is available.
if [[ -z "${DEVELOPER_DIR:-}" && -d /Applications/Xcode_27.2.app/Contents/Developer ]]; then
  export DEVELOPER_DIR=/Applications/Xcode_27.2.app/Contents/Developer
fi
xcodebuild -version
xcrun simctl list devices available
udid=$(xcrun simctl list devices available --json | python3 scripts/ci/iphone.py)
echo "Using simulator $udid"
xcodebuild -project iOS/AirSIM.xcodeproj -scheme AirSIM -configuration Debug \
  -destination "platform=iOS Simulator,id=$udid" -destination-timeout 120 \
  -parallel-testing-enabled NO -only-testing:AirSIMTests \
  CODE_SIGNING_ALLOWED=NO test
