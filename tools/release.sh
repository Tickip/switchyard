#!/usr/bin/env bash
# Build the signed release APK on this machine and publish it, with
# version metadata and checksums, to a permanent version release and rolling
# android-latest compatibility release on GitHub.
#
#   tools/release.sh            build, verify, publish
#   tools/release.sh --dry-run  offline metadata preflight; no build, secrets or signing
#   tools/release.sh --verify-signed  build and verify locally with established key; no GitHub
#
# Secrets are read from ~/.config/switchyard-app/ (never from the repo):
#   keystore-b64.txt       the PKCS12 keystore, base64
#   keystore-password.txt  its password (store and key)
#   github-token.txt       a token that can write releases on Tickip/Switchyard
# The token, password and key are never printed.
set -euo pipefail

REPO="Tickip/Switchyard"
APK_NAME="switchyard-android.apk"
CERT_SHA256="ac0135ec1d7dbd7efe2ddc814335e7c341022e018b97f010cad79904da5dbaed"
CONFIG_DIR="${SWITCHYARD_CONFIG_DIR:-$HOME/.config/switchyard-app}"

MODE=publish
case "${1:-}" in
  "") ;;
  --dry-run) MODE=plan ;;
  --verify-signed) MODE=verify ;;
  -h|--help) sed -n '2,13p' "$0"; exit 0 ;;
  *) echo "release.sh: unknown argument: $1 (use --dry-run or --verify-signed)" >&2; exit 2 ;;
esac

die() { echo "release.sh: $*" >&2; exit 1; }

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

# ── git state ────────────────────────────────────────────────────────
[ -z "$(git status --porcelain)" ] || die "the git tree has uncommitted changes; commit or stash them first"
BRANCH="$(git symbolic-ref --quiet --short HEAD)" || die "HEAD is detached; check out a branch"
HEAD_SHA="$(git rev-parse HEAD)"
# ── version.json ─────────────────────────────────────────────────────
GRADLE_FILE="android/app/build.gradle.kts"
VERSION_CODE="$(sed -nE 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*([0-9]+).*/\1/p' "$GRADLE_FILE" | head -n1)"
VERSION_NAME="$(sed -nE 's/^[[:space:]]*versionName[[:space:]]*=[[:space:]]*"([^"]+)".*/\1/p' "$GRADLE_FILE" | head -n1)"
[ -n "$VERSION_CODE" ] && [ -n "$VERSION_NAME" ] || die "cannot read versionCode/versionName from $GRADLE_FILE"
# Dry-run exits before secret reads, build, signing, lock creation or remote access.
python3 tools/release_history.py plan . "$VERSION_CODE" "$VERSION_NAME" "$HEAD_SHA" CHANGELOG.md
[ "$MODE" != plan ] || exit 0

# Serialize signed builds/publication across worktrees of this clone.
# All hosts still require a single authorized publisher; this is a local lock.
command -v flock >/dev/null || die "flock required to serialize publication"
GIT_COMMON="$(git rev-parse --path-format=absolute --git-common-dir)"
exec 9>"$GIT_COMMON/switchyard-release.lock"
flock -n 9 || die "another release process owns this clone's lock"
[ "$(git rev-parse HEAD)" = "$HEAD_SHA" ] && [ -z "$(git status --porcelain)" ] || die "source tree changed during preflight"

if [ "$MODE" = publish ]; then
  REMOTE_SHA="$(git ls-remote origin "refs/heads/$BRANCH" | cut -f1)" || die "cannot reach the git remote"
  [ -n "$REMOTE_SHA" ] || die "branch $BRANCH is not on the remote; push it first"
  [ "$REMOTE_SHA" = "$HEAD_SHA" ] || die "HEAD ($HEAD_SHA) is not what the remote has for $BRANCH ($REMOTE_SHA); push or pull first"
fi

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
[ "$MODE" != publish ] || GH_TOKEN="$(read_secret github-token.txt all)"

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
GRADLE_FLAGS=()
if [ "$MODE" = verify ]; then
  # The wrapper itself needs a cached distribution, before Gradle can honor --offline.
  WRAPPER_URL="$(sed -n 's/^distributionUrl=//p' android/gradle/wrapper/gradle-wrapper.properties)"
  WRAPPER_URL="${WRAPPER_URL//\\:/:}"
  python3 - "$WRAPPER_URL" "${GRADLE_USER_HOME:-$HOME/.gradle}" <<'CACHE_CHECK'
import hashlib, pathlib, sys
url, home = sys.argv[1:]
filename = url.rsplit("/", 1)[-1]
if not filename.endswith(".zip"):
    raise SystemExit("Cannot identify cached Gradle wrapper distribution")
n = int.from_bytes(hashlib.md5(url.encode()).digest(), "big")
digits = "0123456789abcdefghijklmnopqrstuvwxyz"
key = ""
while n:
    n, r = divmod(n, 36)
    key = digits[r] + key
folder = pathlib.Path(home) / "wrapper" / "dists" / filename[:-4] / key
if not (folder / (filename + ".ok")).is_file() or not list(folder.glob("gradle-*/bin/gradle")):
    raise SystemExit("Signed verification needs the Gradle wrapper distribution already cached; no download attempted")
CACHE_CHECK
  GRADLE_FLAGS+=(--offline)
fi
echo "Building assembleRelease at ${HEAD_SHA:0:7} ($BRANCH)..."
( cd android && SWITCHYARD_KEYSTORE="$WORK/switchyard.jks" SWITCHYARD_KEYSTORE_PASSWORD="$KEY_PASSWORD" \
    ./gradlew assembleRelease --no-daemon --console=plain -q "${GRADLE_FLAGS[@]}" )
unset KEY_PASSWORD
rm -f "$WORK/switchyard.jks"

# The build must correspond to the clean, pinned preflight source.
[ "$(git rev-parse HEAD)" = "$HEAD_SHA" ] && [ "$(git symbolic-ref --quiet --short HEAD)" = "$BRANCH" ] && [ -z "$(git status --porcelain)" ] || die "source tree or branch changed during build"
if [ "$MODE" = publish ]; then
  REMOTE_SHA="$(git ls-remote origin "refs/heads/$BRANCH" | cut -f1)" || die "cannot revalidate remote branch after build"
  [ "$REMOTE_SHA" = "$HEAD_SHA" ] || die "remote branch changed during build; do not publish"
fi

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

AAPT="${BT}aapt2"
[ -x "$AAPT" ] || AAPT="${BT}aapt"
[ -x "$AAPT" ] || die "aapt2 or aapt not found under $ANDROID_HOME/build-tools"
"$AAPT" dump badging "$WORK/$APK_NAME" | python3 tools/release_history.py verify-badging . "$VERSION_CODE" "$VERSION_NAME"

python3 tools/release_history.py prepare "$WORK" "$VERSION_CODE" "$VERSION_NAME" "$HEAD_SHA" CHANGELOG.md
echo "version.json: $(cat "$WORK/version.json")"

if [ "$MODE" = verify ]; then
  echo "Signed verification: built and verified $VERSION_NAME ($VERSION_CODE); nothing published."
  echo "APK: $ROOT/$APK_BUILT"
  exit 0
fi

# ── publish through the GitHub REST API ──────────────────────────────
# Pass a protected file, not a token argument or environment variable.
( umask 077; printf '%s' "$GH_TOKEN" > "$WORK/token" )
unset GH_TOKEN
[ "$(git rev-parse HEAD)" = "$HEAD_SHA" ] && [ -z "$(git status --porcelain)" ] || die "source tree changed before publication"
python3 tools/release_history.py publish "$WORK" "$REPO"
