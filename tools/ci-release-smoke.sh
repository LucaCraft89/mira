#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Installs the minified RELEASE apk on a running emulator and drives it through the entry points that touch the code
# R8 is most likely to break (zxing-cpp JNI, SQLCipher/Room, the QR renderer), failing on a crash or ANR.
# Used by .github/workflows/release-smoke.yml; can also be run by hand against any connected device:
#     ./gradlew :app:assembleRelease && tools/ci-release-smoke.sh
set -euo pipefail

PKG=com.lucacraft89.mira               # applicationId (what is installed)
NS=io.github.lucacraft89.mira          # code namespace (activity classes and intent actions)
OUT="${SMOKE_OUT:-smoke-out}"
mkdir -p "$OUT"

apk=$(ls app/build/outputs/apk/release/*.apk | head -1)
if [[ "$apk" == *unsigned* ]]; then
  # No release key (fork, local run): sign with a throwaway key so the emulator accepts it.
  apksigner=$(ls "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"/build-tools/*/apksigner | sort -V | tail -1)
  keytool -genkeypair -keystore "$OUT/throwaway.jks" -storepass smoketest -keypass smoketest -alias smoke \
    -keyalg RSA -keysize 2048 -validity 2 -dname "CN=smoke" >/dev/null 2>&1
  "$apksigner" sign --ks "$OUT/throwaway.jks" --ks-pass pass:smoketest --out "$OUT/mira-smoke.apk" "$apk"
  apk="$OUT/mira-smoke.apk"
fi
echo "Installing $apk"
adb install -r -g "$apk"   # -g: grant the camera permission so the scanner screen does not stop at a prompt
adb logcat -c

fail=0
check() {  # $1 = scenario name
  sleep 5
  adb exec-out screencap -p > "$OUT/$1.png" || true
  adb logcat -d > "$OUT/$1.log" || true
  if ! adb shell pidof "$PKG" >/dev/null; then echo "FAIL [$1]: the app is not running (crashed?)"; fail=1; fi
  if grep -E "FATAL EXCEPTION|ANR in $PKG|Process $PKG .* has died" "$OUT/$1.log" >/dev/null; then
    echo "FAIL [$1]: crash or ANR in the log"; grep -E -A12 "FATAL EXCEPTION" "$OUT/$1.log" | head -40 || true; fail=1
  fi
  if grep -E "NoSuchMethodError|ClassNotFoundException|UnsatisfiedLinkError" "$OUT/$1.log" | grep -i mira >/dev/null; then
    echo "FAIL [$1]: missing class / native method (R8 keep rule?)"; fail=1
  fi
  [[ $fail -eq 0 ]] && echo "ok   [$1]"
  adb logcat -c
}
start() { adb shell am start -W "$@" >/dev/null; }

adb shell am force-stop "$PKG"
start -n "$PKG/$NS.MainActivity";                                                   check scanner
start -n "$PKG/$NS.MainActivity" -a "$NS.action.CREATE";                           check create
start -n "$PKG/$NS.MainActivity" -a "$NS.action.HISTORY";                          check history
start -n "$PKG/$NS.MainActivity" -a android.intent.action.SEND -t text/plain \
      --es android.intent.extra.TEXT "https://example.com/mira-smoke";           check share_text_qr
start -n "$PKG/$NS.MainActivity" -a "$NS.action.SCAN";                             check scanner_again

exit $fail
