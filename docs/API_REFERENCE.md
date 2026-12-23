# API Reference

The part of the Nuki Web API this app uses. How the app handles it (token storage, open delay, polling, retries) is in [Architecture](ARCHITECTURE.md).

## Base Configuration

| Property | Value |
|---|---|
| Base URL | `https://api.nuki.io/` |
| Authentication | `Authorization: Bearer <NUKI_TOKEN>`, see [Authentication](ARCHITECTURE.md#authentication) |
| Content-Type | `application/json` |
| Client | Retrofit + OkHttp (versions in `gradle/libs.versions.toml`) |
| Timeouts | Connect 10 s, read and write 15 s |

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
| `serverState` | Int | 4 = Nuki cannot reach the lock, see [lock states](ARCHITECTURE.md#lockstate-enum) |
| `state.state` | Int | Lock state code, see [lock states](ARCHITECTURE.md#lockstate-enum) |
| `state.batteryCritical` | Boolean | Whether lock battery is critically low |
| `state.batteryCharge` | Int? | Lock battery percentage (0-100); missing on locks that only report `batteryCritical` |
| `state.doorState` | Int? | Nuki Door Sensor code, see [door states](ARCHITECTURE.md#doorstate) |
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

A successful action returns 204 with no body. That only means Nuki accepted it; the app then [polls](ARCHITECTURE.md#polling-after-action) for the result.

## HTTP Error Codes

All HTTP errors become `NukiError.HttpError(code)`; the code picks the message.

| Code | User Message (EN) | Cause |
|---|---|---|
| 401, 403 | Invalid API token. Check your settings. | Bad token or insufficient scope |
| 404 | Smart Lock not found. Check your ID. | Wrong lock ID |
| 429 | Too many requests. Try again later. | API rate limit hit |
| 500-599 | Nuki server unavailable. Try again later. | Backend issue |
| other | Something went wrong. Try again. | |

A 5xx on an action and every network error are in [Sending an Action](ARCHITECTURE.md#sending-an-action) and [Error Handling](ARCHITECTURE.md#error-handling).

## Rate Limiting

The Nuki Web API enforces rate limits. When hit (HTTP 429), the app:

1. Shows the "Too many requests" message
2. Does not fetch again until the `Retry-After` time is over (30 seconds if the header is missing); the last known state stays on screen
3. Does NOT automatically retry a lock action

To avoid rate limiting:
- Polling uses a conservative 2-second interval
- Only one lock action runs at a time, and the background refresh is skipped while it runs
