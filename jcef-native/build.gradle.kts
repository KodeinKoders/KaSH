import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.TreeMap
import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(findProperty("jvm.toolchain")!!.toString().toInt())
}

// JetBrains' JCEF is built from the `jcef` submodule, whose commit says which one (`git submodule status`): JetBrains publishes the jar of each
// build, but not the native libraries, and the jar calls them through JNI, so both have to come from the same commit. The commit is one of the
// `dev` branch that has `CefRequestContext.createContext(CefRequestContextSettings, …)`, which gives each environment its own profile on disk.
val jcefDirectory = rootProject.layout.projectDirectory.dir("jcef")

// The system that builds, which is the one that JCEF is built for: macOS, Windows or Linux (the only ones KaSH runs on).
val isWindows = System.getProperty("os.name").startsWith("Windows")
val isMac = System.getProperty("os.name").startsWith("Mac")
val isLinux = System.getProperty("os.name").startsWith("Linux")
val isArm = System.getProperty("os.arch") in setOf("aarch64", "arm64")

// Apache Ant, which JCEF's CMake build runs to compile and package the Java side. Downloaded and checked here rather than asked of the machine:
// Homebrew's `ant` pulls a JDK of its own.
abstract class DownloadAnt : DefaultTask() {
    @get:Input
    abstract val version: Property<String>

    /** The SHA-512 that Apache publishes next to the archive (`apache-ant-<version>-bin.tar.gz.sha512`). */
    @get:Input
    abstract val sha512: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @get:Inject
    abstract val archives: ArchiveOperations

    @TaskAction
    fun download() {
        val name = "apache-ant-${version.get()}-bin.tar.gz"
        val archive = temporaryDir.resolve(name)
        URI("https://archive.apache.org/dist/ant/binaries/$name").toURL().openStream().use { input ->
            archive.outputStream().use { input.copyTo(it) }
        }
        val actual = MessageDigest.getInstance("SHA-512").digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
        check(actual == sha512.get()) { "$name has the SHA-512 $actual, not the expected ${sha512.get()}" }
        files.sync {
            from(archives.tarTree(archive)) {
                // The archive has everything in `apache-ant-<version>/`: the bin directory is at the root of the output.
                eachFile { relativePath = RelativePath(true, *relativePath.segments.drop(1).toTypedArray()) }
                includeEmptyDirs = false
            }
            into(outputDirectory)
        }
    }
}

val downloadAnt = tasks.register<DownloadAnt>("downloadAnt") {
    group = "build"
    description = "Downloads and checks Apache Ant, which the build of JCEF runs."
    version = libs.versions.ant
    sha512 = "c510d744876d8da48dabc9495b023b6ec5284a0f18b40ee50d98ce099e791ca5c73e3cd4c80d3c90d3efc03f9620be43aad0a373ed47198284f7e3373e0db2c3"
    outputDirectory = layout.buildDirectory.dir("tools/ant")
}

