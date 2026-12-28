import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("com.android.application") version "9.4.1" }

android {
  namespace = "dev.kemanda.lock"
  compileSdk = 37

  defaultConfig {
    applicationId = "dev.kemanda.lock"
    minSdk = 29
    // Target the newest Android so its rules for device owner apps apply to the prototype.
    targetSdk = 37
    versionCode = 1
    versionName = "0.1"
  }

  buildTypes {
    getByName("debug") {
      // Test-only builds can be removed from a computer with `adb shell dpm remove-active-admin`.
      manifestPlaceholders["testOnly"] = "true"
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }
