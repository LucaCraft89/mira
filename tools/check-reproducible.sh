#!/usr/bin/env bash
# Builds the unsigned release APK twice from clean checkouts in different directories and compares them.
# F-Droid's "verified, built from source with the developer's signature" mode only works if this passes.
#
# Usage: tools/check-reproducible.sh [git-ref]      (default: HEAD)
# Needs: JDK 21, the Android SDK (ANDROID_HOME), git, unzip. Run it on a clean machine/CI, not in your IDE session.
set -euo pipefail

ref="${1:-HEAD}"
src="$(git rev-parse --show-toplevel)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

build() {
  local dir="$1"
  git clone -q --no-hardlinks "$src" "$dir"
  git -C "$dir" checkout -q "$ref"
  # --no-build-cache and a fresh GRADLE_USER_HOME for the second run would be stricter; this is the F-Droid-like minimum.
  (cd "$dir" && ./gradlew --no-daemon --no-build-cache --no-configuration-cache :app:assembleRelease -q)
  ls "$dir"/app/build/outputs/apk/release/*.apk | head -1
}

a="$(build "$work/a")"
b="$(build "$work/b-longer-path-to-catch-path-leaks")"

# Compare the unzipped contents, ignoring the signature block, so a difference points at the file that differs.
mkdir -p "$work/ua" "$work/ub"
unzip -q -o "$a" -d "$work/ua"; unzip -q -o "$b" -d "$work/ub"
rm -rf "$work"/u?/META-INF
if diff -r "$work/ua" "$work/ub" >/dev/null; then
  echo "OK: both builds have identical contents."
  sha256sum "$a" "$b"
else
  echo "DIFFERENT: the builds are not reproducible. Differing files:"
  diff -rq "$work/ua" "$work/ub" || true
  exit 1
fi
