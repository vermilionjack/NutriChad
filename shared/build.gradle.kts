plugins {
    kotlin("multiplatform") version "2.1.20"
    kotlin("plugin.serialization") version "2.1.20"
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
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        // Re-run the existing JVM-only diary, goals and sync tests without an Android SDK.
        jvmTest {
            kotlin.srcDir("../app/src/main/java")
            kotlin.srcDir("../app/src/test/java")
            kotlin.include("**/Diary.kt", "**/PortionUnits.kt", "**/Transfer.kt", "**/Sync.kt",
                "**/DiaryTest.kt", "**/GoalTest.kt", "**/SyncTest.kt", "**/ManualDiaryTest.kt")
            dependencies { implementation("junit:junit:4.13.2") }
        }
    }
}
