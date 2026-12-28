package com.donnydon.audimax

import android.app.Application
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.playback.MediaItems

@UnstableApi
class AudiMaxApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        MediaItems.appContext = this
        container = AppContainer(this)
    }
}
