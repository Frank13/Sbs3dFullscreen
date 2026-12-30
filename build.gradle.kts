import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import java.io.File
import java.util.Properties

// Not checked in (see .gitignore) - holds this machine's GA4 Measurement Protocol credentials and Sentry DSN,
// read below and passed through as system properties the same way appVersion is. Missing/absent
// keys resolve to "" rather than failing the build; Analytics.kt treats a blank value as
// analytics-not-configured and simply never sends anything.
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

plugins {
    // Versions live in gradle/libs.versions.toml.
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    // See the composeHotReload comment in gradle/libs.versions.toml.
    alias(libs.plugins.compose.hot.reload)
}

group = "fr.camera3d"
version = project.property("appVersion") as String

// Shared with the packageMsix task below, so the app-image directory name it reads from and the
// jpackage packageName it's built from can't drift apart.
val appPackageName = "sbs3dViewer"

repositories {
    google()
    mavenCentral()
}

kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        val opencvJarExists = file("libs/opencv/opencv-510.jar").exists()
        val commonMain = getByName("commonMain") {
            dependencies {
                implementation(libs.compose.runtime)
                implementation(libs.compose.foundation)
                implementation(libs.compose.material3)
                // Same Material icon set (Icons.Filled.Add, Icons.AutoMirrored.Filled.ArrowBack, ...)
                // CameraSync3D's playlist screens use, for a matching look on desktop.
                implementation(libs.compose.material.icons.extended)
                implementation(libs.compose.components.resources)
                // JSON (EXIF3D Desc3d) and YAML (playlists) parsers of the files shared with CameraSync3D (the companion
                // Android app): same versions, see gradle/libs.versions.toml. Only the JSON tree API is used, so the
                // serialization compiler plugin isn't needed.
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.snakeyaml.engine)
                // Same coordinates as CameraSync3D's app/build.gradle, so the shared playlist item
                // Composable (synced from Android) can use coil3.compose.SubcomposeAsyncImage identically
                // on both platforms.
                implementation(libs.coil.compose)
                // Same coordinates as CameraSync3D's app/build.gradle, for drag-to-reorder in the shared
                // playlist item list.
                implementation(libs.reorderable)
                // Real OpenCV 5 (matching CameraSync3D's org.opencv:opencv:5.1.0) isn't on Maven
                // Central for desktop JVM (only as an Android AAR) - vendor the official Windows
                // build's Java jar locally instead. See libs/opencv/README.md. Declared in commonMain
                // (not desktopMain) so AutoAlignCore.kt - grouped here with the rest of the files
                // synced from CameraSync3D rather than split by which platform types they happen to
                // need - can compile; this project has only one real target (desktop) today, so
                // there's no other-target purity being traded away yet.
                val opencvJar = file("libs/opencv/opencv-510.jar")
                if (opencvJar.exists()) {
                    implementation(files(opencvJar))
                }
            }
            // AutoAlignCore.kt (synced from CameraSync3D) needs org.opencv.* - exclude it from
            // compilation until OpenCV is actually vendored, so the rest of the app (which doesn't
            // need auto-align) still builds in the meantime. tools/sync-from-android.ps1 re-syncs
            // this file unconditionally; only compilation is gated here.
            if (!opencvJarExists) {
                kotlin.exclude("fr/camera3d/camera/feature_edit/autoalign/**", "fr/camera3d/camera/feature_edit/videoalign/**")
            }
        }
        val desktopMain = getByName("desktopMain") {
            dependencies {
                // Explicit replacements for the deprecated compose.desktop.currentOs bundle (Compose
                // now resolves the matching Skiko native runtime for the host OS on its own);
                // foundation, also listed there, is already declared in commonMain.
                implementation(libs.compose.ui)
                implementation(libs.compose.material)
                // Provides Dispatchers.Main (backed by the Swing/AWT event thread) for desktop JVM;
                // without it, Dispatchers.Main throws "Module with the Main dispatcher is missing".
                implementation(libs.kotlinx.coroutines.swing)
                // Pure-JVM EXIF reader/writer (replaces the Android-only UnicodeExifInterface
                // CameraSync3D uses; Commons Imaging can write the UserComment tag it also needs).
                implementation(libs.commons.imaging)
                // Real VLC (libvlc) playback through our own thin JNA binding (Vlc.kt) - the same
                // decode/pacing engine the standalone VLC app uses, so video is hardware-decoded
                // and frame-paced properly instead of the hand-rolled software decode this app
                // used to do. Requires VLC to be installed on the machine (libvlc is loaded from
                // its install folder). Deliberately not the vlcj library: it is GPLv3, which
                // conflicts with distributing this app closed-source / on the Microsoft Store.
                implementation(libs.jna)
                // Crash/error reporting (CrashReporting.kt) - Crashlytics has no desktop JVM SDK.
                // MIT-licensed, so fine for closed-source/Store distribution.
                implementation(libs.sentry)
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        val desktopTest = getByName("desktopTest") {
            dependencies {
                // Off-screen rendering of Composables to a bitmap (runDesktopComposeUiTest +
                // captureToImage) - used by StoreScreenshotTest to generate Microsoft Store
                // listing screenshots without launching a real window. desktopMain's
                // Compose ui dependency is already on this source set's classpath (test
                // source sets extend their associated main compilation).
                implementation(libs.compose.ui.test.junit4)
            }
        }
    }
}

