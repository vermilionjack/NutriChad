plugins {
    kotlin("multiplatform") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
    kotlin("plugin.compose") version "2.5.0"
    id("org.jetbrains.compose") version "1.13.0"
}
kotlin {
    jvm()
    iosArm64 {
        binaries.framework { baseName = "NutriChadShared" }
    }
    iosSimulatorArm64 {
        binaries.framework { baseName = "NutriChadShared" }
    }
    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
        }
        iosMain {
            kotlin.srcDir("src/uiMain/kotlin")
            dependencies {
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)
                implementation("org.jetbrains.compose.ui:ui-backhandler:1.13.0")
                implementation(compose.components.resources)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
                implementation("com.ionspin.kotlin:bignum:0.3.10")
                implementation("androidx.sqlite:sqlite-bundled:2.6.2")
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        // Re-run the existing JVM-only diary, goals and sync tests without an Android SDK.
        jvmTest {
            kotlin.srcDir("../app/src/main/java")
            kotlin.srcDir("../app/src/test/java")
            kotlin.srcDir("src/uiMain/kotlin")
            kotlin.include("**/Diary.kt", "**/PortionUnits.kt", "**/Transfer.kt", "**/Sync.kt", "**/Offline.kt", "**/Threshold.kt", "**/Caffeine.kt", "**/Archive.kt", "**/JvmCoreCompat.kt",
                "**/DiaryTest.kt", "**/GoalTest.kt", "**/SyncTest.kt", "**/ManualDiaryTest.kt")
            dependencies { implementation("junit:junit:4.13.2") }
        }
    }
}
