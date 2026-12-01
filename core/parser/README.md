# core:parser

Pure Kotlin/JVM (no Android or `android.icu` imports) classifier for decoded barcode text.

- `ContentParser.parse(text, format)` returns a sealed `ParsedContent`. It never throws.
- `LinkSafety.analyze(url, spoof)` returns the registrable domain (eTLD+1) and a set of `LinkWarning`s.
  It never uses `Intent.parseUri` or `java.net.URI`.
- `SpoofDetector` is implemented on Android with ICU `SpoofChecker`. `JvmSpoofDetector` is a JVM
  fallback (Latin mixed with Cyrillic/Greek in one label, invisible format characters).

## Public suffix list

`src/main/resources/public_suffix_list.dat` is the **full** list from
https://publicsuffix.org/list/public_suffix_list.dat (ICANN and private sections), licensed MPL-2.0.
`PublicSuffixList` implements the complete algorithm (normal, `*.x` wildcard and `!x` exception rules),
so refreshing the list is a file replace with no code change. Refresh it with each app release.
If the resource is ever missing, a tiny emergency list is used instead; tests assert the bundled
list is the full one.
