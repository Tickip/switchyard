#!/usr/bin/env bash
# One-time synthetic screenshot capture on the existing hosted CI emulator.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted &&
   "${GITHUB_REPOSITORY:-}" == Tickip/switchyard &&
   "${GITHUB_EVENT_NAME:-}" == push && "${GITHUB_REF:-}" == refs/heads/main &&
   "${CAPTURE_README:-}" == true ]] || { echo 'Not a trusted main capture'; exit 1; }
[[ "${GITHUB_SHA:-}" =~ ^[0-9a-f]{40}$ && "$(git rev-parse HEAD)" == "$GITHUB_SHA" ]] || { echo "Capture HEAD mismatch"; exit 1; }
# GitHub Actions contains() is case-insensitive. Independently confirm the
# exact push payload/ref/head and literal case-sensitive marker. Never print
# the payload, commit message, author identities or path to the payload.
if ! python3 - "$GITHUB_SHA" <<'PY_EVENT'
import json, os, pathlib, sys
try:
    event = pathlib.Path(os.environ["GITHUB_EVENT_PATH"])
    if not event.is_file() or event.stat().st_size > 10 * 1024 * 1024:
        raise ValueError()
    data = json.loads(event.read_text(encoding="utf-8"))
    head = data["head_commit"]
    if (data["repository"]["full_name"] != "Tickip/switchyard"
            or data["ref"] != "refs/heads/main"
            or data["after"] != sys.argv[1]
            or head["id"] != sys.argv[1]
            or not isinstance(head["message"], str)
            or "[capture-readme-screenshots]" not in head["message"]):
        raise ValueError()
except (OSError, KeyError, TypeError, ValueError):
    sys.exit(1)
PY_EVENT
then
    echo 'Capture push payload did not match the exact approved marker and HEAD'
    exit 1
fi
# Must be the only connected device and a hosted emulator; never a personal phone.
mapfile -t devices < <(adb devices | tail -n +2 | sed '/^[[:space:]]*$/d')
[[ "${#devices[@]}" == 1 && "${devices[0]}" =~ ^(emulator-[0-9]+)[[:space:]]+device$ ]] ||
    { echo 'Expected exactly one emulator'; exit 1; }
serial="${BASH_REMATCH[1]}"
a() { adb -s "$serial" "$@"; }
[[ "$(a shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(a shell getprop ro.build.version.sdk | tr -d '\r')" == 35 ]]
package=com.tickip.switchyard
app=app/build/outputs/apk/debug/app-debug.apk
testapk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
[[ -f "$app" && -f "$testapk" ]]

# Disconnect the *emulator*, not the host. The fixture servers bind to its
# loopback directly, so neither reverse mappings nor external egress is needed.
a shell cmd connectivity airplane-mode enable >/dev/null
a shell svc wifi disable >/dev/null
a shell svc data disable >/dev/null
# Route tables must contain only loopback or explicitly unreachable routes.
# Do not print addresses or interface inventory to the public job logs.
routes_are_local() {
    local routes line
    for family in -4 -6; do
        routes="$(a shell ip "$family" route show table all)" || return 1
        while IFS= read -r line; do
            line="${line%$'\r'}"
            [[ -z "$line" || "$line" == unreachable\ * || "$line" == prohibit\ * ||
               "$line" == blackhole\ * || " $line " == *" dev lo "* ]] || return 1
        done <<< "$routes"
    done
}
ready=false
for i in {1..30}; do
    if routes_are_local; then ready=true; break; fi
    sleep 1
done
[[ "$ready" == true ]] || { echo 'Emulator still has non-loopback routes; no capture'; exit 1; }

# The normal test suite may uninstall its APKs. Reinstall these exact existing
# debug outputs and reset only this disposable target package before launch.
a install -r -t "$app" >/dev/null
a install -r -t "$testapk" >/dev/null
a shell am force-stop "$package"
[[ "$(a shell pm clear "$package" | tr -d '\r')" == Success ]]
a shell wm size 1080x2400 >/dev/null
a shell wm density 360 >/dev/null
a shell settings put system font_scale 1.0
routes_are_local || { echo 'Route check failed before capture'; exit 1; }
result="$(a shell am instrument -w -e class \
    com.tickip.switchyard.ReadmeCaptureTest#captureSyntheticReadme \
    -e readmeCapture true "$package.test/androidx.test.runner.AndroidJUnitRunner")"
# adb may return zero despite a failed instrumentation test. Fail without
# exporting any screenshot unless exactly the expected test completed.
if ! grep -Eq '^OK \(1 test\)[[:space:]]*$' <<< "$result"; then
    echo 'Synthetic screenshot instrumentation failed; no capture exported'
    exit 1
fi
routes_are_local || { echo 'Route check failed after capture'; exit 1; }

# A new directory and fixed allowlist only, never the app data tree.
out="$GITHUB_WORKSPACE/readme-capture-output"
mkdir "$out"
for name in home-dashboard-light.png site-switcher-dark.png site-search-dark.png \
    page-tools-light.png edit-site-light.png device.json; do
    a exec-out run-as "$package" cat "files/readme-capture/$name" > "$out/$name"
    [[ -s "$out/$name" ]]
done
python3 - "$out" "$app" "$GITHUB_SHA" <<'PY'
import hashlib, json, pathlib, re, struct, sys
out, apk, revision = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2]), sys.argv[3]
device_file = out / "device.json"
if device_file.stat().st_size > 4096:
    raise SystemExit("Unexpected capture metadata size")
device = json.loads(device_file.read_text(encoding="utf-8"))
if set(device) != {"api", "appVersion", "webViewPackage", "webViewVersion", "width", "height"}:
    raise SystemExit("Unexpected metadata fields")
if device["api"] != 35 or (device["width"], device["height"]) != (1080, 2400):
    raise SystemExit("Unexpected emulator dimensions")
for key in ("appVersion", "webViewPackage", "webViewVersion"):
    if not isinstance(device[key], str) or not re.fullmatch(r"[A-Za-z0-9._+-]{1,100}", device[key]):
        raise SystemExit("Unexpected version metadata")
files = {}
for name, theme in {
    "home-dashboard-light.png": "light",
    "site-switcher-dark.png": "dark",
    "site-search-dark.png": "dark",
    "page-tools-light.png": "light",
    "edit-site-light.png": "light",
}.items():
    path = out / name
    if not 24 < path.stat().st_size <= 16 * 1024 * 1024:
        raise SystemExit("Unexpected PNG size")
    data = path.read_bytes()
    if data[:16] != b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR" or struct.unpack(">II", data[16:24]) != (1080, 2400):
        raise SystemExit("Invalid PNG header or size")
    files[name] = {"theme": theme, "sha256": hashlib.sha256(data).hexdigest()}
manifest = {"revision": revision, "variant": "debug", "apkSha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
            "device": device, "screenshots": files}
(out / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
device_file.unlink()
PY
echo 'Synthetic capture validated; visual review still required.'
