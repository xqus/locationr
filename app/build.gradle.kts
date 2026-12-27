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
    versionCode = 16
    versionName = "0.13.0"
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

/** Puts the place lists that start on in the app. The rest are downloaded by those who want them. */
abstract class ShipLists : DefaultTask() {
  @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val lists: DirectoryProperty

  @get:OutputDirectory abstract val assets: DirectoryProperty

  @TaskAction
  fun ship() {
    val from = lists.get().asFile
    val to = assets.get().asFile
    to.deleteRecursively()
    from
        .walk()
        .filter { it.extension == "csv" && "# start: on" in it.useLines { lines -> lines.takeWhile { it.startsWith("#") }.toList() } }
        .forEach { it.copyTo(to.resolve("lists").resolve(it.relativeTo(from))) }
  }
}

val shipLists = tasks.register<ShipLists>("shipLists") { lists = rootProject.layout.projectDirectory.dir("lists") }

androidComponents {
  onVariants { it.sources.assets?.addGeneratedSourceDirectory(shipLists, ShipLists::assets) }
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
