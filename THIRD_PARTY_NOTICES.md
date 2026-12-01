# Third-party notices

Mira is licensed under the GNU GPL v3 or later (see `LICENSE`). It includes the following third-party software, all
under licences compatible with the GPL. This is a summary; each component's own licence text ships with it and is the
authoritative source.

| Component | Used for | Licence |
|---|---|---|
| [zxing-cpp](https://github.com/zxing-cpp/zxing-cpp) (Android wrapper, native library) | Barcode and QR decoding | Apache-2.0 |
| [ZXing](https://github.com/zxing/zxing) core | QR encoding, scannability check | Apache-2.0 |
| AndroidX (Compose, Material 3, CameraX, Lifecycle, Navigation 3, Room, DataStore, Biometric, Browser, Graphics Shapes, Activity, Core, Fragment, SQLite) | UI, camera, storage | Apache-2.0 |
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Language runtime and libraries | Apache-2.0 |
| [SQLCipher for Android](https://github.com/sqlcipher/sqlcipher-android) (Zetetic) | Encrypted database; bundles OpenSSL libcrypto | BSD-style (SQLCipher Community Edition); OpenSSL 3: Apache-2.0 |
| [Public Suffix List](https://publicsuffix.org/) (bundled data file) | Registrable-domain detection for link safety | MPL-2.0 |

Gradle build tooling and test libraries (JUnit, etc.) are not distributed in the app.
