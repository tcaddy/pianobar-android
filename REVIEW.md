# Review backlog: gaps found outside Android Auto

Source: code review on 2026-12-21. I read the manifest, playback service, player
manager, widget, preferences, backup rules and CI. I did not run the app or an
Android Auto head unit.

## How to use this file

- Each item has an ID (`R1`, `R2`, ...). Work on one item per session if you want.
- Set `Status:` to `open`, `in progress`, `done`, or `wontfix`.
- Change `Status:` only when the item is done or you decide to skip it.
- Keep the evidence line. It says where the problem is.
- Add a short note under `Result:` when an item is done or skipped.

Status values: `open` (not started), `in progress`, `done`, `wontfix`.

## Summary

| ID | Item | Priority | Status |
| --- | --- | --- | --- |
| R1 | Any app can bind to the service and control playback | High | done |
| R2 | Media play button stops working after the process dies | High | done |
| R3 | Backup conflicts with Keystore encryption | High | done |
| R4 | Android Auto gaps beyond what is built | Medium | done |
| R5 | Sleep timer lives only in memory | Medium | done |
| R6 | No `setSessionActivity()` on the MediaSession | Low | done |
| R7 | Notification permission flow has no explanation or recovery | Low | done |
| R8 | English only, and most text is hard-coded | Low | done |
| R9 | No on-device tests for service, widget or car flow | Low | open |
| R10 | Service scope is not cancelled in `onDestroy` | Low | done |

---

## R1: Any app can bind to the service and control playback

**Priority:** High
**Status:** done
**Evidence:** `app/src/main/AndroidManifest.xml` declares
`.service.PianobarPlaybackService` with `android:exported="true"`.
`PianobarPlaybackService.onGetRoot` ignores `clientPackageName` and always
returns the root. `onStartCommand` accepts `ACTION_PLAY`, `ACTION_TOGGLE`,
`ACTION_NEXT`, `ACTION_STOP` from any caller.

**Why it matters:** Any app on the phone can bind to the service, read your
station list, play a station, or stop playback.

**Suggested fix:**
- In `onGetRoot`, return `null` unless `clientPackageName` is the app package or
  the Android Auto package (`com.google.android.projection.gearhead`).
- Check the caller on service intents, for example with a signature permission
  or an explicit allowlist.
- Update `TRUST_AUDIT.md` and `scripts/audit-apk.sh` if a permission is added.

**Watch out:** Android Auto and Bluetooth/system media clients must still work.
Check the allowlist on a device.

**Verification:** A test app that binds to the service gets `null` from
`onGetRoot`. Android Auto still shows stations. Lockscreen and notification
controls still work.

**Result:** Fixed in branch `fix/restrict-service-callers`. `onGetRoot` now
returns `null` unless the client package is this app or
`com.google.android.projection.gearhead`. The exported service no longer
acts on playback control actions in `onStartCommand`. Notification and widget
control buttons now go to `PianobarControlReceiver`, a new receiver with
`exported="false"`. The widget provider no longer handles control actions from
its public `onReceive`. New tests in `AndroidAutoMediaBrowserTest` and
`PianobarPlaybackServiceTest` check the browser allowlist, the private
receiver, and that the service ignores control actions. Widget tests now send
controls to the receiver. `TRUST_AUDIT.md` is updated; no permission was added,
so `scripts/audit-apk.sh` is unchanged. I did not test on a device or Android
Auto head unit. I did not run a test app that binds to the service.

---

## R2: Media play button stops working after the process dies

**Priority:** High
**Status:** done
**Evidence:** `app/src/main/AndroidManifest.xml` has no `MediaButtonReceiver`.
`PianobarPlaybackService.initMediaSession()` has no
`setMediaButtonReceiver()`.

**Why it matters:** When the service is alive, the MediaSession receives media
buttons. After the process is killed, a play press from a headset, car, or
Bluetooth device has no receiver and does nothing.

**Suggested fix:** Add a `MediaButtonReceiver` (or a small receiver that calls
`PianobarPlaybackService.start`) and register it on the MediaSession. Check the
manifest audit allowlist for the new receiver.

**Verification:** Kill the app. Press play on a Bluetooth headset or car controls. Playback starts.

**Result:** Fixed in branch `fix/media-button-receiver`. Added
`PianobarMediaButtonReceiver` for `android.intent.action.MEDIA_BUTTON`; it starts
`PianobarPlaybackService` on the key-down event. `initMediaSession()` now calls
`setMediaButtonReceiver()` with a broadcast `PendingIntent` to that receiver.
New Robolectric tests in `MediaButtonReceiverTest` and
`PianobarPlaybackServiceTest.mediaSession_registersMediaButtonReceiver` failed
before the change and pass after it. `scripts/audit-apk.sh` and `TRUST_AUDIT.md`
list the new exported receiver. I did not test on a device with a Bluetooth
headset or car controls.

