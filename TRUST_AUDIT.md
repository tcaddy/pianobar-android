# Trust, Privacy, and Security Audit

This document explains the controls and CI checks used to keep **Pianobar for Android** minimal, transparent, and privacy-respecting. It is intended for owners, reviewers, and contributors who need confidence that the app is not nefarious.

## Trust goals

- **No tracking or ads**: no analytics, crash-reporting, ad SDKs, or third-party trackers.
- **Minimal permissions**: only permissions required for Pandora streaming, media playback, and notifications.
- **Minimal attack surface**: only expected Android components are exported; release builds are not debuggable.
- **Low overhead**: small dependency set, no background telemetry, R8 minification/resource shrinking for release builds.
- **Manual install from GitHub Releases**: APKs are built and published by GitHub Actions and installed manually. AI Studio publish is abandoned as of 2026-12-27 because AI Studio now requires a developer account to publish. The project does **not** include Firebase/Analytics/Ads SDKs.

## Current baseline (review when changed)

### Android permissions

Declared in `app/src/main/AndroidManifest.xml`:

| Permission | Why needed | Expected |
|---|---|---|
| `INTERNET` | Pandora API and audio stream requests | Yes |
| `ACCESS_NETWORK_STATE` | Network availability checks/error handling | Yes |
| `WAKE_LOCK` | Keep playback active during streaming | Yes |
| `FOREGROUND_SERVICE` | Foreground playback service | Yes |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Media playback foreground service type (Android 14+) | Yes |
| `POST_NOTIFICATIONS` | Media notification controls on Android 13+ | Yes |
| `ACCESS_LOCAL_NETWORK` | Chromecast device discovery on Android 17+ (targetSdk 37 denies local network by default) | Yes |
| `NEARBY_WIFI_DEVICES` | Chromecast device discovery on Android 13–16; `maxSdkVersion="36"`, `neverForLocation` | Yes |
| `ACCESS_FINE_LOCATION` | Chromecast device discovery on Android 12 and lower; `maxSdkVersion="32"` | Yes |
| `ACCESS_COARSE_LOCATION` | Chromecast device discovery on Android 12 and lower; `maxSdkVersion="32"` | Yes |
| `<applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | Android 13+/AGP-injected signature permission for dynamic receiver export hardening; app-scoped, not a runtime user permission | Yes, when app-scoped |

Cast permissions are asked at runtime when the Cast button is first pressed (`CastButton.kt`) and selected by Android version in `CastPermissions.kt`. The script compares permission names only, so the `maxSdkVersion` bounds are not part of the allowlist match.

Any new permission should be treated as a trust review event. CI fails if the merged APK permissions differ from this allowlist.

### Exported components

| Component | Exported | Why |
|---|---:|---|
| `MainActivity` | Yes | Launcher activity (`MAIN`/`LAUNCHER`) |
| `PianobarWidgetProvider` | Yes | Receives `APPWIDGET_UPDATE` broadcasts |
| `PianobarMediaButtonReceiver` | Yes | Receives `android.intent.action.MEDIA_BUTTON` from system, headset, car, and Bluetooth devices so the play button restarts the playback service after the process dies |
| `androidx.profileinstaller.ProfileInstallReceiver` | Yes | Jetpack ProfileInstaller receiver merged by dependencies; exported with `android.permission.DUMP`, not app-public functionality |
| `PianobarPlaybackService` | Yes | Media browser service Android Auto binds to for station browsing and playback; also handles `MEDIA_PLAY_FROM_SEARCH`. `onGetRoot` returns `null` unless the client is this app or the Android Auto package (`com.google.android.projection.gearhead`), and `onStartCommand` ignores playback control actions |

`PianobarControlReceiver` is declared `exported="false"`. The notification and widget playback buttons send their `PendingIntent` actions to it, so other apps cannot control playback.

CI inspects the merged manifest and fails on unexpected exported components. For merged dependency components, allow only explicitly reviewed components with documented justification.

### Manifest flags

| Flag | Current | Notes |
|---|---|---|
| `android:debuggable` (release APK) | Should be `false` | CI checks release APK is not debuggable. |
| `android:usesCleartextTraffic` | Not set (cleartext denied) | `targetSdk 37` denies cleartext by default and the manifest does not opt in. Every endpoint is https: the API base is `https://tuner.pandora.com/services/json/`, and `PandoraApiClient` upgrades Pandora's `http://` stream and artwork URLs to https at the parse boundary. CI fails if the flag is re-enabled. |
| `android:allowBackup` | `false` | Backup is off. The Keystore key is per device and is not backed up, so a restored login could not decrypt its stored secret. CI fails if the flag is enabled. |

## CI audit checks (easy to hard)

The checks below are implemented or documented in order of easiest to hardest.

### 1. Android Lint (easy, implemented)

**What it catches:** common manifest/permission/code issues, including unused permissions and obvious Android API misuse.

**Command:**

```bash
./gradlew :app:lintRelease
```

