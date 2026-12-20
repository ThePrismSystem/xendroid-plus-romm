package xendroid.compose.romm

import io.github.theprismsystem.romm.sync.SaveMember
import io.github.theprismsystem.romm.sync.SaveSets
import java.io.File
import java.nio.ByteBuffer
import xendroid.compose.saves.SaveHeaders

/**
 * The saves of one title as they travel to other devices. The core keeps them with the profile that
 * played, under its XUID, and every device makes up its own. So they are copied to [staging] without
 * it, and from there to the profile that plays on this device.
 *
 * A save is a folder in `<Title ID>/00000001` and a header in `<Title ID>/Headers/00000001`.
 */
internal class ProfileSaves(contentRoot: File, private val xuid: String, private val titleId: String, private val staging: File) {
    companion object {
        /** XCONTENT_AGGREGATE_DATA::xuid, big endian. The core looks for the save with this profile. */
        private const val XUID_OFFSET = 0x138
        private const val NOBODY = 0L
        private val CONTAINER_MAGIC = setOf("CON ", "LIVE", "PIRS")

        private fun scopes(titleId: String) = listOf("$titleId/${SaveHeaders.SAVE_TYPE}", "$titleId/Headers/${SaveHeaders.SAVE_TYPE}")

        fun accepts(titleId: String, name: String): Boolean =
            SaveSets.isSafeRelative(name) && !name.endsWith('/') && scopes(titleId).any { name.startsWith("$it/") }
    }

    private val profile = File(contentRoot, xuid)

    /** Fails for a folder that can't be read, which would otherwise look like one without saves. */
    private fun files(dir: File) = dir.walkTopDown().onFail { _, error -> throw error }.filter { it.isFile }

    /** Copies the profile's saves to [staging]. */
    fun load() {
        staging.deleteRecursively()
        scopes(titleId).forEach { copy(File(profile, it), File(staging, it), NOBODY) }
    }

    /** Replaces the profile's saves with those in [staging]. */
    fun store() {
        for (scope in scopes(titleId)) {
            val target = File(profile, scope)
            // Beside the target until it is complete.
            val incoming = File(target.parentFile, ".romm-${target.name}")
            incoming.deleteRecursively()
            copy(File(staging, scope), incoming, xuid.toULong(16).toLong())
            target.deleteRecursively()
            if (incoming.exists()) check(incoming.renameTo(target)) { "The save couldn't be put in place" }
        }
    }

    fun members(): List<SaveMember> = scopes(titleId).flatMap { files(File(staging, it)) }
        .map { SaveMember(it.relativeTo(staging).invariantSeparatorsPath, it) }.sortedBy { it.name }

    private fun copy(from: File, to: File, owner: Long) = files(from).forEach { file ->
        val copy = File(to, file.relativeTo(from).path)
        check(copy.parentFile!!.isDirectory || copy.parentFile!!.mkdirs()) { "${copy.parentFile} can't be created" }
        if (file.extension == "header") copy.writeBytes(withOwner(file.readBytes(), owner)) else file.copyTo(copy)
        copy.setLastModified(file.lastModified())
    }

    /** A container's own header, which the core takes too, has no profile in it. */
    private fun withOwner(header: ByteArray, owner: Long): ByteArray {
        if (header.size < SaveHeaders.HEADER_SIZE || String(header, 0, 4, Charsets.ISO_8859_1) in CONTAINER_MAGIC) return header
        ByteBuffer.wrap(header).putLong(XUID_OFFSET, owner)
        return header
    }
}
