# Architecture

Coding conventions are in the [developer rules](DEVELOPER_RULES.md); building, testing and releasing in [CLAUDE.md](../CLAUDE.md).

## High-Level Architecture

NuKey Auto uses MVVM with a Repository pattern. A single `NukiRepository` instance owns all state and API logic. The phone goes through a Hilt `MainViewModel` (survives rotation); the Auto screen calls the repository directly. Both start lock actions through `LockActionRunner`, so an action outlives the screen it was tapped on. Both platforms observe the same `StateFlow<UiState>`, ensuring consistent state across phone and car displays.

```
┌──────────────────┐      ┌──────────────────┐
│ MainActivity     │      │ DoorControlScreen│
│ + ShapeMorphView │      │ (Android Auto)   │
└────────┬─────────┘      └───┬──────────┬───┘
         ▼                    │          │
┌──────────────────┐          │ refresh, │ open,
│ MainViewModel    │          │ cancel   │ lock
│ (@HiltViewModel) │          │          │
└───┬──────────┬───┘          │          │
    │ refresh, │ open, lock   │          │
    │ cancel   └──────────────┼────┬─────┘
    │                         │    ▼
    │                         │  ┌──────────────────┐
    │                         │  │ LockActionRunner │  app scope, keeps
    │                         │  │ (@Singleton)     │  LockActionService up
    │                         │  └────────┬─────────┘
    └──────────────┬──────────┴───────────┘
                   ▼
          ┌────────────────┐
          │ NukiRepository │  ← @Singleton, StateFlow<UiState>
          └────────┬───────┘
                   ▼
          ┌────────────────┐
          │ NukiApiService │  ← Retrofit → api.nuki.io (or DemoLock)
          └────────────────┘
```

## Package Structure

```
com.ddw.nukeyauto/
├── NukiApp.kt                          Application class, theme init, dynamic colors
├── MainActivity.kt                     Mobile UI entry point, state display, ShapeMorphView
├── SettingsActivity.kt                 Credentials, demo mode, appearance, behavior, billing settings
├── action/
│   ├── LockActionRunner.kt             Runs lock actions in app scope, for phone and car
│   └── LockActionService.kt            Foreground service (shortService) + wakelock + notification
├── di/
│   ├── AppModule.kt                    Hilt module: EncryptedSharedPreferences + Retrofit client
│   ├── InMemoryPrefs.kt                Memory-only SharedPreferences fallback
│   └── SendOnceInterceptor.kt          Sends an action at most once, tells if it can have arrived
├── data/
│   ├── PrefKeys.kt                     Preference key constants + safe* readers
│   ├── model/
│   │   ├── ApiModels.kt                SmartLockResponse, LockState, DoorState, doorStateFrom(), ActionRequest
│   │   ├── UiState.kt                  UiState data class (incl. isUnsettled, lockedButDoorOpen)
│   │   └── NukiError.kt                Sealed error class with toLocalizedString()
│   ├── api/
│   │   └── NukiApiService.kt           Retrofit interface (GET /smartlock/{id}, POST action)
│   ├── demo/
│   │   └── DemoLock.kt                 Simulated lock + door sensor (NukiApiService) for demo mode
│   └── repo/
│       └── NukiRepository.kt           Singleton, StateFlow<UiState>, API calls, polling logic
├── ui/
│   ├── ShapeMorphView.kt               Custom FrameLayout, M3 shape morphing, stroke progress
│   ├── ExpressiveCardAnimator.kt       Shape transitions, emphasis animations, ambient cycling
│   ├── auto/
│   │   ├── DoorControlService.kt       CarAppService entry point for Android Auto
│   │   └── DoorControlScreen.kt        PaneTemplate, status row and door row
│   └── MainViewModel.kt                @HiltViewModel for MainActivity, delegates to NukiRepository
└── billing/
    └── BillingHelper.kt                Google Play Billing, consumable donations
```

## State Management

### UiState

`NukiRepository` exposes a `StateFlow<UiState>` containing:

| Field | Type | Description |
|---|---|---|
| `lockState` | `LockState` (enum) | Current lock state (locked, unlocked, unlatched, etc.) |
| `battery` | `Int?` | Lock battery charge in percent; null when the lock only reports critical/OK |
| `batteryCritical` | `Boolean` | Lock battery critical flag |
| `isLoading` | `Boolean` | Whether an API call or action is in progress |
| `error` | `NukiError?` | Current error, if any |
| `countdownSeconds` | `Int` | Remaining seconds in open delay countdown; above 0 for as long as the action can still be cancelled |
| `waitingForConnection` | `Boolean` | The countdown is over, but the phone has no connection yet to send the action |
| `doorState` | `DoorState` | Door sensor state: `None` (no sensor), `Closed`, `Open`, `Unknown` |
| `doorSensorBatteryCritical` | `Boolean` | Door sensor battery critical flag |
| `lockStatusRes` | `Int` (derived) | Status text; an unlatched lock reads "Unlocked" when the door has its own line |
| `batteryLow` | `Boolean` (derived) | Lock battery critical or below 20% |
| `isUnsettled` | `Boolean` (derived) | Will change by itself soon: door open, lock moving or unlatched |
| `lockedButDoorOpen` | `Boolean` (derived) | Locked while the door sensor reports the door open |

### Flow of State Changes

1. User taps the Open door / Lock door button
2. `LockActionRunner.start()` launches `NukiRepository.performLockAction()` in its own scope
3. Repository sets `isLoading = true`, emits new UiState
4. Repository sends API request via Retrofit (after the open delay, if set)
5. On success: starts polling sequence (see below)
6. On failure: sets error in UiState, clears loading
7. UI layer reacts to StateFlow emissions automatically

Only one action runs at a time: `performLockAction` holds a `Mutex` (`tryLock`) from either surface, and a second call while it is held is ignored. A plain refresh never ends the loading state of a running action or countdown.

### Lock Actions in the Background

The open delay exists to walk from the car to the door, so an action must finish after the car disconnects or the phone screen goes off.

- `LockActionRunner` (`@Singleton`) runs the action in an app-wide scope, not in the Screen's or ViewModel's scope
- It starts `LockActionService`, a foreground service of type `shortService` with a partial wakelock (3 minute safety timeout), which keeps the app awake until the action is done. The service holds no logic: if Android refuses to start it, the action still runs, only without that guarantee
- Never restarted by itself (`START_NOT_STICKY`): a restarted service must not open the door again
- Cancel during the countdown works in the car, in the phone app and in the notification; all three call `cancelOpen()`
- `POST_NOTIFICATIONS` is in the manifest but the app never asks for it, on purpose: the service works without it. On Android 13+ only people who allow notifications in Android's settings see the countdown and its Cancel button there

### Sending an Action

- The door never opens more than 30 seconds after the countdown should have ended. A countdown that Android paused (phone asleep, app frozen) and that wakes up later ends in `ActionExpired`, with nothing sent. `ActionRequest.maySend` is asked again right before the request is written, because connecting alone can take long
- The request is sent again only when it certainly never arrived (`ConnectException`): every 2 seconds, within those 30 seconds. Leaving the car, the phone is often still switching from the car's Wi-Fi to mobile data. Meanwhile `waitingForConnection` is set and Cancel stays on screen; it disappears the moment the request leaves the phone
- `SendOnceInterceptor` keeps OkHttp from silently resending an action after a dropped connection (that could unlatch the door twice), turns every failure before the request was sent into a `ConnectException`, and drops idle connections first: one from before the car was left can be dead
- A timeout, dropped connection or HTTP 5xx after sending refetches once and ends in `ActionNotConfirmed`: the door may have moved, so never a plain failure. No connection at all within the 30 seconds ends in `ActionExpired`
- Both warnings stay until the lock state changes, a new action starts or the user refreshes. Just opening the app does not clear them: often nobody is looking when the door does not open

### Polling After Action

After sending a lock or unlatch action:

1. Show Locking / Opening as soon as the request is accepted
2. Wait 3.5 seconds, then fetch. The lock needs that time to move; asking right away returns the old state
3. While the lock has not reported the expected result, poll `GET /smartlock/{id}` every 2 seconds, maximum 5 polls: about 13.5 seconds in all, plus response times
   - Expected result: `Locked` for lock; `Unlatched` or `Unlocked` for open (the lock settles on Unlocked after an unlatch)
   - Polling also stops on an error or on a new fault (`MotorBlocked`, `Uncalibrated`). The same fault as before the action can be the cloud's old answer, so it does not count
4. If the expected result is not reached (and no config error or new fault), set `NukiError.ActionNotConfirmed`; a leftover transition state becomes `Unknown`
5. If the action's scope is cancelled after sending, the action is also marked unconfirmed

### Lock Generation

