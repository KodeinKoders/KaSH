import org.gradle.jvm.toolchain.JvmVendorSpec
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.buildconfig)
    alias(libs.plugins.kotlin.plugin.compose)
    alias(libs.plugins.compose.multiplatform)
}

buildConfig {
    packageName("app.kash")
    // The version of the project, declared once in the root build script: the About window says it, and it is the bundle's `packageVersion`.
    buildConfigField("VERSION", project.version.toString())
    // The short hash of the commit it is built from, which tells two builds of the same version apart; "unknown" outside a git checkout.
    val commit = providers.exec {
        commandLine("git", "rev-parse", "--short", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }.orElse("unknown")
    buildConfigField("GIT_COMMIT", commit)
    // The branch it is built on, which the About window says when it is not main; empty for a detached HEAD and outside a git checkout.
    val branch = providers.exec {
        commandLine("git", "branch", "--show-current")
        isIgnoreExitValue = true
    }.standardOutput.asText.map { it.trim() }.orElse("")
    buildConfigField("GIT_BRANCH", branch)
    // When the commit it is built from was made, which the About window says: the committer's date, with its offset (`2026-11-03T19:43:42+01:00`),
    // the same for every build of the commit; empty outside a git checkout.
    val commitDate = providers.exec {
        commandLine("git", "log", "-1", "--format=%cI", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.map { it.trim() }.orElse("")
    buildConfigField("GIT_COMMIT_DATE", commitDate)
}

val jvmToolchainVersion = findProperty("jvm.toolchain")!!.toString().toInt()

// The system that builds, which is the one that the application is built and packaged for (the JCEF bundle is built for it): macOS, Windows or
// Linux.
val buildsOnWindows = System.getProperty("os.name").startsWith("Windows")
val buildsOnLinux = System.getProperty("os.name").startsWith("Linux")
val buildsOnMac = !buildsOnWindows && !buildsOnLinux

kotlin {
    // Jewel's decorated window draws the title bar of the window and needs the JetBrains Runtime for it (it is what gives the native
    // buttons of macOS a place in our title bar). It must be one WITHOUT JCEF (not jbr_jcef / jbrsdk_jcef): its own `jcef` module would
    // replace the JCEF that jcef-native builds (BrowserEngine.start checks it).
    jvmToolchain {
        languageVersion = JavaLanguageVersion.of(jvmToolchainVersion)
        vendor = JvmVendorSpec.JETBRAINS
    }
    compilerOptions {
        // Jewel's Tooltip is built on Compose's TooltipArea, which is experimental.
        optIn.add("androidx.compose.foundation.ExperimentalFoundationApi")
    }
}

// Jewel's icons depend on IntelliJ's fork of kotlinx-coroutines, which has the same classes under another group: Gradle kept both jars, and which
// one is loaded depends on their order. The packaged application has them in alphabetical order, the fork first, and the code compiled against
// kotlinx-coroutines failed in it (the fork's Job has no `cancel$default`). The icons only use the API of kotlinx-coroutines itself (checked on
// Jewel 0.41 and 0.42), which replaces the fork.
val coroutinesFork = libs.kotlinx.coroutines.intellij.get().module.toString()
val coroutines = libs.kotlinx.coroutines.asProvider().get().let { "${it.module}:${it.versionConstraint.requiredVersion}" }
configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module(coroutinesFork))
            .using(module(coroutines))
            .because("IntelliJ's fork has the classes of kotlinx-coroutines, and code compiled against kotlinx-coroutines fails with it")
    }
}

// The JCEF native bundle that jcef-native builds, which the application loads Chromium from.
val jcefBundle = configurations.dependencyScope("jcefBundle")
val jcefBundleFiles = configurations.resolvable("jcefBundleFiles") { extendsFrom(jcefBundle.get()) }

dependencies {
    implementation(projects.appCore)
    implementation(projects.browser)
    implementation(projects.macos)
    implementation(projects.windows)

    jcefBundle(projects.jcefNative) {
        targetConfiguration = "jcefBundle"
    }

    // Compose's UI, whose desktop artifact has the native libraries of every system: the packaging keeps those of the system that it packages for.
    // Not Material's: Jewel has its own components.
    implementation(libs.compose.foundation)
    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)

    // The desktop of Linux is asked through D-Bus, as KaTTY asks it: its notifications, its dock's badge, its theme and its file chooser (the
    // portals of freedesktop). The transport is the JDK's own Unix domain sockets, with no native library.
    implementation(libs.dbus.java.core)
    implementation(libs.dbus.java.transport.native.unixsocket)

    implementation(libs.jewel.decorated.window)
    implementation(libs.jewel.int.ui)

    implementation(libs.kotlinx.coroutines.swing)
    // The messages that the pages send (notification-shim.js) are JSON.
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.slf4j.api)

    // Prints the logs of the libraries that log with SLF4J.
    runtimeOnly(libs.slf4j.simple)

    testImplementation(libs.kotlin.test.junit)
    // AboutWindowTest composes the About window's content.
    testImplementation(libs.compose.ui.test.junit4)
}

// The tests that do not run on Windows, and why: the updates of macOS, its bundle and the tools that check and swap it (Windows has its own,
// WindowsInstallationTest, which runs on Windows only), and those of Linux.
val notOnWindows = mapOf(
    // The installation of Linux: POSIX permissions, symbolic links (a privilege on Windows) and the finisher's /bin/sh.
    "app.kash.update.LinuxInstallTest" to "the installation of Linux, its permissions, links and /bin/sh",
    "app.kash.update.LinuxUpdateTest" to "the updates of Linux, which unpack with tar and keep permissions and links",
    "app.kash.update.BundleSwapTest" to "macOS's renamex_np, and a finisher in sh",
    "app.kash.update.ManagedPreferencesTest" to "the managed preferences of macOS (CFPreferences)",
    "app.kash.update.RunningBundleTest" to "the paths of a bundle of macOS",
    "app.kash.update.UpdateVerifierTest" to "codesign, hdiutil and spctl of macOS",
    "app.kash.update.UpdaterTest.aNewerVersionIsDownloadedAndInstalledOnQuit" to "a bundle of macOS swapped by renamex_np",
)

