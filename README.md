# SplitDrawer (分屏抽屉)

Rootless Android multi-task **VirtualDisplay** split-screen drawer, background keep-alive cabin, and third-party overlay manager powered by **Shizuku**.

Designed for Android 12–16 (API 31–36), including customized OEM ROMs (e.g. Honor MagicOS).

## Key Features

1. **Multi-Task VirtualDisplay Engine (No Root Required)**
   - Runs a privileged Shizuku `UserService` (`shell` UID 2000) using Android 12–16 compatible `VirtualDisplayConfig` / `DisplayManager` reflection with a 4-tier flag fallback ladder.
   - Bypasses single-window / non-resizable restrictions by launching apps into independent virtual displays and enabling global force-resizable flags.
2. **Unified Side Split Drawer & 3-State Windowing**
   - Translucent draggable edge trigger handle (left/right side, opacity, vertical position).
   - Slide-out drawer panel showing live `TextureView` preview cards of all active virtual displays.
   - Seamless switching between:
     - **Expanded Control**: large interactive floating modal with direct touch routing, Back key, and quick CJK/ASCII text input bar.
     - **Mini Floating Window**: compact draggable & resizable floating window.
     - **Hidden Background Keep-Alive**: tucks the app off-screen so your primary screen is 100% unobstructed while hot-swapping the `VirtualDisplay` onto an `ImageReader`-backed offscreen sink (prevents BufferQueue stalls and keeps videos/tasks running).
3. **Anti-Freeze Keep-Alive Engine & OLED Black Veil**
   - Per-app silent heartbeat scheduler using targeted `displayId` input injection (`InputManagerGlobal.injectInputEvent` + `MotionEvent.setDisplayId`) — never steals focus from your main screen.
   - Visual tap-point picker directly on the floating window + safe pixel jitter + `am set-standby-bucket <pkg> active`.
   - Built-in **OLED Pure-Black Keep-Alive Veil** (`FLAG_KEEP_SCREEN_ON` + minimal brightness + double-tap unlock).
4. **Third-Party Overlay "Quiet Mode" Master Switch**
   - Scans installed apps requesting `SYSTEM_ALERT_WINDOW` and toggles `appops set <pkg> SYSTEM_ALERT_WINDOW ignore/allow` via Shizuku.
   - Tracks only the exact packages suppressed by Quiet Mode so exiting Quiet Mode never grants unexpected permissions.
5. **Built-in P1–P6 Device Compatibility Probe**
   - One-tap diagnostic suite verifying VirtualDisplay creation, app launching & frame rendering, targeted `displayId` input injection, offscreen surface hot-swapping, global resizable flags, concurrent dual virtual displays, and AppOps access.

## Requirements

- Android 12+ (API 31+, compiled & targeted for Android 16 / API 36).
- [Shizuku](https://shizuku.rikka.app/) installed and running (via Wireless Debugging or USB ADB; no root required).
- Overlay permission (`Display over other apps`).

## Building from Source

```bash
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
