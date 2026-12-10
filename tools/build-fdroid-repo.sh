#!/usr/bin/env bash
# Builds Mira's own F-Droid repository (the files you publish on GitHub Pages) from signed release APKs.
# Used by .github/workflows/fdroid-repo.yml; can also be run by hand to test.
#
#   tools/build-fdroid-repo.sh --site OUT --apk mira-0.3.1.apk [--apk another.apk ...] [--prev PREVIOUS_SITE] [--keep 3]
#
#   --site   output directory: the site root to publish. The repository ends up in OUT/fdroid/repo/
#   --apk    a release APK to add (repeatable)
#   --prev   the previously published site (checked-out gh-pages): its APKs are kept so older versions stay available
#   --keep   how many versions to keep in total (default 3)
#
# Environment (the REPO key; it is NOT the app signing key):
#   FDROID_KEYSTORE        path to the repo keystore (PKCS12)
#   FDROID_KEYSTORE_PASS   its password (also used for the key)
#   FDROID_KEY_ALIAS       key alias (default: mira-repo)
#   FDROID_REPO_URL        public URL of the repo (default: https://lucacraft89.github.io/mira/fdroid/repo)
#   ANDROID_HOME           Android SDK with build-tools (apksigner/aapt2); GitHub runners have it
# Needs: fdroidserver (Ubuntu: apt install fdroidserver), a JDK, python3.
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
site=""; prev=""; keep=3; apks=()
while [ $# -gt 0 ]; do
  case "$1" in
    --site) site="$2"; shift 2 ;;
    --apk)  apks+=("$2"); shift 2 ;;
    --prev) prev="$2"; shift 2 ;;
    --keep) keep="$2"; shift 2 ;;
    -h|--help) sed -n '2,18p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done
[ -n "$site" ] && [ ${#apks[@]} -gt 0 ] || { echo "need --site and at least one --apk" >&2; exit 2; }
: "${FDROID_KEYSTORE:?set FDROID_KEYSTORE}" "${FDROID_KEYSTORE_PASS:?set FDROID_KEYSTORE_PASS}"
alias="${FDROID_KEY_ALIAS:-mira-repo}"
repo_url="${FDROID_REPO_URL:-https://lucacraft89.github.io/mira/fdroid/repo}"
command -v fdroid >/dev/null || { echo "fdroidserver not found (apt install fdroidserver)" >&2; exit 1; }

app=io.github.lucacraft89.mira
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
mkdir -p "$work/repo" "$work/metadata/$app"

# 1. APKs: previous ones first, then the new ones (same name = replaced), keep the newest N by version code.
if [ -n "$prev" ] && [ -d "$prev/fdroid/repo" ]; then cp -n "$prev"/fdroid/repo/*.apk "$work/repo/" 2>/dev/null || true; fi
for a in "${apks[@]}"; do cp -f "$a" "$work/repo/$(basename "$a")"; done
# Names look like mira-0.3.1.apk; sort by version, drop the oldest beyond --keep.
mapfile -t ordered < <(cd "$work/repo" && ls mira-*.apk | sed 's/^mira-//; s/\.apk$//' | sort -V -r)
for i in "${!ordered[@]}"; do
  [ "$i" -ge "$keep" ] && rm -f "$work/repo/mira-${ordered[$i]}.apk"
done

# 2. Metadata: our yml, plus the store listing from fastlane in the layout `fdroid update` expects.
cp "$here/fdroid/selfhost/$app.yml" "$work/metadata/$app.yml"
for loc in "$here"/fastlane/metadata/android/*/; do
  l="$(basename "$loc")"
  mkdir -p "$work/metadata/$app/$l"
  cp "$loc"/title.txt "$loc"/short_description.txt "$loc"/full_description.txt "$work/metadata/$app/$l/"
  [ -d "$loc/images" ] && cp -r "$loc"/images/. "$work/metadata/$app/$l/"
  [ -d "$loc/changelogs" ] && cp -r "$loc/changelogs" "$work/metadata/$app/$l/"
done

cp "$here/fastlane/metadata/android/en-US/images/icon.png" "$work/icon.png"   # repo_icon is read from the work dir root

# 3. fdroid config (written into the throwaway work dir only).
umask 077
cp "$FDROID_KEYSTORE" "$work/keystore.p12"
cat > "$work/config.yml" <<CFG
repo_url: $repo_url
repo_name: Mira
repo_description: >-
  The official repository of Mira, a private QR and barcode scanner. Signed releases built from
  https://github.com/LucaCraft89/mira.
repo_icon: icon.png
repo_keyalias: $alias
keystore: keystore.p12
keystorepass: $FDROID_KEYSTORE_PASS
keypass: $FDROID_KEYSTORE_PASS
keydname: CN=Mira repository
archive_older: 0
CFG
umask 022

# 4. Generate and sign the index.
( cd "$work" && fdroid update --use-date-from-apk 2>&1 ) | tail -n 25 || true
[ -f "$work/repo/index-v1.jar" ] || [ -f "$work/repo/entry.jar" ] || { echo "fdroid update produced no index" >&2; exit 1; }

# 5. Assemble the site. Never publish config.yml / the keystore: only the repo/ directory goes out.
rm -rf "$site/fdroid"; mkdir -p "$site/fdroid"
cp -r "$work/repo" "$site/fdroid/repo"
touch "$site/.nojekyll"
fp="$(keytool -list -v -keystore "$work/keystore.p12" -alias "$alias" -storepass "$FDROID_KEYSTORE_PASS" 2>/dev/null | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f')"
cat > "$site/index.html" <<HTML
<!doctype html><meta charset="utf-8"><title>Mira F-Droid repository</title>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{font:16px/1.5 system-ui,sans-serif;max-width:40rem;margin:2rem auto;padding:0 1rem}code{word-break:break-all}</style>
<h1>Mira F-Droid repository</h1>
<p>Add this repository in F-Droid, Droid-ify or Neo Store, then install <b>Mira</b>.</p>
<p>Repository address:<br><code>${repo_url}?fingerprint=${fp}</code></p>
<p><img src="fdroid/repo/index.png" alt="QR code of the repository address" width="200" height="200"></p>
<p>Tap to add on your phone: <a href="${repo_url}?fingerprint=${fp}">${repo_url}</a></p>
<p>Repository fingerprint (SHA-256):<br><code>${fp}</code></p>
<p>Source code and issues: <a href="https://github.com/LucaCraft89/mira">github.com/LucaCraft89/mira</a></p>
HTML
echo "Repository ready in $site/fdroid/repo (fingerprint $fp)"
