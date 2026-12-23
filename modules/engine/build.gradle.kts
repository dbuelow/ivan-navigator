plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// Module "Engine data": coolant temperature, voltage … from an OBD adapter over Bluetooth.
android {
    namespace = "app.ivan.engine"
    compileSdk = 37
    defaultConfig { minSdk = 29 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Unit tests run on the JVM: Android calls in tested code (e.g. Log) return defaults
    testOptions { unitTests.isReturnDefaultValues = true }
    buildFeatures { compose = true }
}

dependencies {
    implementation(project(":module-api"))
    implementation(libs.activity.compose)

    testImplementation(libs.kotlin.test.junit5)
    testImplementation(libs.coroutines.test)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
