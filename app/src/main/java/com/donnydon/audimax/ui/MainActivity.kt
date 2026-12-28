package com.donnydon.audimax.ui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.AudiMaxApp
import com.donnydon.audimax.ui.theme.AudiMaxTheme
import com.donnydon.audimax.ui.theme.isDark
import com.donnydon.audimax.widget.WidgetUpdater
import kotlinx.coroutines.flow.MutableStateFlow

@UnstableApi
class MainActivity : ComponentActivity() {
    private val container get() = (application as AudiMaxApp).container
    private val openPlayer = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            openPlayer.value = intent?.action == ACTION_PLAYER
            // Picks up books added since last time. Known files aren't opened again.
            container.library.rescan()
        }
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            val dark = isDark(settings.themeMode)
            DisposableEffect(dark) {
                // The app's theme can differ from the system's, so the bars have to follow the app.
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(style, style)
                onDispose { }
            }
            AudiMaxTheme(settings.themeMode, settings.dynamicColor) {
                AppUi(container, openPlayer)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_PLAYER) openPlayer.value = true
    }

    override fun onStart() {
        super.onStart()
        container.player.connect()
    }

    override fun onStop() {
        container.player.release()
        // Settings and book details may have changed.
        WidgetUpdater.update(this)
        super.onStop()
    }

    companion object {
        private const val ACTION_PLAYER = "audimax.open.player"

        fun playerIntentFor(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_PLAYER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun libraryIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun playerIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0, playerIntentFor(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
