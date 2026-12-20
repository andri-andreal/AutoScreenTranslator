# AutoScreenTranslator

An Android app that automatically translates **all visible text on the screen in real time** and overlays the translation on top of the original text. Built with **Kotlin Multiplatform (KMP)** — Android first — and **on-device ML Kit** (OCR + offline translation, no API key required).

> **Status: MVP 0.1.0** — the project builds successfully, all 23 core-logic unit tests pass, and it has been verified on an Android 17 emulator (API 37, x86_64): full-screen capture, OCR, en→id translation, stable overlay rendering, and the floating quick-settings bubble.

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/main-screen.png" width="250" alt="Main screen with floating bubble"><br><sub>Main screen + floating bubble</sub></td>
    <td align="center"><img src="docs/screenshots/quick-panel.png" width="250" alt="Quick settings panel"><br><sub>Quick settings panel</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/live-translation.png" width="250" alt="Live translation overlay (target: English)"><br><sub>Live overlay translation (target: English)</sub></td>
    <td align="center"><img src="docs/screenshots/bubble-dragged.png" width="250" alt="Bubble snapped to the left edge"><br><sub>Bubble dragged and snapped to the left edge</sub></td>
  </tr>
</table>

Captured on an Android 17 emulator (1080×2400, 420 dpi). The app UI itself is in Indonesian; the target language defaults to Indonesian.

## Features

- Full-screen capture via `MediaProjection` + `VirtualDisplay` + `ImageReader`. On Android 14+ the app explicitly requests **entire screen** mode (`MediaProjectionConfig.createConfigForDefaultDisplay()`); on Android 16/17 the default intent shows a "Choose app to share" picker (single-app capture), so full-display mode must be requested explicitly.
- On-device OCR with ML Kit Text Recognition v2 (bundled Latin model; covers Indonesian/English and other Latin-script text).
- On-device translation with ML Kit Translation (50+ languages) + automatic language detection via ML Kit Language ID.
- `TYPE_APPLICATION_OVERLAY` overlay that draws translation boxes at the original text bounding boxes; text size auto-fits the box.
- Throttled automatic loop (default 700 ms), LRU translation cache, and frame signatures so static frames are not re-processed.
- Anti feedback-loop & anti-flicker: the overlay itself is captured by MediaProjection, so before OCR the overlay box areas are masked (filled black) on the bitmap. The overlay is only recomputed when content outside the overlay boxes changes (or on a 3.5 s safety refresh): the overlay window is detached for one frame to grab a clean frame and re-attached immediately, and if the content is unchanged the overlay is not redrawn. The result is a stable overlay that does not blink on and off.
- Foreground service of type `mediaProjection` with a status notification + "Hentikan" (Stop) action.
- **Floating quick-settings bubble**: while the service is running, a draggable `文A` bubble floats on screen and snaps to the left/right edge; its position is stored in SharedPreferences (`auto_screen_translator_bubble`) so it reappears in the same place on the next session. Tapping the bubble opens a compact panel with:
  - service status + detected language,
  - target language picker (list of 57 languages),
  - overlay text size (60%–160%, 10% steps) and scan interval (300–2000 ms, 100 ms steps) via −/+ buttons,
  - "Buka Aplikasi" (Open app) and "Hentikan" (Stop) buttons.
  Changes are saved immediately to SharedPreferences, applied to the running service, and the app's settings screen updates live via the `TranslatorRuntime.settingsRevision` StateFlow. The panel closes automatically on a tap outside the panel (through a transparent scrim), on a tap of the bubble, or after 15 seconds without touch. Bubble and panel areas are masked out from OCR so they are never translated.
- Jetpack Compose UI: service status, source language (auto/manual) & target language (default Indonesian) pickers, sliders for scan interval and overlay text size, permission checklist.

## Project structure

```
AutoScreenTranslator/
├─ docs/screenshots/             # README screenshots (emulator captures)
├─ shared/                       # KMP module (plugin com.android.kotlin.multiplatform.library + jvm)
│  └─ src/
│     ├─ commonMain/kotlin/com/anscreentranslator/core/
│     │  ├─ model/Models.kt              # RectPx, ScreenText, OverlayItem, FrameResult, SkipReason
│     │  ├─ lang/Languages.kt            # ML Kit language list, language-code normalization, display names
│     │  ├─ settings/AppSettings.kt      # settings model + validation (sanitized())
│     │  ├─ status/TranslatorStatus.kt   # runtime status (phase, message, detected language, block count)
│     │  ├─ translation/Contracts.kt     # TextTranslator & LanguageDetector interfaces
│     │  ├─ translation/TranslationCache.kt      # LRU cache (text, source, target)
│     │  ├─ translation/TranslationCoordinator.kt # one-frame orchestration: normalize → detect → translate → overlay items
│     │  └─ overlay/OverlayFilter.kt     # excludeCoveredByOverlay(): ignore OCR inside our own overlay areas
│     └─ commonTest/...                  # 23 unit tests (run with jvmTest)
├─ androidApp/                   # Android app (AGP 9, built-in Kotlin, Jetpack Compose)
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ kotlin/com/anscreentranslator/
│     │  ├─ MainActivity.kt              # overlay/notification permission flow → MediaProjection dialog → start service
│     │  ├─ TranslatorRuntime.kt         # shared StateFlow status + settingsRevision (service ↔ UI)
│     │  ├─ data/SettingsStore.kt        # SharedPreferences persistence
│     │  ├─ mlkit/TaskAwait.kt           # await() helper for Google Play Services Tasks
│     │  ├─ mlkit/MlKitOcrEngine.kt      # ML Kit OCR
│     │  ├─ mlkit/MlKitTranslationEngine.kt # translation + language detection + model download
│     │  ├─ overlay/OverlayController.kt # overlay window (not touchable / not focusable)
│     │  ├─ overlay/TranslationOverlayView.kt # draws boxes + text (StaticLayout auto-fit), reports drawn rects
│     │  ├─ quick/QuickPanelController.kt # floating bubble + quick-settings panel (plain Views)
│     │  ├─ service/ScreenTranslatorService.kt # foreground service: capture loop, OCR, translation, overlay
│     │  └─ ui/TranslatorScreen.kt, TranslatorTheme.kt
│     └─ res/...
├─ gradle/libs.versions.toml
├─ settings.gradle.kts, build.gradle.kts, gradle.properties
└─ gradlew, gradlew.bat
```

