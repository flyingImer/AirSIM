"""Print an available iPhone simulator UDID from simctl JSON."""
import json
import re
import sys


def choose(devices):
    candidates = []
    for runtime, models in devices.items():
        match = re.fullmatch(r"com\.apple\.CoreSimulator\.SimRuntime\.iOS-(\d+(?:-\d+)*)", runtime)
        if not match:
            continue
        version = tuple(map(int, match[1].split("-")))
        for model in models:
            name = model.get("name", "")
            if model.get("isAvailable") and name.startswith("iPhone ") and model.get("udid"):
                candidates.append((version, name == "iPhone Air", "Duo" not in name, model["udid"]))
    if not candidates:
        raise SystemExit("No available iPhone simulator. Check xcodebuild -version and simctl runtimes.")
    return max(candidates)[-1]


if __name__ == "__main__":
    print(choose(json.load(sys.stdin)["devices"]))
