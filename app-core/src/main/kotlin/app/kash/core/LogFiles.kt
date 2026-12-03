package app.kash.core

import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * KaSH's log on disk, in a directory of its own ([KashDirectories.logs]): `kash.log` for this launch, `kash.1.log` for the one before, and so on
 * up to [KEPT] launches before this one. KaSH.app, opened by Launch Services, prints to nowhere: what it logged at a quit that took 20 s was lost.
 *
 * Its content is the log's, which never has what the services show (names, messages, addresses: see AGENTS.md).
 */
public object LogFiles {
    /** How many logs of earlier launches are kept. */
    public const val KEPT: Int = 5

    /** How much one launch writes at most: KaSH can run for weeks, and a log that something fills in a loop would fill the disk. */
    public const val MAX_BYTES: Long = 10L * 1024 * 1024

    /** The log of this launch in [directory]. */
    public fun current(directory: Path): Path = directory.resolve("kash.log")

    /** The log of the [n]th launch before this one in [directory]. */
    public fun previous(directory: Path, n: Int): Path = directory.resolve("kash.$n.log")

    /**
     * Opens the log of a new launch in [directory]: the logs of the launches before move one place back (the oldest of [KEPT] is deleted), and
     * a stream to a new `kash.log` is returned, which writes [maxBytes] at most, then a line that says so, then nothing more.
     *
     * Only once the support directory is locked (one KaSH per directory): a second KaSH that is refused would move the first one's log.
     */
    public fun open(directory: Path, maxBytes: Long = MAX_BYTES): OutputStream {
        Files.createDirectories(directory)
        Files.deleteIfExists(previous(directory, KEPT))
        for (n in KEPT - 1 downTo 1) {
            val from = previous(directory, n)
            if (Files.exists(from)) Files.move(from, previous(directory, n + 1), StandardCopyOption.REPLACE_EXISTING)
        }
        val current = current(directory)
        if (Files.exists(current)) Files.move(current, previous(directory, 1), StandardCopyOption.REPLACE_EXISTING)
        val file = Files.newOutputStream(current, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        return CappedOutputStream(file, maxBytes)
    }
}

/** Writes to [out] up to [maxBytes], then a line that says that the rest is not written, then nothing. */
internal class CappedOutputStream(private val out: OutputStream, private val maxBytes: Long) : OutputStream() {
    private var written = 0L
    private var full = false

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    @Synchronized
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (full) return
        val room = maxBytes - written
        if (len <= room) {
            out.write(b, off, len)
            written += len
        } else {
            out.write(b, off, room.toInt())
            written = maxBytes
            full = true
            out.write("\n[KaSH: the log of this launch reached $maxBytes bytes: the rest is not written]\n".toByteArray())
            out.flush()
        }
    }

    @Synchronized
    override fun flush() = out.flush()

    @Synchronized
    override fun close() = out.close()
}
