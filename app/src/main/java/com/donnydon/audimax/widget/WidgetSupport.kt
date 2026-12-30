package com.donnydon.audimax.widget

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.scale
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.material3.ColorProviders
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.donnydon.audimax.AppContainer
import com.donnydon.audimax.AudiMaxApp
import com.donnydon.audimax.R
import com.donnydon.audimax.data.settings.AppSettings
import com.donnydon.audimax.data.settings.ThemeMode
import com.donnydon.audimax.playback.BookPlayer
import com.donnydon.audimax.playback.PlaybackService
import com.donnydon.audimax.playback.PlayerConnection
import com.donnydon.audimax.playback.await
import com.donnydon.audimax.ui.theme.Dark
import com.donnydon.audimax.ui.theme.Light
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import java.io.File

/** Coalesces widget refresh requests so bursts of player events cause one redraw. */
@OptIn(FlowPreview::class)
@UnstableApi
object WidgetUpdater {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val requests = MutableSharedFlow<Context>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        scope.launch {
            requests.debounce(250).collect {
                runCatching { PlayerWidget().updateAll(it) }
                runCatching { RecentWidget().updateAll(it) }
            }
        }
    }

    fun update(context: Context) {
        requests.tryEmit(context.applicationContext)
    }
}

object WidgetArt {
    private val cache = LruCache<String, Bitmap>(12)

    suspend fun load(path: String?, sizePx: Int): Bitmap? {
        if (path == null) return null
        val key = "$path@$sizePx"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            if (!File(path).exists()) return@withContext null
            val full = BitmapFactory.decodeFile(path) ?: return@withContext null
            val scale = sizePx.toFloat() / minOf(full.width, full.height)
            val small = if (scale >= 1f) full else
                full.scale((full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1))
            small.also { cache.put(key, it) }
        }
    }
}

internal val Context.container: AppContainer get() = (applicationContext as AudiMaxApp).container

/** Runs commands against the playback service from a widget tap. */
@UnstableApi
object WidgetCommands {
    suspend fun run(context: Context, block: suspend (AppContainer, BookPlayer) -> Unit) {
        withContext(Dispatchers.Main) {
            val app = context.applicationContext
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            val controller = MediaController.Builder(app, token).buildAsync().await(app)
            try {
                app.container.nowPlaying.player?.let { block(app.container, it) }
            } finally {
                // Stay bound until the service has moved itself to the foreground; unbinding at
                // once could let it stop before that. Not here, as the next tap is only handled
                // once this one returns.
                app.container.scope.launch(Dispatchers.Main) {
                    delay(HOLD_MS)
                    controller.release()
                }
            }
        }
    }

    private const val HOLD_MS = 3_000L

    /** Loads the last book if the player is empty. Returns false when there is none. */
    suspend fun ensureLoaded(c: AppContainer, p: BookPlayer): Boolean {
        if (p.book != null) return true
        val last = c.settings.current().lastBookId
        val id = last.takeIf { it > 0 && c.db.books().get(it)?.missing == false }
            ?: c.db.books().recent(1).firstOrNull()?.id ?: return false
        val book = c.library.playable(id) ?: return false
        p.open(book, book.book.positionMs)
        p.prepare()
        // The service sets the book's own speed right after this; a new one has to come later.
        yield()
        return true
    }
}

enum class WidgetCommand { PLAY_PAUSE, BACK, FORWARD, PREVIOUS, NEXT, BOOKMARK, SLEEP, SPEED }

@UnstableApi
class CommandAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val command = parameters[COMMAND]?.let { WidgetCommand.valueOf(it) } ?: return
        WidgetCommands.run(context) { c, p ->
            val wasClosed = p.book == null
            if (!WidgetCommands.ensureLoaded(c, p)) return@run
            when (command) {
                WidgetCommand.PLAY_PAUSE -> PlayerConnection.toggle(p)
                WidgetCommand.BACK -> p.skipBack()
                WidgetCommand.FORWARD -> p.skipForward()
                WidgetCommand.PREVIOUS -> p.previousChapter()
                WidgetCommand.NEXT -> p.nextChapter()
                WidgetCommand.SLEEP -> {
                    c.sleepTimer.toggle()
                    // The timer ends with the player, which Android would close again if nothing played.
                    if (wasClosed) PlayerConnection.resume(p)
                }
                WidgetCommand.SPEED -> {
                    val now = p.playbackParameters.speed
                    p.setPlaybackSpeed(SPEEDS.firstOrNull { it > now + 0.01f } ?: SPEEDS.first())
                }
                WidgetCommand.BOOKMARK -> p.book?.let {
                    c.library.addBookmark(it.id, p.bookPositionMs)
                    Toast.makeText(context, R.string.bookmark_added, Toast.LENGTH_SHORT).show()
                }
            }
            WidgetUpdater.update(context)
        }
    }

    companion object {
        val COMMAND = ActionParameters.Key<String>("command")
        private val SPEEDS = listOf(1f, 1.25f, 1.5f, 1.75f, 2f)
    }
}

