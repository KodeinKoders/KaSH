package app.kash

import app.kash.core.LogFiles
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Path

private val logger = LoggerFactory.getLogger("app.kash.LogFile")

/**
 * Writes what KaSH prints (its log, which slf4j-simple prints to `System.err`, reading it again at each line, and what a library prints) to the
 * log of this launch in [directory] too ([LogFiles]), and still to the console. KaSH.app, which Launch Services opens, prints to nowhere: why a
 * quit took 20 s could not be told.
 *
 * Called once the support directory is locked: a second KaSH, which is refused, would move the first one's log.
 */
internal fun logToFile(directory: Path) {
    val file = try {
        LogFiles.open(directory)
    } catch (e: IOException) {
        logger.error("The log cannot be written to {}", directory, e)
        return
    }
    System.setErr(PrintStream(TeeOutputStream(System.err, file), true, Charsets.UTF_8))
    System.setOut(PrintStream(TeeOutputStream(System.out, file), true, Charsets.UTF_8))
    logger.info("The log of this launch is {}", LogFiles.current(directory))
}

/** Writes to [console] and to [file]; a [file] that fails is not written any more, and [console] still is. */
private class TeeOutputStream(private val console: OutputStream, private val file: OutputStream) : OutputStream() {
    @Volatile
    private var fileFailed = false

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        console.write(b, off, len)
        toFile { file.write(b, off, len) }
    }

    override fun flush() {
        console.flush()
        toFile { file.flush() }
    }

    private fun toFile(action: () -> Unit) {
        if (fileFailed) return
        try {
            action()
        } catch (e: IOException) {
            // Not logged: the log would write to it again.
            fileFailed = true
            console.write("[KaSH: the log file cannot be written any more: $e]\n".toByteArray())
        }
    }
}
