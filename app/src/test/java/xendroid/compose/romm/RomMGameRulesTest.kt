package xendroid.compose.romm

import io.github.theprismsystem.romm.RomMFile
import io.github.theprismsystem.romm.RomMGameLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xendroid.compose.data.Game
import xendroid.compose.data.GameFormat

class RomMGameRulesTest {
    private val halo = DiscId("4D5307E6", "699E0227", 1)

    private fun file(id: Long, name: String) = RomMFile(fileId = id, romId = id + 100, filename = name, sizeBytes = 1)

    private fun local(path: String, format: GameFormat = GameFormat.ISO, disc: DiscId? = null) =
        Game(path, "A game", format, titleId = disc?.titleId, mediaId = disc?.mediaId, discNumber = disc?.number ?: 0)

    @Test
    fun takesDiscImages() {
        assertTrue(RomMGameRules.isSupportedFileName("Halo 3.iso"))
        assertTrue(RomMGameRules.isSupportedFileName("Halo 3.ISO"))
        for (name in listOf("Halo 3.zar", "Halo 3.zip", "default.xex", "4D5307E6")) assertFalse(name, RomMGameRules.isSupportedFileName(name))
    }

    @Test
    fun aGameInBothPlacesIsTheOneOnTheDevice() {
        val catalog = listOf(file(1, "Halo 3 (World).iso"), file(2, "Fable II.iso"), file(3, "Ikaruga.iso"), file(4, "Skate 3.iso"))
        val onDevice = listOf(
            local("/games/Halo 3 (World).zar", GameFormat.ZAR),
            local("/games/Fable II/default.xex", GameFormat.XEX_FOLDER),
            local("/games/disc.iso", disc = halo),
        )
        assertEquals(listOf(4L), RomMGameRules.remoteGames(onDevice, catalog, mapOf(3L to halo)).map { it.fileId })
    }

    @Test
    fun aFolderKeepsTheDotsOfItsName() {
        val catalog = listOf(file(1, "Vampire Rain vs. Dark.iso"), file(2, "Vampire Rain vs.iso"))
        val onDevice = listOf(local("/games/Vampire Rain vs. Dark/default.xex", GameFormat.XEX_FOLDER))
        assertEquals(listOf(2L), RomMGameRules.remoteGames(onDevice, catalog, emptyMap()).map { it.fileId })
    }

    @Test
    fun anotherDiscOfTheSameGameStays() {
        val catalog = listOf(file(1, "Disc 2.iso"))
        val onDevice = listOf(local("/games/Disc 1.iso", disc = halo))
        assertEquals(1, RomMGameRules.remoteGames(onDevice, catalog, mapOf(1L to halo.copy(number = 2))).size)
    }

    @Test
    fun gamesOnTheDeviceAreLinkedByNameOrDisc() {
        val catalog = listOf(file(1, "Halo 3 (World).iso"), file(2, "Fable II.iso"))
        val fable = DiscId("4D5307F1", "11111111", 1)
        val onDevice = listOf(
            local("/games/Halo 3 (World).iso", disc = halo),
            local("/games/fable.iso", disc = fable),
            local("/games/unread.iso"),
        )
        assertEquals(
            mapOf("4D5307E6" to RomMGameLink(101, 1, "Halo 3 (World).iso"), "4D5307F1" to RomMGameLink(102, 2, "Fable II.iso")),
            RomMGameRules.links(onDevice, catalog, mapOf(2L to fable)),
        )
    }

    @Test
    fun aDiscWithoutATitleIdIsNone() {
        assertEquals(null, DiscId.of(local("/games/a.iso")))
        assertEquals(null, DiscId.of(local("/games/a.iso", disc = DiscId("00000000", null, 0))))
        assertEquals(halo, DiscId.of(local("/games/a.iso", disc = halo.copy(titleId = "4d5307e6"))))
    }
}
