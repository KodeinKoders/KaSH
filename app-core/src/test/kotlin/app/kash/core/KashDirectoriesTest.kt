package app.kash.core

import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KashDirectoriesTest {
    @Test
    fun profileIsADirectChildOfTheProfilesRoot() {
        val directories = KashDirectories(Paths.get("/tmp/kash"))
        val id = ProfileId.random()
        assertEquals(directories.profiles, directories.profile(id).parent)
        assertEquals(id.value, directories.profile(id).fileName.toString())
    }

    @Test
    fun anIdCannotNameAnotherDirectory() {
        assertFailsWith<IllegalArgumentException> { ProfileId("Default") }
        assertFailsWith<IllegalArgumentException> { ProfileId("env-../x") }
        assertFailsWith<IllegalArgumentException> { ProfileId("envs/env-00000000-0000-0000-0000-000000000000") }
    }

    @Test
    fun aServiceIconIsAFileOfItsDirectoryNamedByTheService() {
        val directories = KashDirectories(Paths.get("/tmp/kash"))
        val id = ServiceId.random()
        assertEquals(directories.serviceIcons.resolve(id.value), directories.serviceIcon(id))
        assertEquals(null, directories.serviceIcon(ServiceId("../state.json")))
        assertEquals(null, directories.serviceIcon(ServiceId("")))
    }

    private val home = Paths.get("home")

    @Test
    fun macOsKeepsItsFilesInApplicationSupport() {
        assertEquals(home.resolve("Library").resolve("Application Support").resolve("KaSH"), KashDirectories.defaultSupport("Mac OS X", home) { null })
    }

    @Test
    fun windowsKeepsItsFilesInTheRoamingFolderNotWhereItIsInstalled() {
        val appData = Paths.get("roaming")
        assertEquals(appData.resolve("KaSH"), KashDirectories.defaultSupport("Windows 11", home) { if (it == "APPDATA") appData.toString() else null })
        assertEquals(home.resolve("AppData").resolve("Roaming").resolve("KaSH"), KashDirectories.defaultSupport("Windows 11", home) { null })
    }

    @Test
    fun otherSystemsFollowXdg() {
        assertEquals(home.resolve(".local").resolve("share").resolve("KaSH"), KashDirectories.defaultSupport("Linux", home) { null })
        assertEquals(Paths.get("data").resolve("KaSH"), KashDirectories.defaultSupport("Linux", home) { if (it == "XDG_DATA_HOME") "data" else null })
    }
}
