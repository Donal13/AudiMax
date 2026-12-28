package com.donnydon.audimax

import android.app.Application
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.data.Backup
import com.donnydon.audimax.data.LibraryRepository
import com.donnydon.audimax.data.db.AudiDatabase
import com.donnydon.audimax.data.library.LibraryScanner
import com.donnydon.audimax.data.settings.SettingsRepository
import com.donnydon.audimax.playback.NowPlaying
import com.donnydon.audimax.playback.PlayerConnection
import com.donnydon.audimax.playback.SleepTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob

/** Hand-wired app-wide objects. One per process. */
@UnstableApi
class AppContainer(app: Application) {
    /** Work that should outlive any screen or service. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainScope = MainScope()

    val db = AudiDatabase.create(app)
    val settings = SettingsRepository(app, scope)
    val library = LibraryRepository(app, db, LibraryScanner(app, db), scope)
    val backup = Backup(db)
    val nowPlaying = NowPlaying()
    val sleepTimer = SleepTimer(app, mainScope) { settings.settings.value }
    val player = PlayerConnection(app, mainScope, nowPlaying, library)
}
