#!/usr/bin/env bash
#
# Records or validates the screenshot goldens in the environment CI uses.
#
# Layoutlib's anti-aliasing is not the same on macOS and on Linux: a white
# wordmark on a dark drawer differs in ~1 % of its pixels between the two,
# ten times the tolerance. A golden recorded on a Mac fails on CI and one
# recorded on CI fails on the Mac, so there is exactly one place where
# goldens get rendered: a Linux x64 container with the JDK CI runs.
#
#   tools/screenshots.sh validate   # what CI does, also what testAll runs
#   tools/screenshots.sh update     # re-record, then look at the PNGs
#
# Extra arguments go to gradle (`--rerun-tasks`, `--info`).
#
# The host's Android SDK is mounted read-only; AGP fetches its own
# build-tools from Maven anyway. The container builds a synced copy of the
# checkout with its own Gradle home: sharing `build/` with the Mac build made
# each side throw away the other's output and recompile everything.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# Fully qualified: podman has no implicit default registry.
IMAGE="docker.io/library/eclipse-temurin:25"   # CI: setup-java temurin 25
PLATFORM="linux/amd64"            # CI: ubuntu-latest, x64
LINUX_HOME="${POWERTRIP_LINUX_HOME:-$HOME/.powertrip-linux}"

case "${1:-validate}" in
  validate) TASK=":ui-tests:validateDebugScreenshotTest" ;;
  update) TASK=":ui-tests:updateDebugScreenshotTest" ;;
  *) echo "usage: $0 [validate|update] [gradle args]" >&2; exit 2 ;;
esac
shift || true

# POWERTRIP_CONTAINER_ENGINE picks one when both are installed.
ENGINE="${POWERTRIP_CONTAINER_ENGINE:-}"
if [ -z "$ENGINE" ]; then
  for candidate in docker podman; do
    command -v "$candidate" >/dev/null && { ENGINE="$candidate"; break; }
  done
fi
[ -n "$ENGINE" ] || { echo "neither docker nor podman is installed; screenshot tests only render faithfully in the Linux container" >&2; exit 127; }
"$ENGINE" info >/dev/null 2>&1 || { echo "$ENGINE is installed but not running" >&2; exit 1; }

# Rootless podman maps the host user to root in the container; keep-id maps
# it back, so files written into the checkout belong to the developer.
if [ "$ENGINE" = podman ]; then
  USER_ARGS=(--userns=keep-id)
else
  USER_ARGS=(--user "$(id -u):$(id -g)")
fi

sdk_dir() {
  for candidate in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    [ -n "$candidate" ] && [ -d "$candidate/platforms" ] && { echo "$candidate"; return; }
  done
  if [ -f "$REPO_ROOT/local.properties" ]; then
    sed -n 's/^sdk\.dir=//p' "$REPO_ROOT/local.properties" | sed 's/\\:/:/g'
  fi
}
SDK="$(sdk_dir)"
[ -n "$SDK" ] && [ -d "$SDK/platforms" ] || { echo "no Android SDK found (ANDROID_HOME, ~/Library/Android/sdk, local.properties)" >&2; exit 1; }

# One copy per checkout, so worktrees don't recompile each other's changes.
CHECKOUTS="$LINUX_HOME/checkouts"
SLOT="$CHECKOUTS/$(printf %s "$REPO_ROOT" | shasum | cut -c1-12)"
WORK="$SLOT/work"
mkdir -p "$LINUX_HOME/gradle" "$WORK"
echo "$REPO_ROOT" > "$SLOT/origin"
# Copies of worktrees that have since been removed.
for origin in "$CHECKOUTS"/*/origin; do
  [ -d "$(cat "$origin")" ] || rm -rf "$(dirname "$origin")"
done

# Tracked and untracked files, minus the ignored ones; build/ stays in the copy.
files="$SLOT/files"
(cd "$REPO_ROOT" && git ls-files -co --exclude-standard -z) | tr '\0' '\n' \
  | while IFS= read -r f; do [ -e "$REPO_ROOT/$f" ] && printf '%s\n' "$f"; done | sort > "$files.new"
if [ -f "$files" ]; then
  comm -23 "$files" "$files.new" | while IFS= read -r f; do rm -f "$WORK/$f"; done
fi
rsync -a --files-from="$files.new" "$REPO_ROOT/" "$WORK/"
mv "$files.new" "$files"

# Credentials for the api-model artifact come from the developer's
# gradle.properties; only those lines travel into the container.
{
  grep '^chargeahead\.maven\.' "$HOME/.gradle/gradle.properties" 2>/dev/null || true
  echo "org.gradle.daemon=false"
} > "$LINUX_HOME/gradle/gradle.properties"
# local.properties carries a Mac sdk.dir and the API keys; the container
# needs neither, just an sdk.dir that exists inside it.
echo "sdk.dir=/sdk" > "$WORK/local.properties"

# Gradle's cache locks don't work across containers: one build at a time.
lock=()
if command -v flock >/dev/null; then lock=(flock "$LINUX_HOME/gradle.lock")
elif command -v lockf >/dev/null; then lock=(lockf -k "$LINUX_HOME/gradle.lock"); fi
# Under Rosetta, G1 renders the previews at half the speed ParallelGC does.
jvm_options="-XX:+UseParallelGC"
status=0
${lock[@]+"${lock[@]}"} "$ENGINE" run --rm --platform "$PLATFORM" \
  "${USER_ARGS[@]}" \
  -e HOME=/gradle-home -e GRADLE_USER_HOME=/gradle-home -e ANDROID_HOME=/sdk \
  -e JAVA_TOOL_OPTIONS="$jvm_options" \
  -v "$WORK":/work \
  -v "$LINUX_HOME/gradle":/gradle-home \
  -v "$SDK":/sdk:ro \
  -w /work "$IMAGE" \
  ./gradlew --console=plain --no-scan --no-daemon "$TASK" "$@" || status=$?

REFERENCE="ui-tests/src/screenshotTestDebug/reference"
if [ "$TASK" = ":ui-tests:updateDebugScreenshotTest" ] && [ "$status" -eq 0 ]; then
  rsync -a --delete "$WORK/$REFERENCE/" "$REPO_ROOT/$REFERENCE/"
fi
if [ "$status" -ne 0 ]; then
  echo "report: $WORK/ui-tests/build/reports/screenshotTest/preview/debug/index.html" >&2
fi
exit "$status"