@UnstableApi
class PlayBookAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[BOOK_ID] ?: return
        WidgetCommands.run(context) { c, p ->
            if (p.book?.id == id) {
                PlayerConnection.toggle(p)
                return@run
            }
            val book = c.library.playable(id) ?: return@run
            p.open(book, book.book.positionMs)
            p.prepare()
            p.play()
        }
    }

    companion object {
        val BOOK_ID = ActionParameters.Key<Long>("book_id")
    }
}

@UnstableApi
internal fun command(c: WidgetCommand): Action =
    actionRunCallback<CommandAction>(actionParametersOf(CommandAction.COMMAND to c.name))

// ---- Shared pieces ---------------------------------------------------------------------------

@Composable
internal fun WidgetCover(
    art: Bitmap?,
    modifier: GlanceModifier,
    iconSize: Dp = 28.dp,
    background: ColorProvider = GlanceTheme.colors.primaryContainer,
    tint: ColorProvider = GlanceTheme.colors.onPrimaryContainer,
) {
    if (art != null) {
        Image(ImageProvider(art), contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Box(modifier = modifier.background(background), contentAlignment = Alignment.Center) {
            Image(
                ImageProvider(R.drawable.ic_widget_book), contentDescription = null,
                colorFilter = ColorFilter.tint(tint),
                modifier = GlanceModifier.size(iconSize),
            )
        }
    }
}

@Composable
internal fun IconButton(
    icon: Int,
    label: String,
    action: Action,
    size: Dp = 44.dp,
    iconSize: Dp = 26.dp,
    background: ColorProvider? = null,
    tint: ColorProvider = GlanceTheme.colors.onSurface,
    /** Small text inside the icon, for the number of seconds to skip. */
    text: String? = null,
) {
    var m = GlanceModifier.size(size).cornerRadius(size / 2).clickable(action).semantics { contentDescription = label }
    // A picture, because colours can't be rounded before Android 12.
    if (background != null) m = m.background(ImageProvider(R.drawable.widget_circle), colorFilter = ColorFilter.tint(background))
    Box(modifier = m, contentAlignment = Alignment.Center) {
        Image(
            ImageProvider(icon), contentDescription = null,
            colorFilter = ColorFilter.tint(tint), modifier = GlanceModifier.size(iconSize),
        )
        if (text != null) {
            Text(
                text = text,
                // It has to stay inside the arrow, however large the listener likes text.
                style = TextStyle(
                    color = tint, fontWeight = FontWeight.Bold,
                    fontSize = (8 / LocalContext.current.resources.configuration.fontScale).sp,
                ),
                // The arrow's circle sits slightly below the middle of the icon.
                modifier = GlanceModifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
internal fun Label(
    text: String,
    size: Int = 12,
    bold: Boolean = false,
    maxLines: Int = 1,
    color: ColorProvider = GlanceTheme.colors.onSurfaceVariant,
    modifier: GlanceModifier = GlanceModifier,
    align: TextAlign = TextAlign.Start,
) {
    Text(
        text = text, maxLines = maxLines, modifier = modifier,
        style = TextStyle(
            color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, textAlign = align,
        ),
    )
}

/** AudiMax's own colours, or the wallpaper's when that is chosen in the settings. */
@Composable
internal fun WidgetTheme(settings: AppSettings, content: @Composable () -> Unit) {
    if (settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        GlanceTheme(content = content)
    } else {
        GlanceTheme(
            colors = ColorProviders(
                light = if (settings.themeMode == ThemeMode.DARK) Dark else Light,
                dark = if (settings.themeMode == ThemeMode.LIGHT) Light else Dark,
            ),
            content = content,
        )
    }
}

/** The widget's background, as see-through as the listener chose. */
@Composable
internal fun widgetBackground(opacity: Int): ColorProvider {
    if (opacity >= 100) return GlanceTheme.colors.widgetBackground
    val solid: Color = GlanceTheme.colors.widgetBackground.getColor(LocalContext.current)
    return ColorProvider(solid.copy(alpha = opacity / 100f))
}