---

## R3: Backup conflicts with Keystore encryption

**Priority:** High
**Status:** done
**Evidence:** `AndroidManifest.xml` sets `android:allowBackup="true"`.
`res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml` are empty
templates. `PianobarPreferences` stores `key_pandora_username`,
`key_pandora_enclave_secret` and `key_is_logged_in` in shared preferences.
`SecureEnclaveKeyStore.decrypt()` returns `""` when decryption fails.
`TRUST_AUDIT.md` already lists this as a review item.

**Why it matters:** The backup copies the username and the encrypted password.
The Keystore key is per device and is not backed up. After a restore to a new
phone, the app thinks you are signed in, but the password is empty.

**Suggested fix:** Pick one:
- Set `android:allowBackup="false"`, or
- Exclude `pianobar_prefs` in the backup rules, or
- Clear the stored login if decryption fails and ask the user to sign in again.

**Watch out:** `android:dataExtractionRules` applies on Android 12+. Update both
rule files if you keep backup on. Update `TRUST_AUDIT.md` if the flag changes.

**Verification:** Back up and restore to another device, or force the decrypt
failure in a test. The app asks you to sign in and does not loop on a bad
password.

**Result:** Fixed in branch `fix/disable-backup-keystore-conflict`.
`android:allowBackup` is now `false`, and the empty backup rule files are
removed. `scripts/audit-apk.sh` now fails if backup is turned on again, and
`TRUST_AUDIT.md` is updated. New Robolectric test
`ManifestBackupTest.backupIsDisabledToProtectKeystoreCredentials` failed before
the change and passes after it. I did not run a backup/restore on a device.

---

## R4: Android Auto gaps beyond what is built

**Priority:** Medium
**Status:** done
**Evidence:** `PianobarPlaybackService.onGetRoot` and `onLoadChildren` return a
flat station list with no sign-in message. `onPlayFromSearch` only checks
`playerManager.stations.value`, which is empty on a cold start or before login.
`onSearch` is not overridden.

**Why it matters:**
- Before login, the car screen shows an empty list with no hint.
- Voice search finds nothing when stations are not loaded yet.
- Typing a search in the car UI has no backend.
- There is no "recent" or category grouping.

**Suggested fix:** Add a sign-in hint item, load stations on
`onPlayFromSearch`/`onSearch`, and override `onSearch`. Group stations if it
helps.

**Verification:** Test on a head unit or the Desktop Head Unit: logged out,
logged in, cold start, voice search, typed search.

**Result:** Fixed in branch `fix/android-auto-search`. The car list now shows a
"Sign in to Pandora" item when logged out. Tapping it opens the app on the
phone. The list refreshes with `notifyChildrenChanged` when stations load or
the login state changes, so a cold start updates after login. Search now waits
up to 5 seconds for stations to load on a cold start. Search matches station
name or genre. Note: this app uses the platform `MediaBrowserService`, which
has no `onSearch` method. Search reaches the app through
`onPlayFromSearch`, so no `onSearch` override was added. New tests in
`AndroidAutoMediaBrowserTest` check the sign-in hint, the hint tap, the hint
hidden state, and name and genre search. I did not test on a device, head unit
or Desktop Head Unit.

---

## R5: Sleep timer lives only in memory

**Priority:** Medium
**Status:** done
**Evidence:** `PianobarPlayerManager.startSleepTimer()` runs a coroutine in the
process scope. No state is persisted.

**Why it matters:** If Android kills the process while playback is paused, the
timer is lost. The foreground service protects the timer while music plays, but
not after a long pause in the background.

**Suggested fix:** Persist the end time, or use `AlarmManager`. Restore or cancel
the timer on app start.

**Verification:** Start a short timer. Pause playback. Kill the process. Reopen
the app. The timer is restored or cleanly cancelled.

**Result:** Fixed in branch `fix/persist-sleep-timer`. `PianobarPreferences`
stores the sleep timer end time (`sleepTimerEndAtMs`). `startSleepTimer` saves
the end time. `cancelSleepTimer` and expiry clear it. `initialize` restores a
running timer with the time that is left, or clears an expired one. New test
`PianobarPlayerActionsAndCommandsTest.sleepTimer_persistsEndTimeAndRestoresAfterRestart`
and the new preferences check pass. I did not kill and reopen the app on a
device.

---

## R6: No `setSessionActivity()` on the MediaSession

