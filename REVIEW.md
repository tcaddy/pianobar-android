# Code review: Pianobar for Android

Source: static review on 2026-12-27. I read the manifest, Gradle files, CI
workflow, scripts, docs, all main Kotlin sources, and the unit test files. I did
not run the app on a device, run the full test suite, or run lint for this
review. Each item says what I saw in the code.

Each item has an ID. Set `Status:` to `open`, `in progress`, `done`, or
`wontfix`. Add a short note under `Result:` when an item is done or skipped.

Status values: `open` (not started), `in progress`, `done`, `wontfix`.

## Constraints

- **AI Studio publish is abandoned (2026-12-27).** Google AI Studio now requires a developer account to publish. The owner will not publish there. APKs are published on GitHub Releases and installed manually. AI Studio may still be used as an LLM to make code changes through git, but the app is not built there. Build and signing pieces kept only for the old AI Studio publish flow can be removed or relaxed (see BUILD-1, BUILD-2, DOC-3, and the toolchain pins).
- **Original pianobar has no gettext/i18n.** It hard-codes English messages and exposes output format strings as config values (`format_nowplaying_song`, `format_nowplaying_station`, `format_time`, `format_list_song`, `love_icon`, `ban_icon`, `tired_icon`, `at_icon`, `format_msg_*`). For terminal UI values, mimic those defaults and put the strings in Android resources so they can be translated later.

## Summary

| ID | Area | Item | Priority | Status |
| --- | --- | --- | --- | --- |
| BUG-1 | Behaviour | History love button loves the current song, not the row | High | done |
| BUG-2 | Behaviour | Station create/delete/QuickMix are local only, not Pandora calls | High | done |
| BUG-3 | Behaviour | "High Quality Audio" and "Background Streaming" settings do nothing | High | done |
| BUG-4 | Behaviour | Love is a toggle in the UI but only ever sends `isPositive=true`; bookmark log lies on unbookmark | Medium | done |
| BUG-5 | Behaviour | Service uses `START_STICKY` but only calls `startForeground` for `ACTION_START` | Medium | done |
| BUG-6 | Behaviour | Encryption failure silently becomes an empty password | Medium | done |
| SEC-1 | Security | API client keeps the plaintext password in memory and logs response bodies | Medium | done |
| SEC-2 | Honesty | "Secure Enclave" name and docs overstate StrongBox/TEE fallback | Low | done |
| ARCH-1 | Architecture | `PianobarPlayerManager` is a 1,844-line God object | High | open |
| ARCH-2 | Architecture | `PianobarWidgetProvider` is a 625-line provider with static caches | Medium | open |
| ARCH-3 | Architecture | Artwork fetch, retry, and theming are written twice | Medium | open |
| ARCH-4 | Architecture | `PandoraApiClient` repeats HTTP boilerplate, leaks 3 responses, flattens errors | Medium | done |
| ARCH-5 | Architecture | Every progress tick rebuilds the notification and MediaMetadata | Medium | done |
| ARCH-6 | Architecture | `PlayerState` has 24 fields and carries logs and progress together | Medium | done |
| ARCH-7 | Architecture | No ViewModel layer, though README says MVVM and dependencies are present | Medium | done |
| ARCH-8 | Architecture | Over 30 test-only hooks live in production classes | Medium | open |
| ARCH-9 | Architecture | Fully qualified class names inline instead of imports | Low | done |
| UI-1 | UI / i18n | Most visible UI text and content descriptions are hard-coded English | Medium | done |
| UI-2 | UI | DESIGN.md forbids gradients and sparkles, then the AI Slop theme adds them | Low | done |
| UI-3 | UI | Formatting and indentation drift in large composables | Low | done |
| UI-4 | UI | Inconsistent default bitrate strings ("AAC 192 kbps" vs "AAC 192k") | Low | done |
| BUILD-1 | Build | Unused dependencies and unused Compose preview dependency | Low | done |
| BUILD-2 | Build | Version pins in three places, `foojay` plugin version inline | Low | wontfix |
| BUILD-3 | Build | Legacy AI Studio constraints and pins still shape the build and docs | Low | done |
| CI-1 | CI | Actions are pinned to mutable tags, not commit SHAs | Medium | done |
| CI-2 | CI | `trust-audit` inlines Exodus logic that already exists in a script | Low | done |
| CI-3 | CI | CI repeats keystore and `chmod` steps in three jobs, has no job timeouts | Low | done |
| CI-4 | CI | No coverage gate, no on-device test job | Low | open |
| TEST-1 | Tests | Two test files are named `*CoverageTest` and test many screens at once | Low | open |
| TEST-2 | Tests | Tests share the global singleton and static widget state | Medium | open |
| REPO-1 | Repo | No LICENSE, no `.editorconfig`, no formatter or static-analysis config | Medium | done |
| DOC-1 | Docs | README "Building from Source" skips prerequisites and uses `gradle` | Low | done |
| DOC-2 | Docs | TRUST_AUDIT "Remaining lint" section does not match the current tree | Low | done |
| DOC-3 | Docs | `metadata.json` and `.env.example` advertise Gemini, which the app never uses | Low | done |

---

## Behaviour and correctness

### BUG-1: History love button loves the current song, not the row

**Priority:** High
**Status:** open
**Evidence:** `HistorySheet` calls `onToggleLove(track)` for a history row.
`PianobarScreen` passes `onToggleLove = { track -> playerManager.loveCurrentTrack() }`
and ignores `track`. `loveCurrentTrack()` reads `_state.value.currentTrack`.

**Why it matters:** Tapping the heart on an older history row changes the love
state of the song that is playing now. The row the user tapped does not change.

**Suggested fix:** Add a per-track action to `PianobarPlayerManager` (for example
`setTrackLoved(track, loved)`) that updates the track ID in
`lovedTrackIds` and sends `addFeedback` for the correct station and track. Use
it from history. Keep `loveCurrentTrack()` as a thin caller.

**Result:** Added `loveTrack(track)` and made `loveCurrentTrack()` call it.
History rows now pass the row track to `loveTrack(track)`. Love is add-only
(see BUG-4). Test: `loveTrack_affectsOnlyTheGivenTrack_andIsAddOnly` in
`PianobarPlayerActionsAndCommandsTest`. The existing `HistorySheet` test still
checks that the clicked row is passed to `onToggleLove`.

**Verification:** A test where the current track is A and a history row is B.
Tapping love on B changes only B. A UI test clicks a history row's heart and
checks the row icon and the API call.

---

