# NutriChad iPhone port

NutriChad's existing Kotlin/Compose screens, navigation, theme palettes, translations, domain rules, database schema and synchronization/ZIP logic are reused rather than rewritten in SwiftUI. The iOS app is a small Swift entry point hosting the same Compose UI. Android retains its original compiler, application ID, Room database and platform services.

## Build and run

Requirements: Apple Silicon Mac, full Xcode with iOS SDK, JDK 17+ (the Gradle wrapper is included). The simulator runtime is optional. The shared iOS build uses Kotlin 2.5.0, Compose Multiplatform 1.13.0 and Gradle 8.14.3. iOS 17+. On a physical phone, configure your own signing team and unique bundle ID; no development credentials or profiles are included.

```sh
./shared/gradlew -p shared jvmTest
./shared/gradlew -p shared compileKotlinIosArm64 compileTestKotlinIosArm64
# Optional, on a host with simulator runtime:
./shared/gradlew -p shared iosSimulatorArm64Test
# Existing Android checks, Android SDK 35 required:
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Open `iosApp/NutriChad.xcodeproj` in Xcode and choose the NutriChad scheme. A generic unsigned device build needs no simulator:

```sh
xcodebuild -project iosApp/NutriChad.xcodeproj -scheme NutriChad \
  -configuration Debug -sdk iphoneos -destination 'generic/platform=iOS' \
  CODE_SIGNING_ALLOWED=NO build
```

## Feature map

| Original Android functionality | Shared iOS implementation |
| --- | --- |
| Home/day, calendar, meal schedule, diary edit, undo, portions, references, manual entry and catalog search | Original `App`, `Add`, `AmountPicker`, `Calendar`, `Screens`, `FoodSearch`, `Widgets` Compose code |
| Nutrition targets, workout-adjusted goals, charts, caffeine history, journal/storage | Original `Integrations`, `Reports`, `CaffeineIndicator`, `Diary`, `Threshold`, `PortionUnits`, `StoreCore` |
| Original Gruvbox/AMOLED themes, color/font roles, portrait, English/Russian strings, application icon | Original resources and Compose theme; native rendering/interaction may differ |
| SQLite local persistence and transaction/undo, local and remote nutrition fields | Same schema and Kotlin operations; Android Room / official AndroidX bundled native SQLite. The earlier prototype's verified JSON entries/goals migrate transactionally once. |
| Food photo/gallery, EAN/UPC scan, ZIP import/export and theme archive | Native iOS camera, document and photo picker adapters, actual archive validation and zlib transport |
| Export day report as text/JSON/PNG, clipboard/share | Original formatting and Skia renderer with original strip layout; native share sheet |
| Intervals.icu key, activity download and nutrition uploads/receipt conflict checks | Shared provider algorithms, HTTPS, native Keychain, foreground automatic update and iOS background refresh scheduling |
| Food API | Original HTTPS proxy contract and shared catalog parser; iOS direct access uses the documented FatSecret Platform OAuth client credential API rather than impersonating Android's app client. A valid authorized API account/tier or existing proxy is required. |

## Verification

The full Kotlin/Native source compile passed before the final device-link check, including the original Compose screens and platform adapters. 24/24 original JVM domain tests passed. Additional native parity tests cover decimal encoding/rounding, date/DST/text, cross-platform ZIP formats, and SQLite migration/undo. Native source compile is not equivalent to a signed application launch, camera/ZIP/share tests, real API authorization, Android SDK build, or visual/device acceptance. Background scheduling remains iOS-controlled. Physical-device verification and complete Android build must be recorded separately; do not treat the feature map as all-path acceptance.
