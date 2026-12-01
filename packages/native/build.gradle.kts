import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.net.URI

plugins {
    kotlin("multiplatform") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
    id("com.android.library") version "8.9.3" apply false
    id("com.android.application") version "8.9.3" apply false
    kotlin("android") version "2.2.21" apply false
}

// Desktop builds do not require an Android SDK. Android scripts opt in explicitly.
val androidEnabled = providers.gradleProperty("meshboard.android").orNull == "true"
val crdtInteropEnabled = true
val crdtIosEnabled = providers.gradleProperty("meshboard.ios").orNull == "true"
if (androidEnabled) apply(plugin = "com.android.library")

// Match the JVM architecture (including an Intel JDK under Rosetta), not the CPU.
val desktopOs = System.getProperty("os.name").lowercase().let {
    when {
        it.startsWith("mac") -> "macos"
        it.startsWith("linux") -> "linux"
        it.startsWith("windows") -> "windows"
        else -> error("Unsupported desktop OS: $it")
    }
}
val desktopArch = when (val arch = System.getProperty("os.arch").lowercase()) {
    "aarch64", "arm64" -> "aarch64"
    "amd64", "x86_64" -> "x86_64"
    else -> error("Unsupported desktop JVM architecture: $arch")
}

// Release workflows supply these properties; local builds remain local by default.
val appOrigin = providers.gradleProperty("meshboard.appOrigin").orElse("http://127.0.0.1:5173").get().trimEnd('/')
val originUri = URI(appOrigin)
require(originUri.host != null && originUri.rawUserInfo == null && originUri.rawQuery == null && originUri.rawFragment == null && originUri.rawPath.isNullOrEmpty()) {
    "meshboard.appOrigin must be an origin without credentials, path, query, or fragment"
}
require(originUri.scheme == "https" || (originUri.scheme == "http" && originUri.host in listOf("localhost", "127.0.0.1", "[::1]"))) {
    "meshboard.appOrigin must use HTTPS except for local development"
}
val appVersion = providers.gradleProperty("meshboard.version").orElse("0.1.0").get()
require(Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)").matches(appVersion)) {
    "meshboard.version must be a numeric major.minor.patch version"
}

kotlin {
    jvm("desktop")
    // Opt in so desktop/Android builds do not need the Apple toolchain.
    if (providers.gradleProperty("meshboard.ios").orNull == "true") {
        listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
            target.binaries.framework {
                baseName = "MeshboardShared"
                isStatic = true
                binaryOption("bundleId", "dev.meshboard.shared")
            }
            if (crdtIosEnabled) {
                val rustTarget = if (target.name == "iosArm64") "aarch64-apple-ios" else "aarch64-apple-ios-sim"
                val rustBuild = layout.buildDirectory.dir("crdt-ios")
                val libraryDir = rustBuild.map { it.dir("$rustTarget/debug") }
                val buildRust = tasks.register<Exec>("buildCrdt${target.name.replaceFirstChar { it.uppercase() }}") {
                    workingDir(rootProject.file("../crdt-core"))
                    commandLine("cargo", "build", "--locked", "--lib", "--features", "c-api", "--target", rustTarget)
                    environment("CARGO_TARGET_DIR", rustBuild.get().asFile.absolutePath)
                    environment("IPHONEOS_DEPLOYMENT_TARGET", "16.0")
                    outputs.upToDateWhen { false } // Cargo owns toolchain-aware incremental checking.
                }
                val interop = target.compilations.getByName("main").cinterops.create("meshboardCrdt") {
                    definitionFile.set(project.file("src/nativeInterop/cinterop/meshboardCrdt.def"))
                    includeDirs(rootProject.file("../crdt-core/include"))
                    extraOpts("-libraryPath", libraryDir.get().asFile.absolutePath)
                }
                tasks.named(interop.interopProcessingTaskName) {
                    dependsOn(buildRust)
                    inputs.file(libraryDir.map { it.file("libmeshboard_crdt_core.a") })
                }
                // Leaf source sets avoid requiring cinterop commonization for ordinary app builds.
                target.compilations.getByName("main").defaultSourceSet.kotlin.srcDir("src/crdtIosMain/kotlin")
                if (target.name == "iosSimulatorArm64") {
                    providers.gradleProperty("meshboard.iosTestDevice").orNull?.let { device ->
                        (target as org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTargetWithSimulatorTests)
                            .testRuns.getByName("test").deviceId = device
                    }
                    target.compilations.getByName("test").defaultSourceSet.kotlin.srcDir("src/crdtIosTest/kotlin")
                    target.compilations.getByName("main").defaultSourceSet.kotlin.srcDir("src/crdtIosHarness/kotlin")
                    target.binaries.executable("crdtCompat", listOf(org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType.DEBUG)) {
                        baseName = "crdtCompat"
                        entryPoint = "meshboard.crdt.main"
                    }
                }
            }
        }
    }
    if (androidEnabled) androidTarget {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21) }
    }
    jvmToolchain(21)
    sourceSets {
        if (providers.gradleProperty("meshboard.iosInterop").orNull == "true") {
            matching { it.name == "iosMain" }.configureEach {
                kotlin.srcDir("src/iosInterop/kotlin")
                kotlin.srcDir("src/interop/kotlin")
            }
        }
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation("io.github.vinceglb:filekit-compose:0.8.8")
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        val desktopMain by getting {
            if (crdtInteropEnabled) kotlin.srcDir("src/crdtJvmMain/kotlin")
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
                implementation("dev.onvoid.webrtc:webrtc-java:0.17.0")
                runtimeOnly("dev.onvoid.webrtc:webrtc-java:0.17.0:$desktopOs-$desktopArch")
                implementation("com.google.zxing:core:3.5.3")
            }
        }
        val desktopTest by getting {
            kotlin.srcDir("src/interop/kotlin")
            kotlin.srcDir("src/jvmInterop/kotlin")
            if (crdtInteropEnabled) kotlin.srcDir("src/crdtJvmTest/kotlin")
            dependencies { implementation(compose.desktop.uiTestJUnit4) }
        }
    }
}

if (androidEnabled) extensions.configure<com.android.build.gradle.LibraryExtension> {
    namespace = "dev.meshboard.shared"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

// Generate all native word lists from the same curated fixture imported by web.
val prepareBoardNames by tasks.registering {
    val fixture = rootProject.file("../shared-protocol/fixtures/board-names.json")
    val output = layout.buildDirectory.dir("generated/boardNames")
    inputs.file(fixture); outputs.dir(output)
    doLast {
        val lists = Regex("\"(adjectives|techNouns|collectives)\"\\s*:\\s*\\[([^]]*)]").findAll(fixture.readText()).associate { match ->
            val words = Regex("\"([A-Za-z]+)\"").findAll(match.groupValues[2]).map { it.groupValues[1] }.toList()
            require(words.size >= 16 && words.distinct().size == words.size)
            match.groupValues[1] to words
        }
        require(lists.size == 3)
        val target = output.get().file("meshboard/BoardNameWords.kt").asFile
        target.parentFile.mkdirs()
        target.writeText("package meshboard\n\ninternal object BoardNameWords {\n" + lists.entries.joinToString("\n") { (name, words) ->
            "    val $name = listOf(" + words.joinToString(", ") { "\"$it\"" } + ")"
        } + "\n}\n")
    }
}
kotlin.sourceSets.named("commonMain") { kotlin.srcDir(prepareBoardNames) }

// Keep the supplied PNG in icons/ as the single source for native UI resources.
val prepareBranding by tasks.registering(Sync::class) {
    from(rootProject.file("../../icons/meshboard-icon-1024.png")) {
        into("drawable")
        rename { "meshboard_icon.png" }
    }
    into(layout.buildDirectory.dir("generated/branding"))
}
compose.resources {
    packageOfResClass = "meshboard.resources"
    customDirectory(sourceSetName = "commonMain", directoryProvider = prepareBranding.map { layout.buildDirectory.dir("generated/branding").get() })
}

compose.desktop {
    application {
        mainClass = "meshboard.MainKt"
        jvmArgs += listOf("-Dmeshboard.app.origin=$appOrigin", "-Dmeshboard.app.version=$appVersion")
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Dmg)
            packageName = "Meshboard"
            packageVersion = appVersion
            description = "A session-only collaborative whiteboard"
            vendor = "Meshboard"
            linux {
                packageName = "meshboard" // Debian package identifiers stay lowercase.
                iconFile.set(rootProject.file("../../icons/meshboard-icon-1024.png"))
            }
            macOS {
                // Apple's bundle/build version requires a positive major number.
                packageVersion = if (appVersion.startsWith("0.")) "1.${appVersion.substringAfter('.')}" else appVersion
                bundleID = "dev.meshboard.desktop"
                iconFile.set(rootProject.file("../../icons/meshboard.icns"))
            }
            modules("jdk.security.auth", "java.net.http", "jdk.unsupported", "java.desktop", "java.logging")
        }
    }
}

tasks.withType<Test>().configureEach {
    testLogging { events("passed", "skipped", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    systemProperty("meshboard.fixtures", rootProject.file("../shared-protocol/fixtures").absolutePath)
}

if (crdtIosEnabled) {
    tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest>().configureEach {
        // Keep Kotlin simulator reports separate from the standalone compatibility harness.
        reports.junitXml.outputLocation.set(layout.buildDirectory.dir("test-results/crdt-ios/$name"))
        reports.html.outputLocation.set(layout.buildDirectory.dir("reports/tests/crdt-ios/$name"))
    }
}

// The harness uses the exact desktop transport without opening a window.
val desktop = kotlin.targets.getByName("desktop")
val desktopMainCompilation = desktop.compilations.getByName("test")
tasks.register<JavaExec>("interopPeer") {
    dependsOn("desktopTestClasses")
    classpath(desktopMainCompilation.output.allOutputs, desktopMainCompilation.runtimeDependencyFiles)
    mainClass.set("meshboard.InteropPeerKt")
    standardInput = System.`in`
}
tasks.register("prepareInterop") {
    dependsOn("desktopTestClasses")
    val output = layout.buildDirectory.file("interop/classpath.txt")
    outputs.file(output)
    // Absolute dependency paths are machine-specific; regenerate each time.
    outputs.upToDateWhen { false }
    doLast {
        output.get().asFile.apply {
            parentFile.mkdirs()
            writeText(files(desktopMainCompilation.output.allOutputs, desktopMainCompilation.runtimeDependencyFiles).asPath)
        }
    }
}

// Rust is part of every desktop build, including packaged distributions.
if (crdtInteropEnabled) {
    val rustTarget = when (desktopOs) {
        "macos" -> "$desktopArch-apple-darwin"
        "linux" -> "$desktopArch-unknown-linux-gnu"
        else -> "$desktopArch-pc-windows-msvc"
    }
    val rustBuild = layout.buildDirectory.dir("crdt-core")
    val libraryName = when (desktopOs) {
        "macos" -> "libmeshboard_crdt_core.dylib"
        "linux" -> "libmeshboard_crdt_core.so"
        else -> "meshboard_crdt_core.dll"
    }
    val library = rustBuild.map { it.file("$rustTarget/debug/$libraryName") }
    val buildCrdtJvm by tasks.registering(Exec::class) {
        workingDir(rootProject.file("../crdt-core"))
        commandLine("cargo", "build", "--locked", "--lib", "--features", "jvm", "--target", rustTarget)
        environment("CARGO_TARGET_DIR", rustBuild.get().asFile.absolutePath)
        // Cargo owns incremental checking, including compiler/toolchain changes.
        outputs.upToDateWhen { false }
    }
    val packageCrdtJvm by tasks.registering(Sync::class) {
        dependsOn(buildCrdtJvm)
        from(library) { into("meshboard/native") }
        into(layout.buildDirectory.dir("generated/crdtResources"))
    }
    kotlin.sourceSets.getByName("desktopMain").resources.srcDir(packageCrdtJvm)
    val launcher = extensions.getByType<JavaToolchainService>().launcherFor {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
    val crdtJvmTest by tasks.registering(Test::class) {
        dependsOn(buildCrdtJvm, "desktopTestClasses")
        testClassesDirs = desktopMainCompilation.output.classesDirs
        classpath = files(desktopMainCompilation.output.allOutputs, desktopMainCompilation.runtimeDependencyFiles)
        javaLauncher.set(launcher)
        jvmArgs("-Xcheck:jni")
        filter { includeTestsMatching("meshboard.crdt.*") }
        systemProperty("meshboard.crdt.library", library.get().asFile.absolutePath)
        inputs.file(library)
    }
    tasks.register("prepareCrdtInterop") {
        dependsOn(crdtJvmTest)
        val output = layout.buildDirectory.file("crdt/interop.json")
        outputs.file(output)
        outputs.upToDateWhen { false }
        doLast {
            output.get().asFile.apply {
                parentFile.mkdirs()
                writeText(groovy.json.JsonOutput.toJson(mapOf(
                    "java" to launcher.get().executablePath.asFile.absolutePath,
                    "library" to library.get().asFile.absolutePath,
                    "classpath" to files(desktopMainCompilation.output.allOutputs, desktopMainCompilation.runtimeDependencyFiles).asPath,
                )))
            }
        }
    }
    tasks.register<JavaExec>("runCrdtPreview") {
        dependsOn(buildCrdtJvm, "desktopMainClasses")
        val main = desktop.compilations.getByName("main")
        classpath(main.output.allOutputs, main.runtimeDependencyFiles)
        javaLauncher.set(launcher)
        mainClass.set("meshboard.MainKt")
        systemProperty("meshboard.crdt.preview", "true")
        systemProperty("meshboard.app.origin", "http://127.0.0.1:5174")
        systemProperty("meshboard.crdt.library", library.get().asFile.absolutePath)
    }
}
