#!/usr/bin/env bash
# Creates the signing key of Mira's OWN F-Droid repository and stores it as GitHub Actions secrets.
# This is NOT the app signing key (tools/setup-signing.sh). It only signs the repository index, so that F-Droid
# clients can tell the repo is really yours.
#
# Run it yourself (needs keytool from a JDK, and the GitHub CLI `gh` logged in with access to the repo).
#
#   tools/setup-fdroid-repo.sh                  # create key in ./signing/, upload secrets to LucaCraft89/mira
#   tools/setup-fdroid-repo.sh --no-upload      # only create the files
#   tools/setup-fdroid-repo.sh --repo owner/name --dir /safe/place
#
# BACK UP signing/fdroid-repo.jks and signing/fdroid-repo-secrets.txt. If the key is lost you can create a new one,
# but everybody who added the repo has to remove it and add it again (the fingerprint changes).
set -euo pipefail

repo="LucaCraft89/mira"; dir="signing"; upload=1
while [ $# -gt 0 ]; do
  case "$1" in
    --repo) repo="$2"; shift 2 ;;
    --dir) dir="$2"; shift 2 ;;
    --no-upload) upload=0; shift ;;
    -h|--help) sed -n '2,14p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

command -v keytool >/dev/null || { echo "keytool not found: install a JDK (21)." >&2; exit 1; }
if [ "$upload" = 1 ]; then
  command -v gh >/dev/null || { echo "gh (GitHub CLI) not found; install it or use --no-upload." >&2; exit 1; }
  gh auth status >/dev/null 2>&1 || { echo "gh is not logged in: run 'gh auth login'." >&2; exit 1; }
fi

jks="$dir/fdroid-repo.jks"; notes="$dir/fdroid-repo-secrets.txt"
if [ -e "$jks" ] || [ -e "$notes" ]; then
  echo "Refusing to overwrite an existing repo key in $dir/. Move it away first if you really want a new one." >&2
  exit 1
fi
mkdir -p "$dir"; chmod 700 "$dir"

alias="mira-repo"
password="$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')"
keytool -genkeypair -keystore "$jks" -storetype PKCS12 -alias "$alias" \
  -keyalg RSA -keysize 4096 -validity 36500 \
  -storepass "$password" -keypass "$password" -dname "CN=Mira repository" >/dev/null 2>&1
chmod 600 "$jks"
fingerprint="$(keytool -list -v -keystore "$jks" -alias "$alias" -storepass "$password" 2>/dev/null | sed -n 's/^[[:space:]]*SHA256: //p')"

umask 077
cat > "$notes" <<NOTES
Mira F-Droid REPOSITORY signing key. KEEP PRIVATE. Back this file up together with fdroid-repo.jks.
keystore:        fdroid-repo.jks
alias:           $alias
password:        $password
repository certificate SHA-256: $fingerprint
NOTES

if [ "$upload" = 1 ]; then
  base64 -w0 "$jks" | gh secret set FDROID_KEYSTORE_BASE64 --repo "$repo"
  printf '%s' "$password" | gh secret set FDROID_KEYSTORE_PASSWORD --repo "$repo"
  printf '%s' "$alias"    | gh secret set FDROID_KEY_ALIAS --repo "$repo"
  echo "Uploaded the 3 secrets to $repo."
else
  echo "Skipped upload. To upload later:"
  echo "  base64 -w0 $jks | gh secret set FDROID_KEYSTORE_BASE64 --repo $repo"
  echo "  (and FDROID_KEYSTORE_PASSWORD = the password in $notes, FDROID_KEY_ALIAS = $alias)"
fi
echo
echo "Done. Repository fingerprint (SHA-256): $fingerprint"
echo "Files: $jks and $notes  <- BACK THESE UP NOW. They are git-ignored and must never be committed."
echo "Next: run the 'F-Droid repository' workflow (Actions tab), then enable GitHub Pages (docs/FDROID_REPO.md)."
