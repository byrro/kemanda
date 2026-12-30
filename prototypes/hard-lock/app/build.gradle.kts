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

  // The QR build is signed with a key kept outside the repo (see build.sh).
  val qrKeystore = System.getenv("KEMANDA_QR_KEYSTORE")
  if (qrKeystore != null) signingConfigs.create("qr") {
    storeFile = file(qrKeystore)
    storePassword = System.getenv("KEMANDA_QR_KEYSTORE_PASSWORD")
    keyAlias = "qr"
    keyPassword = System.getenv("KEMANDA_QR_KEYSTORE_PASSWORD")
  }

  buildTypes {
    getByName("debug") {
      // Test-only builds can be removed from a computer with `adb shell dpm remove-active-admin`.
      manifestPlaceholders["testOnly"] = "true"
    }
    getByName("release") {
      // QR setup installs the app like a store would, which refuses test-only APKs. Without
      // test-only, the ways out are the in-app button, auto-undo and a recovery-mode wipe.
      manifestPlaceholders["testOnly"] = "false"
      isMinifyEnabled = false
      if (qrKeystore != null) signingConfig = signingConfigs.getByName("qr")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies { testImplementation("junit:junit:4.13.2") }
