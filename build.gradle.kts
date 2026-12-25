plugins {
    // To optionally create a shadow/fat jar that bundle up any non-core dependencies
    id("com.gradleup.shadow") version "8.3.5"
    // QuPath Gradle extension convention plugin
    id("qupath-conventions")
    // OWASP dependency vulnerability scanner
    id("org.owasp.dependencycheck") version "12.1.1"
}

qupathExtension {
    name = "qupath-extension-controller"
    group = "io.github.camlloyd"
    version = "0.3.0"
    description = "Map a game controller to QuPath actions and viewer controls"
    automaticModule = "io.github.camlloyd.qupath.extension.controller"
}

dependencies {

    // Provided by QuPath at runtime
    shadow(libs.bundles.qupath)
    shadow(libs.bundles.logging)
    shadow(libs.qupath.fxtras)

    compileOnly("com.fasterxml.jackson.core:jackson-databind:2.20.0")
    compileOnly("io.github.qupath:qupath-gui-fx:0.7.0")
    compileOnly("org.jfxtras:jfxtras-common:17-r1")

    // Bundled into the fat jar
    implementation("org.hid4java:hid4java:0.8.0")

    testImplementation("org.junit.jupiter:junit-jupiter:6.0.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

sourceSets.test {
    compileClasspath += sourceSets.main.get().compileClasspath
    runtimeClasspath += sourceSets.main.get().compileClasspath
}

tasks.test {
    useJUnitPlatform()
    systemProperty("java.util.prefs.PreferencesFactory", "qupath.ext.controller.mapping.InMemoryPreferencesFactory")
}

val manualHidScanTest = providers.gradleProperty("manualHidScanTest")
    .map { it.toBooleanStrict() }
    .orElse(false)

tasks.processResources {
    inputs.property("manualHidScanTest", manualHidScanTest)
    if (manualHidScanTest.get()) {
        from(layout.projectDirectory.dir("src").dir("scanTest").dir("resources"))
    }
}

tasks.shadowJar {
    archiveClassifier.set("")
}

tasks.jar {
    archiveClassifier.set("plain")
}

tasks.build {
    dependsOn(tasks.shadowJar)
}
