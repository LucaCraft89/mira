# Privacy

Mira is built so that your data cannot leave your phone.

* **No internet permission.** The app declares none, so it cannot send anything anywhere. CI fails the build if the permission ever appears.
* **No analytics, ads, crash upload or tracking**, and no Google Play Services. If the app crashes, the next launch shows the error with a *Copy* button; nothing is sent unless you choose to paste it somewhere yourself.
* **Camera** is used only to scan while the scanner is open. Photos you pick are read through the system photo picker and are not stored by Mira.
* **History** stays on the device in an encrypted database. The key is protected by the Android Keystore and, by default, needs your fingerprint, face or screen lock. One-time-password (`otpauth://`) and passkey (`FIDO:/`) codes are never saved. You can pause or clear history at any time.
* **Exports** are written only where you choose, and are encrypted with a password unless you explicitly pick the unencrypted option (which warns that it contains Wi-Fi passwords).
* **Opening links** hands the address to your browser or the app that handles it, as if you had tapped the link there. Mira itself never fetches it.
* **Permissions:** camera (scanning), vibration (feedback), biometrics (history lock). The biometric library also adds the legacy fingerprint permission.

Source code: this repository (GPL-3.0-or-later). If you find a privacy problem, please open an issue.
