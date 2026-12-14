# Touch Recorder (Native Android — Kotlin + Jetpack Compose)

Native Android touch & gesture macro recorder built with Kotlin, Jetpack Compose, Material 3, Coroutines/Flow, and `AccessibilityService`.

## Features
- **3-Button Interface**: `Start Record`, `Finished Record`, `Start Replay`
- **Floating Overlay**: Appears on top of other apps when `Start Record` is pressed, displaying a draggable control bar with `Finished Record` and a live recorded gesture count
- **Exact Timing & Motion Capture**: Records exact `(x, y)` tap coordinates, multi-point swipe paths, gesture duration (`ms`), and wait delay (`ms`) between gestures
- **Self-App & Overlay Exclusion**: Clicks on `Start Record`, `Finished Record`, `Start Replay`, or anywhere on the floating overlay are never recorded
- **Exact 1:1 Replay**: Replays recorded waits, taps, long presses, and swipes via `AccessibilityService.dispatchGesture`

## Required Android Permissions
1. **Display over other apps** (`SYSTEM_ALERT_WINDOW`)
2. **Accessibility Service** (`TouchAccessibilityService` — `canPerformGestures="true"`)

## Automated APK Build
See `/.github/workflows/android.yml` for GitHub Actions CI (`testDebugUnitTest`, `lintDebug`, `assembleDebug`, and optional signed `assembleRelease`).
