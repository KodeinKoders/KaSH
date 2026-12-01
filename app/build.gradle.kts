import org.gradle.jvm.toolchain.JvmVendorSpec
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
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

// The system that builds, which is the one that the application is built and packaged for (the JCEF bundle is built for it): macOS or Windows.
val buildsOnWindows = System.getProperty("os.name").startsWith("Windows")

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

    // Jewel has its own components: the Material ones are not wanted.
    implementation(compose.desktop.currentOs) { exclude(group = "org.jetbrains.compose.material") }

    implementation(libs.compose.foundation)
    implementation(libs.compose.runtime)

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

tasks.test {
    // BuiltInPluginsTest decodes the plugins' icons with Skia, which loads its native library.
    jvmArgs("--enable-native-access=ALL-UNNAMED")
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

// Each system's icon only: the one of macOS is made with its own tools, which Windows does not have.
tasks.withType<AbstractJPackageTask>().configureEach {
    dependsOn(if (buildsOnWindows) windowsIcon else macIcon)
}

// The bundle is a resource of the application, in `jcef/`: Compose copies the directory of the system (`macos/`, `windows/`) into the packaged
// application, and points the run task to it too (`compose.application.resources.dir`). The bundle is built for the machine's system and CPU only.
val jcefResources = tasks.register<Sync>("jcefResources") {
    group = "build"
    description = "Puts the JCEF native bundle in the resources of the application."
    from(jcefBundleFiles) { into(if (buildsOnWindows) "windows/jcef" else "macos/jcef") }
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
    // The bundle is macOS's: Windows names the process by its window.
    if (buildsOnWindows) return@configureEach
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
    source = jcefResources.map { layout.projectDirectory.dir(it.destinationDir.resolve("macos/jcef").absolutePath) }
    target = layout.buildDirectory.dir("compose/binaries/main/app/KaSH.app/Contents/app/resources/jcef")
}
// Windows has no executable bit: its programs are told by their names (`jcef_helper.exe`).
if (!buildsOnWindows) tasks.matching { it.name == "createDistributable" }.configureEach { finalizedBy(restoreExecutableBits) }

// What JCEF needs of the JDK, given to every JVM that runs the application.
val jcefJvmArgs = listOf(
    // JCEF puts Chromium's native view in the AWT window through the internals of AWT (AWTAccessor, and on macOS its platform window).
    "--add-exports", "java.desktop/sun.awt=ALL-UNNAMED",
    "--add-opens", "java.desktop/sun.awt=ALL-UNNAMED",
    // JCEF loads its native library with System.load, which is restricted: the JVM warns without this flag.
    "--enable-native-access=ALL-UNNAMED",
) + if (buildsOnWindows) emptyList() else listOf(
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
        if (!buildsOnWindows) jvmArgs += "-Xdock:name=KaSH"

        nativeDistributions {
            appResourcesRootDir.set(layout.buildDirectory.dir("jcef-resources"))
            // What jlink keeps of the JDK beyond Compose's own (`./gradlew :app:suggestRuntimeModules`): java.net.http fetches the sites' icons,
            // java.management gives Hangs.kt the threads' stacks (without it, the packaged application wrote no report of a hang).
            modules("java.instrument", "java.management", "java.net.http", "jdk.unsupported")
            // A disk image on macOS and an installer on Windows: each is made on its own system (`packageDistributionForCurrentOS`), for the
            // processor that builds, which is the one the JCEF bundle is built for.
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

            macOS {
                bundleID = "app.kash"
                dockName = "KaSH"
                iconFile.set(layout.buildDirectory.file("icons/KaSH.icns"))
            }
        }
    }
}
