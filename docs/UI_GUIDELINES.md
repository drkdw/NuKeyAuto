# UI Guidelines

## Design System

NuKey Auto uses Material 3 with its own brand palette: indigo `#3A4AB8` as seed (Material fidelity scheme, so `primaryContainer` is the exact brand color) and amber `#F2A93B` as tertiary, the headlight accent. New installs start in these brand colors; dynamic colors (Material You, Android 12+) are an opt-in switch in Settings.

## Color Palette

### Baseline (non-dynamic)

Seed color: `#3A4AB8` (brand indigo), generated with Google's material-color-utilities for light and dark. The palette is defined as `md_light_*` / `md_dark_*` colors in `res/values/colors.xml` and `res/values-night/colors.xml`, and `themes.xml` / `values-night/themes.xml` override the M3 color roles with them (primary, secondary, tertiary, error, background, surface and surface containers, outline, scrim). Views still never use those values directly; they reference the theme attributes.

### Dynamic Colors

Off by default (`DYNAMIC_COLORS_DEFAULT = false`). When enabled and running on Android 12+, the app uses `DynamicColors.applyToActivitiesIfAvailable()` in `NukiApp.kt`. The entire color scheme adapts to the user's wallpaper.

### Usage Rules

- Always reference M3 theme attributes (`?attr/colorPrimary`, `?attr/colorSurface`, etc.), never hardcoded hex values
- Change colors only in `colors.xml` and the theme overrides, never in a layout
- Error states use `?attr/colorError` and `?attr/colorErrorContainer`

## Typography

Standard Material 3 type scale. No custom fonts. Use M3 text appearance styles:

- Lock status: `TextAppearance.NuKeyAuto.Status` (HeadlineMedium at 31sp)
- Body: `?attr/textAppearanceBodyLarge`, summaries `?attr/textAppearanceBodyMedium`
- Section labels: `?attr/textAppearanceLabelLarge`

## Component Style

### Buttons

- Primary actions (open/lock): `MaterialButton` with M3 styling; `btnAction` is the primary, `btnSecondary` shows Lock door while Unlocked and "Try the demo" on the welcome screen
- Labels are sentence case: "Open door", "Lock door", "Open settings", "Get started", "Try the demo", "Retry", "Cancel"
- Door open (door sensor): Open and Lock are hidden; the message bar shows "Close the door to lock"
- During the open delay the primary button becomes "Cancel" in the error color
- Do NOT use custom button backgrounds; rely on M3 button styles (the only tint changes are primary vs. error)

### Cards and Containers

- Use `MaterialCardView` for grouped content (every settings section is a card)
- Follow M3 elevation and surface tint guidelines

### Message Bar

One bar at the bottom of the main screen (`messageBar`) for hints and errors, apart from the status and the actions: amber (tertiary container) for the open-door hint, red (error container) with Retry for an error while a lock state is known. An error wins over the hint.

### ShapeMorphView (Custom Component)

Central UI element on the mobile screen. A custom `FrameLayout` that renders animated M3 Expressive `RoundedPolygon` shapes, with the state icon (`ivIcon`) in the middle.

**Shape mapping by state:**

| Lock State | Shape | Emphasis Animation |
|---|---|---|
| Locked | Diamond | Settle |
| Unknown (no error) | Diamond | None |
| Unlocked | Cookie4 | Pulse |
| Unlatched | Sunny | Bounce |
| Locking/Unlocking/Unlatching/BootRun | Cookie6 | None, the loading indicator moves |
| Countdown | Cookie7 | None (stroke progress) |
| Unknown with an error / Motor Blocked / Uncalibrated / Offline | Burst | Shake |

**Stroke progress:** During the countdown the shape's stroke fills as a progress indicator. Motor blocked shows a full stroke in the error color.

**Ambient cycling:** Except during the countdown, while loading or moving, and when animations are switched off in Android, the shape starts at the state's own shape and then slowly morphs through diamond, cookie4, cookie6, sunny and burst, with a slight rotation. The welcome screen starts at a diamond with its own, faster cycle.