// CEF, built with the proprietary codecs (H.264, AAC: the MP4 videos of the services) by github.com/KodeinKoders/BoCEFwPC. The builds that JCEF's
// CMake downloads (JetBrains' or Spotify's) do not have them, so this distribution is put where that CMake looks for it, the directory
// `third_party/cef/cef_binary_<version>_<platform>_minimal` of the submodule, before it runs: CMake downloads nothing when it is there.
// It is only put there whole (extracted next to it, then moved), as CMake would take a half-extracted one for a complete one.
abstract class DownloadCef @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    /** CEF's version, as in the names of the official archives. */
    @get:Input
    abstract val version: Property<String>

    /** CEF's name of the platform: `macosarm64`, `windowsarm64`, `windows64`, `linuxarm64`, `linux64`. */
    @get:Input
    abstract val platform: Property<String>

    /** The SHA-256 of the archive, which BoCEFwPC publishes next to it (`….tar.bz2.sha256`). */
    @get:Input
    abstract val sha256: Property<String>

    /** Where CMake looks for the distribution: `third_party/cef/cef_binary_<version>_<platform>_minimal` in the submodule. */
    @get:OutputDirectory
    abstract val distributionDirectory: DirectoryProperty

    @TaskAction
    fun download() {
        val distribution = distributionDirectory.get().asFile
        val name = "${distribution.name}.tar.bz2"
        // The tag of the release is the version, and `+` has to be escaped in the URL.
        val url = "https://github.com/KodeinKoders/BoCEFwPC/releases/download/${version.get()}/$name".replace("+", "%2B")
        val archive = temporaryDir.resolve(name)
        logger.lifecycle("Downloading $url")
        URI(url).toURL().openStream().use { input -> archive.outputStream().use { input.copyTo(it) } }
        val digest = MessageDigest.getInstance("SHA-256")
        archive.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        check(actual == sha256.get()) { "$name has the SHA-256 $actual, not the expected ${sha256.get()}" }
        // The system's tar (macOS's keeps the modes and the links of the framework; Windows' is bsdtar too, and reads bzip2; Linux's is GNU tar,
        // which reads bzip2 with the `bzip2` program of the system). The archive has
        // everything in `<its name>/`. What is deleted here is deleted without following a link (`rm -rf`, or Path's deleteRecursively), never
        // with File's deleteRecursively, which follows them (see AGENTS.md › Running the app).
        val extracted = temporaryDir.resolve("extracted")
        delete(extracted)
        extracted.mkdirs()
        // Windows' own tar (System32), not the one of Git for Windows or MSYS2 that the PATH may have first, which takes `C:` for a remote host.
        val tar = if (isWindows) System.getenv("SystemRoot").orEmpty().ifEmpty { "C:\\Windows" } + "\\System32\\tar.exe" else "tar"
        exec.exec { commandLine(tar, "-xjf", archive.absolutePath, "-C", extracted.absolutePath) }
        val root = extracted.resolve(distribution.name)
        // What the build of JCEF needs of the distribution: the framework on macOS, the library on Windows and Linux.
        val library = when {
            isWindows -> "Release/libcef.dll"
            isLinux -> "Release/libcef.so"
            else -> "Release/Chromium Embedded Framework.framework"
        }
        check(root.resolve(library).exists()) { "$name has no $library" }
        // Gradle makes the output directory before the task runs (empty), and an earlier extraction may have left one.
        if (distribution.exists()) delete(distribution)
        check(root.renameTo(distribution)) { "Could not move $root to $distribution" }
        archive.delete()
        extracted.delete()
    }

    /** Deletes [file] and what it has, without following a link. */
    @OptIn(ExperimentalPathApi::class)
    private fun delete(file: File) {
        if (isWindows) {
            if (Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) file.toPath().deleteRecursively()
        } else {
            exec.exec { commandLine("rm", "-rf", file.absolutePath) }
        }
    }

    private val isWindows = System.getProperty("os.name").startsWith("Windows")
    private val isLinux = System.getProperty("os.name").startsWith("Linux")
}

val downloadCef = tasks.register<DownloadCef>("downloadCef") {
    group = "build"
    description = "Downloads CEF with the proprietary codecs (KodeinKoders/BoCEFwPC) where the build of JCEF takes it."
    version = libs.versions.cef
    platform = when {
        isMac && isArm -> "macosarm64"
        isWindows && isArm -> "windowsarm64"
        isWindows -> "windows64"
        isLinux && isArm -> "linuxarm64"
        isLinux -> "linux64"
        // BoCEFwPC has no other platform for KaSH (an Intel Mac): add it there (platforms.json) first, then its SHA-256 below.
        else -> error("KaSH has no build of CEF for ${System.getProperty("os.name")} on ${System.getProperty("os.arch")}")
    }
    // By platform, as BoCEFwPC's release of the version publishes them. To change with the version.
    sha256 = platform.map {
        mapOf(
            "macosarm64" to "e1160e61c9ccc420119bdad2a97c6b16f0bdfdbbac70b4c68de362e8bd72f01f",
            "windowsarm64" to "b7ae4fe52a346a51fbdda4a9236d6b9026e2d2d48966b0556c5d3b541ff7d633",
            "windows64" to "f1fe69e5a296fef63e5775aa3145295cdfe2d30514f7d20e7ebeb0af35d311da",
            "linuxarm64" to "e6afe421b800a9f8a6937b3c04061cb5ced55848842bb959bd795054dec29f2a",
            "linux64" to "3a99b3f3e0721c00d86ddaa8b47d533b66c5a3d10d7dc86451acc59cb64e823c",
        ).getValue(it)
    }
    distributionDirectory = jcefDirectory.dir(version.zip(platform) { version, platform -> "third_party/cef/cef_binary_${version}_${platform}_minimal" })
}

