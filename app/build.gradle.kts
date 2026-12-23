import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.ivan"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.ivan"
        minSdk = 29
        targetSdk = 36
        versionCode = 30
        versionName = "0.3.8"
    }

    // Release signing from a local, unversioned file (keystore/keystore.properties)
    val signingProps = rootProject.file("keystore/keystore.properties").takeIf { it.exists() }?.let { f ->
        Properties().apply { f.inputStream().use { load(it) } }
    }
    signingConfigs {
        if (signingProps != null) create("release") {
            storeFile = file(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Unit tests run on the JVM: Android calls in tested code (e.g. Log) return defaults. Screen tests run in
    // Robolectric with the app's resources.
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

val robolectricSdk: Configuration by configurations.creating { isTransitive = false }

dependencies {
    implementation(project(":core"))
    implementation(project(":module-api"))
    // Feature modules (switched on/off in Menu → Modules)
    implementation(project(":modules:recording"))
    implementation(project(":modules:ridelog"))
    implementation(project(":modules:autostart"))
    implementation(project(":modules:engine"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.coroutines.android)
    debugImplementation(libs.compose.ui.tooling)

    // Map engine
    implementation(libs.mapsforge.core)
    implementation(libs.mapsforge.map)
    implementation(libs.mapsforge.map.reader)
    implementation(libs.mapsforge.themes)
    implementation(libs.mapsforge.map.android)
    implementation(libs.androidsvg)

    testImplementation(libs.kotlin.test.junit5)
    testRuntimeOnly(libs.junit.launcher)
    testImplementation(libs.coroutines.test)
    // Screen tests (Compose in Robolectric) – test-only, nothing of it in the APK
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage)
    robolectricSdk(libs.robolectric.android.all)
}

// Robolectric's Android jar comes through Gradle (checksum-verified like every dependency) instead of its own
// download at test time: copied into a folder that Robolectric reads offline.
val robolectricSdkDir = layout.buildDirectory.dir("robolectric-sdk")
val copyRobolectricSdk by tasks.registering(Sync::class) {
    from(robolectricSdk)
    into(robolectricSdkDir)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    dependsOn(copyRobolectricSdk)
    inputs.dir(robolectricSdkDir)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricSdkDir.get().asFile.absolutePath)
    // Robolectric unpacks native libraries to the temp folder – /tmp may be mounted noexec
    val tmp = layout.buildDirectory.dir("tmp/test-jvm").get().asFile
    doFirst { tmp.mkdirs() }
    systemProperty("java.io.tmpdir", tmp.absolutePath)
    // Fuzz tests: a few hundred inputs per build; a deep run with -Pfuzz.iterations=20000
    systemProperty("fuzz.iterations", providers.gradleProperty("fuzz.iterations").getOrElse("200"))
    // Local (unversioned) test data – map files for the map fuzz test
    systemProperty("ivan.testdata", rootProject.file("testdata").absolutePath)
}