**Door open while locked:** a locked lock with an open door shows the warning icon in the error color and "Locked, but the door is open".

### ExpressiveCardAnimator

Manages the animation pipeline for ShapeMorphView:
- Shape transitions between states (morphing from one polygon to another)
- Emphasis animations (shake, bounce, settle, pulse) triggered on state entry
- Ambient cycling, except during the countdown, while loading or moving, and with system animations off

## Layout Structure

### Mobile (MainActivity)

```
CoordinatorLayout
  ├── AppBarLayout
  │    └── MaterialToolbar (title, refresh and settings actions)
  └── SwipeRefreshLayout
       └── NestedScrollView
            └── ConstraintLayout
                 ├── ShapeMorphView (center, main visual, icon or LoadingIndicator inside)
                 ├── Status text, countdown text, battery text, welcome text
                 ├── Button row (btnAction, btnSecondary)
                 └── Message bar (messageBar)
```

- Manual refresh: pull (`SwipeRefreshLayout`) or the refresh action in the toolbar, because a gesture alone is not accessible
- The shape shrinks from 280dp to 160dp before the screen starts to scroll (landscape, large font)
- `ConstraintLayout` for flat, performant layout
- Edge-to-edge: `enableEdgeToEdge()` is called; insets are handled via `ViewCompat.setOnApplyWindowInsetsListener`
- `fitsSystemWindows` is NOT used on any layout

### Welcome screen

Shown while no credentials are saved (`NoCredentials`). The shape is a diamond with the app's own car-and-key mark (the launcher monochrome artwork, scaled up and tinted with the primary color) instead of a lock icon. It shows the welcome title and message, a "Get started" button (opens settings) and a "Try the demo" button (starts demo mode).

### Settings (SettingsActivity)

A custom layout (`activity_settings.xml`), not a Preference screen: `AppBarLayout` + `MaterialToolbar` (with back arrow) above a `ScrollView`. Each section has a small primary-colored label above a `MaterialCardView`:
- Nuki Configuration: token and lock ID in `TextInputLayout`s, plus the demo mode row with a `MaterialSwitch`
- Appearance: theme and language in `TextInputLayout`s with an `AutoCompleteTextView` dropdown (`item_dropdown.xml`), dynamic colors `MaterialSwitch`
- Behavior: confirm actions `MaterialSwitch`, door open delay `Slider` (0-30 s) with a value label
- About: app name and icon, rate, feedback and share buttons
- Support the developer: supporter card (after a donation), donation buttons
- A "Save Settings" button and the app version at the bottom. Language and theme never rebuild the screen at the same time: Android drops one of the two

## Spacing and Dimensions

- Follow Material 3 spacing guidelines (multiples of 4dp)
- Standard padding: 16dp horizontal, 8dp between elements
- Touch targets: minimum 48dp x 48dp per Material accessibility guidelines

## Icons

### Style

All icons use **Material Symbols Rounded Outlined**, weight **200**, size **28dp** (`ic_cloud_off` is 24dp).

### Naming

Drawable files use `ic_` prefix: `ic_lock`, `ic_lock_open`, `ic_door_open`, etc. The icon per lock state is in `LockState.iconRes` (`ApiModels.kt`).

### Battery

The battery is shown as text, without an icon. Below 20% or critical it is said in words and colored: error color on the phone, yellow in the car.

## UX Principles

1. **Minimal interaction**: Lock/unlock should be achievable in one tap (two if confirmation is enabled)
2. **Immediate feedback**: "Locking…" / "Opening…" shows as soon as Nuki accepts the action, before the lock reports it
3. **Clear state communication**: Shape, color, and animation all communicate lock state redundantly
4. **Error transparency**: Errors show specific messages (not generic "something went wrong"), localized in EN/NL
5. **No surprises**: Confirmation dialogs are on by default; open delay provides a cancellation window
6. **Privacy-first**: No analytics, no tracking, no data collection beyond what the Nuki API requires