// Python, which JCEF's CMake build runs (tools/make_version_header.py), on Windows, which has none: the full distribution that python.org publishes
// as a NuGet package (`pythonarm64`, `python` for x64), a zip whose `tools/` is a Python that needs no installation. Not the "embeddable" one,
// which ignores PYTHONPATH (its `._pth` file), and so `sitecustomize.py`. macOS has the Python of the Command Line Tools.
abstract class DownloadPython : DefaultTask() {
    /** The NuGet package: `pythonarm64` or `python`. */
    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    abstract val version: Property<String>

    /** The SHA-256 of the package (`.nupkg`), as it was when it was pinned. */
    @get:Input
    abstract val sha256: Property<String>

    /** Where `python.exe` is, with its `Lib`. */
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @get:Inject
    abstract val archives: ArchiveOperations

    @TaskAction
    fun download() {
        val id = packageName.get()
        val archive = temporaryDir.resolve("$id.${version.get()}.nupkg")
        URI("https://api.nuget.org/v3-flatcontainer/$id/${version.get()}/$id.${version.get()}.nupkg").toURL().openStream().use { input ->
            archive.outputStream().use { input.copyTo(it) }
        }
        val actual = MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
        check(actual == sha256.get()) { "${archive.name} has the SHA-256 $actual, not the expected ${sha256.get()}" }
        files.sync {
            from(archives.zipTree(archive)) {
                include("tools/**")
                eachFile { relativePath = RelativePath(true, *relativePath.segments.drop(1).toTypedArray()) }
                includeEmptyDirs = false
            }
            into(outputDirectory)
        }
        archive.delete()
    }
}

val downloadPython = tasks.register<DownloadPython>("downloadPython") {
    group = "build"
    description = "Downloads and checks the Python that the build of JCEF runs on Windows."
    packageName = if (isArm) "pythonarm64" else "python"
    version = "3.13.17"
    sha256 = if (isArm) "aaa8c60c0adffde214ebd13e19bd79289aedb6452b4883eb08a59592c008456b" else "dce409744b088f94c6e37ba41f8100c384c27e029e843237364c602d30d475e5"
    outputDirectory = layout.buildDirectory.dir("tools/python")
}

// KaSH's fixes to JetBrains' JCEF: the files of `patches/` (made with `git -C jcef diff`), applied to the submodule's checkout before it is built,
// in the order of their names. One that is already applied (`git apply --reverse --check`) is left as it is; one that does not apply any more
// (after the submodule moved) fails the build, and has to be made again or dropped when JetBrains fixed it.
abstract class PatchJcef @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val patches: ConfigurableFileCollection

    /** The submodule's checkout, which the patches change. */
    @get:Internal
    abstract val sourceDirectory: DirectoryProperty

    @TaskAction
    fun patch() {
        val checkout = sourceDirectory.get().asFile.absolutePath
        for (patch in patches.files.sortedBy { it.name }) {
            val apply = { arguments: List<String> ->
                val errors = ByteArrayOutputStream()
                val result = exec.exec {
                    commandLine(listOf("git", "-C", checkout, "apply") + arguments + patch.absolutePath)
                    errorOutput = errors
                    isIgnoreExitValue = true
                }
                result.exitValue to errors.toString()
            }
            if (apply(listOf("--reverse", "--check")).first == 0) continue
            val (exit, errors) = apply(emptyList())
            check(exit == 0) { "${patch.name} does not apply to the jcef submodule:\n$errors" }
            logger.lifecycle("Applied ${patch.name} to the jcef submodule")
        }
    }
}

val patchJcef = tasks.register<PatchJcef>("patchJcef") {
    group = "build"
    description = "Applies KaSH's fixes (jcef-native/patches) to the jcef submodule."
    patches.from(layout.projectDirectory.dir("patches").asFileTree.matching { include("*.patch") })
    sourceDirectory = jcefDirectory
    // Nothing to compare: whether a patch is applied is read from the checkout each time.
    outputs.upToDateWhen { false }
}

