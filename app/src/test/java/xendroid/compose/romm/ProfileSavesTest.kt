package xendroid.compose.romm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

class ProfileSavesTest {
    private companion object {
        const val TITLE = "4D5307E6"
        const val MINE = "E03000000A1B2C3D"
        const val OTHER = "E030000001020304"
        const val HEADER_SIZE = 0x148
        const val XUID_AT = 0x138
    }

    @get:Rule val folder = TemporaryFolder()
    private lateinit var content: File
    private lateinit var staging: File

    @Before
    fun setUp() {
        content = folder.newFolder("content")
        staging = File(folder.root, "staging")
    }

    private fun saves(xuid: String) = ProfileSaves(content, xuid, TITLE, staging)

    private fun header(xuid: Long, size: Int = HEADER_SIZE) =
        ByteArray(size) { (it % 7).toByte() }.also { ByteBuffer.wrap(it).putLong(XUID_AT, xuid) }

    private fun write(path: String, bytes: ByteArray, under: File = content) = File(under, path).apply {
        parentFile!!.mkdirs()
        writeBytes(bytes)
    }

    private fun xuidIn(file: File) = ByteBuffer.wrap(file.readBytes()).getLong(XUID_AT)

    @Test
    fun aSaveLeavesWithoutItsProfile() {
        write("$MINE/$TITLE/00000001/Save1/savegame.dat", byteArrayOf(1, 2, 3))
        write("$MINE/$TITLE/Headers/00000001/Save1.header", header(MINE.toULong(16).toLong()))
        saves(MINE).load()

        assertEquals(
            listOf("$TITLE/00000001/Save1/savegame.dat", "$TITLE/Headers/00000001/Save1.header"),
            saves(MINE).members().map { it.name },
        )
        assertEquals(0L, xuidIn(File(staging, "$TITLE/Headers/00000001/Save1.header")))
        assertArrayEquals(byteArrayOf(1, 2, 3), File(staging, "$TITLE/00000001/Save1/savegame.dat").readBytes())
    }

    /** Otherwise it would look like a game without saves, and [ProfileSaves.store] would remove them. */
    @Test
    fun aFolderThatCannotBeReadIsAnError() {
        write("$MINE/$TITLE/00000001/Save1/savegame.dat", byteArrayOf(1, 2, 3))
        val save = File(content, "$MINE/$TITLE/00000001/Save1")
        assumeTrue(save.setReadable(false) && save.list() == null)
        try {
            assertThrows(IOException::class.java) { saves(MINE).load() }
        } finally {
            save.setReadable(true)
        }
    }

    @Test
    fun itArrivesAsTheSaveOfWhoPlaysHere() {
        write("$MINE/$TITLE/00000001/Save1/savegame.dat", byteArrayOf(1, 2, 3))
        write("$MINE/$TITLE/Headers/00000001/Save1.header", header(MINE.toULong(16).toLong()))
        saves(MINE).load()
        saves(OTHER).store()

        val header = File(content, "$OTHER/$TITLE/Headers/00000001/Save1.header")
        assertEquals(OTHER.toULong(16).toLong(), xuidIn(header))
        assertArrayEquals(header(OTHER.toULong(16).toLong()), header.readBytes())
        assertArrayEquals(byteArrayOf(1, 2, 3), File(content, "$OTHER/$TITLE/00000001/Save1/savegame.dat").readBytes())
    }

    @Test
    fun whatTheNewSaveDoesNotHaveGoes() {
        write("$MINE/$TITLE/00000001/Old/savegame.dat", byteArrayOf(9))
        write("$MINE/$TITLE/Headers/00000001/Old.header", header(1))
        write("$MINE/$TITLE/00000002/Dlc/file", byteArrayOf(5))
        write("$TITLE/00000001/New/savegame.dat", byteArrayOf(1), staging)
        saves(MINE).store()

        assertFalse(File(content, "$MINE/$TITLE/00000001/Old").exists())
        assertFalse(File(content, "$MINE/$TITLE/Headers/00000001/Old.header").exists())
        assertTrue(File(content, "$MINE/$TITLE/00000001/New/savegame.dat").isFile)
        assertTrue(File(content, "$MINE/$TITLE/00000002/Dlc/file").isFile)
    }

    @Test
    fun loadingForgetsWhatWasThereBefore() {
        write("$TITLE/00000001/Old/savegame.dat", byteArrayOf(1), staging)
        saves(MINE).load()
        assertEquals(emptyList<String>(), saves(MINE).members().map { it.name })
    }

    @Test
    fun aHeaderOfAnotherKindStaysAsItIs() {
        // The whole header of a container, which says nothing about where it is.
        val container = "CON ".toByteArray() + ByteArray(0x971A)
        write("$MINE/$TITLE/Headers/00000001/Save1.header", container)
        saves(MINE).load()
        assertArrayEquals(container, File(staging, "$TITLE/Headers/00000001/Save1.header").readBytes())
        saves(OTHER).store()
        assertArrayEquals(container, File(content, "$OTHER/$TITLE/Headers/00000001/Save1.header").readBytes())
    }

    @Test
    fun onlyTheSavesOfTheTitleAreAccepted() {
        for (name in listOf("$TITLE/00000001/Save1/a", "$TITLE/Headers/00000001/Save1.header")) assertTrue(name, ProfileSaves.accepts(TITLE, name))
        for (name in listOf(
            "$TITLE/00000002/Dlc/a", "41560855/00000001/Save1/a", "$TITLE/00000001/", "$TITLE/00000001/../../x", "/$TITLE/00000001/a", "manifest.json",
        )) assertFalse(name, ProfileSaves.accepts(TITLE, name))
    }
}
