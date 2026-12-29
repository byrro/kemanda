pluginManagement {
  repositories {
    google()
    mavenCentral()
    gradlePluginPortal()
  }
}

dependencyResolutionManagement {
  repositories {
    google()
    mavenCentral()
    // Tesseract4Android is only published on JitPack.
    maven { url = uri("https://jitpack.io") }
  }
}

rootProject.name = "kemanda-ocr"