compose.resources {
    packageOfResClass = "sbs3dViewer.resources"
}

tasks.withType<Test>().configureEach {
    // Same OpenCV native library path as `run` below, for the tests that save edited photos.
    if (project.file("libs/opencv").exists()) {
        jvmArgs("-Djava.library.path=${project.file("libs/opencv").absolutePath}")
    }
    useJUnitPlatform()
}

compose.desktop {
    application {
        mainClass = "MainKt"

        // Skiko (Compose's rendering engine) loads native libraries via System.load, which JDK
        // 24+ treats as a restricted method and warns about unless native access is granted.
        jvmArgs += "--enable-native-access=ALL-UNNAMED"

        // The JVM's default max heap is only 25% of RAM, tight for full-resolution side-by-side
        // photos (a 24 MP-per-eye SBS is ~190 MB decoded; ImageDecodeCache keeps the current one
        // plus its Next/Previous neighbors). Half of RAM still leaves plenty for the rest of the system.
        jvmArgs += "-XX:MaxRAMPercentage=50"

        // Exposes gradle.properties' appVersion (also used below as the installer's
        // packageVersion) to the running app as a system property, so AboutScreen.kt can display
        // it without a separate BuildConfig-generation step. Applies to both `run`/`runDistributable`
        // and the packaged app, same as the other jvmArgs here.
        jvmArgs += "-Dapp.version=${project.property("appVersion")}"

        // GA4 Measurement Protocol credentials, from local.properties (see above) - kept out of
        // source so the api secret isn't sitting in plain text in git history.
        jvmArgs += "-Dga.measurementId=${localProperties.getProperty("ga.measurementId", "")}"
        jvmArgs += "-Dga.apiSecret=${localProperties.getProperty("ga.apiSecret", "")}"
        // Sentry project DSN for CrashReporting.kt, same local.properties mechanism; blank = no reporting.
        jvmArgs += "-Dsentry.dsn=${localProperties.getProperty("sentry.dsn", "")}"

        // OpenCV's native opencv_java*.dll: no -Djava.library.path here on purpose. Written into the
        // packaged app's .cfg, an absolute path to this machine's libs/opencv is wrong on users'
        // machines, and the launcher's .cfg parser also eats its backslashes. The packaged app
        // instead ships the DLL in its resources dir (nativeDistributions.appResourcesRootDir below)
        // and AutoAlign.kt loads it from there; `run` gets the library path via the task below.

        // jpackage (used to build the Msi/Exe installers) needs a JDK that bundles it;
        // this points only at the packaging step, independent of the JDK running Gradle.
        javaHome = "${System.getProperty("user.home")}/.jdks/temurin-21"

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = appPackageName
            packageVersion = project.property("appVersion") as String

            // The packaged app ships a jlink-trimmed runtime with only Compose's default JDK modules;
            // anything else the code uses crashes at startup with NoClassDefFoundError (which the
            // jpackage launcher reports as a bare "Failed to launch JVM"). `run` doesn't catch this
            // since it uses the full JDK. List from `./gradlew.bat suggestRuntimeModules` - re-run it
            // after adding a dependency or a new java.* API (e.g. java.net.http for Analytics.kt).
            modules("java.instrument", "java.net.http", "java.prefs", "java.sql", "jdk.unsupported")

            // Files under <root>/windows-x64 are copied into the packaged app's resources dir
            // (compose.application.resources.dir); see the stageOpencvResources task below.
            appResourcesRootDir.set(layout.buildDirectory.dir("opencvResources"))

            windows {
                shortcut = true
                menu = true
                iconFile.set(project.file("icons/icon.ico"))
                // jpackage derives the default upgrade code from the app name, so renaming the app
                // (sbs3Dfullscreen -> sbs3dViewer) would change it and stop new installers from
                // replacing older installs in place. Pinned to the value the old name produced.
                upgradeUuid = "77253DF0-7D95-3D21-8AD0-D1A771DEA5ED"
            }

            fileAssociation(
                mimeType = "image/jpeg",
                extension = "jpg",
                description = "JPEG Image",
                windowsIconFile = project.file("icons/icon.ico"),
            )
            fileAssociation(
                mimeType = "image/jpeg",
                extension = "jpeg",
                description = "JPEG Image",
                windowsIconFile = project.file("icons/icon.ico"),
            )
            // Stereo cameras' (Fujifilm W3, Nintendo 3DS...) native format, decoded in memory by
            // Mpo.kt. Videos are deliberately not associated: a jpackage MSI association takes over
            // the extension's default app, which would hijack the user's regular video player.
            fileAssociation(
                mimeType = "image/mpo",
                extension = "mpo",
                description = "MPO 3D Image",
                windowsIconFile = project.file("icons/icon.ico"),
            )
        }
    }
}

