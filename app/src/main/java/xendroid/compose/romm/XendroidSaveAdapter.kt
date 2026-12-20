package xendroid.compose.romm

import io.github.theprismsystem.romm.RomMGameNames
import io.github.theprismsystem.romm.RomMManager
import io.github.theprismsystem.romm.sync.SaveAdapter
import io.github.theprismsystem.romm.sync.SaveMember
import io.github.theprismsystem.romm.sync.SaveTarget
import java.io.File
import kotlinx.coroutines.runBlocking
import xendroid.compose.archive.acquireWithRetry
import xendroid.compose.core.ContentPaths
import xendroid.compose.core.EmulatorRuntime
import xendroid.compose.core.StorageAccess
import xendroid.compose.data.CoverStore
import xendroid.compose.data.ProfileSlots
import xendroid.compose.settings.ConfigStore

/**
 * The saves of who plays as P1 (a target's detail is that profile), for the RomM kit. Save states
 * stay on the device: most of them load only in the session they were made in.
 */
internal object XendroidSaveAdapter : SaveAdapter {
    private const val LEASE_TIMEOUT_MS = 5_000L

    override val emulator = "xendroid"

    override fun target(path: String): SaveTarget? {
        val game = RomMLibrary.knownGame(path) ?: return null
        val titleId = CoverStore.normalize(game.titleId) ?: return null
        val romId = RomMManager.romIdFor(path, titleId) ?: return null
        val nameInRomM = RomMManager.fileForPath(path)?.filename ?: RomMManager.linkFor(path, titleId)?.fileName.orEmpty()
        return SaveTarget(titleId, romId, game.name, RomMGameNames.baseName(nameInRomM).ifEmpty { titleId }, detail = player() ?: return null)
    }

    /** The XUID that signs in as P1 when a game starts. */
    private fun player(): String? {
        EmulatorRuntime.ensureLoaded()
        val config = ConfigStore(RomMManager.context).openLiveSnapshot()
        return try {
            ProfileSlots.normalize(listOf(config.getString(ProfileSlots.SECTION, ProfileSlots.key(0))))[0]
        } finally {
            config.closeDiscard()
        }
    }

    private fun staging(target: SaveTarget) = File(RomMManager.context.cacheDir, "romm-saves/${target.key}")

    private fun saves(target: SaveTarget) = ProfileSaves(ContentPaths.contentRoot(), target.detail, target.key, staging(target))

    override fun load(target: SaveTarget) = saves(target).load()

    /** Under the lease that a running game and every other change of saves in this app takes. */
    override fun store(target: SaveTarget) {
        runBlocking { acquireWithRetry(LEASE_TIMEOUT_MS) { StorageAccess.acquire() } }.use { saves(target).store() }
    }

    override fun saveRoot(target: SaveTarget) = staging(target)

    override fun saveMembers(target: SaveTarget): List<SaveMember> = saves(target).members()

    override fun accepts(target: SaveTarget, entryName: String) = ProfileSaves.accepts(target.key, entryName)
}
