package app.kash.update

import app.kash.core.UpdateUnavailable
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class RunningBundleTest {
    private val everything: (Path) -> Boolean = { true }

    @Test
    fun theBundleIsTheFolderAboveTheLauncher() {
        val location = locateBundle("/Applications/KaSH.app/Contents/MacOS/KaSH", everything)
        assertEquals(BundleLocation.Installed(Path.of("/Applications/KaSH.app")), location)
        assertEquals(Path.of("/Applications/.KaSH.app.update"), (location as BundleLocation.Installed).staged)
    }

    @Test
    fun anApplicationThatRunsFromGradleIsNotPackaged() {
        assertEquals(BundleLocation.Unavailable(UpdateUnavailable.NOT_PACKAGED), locateBundle(null, everything))
        assertEquals(BundleLocation.Unavailable(UpdateUnavailable.NOT_PACKAGED), locateBundle("", everything))
        assertEquals(BundleLocation.Unavailable(UpdateUnavailable.NOT_PACKAGED), locateBundle("/usr/local/bin/kash", everything))
    }

    @Test
    fun aCopyThatMacOsMovedAsideCannotBeUpdated() {
        val path = "/private/var/folders/x/T/AppTranslocation/1234-5678/d/KaSH.app/Contents/MacOS/KaSH"
        assertEquals(BundleLocation.Unavailable(UpdateUnavailable.TRANSLOCATED), locateBundle(path, everything))
    }

    @Test
    fun aFolderThatCannotBeWrittenCannotBeUpdated() {
        val path = "/Volumes/KaSH/KaSH.app/Contents/MacOS/KaSH"
        assertEquals(BundleLocation.Unavailable(UpdateUnavailable.READ_ONLY), locateBundle(path) { false })
        assertEquals(BundleLocation.Unavailable(UpdateUnavailable.READ_ONLY), locateBundle(path) { it.fileName.toString() == "KaSH.app" })
    }
}
