import java.io.ByteArrayOutputStream
import java.util.TreeMap
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(findProperty("jvm.toolchain")!!.toString().toInt())
    explicitApi()
}

// Compiles the C++ of native/ into a DLL, with the compiler of Visual Studio (which JCEF's build needs too), in the environment of its
// `vcvarsall.bat` for the machine's CPU: the notifications of Windows (WinRT's toasts, through C++/WinRT, which the Windows SDK has), the Run key of
// the registry and the windows that a click does not activate have no Java API.
abstract class BuildWindowsLibrary @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    /** The CPU of the build: `arm64` or `x64`. */
    @get:Input
    abstract val architecture: Property<String>

    @get:OutputFile
    abstract val library: RegularFileProperty

    @TaskAction
    fun build() {
        val vcvars = visualStudio().resolve("VC/Auxiliary/Build/vcvarsall.bat")
        check(vcvars.isFile) { "No $vcvars: building KaSH on Windows needs Visual Studio's C++ workload (Desktop development with C++)" }
        // The environment that vcvarsall.bat makes (the compiler, the SDK's headers and libraries), read from `set`.
        val output = ByteArrayOutputStream()
        exec.exec {
            commandLine("cmd", "/c", "call \"${vcvars.absolutePath}\" ${architecture.get()} >nul && set")
            standardOutput = output
        }
        val environment = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        output.toString().lineSequence().forEach { line ->
            val equals = line.indexOf('=')
            if (equals > 0) environment[line.substring(0, equals)] = line.substring(equals + 1).trimEnd('\r')
        }
        val dll = library.get().asFile
        dll.parentFile.mkdirs()
        val objects = temporaryDir.resolve("objects").apply { mkdirs() }
        // Java looks for a program on its own PATH, not on the one that the process is given: the compiler is run by its path.
        val compiler = environment["PATH"].orEmpty().split(";").map { File(it, "cl.exe") }.firstOrNull { it.isFile }
            ?: error("No cl.exe on the PATH of $vcvars: install Visual Studio's C++ workload, with the tools for this CPU")
        exec.exec {
            environment(environment)
            workingDir(objects)
            commandLine(
                listOf(
                    compiler.absolutePath, "/nologo", "/LD", "/O2", "/EHsc", "/std:c++20", "/utf-8", "/W3", "/DUNICODE", "/D_UNICODE",
                    "/Fe${dll.absolutePath}",
                ) + sources.files.map { it.absolutePath } + listOf(
                    "/link", "windowsapp.lib", "advapi32.lib", "user32.lib", "ole32.lib", "shell32.lib", "psapi.lib",
                ),
            )
        }
        // What the linker leaves next to the DLL, which is not a part of it.
        listOf("lib", "exp").forEach { dll.resolveSibling("${dll.nameWithoutExtension}.$it").delete() }
    }

    /** The latest Visual Studio with the C++ tools for [architecture], as `vswhere` (which its installer has) finds it. */
    private fun visualStudio(): File {
        val vswhere = File(System.getenv("ProgramFiles(x86)") ?: "C:\\Program Files (x86)", "Microsoft Visual Studio/Installer/vswhere.exe")
        check(vswhere.isFile) { "No $vswhere: building KaSH on Windows needs Visual Studio (2022 or later) with its C++ workload" }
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

val buildWindowsLibrary = tasks.register<BuildWindowsLibrary>("buildWindowsLibrary") {
    group = "build"
    description = "Compiles kash_windows.dll, the notifications, the login item and the non-activating windows of KaSH on Windows."
    sources.from(layout.projectDirectory.dir("native").asFileTree.matching { include("*.cpp") })
    architecture = when (val arch = System.getProperty("os.arch")) {
        "aarch64", "arm64" -> "arm64"
        "x86_64", "amd64" -> "x64"
        else -> error("KaSH is not built for $arch")
    }
    library = layout.buildDirectory.file("native/kash_windows.dll")
}

// The library is in the jar, next to the classes that load it (WindowsLibrary extracts it). Only built on Windows, which has Visual Studio's
// compiler: elsewhere the jar has none, and every function of this module does nothing (WindowsLibrary finds no library).
if (System.getProperty("os.name").startsWith("Windows")) {
    tasks.processResources {
        from(buildWindowsLibrary) { into("app/kash/windows") }
    }
}

dependencies {
    implementation(libs.slf4j.api)
}
