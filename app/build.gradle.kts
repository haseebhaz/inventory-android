import java.util.Properties
import java.time.LocalDate

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// ---- Version: major.minor from version.txt, build number +1 on every APK build ----
val majorMinor = rootProject.file("version.txt").readText().trim().ifEmpty { "1.0" }
val buildFile = rootProject.file("build_number.txt")
var buildNo = buildFile.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() ?: 0
val ciRun = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()   // GitHub build: use the run number
if (ciRun != null) buildNo = ciRun
else if (gradle.startParameter.taskNames.any { it.contains("assemble", true) || it.contains("bundle", true) }) {
    buildNo += 1
    buildFile.writeText(buildNo.toString())
}
val appVersion = "$majorMinor.$buildNo"

// Optional own signing key (keystore.properties next to version.txt). Otherwise the debug key is used.
val ksFile = rootProject.file("keystore.properties")
val ks = Properties().apply { if (ksFile.exists()) ksFile.inputStream().use { load(it) } }

android {
    namespace = "com.haseeb.inventory"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.haseeb.inventory"
        minSdk = 26
        targetSdk = 35
        versionCode = buildNo.coerceAtLeast(1)
        versionName = appVersion
        buildConfigField("String", "BUILD_DATE", "\"${LocalDate.now()}\"")
    }

    signingConfigs {
        if (ksFile.exists()) {
            create("own") {
                storeFile = rootProject.file(ks.getProperty("storeFile"))
                storePassword = ks.getProperty("storePassword")
                keyAlias = ks.getProperty("keyAlias")
                keyPassword = ks.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (ksFile.exists()) signingConfigs.getByName("own") else signingConfigs.getByName("debug")
        }
    }
    applicationVariants.all {
        outputs.all {
            (this as com.android.build.gradle.internal.api.BaseVariantOutputImpl).outputFileName =
                "Inventory_v${appVersion}_${buildType.name}.apk"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Camera barcode scanner (Google code scanner - no camera permission needed)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