**CI workflow:** `.github/workflows/android-ci.yml` runs lint and uploads the lint report artifact.

**Limitations:** Lint is not a malware/tracker scanner. It is a hygiene check.

### 2. APK permission/component allowlist (easy, implemented)

**What it catches:** unexpected permissions or exported components added by code or merged dependencies.

**Script:** `scripts/audit-apk.sh`

**Command:**

```bash
./gradlew :app:assembleRelease
scripts/audit-apk.sh app/build/outputs/apk/release/app-release.apk
```

**Checks performed:**

- Exact permission allowlist matches the expected app permissions, including the app-scoped `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` injected by modern Android/AGP.
- Release APK is not debuggable; fails if `android:debuggable` is set.
- Exported components are checked against an allowlist; expected app components are `MainActivity`, `PianobarMediaButtonReceiver`, `PianobarWidgetProvider`, and `PianobarPlaybackService`. Reviewed dependency-merged components (currently `androidx.profileinstaller.ProfileInstallReceiver`) are allowed only when explicitly documented.
- Fails if `usesCleartextTraffic` is enabled (the app only talks https) or `allowBackup` is true (a restored login cannot decrypt its Keystore-protected secret).

The two hard gates match both manifest formats the script can obtain: `apkanalyzer manifest print` emits XML (`android:debuggable="true"`), while the `aapt2 dump xmltree` fallback renders booleans as raw ints (`(type 0x12)0xffffffff`). A pattern that only matches the literal `true` passes silently whenever the fallback dumper supplies the manifest, so both gates accept either form.

**Limitations:** This is a policy/allowlist gate, not behavioral analysis. It catches manifest drift but cannot prove runtime behavior.

### 3. Exodus Privacy tracker scan (moderate, implemented)

**What it catches:** known tracker SDK signatures in the APK.

**Script:** `scripts/exodus-audit.sh`

**Install (local, either option):**

```bash
# Option A: Docker (recommended; matches CI)
docker run --rm exodusprivacy/exodus-standalone --help

# Option B: local CLI, if available in your environment
# (package availability varies; see Exodus-Privacy/exodus-standalone)
```

**Command:**

```bash
./gradlew :app:assembleRelease
scripts/exodus-audit.sh app/build/outputs/apk/release/app-release.apk exodus-report.json
```

**CI workflow:** runs `scripts/exodus-audit.sh`, which uses the pinned `exodusprivacy/exodus-standalone` image tag via Docker, writes `exodus-report.json`, and fails if known trackers are detected. Renovate tracks the image tag in `scripts/exodus-audit.sh` with a regex manager in `renovate.json`.

**Limitations:** Signature-based. It can miss unknown/custom trackers and cannot prove absence of all tracking. It should be combined with dependency review and manifest allowlists.

### 4. MobSF (harder, future TODO)

**What it would catch:** deeper static-analysis findings: manifest/security misconfigurations, SDK/API usage signals, certificate/debug issues, and broader code smells.

**Why not implemented now:** MobSF is heavier to run and maintain in CI (Docker/service setup, runtime, report triage, false-positive management). It is valuable as a periodic deep audit, but the easy checks above provide strong baseline confidence with low maintenance.

**Future TODO:**

- Add a manual or scheduled MobSF workflow (Docker-based) for release candidates.
- Store MobSF reports as CI artifacts.
- Define a severity threshold for failing builds (e.g., fail on high-severity confirmed findings).

## Dependency and build review checklist

When reviewing changes, especially dependency bumps or build config changes:

- [ ] No new analytics, ads, crash reporting, or tracking SDKs added.
- [ ] No new permissions added without updating this document and the allowlist script.
- [ ] No new exported components/services/providers/receivers without justification.
- [ ] Release build remains minified/shrunk (`isMinifyEnabled=true`, `isShrinkResources=true`).
- [ ] `google-services` remains optional/pass-through unless a real Google service is intentionally added and documented.
- [ ] Any new network endpoint or cleartext requirement is documented.
- [ ] Sensitive data is not written to logs/backups. Do not log request or response bodies; log only status, error code, and error message.

## Local audit quickstart

```bash
# 1) Lint
./gradlew :app:lintRelease

# 2) Build release APK
./gradlew :app:assembleRelease

# 3) Permission/component audit
scripts/audit-apk.sh app/build/outputs/apk/release/app-release.apk

# 4) Tracker scan
python3 -m pip install --upgrade exodus-standalone
scripts/exodus-audit.sh app/build/outputs/apk/release/app-release.apk exodus-report.json
```

## Interpreting results

- **PASS** means the check found no policy violations in its scope.
- **PASS does not mean perfect security.** It means the app passed the specific automated guardrails.
- Any allowlist change should be intentional, documented in this file, and explained in the PR/commit message.

## Toolchain pins (AI Studio publish container)

**Legacy as of 2026-12-27.** AI Studio publish is abandoned because AI Studio
now requires a developer account to publish. APKs are published on GitHub
Releases and installed manually. These pins and the `pin-guard` job exist only
for the old AI Studio publish container, so they can be removed or relaxed in a
later change. Keep this section as a record until then.