### BUG-2: Station create/delete/QuickMix are local only, not Pandora calls

**Priority:** High
**Status:** done
**Evidence:** `StationRepository.createCustomStation()` builds a `Station`
with id `station_custom_<millis>` and `isQuickMix = true`. It makes no network
call. `PianobarPlayerManager.createCustomStation()`, `deleteStation()`, and
`toggleStationQuickMix()` only change `_stations`. There is no
`station.createStation` or delete call in `PandoraApiClient`. On an account
with no stations, `saveAndLoginAccount` creates a local "`<user>'s Radio`"
station and selects it. `selectStation` then calls
`pandoraApiClient.fetchStationPlaylist("station_custom_...")`, which Pandora
cannot know.

**Why it matters:** The UI promises to create, delete, and edit stations on
the user's Pandora account. The changes vanish on the next login, and the new
station cannot play. This violates the repo rule against fake implementations.

**Suggested fix:** Pick one:
- Implement the real `station.createStation`, `station.deleteStation`,
  `station.renameStation`, and QuickMix calls, then refetch the station list.
- Or remove these controls until the API calls exist, and show a clear message
  when the account has no stations instead of inventing a local one.

**Verification:** Create a station, reload stations, confirm it is on the
server. Delete it and confirm the same. A WireMock test asserts the RPC method
names and payloads.

**Result:** Added real Pandora calls: `music.search`, `station.createStation`,
`station.renameStation`, `station.deleteStation`, and `user.setQuickMix`. The
create form now searches for the seed and creates the station on Pandora. It
renames the station when the user enters a different label. The removed
"Genre Tag" field had no Pandora API field. Create, delete, and QuickMix
actions refetch `user.getStationList` after success. The station list now
parses `quickMixStationIds` into `Station.isInQuickMix`, and each non-QuickMix
station has a QuickMix switch. Removed `StationRepository.createCustomStation`
and the local "`<user>'s Radio`" fallback. An account with no stations now
shows a message instead of a fake station. Tests:
`stationCrudAndQuickMix_sendEncryptedPayloadsAndParseStations` in
`PandoraApiClientTest` and
`stationActions_callPandoraAndRefetchStationList` in
`PianobarPlayerActionsAndCommandsTest`.

---

### BUG-3: "High Quality Audio" and "Background Streaming" settings do nothing

**Priority:** High
**Status:** done
**Evidence:** `PianobarPreferences.isHighQualityAudio` is saved and copied to
`PlayerState`, but `PandoraApiClient.parsePlaylistTracks()` always picks
`highQuality` first and `fetchStationPlaylist()` takes no quality argument.
`PianobarPreferences.isBackgroundStreaming` is saved and shown in
`SettingsSheet`, but no code reads it to change behaviour. The foreground
service always runs. `PianobarScreen` also passes `backgroundStreaming = true`
from the login dialog, ignoring the saved value.

**Why it matters:** Two visible switches do nothing. The user thinks they
changed audio quality or the background service, but nothing changed.

**Suggested fix:** Pass the quality choice into playlist parsing (request
`mediumQuality`/`lowQuality` keys or select the right entry from
`audioUrlMap`), or remove the switch. For background streaming, either honour
the preference or remove it. Do not pass a hard-coded `true` when logging in.

**Result:** High Quality Audio now uses the Pandora subscription status. Login requests `returnIsSubscriber: true` and reads `isSubscriber`. The setting is disabled with a Plus/Premium message for free accounts, and playlist selection uses `highQuality` only when the account is a subscriber and the switch is on; otherwise it uses `mediumQuality`/`lowQuality`. Removed the Background Streaming switch and preference because the foreground playback service always runs. Tests: `login_requestsAndParsesSubscriberStatus_andPlaylistQualityFollowsPreference`, `saveAndLoginAccount_marksFreeAccountAndDisablesHighQuality`.

**Verification:** An API test with a `audioUrlMap` of both qualities returns
the URL that matches the preference. A preferences test confirms login from
the dialog keeps the saved background setting.

---

### BUG-4: Love toggle and bookmark log do not match server state

**Priority:** Medium
**Status:** open
**Evidence:** `loveCurrentTrack()` toggles the local `lovedTrackIds`, but the
"unlove" branch only logs. It calls `addFeedback(..., true)` only when adding.
`bookmarkTrack()` toggles `bookmarkedTrackIds`, then always logs
`Bookmarked song ...` even when the ID was removed. It also sends
`addSongBookmark` on both toggle directions.

**Why it matters:** The UI says "unbookmarked" is impossible and sends a
bookmark call for an unbookmark. Server and local state can disagree after
unlove or restart.

**Suggested fix:** Decide what "unlove" means. Pandora has feedback deletion
APIs (`station.deleteFeedback`) or add-only feedback. Make the menu action
add-only if there is no delete call. Log "Removed bookmark" when the toggle
turns off, and only call the bookmark API when adding (or implement the delete
call).

**Result:** Love and bookmark are add-only and match the calls the client has
(`station.addFeedback`, `bookmark.addSongBookmark`). A second press logs that
the song is already loved or bookmarked and sends no API call. Removed the
false "Unloved" / "Removed bookmark" paths. Tests:
`loveTrack_affectsOnlyTheGivenTrack_andIsAddOnly` and
`bookmarkTrack_isAddOnly_andKeepsLocalState`.

**Verification:** Unit tests for add and remove paths assert both the local
set and the API call.

---

### BUG-5: Service uses `START_STICKY` but only calls `startForeground` for `ACTION_START`

**Priority:** Medium
**Status:** open
**Evidence:** `PianobarPlaybackService.onStartCommand()` calls
`startForegroundNotification()` only when `intent?.action == ACTION_START`. It
always returns `START_STICKY`. The service is started with
`startForegroundService()` on Android 8+. After a process kill, Android can
call `onStartCommand(null)`.

**Why it matters:** On Android 8+, a service started with
`startForegroundService()` must call `startForeground()` within a short time.
A null-intent restart that skips it can throw a background-service exception
or show an ANR. This needs a device test to confirm.

**Suggested fix:** Either call `startForegroundNotification()` for every start
(including `intent == null`) or return `START_NOT_STICKY` and let the explicit
`ACTION_START` path start playback again. If nothing is playing, stop the
service instead of staying alive.

**Result:** `onStartCommand()` now calls `startForegroundNotification()` for
every start and returns `START_NOT_STICKY`. A process kill no longer restarts
the service with a null intent. Test:
`nullIntentRestart_doesNotCrash_andIsNotSticky`.