// Stages the vendored OpenCV DLL where appResourcesRootDir expects it, so every packaging task
// (createDistributable, packageMsi/Exe, packageMsix) bundles it into the app's resources dir.
val stageOpencvResources = tasks.register<Copy>("stageOpencvResources") {
    from(project.file("libs/opencv")) { include("*.dll") }
    into(layout.buildDirectory.dir("opencvResources/windows-x64"))
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(stageOpencvResources) }

// `run` isn't packaged, so it still finds the DLL via the vendored folder.
tasks.withType<JavaExec>().matching { it.name == "run" }.configureEach {
    if (project.file("libs/opencv").exists()) {
        jvmArgs("-Djava.library.path=${project.file("libs/opencv").absolutePath}")
    }
}

// Compose Hot Reload's `hotRunDesktop` task (org.jetbrains.compose.hot-reload plugin) builds its
// own JavaExec from scratch and doesn't read compose.desktop.application's jvmArgs above, so the
// -Djava.library.path for vendored OpenCV needs to be repeated here for hot-reload runs too.
tasks.withType<org.jetbrains.compose.reload.gradle.ComposeHotRun>().configureEach {
    if (project.file("libs/opencv").exists()) {
        jvmArgs("-Djava.library.path=${project.file("libs/opencv").absolutePath}")
    }
}

// Compose's Windows DSL has no typed option for this, so pass the raw jpackage flag:
// it turns the "shortcut = true" / "menu = true" requests above into pre-checked,
// user-toggleable checkboxes in the MSI/EXE installer UI instead of always creating them.
tasks.withType<AbstractJPackageTask>().configureEach {
    // Only valid for installer types, not app-image (createDistributable).
    if (targetFormat == TargetFormat.Msi || targetFormat == TargetFormat.Exe) {
        freeArgs.add("--win-shortcut-prompt")
    }
}

// --- MSIX packaging (for Microsoft Store submission) -------------------------------------------
// Compose Desktop's Gradle plugin has no native MSIX target (only Msi/Exe/Deb/Rpm/AppImage), so
// this wraps the jpackage app-image (createDistributable's output, unmodified) into an MSIX by
// hand: fill packaging/msix/AppxManifest.xml's tokens in with this project's version and the
// Partner Center identity below, copy in the Store logo assets (packaging/msix/Assets - see
// tools/generate-msix-assets.ps1), then invoke makeappx.exe to pack it.
//
// One-time setup before this task can produce a submittable package:
//   1. Install the Windows 10/11 SDK (for makeappx.exe/signtool.exe):
//      https://developer.microsoft.com/windows/downloads/windows-sdk/
//   2. Reserve the app's name in Partner Center (https://partner.microsoft.com/dashboard) and
//      copy the "Package/Identity/Name" and "Package/Identity/Publisher" it gives you into
//      msixPackageIdentityName/msixPublisher below (or override via -P on the command line
//      instead of editing gradle.properties directly).
//   3. Run tools/generate-msix-assets.ps1 once to populate packaging/msix/Assets/*.png.
//
// makeappx.exe isn't normally added to PATH by the SDK installer - point msixMakeAppxPath at it
// (e.g. "C:/Program Files (x86)/Windows Kits/10/bin/<version>/x64/makeappx.exe") if it's not
// found. The resulting .msix is unsigned: Partner Center signs Store submissions itself, but a
// local sideload install (Add-AppxPackage) needs it signed with a matching test certificate first.
val msixBuildDir = layout.buildDirectory.dir("msix")