// Configures and builds JCEF with CMake and Ninja, as JetBrains' `jb/tools/mac/build.sh` does with Xcode: Ninja only needs the Command Line Tools,
// not Xcode. Only JCEF in the process, on every system (`JCEF_BUILD_ONLY_IN_PROCESS`): JetBrains' out-of-process server, which KaSH does not
// use, would have CMake build Boost, Thrift, OpenSSL and libevent from their sources with vcpkg. CEF's distribution is in the submodule
// (`third_party/cef`, see DownloadCef), which the submodule ignores (`ignore = untracked` in .gitmodules).
abstract class BuildJcef @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    /** What JCEF is built from: the submodule, without what its build downloads and generates in it. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    /** The submodule's checkout, which CMake is pointed to. Not an input as a whole: [sources] is. */
    @get:Internal
    abstract val sourceDirectory: DirectoryProperty

    /** The JDK that compiles the Java side and that the JNI headers are taken from: the toolchain's. */
    @get:Internal
    abstract val javaHome: DirectoryProperty

    /** The JDK's path, which makes the task run again when the JDK changes: [javaHome] is not an input as a whole, which would hash the JDK. */
    @get:Input
    abstract val javaHomePath: Property<String>

    /** Where [DownloadAnt] put Ant. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val antDirectory: DirectoryProperty

    /** Where `sitecustomize.py` is, which makes JCEF's tools take the submodule for a checkout. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val pythonPath: DirectoryProperty

    /** The CEF distribution that [DownloadCef] put where CMake looks for it. Not an input as a whole (hundreds of MB to hash): [cefVersion] is. */
    @get:Internal
    abstract val cefDistribution: DirectoryProperty

    /** CEF's version, which CMake is given (`CEF_VERSION`, which says which distribution it takes). */
    @get:Input
    abstract val cefVersion: Property<String>

    /** The CPU of the build: `arm64` or `x86_64`. */
    @get:Input
    abstract val architecture: Property<String>

    /** Where [DownloadPython] put Python, on Windows only (macOS has the Command Line Tools', Linux the system's). */
    @get:Optional
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val pythonDirectory: DirectoryProperty

    /** The CMake build directory: `native/Release` has libjcef, the helpers and `jcef.jar`. */
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun build() {
        // The toolchain's JDK must not have JCEF: its `jcef` module would win over the `jcef.jar` built here (see JbrToolchainPlugin). Gradle keeps
        // using a `jbrsdk_jcef` that an earlier build downloaded, as it satisfies "the JetBrains Runtime": it has to be deleted to get the right one.
        val jdk = javaHome.get().asFile
        val modules = jdk.resolve("release").takeIf { it.isFile }?.readLines()?.firstOrNull { it.startsWith("MODULES=") }.orEmpty()
        check(!Regex("""[ "]jcef[ "]""").containsMatchIn(modules)) {
            "$jdk has JCEF, and KaSH needs a JetBrains Runtime without it. Delete ${jdk.parentFile.parentFile.parentFile} " +
                "(rm -rf), and Gradle downloads the right one."
        }
        // CMake keeps the paths of the JDK it was configured with (`Java_JAVA_EXECUTABLE`, the JNI headers and libraries…) and fails when it is not
        // there any more ("Java version check failed"), as after a new JetBrains Runtime. The whole file goes, never some of its lines: CMake
        // writes it again, and Ninja rebuilds only what changed.
        val cache = outputDirectory.get().asFile.resolve("CMakeCache.txt")
        val configuredJava = cache.takeIf { it.isFile }
            ?.useLines { lines -> lines.firstOrNull { it.startsWith("Java_JAVA_EXECUTABLE:") } }
            ?.substringAfter('=')
        if (configuredJava != null && !configuredJava.startsWith(jdk.absolutePath)) {
            logger.lifecycle("Deleted the CMake cache of another JDK: $configuredJava")
            check(cache.delete()) { "Could not delete $cache" }
        }
        // A cache of a build that had the out-of-process server keeps vcpkg as CMake's toolchain, which would still install its packages.
        val vcpkgToolchain = cache.takeIf { it.isFile }
            ?.useLines { lines -> lines.any { it.startsWith("CMAKE_TOOLCHAIN_FILE:") && "vcpkg" in it } } == true
        if (vcpkgToolchain) {
            logger.lifecycle("Deleted the CMake cache of a build with the out-of-process server (vcpkg)")
            check(cache.delete()) { "Could not delete $cache" }
        }
        val system = System.getProperty("os.name")
        when {
            system.startsWith("Windows") -> buildOnWindows(jdk)
            system.startsWith("Linux") -> buildOnLinux(jdk)
            else -> buildOnMac()
        }
    }

    /**
     * Builds JCEF on Linux with the system's GCC, CMake and Ninja, as JetBrains' `jb/tools/linux/build_native.sh` does with Make, and Ant's `jar`
     * target, which CMake runs on macOS only, as on Windows. Only JCEF in the process (`JCEF_BUILD_ONLY_IN_PROCESS`), as on the other systems.
     * JCEF's native code includes Xlib's headers (`libx11-dev`).
     */
    private fun buildOnLinux(jdk: File) {
        val path = listOf(antDirectory.get().dir("bin").asFile.absolutePath, System.getenv("PATH") ?: "/usr/bin:/bin").joinToString(":")
        val missing = listOf("cmake", "ninja", "g++", "python3").filter { tool -> path.split(":").none { File(it, tool).canExecute() } }
        check(missing.isEmpty()) {
            "Building JCEF needs ${missing.joinToString()}: sudo apt-get install cmake ninja-build g++ python3 pkg-config libx11-dev (Debian, Ubuntu)"
        }
        val environment = mapOf(
            "PATH" to path,
            "JAVA_HOME" to jdk.absolutePath,
            "PYTHONPATH" to pythonPath.get().asFile.absolutePath,
            // Keeps the bytecode of sitecustomize.py out of the checkout, as on the other systems.
            "PYTHONDONTWRITEBYTECODE" to "1",
            "JCEF_BUILD_ONLY_IN_PROCESS" to "1",
            // What build.xml reads (only for JetBrains' modular SDK, which is not built here).
            "OS" to "linux",
            "TARGET_ARCH" to architecture.get(),
        )
        val buildDirectory = outputDirectory.get().asFile
        exec.exec {
            environment(environment)
            commandLine(
                "cmake", "-G", "Ninja",
                "-S", sourceDirectory.get().asFile.absolutePath,
                "-B", buildDirectory.absolutePath,
                "-DCMAKE_BUILD_TYPE=Release",
                "-DPROJECT_ARCH=${architecture.get()}",
                // Not the one that JCEF's CMakeLists.txt pins: the distribution with the codecs, which is there (see DownloadCef).
                "-DCEF_VERSION=${cefVersion.get()}",
            )
        }
        exec.exec {
            environment(environment)
            commandLine("ninja", "-C", buildDirectory.absolutePath)
        }
        val release = buildDirectory.resolve("native/Release")
        exec.exec {
            environment(environment)
            commandLine(
                antDirectory.get().file("bin/ant").asFile.absolutePath,
                "-buildfile", sourceDirectory.get().asFile.absolutePath,
                "-Dout.path=${release.absolutePath}",
                "jar",
            )
        }
        // The classes that Ant compiled next to the jar, which the bundle must not take for its files (deleted without following a link).
        listOf("org", "com", "manifest", "module-info.class", "jcef-sources.jar").forEach { name ->
            exec.exec { commandLine("rm", "-rf", release.resolve(name).absolutePath) }
        }
    }

    private fun buildOnMac() {
        // What Homebrew installs. The PATH that Gradle has does not always have Homebrew's directory: it is not the one of a shell when the IDE
        // starts Gradle.
        val path = listOf(
            antDirectory.get().dir("bin").asFile.absolutePath,
            "/opt/homebrew/bin",
            "/usr/local/bin",
            System.getenv("PATH") ?: "/usr/bin:/bin",
        ).joinToString(":")
        val missing = listOf("cmake", "ninja").filter { tool ->
            path.split(":").none { File(it, tool).canExecute() }
        }
        check(missing.isEmpty()) { "Building JCEF needs ${missing.joinToString()}: brew install cmake ninja" }
        val environment = mapOf(
            "PATH" to path,
            "JAVA_HOME" to javaHome.get().asFile.absolutePath,
            "PYTHONPATH" to pythonPath.get().asFile.absolutePath,
            // Keeps the bytecode of sitecustomize.py out of the checkout, as on Windows: the Python of the Command Line Tools writes it in
            // ~/Library/Caches, but another one (GitHub's Mac) writes it next to it, and the tree was dirty.
            "PYTHONDONTWRITEBYTECODE" to "1",
            // Keeps tar from adding the `._` files of macOS's extended attributes, as JetBrains' build script does.
            "COPYFILE_DISABLE" to "1",
            // Only JCEF in the process, as on Windows (see BuildJcef).
            "JCEF_BUILD_ONLY_IN_PROCESS" to "1",
        )
        val buildDirectory = outputDirectory.get().asFile
        exec.exec {
            environment(environment)
            commandLine(
                "cmake", "-G", "Ninja",
                "-S", sourceDirectory.get().asFile.absolutePath,
                "-B", buildDirectory.absolutePath,
                "-DCMAKE_BUILD_TYPE=Release",
                // The oldest macOS that JetBrains builds it for.
                "-DCMAKE_OSX_DEPLOYMENT_TARGET=13.0",
                "-DPROJECT_ARCH=${architecture.get()}",
                // Not the one that JCEF's CMakeLists.txt pins: the distribution with the codecs, which is there (see DownloadCef).
                "-DCEF_VERSION=${cefVersion.get()}",
            )
        }
        exec.exec {
            environment(environment)
            commandLine("ninja", "-C", buildDirectory.absolutePath)
        }
    }

    /**
     * Builds JCEF on Windows with Visual Studio's compiler, CMake and Ninja (all three come with its C++ workload: nothing to install beside it), in
     * the environment of its `vcvarsall.bat` for the CPU of the machine, as JetBrains' `jb/tools/windows/build_native.bat` does with the Visual
     * Studio generator. Only JCEF in the process (`JCEF_BUILD_ONLY_IN_PROCESS`), as on macOS. CMake does not run Ant on Windows (only on macOS, for its app bundle): `jcef.jar` is Ant's `jar` target, run
     * here, into the same directory as on macOS.
     */
    private fun buildOnWindows(jdk: File) {
        val arm = architecture.get() == "arm64"
        val vcvars = visualStudio().resolve("VC/Auxiliary/Build/vcvarsall.bat")
        check(vcvars.isFile) { "No $vcvars: building JCEF needs Visual Studio's C++ workload (Desktop development with C++), for ARM64 on an ARM64 machine" }
        // The environment that vcvarsall.bat makes (the compiler, the SDK, Visual Studio's CMake and Ninja on the PATH), read from `set`.
        val output = ByteArrayOutputStream()
        exec.exec {
            commandLine("cmd", "/c", "call \"${vcvars.absolutePath}\" ${if (arm) "arm64" else "x64"} >nul && set")
            standardOutput = output
        }
        val environment = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        output.toString().lineSequence().forEach { line ->
            val equals = line.indexOf('=')
            if (equals > 0) environment[line.substring(0, equals)] = line.substring(equals + 1).trimEnd('\r')
        }
        val pathKey = environment.keys.firstOrNull { it.equals("PATH", ignoreCase = true) } ?: "PATH"
        val python = pythonDirectory.get().asFile
        environment[pathKey] = listOf(antDirectory.get().dir("bin").asFile.absolutePath, python.absolutePath, environment[pathKey].orEmpty()).joinToString(";")
        environment["JAVA_HOME"] = jdk.absolutePath
        environment["PYTHONPATH"] = pythonPath.get().asFile.absolutePath
        // Python would write the bytecode of sitecustomize.py next to it, in the checkout (`python/__pycache__`), which made the tree dirty and
        // the version of a build one more than the commit's (AboutWindowTest failed on the CI).
        environment["PYTHONDONTWRITEBYTECODE"] = "1"
        environment["PYTHON_EXECUTABLE"] = python.resolve("python.exe").absolutePath
        environment["JCEF_BUILD_ONLY_IN_PROCESS"] = "1"
        // What build.xml reads: the module-info for ARM64 (only for JetBrains' modular SDK, which is not built here).
        environment["OS"] = "windows"
        environment["TARGET_ARCH"] = architecture.get()
        // Java looks for a program on its own PATH, not on the one that the process is given: CMake and Ninja are run by their paths.
        val tools = listOf("cmake.exe", "ninja.exe", "cl.exe", "git.exe").associateWith { tool ->
            environment[pathKey].orEmpty().split(";").map { File(it, tool) }.firstOrNull { it.isFile }
        }
        val missing = tools.filterValues { it == null }.keys
        check(missing.isEmpty()) { "Building JCEF needs ${missing.joinToString()} on the PATH of $vcvars (Visual Studio's C++ workload, Git for Windows)" }
        val cmake = tools.getValue("cmake.exe")!!.absolutePath
        val ninja = tools.getValue("ninja.exe")!!.absolutePath
        val buildDirectory = outputDirectory.get().asFile
        exec.exec {
            environment(environment)
            commandLine(
                cmake, "-G", "Ninja",
                "-S", sourceDirectory.get().asFile.absolutePath,
                "-B", buildDirectory.absolutePath,
                "-DCMAKE_BUILD_TYPE=Release",
                "-DPROJECT_ARCH=${architecture.get()}",
                // Not the one that JCEF's CMakeLists.txt pins: the distribution with the codecs, which is there (see DownloadCef).
                "-DCEF_VERSION=${cefVersion.get()}",
            )
        }
        exec.exec {
            environment(environment)
            commandLine(ninja, "-C", buildDirectory.absolutePath)
        }
        val release = buildDirectory.resolve("native/Release")
        exec.exec {
            environment(environment)
            commandLine(
                antDirectory.get().file("bin/ant.bat").asFile.absolutePath,
                "-buildfile", sourceDirectory.get().asFile.absolutePath,
                "-Dout.path=${release.absolutePath}",
                "jar",
            )
        }
        // The classes that Ant compiled next to the jar, which the bundle must not take for its files.
        listOf("org", "com", "manifest", "module-info.class", "jcef-sources.jar").forEach { name ->
            val file = release.resolve(name)
            if (file.isDirectory) file.deleteRecursively() else file.delete()
        }
    }

    /** The latest Visual Studio with the C++ tools for the machine's CPU, as `vswhere` (which its installer has) finds it. */
    private fun visualStudio(): File {
        val vswhere = File(System.getenv("ProgramFiles(x86)") ?: "C:\\Program Files (x86)", "Microsoft Visual Studio/Installer/vswhere.exe")
        check(vswhere.isFile) { "No $vswhere: building JCEF on Windows needs Visual Studio (2022 or later) with its C++ workload" }
        val component = if (architecture.get() == "arm64") "Microsoft.VisualStudio.Component.VC.Tools.ARM64" else "Microsoft.VisualStudio.Component.VC.Tools.x86.x64"
        val output = ByteArrayOutputStream()
        exec.exec {
            commandLine(vswhere.absolutePath, "-latest", "-products", "*", "-requires", component, "-property", "installationPath")
            standardOutput = output
        }
        val path = output.toString().trim()
        check(path.isNotEmpty()) { "No Visual Studio with $component: install Visual Studio's C++ workload, with the tools for this CPU" }
        return File(path)
    }
}

