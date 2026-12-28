import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

val signingBase = if (file("signing/release-signing.properties").isFile) projectDir else rootProject.projectDir
val releaseSigningPropertiesFile = signingBase.resolve("signing/release-signing.properties")
val releaseSigningProperties = Properties().apply {
    if (releaseSigningPropertiesFile.isFile) {
        releaseSigningPropertiesFile.inputStream().use(::load)
    }
}

val versionPropertiesFile = rootProject.file("version.properties")
check(versionPropertiesFile.isFile) { "Missing version.properties" }
val versionProperties = Properties().apply {
    versionPropertiesFile.inputStream().use(::load)
}
val myCodexVersionCode = versionProperties.getProperty("VERSION_CODE")
    ?.trim()
    ?.toIntOrNull()
    ?.takeIf { it > 0 }
    ?: error("VERSION_CODE must be a positive integer")
val myCodexVersionName = versionProperties.getProperty("VERSION_NAME")
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: error("VERSION_NAME must not be empty")
val myCodexUpdateManifestUrl =
    "https://api.gitcode.com/api/v5/repos/gcw_SpGZ48lW/mycodex-updates/releases/updates-android-stable/attach_files/android-stable.json/download"
// Release builds are stable-channel builds, so they must talk to the production cloud. Building a release against
// another origin needs -PmycodexAllowNonProductionApiOrigin=true; the manifest generator applies the same rule.
val productionCloudApiOrigin = "https://api.mycodex.zdyi.net"
val releaseCloudApiOrigin = providers.gradleProperty("mycodexApiOrigin").getOrElse(productionCloudApiOrigin)
val allowNonProductionCloudApiOrigin =
    providers.gradleProperty("mycodexAllowNonProductionApiOrigin").getOrElse("false").toBoolean()
val verifyReleaseCloudApiOrigin = tasks.register("verifyReleaseCloudApiOrigin") {
    group = "verification"
    description = "Fails release builds whose cloud API origin is not the production origin."
    val origin = releaseCloudApiOrigin
    val production = productionCloudApiOrigin
    val allowNonProduction = allowNonProductionCloudApiOrigin
    doLast {
        if (origin.trimEnd('/') != production && !allowNonProduction) {
            throw GradleException(
                "Release builds must use the production cloud origin $production, but mycodexApiOrigin is $origin. " +
                    "Pass -PmycodexAllowNonProductionApiOrigin=true only for a deliberate non-production release build.",
            )
        }
        if (origin.trimEnd('/') != production) {
            logger.warn("Building a release APK against the non-production cloud origin $origin.")
        }
    }
}
tasks.named { it == "preReleaseBuild" }.configureEach { dependsOn(verifyReleaseCloudApiOrigin) }

android {
    namespace = "com.mycodex.mobile"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.mycodex.mobile"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        minSdk = 26
        targetSdk = 36
        versionCode = myCodexVersionCode
        versionName = myCodexVersionName
        resValue("string", "update_manifest_url", myCodexUpdateManifestUrl)
    }

    signingConfigs {
        create("officialRelease") {
            storeFile = releaseSigningProperties.getProperty("storeFile")
                ?.takeIf(String::isNotBlank)
                ?.let(signingBase::resolve)
            storePassword = releaseSigningProperties.getProperty("storePassword")
            keyAlias = releaseSigningProperties.getProperty("keyAlias")
            keyPassword = releaseSigningProperties.getProperty("keyPassword")
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            resValue("string", "cloud_environment", "development")
            resValue("string", "cloud_api_origin", providers.gradleProperty("mycodexDevApiOrigin").getOrElse("http://127.0.0.1:2018"))
            // The .dev application ID cannot be replaced by the stable APK, so debug builds do not check for updates.
            resValue("string", "update_manifest_url", "")
        }
        release {
            resValue("string", "cloud_environment", "production")
            resValue("string", "cloud_api_origin", releaseCloudApiOrigin)
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("officialRelease")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      buildConfig = false
      resValues = true
      shaders = false
    }

    packaging {
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1}"
      }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.okhttp)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.org.json)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

}