// The tests that do not run on Linux, and why: the updates of macOS (Linux has its own, LinuxUpdateTest and LinuxInstallTest).
val notOnLinux = mapOf(
    "app.kash.update.BundleSwapTest" to "macOS's renamex_np on bundles",
    "app.kash.update.ManagedPreferencesTest" to "the managed preferences of macOS (CFPreferences)",
    "app.kash.update.RunningBundleTest" to "the paths of a bundle of macOS",
    "app.kash.update.UpdateVerifierTest" to "codesign, hdiutil and spctl of macOS",
    "app.kash.update.UpdaterTest.aNewerVersionIsDownloadedAndInstalledOnQuit" to "a bundle of macOS swapped by renamex_np",
)

tasks.test {
    // BuiltInPluginsTest decodes the plugins' icons with Skia, which loads its native library; ManagedPreferences calls CoreFoundation.
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    if (System.getProperty("os.name").startsWith("Windows")) {
        filter { notOnWindows.keys.forEach(::excludeTestsMatching) }
    }
    if (System.getProperty("os.name").startsWith("Linux")) {
        filter { notOnLinux.keys.forEach(::excludeTestsMatching) }
    }
}

// The icon of the application is the logo of the repository on a rounded square of this colour, the shape that macOS wants: since macOS 26 it puts
// the icon of another shape on a grey one. The square, its colour and its shadow are KaTTY's (make-icon.java).
val iconBackground = "#FDDDD6"
val appIconFile = layout.buildDirectory.file("icons/icon.png")
val appIcon = tasks.register<Exec>("appIcon") {
    group = "build"
    description = "Draws the icon of the application (icon.png): the logo on a rounded square."
    val logo = rootProject.file("logo.png")
    inputs.file(logo)
    inputs.file("make-icon.java")
    inputs.property("background", iconBackground)
    outputs.file(appIconFile)
    // In a Java process of its own, without a screen: AWT in the process of Gradle would give it an icon in the Dock.
    val java = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(jvmToolchainVersion)
        vendor = JvmVendorSpec.JETBRAINS
    }.get().executablePath.asFile.absolutePath
    commandLine(java, "-Djava.awt.headless=true", "make-icon.java", logo.absolutePath, iconBackground, appIconFile.get().asFile.absolutePath)
}

// The logo is the icon of the windows, and the icon of the application the one of the Dock while the application runs: they are resources of it.
tasks.processResources {
    from(rootProject.file("logo.png")) { into("app/kash") }
    from(appIcon) { into("app/kash") }
}

// The icon of the application that is packaged on macOS (the bundle and its disk image) is made from the same icon, with the tools of macOS.
val macIcon = tasks.register<Exec>("macIcon") {
    group = "build"
    description = "Makes the macOS icon (KaSH.icns) of the packaged application from the icon of the application."
    val icns = layout.buildDirectory.file("icons/KaSH.icns")
    inputs.files(appIcon)
    inputs.file("make-icns.sh")
    outputs.file(icns)
    commandLine("sh", "make-icns.sh", appIconFile.get().asFile.absolutePath, icns.get().asFile.absolutePath)
}

// The icon of the application that is packaged on Windows (its executable, its installer, its Start menu entry) is the logo as it is, on a
// transparent background, as the icons of Windows are: the rounded square is the shape of macOS (KaTTY's).
val windowsIcon = tasks.register<Exec>("windowsIcon") {
    group = "build"
    description = "Makes the Windows icon (KaSH.ico) of the packaged application from the logo."
    val logo = rootProject.file("logo.png")
    val ico = layout.buildDirectory.file("icons/KaSH.ico")
    inputs.file(logo)
    inputs.file("make-ico.java")
    outputs.file(ico)
    // In a Java process of its own, without a screen, as `appIcon`.
    val java = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(jvmToolchainVersion)
        vendor = JvmVendorSpec.JETBRAINS
    }.get().executablePath.asFile.absolutePath
    commandLine(java, "-Djava.awt.headless=true", "make-ico.java", logo.absolutePath, ico.get().asFile.absolutePath)
}

// The icon of the application that is packaged on Linux (the launcher's, and the one that the installation gives the menu entry) is the logo as it
// is, as on Windows, in one PNG of 256 pixels (KaTTY's make-png.java).
val linuxIconFile = layout.buildDirectory.file("icons/KaSH.png")
val linuxIcon = tasks.register<Exec>("linuxIcon") {
    group = "build"
    description = "Makes the Linux icon (KaSH.png, 256 pixels) of the packaged application from the logo."
    val logo = rootProject.file("logo.png")
    inputs.file(logo)
    inputs.file("make-png.java")
    outputs.file(linuxIconFile)
    // In a Java process of its own, without a screen, as `appIcon`.
    val java = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(jvmToolchainVersion)
        vendor = JvmVendorSpec.JETBRAINS
    }.get().executablePath.asFile.absolutePath
    commandLine(java, "-Djava.awt.headless=true", "make-png.java", logo.absolutePath, "256", linuxIconFile.get().asFile.absolutePath)
}

// Each system's icon only: the one of macOS is made with its own tools, which the others do not have.
tasks.withType<AbstractJPackageTask>().configureEach {
    dependsOn(
        when {
            buildsOnWindows -> windowsIcon
            buildsOnLinux -> linuxIcon
            else -> macIcon
        },
    )
}

// The bundle is a resource of the application, in `jcef/`: Compose copies the directory of the system (`macos/`, `windows/`, `linux/`) into the packaged
// application, and points the run task to it too (`compose.application.resources.dir`). The bundle is built for the machine's system and CPU only.
val jcefResources = tasks.register<Sync>("jcefResources") {
    group = "build"
    description = "Puts the JCEF native bundle in the resources of the application."
    from(jcefBundleFiles) {
        into(
            when {
                buildsOnWindows -> "windows/jcef"
                buildsOnLinux -> "linux/jcef"
                else -> "macos/jcef"
            },
        )
    }
    into(layout.buildDirectory.dir("jcef-resources"))
}

