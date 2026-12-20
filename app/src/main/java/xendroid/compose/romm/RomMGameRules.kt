package xendroid.compose.romm

import io.github.theprismsystem.romm.RomMFile
import io.github.theprismsystem.romm.RomMGameLink
import io.github.theprismsystem.romm.RomMGameNames
import io.github.theprismsystem.romm.RomMPaths
import java.io.File
import kotlinx.serialization.Serializable
import xendroid.compose.data.CoverStore
import xendroid.compose.data.Game
import xendroid.compose.data.GameFormat

/** A disc, by its header: what tells a title's discs and versions apart. */
@Serializable
internal data class DiscId(val titleId: String, val mediaId: String? = null, val number: Int = 0) {
    companion object {
        /** [game]'s, or null if its Title ID couldn't be read. */
        fun of(game: Game): DiscId? = CoverStore.normalize(game.titleId)?.let { DiscId(it, game.mediaId, game.discNumber) }
    }
}

/** How the games in RomM join the library. */
internal object RomMGameRules {
    /** The core reads only disc images through the address of another app's (or this kit's) provider. */
    private val EXTENSIONS = setOf("iso")

    fun isSupportedFileName(name: String) = RomMPaths.hasExtension(name, EXTENSIONS)

    /** The name RomM would have the game under, with an extension; an extracted game goes by its folder. */
    private fun fileName(game: Game): String {
        val file = File(game.launchUri)
        return if (game.format == GameFormat.XEX_FOLDER) "${file.parentFile?.name}.xex" else file.name
    }

    /** The games that aren't among those [onDevice]. [discs]: the ones read so far, by RomM's file ID. */
    fun remoteGames(onDevice: List<Game>, catalog: List<RomMFile>, discs: Map<Long, DiscId>): List<RomMFile> {
        val there = onDevice.mapNotNullTo(HashSet()) { DiscId.of(it) }
        return RomMGameNames.remoteGames(onDevice.map(::fileName), catalog).filter { discs[it.fileId] !in there }
    }

    /** The games on the device that RomM has as well, by Title ID. */
    fun links(onDevice: List<Game>, catalog: List<RomMFile>, discs: Map<Long, DiscId>): Map<String, RomMGameLink> {
        val byId = catalog.associateBy { it.fileId }
        val byName = RomMGameNames.links(onDevice.map(::fileName), catalog)
        val byDisc = catalog.sortedByDescending { it.fileId }.mapNotNull { f -> discs[f.fileId]?.let { it to f.fileId } }.toMap()
        return onDevice.mapNotNull { game ->
            val disc = DiscId.of(game) ?: return@mapNotNull null
            val fileId = byName[RomMGameNames.baseName(fileName(game))]?.fileId ?: byDisc[disc] ?: return@mapNotNull null
            val file = byId.getValue(fileId)
            disc.titleId to RomMGameLink(file.romId, file.fileId, file.filename)
        }.toMap()
    }
}
