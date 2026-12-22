#!/usr/bin/env bash
# Build the signed release APK on this machine and publish it, with
# version.json, to a fresh android-latest release on GitHub (marked Latest).
#
#   tools/release.sh            build, verify, publish
#   tools/release.sh --dry-run  build and verify only; needs no token and contacts nobody
#
# Secrets are read from ~/.config/switchyard-app/ (never from the repo):
#   keystore-b64.txt       the PKCS12 keystore, base64
#   keystore-password.txt  its password (store and key)
#   github-token.txt       a token that can write releases on Tickip/Switchyard
# The token, password and key are never printed.
set -euo pipefail

REPO="Tickip/Switchyard"
TAG="android-latest"
APK_NAME="switchyard-android.apk"
CERT_SHA256="ac0135ec1d7dbd7efe2ddc814335e7c341022e018b97f010cad79904da5dbaed"
CONFIG_DIR="${SWITCHYARD_CONFIG_DIR:-$HOME/.config/switchyard-app}"
API="https://api.github.com/repos/$REPO"

DRY_RUN=0
case "${1:-}" in
  "") ;;
  --dry-run) DRY_RUN=1 ;;
  -h|--help) sed -n '2,13p' "$0"; exit 0 ;;
  *) echo "release.sh: unknown argument: $1 (use --dry-run)" >&2; exit 2 ;;
esac

die() { echo "release.sh: $*" >&2; exit 1; }

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