`onLockChanged()` runs when demo mode is switched or other credentials are saved (outside demo mode). It raises `lockGeneration`, cancels a running countdown, clears the [rate limit](API_REFERENCE.md#rate-limiting) pause and resets `UiState`. Work that started under an older generation no longer writes its result, so a late answer never shows up as the state of the other lock.

### Watching an Unsettled Lock

While `UiState.isUnsettled` (door open, lock moving or unlatched), a visible screen runs `watchUnsettled()`: a quiet refetch every 5 seconds, at most 24 times (2 minutes), skipped while an action is running. This turns "Close the door to lock" into a Lock button once the door closes, and follows a lock operated by key, keypad or the Nuki app. A quiet refetch shows no loading state and keeps a known error until the answer is in.

### Open Delay

When `OPEN_DELAY_SECONDS > 0` and the user requests unlatch:

1. Start countdown from configured seconds
2. Emit `countdownSeconds` in UiState each second
3. UI shows countdown animation (cookie7 shape)
4. When countdown reaches 0, send the actual unlatch API call; the countdown itself makes no API calls
5. User can cancel during countdown (the primary button turns into Cancel). `cancelOpen()` clears the countdown at once; the buttons stay blocked for at least 1 more second, so a second tap cannot hit "Open door"

## Data Models

### LockState Enum

Mapped in `NukiRepository.fetchState()` from the Nuki state code. `serverState` 4 (Nuki cannot reach the lock) always gives `Undefined`, because the state code is then only the last known one:

| Code | Name | Description |
|---|---|---|
| 0 | Uncalibrated | Lock needs calibration |
| 1 | Locked | Door is locked |
| 2 | Unlocking | Lock is transitioning to unlocked |
| 3 | Unlocked | Door is unlocked |
| 4 | Locking | Lock is transitioning to locked |
| 5 | Unlatched | Door is unlatched (opened) |
| 6 | Unlocked | Lock 'n' Go; leaves the lock unlocked |
| 7 | Unlatching | Lock is transitioning to unlatched |
| 253 | BootRun | Lock is booting |
| 254 | MotorBlocked | Lock motor is physically blocked |
| 255 | Undefined | Lock offline / unavailable; also used for `serverState` 4 |
| other | Unknown | Unrecognized code (also the initial state); raises `UnknownLockState` |

`isTransition` (Locking, Unlocking, Unlatching, BootRun) offers no action; `isFault` (MotorBlocked, Uncalibrated, Undefined, Unknown) is drawn in the error color (phone) or yellow (car). The shape per state is in the [UI guidelines](UI_GUIDELINES.md#shapemorphview-custom-component).

### DoorState

`doorStateFrom()` in `ApiModels.kt` maps the Nuki Door Sensor `doorState`: 2 = `Closed`, 3 = `Open`, 4/5/16/255 = `Unknown` (sensor present but unsure), anything else (missing, 0, 1, 240) = `None`. `None` hides everything door-related, so no setting is needed for people without a sensor; `Unknown` shows no door state either. When the door is `Open`, the Open and Lock actions are hidden (both screens show "Close the door to lock"), and `Locked` + `Open` is shown as a warning (`lockedButDoorOpen`).

### SmartLockResponse

Returned by `GET /smartlock/{id}`. Only the [fields the app reads](API_REFERENCE.md#get-smartlockid) are modeled.

### ActionRequest

Sent to `POST /smartlock/{id}/action`. `action` is 2 (lock) or 3 (unlatch, physically opens the door), never 1 (unlock). `maySend` is not part of the JSON, see [Sending an Action](#sending-an-action).

### NukiError (sealed class)

Error types with `toLocalizedString()` for user-facing messages (`data/model/NukiError.kt`):
- `NoCredentials`
- `InvalidSmartLockId`
- `UnknownLockState(stateCode)`
- `ConnectionFailed` (an `IOException` on a fetch: no internet, DNS failure, timeout)
- `HttpError(code)` (the [message per code](API_REFERENCE.md#http-error-codes) is in the API reference)
- `ApiException` (fallback for anything else)
- `ActionNotConfirmed` (an action may or may not have reached the lock, or its result was not seen)
- `ActionExpired` (the countdown was paused for too long, or there was no connection within 30 seconds; nothing was sent)

`isConfigError()` is true for `NoCredentials`, `InvalidSmartLockId` and HTTP 401/403/404. A failed fetch with a config error resets the lock state to `Unknown` (and clears battery and door data), so both screens route to the "fix your settings" flow. The car offers no button then, only the text to fix it on the phone when it is safe.

## Demo Mode

`PrefKeys.DEMO_MODE` switches `NukiRepository` from the real `NukiApiService` to `DemoLock` (`data/demo/DemoLock.kt`), a simulated lock with a door sensor that never touches the network. It steps through the same states as a real lock, one per poll, and the door stands open for a few refreshes after an open. Stored credentials are untouched. `setDemoMode()` starts a new lock generation (see above), so real and demo state never mix. Offered from the welcome screen ("Try the demo") and the settings switch.

## Authentication

- User enters Nuki API token and Smart Lock ID in SettingsActivity
- Credentials stored in EncryptedSharedPreferences (AES256-SIV keys, AES256-GCM values): simple, secure and enough for a token and an ID. Reads go through the `safe*` helpers in `PrefKeys.kt`, except in the repository's credential check and the interceptor, which handle a broken keystore themselves
- Token injected into every request as `Authorization: Bearer {token}` header via an OkHttp interceptor in `AppModule.kt`
- No OAuth flow, refresh token or expiration handling: the user gets the token from the [Nuki Web dashboard](https://web.nuki.io) and enters a new one in Settings when it stops working

## Dependency Injection (Hilt)

`AppModule.kt` provides:

1. **EncryptedSharedPreferences** instance (`@Singleton`). If creation fails it retries once, then wipes the file and key and recreates it; if that fails too it falls back to `InMemoryPrefs` (memory-only, so the app never crashes on launch; the user re-enters credentials)
2. **NukiApiService** (`@Singleton`): Retrofit on `https://api.nuki.io/` with an OkHttp client that adds the token and sends actions through `SendOnceInterceptor`; body logging with the Authorization header redacted in debug builds only

The phone `MainViewModel` uses `@HiltViewModel`. `DoorControlService` is an `@AndroidEntryPoint`; it injects the repository and `LockActionRunner` and hands them to `DoorControlScreen`. Refreshes run in the Screen's `lifecycleScope` (cancelled when the car session ends), lock actions in `LockActionRunner`. `LockActionService` is an `@AndroidEntryPoint` too.

## Navigation

### Mobile

- `MainActivity` - main lock control screen
- `SettingsActivity` - settings and preferences

Navigation between them uses standard `startActivity()`. There is no Navigation Component or nav graph; the app has only two screens.

### Android Auto

- `DoorControlService` extends `CarAppService`, returns `DoorControlScreen`
- `DoorControlScreen` is the only screen; it uses `PaneTemplate`
- It refreshes on every `onStart` (the lock can be operated elsewhere while the car session lives on) and watches an unsettled lock via `watchUnsettled()` while visible
- Row titles never change: each new title counts as a template step, and the host closes the app after five. All changing text (battery percentage, countdown) goes in the row text. For the same reason the loading pane never comes back once rows were shown
- Read strings through `texts`, not `carContext`: Android Auto passes on the phone's language, and the language chosen in the app comes first. The notification does the same with `ContextCompat.getContextForLanguage()`
- What the rows, buttons, icons and colors may look like: [Android Auto constraints](UI_GUIDELINES.md#android-auto-constraints). Read them before you change the screen
- No multi-screen navigation on Auto

## Local Storage (Preferences)

All preferences use EncryptedSharedPreferences. Key constants are in `PrefKeys.kt`:

| Key | Type | Default | Description |
|---|---|---|---|
| `NUKI_TOKEN` | String | "" | Nuki API Bearer token |
| `NUKI_ID` | String | "" | Smart Lock ID |
| `CONFIRM_ACTION` | Boolean | true | Show confirmation before actions |
| `OPEN_DELAY_SECONDS` | Int | 0 | Countdown before unlatch (0-30) |
| `THEME` | String | "system" | Theme mode: system/light/dark |
| `DYNAMIC_COLORS` | Boolean | false | Enable Material You colors (`DYNAMIC_COLORS_DEFAULT`) |
| `DONATION_COUNT` | Int | 0 | Total donation count; supporter = count > 0 |
| `DEMO_MODE` | Boolean | false | Use the simulated lock instead of the Nuki API |

## Error Handling

1. Exceptions are caught in `NukiRepository` and mapped to the `NukiError` sealed class (`IOException` to `ConnectionFailed`, `HttpException` to `HttpError`, rest to `ApiException`; for a sent action see Sending an Action)
2. `NukiError.toLocalizedString()` returns user-facing strings (supports EN and NL)
3. Errors are set in `UiState.error` and observed by UI
4. Mobile UI shows the burst shape with shake when no lock state is known, otherwise the message bar with Retry
5. Android Auto shows error text in the status row, plus a CarToast when a lock state is known
6. The next fetch or a new action clears an error; a quiet refetch only once its answer is in. `ActionNotConfirmed` and `ActionExpired` stay longer, see Sending an Action
7. Config errors (401/403/404, missing or invalid credentials) lead to "Open settings" on the phone and to "Fix this on your phone when it is safe to do so." in the car; other errors lead to Retry
