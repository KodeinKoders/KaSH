package app.kash.core

import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogFilesTest {
    private val directory = Files.createTempDirectory("kash-logs").resolve("logs")

    private fun launch(text: String) = LogFiles.open(directory).use { it.write(text.toByteArray()) }

    @Test
    fun eachLaunchHasItsOwnLogAndTheOldestAreDeleted() {
        for (n in 0..LogFiles.KEPT + 1) launch("launch $n")
        assertEquals("launch ${LogFiles.KEPT + 1}", LogFiles.current(directory).readText())
        for (n in 1..LogFiles.KEPT) assertEquals("launch ${LogFiles.KEPT + 1 - n}", LogFiles.previous(directory, n).readText())
        assertFalse(LogFiles.previous(directory, LogFiles.KEPT + 1).exists())
    }

    @Test
    fun aLaunchWritesNoMoreThanItsMaximum() {
        LogFiles.open(directory, maxBytes = 10).use { log ->
            log.write("0123456".toByteArray())
            log.write("789abc".toByteArray())
            log.write("more".toByteArray())
        }
        val text = LogFiles.current(directory).readText()
        assertTrue(text.startsWith("0123456789\n[KaSH: the log of this launch reached 10 bytes"), text)
        assertFalse("more" in text)
    }
}
