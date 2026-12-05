# Mira on Zapstore

[Zapstore](https://zapstore.dev) is an app store where each developer signs their listing with their own Nostr key.
It has no manual review ("nobody reviews it by hand": a relay checks the APK's certificate, architecture and version
code), and it takes releases straight from the GitHub release assets. `zapstore.yaml` in the repository root points it
at this repository; the listing text and screenshots come from `fastlane/metadata/android/`.

Mira's release APK is a universal build and contains `arm64-v8a`, which Zapstore requires (it currently wants one
complete arm64-v8a APK per release).

## What happens without you doing anything

If the release source is public, Zapstore's indexer may already list Mira under the catalog's own key. **Claiming**
the app links the listing to you: your name appears as the developer, and your own releases take priority.

## One-time claim (you do this yourself)

The claim is signed with Mira's **app signing key** and your **Nostr key**, so it cannot be done for you. Do it on your
own machine and do not paste the keystore, its password or your Nostr secret key anywhere (Zapstore's own docs say
the same).

1. Install `zsp` ([docs](https://zapstore.dev/docs/publish)): `go install github.com/zapstore/zsp/v2/cmd/zsp@latest`
   or download a binary and check its SHA-256.
2. In a clone of this repository run `zsp` (no arguments). The wizard: finds the APK on the GitHub release, asks for
   `signing/mira-release.jks` **once** to sign a claim linking the app's certificate to your Nostr pubkey, writes
   `zapstore.yaml`, and asks how releases should reach the catalog. Choose "let the catalog publish them from the
   public release source" (recommended); no CI secret is needed then.
3. Commit the `zapstore.yaml` the wizard writes.
4. `zsp check` tells you whether the app is listed and what to do next.

## Things to know before you start

* **Use a Nostr pubkey people already know.** Zapstore's docs say a brand-new pubkey usually fails its web-of-trust
  check and a new app may also need to pass an admission check. If you have no Nostr identity yet, expect friction.
* **Zaps and trust attach to that pubkey and to the certificate**, not to a throwaway key.
* **Rate limits:** a pubkey can add at most 3 new apps a day.
* **If the app signing key ever changes** it must be rotated with an APK Signature Scheme v3 lineage, otherwise
  Zapstore rejects the release and users cannot update. Mira already signs with v3.
* Once listed, the page is <https://zapstore.dev/apps/io.github.lucacraft89.mira>.