## Loading States

Follows the [M3 loading indicator guidelines](https://m3.material.io/components/loading-indicator/guidelines).

- Waiting for the first state or a moving lock: `LoadingIndicator` inside the shape, with the status text as its label. The shape holds still, and the buttons are disabled until the lock reports a result
- Refreshing a state that is already on screen: only the `SwipeRefreshLayout` spinner, never both at once. The M3 pull-to-refresh indicator exists for Compose only
- The countdown has its own ring around the shape, no loading indicator
- Android Auto: loading pane only while no lock state is known; during an action the rows stay and show "Opening…"

## Error States

- No lock state known: burst shape with shake, the error message as status text below the shape
- Lock state known (e.g. an unconfirmed action): the state stays, the error shows in the message bar with Retry. Android Auto shows it under the status, plus one CarToast
- The error stays until the next successful fetch, manual refresh or new action
- Config errors (bad token or ID) turn the primary button into "Open settings". Android Auto has no button then and says "Fix this on your phone when it is safe to do so."
- Specific error types (unauthorized, rate limited, no connection) get distinct messages

## Android Auto Constraints

Android Auto has strict UI limitations imposed by the host (car head unit):

### Layout

- Uses `PaneTemplate` with at most 2 rows of two text lines + 1 large pane image
- Row 1, "Smart lock": lock state and battery in one text ("Locked · 82%"); a second line only for an error or a low battery. A locked lock with an open door shows a yellow warning icon
- Row 2, "Door": only when the Nuki Door Sensor is sure (open or closed); shows "Close the door to lock" while open
- Row titles never change: each new title counts as a template step, and the host closes the app after five. That is why the battery and the countdown are in the row text
- Pane image: large icon representing current state
- Action buttons: limited to what PaneTemplate allows; Open door / Lock door, Retry, or only Cancel during the open delay. While the door is open, Open and Lock are hidden

### Color

- Tint icons with `CarColor.DEFAULT`, not `CarColor.PRIMARY`; faults and warnings use `CarColor.YELLOW`. PRIMARY used to render white but shows black on newer hosts; DEFAULT lets the host pick a readable color.
- Do NOT call `setBackgroundColor()` on Android Auto buttons; the host controls button styling.
- Icon tinting is controlled by the host; provide white icons and let the system handle contrast.

### Text

- Keep text short; head units may truncate long strings
- State descriptions should be 1-3 words maximum

### Interaction

- No swipe gestures, no custom touch handling
- Actions happen via button taps only; with confirmation on, the first tap turns the button into the question ("Open door?") and the second tap runs it
- Host may impose rate limiting on screen updates
- The screen refreshes every time it becomes visible, and has a refresh action in the header

## Form Patterns (Settings)

- Token and Lock ID: `TextInputLayout` + `TextInputEditText`, validated on save
- Theme and language: `TextInputLayout` (exposed dropdown) + `AutoCompleteTextView`
- Dynamic colors, confirm actions, demo mode: `MaterialSwitch`, each with a `contentDescription`
- Open delay: `Slider` (0-30 seconds); 0 reads "Off"
- Donation buttons: outlined `MaterialButton`s, one per product, triggering BillingHelper

## Theming

Three theme modes controlled by `THEME` preference:

| Value | Behavior |
|---|---|
| `system` | Follow device dark mode setting |
| `light` | Force light theme |
| `dark` | Force dark theme |

Applied via `AppCompatDelegate.setDefaultNightMode()` in `NukiApp.kt` at launch and in `SettingsActivity.kt` on save.

## Localization

- English (default): `values/strings.xml`
- Dutch: `values-nl/strings.xml`
- String resource naming: `category_name` pattern (e.g., `status_locked`, `btn_open_door`, `error_generic`)
- All user-facing text must be in string resources, never hardcoded
- Add both EN and NL translations when adding new strings
- The language chosen in the app also counts outside the activities: the car screen reads strings through `texts` in `DoorControlScreen`, the notification through `ContextCompat.getContextForLanguage()`
