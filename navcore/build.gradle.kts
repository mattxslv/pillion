import java.text.SimpleDateFormat
import java.util.Date
// navcore — the platform-free native-navigation engine (geo, routing, guidance, dash rendering
// model, NaviLite nav payloads, link simulation). Pure Kotlin: no Android/iOS/AWT dependencies in
// commonMain, so the same engine can run in the Windows simulator (jvm) and later in the iOS app.
plugins {
    alias(libs.plugins.kotlinMultiplatform)
}

kotlin {
    jvm()
    // iOS targets keep commonMain honest (no JVM APIs). They only compile on macOS; on Windows/Linux
    // Gradle skips them with a warning.
    iosArm64()
    iosSimulatorArm64()
    // JavaScript build of the same engine, run inside JavaScriptCore on the iPhone so navigation /
    // rendering changes hot-reload without an Xcode rebuild. See docs/PHONE_SCRIPT.md.
    js(IR) {
        browser {
            webpackTask { mainOutputFileName.set("navcore.js") }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain {
            // Reuse Pillion's real NaviLite codec/auth/CRC byte-for-byte instead of a third copy.
            // TODO(ios-integration): move app/pillion/protocol into navcore and make composeApp depend
            // on navcore; until then composeApp must NOT depend on navcore (duplicate classes).
            kotlin.srcDir("../composeApp/src/commonMain/kotlin/app/pillion/protocol")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmMain {
            // Offline OSM/Valhalla fixtures (Quezon City test route), loaded from the classpath.
            resources.srcDir("fixtures")
        }
    }
}

// Copies the production JS bundle + map fixtures to /phonejs, which the iPhone app downloads
// (GitHub raw or serve-phone-js.cmd) and also bundles as a fallback.
tasks.register<Copy>("syncPhoneJs") {
    dependsOn("jsBrowserDistribution")
    from(layout.buildDirectory.file("dist/js/productionExecutable/navcore.js"))
    // The phone's built-in demo route = the EDSA fixture (flyovers + the Shaw underpass), under the file names
    // the app expects; the shorter qc.* fixtures stay for the tests.
    from("fixtures") { include("edsa.roads.txt", "edsa.route.txt"); rename { it.replace("edsa.", "qc.") } }
    into(rootProject.layout.projectDirectory.dir("phonejs"))
    // Build stamp (shown as a toast on the dash's first frame and in the log), so a stale script is obvious.
    doLast {
        val f = rootProject.layout.projectDirectory.file("phonejs/navcore.js").asFile
        val stamp = SimpleDateFormat("MMM d HH:mm").format(Date())
        f.appendText("\n;globalThis.NAVCORE_BUILD=\"$stamp\";\n")
    }
}