**Verification:** Kill the process during playback on a device or emulator.
Confirm there is no crash and the notification returns or the service stops.

---

### BUG-6: Encryption failure silently becomes an empty password

**Priority:** Medium
**Status:** done
**Evidence:** `SecureEnclaveKeyStore.encrypt()` and `decrypt()` catch every
exception, log it, and return `""`. `PianobarPreferences.password` then reads
as `""`. On startup `initialize()` sees `isLoggedIn` with a blank password and
skips auto-login; no error is shown.

**Why it matters:** A Keystore failure (backup restore, key invalidated,
StrongBox issue) loses the saved password with no explanation. The user is
left signed in on screen but unable to play.

**Suggested fix:** Return a result or throw a typed exception to
`PianobarPreferences`. On decrypt failure, clear the stored secret and login
flag and set a user-visible error that asks for login again. Do not store a
secret that failed to encrypt.

**Result:** `SecureEnclaveKeyStore` now throws `KeystoreFailure` on encrypt or
decrypt errors. `PianobarPreferences` clears the stored secret and login flag
and sets `credentialError`. `initialize()` copies that message into
`state.error`, so the login dialog shows it. A failed encrypt stores no secret
and `saveAccount()` returns false. Tests:
`decryptFailure_clearsStoredSecretAndLoginFlag_andSetsCredentialError` and
`encryptFailure_doesNotStoreSecretOrLoginFlag_andSetsCredentialError`.

**Verification:** A Robolectric or instrumented test that forces a Keystore
failure shows the error state and clears the login flag.

---

## Security and honesty

### SEC-1: API client keeps the plaintext password in memory and logs response bodies

**Priority:** Medium
**Status:** done
**Evidence:** `PandoraApiClient` stores `lastUsername` and `lastPassword` as
plain `String` fields for re-authentication. On non-OK playlist and explain
responses it logs the whole response body (`Failed to retrieve playlist:
$respBody`). `explainTrackInternal` does the same.

**Why it matters:** The plaintext password is kept for the whole session even
though `PianobarPreferences` encrypts it on disk. Server error bodies can
contain tokens or account details and end up in logcat.

**Suggested fix:** Keep secrets only as long as needed, or hold them in a
`CharArray` and clear it after login. Log the error `code` and `message`
fields only, never the full body. Add a rule to the TRUST_AUDIT checklist for
"no request or response bodies in logs".

**Result:** `PandoraApiClient` holds the saved password in a `CharArray` and
clears it in `clearSession()` and on the next login. Failure logs show only
`code` and `message`, not the response body. The TRUST_AUDIT checklist now
forbids request and response bodies in logs. Test:
`failureResponses_logOnlyCodeAndMessage_notBody`.

**Verification:** A code search for `respBody` in log calls finds none. A
WireMock error test checks what is logged.

---

### SEC-2: "Secure Enclave" name and docs overstate the hardware guarantee

**Priority:** Low
**Status:** done
**Evidence:** The class is `SecureEnclaveKeyStore`, its KDoc says keys never
leave "physical hardware isolation", and the settings UI says "Encrypted in
Hardware Secure Enclave". Android has no Secure Enclave. It has the Android
Keystore, which can use StrongBox or TEE. The code falls back to TEE (`catch`)
and, on older API levels, to the software provider. The class name and the
`SecureEnclave` log tag repeat the Apple term.

**Why it matters:** Accuracy matters for a privacy-focused app. Users and
reviewers may trust a hardware guarantee the fallback does not provide.

**Suggested fix:** Rename to `KeystoreSecretStore` (or similar), and say
"Android Keystore (StrongBox when available, TEE fallback)". Use the real
backing (`StrongBox` or `TEE`) in the settings text, or keep the text simple:
"Encrypted with Android Keystore (AES-256-GCM)".

**Result:** Renamed `SecureEnclaveKeyStore` to `KeystoreSecretStore` and kept the
key alias so existing saved secrets still decrypt. Class docs, log tag, and
messages now say StrongBox when available and TEE keymaster fallback. Settings
text now says "Encrypted with Android Keystore (AES-256-GCM)". README and
AGENTS.md updated.

**Verification:** Read the settings text and class docs. No "Secure Enclave"
claims remain.

---

## Architecture and code smells

### ARCH-1: `PianobarPlayerManager` is a 1,844-line God object

**Priority:** High
**Status:** open
**Evidence:** One class owns the state flow, station list, per-station
playlists, login, network callback, stall recovery, auto-recovery rounds,
audio focus glue, sleep timer, CLI command parser, theme switches,
preferences, service start, widget updates, and Chromecast. It has about
20 mutable fields and 6 `Job` fields. It calls static singletons directly
(`PianobarPlaybackService`, `PianobarWidgetProvider`). It has 46 `notifyState()`
calls and three public/test escape hatches.

**Why it matters:** Any change touches a class where a recovery flag or job
can be left in the wrong state. The test-only hooks exist because the class
cannot be split or injected.

**Suggested fix:** Extract pure collaborators, one at a time, behind the
existing constructor injection:
- `PlaylistQueue` (per-station queues, expiry, replenish flags)
- `PlaybackRecovery` (failure counts, auto-recovery, network wait)
- `SleepTimer`
- `TerminalCommandParser` (pure `String -> Command`)
- An `AppServices`/`Platform` interface for service start, widget update, and
  wake lock

Keep the public API of `PianobarPlayerManager` the same for this refactor.

**Verification:** Existing player tests still pass after each extraction,
and the manager drops under about 600 lines.

---

### ARCH-2: `PianobarWidgetProvider` is a 625-line provider with static caches

**Priority:** Medium
**Status:** open
**Evidence:** The companion object holds `widgetScope` (never cancelled), a
`LinkedHashMap` of bitmaps, `cachedThemedArtwork`, `lastRenderKey`, in-flight
state, and two `Any` locks. `lastRenderKey` is not keyed by context. Bitmaps
are never recycled. The same class builds RemoteViews, maps themes to
resources, loads artwork, and retries.

**Why it matters:** Static mutable caches outlive the provider and can leak
bitmaps. The lock and render-generation logic is hard to reason about. Test
hooks are the main way to test it.

**Suggested fix:** One app-scoped `ArtworkRepository` (or `ArtworkLoader`)
that owns the cache, retry policy, and bitmaps, shared with the playback
service (see ARCH-3). Keep `PianobarWidgetProvider` as a thin receiver that
renders RemoteViews. Key caches by track URL and drop evicted bitmaps with
`recycle()` only when no view may still use them.

