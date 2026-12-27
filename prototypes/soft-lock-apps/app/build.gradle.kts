import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("com.android.application") version "9.4.1" }

android {
  namespace = "dev.kemanda.softlock"
  compileSdk = 37

  defaultConfig {
    applicationId = "dev.kemanda.softlock"
    minSdk = 29
    // Target the newest Android so its restrictions apply to the prototype.
    targetSdk = 37
    versionCode = 1
    versionName = "0.1"
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }
