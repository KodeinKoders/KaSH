package app.kash

import app.kash.core.KashDirectories
import org.slf4j.LoggerFactory
import java.io.Closeable
import java.nio.file.ClosedWatchServiceException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

private val logger = LoggerFactory.getLogger("app.kash.SingleInstance")

/**
 * One KaSH per support directory, which a second launch brings to the front (Windows: its Start menu entry clicked while it runs), as macOS does
 * with an application that runs. The KaSH that runs watches a file of its support directory ([REQUEST]), which the second one writes before it
 * exits: it does not need a port, nor anything that the user's firewall could refuse.
 */
internal object SingleInstance {
    /** The file that a second KaSH writes to ask the one that runs to come to the front. */
    private const val REQUEST = "kash.activate"

    // How long the second KaSH waits for the first one to answer (it deletes the request) before it says that KaSH is already open.
    private const val ANSWER_MS = 3_000L

    /** Asks the KaSH that runs with [directories] to come to the front: true when it answered. */
    fun activateRunning(directories: KashDirectories): Boolean {
        val request = directories.support.resolve(REQUEST)
        return try {
            Files.writeString(request, ProcessHandle.current().pid().toString())
            val deadline = System.currentTimeMillis() + ANSWER_MS
            while (System.currentTimeMillis() < deadline) {
                if (!Files.exists(request)) return true
                Thread.sleep(50)
            }
            false
        } catch (e: Exception) {
            logger.warn("Could not ask the KaSH that runs to come to the front", e)
            false
        }
    }

    /**
     * Calls [onActivate] on Swing's thread whenever another KaSH asks this one to come to the front (see [activateRunning]), until it is closed.
     */
    fun listen(support: Path, onActivate: () -> Unit): Closeable? = try {
        val request = support.resolve(REQUEST)
        // One left by a second KaSH that this one did not answer (it was not running yet).
        Files.deleteIfExists(request)
        val watch = support.fileSystem.newWatchService()
        support.register(watch, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY)
        thread(isDaemon = true, name = "KaSH-single-instance") {
            try {
                while (true) {
                    val key = watch.take()
                    val asked = key.pollEvents().any { (it.context() as? Path)?.toString() == REQUEST }
                    key.reset()
                    if (asked && runCatching { Files.deleteIfExists(request) }.getOrDefault(false)) {
                        logger.info("Another launch of KaSH asked this one to come to the front")
                        SwingUtilities.invokeLater(onActivate)
                    }
                }
            } catch (_: ClosedWatchServiceException) {
            } catch (_: InterruptedException) {
            }
        }
        watch
    } catch (e: Exception) {
        logger.warn("Cannot listen to the other launches of KaSH", e)
        null
    }
}
