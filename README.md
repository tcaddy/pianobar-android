# Pianobar for Android

An authentic Android client inspired by the open-source console client [pianobar](https://6xq.net/pianobar/) by Lars-Dominik Braun and contributors ([Codeberg: purplesym/pianobar](https://codeberg.org/purplesym/pianobar), formerly [GitHub: PromyLOPh/pianobar](https://github.com/PromyLOPh/pianobar)).

Pianobar brings the minimalist, hacker-friendly Pandora radio experience to modern Android with Jetpack Compose, Material Design 3, real background media streaming, and an integrated retro CLI mode.

It is designed as a **minimal, privacy-respecting personal app**: no ads, no analytics, no trackers, and no unnecessary background services. APKs are published on GitHub Releases and installed manually. Release builds use R8 shrinking/minification to keep the download small and runtime overhead low.

---

## Download

Get the latest APK from the [Releases page](https://github.com/tcaddy/pianobar-android/releases/latest).

---

## Features

- **Direct Pandora Tuner Integration**:
  - Implements the Pandora JSON-RPC partner protocol (Android handshake, Blowfish 128-bit ECB encryption for partner payloads, and TLS session tokens).
  - High-bitrate audio streaming (AAC 192 kbps / 64 kbps).
  - Personalized station sync, track feedback (love `+`, ban `-`, tired `t`, bookmark `b`), and Music Genome explanations (`e`).
- **Pianobar CLI Terminal Mode**:
  - Full ASCII terminal interface matching original pianobar console prompts (`[i]`, `[#]`, `[+]`, `[-]`, `[?]`, `[>]`, `[z]`).
  - Single-character command shortcuts (`p` play/pause, `n` skip, `+` love, `-` ban, `t` snooze, `b` bookmark, `e` explain, `s` stations, `h` history, `sleep` sleep timer, `q` quit).
- **Modern Jetpack Compose GUI**:
  - Terminal aesthetic with six selectable palettes: Midnight, Amber CRT, Ice, Solarized, Newsprint (light), and AI Slop (an intentionally loud violet/cyan parody theme inspired by [SlopStrap](https://slopstrap.mikelacher.com)). Choose one under Settings → Appearance; the choice is remembered across launches.
  - Real-time animated audio visualizer bars responding to playback state.
  - Searchable, alphabetized station browser.
  - Last station memory: automatically restores your last played station on startup.
- **Sleep Timer**:
  - Built-in timer controls in Settings (presets: 15m, 30m, 45m, 60m) and via CLI (`sleep` or `sleep <minutes>`).
  - Automatically stops playback when the timer expires.
- **Background Media Playback**:
  - Foreground media service (`mediaPlayback`) with Android `MediaSession` integration.
  - Lockscreen & notification drawer media controls (Play/Pause, Skip Next, Close).
  - Audio focus management for phone calls and headphone disconnects.
- **Homescreen Widget**:
  - Now-playing info with artwork and Play/Pause, Skip Next, and Close controls.
- **Chromecast**:
  - Cast the current Pandora track to a Chromecast or Google Cast device from the cast button in the app bar.
  - The app asks for the device-discovery permissions only when you press the cast button for the first time, not when the app opens.
- **Android Auto**:
  - Browse and pick Pandora stations from the car display.
  - Voice search picks a station by name or genre.
  - Because the app is not published on Google Play, you must enable **Unknown sources** in Android Auto Developer Settings to see it. See the [Android Developers guide](https://developer.android.com/training/cars/testing?hl=en#allow-unknown-sources).
- **Android Keystore Credential Storage**:
  - Encryption with Android Keystore (AES-256-GCM; StrongBox when available, TEE fallback) to store credentials on device.

---

## Attribution & Links

- **Original Pianobar**: [https://6xq.net/pianobar/](https://6xq.net/pianobar/)
- **Original Source Repository**: [https://codeberg.org/purplesym/pianobar](https://codeberg.org/purplesym/pianobar) (moved from [GitHub: PromyLOPh/pianobar](https://github.com/PromyLOPh/pianobar))
- **Author**: Lars-Dominik Braun (PromyLOPh) and the Pianobar open-source community.
- **License**: The original pianobar C implementation is licensed under the MIT/X11 license.

---

## Minimal by Design

- **No tracking or ads**: No analytics, crash-reporting SDKs, ad SDKs, or third-party trackers.
- **Minimal permissions**: Only network/audio/foreground-service/notification permissions needed for Pandora streaming and media controls, plus the nearby-device/local-network/location permissions Chromecast discovery needs on Android versions that require them. The Chromecast permissions are requested on the first press of the cast button, not at app launch.
- **Low overhead**: Lightweight Compose UI, no background telemetry, and R8 minification/resource shrinking enabled for release builds to keep download/runtime footprint small.
- **Manual install**: APKs are published on GitHub Releases and installed manually.
- **Trust audit**: See [TRUST_AUDIT.md](TRUST_AUDIT.md) for the permission/component allowlist, CI audit checks, and privacy review checklist.

## Tech Stack & Architecture

- **Language**: Kotlin 2.2+
- **UI Toolkit**: Jetpack Compose with Material 3 (M3)
- **Architecture**: Singleton player manager with Kotlin Coroutines & StateFlow, consumed directly by Compose
- **Networking**: OkHttp
- **Media Engine**: Android `MediaPlayer` wrapped in foreground `MediaSessionService`
- **Security**: Android KeyStore Hardware TEE/StrongBox (AES-GCM-256)
- **Target SDK**: Android 17 (API 37)
- **Min SDK**: Android 7.0 (API 24)

---

## Building from Source

Prerequisites: JDK 17, Android SDK platform 37, and build-tools 37.0.0. You do not need Gradle on your PATH; the wrapper downloads Gradle 9.3.1.

```bash
# Clone the repository
git clone https://github.com/tcaddy/pianobar-android.git
cd pianobar-android

# Run unit tests
./gradlew :app:testDebugUnitTest

# Assemble debug APK
./gradlew :app:assembleDebug

# Assemble release APK
./gradlew :app:assembleRelease
```

---

## Known Gaps

- **No on-device tests for the service, widget or car flow.** `app/src/androidTest/` has no tests yet. The Android Auto test and service tests run on the JVM with Robolectric. The media notification, widget rendering and car browsing depend on the Android system and can break on a real device. JVM tests do not catch that. Planned fix: add a small instrumented test for service start, station browse, and one widget update. Keep it small so CI stays reliable. Check it on an emulator or device.

---

## Publishing a Release

Get the version number from `app/build.gradle.kts`, in `defaultConfig`:

```kotlin
versionCode = 42
versionName = "42.0"
```

Use `versionName` for the tag, with a `v` in front. `versionCode` is a separate whole number for Google Play and is not part of the tag name. When you bump the version, update both values in that file and push a matching tag:

```bash
git tag v42.0
git push origin v42.0
```

Wait until the CI run for that commit on `main` is green before you push the tag. The tag run reuses that CI run. If the run is still in progress, the tag run waits for it and uses CI minutes without doing useful work. If the run is failed or missing, the tag run fails and makes no release.

Pushing a `v*` tag runs the release job in CI. It signs and attaches the release APK to a GitHub Release. See [KEYSTORE.md](KEYSTORE.md) for the signing key secrets.

# Hooks

## Pre-Commit hook
Runs editorconfig checks on all tracked files. Setup (one time):

```bash
cat > .git/hooks/pre-commit << 'EOF'
#!/usr/bin/env bash
REPO_ROOT="$( cd "$( dirname "${BASH_SOURCE[0]}" )/../.." >/dev/null 2>&1 && pwd )"
"$REPO_ROOT/bin/pre-commit.sh"
EOF
chmod +x .git/hooks/pre-commit
```

---
