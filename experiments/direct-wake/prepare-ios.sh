#!/usr/bin/env bash
# Export a disposable signing workspace. No certificate, password or APNs key as input.
set -euo pipefail
cd "$(dirname "$0")/../.."
team=$1
bundle=$2
if [[ ! $team =~ ^[A-Z0-9]{10}$ || ! $bundle =~ ^[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+$ || $bundle == com.example.airsim ]]; then
  echo '需要十位 Team ID 和自有主 App Bundle ID' >&2
  exit 2
fi
out=$(mktemp -d "${TMPDIR:-/tmp}/AirSIM-C2.XXXXXXXX")
git archive HEAD iOS | tar -x -C "$out"
project="$out/iOS/AirSIM.xcodeproj"
python3 - "$project/project.pbxproj" "$team" "$bundle" <<'PY'
import pathlib, sys
file, team, bundle = sys.argv[1:]
p = pathlib.Path(file)
s = p.read_text()
for suffix in ["", ".liveactivity", ".notificationservice", ".watchkitapp"]:
    if "PRODUCT_BUNDLE_IDENTIFIER = com.example.airsim" + suffix + ";" not in s:
        sys.exit("工程标识已变更，请手动配置签名")
s = s.replace("com.example.airsim", bundle).replace('DEVELOPMENT_TEAM = "";', 'DEVELOPMENT_TEAM = ' + team + ';')
if 'AIRSIM_WIDGET_APP_GROUP = group.' + bundle + '.widgets;' not in s or s.count('AIRSIM_PUSH_RELAY_URL = "";') != 2:
    sys.exit("请检查 App Group 与 Relay 设置")
p.write_text(s)
PY
printf 'Xcode 工程  %s\n' "$project"
printf 'App Group   group.%s.widgets\n' "$bundle"
printf 'Android     %s · %s · sandbox (Debug)\n' "$team" "$bundle"
if [[ "$(uname)" = Darwin ]]; then open "$project"; fi
