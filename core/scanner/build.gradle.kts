plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.lucacraft89.mira.core.scanner"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 30 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    api(libs.androidx.camera.core)
    api(libs.androidx.lifecycle.runtime)
    api(project(":core:parser"))
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.effects)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.zxing.cpp.android)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
