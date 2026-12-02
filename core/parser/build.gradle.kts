plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(21) }

dependencies {
    testImplementation(libs.junit)
    // Round-trip tests: what the creator writes must be what the parser reads.
    testImplementation(project(":core:qrgen"))
}
