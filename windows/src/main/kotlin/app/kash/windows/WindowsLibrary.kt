package app.kash.windows

import org.slf4j.LoggerFactory
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private val logger = LoggerFactory.getLogger("app.kash.windows.WindowsLibrary")

/**
 * kash_windows.dll (`native/kash_windows.cpp`), extracted from the jar to a temporary file and loaded once. Null when it cannot be (not on
 * Windows): what it does is then unavailable.
 */
internal object WindowsLibrary {
    private val linker = Linker.nativeLinker()

    private val lookup: SymbolLookup? by lazy {
        if (!System.getProperty("os.name").startsWith("Windows")) return@lazy null
        try {
            val resource = WindowsLibrary::class.java.getResourceAsStream("kash_windows.dll") ?: error("kash_windows.dll is not in the jar")
            // A DLL that is loaded cannot be deleted while the process runs: the copies of the launches before are, when they are not in use.
            val directory = Files.createDirectories(java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "kash-windows"))
            Files.list(directory).use { files -> files.forEach { runCatching { Files.deleteIfExists(it) } } }
            val file = Files.createTempFile(directory, "kash_windows", ".dll")
            resource.use { Files.copy(it, file, StandardCopyOption.REPLACE_EXISTING) }
            SymbolLookup.libraryLookup(file, Arena.global())
        } catch (e: Throwable) {
            logger.error("Cannot load kash_windows.dll: the notifications of Windows and the login item are unavailable", e)
            null
        }
    }

    fun function(name: String, descriptor: FunctionDescriptor): MethodHandle? =
        lookup?.find(name)?.orElse(null)?.let { linker.downcallHandle(it, descriptor) }

    /** A C function pointer that calls [onCall] with the C string (UTF-8) it is given: kept alive for the whole process. */
    fun stringCallback(onCall: (String) -> Unit): MemorySegment {
        val target = MethodHandles.lookup()
            .findVirtual(StringCallback::class.java, "invoke", MethodType.methodType(Void.TYPE, MemorySegment::class.java))
            .bindTo(StringCallback(onCall))
        return linker.upcallStub(target, FunctionDescriptor.ofVoid(ValueLayout.ADDRESS), Arena.global())
    }

    /** [value] as a C string (UTF-8), in [arena]. */
    fun cString(arena: Arena, value: String): MemorySegment = arena.allocateFrom(value)

    class StringCallback(private val onCall: (String) -> Unit) {
        fun invoke(string: MemorySegment) {
            // An exception that escapes an upcall takes the JVM down.
            try {
                onCall(string.reinterpret(Long.MAX_VALUE).getString(0))
            } catch (e: Throwable) {
                logger.error("A callback of kash_windows failed", e)
            }
        }
    }
}