**Verification:** Widget Robolectric tests pass. A test with two different
contexts or two theme changes shows no stale artwork.

---

### ARCH-3: Artwork fetch, retry, and theming are written twice

**Priority:** Medium
**Status:** open
**Evidence:** `PianobarPlaybackService.startServiceArtworkFetch()` and
`PianobarWidgetProvider.ensureArtworkFetchStarted()` both call
`Coil.imageLoader(...).execute(...)`, both build the same backoff array
`longArrayOf(0L, 450L, 1_350L)`, both use `allowHardware(false)`, both check
the current track URL, and both call `PianobarArtworkRenderer.renderThemedArtwork`
with `targetPx = 320`/`cornerRadiusRatio = 0.08f` (service) or `160`/`0.16f`
(widget). Retry constants differ (4×8s vs 3+5×6s).

**Why it matters:** Two loaders race on the same URL, duplicate network calls,
and drift in retry policy. Every artwork fix must be made twice.

**Suggested fix:** Extract one `ArtworkStore` that accepts a URL and a size
and publishes a `StateFlow<Bitmap?>`, with one retry policy. Both service and
widget subscribe to it.

**Verification:** A test with one track shows one image request and both the
notification and widget get the bitmap.

---

### ARCH-4: `PandoraApiClient` repeats HTTP boilerplate, leaks 3 responses, flattens errors

**Priority:** Medium
**Status:** done
**Evidence:** The encrypted POST pattern (build payload, encrypt, URL-encode
`auth_token`/`partner_id`/`user_id`, build request, `.body?.string()`)
appears in `loginAndFetchStations`, `fetchUserStations`,
`fetchStationPlaylist`, `fetchStationPlaylistInternal`, `explainTrackInternal`,
`addFeedback`, `addSongBookmark`, and `sleepSong`. `addFeedback`,
`addSongBookmark`, and `sleepSong` call `httpClient.newCall(req).execute()`
without `.use {}`, so the response body is not closed. Every failure path
returns `emptyList()`, `null`, or `false`. Callers cannot tell "wrong
password" from "no network" from "empty queue" (except login, which has a
result type). All calls use the same hard-coded `User-Agent`.

**Why it matters:** Response leaks can hold connections open. Silent failures
become generic retry loops in the player manager. Copying the request block
means a fix to headers, timeouts, or error handling must be made 8 times.

**Suggested fix:** Add one private `postJson(method, payloadJson, auth)`
helper using `.use {}` and returning a small `ApiResponse` (HTTP code, `stat`,
`code`, `message`, body). Map errors to a sealed result. Keep `lastPassword`
out of it (SEC-1). Keep one `USER_AGENT` constant.

**Result:** Added `postText()` (closes every response with `use {}`),
`postEncrypted()`, `rpc()`, `authenticatedRpc()`, and `authenticatedCommand()`
helpers and a single `USER_AGENT` constant. Non-login methods now return a
sealed `PandoraResult<T>`: `Success`, `Failure.Http`, `Failure.Api` (code and
message), `Failure.Network`, and `Failure.NotAuthenticated`. Callers in
`PianobarPlayerManager` match on the result, so HTTP, Pandora API, and network
failures are distinct. Failure logs still show only `code` and `message`.

**Verification:** `nonLoginMethods_distinguishHttpApiAndNetworkFailures` in
`PandoraApiClientTest` calls every non-login method against a 500, a code 1002
API failure, and a connection reset, and checks each result type.

---

### ARCH-5: Every progress tick rebuilds the notification and MediaMetadata

**Priority:** Medium
**Status:** done
**Evidence:** `startProgressTracker()` updates `currentPositionMs` and calls
`notifyState()` every `PROGRESS_POLL_INTERVAL_MS` (500 ms). The playback
service collects `playerManager.state` and, on every emission, calls
`syncArtworkAndMetadata`, `updateMediaSessionPlaybackState`, and
`updateNotification`. `addLog()` also calls `notifyState()`.

**Why it matters:** The app posts a new notification and rebuilds metadata
(including a bitmap lookup) twice a second while playing. That is wasted CPU,
Binder calls, and battery, and can make the notification flicker.

**Suggested fix:** Split the state, or use `map { ... }.distinctUntilChanged()`
in the service for the fields that affect metadata and notifications (track,
station, play/pause, buffering, theme, login). Keep position updates on a
separate flow for the media session playback state (or update only when the
second changes).

**Result:** `PianobarPlaybackService` now rebuilds artwork, metadata, and the
notification only when track, station, duration, theme, play state, or
buffering state changes. Position-only and log updates still refresh the
MediaSession playback state. Artwork retry checks still run on every emission.
Test: `progressTicks_doNotRebuildNotificationOrMetadata` in
`PianobarPlaybackServiceTest`.

**Verification:** The test sends a position-only state update and checks that
the notification and `MediaMetadata` objects are unchanged. A play state change
still rebuilds the notification.

---

### ARCH-6: `PlayerState` has 24 fields and carries logs and progress together

**Priority:** Medium
**Status:** done
**Evidence:** `PlayerState` (24 fields) mixes playback, account, theme, sleep timer,
history, logs, explanation, and casting in one data class. `PianobarLog` lives
in the same state, with a global `AtomicLong` ID and a timestamp string
formatted inside the manager.

**Why it matters:** Every log or position change copies a 24-field object and
notifies every collector. UI and widget code depend on unrelated fields.

**Suggested fix:** Split into `PlaybackState`, `AccountState`, `UiPrefs`, and
`LogState`, or at least keep logs and position in separate flows. Format log
times at render time and use the injected clock.

**Verification:** Existing tests compile after a small adapter; notification
collector no longer fires on log lines.

**Result:** Logs and playback position are now separate flows
(`PianobarPlayerManager.logs` and `PianobarPlayerManager.positionMs`) and are
not in `PlayerState`. Log lines no longer copy `PlayerState` or call
`notifyState()`. Progress ticks update `positionMs` only; the playback service
combines state and position for the MediaSession playback state. `PianobarLog`
now stores `timestampMs` from the injected clock, and `CliTerminalView` formats
the time when it renders the line. `CliTerminalView` and `NowPlayingCard` take
the position (and logs) as parameters. Test assertions read
`manager.logs.value`, and `progressTicks_doNotRebuildNotificationOrMetadata`
also checks that a log line does not rebuild the notification or metadata.

**Verification:** `:app:assembleDebug`, `:app:testDebugUnitTest` (all tests),
and `:app:lintRelease` pass.

