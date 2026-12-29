import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("com.android.application") version "9.4.1" }

android {
  namespace = "dev.kemanda.ocr"
  compileSdk = 37

  defaultConfig {
    applicationId = "dev.kemanda.ocr"
    minSdk = 29
    targetSdk = 37
    versionCode = 1
    versionName = "0.1"
    // The emulator and the test phone only.
    ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
  }

  // Models are copied into assets by build.sh (they stay out of git).
  androidResources { noCompress += listOf("onnx", "traineddata") }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
  // ML Kit text recognition, Latin script, model bundled in the APK (no Play services download).
  implementation("com.google.mlkit:text-recognition:16.0.1")
  // Tesseract 5 (Apache 2.0), multi-threaded build.
  implementation("cz.adaptech.tesseract4android:tesseract4android-openmp:4.9.0")
  // ONNX Runtime (MIT) runs the PaddleOCR PP-OCRv5 models (Apache 2.0).
  implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
  // Gemini Nano through ML Kit GenAI (AICore).
  implementation("com.google.mlkit:genai-prompt:1.0.0")
}