tasks.register("packageMsix") {
    group = "distribution"
    description = "Packs the Windows app-image into an MSIX for Microsoft Store submission."
    dependsOn("createDistributable")

    // Read everything from the Project/task-graph up front, at task-realization time: doLast
    // actions run under the configuration cache, which forbids capturing Project (or anything
    // holding a live reference to it, like `exec {}`) inside them - only plain values (String,
    // File) may cross that boundary.
    val version = project.property("appVersion") as String
    // MSIX requires a 4-part Major.Minor.Build.Revision version; appVersion here is 3-part.
    val msixVersion = if (version.count { it == '.' } == 2) "$version.0" else version

    val identityName = project.findProperty("msixPackageIdentityName") as? String
        ?: error("Set msixPackageIdentityName in gradle.properties (from Partner Center's app name reservation) before running packageMsix.")
    val publisher = project.findProperty("msixPublisher") as? String
        ?: error("Set msixPublisher in gradle.properties (from Partner Center's app name reservation) before running packageMsix.")
    val publisherDisplayName = project.findProperty("msixPublisherDisplayName") as? String
        ?: error("Set msixPublisherDisplayName in gradle.properties before running packageMsix.")
    val makeAppxPath = project.findProperty("msixMakeAppxPath") as? String ?: "makeappx.exe"

    val appImageDir = layout.buildDirectory.dir("compose/binaries/main/app/$appPackageName").get().asFile
    val assetsSource = project.file("packaging/msix/Assets")
    val manifestTemplateFile = project.file("packaging/msix/AppxManifest.xml")
    val stagingDir = msixBuildDir.get().dir("staging").asFile
    val outputDir = msixBuildDir.get().asFile
    val outputFile = File(outputDir, "$appPackageName-$version.msix")
    val executableToken = "app\\$appPackageName.exe"

    doLast {
        check(appImageDir.exists()) { "App-image not found at $appImageDir - createDistributable should have produced it." }
        stagingDir.deleteRecursively()
        stagingDir.mkdirs()
        appImageDir.copyRecursively(File(stagingDir, "app"))

        check(assetsSource.listFiles()?.isNotEmpty() == true) {
            "No Store logo assets in $assetsSource - run tools/generate-msix-assets.ps1 first."
        }
        assetsSource.copyRecursively(File(stagingDir, "Assets"))

        val manifest = manifestTemplateFile.readText()
            .replace("{{IDENTITY_NAME}}", identityName)
            .replace("{{PUBLISHER}}", publisher)
            .replace("{{PUBLISHER_DISPLAY_NAME}}", publisherDisplayName)
            .replace("{{VERSION}}", msixVersion)
            .replace("{{EXECUTABLE}}", executableToken)
        File(stagingDir, "AppxManifest.xml").writeText(manifest)

        outputDir.mkdirs()
        val process = ProcessBuilder(makeAppxPath, "pack", "/d", stagingDir.absolutePath, "/p", outputFile.absolutePath, "/overwrite")
            .redirectErrorStream(true)
            .start()
        val processOutput = process.inputStream.bufferedReader().readText()
        val exitCode = process.waitFor()
        println(processOutput)
        check(exitCode == 0) {
            "makeappx failed with exit code $exitCode - is the Windows SDK installed and msixMakeAppxPath correct?"
        }

        logger.lifecycle("MSIX package written to ${outputFile.absolutePath}")
        logger.lifecycle("It is unsigned - sign it (signtool sign /fd SHA256 /a ...) before local sideload testing; Partner Center signs Store submissions itself.")
    }
}
