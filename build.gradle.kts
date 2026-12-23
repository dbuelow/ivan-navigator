plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}

tasks.register("coverage") {
    group = "verification"
    description = "Runs the unit tests of all modules, writes coverage reports and checks the minimums"
}

// Unit-test coverage per module with a minimum that may not drop (ratchet): `./gradlew coverage`
// runs the unit tests, writes JaCoCo reports (build/reports/coverage/<module>, XML + HTML) and fails if a
// module's line or branch coverage falls below its minimum. Raise the minimums when tests are added.
//
// Left out of the numbers: generated code, and the thin glue to hardware and system services that unit tests
// can't drive – it is checked on the emulator and the device instead.

/** Minimum (lines, branches) per module, as measured without private test data (Review 21, 2026-12-22) – raise, never lower. */
val minimums = mapOf(
    ":core" to (0.994 to 0.955),
    ":app" to (0.914 to 0.740),
    ":module-api" to (0.952 to 0.760),
    ":modules:recording" to (0.948 to 0.808),
    ":modules:ridelog" to (0.996 to 0.873),
    ":modules:autostart" to (0.995 to 0.818),
    ":modules:engine" to (0.958 to 0.851),
)

val generated = listOf("**/R.class", "**/R$*.class", "**/BuildConfig.class", "**/ComposableSingletons*", "**/*\$inlined$*")

/** Hardware and system glue per module (class-file patterns below app/ivan/). */
val glue = mapOf(
    ":app" to listOf(
        "MainActivity*", "IvanApp*",               // Android entry points: wiring only
        "map/IvanMap*", "map/TracksLayer*", "map/PositionLayer*", // Mapsforge rendering
        "location/NavService*",                    // foreground service, GPS listener
        "location/CompassHeading*",                // sensor
        "download/DownloadService*",               // foreground service (transfer logic: Downloader, tested)
        "screen/FrameMonitor.class",               // window frame metrics (FrameHistogram is tested)
    ).map { "app/ivan/$it" },
    ":modules:engine" to listOf("app/ivan/engine/SocketLink*"), // Bluetooth socket
)

/**
 * The app's tests (Robolectric, with Compose) also drive the module pages, the modules' switches and the module
 * API's helpers – their coverage counts for those modules too.
 */
val drivenByAppTests = setOf(":module-api", ":modules:recording", ":modules:ridelog", ":modules:autostart", ":modules:engine")
val appTestExec = "app/build/outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec"

subprojects {
    val min = minimums[path] ?: return@subprojects
    val excludes = generated + glue[path].orEmpty()
    apply(plugin = "jacoco")

    fun register(test: String, ownExec: Any, classes: Any, sources: Any) {
        val fromApp = path in drivenByAppTests
        val exec = if (fromApp) files(ownExec, rootProject.file(appTestExec)) else files(ownExec)
        val tests = if (fromApp) listOf(test, ":app:testDebugUnitTest") else listOf(test)
        val report = tasks.register<JacocoReport>("coverageReport") {
            group = "verification"
            description = "Unit-test coverage report (JaCoCo) without generated code and hardware glue"
            dependsOn(tests)
            executionData.from(exec)
            classDirectories.from(files(classes).asFileTree.matching { exclude(excludes) })
            sourceDirectories.from(sources)
            reports {
                xml.required = true; html.required = true
                xml.outputLocation = layout.buildDirectory.file("reports/coverage/coverage.xml")
                html.outputLocation = layout.buildDirectory.dir("reports/coverage/html")
            }
        }
        val check = tasks.register<JacocoCoverageVerification>("coverageCheck") {
            group = "verification"
            description = "Fails if line or branch coverage drops below the module's minimum"
            dependsOn(tests)
            executionData.from(exec)
            classDirectories.from(files(classes).asFileTree.matching { exclude(excludes) })
            violationRules {
                rule {
                    limit { counter = "LINE"; minimum = min.first.toBigDecimal() }
                    limit { counter = "BRANCH"; minimum = min.second.toBigDecimal() }
                }
            }
        }
        rootProject.tasks.named("coverage") { dependsOn(report, check) }
    }

    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        afterEvaluate {
            register(
                "test", layout.buildDirectory.file("jacoco/test.exec"),
                layout.buildDirectory.dir("classes/kotlin/main"), file("src/main/kotlin"),
            )
        }
    }
    pluginManager.withPlugin("com.android.base") {
        extensions.configure<com.android.build.api.dsl.CommonExtension>("android") {
            buildTypes.getByName("debug").enableUnitTestCoverage = true
        }
        // Robolectric loads the app's classes in its own class loader: JaCoCo must count those too
        tasks.withType<Test>().configureEach {
            extensions.configure<JacocoTaskExtension> { isIncludeNoLocationClasses = true; setExcludes(listOf("jdk.internal.*")) }
        }
        afterEvaluate {
            register(
                "testDebugUnitTest", layout.buildDirectory.file("outputs/unit_test_code_coverage/debugUnitTest/testDebugUnitTest.exec"),
                layout.buildDirectory.dir("intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes"), file("src/main/kotlin"),
            )
        }
    }
}