val buildJcef = tasks.register<BuildJcef>("buildJcef") {
    group = "build"
    description = "Builds JetBrains' JCEF (libjcef, its helpers, jcef.jar) from the jcef submodule, with CMake and Ninja."
    sourceDirectory = jcefDirectory
    // Its sources with KaSH's fixes, and CEF where CMake takes it (cefDistribution is internal: no dependency is inferred from it).
    dependsOn(patchJcef, downloadCef)
    sources.from(jcefDirectory.asFileTree.matching {
        // What the build downloads and generates in the submodule, which would make the task run again each time.
        exclude("third_party/cef/cef_binary_*", "third_party/cef/cef_binary_*/**", "third_party/vcpkg/**", "third_party/thrift_compiler/**")
        exclude("native/jcef_version.h", "jcef_build/**", "out/**", "*.tar.gz")
    })
    javaHome = javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(findProperty("jvm.toolchain")!!.toString().toInt())
        vendor = JvmVendorSpec.JETBRAINS
    }.map { it.metadata.installationPath }
    javaHomePath = javaHome.asFile.map { it.absolutePath }
    antDirectory = downloadAnt.flatMap { it.outputDirectory }
    if (isWindows) pythonDirectory = downloadPython.flatMap { it.outputDirectory }
    cefDistribution = downloadCef.flatMap { it.distributionDirectory }
    cefVersion = downloadCef.flatMap { it.version }
    pythonPath = layout.projectDirectory.dir("python")
    architecture = when (val arch = System.getProperty("os.arch")) {
        "aarch64", "arm64" -> "arm64"
        "x86_64", "amd64" -> "x86_64"
        else -> error("JCEF is not built for $arch")
    }
    outputDirectory = layout.buildDirectory.dir("cmake")
}