---

### ARCH-7: No ViewModel layer, though README says MVVM and dependencies are present

**Priority:** Medium
**Status:** done
**Evidence:** README says "Architecture: MVVM with Kotlin Coroutines &
StateFlow". There are no `ViewModel` imports in `app/src/main`. The app
includes `androidx-lifecycle-viewmodel-compose`, `lifecycle-runtime-compose`,
and `lifecycle-runtime-ktx`, none of which are imported anywhere. Screens call
`PianobarPlayerManager.getInstance()` directly.

**Why it matters:** Docs and dependencies claim an architecture the code does
not use. New contributors look for ViewModels that are not there.

**Suggested fix:** Pick one:
- Update README to describe what exists: "Singleton player manager with
  StateFlow, consumed directly by Compose". Remove the unused lifecycle
  dependencies (BUILD-1).
- Or introduce real ViewModels that expose screen   state and call the manager.

**Result:** README now says "Singleton player manager with Kotlin Coroutines &
StateFlow, consumed directly by Compose". The unused lifecycle dependencies
were removed in BUILD-1.

**Verification:** README matches the code. `./gradlew :app:assembleDebug`
still passes after dependency removal, and no import errors appear.

---

### ARCH-8: Over 30 test-only hooks live in production classes

**Priority:** Medium
**Status:** open
**Evidence:** Over 30 `*ForTesting` fields/methods: `lastMetadataForTesting`,
`lastPlaybackStateForTesting`, `lastSessionActivityForTesting`,
`lastMediaButtonReceiverForTesting`, `getArtworkSnapshotForTesting()`,
`getSessionActivityForTesting()` in `PianobarPlaybackService`;
`createForTesting`, `setStateForTesting`, `enqueueTracksForTesting` in
`PianobarPlayerManager`; five cache/render helpers in
`PianobarWidgetProvider`.

**Why it matters:** Production classes keep test-only state in memory and
expose internals just to observe them. Tests pass through the singleton, so
they can affect each other.

**Suggested fix:** Replace snapshot fields with real interfaces or state
holders passed into the class (a `MediaSessionController` or a plain state
snapshot). For the service, read `mediaSession?.controller?.metadata` and
`playbackState` in tests (already the fallback in the getters). Move widget
rendering into a testable `WidgetRenderer` object.

**Verification:** Search for `ForTesting` returns only constructor factories,
not mutable fields in production objects.

---

### ARCH-9: Fully qualified class names inline instead of imports

**Priority:** Low
**Status:** done
**Evidence:** `PianobarPlayerManager` uses
`com.aistudio.pianobar.kxuvzq.pandora.PandoraApiClient`,
`com.aistudio.pianobar.kxuvzq.data.PianobarPreferences`,
`com.aistudio.pianobar.kxuvzq.service.PianobarPlaybackService`, and
`com.aistudio.pianobar.kxuvzq.widget.PianobarWidgetProvider` inline many
times. `PianobarPlaybackService` uses `@androidx.annotation.VisibleForTesting`
and `PianobarScreen` uses
`com.aistudio.pianobar.kxuvzq.ui.components.LoginDialog` inline.

**Why it matters:** Lines are harder to scan, and moving classes needs more
edits.

**Suggested fix:** Import them at the top of each file.

**Result:** Moved inline class names to imports in `PianobarPlayerManager`,
`PianobarPlaybackService`, `AudioFocusCoordinator`, `Color.kt`,
`SettingsSheet`, `ExplainSongDialog`, `CliTerminalView`, and
`PianobarScreen`. Action string constants are unchanged.

**Verification:** No `com.aistudio.` or `androidx.` prefixes in the body of
methods.

---

## UI and accessibility

### UI-1: Most visible UI text and content descriptions are hard-coded English

**Priority:** Medium
**Status:** done
**Evidence:** `strings.xml` has 29 strings. The UI has dozens of hard-coded
labels (for example `"Settings"`, `"Pandora Stations"`, `"Song History"`,
`"Sleep Timer"`, `"Sign Out"`) and 22 `contentDescription = "..."` literals
(for example `"History"`, `"Settings"`, `"CLI Toggle"`, `"Cast to device"`).
The notification uses hard-coded `"Pause (p)"`, `"Skip (n)"`, `"Close"`, and
`"Pandora Radio Client"`. Widget placeholders are also hard-coded. The old
review marked localization done, but only login strings and the notification
permission card moved.

**Why it matters:** The app cannot be translated, and changing common words
requires code edits in many files. Hard-coded accessibility labels block
translated content descriptions.

**Suggested fix:** Move all user-visible strings and content descriptions to
`res/values/strings.xml` with format arguments and plurals. Add a test or lint
check to stop new literals in `Text(...)` and `contentDescription`. Keep
existing English text the same so UI tests still match.

**Result:** Terminal view, Compose UI, content descriptions, notification labels, widget text, AI Slop theme text, theme names/captions, API errors, preferences errors, and player manager log/error messages now come from `strings.xml`. English text is unchanged. `AppStrings` provides app-context string lookup for non-Compose code. Added `HardcodedStringsTest` to fail on new visible literals in `Text(...)`, `text =`, `contentDescription =`, notification setters, and layout XML.

**Verification:** `:app:assembleDebug` passes. `:app:testDebugUnitTest` passes (148 tests), including the new `HardcodedStringsTest`.

---

### UI-2: DESIGN.md forbids gradients and sparkles, then the AI Slop theme adds them

**Priority:** Low
**Status:** done
**Evidence:** `DESIGN.md` lists as a "non-negotiable constraint": "No
gradients, floating sparkles, or decorative icon tiles." `AiSlopEffects.kt`
and `PianobarScreen.kt` add gradients, `✨` sparkles, a gradient FAB, and
slop chrome behind `isAiSlopTheme`. About 8 files branch on `isSlop`.

**Why it matters:** The design document contradicts the code. A reviewer
cannot tell whether the AI Slop theme is allowed or a leftover.

**Suggested fix:** Reword the constraint to say "except the opt-in `ai-slop`
parody theme, which is gated by `isAiSlopTheme` and never the default", or
list the allowed `isSlop` files. Do not remove the theme; DESIGN.md already
describes it elsewhere.

**Result:** DESIGN.md constraint now names the `ai-slop` theme as the explicit, gated exception.

**Verification:** Read DESIGN.md top section. The exception is explicit.

---

### UI-3: Formatting and indentation drift in large composables