// `./gradlew :app:run -Pkash.inspect` (or `-Pkash.inspect=<port>`) opens Chromium's remote debugging on 127.0.0.1:9222, which the
// kash-devtools MCP server of .mcp.json connects to, to inspect the pages of the services once they are logged in. Only for the run task: it is
// never given to the packaged application, which refuses it anyway (Main.kt), since it lets any program of the machine drive the services.
val inspectPort = providers.gradleProperty("kash.inspect").map { it.toIntOrNull() ?: 9222 }
// The run task's JVM is started from a small application bundle, `build/dev/KaSH.app`, whose executable is a copy of the toolchain's `java`
// launcher. Started as `java`, macOS takes the process for the JetBrains Runtime's (`com.jetbrains.jbr.java`), and the application switcher (⌘Tab)
// says "java" whatever `-Xdock:name` says. The launcher finds the runtime through the links next to it (`Contents/lib`…): dyld resolves them, so
// `java.home` is the toolchain's. Its identifier is not the application's (`app.kash`), so that the Notification Center and the login items do not
// take it for the installed application.
abstract class DevBundle : DefaultTask() {
    private companion object {
        /** What the bundle links to in the JDK, next to the launcher. */
        val LINKS = listOf("lib", "conf", "legal", "release")
    }

    /** The `Contents/Home` of the toolchain's JDK. */
    @get:Input
    abstract val javaHome: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val icon: RegularFileProperty

    @get:OutputDirectory
    abstract val bundle: DirectoryProperty

    @OptIn(ExperimentalPathApi::class)
    @TaskAction
    fun make() {
        val contents = bundle.get().asFile.resolve("Contents")
        // The links to the JDK's directories are deleted as links, before the rest; and the rest without following any link (Path's
        // deleteRecursively, not File's): File.deleteRecursively follows them, and emptied the JDK's own `lib`, `conf` and `legal` once, and a
        // link of another name, left by an earlier version of this task, would have been followed too.
        for (name in LINKS) Files.deleteIfExists(contents.resolve(name).toPath())
        contents.toPath().takeIf { Files.exists(it, LinkOption.NOFOLLOW_LINKS) }?.deleteRecursively()
        contents.resolve("MacOS").mkdirs()
        contents.resolve("Resources").mkdirs()
        val home = File(javaHome.get())
        home.resolve("bin/java").copyTo(contents.resolve("MacOS/KaSH"), overwrite = true).setExecutable(true, false)
        for (name in LINKS) {
            Files.createSymbolicLink(contents.resolve(name).toPath(), home.resolve(name).toPath())
        }
        icon.get().asFile.copyTo(contents.resolve("Resources/KaSH.icns"), overwrite = true)
        contents.resolve("Info.plist").writeText(
            """
            |<?xml version="1.0" encoding="UTF-8"?>
            |<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            |<plist version="1.0">
            |<dict>
            |    <key>CFBundleName</key><string>KaSH</string>
            |    <key>CFBundleDisplayName</key><string>KaSH</string>
            |    <key>CFBundleIdentifier</key><string>app.kash.dev</string>
            |    <key>CFBundleExecutable</key><string>KaSH</string>
            |    <key>CFBundleIconFile</key><string>KaSH.icns</string>
            |    <key>CFBundlePackageType</key><string>APPL</string>
            |    <key>NSHighResolutionCapable</key><true/>
            |</dict>
            |</plist>
            |""".trimMargin(),
        )
    }
}

val devBundle = tasks.register<DevBundle>("devBundle") {
    group = "application"
    description = "Makes build/dev/KaSH.app, the bundle that the run task starts the JVM from, so that macOS names it KaSH."
    javaHome = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(jvmToolchainVersion)
        vendor = JvmVendorSpec.JETBRAINS
    }.map { it.metadata.installationPath.asFile.absolutePath }
    icon = macIcon.map { layout.buildDirectory.file("icons/KaSH.icns").get() }
    bundle = layout.buildDirectory.dir("dev/KaSH.app")
}

// Compose registers `run` after this script, hence `matching` rather than `named`; and it sets the task's jvmArgs itself, replacing any that are
// added here, hence a system property.
tasks.withType<JavaExec>().matching { it.name == "run" }.configureEach {
    inspectPort.orNull?.let { systemProperty("kash.inspect.port", it) }
    // KaSH runs from a copy of the project's own jars (below), on every system.
    snapshotClasspath(this)
    // The bundle is macOS's: Windows names the process by its window, and Linux (X11) by the class of its windows.
    if (!buildsOnMac) return@configureEach
    dependsOn(devBundle)
    // A launcher of the toolchain's JDK whose executable is the bundle's copy of its `java`, and whose installation is the bundle's `Contents`
    // (where `lib`, `conf` and `release` are the JDK's): Gradle checks that the task's executable is in its launcher's installation.
    val toolchain = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(jvmToolchainVersion)
        vendor = JvmVendorSpec.JETBRAINS
    }
    // The bundle's place, not the task's output: the task runs after the run task is configured (`dependsOn` above).
    val contents = layout.buildDirectory.dir("dev/KaSH.app/Contents")
    javaLauncher.set(
        toolchain.zip(contents) { jdk, bundle ->
            val metadata = jdk.metadata
            object : JavaLauncher {
                override fun getMetadata() = object : JavaInstallationMetadata by metadata {
                    override fun getInstallationPath() = bundle
                }
                override fun getExecutablePath() = bundle.file("MacOS/KaSH")
            }
        },
    )
    // Compose sets the executable to its `javaHome`'s `java` after this: it is set again when the task runs, to the launcher's.
    val executable = contents.get().file("MacOS/KaSH").asFile.absolutePath
    doFirst { (this as JavaExec).setExecutable(executable) }
}

