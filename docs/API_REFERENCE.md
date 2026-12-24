# API Reference

## Base Configuration

| Property | Value |
|---|---|
| Base URL | `https://api.nuki.io/` |
| Authentication | Bearer token in `Authorization` header |
| Content-Type | `application/json` |
| Client | Retrofit + OkHttp (versions in `gradle/libs.versions.toml`) |
| Timeouts | Connect 10 s, read and write 15 s |

## Authentication

All requests require a valid Nuki Web API token:

```
Authorization: Bearer <NUKI_TOKEN>
```

The token is obtained by the user from the Nuki Web dashboard (https://web.nuki.io). It is stored locally in EncryptedSharedPreferences and injected into every request via an OkHttp interceptor configured in `AppModule.kt`.

There is no OAuth flow, no refresh token, and no token expiration handling. If the token becomes invalid, the user must enter a new one in Settings.

## Endpoints

### GET /smartlock/{id}

Fetches the current state of a smart lock.

**Path parameters:**

| Parameter | Type | Description |
|---|---|---|
| `id` | Long | Smart Lock ID (stored as a string, `NUKI_ID` in preferences) |

**Response: `SmartLockResponse`**

The fields the app reads; the rest is skipped:

| Field | Type | Description |
|---|---|---|
| `serverState` | Int | 4 = Nuki cannot reach the lock; `state` is then only the last known one, so the app shows it as offline |
| `state.state` | Int | Lock state code (see Lock States table below) |
| `state.batteryCritical` | Boolean | Whether lock battery is critically low |
| `state.batteryCharge` | Int? | Lock battery percentage (0-100); missing on locks that only report `batteryCritical` |
| `state.doorState` | Int? | Nuki Door Sensor: 2 closed, 3 open, 4/5/16/255 unsure, anything else no sensor |
| `state.doorsensorBatteryCritical` | Boolean | Whether door sensor battery is critically low |

**Example request:**

```
GET https://api.nuki.io/smartlock/123456789
Authorization: Bearer abc123def456
```

**Example response (abbreviated):**

```json
{
  "smartlockId": 123456789,
  "name": "Front Door",
  "serverState": 0,
  "state": {
    "state": 1,
    "batteryCritical": false,
    "batteryCharge": 87,
    "doorState": 2,
    "doorsensorBatteryCritical": false
  }
}
```

---

### POST /smartlock/{id}/action

Sends an action command to the smart lock.

**Path parameters:**

| Parameter | Type | Description |
|---|---|---|
| `id` | Long | Smart Lock ID |

**Request body: `ActionRequest`**

| Field | Type | Description |
|---|---|---|
| `action` | Int | Action code (see Action Codes below) |

**Action codes:**

| Code | Action | Description |
|---|---|---|
| 2 | Lock | Lock the door |
| 3 | Unlatch | Unlatch (open) the door |

Note: the app never sends action 1 (unlock). Opening always uses action 3 (unlatch).

**Example request:**

```
POST https://api.nuki.io/smartlock/123456789/action
Authorization: Bearer abc123def456
Content-Type: application/json

{
  "action": 3
}
```

**Example response:**

```
HTTP 204 No Content
```

A successful action returns 204 with no body. The lock state change is confirmed by subsequent polling.

## Lock States

| Code | Name | Description | UI Shape |
|---|---|---|---|
| 0 | Uncalibrated | Lock needs calibration | Burst |
| 1 | Locked | Door is locked | Diamond |
| 2 | Unlocking | Transitioning to unlocked | Cookie6 |
| 3 | Unlocked | Door is unlocked | Cookie4 |
| 4 | Locking | Transitioning to locked | Cookie6 |
| 5 | Unlatched | Door is unlatched (opened) | Sunny |
| 6 | Unlocked | Lock 'n' Go; leaves the lock unlocked | Cookie4 |
| 7 | Unlatching | Transitioning to unlatched | Cookie6 |
| 253 | BootRun | Lock is booting | Cookie6 |
| 254 | MotorBlocked | Lock motor is physically jammed | Burst |
| 255 | Undefined | Lock offline; also used for `serverState` 4 | Burst |
| other | Unknown | Unrecognized code, raises `UnknownLockState` | Burst |

## Error Handling

### HTTP Error Codes

All HTTP errors become `NukiError.HttpError(code)`; the code picks the message.

| Code | User Message (EN) | Cause |
|---|---|---|
| 401, 403 | Invalid API token. Check your settings. | Bad token or insufficient scope |
| 404 | Smart Lock not found. Check your ID. | Wrong lock ID |
| 429 | Too many requests. Try again later. | API rate limit hit |
| 500-599 | Nuki server unavailable. Try again later. | Backend issue |
| other | Something went wrong. Try again. | |

A 5xx on an action is not a plain failure: Nuki may already have accepted it, so it ends in `ActionNotConfirmed`.

### Network Errors

Connectivity failures (no internet, DNS resolution failure, timeout) on a fetch become `ConnectionFailed`. For an action it depends on whether the request can have arrived:

- Certainly not (`ConnectException`, which covers every failure before the request was sent, such as a connect timeout): tried again every 2 seconds for at most 30 seconds, then `ConnectionFailed`
- Possibly (timeout, dropped connection): never sent again; one refetch, then `ActionNotConfirmed`

`SendOnceInterceptor` makes that distinction, stops OkHttp from resending an action on its own and sends every action over a fresh connection.

### Error Flow

1. Retrofit throws an exception
2. `NukiRepository` catches and maps to `NukiError` sealed class
3. Error is set in `UiState.error`
4. `NukiError.toLocalizedString()` provides user-facing message in EN or NL
5. UI displays the error (see [UI guidelines](UI_GUIDELINES.md#error-states))
6. Error clears on the next successful API call, or when a manual refresh or new action starts

## Polling Behavior

After sending an action (lock or unlatch), the app polls to confirm the state change:

```
Action sent
   │
   ▼
Wait 3.5 seconds (initial delay for hardware response)
   │
   ▼
Poll GET /smartlock/{id} ──► State matches expected? ──► Done, update UI
   │                                    │
   │                                    No
   │                                    │
   ▼                                    ▼
Wait 2 seconds                   Attempt < 5?
   │                                │        │
   │                               Yes       No
   │                                │        │
   └────────────────────────────────┘        ▼
                                         Stop polling,
                                         ActionNotConfirmed
```

**Polling parameters:**

| Parameter | Value |
|---|---|
| Initial delay | 3.5 seconds |
| Poll interval | 2 seconds |
| Max attempts | 5 |
| Total max wait | ~13.5 seconds, plus response times |

The initial 3.5-second delay exists because the Nuki lock hardware takes time to physically execute the action. Polling immediately after sending the command would return the old state. Polling also stops on an error or on a new fault (motor blocked, uncalibrated).

While the door is open or the lock moves, a visible screen also refreshes every 5 seconds, at most 24 times (`refreshWhileUnsettled()`).

## Rate Limiting

The Nuki Web API enforces rate limits. When hit (HTTP 429), the app:

1. Shows the "Too many requests" message
2. Does not fetch again until the `Retry-After` time is over (30 seconds if the header is missing); the last known state stays on screen
3. Does NOT automatically retry a lock action

To avoid rate limiting:
- Polling uses a conservative 2-second interval
- Only one lock action runs at a time, and the background refresh is skipped while it runs

## Open Delay (Pre-Action Countdown)

When `OPEN_DELAY_SECONDS > 0` and the user requests unlatch:

1. Countdown starts from configured value (1-30 seconds)
2. `countdownSeconds` is emitted in UiState each second
3. The API call is NOT sent until countdown reaches 0
4. User can cancel during the countdown, in the car, the phone app or the notification (if allowed)
5. After countdown completes, the normal action + polling flow begins

This is purely a client-side delay; the countdown itself makes no API calls. It continues after the car disconnects or the screen goes off, see [Architecture](ARCHITECTURE.md#lock-actions-in-the-background).
