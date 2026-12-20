package xendroid.compose.romm

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import io.github.theprismsystem.romm.RomMCovers
import io.github.theprismsystem.romm.RomMFile
import io.github.theprismsystem.romm.RomMFileAddress
import io.github.theprismsystem.romm.RomMGameNames
import io.github.theprismsystem.romm.RomMManager
import io.github.theprismsystem.romm.RomMPaths
import io.github.theprismsystem.romm.sync.RomMSaveSync
import io.github.theprismsystem.romm.ui.RomMPlayActivity
import io.github.theprismsystem.romm.ui.RomMSettingsActivity
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import xendroid.compose.MainActivity
import xendroid.compose.R
import xendroid.compose.core.AllFilesAccess
import xendroid.compose.core.EmulatorRuntime
import xendroid.compose.core.GameMetadataSource
import xendroid.compose.data.CoverStore
import xendroid.compose.data.Game
import xendroid.compose.data.GameFormat
import xendroid.compose.data.IconCache

/**
 * This app's side of the RomM library, in its main process. The games in RomM have addresses of the
 * kit's RomMFilesProvider, which the core opens itself. Their discs aren't read for the library,
 * because that takes a connection: a game's is when it starts.
 */
object RomMLibrary {
    private const val TAG = "RomMLibrary"
    private const val DISCS = "romm_discs"
    private const val SCHEME = "romm"

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Emits when the library should be listed again. */
    val changes: SharedFlow<Unit> = _changes

    private val metadata = GameMetadataSource()

    /** Outside a game's process, the core can only open addresses once it was given a context. */
    private val coreWithContext by lazy {
        EmulatorRuntime.ensureLoaded()
        EmulatorRuntime.emulator?.setup_context(RomMManager.context)
    }
    private lateinit var icons: IconCache
    private lateinit var titleCovers: CoverStore
    private val onDevice = ConcurrentHashMap<String, Game>() // by path
    private val covers = ConcurrentHashMap<String, File>() // by address

    private val discStore get() = RomMManager.context.getSharedPreferences(DISCS, Context.MODE_PRIVATE)

    fun initialize(context: Context) {
        System.loadLibrary("romm-kit")
        icons = IconCache(context.cacheDir)
        titleCovers = CoverStore(File(context.filesDir, "covers"))
        RomMSaveSync.install(XendroidSaveAdapter)
        RomMManager.initialize(context, XendroidRomMHost(context))
        RomMManager.scope.launch {
            RomMManager.status.map { isSignedIn }.distinctUntilChanged().drop(1).collect { onLibraryChanged() }
        }
    }

    val isSignedIn: Boolean get() = RomMManager.isInitialized && RomMManager.prefs.hasCredentials

    internal fun onLibraryChanged() {
        _changes.tryEmit(Unit)
    }

    /** Gets the list from RomM again; [changes] emits when it's there. */
    fun refresh() {
        if (!isSignedIn) return
        RomMManager.scope.launch { if (RomMManager.ensureConnected()) RomMManager.refreshLibrary() }
    }

    fun openSettings(context: Context) = context.startActivity(Intent(context, RomMSettingsActivity::class.java))

    // A game's address and the kit's romm:// path

    fun isInRomM(game: Game) = isInRomM(game.launchUri)

    fun isInRomM(launchUri: String) = addressOf(launchUri) != null

    private fun addressOf(launchUri: String) = if (launchUri.startsWith("content://")) RomMFileAddress.of(launchUri.toUri()) else null

    /** What the kit knows a game by: its romm:// path, or for one on the device its own path. */
    fun pathOf(launchUri: String): String = when (val address = addressOf(launchUri)) {
        is RomMFileAddress.Game -> RomMPaths.build(address.fileId, launchUri.toUri().lastPathSegment.orEmpty().substringAfterLast('/'))
        else -> launchUri
    }

    /** The address that opens a game, if [uri] is one of a game in RomM (also romm://, from another app). */
    fun openable(context: Context, uri: Uri): String? = when {
        uri.scheme == SCHEME -> RomMFileAddress.uriOf(context, uri.toString())?.toString()
        isInRomM(uri.toString()) -> uri.toString()
        else -> null
    }

    // The library

    private fun addressOf(file: RomMFile) = RomMFileAddress.uriOf(RomMManager.context, file).toString()

    private fun knownDisc(file: RomMFile): DiscId? = discStore.getString(file.fileId.toString(), null)?.let { stored ->
        runCatching { Json.decodeFromString(DiscId.serializer(), stored) }.getOrNull()
    }

    private fun gameOf(file: RomMFile, name: String): Game {
        val address = addressOf(file)
        val disc = knownDisc(file)
        val icon = IconCache.cacheName(address).takeIf { icons.fileFor(it).isFile }
        return Game(address, name, GameFormat.ISO, icon, disc?.titleId, disc?.mediaId, disc?.number ?: 0)
    }

