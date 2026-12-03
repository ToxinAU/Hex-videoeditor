# Hex Encoder

Native Android app (Java, no XML layouts) that merges exactly two videos into one MP4 using
AndroidX Media3 Transformer 1.4.1. Package `com.hexvai.videomerger`, minSdk 24, targetSdk 34.

## Features
- Pick two videos, preview, swap order, replace/remove
- **Output quality:** Original / 1080p / 720p (limits the shorter side, never upscales)
- **Trim** start/end of each clip (seconds or mm:ss)
- **Sound on/off** per clip (silence is generated if only one clip has sound)
- Progress %, cancel, notifications, background-safe export
- **Speed** per clip (0.5x / 1x / 1.5x / 2x), with audio sped up to match
- **Volume** per clip (100% / 50% / off / 150%)
- **Rotate** per clip in 90° steps
- **Custom output file name** (optional; saved to `Movies/HexEncoder`)
- Screen stays on while exporting
- **Share** or open the result after saving to the Gallery

Trimming, a resolution limit, speed, rotation or volume changes force a re-encode (stream copy is only used for untouched, compatible clips).

## How merging works
1. Both videos are inspected (codec, resolution, frame rate, bitrate, rotation, duration, audio).
2. If video (and audio) formats match, Transformer **stream-copies** them (no re-encoding).
3. If they don't match, or stream copy fails on the device, the app automatically falls back to a
   **high-bitrate re-encode** (H.264, or HEVC when both sources are HEVC). Nothing is upscaled:
   with different resolutions the larger clip is scaled down to the smaller clip's frame size.
4. The UI states which path is used and never calls re-encoded output lossless.
5. The result is written to a cache file, copied into `Movies/HexEncoder` via MediaStore,
   and the cache file is deleted (also on cancel/failure).

## Build
Requirements: JDK 17, Android SDK platform 34 (Android Studio Koala or newer).

    # open the folder in Android Studio and press Run, or from a terminal:
    gradle wrapper --gradle-version 8.7     # once, to generate ./gradlew
    ./gradlew assembleDebug

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
(`adb install -r app/build/outputs/apk/debug/app-debug.apk`)

## Release APK
    keytool -genkeypair -v -keystore release.jks -alias merger -keyalg RSA -keysize 2048 -validity 10000

Create `keystore.properties` in the project root (git-ignored):

    storeFile=release.jks
    storePassword=YOUR_STORE_PASSWORD
    keyAlias=merger
    keyPassword=YOUR_KEY_PASSWORD

Then `./gradlew assembleRelease` → `app/build/outputs/apk/release/app-release.apk`.
Without `keystore.properties` the release APK is built unsigned.

GitHub Actions (`.github/workflows/build.yml`) builds debug and unsigned release APKs on every push.
