import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.hilt.android)
  alias(libs.plugins.ksp)
}

val localProps = Properties().apply {
  val f = rootProject.file("local.properties")
  if (f.isFile) {
    f.inputStream().use { load(it) }
  }
}

fun signingProp(propKey: String, envKey: String): String? =
  (findProperty(propKey) as String?)?.takeIf { it.isNotBlank() }
    ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }
    ?: localProps.getProperty(propKey)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingProp("aexdeck.signing.storeFile", "AEXDECK_KEYSTORE_PATH")
val releaseStorePassword = signingProp("aexdeck.signing.storePassword", "AEXDECK_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingProp("aexdeck.signing.keyAlias", "AEXDECK_KEY_ALIAS")
val releaseKeyPassword = signingProp("aexdeck.signing.keyPassword", "AEXDECK_KEY_PASSWORD")
val hasReleaseSigning = !releaseStoreFile.isNullOrBlank() &&
  !releaseStorePassword.isNullOrBlank() &&
  !releaseKeyAlias.isNullOrBlank() &&
  !releaseKeyPassword.isNullOrBlank()

val aexdeckVersionName = (findProperty("aexdeckVersionName") as String?)?.takeIf { it.isNotBlank() } ?: "2.0.1"
val aexdeckVersionCode = (findProperty("aexdeckVersionCode") as String?)?.toIntOrNull() ?: 20001

android {
  namespace = "com.aexdeck.client"
  compileSdk = 37

  defaultConfig {
    applicationId = "com.aexdeck.client"
    minSdk = 24
    targetSdk = 35
    versionCode = aexdeckVersionCode
    versionName = aexdeckVersionName
  }

  signingConfigs {
    if (hasReleaseSigning) {
      create("release") {
        storeFile = file(releaseStoreFile!!)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      if (hasReleaseSigning) {
        signingConfig = signingConfigs.getByName("release")
      }
      proguardFiles(
        getDefaultProguardFile("proguard-android-optimize.txt"),
        "proguard-rules.pro",
      )
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  lint {
    abortOnError = true
    warningsAsErrors = false
    checkReleaseBuilds = false
    disable += setOf(
      "GradleDependency",
      "NewerVersionAvailable",
      "AndroidGradlePluginVersion",
    )
  }

  dependenciesInfo {
    // Disables Google's encrypted dependency metadata block for F-Droid / IzzyOnDroid compliance.
    includeInApk = false
    includeInBundle = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
      excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
    }
  }
}

ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
  arg("room.incremental", "true")
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.lifecycle.process)
  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material3.window.size)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)
  implementation(libs.hilt.android)
  ksp(libs.hilt.compiler)
  implementation(libs.androidx.hilt.navigation.compose)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.collections.immutable)
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.okhttp)
  implementation(libs.lottie.compose)
  implementation(libs.coil.compose)
  implementation(libs.reorderable)
  implementation(libs.accompanist.permissions)
  implementation(libs.timber)
  implementation(libs.bouncycastle.prov)

  debugImplementation(libs.androidx.compose.ui.tooling)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.turbine)
  testImplementation(libs.mockk)
}
