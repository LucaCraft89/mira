# Mira's own F-Droid repository

Mira publishes its own F-Droid repository on GitHub Pages: **<https://lucacraft89.github.io/mira/fdroid/repo>**.
Add it once to F-Droid (or Droid-ify, Neo Store) and Mira updates like any other app there. No store review is
involved, so this works regardless of the F-Droid.org and IzzyOnDroid inclusion policies.

How it works: after every GitHub release the workflow `.github/workflows/fdroid-repo.yml` downloads the signed
`mira-<version>.apk`, **refuses it unless it is signed with the project key**, and rebuilds the repository index with
`tools/build-fdroid-repo.sh`. The app inside the repository is byte-for-byte the GitHub release APK (the same file,
same signature), so you can move between GitHub, Obtainium and this repository without uninstalling. The index itself
is signed with a separate **repository key**. The last three versions are kept.

## One-time setup (you do this)

1. **Create the repository key** and upload it as secrets (needs a JDK and `gh auth login`):
   ```bash
   tools/setup-fdroid-repo.sh
   ```
   It creates `signing/fdroid-repo.jks` and `signing/fdroid-repo-secrets.txt` (git-ignored), uploads
   `FDROID_KEYSTORE_BASE64`, `FDROID_KEYSTORE_PASSWORD` and `FDROID_KEY_ALIAS`, and prints the repository fingerprint.
   **Back both files up.** If the key is lost, everyone has to remove and re-add the repository.
2. **Merge this branch** so the workflow is on `main` (`workflow_run` workflows only run from the default branch).
3. **Run it once:** Actions → "F-Droid repository" → Run workflow (leave the tag empty to publish the latest release).
   This creates the `gh-pages` branch.
4. **Turn on Pages:** repository Settings → Pages → Source "Deploy from a branch" → Branch `gh-pages`, folder `/ (root)`.
   After a minute <https://lucacraft89.github.io/mira/> shows the address and the **repository fingerprint**.
5. **Put the fingerprint in the README** (Install section) so people can check it.

From then on every release publishes itself: tag → `Release` workflow → `F-Droid repository` workflow.

## For users

See "F-Droid repository" in the [README](../README.md#f-droid-repository).

## Maintenance notes

* The workflow pins `fdroidserver` 2.4.6 from PyPI. Ubuntu's packaged `fdroidserver` is too old to read Mira's
  `resources.arsc` (it fails with "res1 must be zero"), so do not switch to `apt install fdroidserver`.
* `gh-pages` is rewritten as a single commit on each run, so it never accumulates old APKs. Do not commit to it by hand.
* If you ever rotate the **app** signing key, update `APP_CERT_SHA256` in the workflow. Until then the workflow will
  (correctly) refuse to publish.
* Test locally: `fdroidserver` in a virtualenv, a throwaway keystore and `tools/build-fdroid-repo.sh --site out --apk
  mira-0.3.1.apk` (see the header of the script).
