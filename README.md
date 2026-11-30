# Bluewink Android (Native Kotlin + Jetpack Compose)

Native Android companion app for Hyundai E-GMP electric vehicles, built with **Kotlin**, **Jetpack Compose (Material 3)**, **OkHttp**, and **Android Keystore (`EncryptedSharedPreferences`)**.

Uses application ID `com.bluewink.android` so it can be installed side-by-side with the React Native version (`com.bluewink.app`).

## Highlights
- **Fast cold start & tiny APK** (~3–5 MB with R8 minification & resource shrinking, no JS runtime or NDK bundle)
- **Fast CI builds** (~1–2 min on GitHub Actions)
- **Hardware-backed encryption** via Android Keystore (`AES256_SIV` keys + `AES256_GCM` values) — never falls back to plaintext storage
- **Log redaction** for passwords, PINs, OAuth tokens, emails, OTPs, and auth codes, with verbose logging stripped in release builds (`BuildConfig.DEBUG`)
- **US Hyundai fixes built in**: `gen=3` header for 2025+ models on initial login, `YYYYMMDDHHmmss` timestamp parsing, unrotated refresh-token preservation, URL-encoded usernames, and auth-only (401/403) retries
- **4 Built-in Material 3 Themes** (*Ocean Blue*, *Cyber Emerald*, *Midnight OLED* with true `#000000` black, and *Sunset Copper*) + *System / Light / Dark* mode selector
- **Offline Demo Mode**: tap **Try Demo Mode** on the Status or Settings screen to test the full UI without an account

## Building
- **GitHub Actions:** Push to `main` (or trigger **Build Native Android APK** manually) to run unit tests and download `bluewink-kotlin-android-apk`.
- **Android Studio:** Open this folder directly in Android Studio (JDK 17, Android SDK 35) and run `:app`.