    /** RomM's games for the library, given those [found] on the device. Blocking. */
    fun games(found: List<Game>): List<Game> {
        found.associateByTo(onDevice) { it.launchUri }
        if (!isSignedIn) return emptyList()
        RomMManager.gamePaths() // reads the stored list if that hasn't happened yet
        val catalog = RomMManager.catalog
        val discs = catalog.mapNotNull { file -> knownDisc(file)?.let { file.fileId to it } }.toMap()
        RomMManager.onGamesScanned(catalog.mapTo(HashSet()) { it.path }, RomMGameRules.links(found, catalog, discs))
        RomMManager.onScanStarted() // ends at once, because the library doesn't read these games
        val names = RomMGameNames.names(catalog)
        return RomMGameRules.remoteGames(found, catalog, discs).map { gameOf(it, names.getValue(it.fileId)) }
    }

    /** Gets RomM's covers of [games]; whether there are new ones. Blocking. */
    fun loadCovers(games: List<Game>): Boolean {
        val found = games.mapNotNull { game ->
            val file = addressOf(game.launchUri)?.let { RomMManager.fileForPath(pathOf(game.launchUri)) }
            RomMCovers.coverFile(file?.romId)?.let { game.launchUri to it }
        }
        return found.count { (address, cover) -> covers.put(address, cover) != cover } > 0
    }

    fun coverOf(game: Game): File? = covers[game.launchUri]

    /** Where the covers are, for the game's process as well. */
    fun coverDirectory(context: Context) = File(XendroidRomMHost.directory(context), "RomM/covers")

    // Starting a game

    /** The way to start [game], an intent for the game's screen: with its saves from RomM first. */
    fun start(context: Context, launchUri: String, game: Intent): Intent =
        if (isSignedIn || isInRomM(launchUri)) RomMPlayActivity.intent(context, pathOf(launchUri), game) else game

    /** Whether the core can read the disc of [game] now. */
    suspend fun canRead(game: Game): Boolean {
        if (!isInRomM(game)) return true
        withContext(Dispatchers.IO) { coreWithContext }
        return RomMManager.ensureConnected()
    }

    /**
     * Whether the player first has to allow access to all files, without which a game's process ends.
     * The library asks for it along with a game folder, which a player with RomM may not have. This
     * opens Android's screen for it.
     */
    fun needsFileAccess(context: Context, launchUri: String): Boolean {
        if (!isInRomM(launchUri) || AllFilesAccess.isGranted(context)) return false
        Toast.makeText(context, R.string.romm_file_access, Toast.LENGTH_LONG).show()
        AllFilesAccess.requestAccess(context)
        return true
    }

    /** The game at [path] with its Title ID, if its disc was read. */
    internal fun knownGame(path: String): Game? {
        val file = RomMManager.fileForPath(path)
        val game = if (file != null) gameOf(file, file.romName ?: RomMGameNames.baseName(file.filename)) else onDevice[path]
        return game?.takeIf { DiscId.of(it) != null }
    }

    /** Reads a game's disc if it wasn't read yet. Blocking. */
    internal fun learnGame(path: String) {
        if (knownGame(path) != null) return
        val file = RomMManager.fileForPath(path) ?: return
        coreWithContext
        val address = addressOf(file)
        val disc = metadata.readXexMetaPath(address, GameFormat.ISO)
        val titleId = CoverStore.normalize(disc?.titleId) ?: return
        discStore.edit { putString(file.fileId.toString(), Json.encodeToString(DiscId.serializer(), DiscId(titleId, disc?.mediaId, disc?.discNumber ?: 0))) }
        disc?.iconPng?.let { png ->
            val icon = icons.fileFor(icons.write(address, png))
            runCatching { titleCovers.rememberExtracted(titleId, icon) }.onFailure { Log.w(TAG, "Keeping the icon of $titleId failed", it) }
        }
        onLibraryChanged()
    }

    /** A game's Title ID, from its disc if that wasn't read yet; null if it can't be. Blocking. */
    suspend fun titleIdOf(game: Game): String? {
        val path = pathOf(game.launchUri)
        if (knownGame(path) == null && RomMManager.ensureConnected()) learnGame(path)
        return knownGame(path)?.titleId
    }

    /** What a shortcut to a game in RomM opens; null for a game on the device. */
    fun shortcut(context: Context, game: Game): Intent? =
        if (isInRomM(game)) Intent(Intent.ACTION_VIEW, pathOf(game.launchUri).toUri(), context, MainActivity::class.java) else null

    // The game's menu

    /** Whether [game]'s menu offers the saves in RomM. */
    fun canPickSaves(game: Game) = isSignedIn && RomMSaveSync.canPick(pathOf(game.launchUri))

    fun pickSaves(context: Context, game: Game) =
        RomMSaveSync.openPicker(pathOf(game.launchUri)) { (context as? FragmentActivity)?.supportFragmentManager }
}