// KaSH runs from a copy of the project's own jars, made when it starts: a build while it runs rewrites the jars of `build/libs` in place, and the
// classes that KaSH had not loaded yet (those of quitting) were read from the new ones, which threw, and KaSH could not be quit any more. The
// libraries of Gradle's cache do not change. On Windows, a jar that a KaSH runs from cannot even be written: the build would fail.
fun snapshotClasspath(task: JavaExec) {
    val projectRoot = rootDir
    val snapshots = layout.buildDirectory.dir("dev/classpath").get().asFile
    val snapshotClasspath = objects.fileCollection()
    task.doFirst {
        val run = this as JavaExec
        // The copies of the launches before: a KaSH that still runs keeps its jars open, which deleting their files does not take from it (on
        // Windows, they cannot be deleted then, and stay until the next launch after it). Without following any link (Path's
        // deleteRecursively, not File's).
        @OptIn(ExperimentalPathApi::class)
        snapshots.listFiles()?.forEach { runCatching { it.toPath().deleteRecursively() } }
        val snapshot = File(snapshots, System.currentTimeMillis().toString()).apply { mkdirs() }
        val copied = run.classpath.files.mapIndexed { index, file ->
            if (!file.startsWith(projectRoot) || !file.exists()) return@mapIndexed file
            // Numbered: two jars of the classpath may have the same name.
            File(snapshot, "$index-${file.name}").also { file.copyRecursively(it) }
        }
        snapshotClasspath.setFrom(copied)
        run.classpath = snapshotClasspath
    }
}

// Compose's task that copies the resources reads the directory, not the task that fills it.
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(jcefResources) }
// jpackage's tasks do not take the resources as an input (`appResourcesDir` is internal): a JCEF built again left KaSH.app with the libjcef
// before it, the task being up to date.
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().configureEach {
    inputs.files(jcefResources).withPropertyName("jcefBundle").withPathSensitivity(PathSensitivity.RELATIVE)
}

// jpackage copies the resources into the bundle without their permissions: the helpers of Chromium and its framework lost their executable bit,
// and Chromium could not start its processes. This gives it back to every file that has it in the JCEF bundle. A signature does not cover the
// permissions, so the bundle's stays valid.
abstract class RestoreExecutableBits : DefaultTask() {
    /** The JCEF bundle as it is built, whose files say which are executable. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty

    /** The same bundle in the application bundle that jpackage made. */
    @get:Internal
    abstract val target: DirectoryProperty

    @TaskAction
    fun restore() {
        val target = target.get().asFile
        if (!target.isDirectory) return
        source.get().asFileTree.visit {
            if (!isDirectory && file.canExecute()) relativePath.getFile(target).takeIf { it.isFile }?.setExecutable(true, false)
        }
    }
}

val restoreExecutableBits = tasks.register<RestoreExecutableBits>("restoreExecutableBits") {
    group = "build"
    description = "Gives back their executable bit to the JCEF files of the application bundle, which jpackage drops."
    source = jcefResources.map { layout.projectDirectory.dir(it.destinationDir.resolve(if (buildsOnLinux) "linux/jcef" else "macos/jcef").absolutePath) }
    // Linux's application is a folder whose resources are in `lib/app/resources` (jpackage's layout of Linux).
    target = layout.buildDirectory.dir(
        if (buildsOnLinux) "compose/binaries/main/app/KaSH/lib/app/resources/jcef" else "compose/binaries/main/app/KaSH.app/Contents/app/resources/jcef",
    )
}
// Windows has no executable bit: its programs are told by their names (`jcef_helper.exe`).
if (!buildsOnWindows) tasks.matching { it.name == "createDistributable" }.configureEach { finalizedBy(restoreExecutableBits) }

// The entitlements of the application, and of Chromium's helpers (signJcef).
val macEntitlements = layout.projectDirectory.file("entitlements.plist")

// The properties that turn Compose's signing on and name its identity (in ~/.gradle/gradle.properties or given with -P), read as Compose reads them:
// an identity without its prefix is a Developer ID. As KaTTY's.
val macSigningIdentity = providers.gradleProperty("compose.desktop.mac.signing.identity").map { identity ->
    if (identity.startsWith("Developer ID Application: ")) identity else "Developer ID Application: $identity"
}
val macSigningKeychain = providers.gradleProperty("compose.desktop.mac.signing.keychain")
val signsForMac = buildsOnMac && providers.gradleProperty("compose.desktop.mac.sign").orNull.toBoolean()

// Compose signs the launcher, the runtime and the libraries of the jars with the Developer ID, but not Chromium's code in the resources: jpackage
// signs a file of the application only when it is executable or a .dylib (and it copies the resources without their executable bit), and a bundle
// only in `Contents/Frameworks`. Chromium's helpers, its framework and libjcef stayed signed ad hoc (by the linker), which notarization refuses.
// This signs them as they are, from the inside out (each file before the bundle that holds it, never `--deep`, which would give every executable
// the same signature), with the hardened runtime and a timestamp, the helpers with the entitlements; then the application again, whose seal of its
// resources the new signatures broke.
abstract class SignJcef : DefaultTask() {
    /** The application bundle that createDistributable makes. */
    @get:Internal
    abstract val application: DirectoryProperty

    @get:Internal
    abstract val entitlements: RegularFileProperty

    @get:Internal
    abstract val identity: Property<String>

    @get:Internal
    abstract val keychain: Property<String>

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun sign() {
        val identity = identity.orNull
            ?: throw GradleException("Signing needs the Gradle properties compose.desktop.mac.sign and compose.desktop.mac.signing.identity")
        val application = application.get().asFile
        val jcef = application.resolve("Contents/app/resources/jcef")
        if (!jcef.isDirectory) throw GradleException("$jcef is not there: the application has no JCEF bundle to sign")
        // The Mach-O files and the bundles, the deepest first: a file inside a bundle is deeper than the bundle.
        val code = jcef.walkTopDown()
            .filter { (it.isFile && isMachO(it)) || (it.isDirectory && it.extension in setOf("app", "framework")) }
            .sortedByDescending { it.toPath().nameCount }
            .toList()
        logger.lifecycle("Signing ${code.size} files and bundles of JCEF")
        code.forEach { sign(it, identity, withEntitlements = it.extension == "app") }
        sign(application, identity, withEntitlements = true)
    }