**Priority:** Low
**Status:** done
**Evidence:** `PianobarPlaybackService.initMediaSession()` sets a callback, flags
and `isActive`. It does not call `setSessionActivity()`. The notification has
its own `contentIntent`.

**Why it matters:** Tapping the media card on the lockscreen or quick settings
may not open the app, even though tapping the notification works.

**First step:** Check the behavior on a device. If the card does not open the
app, add `setSessionActivity()` with the same `PendingIntent` as the
notification.

**Verification:** Tap the lockscreen media card and the quick settings media
card. The app opens.

**Result:** Fixed in branch `fix/media-session-activity`.
`initMediaSession` now calls `setSessionActivity()` with the same `PendingIntent`
that the notification uses. New Robolectric test
`PianobarPlaybackServiceTest.mediaSession_opensAppWhenMediaCardIsTapped`
checks the session activity points to `MainActivity`. I did not test on a device.

---

## R7: Notification permission flow has no explanation or recovery

**Priority:** Low
**Status:** done
**Evidence:** `MainActivity.onCreate` requests `POST_NOTIFICATIONS` on first
frame with no text that explains why. The result callback is empty.

**Why it matters:** A user who denies twice cannot turn notifications back on
from inside the app. Playback controls then hide on Android 13+.

**Suggested fix:** Request permission at a clear moment (for example on first
play), explain the reason, and add a Settings link to the system notification
settings when the permission is denied.

**Verification:** Fresh install: deny twice. Find a path in Settings to turn
notifications on.

**Result:** Fixed in branch `fix/notification-permission-recovery`.
`MainActivity` no longer requests the permission on first frame. The Settings
sheet has a Notifications card on Android 13+ that explains why the permission
is needed. If the permission is missing, the card has an "Allow Notifications"
button. The button opens the system permission dialog. If the user denies it
(or the system no longer shows the dialog), the app opens the system
notification settings for Pianobar. New Robolectric tests
`settingsSheet_showsAllowNotificationsWhenPermissionIsMissing` and
`settingsSheet_showsNotificationsOnWhenPermissionIsGranted` in
`ComponentsCoverageTest` pass. I did not test on a device.

---

## R8: English only, and most text is hard-coded

**Priority:** Low
**Status:** done
**Evidence:** `res/values/strings.xml` has only English widget and notification
strings. Many Compose labels and `contentDescription` values are string
literals in `app/src/main/java/.../ui/`.

**Why it matters:** The app cannot be translated. Per-app language support does
not exist.

**Suggested fix:** Move user-facing strings to `strings.xml`. Add
`locales_config.xml` only if translations are added.

**Watch out:** Keep the existing English text the same. UI tests may match it.

**Verification:** Move one screen's strings, run the unit tests, and confirm
the text is unchanged.

**Result:** Fixed in branch `refactor/login-strings-resource`. I moved the
`LoginDialog` strings to `res/values/strings.xml` with the same English text.
The other screens still have hard-coded text. New Robolectric test
`ComponentsCoverageTest.loginDialog_textComesFromStringResources` passes, and
the existing login dialog test still passes. I did not view the dialog on a
device.

---

## R9: No on-device tests for service, widget or car flow

**Priority:** Low
**Status:** open
**Evidence:** `app/src/androidTest/` only contains
`ExampleInstrumentedTest.kt`. The Android Auto test and service tests run on
the JVM with Robolectric.

**Why it matters:** The media notification, widget rendering and car browsing
depend on the Android system and can break on a real device. JVM tests do not
catch that.

**Suggested fix:** Add a small instrumented test for service start, station
browse, and one widget update. Keep it small so CI stays reliable.

**Verification:** Run the test on an emulator or device.

**Result:** _empty_

---

## R10: Service scope is not cancelled in `onDestroy`

**Priority:** Low
**Status:** done
**Evidence:** `PianobarPlaybackService.onCreate` creates `serviceScope`. The
service overrides `onDestroy` but does not call `serviceScope.cancel()`.

**Why it matters:** The collector and any pending jobs stay alive after the
service is destroyed. It is a small leak and not visible to the user.

**Suggested fix:** Call `serviceScope.cancel()` in `onDestroy`.

**Verification:** The existing unit tests still pass. No new crash appears in
the service tests.

**Result:** Fixed in branch `fix/cancel-service-scope-on-destroy`.
`onDestroy` now calls `serviceScope.cancel()`. New test
`PianobarPlaybackServiceTest.destroy_cancelsServiceScope` failed before the
fix and passes after it.

---

## Not gaps (likely intentional)

- No Chromecast support.
- No offline downloads.
- No equalizer.
- No Play Store data-safety listing (releases go through GitHub).