# ── secrets ──────────────────────────────────────────────────────────
read_secret() {  # file, mode: "all" strips every whitespace, "ends" only leading/trailing
  local f="$CONFIG_DIR/$1" v
  [ -r "$f" ] || die "missing $f"
  v="$(cat "$f")"
  if [ "$2" = all ]; then
    v="${v//[[:space:]]/}"
  else
    v="${v#"${v%%[![:space:]]*}"}"
    v="${v%"${v##*[![:space:]]}"}"
  fi
  [ -n "$v" ] || die "$f is empty; fill it in first"
  printf '%s' "$v"
}
KEY_B64="$(read_secret keystore-b64.txt all)"
KEY_PASSWORD="$(read_secret keystore-password.txt ends)"
GH_TOKEN=""
[ "$DRY_RUN" = 1 ] || GH_TOKEN="$(read_secret github-token.txt all)"

# ── git state ────────────────────────────────────────────────────────
[ -z "$(git status --porcelain)" ] || die "the git tree has uncommitted changes; commit or stash them first"
BRANCH="$(git symbolic-ref --quiet --short HEAD)" || die "HEAD is detached; check out a branch"
HEAD_SHA="$(git rev-parse HEAD)"
if [ "$DRY_RUN" = 0 ]; then
  REMOTE_SHA="$(git ls-remote origin "refs/heads/$BRANCH" | cut -f1)" || die "cannot reach the git remote"
  [ -n "$REMOTE_SHA" ] || die "branch $BRANCH is not on the remote; push it first"
  [ "$REMOTE_SHA" = "$HEAD_SHA" ] || die "HEAD ($HEAD_SHA) is not what the remote has for $BRANCH ($REMOTE_SHA); push or pull first"
fi

# ── temp dir with the key, removed on exit ───────────────────────────
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
chmod 700 "$WORK"
( umask 077; printf '%s' "$KEY_B64" | base64 -d > "$WORK/switchyard.jks" ) 2>/dev/null \
  || die "keystore-b64.txt is not valid base64"
unset KEY_B64

# ── build ────────────────────────────────────────────────────────────
: "${JAVA_HOME:=$HOME/jdk-17}"; [ -x "$JAVA_HOME/bin/java" ] || die "set JAVA_HOME to a JDK 17"
: "${ANDROID_HOME:=$HOME/android-sdk}"; [ -d "$ANDROID_HOME" ] || die "set ANDROID_HOME to the Android SDK"
export JAVA_HOME ANDROID_HOME
export PATH="$JAVA_HOME/bin:$PATH"   # apksigner runs java from PATH
echo "Building assembleRelease at ${HEAD_SHA:0:7} ($BRANCH)..."
( cd android && SWITCHYARD_KEYSTORE="$WORK/switchyard.jks" SWITCHYARD_KEYSTORE_PASSWORD="$KEY_PASSWORD" \
    ./gradlew assembleRelease --no-daemon --console=plain -q )
unset KEY_PASSWORD
rm -f "$WORK/switchyard.jks"

APK_BUILT="android/app/build/outputs/apk/release/app-release.apk"
[ -f "$APK_BUILT" ] || die "no APK at $APK_BUILT"
cp "$APK_BUILT" "$WORK/$APK_NAME"

# ── verify the signing certificate ───────────────────────────────────
BT="$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -n1)"
APKSIGNER="${BT}apksigner"
[ -x "$APKSIGNER" ] || die "apksigner not found under $ANDROID_HOME/build-tools"
CERTS="$("$APKSIGNER" verify --print-certs "$WORK/$APK_NAME")" || die "apksigner verify failed"
GOT="$(printf '%s\n' "$CERTS" | sed -n 's/.*certificate SHA-256 digest: //p' | head -n1)"
[ "$GOT" = "$CERT_SHA256" ] || die "APK is signed with the wrong key (SHA-256 ${GOT:-none}, want $CERT_SHA256)"
echo "Signature OK (SHA-256 $GOT)."

# ── version.json ─────────────────────────────────────────────────────
GRADLE_FILE="android/app/build.gradle.kts"
VERSION_CODE="$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([0-9]+).*/\1/p' "$GRADLE_FILE" | head -n1)"
VERSION_NAME="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' "$GRADLE_FILE" | head -n1)"
[ -n "$VERSION_CODE" ] && [ -n "$VERSION_NAME" ] || die "cannot read versionCode/versionName from $GRADLE_FILE"
printf '{"versionCode": %s, "versionName": "%s"}\n' "$VERSION_CODE" "$VERSION_NAME" > "$WORK/version.json"
echo "version.json: $(cat "$WORK/version.json")"

if [ "$DRY_RUN" = 1 ]; then
  echo "Dry run: built and verified $VERSION_NAME ($VERSION_CODE); nothing published."
  echo "APK: $ROOT/$APK_BUILT"
  exit 0
fi

# ── publish through the GitHub REST API ──────────────────────────────
# The token goes in a header file so it never appears on a command line.
( umask 077; printf 'Authorization: Bearer %s\n' "$GH_TOKEN" > "$WORK/auth-header" )
unset GH_TOKEN
gh_api() {  # method url [extra curl args...]; prints the response, or GitHub's error on stderr
  local method="$1" url="$2"; shift 2
  rm -f "$WORK/response"
  if curl --silent --show-error --fail-with-body --location -X "$method" \
      -H @"$WORK/auth-header" -H "Accept: application/vnd.github+json" \
      -H "X-GitHub-Api-Version: 2022-11-28" "$@" -o "$WORK/response" "$url"; then
    cat "$WORK/response"
  else
    local rc=$?
    echo "release.sh: GitHub API $method ${url#https://*/} failed:" >&2
    cat "$WORK/response" >&2 2>/dev/null || true
    return "$rc"
  fi
}
json_field() {  # print a top-level field of the JSON on stdin
  python3 -c 'import json,sys; print(json.load(sys.stdin)[sys.argv[1]])' "$1"
}

# Start a fresh release each time, so GitHub shows today's date, the version in
# the title, "Latest" on the repo page, and source code that matches the APK.
if OLD="$(gh_api GET "$API/releases/tags/$TAG" 2>/dev/null)"; then
  echo "Removing the previous $TAG release..."
  gh_api DELETE "$API/releases/$(printf '%s' "$OLD" | json_field id)" >/dev/null
fi
gh_api DELETE "$API/git/refs/tags/$TAG" >/dev/null 2>&1 || true   # gone already is fine
echo "Creating release $TAG for $VERSION_NAME..."
BODY="$(python3 -c 'import json,sys; print(json.dumps({"tag_name": sys.argv[1], "target_commitish": sys.argv[2],
  "name": "Switchyard Android " + sys.argv[3], "prerelease": False, "make_latest": "true",
  "body": "Switchyard Android " + sys.argv[3] + ". Install switchyard-android.apk on your phone, or tap Update in the app."}))' "$TAG" "$HEAD_SHA" "$VERSION_NAME")"
RELEASE="$(gh_api POST "$API/releases" -H "Content-Type: application/json" --data "$BODY")"
RELEASE_ID="$(printf '%s' "$RELEASE" | json_field id)"
UPLOAD_URL="$(printf '%s' "$RELEASE" | json_field upload_url)"
UPLOAD_URL="${UPLOAD_URL%%\{*}"

# Delete old copies of the two assets.
gh_api GET "$API/releases/$RELEASE_ID/assets?per_page=100" \
  | python3 -c 'import json,sys
for a in json.load(sys.stdin):
    if a["name"] in sys.argv[1:]: print(a["id"], a["name"])' "$APK_NAME" version.json \
  | while read -r asset_id asset_name; do
      echo "Deleting old $asset_name..."
      gh_api DELETE "$API/releases/assets/$asset_id" >/dev/null
    done

upload() {  # file name content-type
  echo "Uploading $2..."
  gh_api POST "$UPLOAD_URL?name=$2" -H "Content-Type: $3" --data-binary @"$1" >/dev/null
}
upload "$WORK/$APK_NAME" "$APK_NAME" application/vnd.android.package-archive
upload "$WORK/version.json" version.json application/json

echo "Published $VERSION_NAME ($VERSION_CODE) to https://github.com/$REPO/releases/tag/$TAG"
