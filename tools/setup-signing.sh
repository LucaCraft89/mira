#!/usr/bin/env bash
# Creates Mira's ONE signing key and stores it as GitHub Actions secrets, so every CI build and every release is
# signed with the same certificate and installs over the others.
#
# Run it yourself, on your machine (needs: keytool from a JDK, the GitHub CLI `gh` logged in with access to the repo).
# The key is generated locally and never leaves your machine except as the encrypted-at-rest GitHub secret.
#
#   tools/setup-signing.sh                      # create key in ./signing/, upload secrets to LucaCraft89/mira
#   tools/setup-signing.sh --no-upload          # only create the files
#   tools/setup-signing.sh --repo owner/name --dir /safe/place
#
# BACK UP signing/mira-release.jks and signing/mira-release-secrets.txt somewhere safe (password manager, offline
# copy). If they are lost nobody, including you, can ever publish an update that installs over existing copies.
set -euo pipefail

repo="LucaCraft89/mira"
dir="signing"
upload=1
while [ $# -gt 0 ]; do
  case "$1" in
    --repo) repo="$2"; shift 2 ;;
    --dir) dir="$2"; shift 2 ;;
    --no-upload) upload=0; shift ;;
    -h|--help) sed -n '2,15p' "$0"; exit 0 ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
done

command -v keytool >/dev/null || { echo "keytool not found: install a JDK (21)." >&2; exit 1; }
if [ "$upload" = 1 ]; then
  command -v gh >/dev/null || { echo "gh (GitHub CLI) not found; install it or use --no-upload." >&2; exit 1; }
  gh auth status >/dev/null 2>&1 || { echo "gh is not logged in: run 'gh auth login'." >&2; exit 1; }
fi

jks="$dir/mira-release.jks"
notes="$dir/mira-release-secrets.txt"
if [ -e "$jks" ] || [ -e "$notes" ]; then
  echo "Refusing to overwrite an existing key in $dir/. Move it away first if you really want a new one" >&2
  echo "(a new key can NOT update apps signed with the old one)." >&2
  exit 1
fi
mkdir -p "$dir"
chmod 700 "$dir"

alias="mira"
# One password for the store and the key (PKCS12 requires them to match).
# 24 random bytes as hex (192 bits). Deliberately no `| head` here: under pipefail the SIGPIPE would abort the script.
password="$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')"

keytool -genkeypair -keystore "$jks" -storetype PKCS12 -alias "$alias" \
  -keyalg RSA -keysize 4096 -validity 36500 \
  -storepass "$password" -keypass "$password" -dname "CN=Mira" >/dev/null 2>&1
chmod 600 "$jks"

fingerprint="$(keytool -list -v -keystore "$jks" -alias "$alias" -storepass "$password" 2>/dev/null | sed -n 's/^[[:space:]]*SHA256: //p')"

umask 077
cat > "$notes" <<NOTES
Mira release signing key. KEEP PRIVATE. Back this file up together with mira-release.jks.
keystore:        mira-release.jks
alias:           $alias
store password:  $password
key password:    $password
certificate SHA-256: $fingerprint
NOTES

if [ "$upload" = 1 ]; then
  base64 -w0 "$jks" 2>/dev/null | gh secret set MIRA_KEYSTORE_BASE64 --repo "$repo"
  printf '%s' "$password" | gh secret set MIRA_KEYSTORE_PASSWORD --repo "$repo"
  printf '%s' "$alias"    | gh secret set MIRA_KEY_ALIAS --repo "$repo"
  printf '%s' "$password" | gh secret set MIRA_KEY_PASSWORD --repo "$repo"
  echo "Uploaded the 4 secrets to $repo."
else
  echo "Skipped upload. To upload later:"
  echo "  base64 -w0 $jks | gh secret set MIRA_KEYSTORE_BASE64 --repo $repo"
  echo "  (and MIRA_KEYSTORE_PASSWORD, MIRA_KEY_PASSWORD = the password in $notes, MIRA_KEY_ALIAS = $alias)"
fi

echo
echo "Done. Certificate SHA-256: $fingerprint"
echo "Files: $jks and $notes  <- BACK THESE UP NOW. They are git-ignored and must never be committed."
echo "Every CI build and release will now be signed with this certificate."
