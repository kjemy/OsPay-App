# OsPay Listener Android App

Companion Android capture application for non-custodial payment event forwarding.

## Features
- SMS and Wallet Notification capture with package allowlisting
- Single-use HTTPS QR code pairing via CameraX + MLKit
- Hardware-backed Keystore credential storage (`EncryptedSharedPreferences`)
- Durable Room SQLite offline queue with WorkManager retry/backoff
- Signed `HMAC-SHA256` event ingest and periodic health heartbeat
- White-label configuration centralized in `android-listener/gradle.properties`

## CI Build
Unit tests and Debug/Release APK builds run via `.github/workflows/build-android-apk.yml`.
For signed Release APKs, configure `OSPAY_ANDROID_KEYSTORE_B64`, `OSPAY_ANDROID_KEYSTORE_PASS`, `OSPAY_ANDROID_KEYSTORE_ALIAS`, and `OSPAY_ANDROID_KEYSTORE_KEY_PASS` as GitHub Actions secrets.
