import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

// The signing key lives outside the source. Point LOCATIONR_SIGNING at its properties file.
val signing =
    System.getenv("LOCATIONR_SIGNING")?.let { path ->
      Properties().apply { file(path).inputStream().use(::load) } to file(path).parentFile
    }

android {
  namespace = "com.xqus.locationr"
  compileSdk = 37

  defaultConfig {
    applicationId = "com.xqus.locationr"
    minSdk = 30
    targetSdk = 36
    versionCode = 27
    versionName = "0.20.1"
    ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
  }

  signingConfigs {
    if (signing != null) {
      val (properties, directory) = signing
      create("release") {
        storeFile = directory.resolve(properties.getProperty("storeFile"))
        storePassword = properties.getProperty("storePassword")
        keyAlias = properties.getProperty("keyAlias")
        keyPassword = properties.getProperty("storePassword")
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
      signingConfig = signingConfigs.findByName("release")
    }
  }

  // An encrypted list that only Google can read. F-Droid does not accept it in the APK.
  dependenciesInfo { includeInApk = false }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

dependencies {
  implementation(project(":recorder"))
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.maplibre)
  implementation(libs.zxing)
  testImplementation(libs.junit)
}
