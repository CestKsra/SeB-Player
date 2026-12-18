# Building SeB Player

## Requirements

- JDK 17
- Android SDK 35 (compile SDK 36)
- Gradle 8.9
- Android 8.0+ (API 26) device or emulator for testing

## 1. Decode binary assets

Entry clips, fonts, fallback covers, launcher icons and the vendored
ZXing jar are stored base64-encoded as `*.b64` files so the repository
can be mirrored through text-only tooling. Decode them before building:

```sh
find . -name '*.b64' | while read f; do
  base64 -d "$f" > "${f%.b64}" && rm "$f"
done
```

## 2. Build

```sh
gradle assembleRelease
```

Release builds are split per ABI:

- `app/build/outputs/apk/release/app-arm64-v8a-release.apk`
- `app/build/outputs/apk/release/app-armeabi-v7a-release.apk`

A universal APK can be produced by merging the per-ABI native
libraries into one package; the release notes state which builds were
device-verified and which were only build-verified.

## 3. Signing

Release signing reads from `local.properties`:

```properties
seb.keystore=/path/to/your.keystore
seb.keystore.password=…
seb.key.alias=…
seb.key.password=…
```

or from the `SEB_KEYSTORE` environment variable. Never commit a
keystore, password or `local.properties`. CI generates a throwaway
debug keystore, so CI artifacts are for testing only and will not
install over an official release.

## 4. Tests

```sh
gradle testDebugUnitTest
```

Guard tests pin version numbers, playback invariants and release
rules. A green test run is necessary but not sufficient: playback,
layout and update behaviour must also be verified on a real phone
before a release is called fixed.