**Priority:** Low
**Status:** open
**Evidence:** `PianobarScreen.kt` has the closing `Scaffold`/`Box` braces at
the wrong indent level inside `PianobarScreen`, and the inner `Scaffold` body
is not indented. `SettingsSheet.kt` has the "Pianobar CLI Shortcuts Reference"
`Surface` block indented differently from the rest of the column. Several
files mix 2-space and 4-space indentation.

**Why it matters:** It looks sloppy and makes brace errors harder to see.

**Suggested fix:** Add `.editorconfig` (see REPO-1) and run a formatter
(ktfmt or ktlint) over the tree in one formatting-only commit.

**Result:** Reindented the `Scaffold` block in `PianobarScreen` and the CLI
shortcuts `Surface` block in `SettingsSheet`. The diff is whitespace only
(`git diff -w` is empty). A formatter plugin is still not added (see REPO-1).

**Verification:** `./gradlew :app:assembleDebug :app:testDebugUnitTest` passes.
No logic changes in the diff.

---

### UI-4: Inconsistent default bitrate strings

**Priority:** Low
**Status:** done
**Evidence:** `Track.audioBitrate` defaults to `"AAC 192 kbps"`.
`PianobarPlaybackService` and `PianobarWidgetProvider` default to `"AAC 192k"`.
`PianobarApiClient` starts with `"128 kbps"` and builds
`"$encoding $bitrate kbps"` (for example `aacplus 128 kbps`). README says
"AAC 192 kbps / 64 kbps".

**Why it matters:** The same state shows three different strings for the same
thing. A user reading "128 kbps" on one screen and "192 kbps" on another gets
misleading info.

**Suggested fix:** Pick one format and one default (the real requested
quality). Build the display string in one helper, and use it in the card,
terminal, notification, and widget.

**Result:** Added `DEFAULT_AUDIO_BITRATE = "AAC 192 kbps"` and `formatAudioBitrate()` in `PianobarModels.kt`. The card, terminal resource, notification, widget, and API parser now use the same format (`AAC 192 kbps`, `AAC+ 64 kbps`, `MP3 128 kbps`). Test: `AudioBitrateTest`.

**Verification:** A test checks the default track, notification subtext, and
widget subtext match.

---

## Build and CI

### BUILD-1: Unused dependencies and unused Compose preview dependency

**Priority:** Low
**Status:** done
**Evidence:** `app/build.gradle.kts` declares
`androidx.lifecycle.runtime.compose`, `androidx.lifecycle.runtime.ktx`,
`androidx.lifecycle.viewmodel.compose`, and
`androidx.compose.ui.tooling.preview`. No Kotlin file imports any of them.
There is no `@Preview` composable in the repo. `debugImplementation(ui-tooling)`
is the only related dependency and has no preview to render. `androidx.appcompat`
exists only for `MainActivity : AppCompatActivity` and the `Theme.AppCompat`
parent.

**Why it matters:** Extra dependencies widen the dependency graph and make the
build slower. The README's MVVM claim keeps the lifecycle libraries looking
needed.

**Suggested fix:** AI Studio publish is abandoned (see Constraints), so remove
the unused lifecycle and tooling-preview entries (or add real previews).
Consider moving `MainActivity` to `ComponentActivity` with a Material3 theme so
`appcompat` can go too. Check whether the `secrets`/`google-services` plugins
and the signing config comments are still needed once the build passes without
them.

**Result:** Removed the unused `lifecycle-runtime-compose`,
`lifecycle-runtime-ktx`, `lifecycle-viewmodel-compose`, `ui-tooling-preview`,
and debug `ui-tooling` dependencies, their catalog entries, and the dead
AndroidX Lifecycle Renovate rule. Kept `androidx.appcompat` because
`MediaRouteButton.showDialog()` needs a `FragmentActivity` and `mediarouter`
already pulls `appcompat` in at runtime.

**Verification:** `./gradlew :app:assembleDebug :app:testDebugUnitTest` passes
and lint reports no unused dependency warnings.

---

### BUILD-2: Version pins in three places, `foojay` plugin version inline

**Priority:** Low
**Status:** wontfix
**Evidence:** The AI Studio pins live in `gradle/wrapper/gradle-wrapper.properties`,
`gradle/libs.versions.toml`, `scripts/verify-ai-studio-pins.sh`, and
`renovate.json`. That is documented in TRUST_AUDIT.md and works, but the
foojay resolver version in `settings.gradle.kts` (`version "1.0.0"`) is not in
the version catalog.

**Why it matters:** Minor. It is the one plugin version outside the catalog.

**Suggested fix:** Move `org.gradle.toolchains.foojay-resolver-convention` to
`libs.versions.toml` as a plugin alias. AI Studio publish is abandoned
(2026-12-27, see Constraints), so the AI Studio pin structure and pin guard
can be removed or relaxed in a later change.

**Result:** Gradle does not expose the version catalog to the `plugins` block in `settings.gradle.kts` (`Unresolved reference libs`). The foojay version stays inline; the AI Studio pin structure stays unchanged. (2026-12-27: AI Studio publish is abandoned, so the pin structure no longer needs to be kept for builds.)

**Verification:** Lint `UseTomlInstead` warning for that line is gone.

---

### BUILD-3: Remove legacy AI Studio constraints and pins

**Priority:** Low
**Status:** done
**Evidence:** AI Studio publish is abandoned (2026-12-27, see Constraints), but
these pieces remain: the Gradle 9.3.1 / AGP 9.1.x pins in `renovate.json`, the
`pin-guard` CI job and `scripts/verify-ai-studio-pins.sh`, the AI Studio
wording and pre-flight plugin rule in `AGENTS.md`, the "do not remove or
modify" signing comments in `app/build.gradle.kts`, `metadata.json` with its
Gemini capability, `.env.example` with a Gemini key template, and the
`secrets`/`google-services` plugins that exist for AI Studio.

**Why it matters:** These files keep the build tied to a flow the project no
longer uses. They block normal toolchain updates and add noise to config, CI,
and docs.

**Suggested fix:** Remove the AI Studio-only guards and wording. Let Renovate
update AGP and Gradle again. Check whether `metadata.json`, `.env.example`,
the `secrets`/`google-services` plugins, and the AI Studio signing comments
can go, and keep only what the local and CI builds need. Keep GitHub Releases
signing with the three repository secrets. Keep `com.aistudio.pianobar.kxuvzq`
as the application ID so existing installs can update.

