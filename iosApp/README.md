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

The complete Kotlin/Native iPhone ARM64 source and test compilation passed. The full Xcode 27.1 device build passed with the original Compose UI and 65 MiB native framework (source revision `053d758`), including the bundled themes and icon, and the local development signature verified. The 24 original JVM domain tests and four native core tests executed successfully (decimal encoding/rounding, date/DST/text, cross-platform ZIP formats, and SQLite migration/undo). Android source revision `45c347a` changes only an Android helper filename relative to the device source; its full [Android workflow](https://github.com/vermilionjack/NutriChad/actions/runs/52081579359) passed on retry, including unit tests, APK builds, lint, original instrumentation tests and staging launch. The first attempt encountered a transient Compose runtime NPE which did not reproduce on the exact-code rerun.

Physical iPhone installation and interactive verification of the full port, camera/ZIP/share actions and real API authorization remain separate acceptance checks. Native background scheduling is iOS-controlled. The feature map is not a claim that every external integration or visual detail has been device-tested. No signed IPA or personal provisioning is published in Git.
