plugins {
    // To optionally create a shadow/fat jar that bundle up any non-core dependencies
    id("com.gradleup.shadow") version "8.3.5"
    // QuPath Gradle extension convention plugin
    id("qupath-conventions")
    // OWASP dependency vulnerability scanner
    id("org.owasp.dependencycheck") version "12.1.1"
}

val githubTag = providers.environmentVariable("GITHUB_REF_NAME").orNull
val releaseVersion = if (providers.environmentVariable("GITHUB_REF_TYPE").orNull == "tag"
    && githubTag != null && githubTag.startsWith("v")) {
    githubTag.removePrefix("v")
} else {
    file("VERSION").readText().trim()
}

qupathExtension {
    name = "qupath-extension-controller"
    group = "io.github.camlloyd"
    version = releaseVersion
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

    testImplementation("org.junit.jupiter:junit-jupiter:6.0.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

sourceSets.test {
    compileClasspath += sourceSets.main.get().compileClasspath
    runtimeClasspath += sourceSets.main.get().compileClasspath
}

tasks.test {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    systemProperty("java.util.prefs.PreferencesFactory", "qupath.ext.controller.mapping.InMemoryPreferencesFactory")
}

val windowsOnlyHidTest = providers.gradleProperty("windowsOnlyHidTest")
    .map { it.toBooleanStrict() }
    .orElse(false)
val hidapiNativeDir = layout.buildDirectory.dir("hidapi-native")
val requiredNativeLibraries = listOf(
    "macos/libhidapi.dylib",
    "linux-x86_64/libhidapi.so",
    "linux-aarch64/libhidapi.so"
)

tasks.processResources {
    inputs.property("windowsOnlyHidTest", windowsOnlyHidTest)
    doFirst {
        if (!windowsOnlyHidTest.get()) {
            val missing = requiredNativeLibraries.filterNot { hidapiNativeDir.get().file(it).asFile.isFile }
            if (missing.isNotEmpty())
                throw GradleException("Missing hidapi native libraries: ${missing.joinToString()}. " +
                        "Build them using CI, or use -PwindowsOnlyHidTest=true for a Windows-only test build.")
        }
    }
    from(hidapiNativeDir) {
        into("qupath/ext/controller/native")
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