**Result:** Removed the `secrets` and `google-services` plugins, the AI Studio signing comments, the `pin-guard` job, `scripts/verify-ai-studio-pins.sh`, the AGP/Gradle Renovate pins, `metadata.json`, `.env.example`, and the AI Studio wording in docs. GitHub Releases signing is unchanged. `com.aistudio.pianobar.kxuvzq` stays as the application ID.

**Verification:** `./gradlew :app:assembleDebug :app:assembleRelease
:app:testDebugUnitTest :app:lintRelease` passes. CI passes. No AI Studio
publish requirement remains in docs or config. `scripts/verify-ai-studio-pins.sh`
and the `pin-guard` job are gone or replaced by a plain CI check.

---

### CI-1: Actions are pinned to mutable tags, not commit SHAs

**Priority:** Medium
**Status:** done
**Evidence:** `.github/workflows/android-ci.yml` references
`actions/checkout@v7.0.1`, `actions/setup-java@v6.3.0`,
`android-actions/setup-android@v4.0.4`, `gradle/actions/setup-gradle@v6.5.0`,
`actions/upload-artifact@v7.0.2`, and `actions/download-artifact@v8.0.2`. Tags
can be moved by maintainers or by an attacker who takes over a repository.

**Why it matters:** A moved tag runs different code on the next build. Commit
SHA pins make the workflow reproducible.

**Suggested fix:** Pin every `uses:` to a full commit SHA with a version
comment, and enable Renovate `pinDigests` for `github-actions`.

**Result:** `renovate.json` sets `pinDigests: true` on the `github-actions` rule. Renovate PR #101 pinned all `uses:` entries in `.github/workflows/android-ci.yml` and `.github/actions/android-setup/action.yml` to 40-character commit SHAs with version comments.

**Verification:** Every `uses:` line has a 40-character SHA. Renovate still
raises update PRs.

---

### CI-2: `trust-audit` inlines Exodus logic that already exists in a script

**Priority:** Low
**Status:** done
**Evidence:** `scripts/exodus-audit.sh` runs Exodus locally or in Docker and
parses several JSON shapes (`trackers`, `reports`, `apks`, list). The
`trust-audit` job runs `docker run ... exodusprivacy/exodus-standalone` and a
one-line `python3 -c` parser that handles only `d.get('trackers')`. The script
is not called by CI. The Docker image is not pinned by tag or digest.

**Why it matters:** Two parsers can disagree. A local run can pass while CI
fails, or the reverse. The script is dead weight if CI never uses it.

**Suggested fix:** Make the job call `scripts/exodus-audit.sh "$APK" exodus-report.json`
(with Docker available, as it is on ubuntu-latest), or delete the duplicate
logic from one side. Pin the image tag or digest.

**Result:** `trust-audit` calls `scripts/exodus-audit.sh`. The Docker image is pinned to `exodusprivacy/exodus-standalone:v1.5.0`, and a Renovate regex manager tracks the tag.

**Verification:** CI runs the script and uploads the same report. A local run
behaves the same.

---

### CI-3: CI repeats keystore and `chmod` steps in three jobs, has no job timeouts

**Priority:** Low
**Status:** done
**Evidence:** `test`, `build`, and `lint` each have the same `Set up JDK`,
`Set up Android SDK`, `Set up Gradle`, and `Generate debug signing keystore`
steps (with the same `keytool` arguments), and each test/build/lint step
repeats `chmod +x ./gradlew`. No job sets `timeout-minutes`, so a hung Gradle
daemon can hold a runner for the default 6 hours.

**Why it matters:** Changing the JDK, SDK packages, or debug key means editing
three copies. A stuck job costs CI minutes.

**Suggested fix:** Add a composite action (`.github/actions/android-setup`) for
JDK + SDK + Gradle + debug keystore, or a small script. `chmod +x gradlew` can
be committed once (the file already has the exec bit locally; check git mode).
Add `timeout-minutes: 30` (or similar) to each job.

**Result:** Composite action `.github/actions/android-setup` holds JDK, SDK, Gradle, and debug keystore setup. `gradlew` is executable in git, so the `chmod` steps are gone. Every job has `timeout-minutes`.

**Verification:** Workflow diff removes the duplicated blocks. A dry read shows
each job calls the shared action.

---

### CI-4: No coverage gate, no on-device test job

**Priority:** Low
**Status:** open
**Evidence:** Debug builds set `enableUnitTestCoverage = true`, and CI uploads
the coverage report artifact, but nothing checks a minimum. `androidTest` has
no tests (also listed in README "Known Gaps"). The workflow has no emulator or
instrumented test job.

**Why it matters:** Coverage can drop silently. Robolectric covers most logic,
but the service, widget, and car flows depend on the real system.

**Suggested fix:** Add a small coverage threshold (for example 70% lines on
changed classes, or a project floor) after measuring the current number. Add a
manual or PR job with a Gradle-managed emulator once a small instrumented test
exists (README Known Gaps).

**Verification:** CI fails when coverage drops below the floor. The
instrumented test job runs at least one test.

---

## Tests

### TEST-1: Two test files are named `*CoverageTest` and test many screens at once

**Priority:** Low
**Status:** open
**Evidence:** `ComponentsCoverageTest.kt` (505 lines, 10 tests) and
`NowPlayingCardCoverageTest.kt` (215 lines) cover login, history, settings,
station sheet, and the card. The names describe line coverage, not behaviour.
No test references `PandoraBlowfishCrypto` at all, so the protocol crypto has no direct test.

**Why it matters:** Failure messages point at an umbrella file. New tests have
no obvious home. The name suggests tests were written per line, which invites
weak assertions.

**Suggested fix:** Split by feature and name by behaviour (for example
`LoginDialogTest`, `SettingsSheetTest`, `StationSelectionSheetTest`,
`HistorySheetTest`). Add `PandoraBlowfishCryptoTest` with fixed vectors from
libpiano so encryption, decryption, and sync time are checked directly.

**Verification:** Each test class focuses on one composable or class. Test
count does not shrink.

---

### TEST-2: Tests share the global singleton and static widget state

**Priority:** Medium
**Status:** open
**Evidence:** UI and player tests call `PianobarPlayerManager.getInstance()`
and mutate it through `setStateForTesting` / `enqueueTracksForTesting`. Widget
tests use the companion cache and `clearArtworkCacheForTesting()`. The
singleton has no reset method. Test classes rely on `@After` or manual resets
of theme, account, and widget cache. Robolectric tests pin `@Config(sdk = [34])`
while the app targets 37.

**Why it matters:** Test order can change results, and a missed cleanup leaks
into the next test. Tests passing alone does not prove they pass in a suite.