    private fun sign(file: File, identity: String, withEntitlements: Boolean) {
        exec.exec {
            commandLine(
                listOf("codesign", "--force", "--options", "runtime", "--timestamp", "--sign", identity) +
                    (keychain.orNull?.let { listOf("--keychain", it) } ?: emptyList()) +
                    (if (withEntitlements) listOf("--entitlements", entitlements.get().asFile.path) else emptyList()) +
                    file.path
            )
        }
    }

    // Whether a file is a Mach-O binary: an executable or a library, thin (64 bits) or universal.
    private fun isMachO(file: File): Boolean {
        if (file.length() < 4) return false
        val magic = file.inputStream().use { it.readNBytes(4) }.joinToString("") { "%02x".format(it) }
        return magic in setOf("cffaedfe", "feedfacf", "cafebabe", "bebafeca")
    }
}

val signJcef = tasks.register<SignJcef>("signJcef") {
    group = "compose desktop"
    description = "Signs Chromium's helpers, its framework and libjcef in the application that createDistributable makes, then the application."
    mustRunAfter(restoreExecutableBits)
    // A signature, whose result Gradle could not compare: made each time it is asked for.
    outputs.upToDateWhen { false }
    application = layout.buildDirectory.dir("compose/binaries/main/app/KaSH.app")
    entitlements = macEntitlements
    identity = macSigningIdentity
    keychain = macSigningKeychain
}
// A signed application is signed whole: its JCEF bundle too, once its executable bits are back.
if (signsForMac) tasks.matching { it.name == "createDistributable" }.configureEach { finalizedBy(restoreExecutableBits, signJcef) }

// A complete notarization (`notarize`), as KaTTY's: the application is notarized and stapled first, then put in the disk image, which is signed,
// notarized and stapled. Compose's `notarizeDmg` notarizes the disk image only, unsigned, so the application that is copied out of it would have no
// ticket, and macOS would ask Apple at its first launch (refused offline); it also only takes an Apple ID, and a CI wants an App Store Connect API
// key, which belongs to the team and not to a person. So both submissions are `notarize.sh`'s. Each takes minutes. The credentials are only read
// when a task runs: a build without them configures these tasks as any other (`./gradlew tasks`).
abstract class Notarize : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val script: RegularFileProperty

    /** The application (a folder) or the disk image. */
    @get:Internal
    abstract val target: Property<File>

    /** The path of the .p8 file of an App Store Connect API key, its key ID and its issuer ID: used when the path is given, before the Apple ID. */
    @get:Internal
    abstract val apiKey: Property<String>

    @get:Internal
    abstract val apiKeyId: Property<String>

    @get:Internal
    abstract val apiIssuer: Property<String>

    /** Else an Apple ID, its team and an app-specific password of it: Compose's properties. */
    @get:Internal
    abstract val appleId: Property<String>

    @get:Internal
    abstract val teamId: Property<String>

    @get:Internal
    abstract val password: Property<String>

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun notarize() {
        // An empty path is none, so that `-Pmacos.notarization.key=` takes the Apple ID when a key is set in ~/.gradle/gradle.properties.
        val key = apiKey.orNull?.takeIf { it.isNotBlank() }
        val credentials = if (key != null) {
            mapOf(
                "KASH_NOTARY_KEY" to key,
                "KASH_NOTARY_KEY_ID" to apiKeyId.required("macos.notarization.keyID"),
                "KASH_NOTARY_ISSUER" to apiIssuer.required("macos.notarization.issuerID"),
            )
        } else {
            mapOf(
                "KASH_NOTARY_APPLE_ID" to appleId.required("compose.desktop.mac.notarization.appleID", orKey = true),
                "KASH_NOTARY_TEAM_ID" to teamId.required("compose.desktop.mac.notarization.teamID", orKey = true),
                "KASH_NOTARY_PASSWORD" to password.required("compose.desktop.mac.notarization.password", orKey = true),
            )
        }
        exec.exec {
            commandLine("sh", script.get().asFile, target.get())
            // Not on the command line, which any process of the machine can read.
            environment(credentials)
        }
    }

    private fun Property<String>.required(name: String, orKey: Boolean = false): String = orNull ?: throw GradleException(
        "Notarizing needs the Gradle property $name" + if (orKey) ", or an API key: macos.notarization.key, .keyID and .issuerID" else ""
    )
}

// The disk image that jpackage makes is not signed (only the application in it is), which Apple recommends.
abstract class SignDmg : DefaultTask() {
    @get:Internal
    abstract val dmg: RegularFileProperty

    @get:Internal
    abstract val identity: Property<String>

    @get:Internal
    abstract val keychain: Property<String>

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun sign() {
        val identity = identity.orNull
            ?: throw GradleException("Signing needs the Gradle properties compose.desktop.mac.sign and compose.desktop.mac.signing.identity")
        exec.exec {
            commandLine(
                listOf("codesign", "--force", "--timestamp", "--sign", identity) +
                    (keychain.orNull?.let { listOf("--keychain", it) } ?: emptyList()) +
                    dmg.get().asFile.path
            )
        }
    }
}

val dmgFile = layout.buildDirectory.file("compose/binaries/main/dmg/KaSH-${project.version}.dmg")

fun Notarize.credentials() {
    script = layout.projectDirectory.file("notarize.sh")
    apiKey = providers.gradleProperty("macos.notarization.key")
    apiKeyId = providers.gradleProperty("macos.notarization.keyID")
    apiIssuer = providers.gradleProperty("macos.notarization.issuerID")
    appleId = providers.gradleProperty("compose.desktop.mac.notarization.appleID")
    teamId = providers.gradleProperty("compose.desktop.mac.notarization.teamID")
    password = providers.gradleProperty("compose.desktop.mac.notarization.password")
}

