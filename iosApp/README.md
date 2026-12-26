# iPhone port — minimal implementation branch

This experimental fork retains the existing Android app and takes its nutrition domain into a small Kotlin Multiplatform project. It does **not** replace the Android UI or change the Android ZIP format. The minimal iPhone view is SwiftUI: the Android Compose screens are closely coupled to Room, Android launchers, resources and other platform services, so copying or converting them wholesale would be a larger rewrite. The view delegates nutrition calculations and diary mutations to the Kotlin code shared with Android.

## Build and run

Requirements: Apple Silicon Mac, full Xcode with iOS SDK, JDK 17+ (the Gradle wrapper is included). The simulator runtime is optional; a generic device build and physical iPhone installation do not require it. The first Kotlin/Native build needs access to Gradle/Maven dependencies. The isolated shared build uses Kotlin 2.5.0 and Gradle 8.14.3 to support Xcode 27; the Android root keeps its original versions. iOS 17+ SDK target. On a physical phone, select your own development team in Signing & Capabilities; no credentials or signing profiles are included.

1. Clone this fork and check out `ios-minimal`.
2. Open `iosApp/NutriChad.xcodeproj` in Xcode. Select the NutriChad scheme and either a connected iPhone (with your own signing team) or a simulator; Run (Cmd+R). The first build script builds and embeds the Kotlin framework automatically.
3. For regression tests, from the checkout root:

   ```sh
   ./shared/gradlew -p shared jvmTest
   ./shared/gradlew -p shared compileKotlinIosArm64  # native iPhone source compile
   ./shared/gradlew -p shared iosSimulatorArm64Test  # optional, requires simulator runtime
   ./gradlew :app:testDebugUnitTest          # requires Android SDK 35
   ```

CLI device build without a simulator (unsigned, for a subsequent local development signature):

```sh
xcodebuild -project iosApp/NutriChad.xcodeproj -scheme NutriChad \
  -configuration Debug -sdk iphoneos -destination 'generic/platform=iOS' \
  CODE_SIGNING_ALLOWED=NO build
```

CLI build on a configured simulator host:

```sh
xcodebuild -project iosApp/NutriChad.xcodeproj -scheme NutriChad \
  -configuration Debug -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' \
  CODE_SIGNING_ALLOWED=NO build
```

## Implemented source scope

- Select a diary date; add, edit and delete manual nutrition entries (per 100 g/ml or per serving).
- Store local diary entries and goals between launches; admission and calculation use shared Kotlin domain types and the fixed six-decimal representation. Unknown nutrient fields remain unknown; a partially known sum is marked `*`.
- Show daily kcal and macronutrients against explicitly entered goal values. The native decimal adapter uses Foundation decimal arithmetic for the bounded manual portion path; no floating-point substitution is introduced.
- Android retains its existing Room database, screens, adapter integrations, sync and ZIP implementation. The moved model definitions have the same serialization fields; the JVM arithmetic stays BigDecimal.

This first port is deliberately manual/offline only. It does not yet expose the Android catalog, photos, barcode scanner, FatSecret, Intervals.icu sync or ZIP transfer, imported/complex portion links, workout-adjusted targets, caffeine, or complete Android UI parity. The local iOS JSON state is **not** an Android backup. Those paths should be adapted individually with supported APIs, not duplicated blindly.

## Verification status

The Gradle JVM suite passed 15/15, including 12 unchanged upstream diary/goal/sync tests, the shared model tests and a manual-diary add/edit/delete/goal/reload scenario. The Kotlin/Native `compileKotlinIosArm64` and `linkDebugFrameworkIosArm64` targets passed. The full SwiftUI iPhone device build succeeded with Xcode 27.1 (source revision `f32635d`), including the ARM64 executable and embedded Kotlin framework; the resulting local development build passed signature and entitlement verification. No simulator was required. The native decimal simulator test, physical-device launch and persistence, and full Android SDK build have **not** been verified. No personal provisioning profile or signed IPA is published here.

On an SDK-ready Mac, acceptance: run the above tests, build and launch, add a 150 g entry with 130 kcal/100 g (195 kcal), edit to 50 g (65 kcal), set a goal, reopen the app and confirm the same date and entry/goal, delete the entry, and verify another date remains empty.
