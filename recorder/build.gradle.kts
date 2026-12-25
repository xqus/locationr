plugins { alias(libs.plugins.android.library) }

android {
  namespace = "org.owntracks.android.recorder"
  compileSdk = 37
  defaultConfig { minSdk = 30 }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.service)
  api(libs.kotlinx.coroutines.android)
  testImplementation(libs.junit)
}
