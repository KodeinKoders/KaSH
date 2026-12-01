package app.kash.browser

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class RealPathTest {
    private val directory = Files.createTempDirectory("kash-real-path").toRealPath()

    // A symbolic link, or the test is skipped where the system does not let the user make one (Windows, without the developer mode nor an
    // administrator's token: "A required privilege is not held by the client").
    private fun link(at: java.nio.file.Path, target: java.nio.file.Path): java.nio.file.Path = try {
        Files.createSymbolicLink(at, target)
    } catch (e: java.nio.file.FileSystemException) {
        org.junit.Assume.assumeNoException("Symbolic links cannot be made here", e)
        throw e
    }

    @Test
    fun aPathThroughALinkIsTheRealOne() {
        val real = Files.createDirectories(directory.resolve("support"))
        val link = link(directory.resolve("link"), real)
        assertEquals(real.resolve("profiles"), realPath(link.resolve("profiles")))
    }

    @Test
    fun whatDoesNotExistYetIsKeptAfterTheRealPathOfWhatDoes() {
        val real = Files.createDirectories(directory.resolve("root"))
        val link = link(directory.resolve("to-root"), real)
        assertEquals(real.resolve("profiles").resolve("env-1"), realPath(link.resolve("profiles").resolve("env-1")))
    }

    @Test
    fun aRelativePathIsMadeAbsolute() {
        assertEquals(java.nio.file.Paths.get("").toRealPath().resolve("profiles"), realPath(java.nio.file.Paths.get("profiles")))
    }
}
