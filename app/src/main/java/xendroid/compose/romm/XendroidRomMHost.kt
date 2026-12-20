package xendroid.compose.romm

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import io.github.theprismsystem.romm.RomMHost
import io.github.theprismsystem.romm.ui.StreamingStatsPreference
import java.io.File
import xendroid.compose.R

/** What the RomM kit needs from this app. */
internal class XendroidRomMHost(private val context: Context) : RomMHost {
    companion object {
        private const val XBOX_360 = "xbox360"

        /** On the shared storage: the streaming cache can take several gigabytes. */
        fun directory(context: Context): File = context.getExternalFilesDir(null) ?: context.filesDir
    }

    override val tabsBySlug = mapOf(XBOX_360 to XBOX_360)

    override val platformsJson = """["$XBOX_360"]"""

    /** The core reads a disc in blocks of 1 MiB, from several threads. */
    override val engineTuningJson = """{"cache":{"block_size_mib":1.0,"foreground_slots":4,""" +
        """"background_workers":4,"read_ahead":{"maximum_blocks":128},""" +
        """"progressive":{"minimum_open_seconds":5.0,"minimum_read_calls":64}}}"""

    /** A state only fits the run of the game it was made in. */
    override val supportsSaveStates = false

    override val streamingStats = StreamingStatsPreference(context)

    override fun userDirectory(): File = directory(context)

    override fun requestLibraryRescan() = RomMLibrary.onLibraryChanged()

    override fun isSupportedFileName(name: String) = RomMGameRules.isSupportedFileName(name)

    override fun learnGame(path: String) = RomMLibrary.learnGame(path)

    override fun applyTheme(activity: AppCompatActivity) = activity.setTheme(materialTheme(activity))

    override fun materialTheme(context: Context) = R.style.Theme_xendroid_RomM
}
