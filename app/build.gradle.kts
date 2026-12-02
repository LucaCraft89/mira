plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Version: `-PversionName=1.2.3` (the release workflow passes the tag). versionCode is derived so it always grows with
// the version unless given explicitly with `-PversionCode=`.
val appVersionName = ((findProperty("versionName") as String?) ?: "0.2.0") + ((findProperty("versionNameSuffix") as String?) ?: "")
val appVersionCode = (findProperty("versionCode") as String?)?.toIntOrNull() ?: run {
    val p = appVersionName.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 } + listOf(0, 0, 0)
    p[0] * 10_000 + p[1] * 100 + p[2]
}

// Release signing comes from the environment (GitHub secrets) or -Pmira.keystore*. Without it, release builds are
// simply unsigned (fine for local checks; the release workflow refuses to publish those).
val keystorePath: String? = System.getenv("MIRA_KEYSTORE") ?: (findProperty("mira.keystore") as String?)

android {
    namespace = "io.github.lucacraft89.mira"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "io.github.lucacraft89.mira"
        minSdk = 30
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        if (keystorePath != null && file(keystorePath).exists()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("MIRA_KEYSTORE_PASSWORD") ?: (findProperty("mira.keystorePassword") as String?)
                keyAlias = System.getenv("MIRA_KEY_ALIAS") ?: (findProperty("mira.keyAlias") as String?)
                keyPassword = System.getenv("MIRA_KEY_PASSWORD") ?: (findProperty("mira.keyPassword") as String?)
                enableV2Signing = true
                enableV3Signing = true // allows rotating the signing key later
            }
        }
    }

    // Do not embed Google's opaque dependency-metadata blob in the APK (reproducibility, and no tracker-looking data).
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildTypes {
        debug {
            // One key for every build: when the release key is available, test (CI) builds are signed with it too, so
            // any build installs over any other. Otherwise the standard debug key is kept (e.g. fork pull requests).
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources { localeFilters += listOf("en", "it") }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                // Screenshot rendering is opt-in (./gradlew :app:testDebugUnitTest -Pscreenshots): it is slow and writes files.
                test.systemProperty("mira.screenshots", if (findProperty("screenshots") != null) "true" else "")
                if (findProperty("screenshots") != null) test.systemProperty("roborazzi.test.record", "true")
                // Normal runs skip the screenshot renderers entirely (no Robolectric sandbox start-up, no files written).
                if (findProperty("screenshots") == null) test.exclude("**/screenshots/**")
                test.systemProperty("mira.screenshots.out", rootProject.layout.projectDirectory.dir("fastlane/metadata/android").asFile.absolutePath)
            }
        }
    }
}

dependencies {
    implementation(project(":core:scanner"))
    implementation(project(":core:parser"))
    implementation(project(":core:data"))
    implementation(project(":core:qrgen"))
    implementation(libs.zxing.cpp.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.camera.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.graphics.shapes)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    // Store screenshots: the real Compose screens rendered on the JVM (see StoreScreenshots).
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