// The native bundle that JCefAppConfig.getInstance(path, false) loads JCEF from, for CEF in the process: libjcef.dylib, and in `Frameworks/` the
// helpers and the CEF framework, **next to each other**: a helper loads the framework from `../../../Chromium Embedded Framework.framework`, and
// Chromium aborts ("GPU process isn't usable") when it is not there.
// JetBrains' `jcef_native_bundle_mac_*` (`jb/tools/mac/create_bundle.sh`) has the framework inside `Frameworks/cef_server.app` and a symbolic link
// to it next to the helpers. Compose's copy of the resources would follow that link and copy the 220 MB framework twice, so the out-of-process
// server is left out and the framework is where the helpers look: BrowserEngine gives CEF that path (`--framework-dir-path`).
// On Linux, JCefAppConfig loads `libjcef.so` and `libcef.so` from the bundle's root, which is also CEF's resources and locales and the folder of
// `jcef_helper` (its `browser_subprocess_path`): the bundle is CMake's `native/Release`, as on Windows.
// On Windows, JCefAppConfig loads `jcef.dll`, `libcef.dll` and `chrome_elf.dll` from the bundle's root, and Chromium starts `jcef_helper.exe` from
// there (`browser_subprocess_path`); CEF finds its resources (`*.pak`, `icudtl.dat`, the V8 snapshot, `locales/`) and the libraries of its GPU
// process (ANGLE, SwiftShader, DirectX's compilers) next to `libcef.dll`: the bundle is CMake's `native/Release` (where it copied CEF's files),
// without what only linking and debugging use.
val jcefBundle = tasks.register<Sync>("jcefBundle") {
    group = "build"
    description = "Lays out the JCEF native bundle that the application loads JCEF from."
    val release = buildJcef.flatMap { it.outputDirectory }
    if (isWindows) {
        from(release.map { it.dir("native/Release") }) {
            exclude("*.lib", "*.exp", "*.pdb", "*.ilk", "*.jar")
        }
    } else if (isLinux) {
        from(release.map { it.dir("native/Release") }) {
            // chrome-sandbox is the setuid helper of Chromium's sandbox, which JCEF does not use (`no_sandbox`) and an archive cannot install.
            exclude("*.jar", "*.a", "obj/**", "chrome-sandbox")
        }
    } else {
        from(release.map { it.file("native/Release/libjcef.dylib") })
        from(release.map { it.dir("native/Release") }) {
            include("jcef Helper*.app/**")
            into("Frameworks")
        }
        from(release.map { it.dir("native/Release/jcef_app.app/Contents/Frameworks/Chromium Embedded Framework.framework") }) {
            into("Frameworks/Chromium Embedded Framework.framework")
        }
    }
    // CEF's distribution has read-only files (the framework's `gpu_shader_cache.bin`), whose copies a Sync cannot overwrite when CEF changes
    // ("Permission denied"), here and in the copies of the bundle that come after it (the application's resources): each copy is made writable
    // by its owner, its other bits kept (the helpers' executable bit). `permissions { }` would start from the default 644.
    eachFile {
        val mode = permissions.toUnixNumeric()
        if (mode and 0b010_000_000 == 0) permissions { unix(mode or 0b010_000_000) }
    }
    into(layout.buildDirectory.dir("bundle/jcef"))
}

// The bundle, for the application: it is in its resources, from which it is loaded at run time.
configurations.consumable("jcefBundle") {
    outgoing.artifact(jcefBundle.map { it.destinationDir }) { builtBy(jcefBundle) }
}

dependencies {
    // JCEF's Java side, built with the native libraries: `org.cef` is part of the API of the modules that use it.
    api(files(buildJcef.flatMap { it.outputDirectory.file("native/Release/jcef.jar") }).builtBy(buildJcef))
}
