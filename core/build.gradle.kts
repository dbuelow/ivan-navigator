import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Java 17 bytecode so the module can be used by the Android app module
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(kotlin("test"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
    testLogging { showStandardStreams = true }
}

tasks.test {
    // Path to local (unversioned) test data for tests with real GPX files
    systemProperty("ivan.testdata", rootProject.file("testdata").absolutePath)
    // Fuzz tests: a few hundred inputs per build; a deep run with -Pfuzz.iterations=20000
    systemProperty("fuzz.iterations", providers.gradleProperty("fuzz.iterations").getOrElse("300"))
}

// Replays ride logs against the current navigation: ./gradlew :core:replay [--args="<logs or folders> --gpx <folder>"]
tasks.register<JavaExec>("replay") {
    group = "verification"
    description = "Replays ride logs (default testdata/ridelogs) and reports where the navigation now differs"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("app.ivan.core.ridelog.RideLogReplayKt")
    workingDir = rootProject.projectDir
}
