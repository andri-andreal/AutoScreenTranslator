import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
}

kotlin {
    // Android target (consumed by :androidApp) using the Android-KMP library plugin.
    androidLibrary {
        namespace = "com.anscreentranslator.shared"
        compileSdk = 36
        minSdk = 26
    }

    // JVM target so commonTest can run quickly on the host (jvmTest).
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.core)
        }
    }
}