**Suggested fix:** Give tests a fresh `PianobarPlayerManager` via
`createForTesting` instead of the singleton where possible. Make widget state
an instance object that tests create and drop. Keep a single `@After` reset
helper for the parts that must stay global.

**Verification:** Run tests in reverse order or one class at a time with the
same result.

---

## Repository hygiene

### REPO-1: No LICENSE, no `.editorconfig`, no formatter or static-analysis config

**Priority:** Medium
**Status:** in progress
**Evidence:** The repository root has `README.md`, `TRUST_AUDIT.md`,
`KEYSTORE.md`, `DESIGN.md`, `AGENTS.md`, and no `LICENSE`, `.editorconfig`,
`detekt` config, or `ktlint` config. README mentions the MIT/X11 license of
the original pianobar, but this repo has no license file of its own.

**Why it matters:** Without a LICENSE, the default is "all rights reserved",
even though the README points at Releases. Forking and reuse terms are
unclear. Without a formatter, style drifts (UI-3).

**Suggested fix:** Add a `LICENSE` file (choose one, for example MIT, and keep
the pianobar attribution in README). Add `.editorconfig` for Kotlin and XML.
Add ktlint or kfmt via the Gradle plugin and run it in CI (format check).

**Result:** `.editorconfig` added (4-space Kotlin/XML, 2-space Gradle/YAML/TOML). Added MIT `LICENSE` with attribution to the original pianobar. A formatter/static-analysis plugin is still not added; if the owner wants ktlint/detekt, that can be a separate change.

**Verification:** GitHub shows the license in the repo header. Formatter check
passes locally and in CI.

---

## Docs

### DOC-1: README "Building from Source" skips prerequisites and uses `gradle`

**Priority:** Low
**Status:** done
**Evidence:** The README block says `gradle :app:testDebugUnitTest`,
`:app:assembleDebug`, and `:app:assembleRelease`. The wrapper is
`./gradlew`. It does not list JDK 17, Android SDK 37, or the `pin-guard`
script. It also says "Android 7.0 (API 24)" and targets API 37, which matches
`app/build.gradle.kts`.

**Why it matters:** A new contributor without Gradle on the PATH cannot copy
the command. CI uses JDK 17 and specific SDK packages; the README should say
so.

**Suggested fix:** Use `./gradlew` in the README and add one line: JDK 17,
Android SDK platform 37 and build-tools 37.0.0. Mention
`scripts/verify-ai-studio-pins.sh`.

**Result:** README now lists JDK 17, Android SDK platform 37 and build-tools 37.0.0, uses `./gradlew`, and mentions `scripts/verify-ai-studio-pins.sh`.

**Verification:** Follow the README from a clean clone.

---

### DOC-2: TRUST_AUDIT "Remaining lint" section does not match the current tree

**Priority:** Low
**Status:** done
**Evidence:** TRUST_AUDIT.md says "From `lint-results-release` (0 errors, 9
warnings). The KTX conversions, the `robolectricSdks` version-catalog move,
and the widget spacer cleanup are done; the remaining lint output is advisory
version checks only." That summary does not list the 9 warnings or the date of
the run. The local `lint-report/lint-results-release.txt` (ignored, from Nov 23)
is stale: it records `targetSdk = 36`, Gradle 9.8.2, and old dependency
versions, and it lists KTX and unused-resource warnings that do not match the
current source (for example the current `PianobarPreferences` and `MainActivity`
already use the KTX `edit` and `toDrawable` helpers). I did not run lint for
this review.

**Why it matters:** The audit doc is the project's claim of cleanliness, but a
reader cannot tell which warnings remain or when they were last checked. The
stale local report adds noise and contradicts the doc.

**Suggested fix:** Re-run `./gradlew :app:lintRelease` on the current tree,
paste the actual summary (and date) into TRUST_AUDIT, and either fix or
suppress each remaining warning with a justification. Delete the local
`lint-report/` directory (it is ignored and not part of the repo).

**Result:** Ran `./gradlew :app:lintRelease` on 2026-12-27: 0 errors, 7 warnings (all version advisories). TRUST_AUDIT updated with the real list and date. Fixed or narrowed-suppressed the 9 non-version warnings. Deleted the stale local `lint-report/` directory.

**Verification:** The numbers and warning list in TRUST_AUDIT match a fresh
lint run.

---

### DOC-3: `metadata.json` and `.env.example` advertise Gemini, which the app never uses

**Priority:** Low
**Status:** done
**Evidence:** `metadata.json` lists
`"majorCapabilities": ["MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API"]`.
`.env.example` is the AI Studio Gemini key template. No source file calls
Gemini. The build applies the `secrets` and `google-services` plugins, and
`app/build.gradle.kts` ignores `GEMINI_API_KEY` in the secrets plugin.

**Why it matters:** The metadata claims a capability the app does not have.
Reviewers may enable or expect Gemini behaviour that is not there. This item
asks to make the claim accurate.

**Suggested fix:** AI Studio publish is abandoned (2026-12-27, see Constraints).
Remove the Gemini capability from `metadata.json` (or delete the file if
AI Studio editing does not need it) and remove or rewrite `.env.example` so it
does not advertise Gemini. Check whether the `secrets`/`google-services`
plugins can be removed too.

**Result:** Deleted `metadata.json` and `.env.example`. Removed the `secrets` and `google-services` plugins and their catalog entries.

**Verification:** `metadata.json` matches the app's real capabilities, or the
README explains the exception.

---

## Already good: keep doing this

- Small, focused docs: `TRUST_AUDIT.md` and `KEYSTORE.md` are clear and specific.
- CI trust checks: permission/exported-component allowlist, tracker scan, pin
  guard, and an artifact-based release job that reuses green CI.
- Security basics: `allowBackup=false`, no cleartext, exported-component
  allowlist, the debug signing key handled in CI only.
- Color contrast test in `PianobarThemesTest` and full Robolectric UI tests.
- Real protocol code (Blowfish partner handshake, sync time offset) with
  WireMock tests, and no mock audio.
- No `TODO`/`FIXME` markers in the tree. No tracked keystores or secrets.

---

## Not verified in this review

- I did not run the app on a device, emulator, Android Auto head unit, or
  Chromecast target.
- I did not run the full test suite or lint for this review, so the test and
  lint claims above come from reading the files and one old local lint report.
- I did not run a backup/restore or Keystore failure scenario.
- I did not check TalkBack output or font scaling for accessibility.
- I did not inspect the upstream pandora protocol behaviour or live API.