The build container, not the newest available release, decides what this
project may build with. It runs a pre-installed Gradle 9.3.1 (with JDK 21) and
ignores `gradle-wrapper.properties`, and it has `android-36`, `android-36.1`,
and `android-37.0` (with `build-tools 37.0.0`) installed. AGP 9.1.1 supports
`compileSdk 37`, while AGP 9.2+ requires Gradle 9.4+. This record comes from
the old publish flow, which is no longer used.

| Pinned | Value | Why |
|---|---|---|
| Gradle | 9.3.1 | Container's pre-installed Gradle; AGP 9.2+ needs 9.4+ |
| `compileSdk` | 37 | Android 17 platform (`android-37.0`) installed in the container |
| `targetSdk` | 37 | Matches `compileSdk 37` |
| AGP | 9.1.x | Minimum line for `compileSdk 37`; newer AGP requires a newer Gradle than the container runs |

`scripts/verify-ai-studio-pins.sh` asserts the first three, and the `pin-guard`
CI job runs it on every pull request. CI honors the wrapper and installs
whatever SDK packages the workflow lists. The guard was needed because a
passing run proved nothing about the old Publish container.

**Upgrading is a coordinated change, never a version bump.** Move `EXPECTED_*`
in the script, the pin rules in `renovate.json`, and the SDK packages in
`.github/workflows/android-ci.yml` together, and only once the container itself
has moved; then confirm with a real Publish. CI green is not evidence that
Publish works. Since AI Studio publish is abandoned, a later change can remove
the pin guard and the Gradle/AGP pins and let Renovate update the toolchain
with a normal CI run.

## Remaining lint / audit TODOs

From `./gradlew :app:lintRelease` on 2026-12-27: 0 errors, 7 warnings. All 7
are advisory "newer version available" checks, listed below. Earlier
non-version warnings (inlined permission constants, `usesPermissionFlags`,
TV banner vector size, GPS feature for the cast location permission, exported
service, deprecated `allowBackup`, ellipsis, `Uri.parse`) are fixed or carry a
narrow `tools:ignore`/`@SuppressLint` annotation with a reason in the code.

### Dependency/version advisories

Check each one before bumping. The toolchain and OkHttp lines are **deliberately
withheld** — see
[Toolchain pins](#toolchain-pins-ai-studio-publish-container). The toolchain
pins are legacy since AI Studio publish was abandoned and can be relaxed later;
OkHttp stays on 4.x. They are pinned in `renovate.json` with the failure
recorded. Do not bump them individually to quiet lint.

- **Gradle / AGP**: Gradle 9.9.4 and AGP 9.5.3 are available. AGP 9.2+ requires Gradle 9.4+, which the container does not run, so the toolchain stays on Gradle 9.3.1 / AGP 9.1.x until the container moves. The container constraint is legacy (2026-12-27); a later change can drop the pins and let Renovate update them.
- **OkHttp 4.12.1 → 5.5.1**: a major migration in its own right; `coil-compose` 2.7.0 is also compiled against OkHttp 4.x. Pinned to 4.x.
- **Compose BOM 2026.12.00, activity-compose 1.13.1, core-ktx 1.20.0, WireMock 3.13.3**: normal Renovate updates, not pinned; bump when the Renovate PR is ready.
- **Robolectric 4.18.1**: not listed by lint, but held on offline `@Config(sdk = [34])` tests, and its `android-all` jar is excluded from auto-updates in `renovate.json`. Offline `@Config(sdk = [34])` tests need `14-robolectric-10818077-i7` to match the preinstrumented version Robolectric hardcodes; SDK 37 jars additionally need JDK 21, while CI runs JDK 17. Any bump must change both in one step.

### Intentional / review-required
- **Widget layout warnings**: `NestedWeights` and `UseCompoundDrawables` in both widget layouts are intentionally accepted. RemoteViews supports only a restricted view whitelist (no `Space` or flexbox), and the per-theme music-icon tint needs a separate `ImageView`. They carry narrow `tools:ignore` annotations with justification; do not refactor without verifying widget rendering on small sizes.
- **`IconLauncherShape`** (not reported in the current run): if desired, provide a dedicated round launcher asset with a truly circular silhouette. The adaptive round icon XML is kept; old duplicate round PNGs were removed.
- **MobSF**: add a heavier periodic/manual static-analysis audit (Docker-based MobSF workflow, artifact retention, severity threshold) as noted above.

### Process
- When lint warnings are intentionally accepted, prefer narrow suppressions with justification (`@SuppressLint`, `tools:ignore`, or lint config) over broad baseline suppression.
- Re-run `./gradlew :app:testDebugUnitTest :app:lintRelease` after cleanup. Robolectric must be run alongside layout edits: RemoteViews rejects views outside its whitelist, so a lint-driven `Space` replacement can reintroduce the `InflateException` seen in CI.
