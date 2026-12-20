package xendroid.compose.romm

import xendroid.compose.Application

/** The app with RomM, which lives in the main process: a game's process asks it through the kit's provider. */
class RomMApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (getProcessName() == packageName) RomMLibrary.initialize(this)
    }
}