// Submissions to Apple and signatures, whose results are not files that Gradle could compare: both are made each time they are asked for.
val notarizeApp = tasks.register<Notarize>("notarizeApp") {
    group = "compose desktop"
    description = "Notarizes the application that createDistributable makes, and staples the ticket to it."
    dependsOn("createDistributable", signJcef)
    outputs.upToDateWhen { false }
    credentials()
    target = layout.buildDirectory.dir("compose/binaries/main/app/KaSH.app").map { it.asFile }
}

val signDmg = tasks.register<SignDmg>("signDmg") {
    group = "compose desktop"
    description = "Signs the disk image that packageDmg makes, with the identity of the application."
    dependsOn("packageDmg")
    outputs.upToDateWhen { false }
    dmg = dmgFile
    identity = macSigningIdentity
    keychain = macSigningKeychain
}

val notarizeSignedDmg = tasks.register<Notarize>("notarizeSignedDmg") {
    group = "compose desktop"
    description = "Notarizes the disk image that signDmg signs, and staples the ticket to it."
    dependsOn(signDmg)
    outputs.upToDateWhen { false }
    credentials()
    target = dmgFile.map { it.asFile }
}

// The disk image is made of the application once it is whole (its executable bits back, its JCEF signed: finalizers of createDistributable, which
// packageDmg would not wait for otherwise) and stapled. Compose registers its tasks once this script has run, so they are taken as they come.
tasks.matching { it.name == "packageDmg" }.configureEach { mustRunAfter(restoreExecutableBits, signJcef, notarizeApp) }

tasks.register("notarize") {
    group = "compose desktop"
    description = "Notarizes the application and the signed disk image that holds it, and staples a ticket to each."
    dependsOn(notarizeApp, notarizeSignedDmg)
}

// jsign, which signs the files of Windows (a jar that has what it needs in it), run in a Java process of its own: it is in Java, so it signs on an
// ARM64 machine as on an x64 one. The library that SignTool needs for Artifact Signing only exists for x64 and x86 and wants .NET 10 of the same
// processor (KaTTY's finding).
val jsign = configurations.register("jsign") {
    description = "jsign, which signs the executables, the libraries and the installer of Windows."
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    jsign(libs.jsign)
}

// The Gradle properties that turn the signing of Windows on (in ~/.gradle/gradle.properties or given with -P): jsign's keystore, its alias, and its
// type, Azure Artifact Signing's by default (the keystore is the host of the account's endpoint, `neu.codesigning.azure.net`, the alias the account
// and its certificate profile, `kodein-signing/kodein`). The password, which is an access token of Azure for Artifact Signing, is read from the
// environment when the files are signed (`KASH_WINDOWS_SIGNING_PASSWORD`), never from a property: it would be in the configuration cache.
val windowsSigningKeystore = providers.gradleProperty("kash.windows.signing.keystore")
val windowsSigningAlias = providers.gradleProperty("kash.windows.signing.alias")
val windowsSigningStoretype = providers.gradleProperty("kash.windows.signing.storetype").orElse("TRUSTEDSIGNING")
val signsForWindows = buildsOnWindows && windowsSigningKeystore.isPresent

// Signs files of Windows with jsign, as KaTTY's: the executables and the libraries that have no signature (one of Microsoft or JetBrains is kept:
// CEF's, Chromium's and JCEF's have none), those of the jars too, which are written to the disk when they are loaded (kash_windows.dll, Skia's: the
// jar is written again with them signed; not a signed jar, whose signature would no longer match, and none is), and the installers, which are signed
// again when they are asked again (`--replace`). Artifact Signing's certificates last three days, so jsign timestamps each signature (Microsoft's
// authority), which keeps it valid.
abstract class SignWindowsFiles : DefaultTask() {
    /** The files to sign, and the folders to look for them in, recursively. */
    @get:Internal
    abstract val targets: ConfigurableFileCollection

    @get:Classpath
    abstract val jsign: ConfigurableFileCollection

    @get:Internal
    abstract val storetype: Property<String>

    @get:Internal
    abstract val keystore: Property<String>

    @get:Internal
    abstract val alias: Property<String>

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun sign() {
        val keystore = keystore.orNull
            ?: throw GradleException("Signing for Windows needs the Gradle properties kash.windows.signing.keystore and kash.windows.signing.alias")
        if (System.getenv(PASSWORD_VARIABLE).isNullOrEmpty()) {
            throw GradleException("Signing for Windows needs the password of the keystore (an access token of Azure for Artifact Signing) in $PASSWORD_VARIABLE")
        }
        val all = targets.asFileTree.files
        val files = all.filter { file ->
            when (file.extension.lowercase()) {
                "msi" -> true
                "exe", "dll" -> isUnsignedPortableExecutable(file)
                else -> false
            }
        }
        val unpacked = Files.createTempDirectory("windows-libraries").toFile()
        try {
            // For each jar, its entries that are to sign, unpacked.
            val entries = all.filter { it.extension == "jar" }.associateWith { jar -> unsignedEntries(jar, File(unpacked, jar.name)) }.filterValues { it.isNotEmpty() }
            val signed = files + entries.values.flatMap { it.values }
            logger.lifecycle("Signing ${signed.size} files of Windows")
            if (signed.isEmpty()) return
            // Windows refused jsign's signature of the installer that jpackage makes (HashMismatch: the hash it computes is not jsign's), and
            // accepted it once Windows Installer had written the file again, without changing anything (measured on KaTTY; jsign's issue #169,
            // about MSI files that only verify once Orca or Windows Installer has rewritten them).
            files.filter { it.extension.lowercase() == "msi" }.forEach { msi ->
                exec.exec {
                    commandLine("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", REWRITE_MSI)
                    environment("KASH_MSI", msi.absolutePath)
                }
            }
            // jpackage makes the launcher read-only, and jsign writes the signature in the file.
            signed.forEach { it.setWritable(true) }
            exec.javaexec {
                classpath(jsign)
                mainClass = "net.jsign.JsignCLI"
                args("--storetype", storetype.get(), "--keystore", keystore, "--alias", alias.get(), "--storepass", "env:$PASSWORD_VARIABLE")
                // What Windows shows of the program that is signed (the publisher is the certificate's).
                args("--name", "KaSH", "--url", "https://kodein-koders.com", "--replace")
                // In a file, rather than on a command line that could be too long for Windows, and in one run: each run asks the service again.
                val list = File(unpacked, "files.txt")
                list.writeText(signed.joinToString("\n") { it.absolutePath })
                args("@${list.absolutePath}")
            }
            entries.forEach { (jar, signedEntries) -> replaceEntries(jar, signedEntries) }
        } finally {
            unpacked.deleteRecursively()
        }
    }