## Data flow

```
MediaProjection → VirtualDisplay → ImageReader (RGBA_8888, full display)
   → new frame arrives:
       overlay visible → mask overlay boxes in the bitmap → ML Kit OCR of visible content
                       → signature changed?  no  → stay idle (no redraw)
                                             yes → refreshWithCleanFrame()
       overlay empty   → frame is already clean → process directly
   → refreshWithCleanFrame():
         detach overlay window for one frame → grab a clean frame (timestamp > detach time)
         → re-attach overlay (previous items) → OCR the clean frame
         → signature equals the one currently shown? → done (no redraw)
         → TranslationCoordinator: detect language → skip if same as target
              → cache → ML Kit translate (downloads model on first use)
         → OverlayController.showAndUpdate(items) → TranslationOverlayView
   → safety refresh every 3.5 s to catch changes hidden under the overlay boxes
```

## Build & run

Prerequisites: Android SDK (platform 36, build-tools 36) and JDK 25 (Android Studio JBR; Gradle 9.1.0 supports Java 25). The toolchain uses **Gradle 9.1.0 + AGP 9.0.1 + Kotlin 2.4.21** (AGP 9 uses built-in Kotlin and the `com.android.kotlin.multiplatform.library` plugin for the KMP module).

```powershell
# from the project root (PowerShell)
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'

# core-logic unit tests (KMP commonTest, executed on the JVM)
.\gradlew.bat :shared:jvmTest

# build the debug APK
.\gradlew.bat :androidApp:assembleDebug
# output: androidApp\build\outputs\apk\debug\androidApp-debug.apk

# install on a device (USB debugging enabled)
adb install -r androidApp\build\outputs\apk\debug\androidApp-debug.apk
```

Alternatively, open the project folder in Android Studio and run the `androidApp` configuration.

## Usage

1. Open the app → grant the **"Display over other apps"** (overlay) permission and the **notification** permission (Android 13+).
2. Pick the source language (default *Deteksi otomatis* / auto-detect) and target language (default *Indonesia*). Adjust scan interval and overlay text size if needed.
3. Press **Mulai Terjemahkan Layar** (Start translating screen) → approve the Android screen-capture dialog.
4. Open any app or page with foreign-language text. Detected text is covered by a box containing its translation. You can use the floating `文A` bubble to change the target language, text size, or scan interval on the fly.
5. Stop from the button in the app, the **Hentikan** action in the notification, or the **Hentikan** button in the quick panel.

## Limitations & notes

- **Screen-capture consent** must be granted for every session (required on Android 14+); Android 14+ requires `FOREGROUND_SERVICE_MEDIA_PROJECTION` (already declared in the manifest).
- **FLAG_SECURE**: banking/DRM apps stay black and cannot be translated (platform protection).
- **Overlay opacity is capped by the system**: since Android 12, `SYSTEM_ALERT_WINDOW` windows that pass touches through (`FLAG_NOT_TOUCHABLE`) are forced to alpha ≤ 0.8 by the OS (`maximumObscuringOpacityForTouch`). The original text therefore remains faintly visible behind the translation boxes; this is a platform limitation, not an app bug. Because of this, apps that hide non-system overlays (e.g. the Android Settings home screen) show neither the translation overlay nor the bubble.
- **Android 14+**: the permission dialog asks to "Share entire screen"; on Android 16/17, without `MediaProjectionConfig.createConfigForDefaultDisplay()` the system shows an app picker (only one app is captured).
- **When content changes** (scroll / screen change) the overlay is recomputed: the window is detached briefly (~1 frame) to capture a clean frame, so a very short flicker may be visible while scrolling; once the screen is still, the overlay is not redrawn.
- **Language models** are downloaded once the first time a language pair is used (internet required; tens of MB). Without internet, the status reports a translation failure.
- **Screen rotation** after a session has started is not handled yet (the VirtualDisplay is created with the screen size at start time).
- **OCR/translation quality** follows on-device ML Kit: good for UI/short text, not necessarily perfect for long paragraphs.
- **Debug APK size ~117 MB** due to bundled ML Kit + native libraries for all ABIs; use a release build with an App Bundle/abiFilters to shrink it.
- **KMP**: cross-app capture + overlay is only possible on Android; iOS does not allow screen capture or overlaying other apps. Core logic in `shared/commonMain` can still be reused for other targets (e.g. desktop/JVM) in the future.

## Roadmap

- Verify and tune on physical devices (OCR accuracy, overlay positioning, performance/battery).
- Consider line/paragraph merging before translation for more natural output (currently per OCR line).
- Handle screen rotation and display size changes.
- Block/paragraph-based translation mode for more natural sentences.
- Optional cloud providers (Google/DeepL/LLM) alongside on-device ML Kit.
- Custom app icon, light/dark theme, settings export/import.
- Additional KMP targets (e.g. desktop JVM) and shared Compose Multiplatform UI.
