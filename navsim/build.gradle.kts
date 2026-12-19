// navsim — Windows/Linux/macOS desktop simulator for the NMAX TFT native-navigation pipeline.
// Swing + Java2D (JDK only, no native deps). See docs/SIMULATOR.md.
plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":navcore"))
    testImplementation(kotlin("test"))
}

application {
    mainClass.set("app.pillion.navsim.MainKt")
    applicationDefaultJvmArgs = listOf("-Dsun.java2d.uiScale=1", "-Dfile.encoding=UTF-8")
}

tasks.test {
    systemProperty("navsim.outDir", layout.buildDirectory.dir("smoke").get().asFile.absolutePath)
}