    // The executables and libraries of a jar that have no signature, unpacked in a folder; none for a signed jar.
    private fun unsignedEntries(jar: File, folder: File): Map<String, File> = ZipFile(jar).use { zip ->
        if (zip.entries().asSequence().any { it.name.startsWith("META-INF/") && it.name.endsWith(".SF") }) return@use emptyMap<String, File>()
        zip.entries().asSequence()
            .filter { !it.isDirectory && it.name.substringAfterLast('.').lowercase() in setOf("dll", "exe") }
            .mapIndexed { index, entry ->
                val file = File(folder, "$index/${entry.name.substringAfterLast('/')}")
                file.parentFile.mkdirs()
                zip.getInputStream(entry).use { input -> file.outputStream().use { input.copyTo(it) } }
                entry.name to file
            }
            .filter { (_, file) -> isUnsignedPortableExecutable(file) }
            .toMap()
    }

    // Writes the jar again with the entries replaced, next to it, then moves it in its place.
    private fun replaceEntries(jar: File, replaced: Map<String, File>) {
        val written = File(jar.parentFile, "${jar.name}.signed")
        ZipFile(jar).use { zip ->
            ZipOutputStream(written.outputStream().buffered()).use { out ->
                for (entry in zip.entries()) {
                    out.putNextEntry(ZipEntry(entry.name).apply { time = entry.time })
                    val file = replaced[entry.name]
                    if (file != null) file.inputStream().use { it.copyTo(out) } else zip.getInputStream(entry).use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
        Files.move(written.toPath(), jar.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private companion object {
        const val PASSWORD_VARIABLE = "KASH_WINDOWS_SIGNING_PASSWORD"

        // Opens the installer named by KASH_MSI with Windows Installer and commits it, which writes it again.
        const val REWRITE_MSI = "\$installer = New-Object -ComObject WindowsInstaller.Installer; " +
            "\$installer.OpenDatabase(\$env:KASH_MSI, 1).Commit()"

        // Whether a file is a Windows executable or library (a PE file) with no Authenticode signature: the certificate table of its header (the
        // fifth data directory of its optional header) has no size. A file that is not a PE file is not one to sign.
        fun isUnsignedPortableExecutable(file: File): Boolean = RandomAccessFile(file, "r").use { pe ->
            fun u16(at: Long): Int = pe.run { seek(at); read() or (read() shl 8) }
            fun u32(at: Long): Long = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
            if (pe.length() < 0x40 || u16(0) != 0x5A4D) return@use false
            val header = u32(0x3C)
            if (header + 24 > pe.length() || u32(header) != 0x4550L) return@use false
            val optional = header + 24
            val directories = when (u16(optional)) {
                0x10B -> optional + 96
                0x20B -> optional + 112
                else -> return@use false
            }
            val count = u32(directories - 4)
            count <= 4 || u32(directories + 4 * 8 + 4) == 0L
        }
    }
}

fun SignWindowsFiles.signer() {
    jsign.from(configurations.named("jsign"))
    storetype = windowsSigningStoretype
    keystore = windowsSigningKeystore
    alias = windowsSigningAlias
}

// The folder of the application that createDistributable makes, which the installer packages: Compose's packageMsi makes it again from the jars and
// the runtime otherwise, so the executable that is signed would not be the one that is installed.
val windowsAppImage = layout.buildDirectory.dir("compose/binaries/main/app/KaSH")

// Signs what the installer installs: the launcher (KaSH.exe), the libraries of the runtime, Skia's, and the JCEF bundle (jcef.dll, jcef_helper.exe,
// CEF's libcef.dll and the rest), which have no signature, and the ones of the jars (kash_windows.dll).
val signAppImage = tasks.register<SignWindowsFiles>("signAppImage") {
    group = "compose desktop"
    description = "Signs the executables and the libraries of the application that createDistributable makes, for Windows."
    dependsOn("createDistributable")
    outputs.upToDateWhen { false }
    targets.from(windowsAppImage)
    signer()
}

// The installer is made from the folder of the application, signed or not, so that the build that is tested is the one that is signed.
tasks.withType<AbstractJPackageTask>().matching { it.name == "packageMsi" }.configureEach {
    appImage.set(windowsAppImage)
    dependsOn(if (signsForWindows) signAppImage else tasks.named("createDistributable"))
}

val signMsi = tasks.register<SignWindowsFiles>("signMsi") {
    group = "compose desktop"
    description = "Signs the installer that packageMsi makes, and what it installs."
    dependsOn("packageMsi")
    outputs.upToDateWhen { false }
    targets.from(layout.buildDirectory.file("compose/binaries/main/msi/KaSH-${project.version}.msi"))
    signer()
}

// The archive of Linux, as KaTTY's: the folder of the application that createDistributable makes, in a folder named after the version (two archives
// unpacked side by side are two folders), with the permissions of its files, which make its launcher, the runtime's helpers and Chromium's
// `jcef_helper` executable (restoreExecutableBits gave theirs back first). The processor is the one that builds, which JCEF and the runtime are for.
// The archive installs itself (LinuxInstall.kt) and is what the updates of Linux download.
val linuxArchitecture = when (val arch = System.getProperty("os.arch")) {
    "aarch64", "arm64" -> "arm64"
    "amd64", "x86_64" -> "x64"
    else -> arch
}
tasks.register<Tar>("packageTarGz") {
    group = "compose desktop"
    description = "Packages the application that createDistributable makes in a tar.gz archive, for Linux."
    // A value of the task, not of the script, which the configuration cache cannot keep.
    val onLinux = buildsOnLinux
    onlyIf("jpackage only makes the application of the system it runs on") { onLinux }
    dependsOn("createDistributable", restoreExecutableBits)
    // Gradle writes every file of an archive as 0644 by default: the launcher and the helpers would not run. What is executable in the folder is
    // 0755 in the archive, the rest 0644, whatever the umask of the machine that builds.
    eachFile {
        val executable = file.canExecute()
        permissions { unix(if (executable) "0755" else "0644") }
    }
    dirPermissions { unix("0755") }
    from(layout.buildDirectory.dir("compose/binaries/main/app/KaSH")) { into("KaSH-${project.version}") }
    archiveFileName = "KaSH-${project.version}-linux-$linuxArchitecture.tar.gz"
    destinationDirectory = layout.buildDirectory.dir("compose/binaries/main/tar")
    compression = Compression.GZIP
    // The archive of a build is the same bytes whatever the times of its files, in an order that does not depend on the file system.
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

// What JCEF needs of the JDK, given to every JVM that runs the application.
val jcefJvmArgs = listOf(
    // JCEF puts Chromium's native view in the AWT window through the internals of AWT (AWTAccessor, and on macOS its platform window).
    "--add-exports", "java.desktop/sun.awt=ALL-UNNAMED",
    "--add-opens", "java.desktop/sun.awt=ALL-UNNAMED",
    // JCEF loads its native library with System.load, which is restricted: the JVM warns without this flag.
    "--enable-native-access=ALL-UNNAMED",
) + if (!buildsOnMac) emptyList() else listOf(
    // The packages of AWT's macOS platform window, which only macOS's JDK has (the JVM warns about the others).
    "--add-exports", "java.desktop/sun.lwawt=ALL-UNNAMED",
    "--add-exports", "java.desktop/sun.lwawt.macosx=ALL-UNNAMED",
)

// The Java heap of the application, which G1 otherwise keeps at what it once needed: it starts at 1/64 of the memory of the machine, gives back
// only after a collection, and leaves up to 70 % of it free then (a KaSH that had run for an hour kept 64 MB of heap for 22 MB used). A small
// initial heap, a collection every 15 s when nothing else made one (`G1PeriodicGCInterval`, which also gives back what is free), and at most 30 %
// of it free after a collection keep it near what is used, for a collection of a few milliseconds every 15 s at rest. Most of KaSH's memory is
// Chromium's and the pages' drawing, which this does not change. The same settings as KaTTY's.
val heapJvmArgs = listOf("-Xms32m", "-XX:G1PeriodicGCInterval=15000", "-XX:MinHeapFreeRatio=10", "-XX:MaxHeapFreeRatio=30")

compose {
    desktop.application {
        mainClass = "app.kash.MainKt"

        // The run task starts the JVM that runs Gradle unless it is told which one: it has to be the toolchain's, which is the JetBrains Runtime.
        javaHome = javaToolchains.launcherFor {
            languageVersion = JavaLanguageVersion.of(jvmToolchainVersion)
            vendor = JvmVendorSpec.JETBRAINS
        }.get().metadata.installationPath.asFile.absolutePath

        jvmArgs += jcefJvmArgs
        jvmArgs += heapJvmArgs
        // The name of the process in the Dock and the application switcher (⌘Tab), which is `java` otherwise when it is run by Gradle; the
        // packaged application has its bundle's name. The menu bar's name is set in `main` (AppName.kt). A macOS option, which the JVM of
        // another system refuses.
        if (buildsOnMac) jvmArgs += "-Xdock:name=KaSH"

        nativeDistributions {
            appResourcesRootDir.set(layout.buildDirectory.dir("jcef-resources"))
            // What jlink keeps of the JDK beyond Compose's own (`./gradlew :app:suggestRuntimeModules`): java.net.http fetches the sites' icons,
            // java.management gives Hangs.kt the threads' stacks (without it, the packaged application wrote no report of a hang).
            modules("java.instrument", "java.management", "java.net.http", "jdk.unsupported")
            // D-Bus on Linux (dbus-java): the user's id for the bus's EXTERNAL authentication is jdk.security.auth's `UnixSystem`, and the
            // credentials of the Unix domain socket are jdk.net's (KaTTY found them with jdeps). Without them the application could not talk to
            // the desktop.
            modules("jdk.security.auth", "jdk.net")
            // A disk image on macOS and an installer on Windows: each is made on its own system (`packageDistributionForCurrentOS`), for the
            // processor that builds, which is the one the JCEF bundle is built for. Linux's archive is `packageTarGz`, of `createDistributable`.
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "KaSH"
            packageVersion = project.version.toString()
            description = "Your messaging services in one window, each in its own isolated browser"
            vendor = "Kodein Koders"
            jvmArgs += jcefJvmArgs

            windows {
                // For the user who installs it, in their profile (`%LOCALAPPDATA%\KaSH`): no administrator is needed, and KaSH keeps its files in
                // theirs anyway.
                perUserInstall = true
                // An entry in the Start menu, with the name of the application and in no folder of its own.
                menu = true
                menuGroup = ""
                // What tells Windows that an installer of a later version is the same application, which it replaces: never change it.
                upgradeUuid = "8f0b6c2e-5d1a-4e7b-9c3f-2a6d4b8e1f05"
                iconFile.set(layout.buildDirectory.file("icons/KaSH.ico"))
            }

            linux {
                // jpackage puts it in the application's folder (`lib/KaSH.png`), where the installation takes it for the menu entry.
                iconFile.set(linuxIconFile)
            }

            macOS {
                bundleID = "app.kash"
                dockName = "KaSH"
                iconFile.set(layout.buildDirectory.file("icons/KaSH.icns"))
                // The ones of the application, which signJcef gives Chromium's helpers too. The runtime keeps Compose's, which are the JVM's.
                entitlementsFile.set(macEntitlements)
            }
        }
    }
}
