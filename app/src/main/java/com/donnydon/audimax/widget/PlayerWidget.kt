package com.donnydon.audimax.widget

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.R
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.db.ChapterEntity
import com.donnydon.audimax.playback.SleepState
import com.donnydon.audimax.playback.indexAt
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.MainActivity
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@UnstableApi
class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = PlayerWidget()
}

private class WidgetModel(
    val book: BookEntity?,
    val art: Bitmap?,
    val chapters: List<ChapterEntity>,
    val positionMs: Long,
    val isPlaying: Boolean,
    val speed: Float,
    val sleep: SleepState,
    val skipBack: Int,
    val skipForward: Int,
    val others: List<BookEntity>,
    val otherArt: Map<Long, Bitmap>,
    val opacity: Int,
) {
    val chapterIndex = chapters.indexAt(positionMs)
    val chapter = chapters.getOrNull(chapterIndex)
    val duration = book?.durationMs ?: 0
    /** Books without chapters show progress through the whole book instead. */
    val showsChapter = chapter != null && chapters.size > 1
    val progress: Float = when {
        showsChapter -> (positionMs - chapter!!.startMs).toFloat() / chapter.durationMs.coerceAtLeast(1)
        duration > 0 -> positionMs.toFloat() / duration
        else -> 0f
    }.coerceIn(0f, 1f)
}

/**
 * The player on the home screen. It grows from a cover with a play button to a full player with
 * chapter controls, bookmark, sleep timer and speed, and at its tallest your other open books.
 */
@UnstableApi
class PlayerWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val c = context.container
        c.settings.current()
        provideContent {
            val now by c.nowPlaying.state.collectAsState()
            val settings by c.settings.settings.collectAsState()
            val sleep by c.sleepTimer.state.collectAsState()
            val recent by remember { c.db.books().observeRecent(6) }.collectAsState(emptyList())

            val liveId = now.bookId.takeIf { it > 0 }
            val bookId = liveId ?: settings.lastBookId.takeIf { it > 0 } ?: recent.firstOrNull()?.id
            val book by remember(bookId) { bookId?.let { c.db.books().observe(it) } ?: flowOf(null) }.collectAsState(null)
            val chapters by remember(bookId) {
                bookId?.let { c.db.books().observeChapters(it) } ?: flowOf(emptyList())
            }.collectAsState(emptyList())
            val art by produceState<Bitmap?>(null, book?.coverPath) { value = WidgetArt.load(book?.coverPath, 360) }
            val others = recent.filter { it.id != bookId }.take(5)
            val otherArt by produceState(emptyMap<Long, Bitmap>(), others.map { it.coverPath }) {
                value = others.mapNotNull { b -> WidgetArt.load(b.coverPath, 140)?.let { b.id to it } }.toMap()
            }

            WidgetTheme(settings) {
                Content(
                    WidgetModel(
                        book = book?.takeIf { !it.hidden && !it.missing },
                        art = art,
                        chapters = chapters,
                        positionMs = if (liveId != null) c.nowPlaying.state.value.positionMs else book?.positionMs ?: 0,
                        isPlaying = liveId != null && now.isPlaying,
                        speed = if (liveId != null) now.speed else book?.speed ?: settings.defaultSpeed,
                        sleep = sleep,
                        skipBack = settings.skipBackSec,
                        skipForward = settings.skipForwardSec,
                        others = others,
                        otherArt = otherArt,
                        opacity = settings.widgetOpacity,
                    )
                )
            }
        }
    }
}

@UnstableApi
@Composable
private fun Content(m: WidgetModel) {
    val context = LocalContext.current
    val size = LocalSize.current
    val open = actionStartActivity(
        if (m.book != null) MainActivity.playerIntentFor(context) else MainActivity.libraryIntent(context)
    )
    Box(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(24.dp)
            .background(widgetBackground(m.opacity)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            size.width < 140.dp && size.height < 140.dp -> Tiny(m, open)
            size.width < 140.dp -> Narrow(m, open)
            size.height < 100.dp -> OneRow(m, open)
            else -> Full(m, open)
        }
    }
}

@UnstableApi
@Composable
private fun PlayButton(m: WidgetModel, size: Int) {
    val context = LocalContext.current
    IconButton(
        icon = if (m.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        label = context.getString(if (m.isPlaying) R.string.pause else R.string.play),
        action = command(WidgetCommand.PLAY_PAUSE),
        size = size.dp, iconSize = (size * 0.55f).dp,
        background = GlanceTheme.colors.primary, tint = GlanceTheme.colors.onPrimary,
    )
}

@UnstableApi
@Composable
private fun BackButton(m: WidgetModel, size: Int = 44) {
    val label = LocalContext.current.getString(R.string.skip_back_seconds, m.skipBack)
    IconButton(R.drawable.ic_widget_back, label, command(WidgetCommand.BACK), size.dp, 30.dp, text = "${m.skipBack}")
}

@UnstableApi
@Composable
private fun ForwardButton(m: WidgetModel, size: Int = 44) {
    val label = LocalContext.current.getString(R.string.skip_forward_seconds, m.skipForward)
    IconButton(R.drawable.ic_widget_forward, label, command(WidgetCommand.FORWARD), size.dp, 30.dp, text = "${m.skipForward}")
}

/** One cell: the cover with a play button on it. */
@UnstableApi
@Composable
private fun Tiny(m: WidgetModel, open: androidx.glance.action.Action) {
    Box(modifier = GlanceModifier.fillMaxSize().clickable(open), contentAlignment = Alignment.Center) {
        WidgetCover(m.art, GlanceModifier.fillMaxSize())
        if (m.book != null) PlayButton(m, 44)
    }
}

/** One cell wide but tall. */
@UnstableApi
@Composable
private fun Narrow(m: WidgetModel, open: androidx.glance.action.Action) {
    val width = LocalSize.current.width
    Column(
        modifier = GlanceModifier.fillMaxSize().padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
    ) {
        WidgetCover(m.art, GlanceModifier.size((width - 16.dp).coerceAtLeast(36.dp)).cornerRadius(16.dp).clickable(open))
        if (m.book != null) {
            Spacer(GlanceModifier.height(8.dp))
            PlayButton(m, 48)
            if (LocalSize.current.height > width + 160.dp) {
                BackButton(m)
                ForwardButton(m)
            }
        }
    }
}

@UnstableApi
@Composable
private fun OneRow(m: WidgetModel, open: androidx.glance.action.Action) {
    val size = LocalSize.current
    Row(modifier = GlanceModifier.fillMaxSize().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        WidgetCover(m.art, GlanceModifier.size((size.height - 16.dp).coerceIn(34.dp, 84.dp)).cornerRadius(16.dp).clickable(open))
        Titles(m, GlanceModifier.defaultWeight().padding(horizontal = 10.dp).clickable(open), compact = true)
        if (m.book != null) {
            if (size.width >= 220.dp) BackButton(m, 40)
            PlayButton(m, 44)
            if (size.width >= 270.dp) ForwardButton(m, 40)
        }
    }
}

@UnstableApi
@Composable
private fun Titles(m: WidgetModel, modifier: GlanceModifier, compact: Boolean) {
    val context = LocalContext.current
    Column(modifier = modifier) {
        if (m.book == null) {
            Label(context.getString(R.string.widget_no_book), 15, bold = true, color = GlanceTheme.colors.onSurface)
            Label(context.getString(R.string.widget_no_book_hint))
            return@Column
        }
        val left = context.getString(R.string.time_left, Format.length(((m.duration - m.positionMs) / m.speed).toLong()))
        Label(m.book.title, if (compact) 14 else 16, bold = true, maxLines = if (compact) 1 else 2, color = GlanceTheme.colors.onSurface)
        if (compact) {
            Label(if (m.showsChapter) m.chapter!!.title else left)
        } else {
            if (m.book.author.isNotEmpty()) Label(m.book.author, 13)
            Label(left, 12)
        }
    }
}

@UnstableApi
@Composable
private fun Full(m: WidgetModel, open: androidx.glance.action.Action) {
    val context = LocalContext.current
    val size = LocalSize.current
    val hasBook = m.book != null
    // Rows are added as the height allows: progress, tools, other books.
    val showTools = hasBook && size.height >= 190.dp && size.width >= 200.dp
    val showOthers = hasBook && m.others.isNotEmpty() && size.height >= 300.dp
    val showProgress = hasBook && size.height >= 130.dp
    val used = 24 + (if (hasBook) 52 else 0) + (if (showProgress) 32 else 0) +
        (if (showTools) 48 else 0) + (if (showOthers) 84 else 0)
    val coverSize = (size.height - used.dp).coerceIn(28.dp, minOf(150.dp, size.width * 0.42f))

    Column(modifier = GlanceModifier.fillMaxSize().padding(12.dp)) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().defaultWeight().clickable(open),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetCover(m.art, GlanceModifier.size(coverSize).cornerRadius(if (coverSize < 64.dp) 8.dp else 16.dp), minOf(28.dp, coverSize * 0.6f))
            Titles(m, GlanceModifier.defaultWeight().padding(start = 12.dp), compact = coverSize < 64.dp)
        }
        if (!hasBook) return@Column

        if (showProgress) {
            Row(modifier = GlanceModifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val name = if (m.showsChapter) m.chapter!!.title else Format.clock(m.positionMs)
                val left = if (m.showsChapter) m.chapter!!.endMs - m.positionMs else m.duration - m.positionMs
                Label(name, 12, modifier = GlanceModifier.defaultWeight())
                Label("-" + Format.clock(left.coerceAtLeast(0)), 12)
            }
            Spacer(GlanceModifier.height(4.dp))
            LinearProgressIndicator(
                progress = m.progress,
                modifier = GlanceModifier.fillMaxWidth().height(5.dp),
                color = GlanceTheme.colors.primary,
                backgroundColor = GlanceTheme.colors.surfaceVariant,
            )
        }

        Row(
            modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
        ) {
            val chapterButtons = m.chapters.size > 1 && size.width >= 240.dp
            val gap = if (size.width >= 320.dp) 12.dp else 4.dp
            if (chapterButtons) {
                IconButton(R.drawable.ic_widget_previous, context.getString(R.string.previous_chapter), command(WidgetCommand.PREVIOUS))
                Spacer(GlanceModifier.width(gap))
            }
            BackButton(m)
            Spacer(GlanceModifier.width(gap))
            PlayButton(m, 48)
            Spacer(GlanceModifier.width(gap))
            ForwardButton(m)
            if (chapterButtons) {
                Spacer(GlanceModifier.width(gap))
                IconButton(R.drawable.ic_widget_next, context.getString(R.string.next_chapter), command(WidgetCommand.NEXT))
            }
        }

        if (showTools) Tools(m)
        if (showOthers) Others(m)
    }
}

@UnstableApi
@Composable
private fun Tools(m: WidgetModel) {
    val context = LocalContext.current
    val sleepText = when (val s = m.sleep) {
        SleepState.Off -> null
        is SleepState.Countdown -> "${(s.remainingMs + 59_999) / 60_000}m"
        is SleepState.Chapters -> if (s.left == 1) "Ch." else "${s.left} ch."
    }
    Row(modifier = GlanceModifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Tool(GlanceModifier.defaultWeight(), context.getString(R.string.add_bookmark), WidgetCommand.BOOKMARK, R.drawable.ic_widget_bookmark)
        Spacer(GlanceModifier.width(8.dp))
        Tool(
            GlanceModifier.defaultWeight(),
            context.getString(if (sleepText != null) R.string.sleep_timer_off else R.string.sleep_timer),
            WidgetCommand.SLEEP,
            if (sleepText != null) R.drawable.ic_sleep_on else R.drawable.ic_sleep,
            text = sleepText, active = sleepText != null,
        )
        Spacer(GlanceModifier.width(8.dp))
        Tool(GlanceModifier.defaultWeight(), context.getString(R.string.playback_speed), WidgetCommand.SPEED, null, Format.speed(m.speed))
    }
}

@UnstableApi
@Composable
private fun Tool(
    modifier: GlanceModifier,
    label: String,
    command: WidgetCommand,
    icon: Int?,
    text: String? = null,
    active: Boolean = false,
) {
    val colors = GlanceTheme.colors
    val tint = if (active) colors.onPrimary else colors.onSecondaryContainer
    Row(
        modifier = modifier.height(40.dp).cornerRadius(20.dp)
            .background(if (active) colors.primary else colors.secondaryContainer)
            .clickable(command(command))
            .toolSemantics(label),
        horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            androidx.glance.Image(
                androidx.glance.ImageProvider(icon), null,
                colorFilter = androidx.glance.ColorFilter.tint(tint), modifier = GlanceModifier.size(20.dp),
            )
        }
        if (icon != null && text != null) Spacer(GlanceModifier.width(4.dp))
        if (text != null) Label(text, 13, bold = true, color = tint)
    }
}

/** The other books being read, one tap away. */
@UnstableApi
@Composable
private fun Others(m: WidgetModel) {
    val fits = ((LocalSize.current.width - 24.dp) / 68.dp).toInt().coerceIn(1, 5)
    Row(modifier = GlanceModifier.fillMaxWidth().padding(top = 12.dp)) {
        m.others.take(fits).forEach { b ->
            val play = actionRunCallback<PlayBookAction>(actionParametersOf(PlayBookAction.BOOK_ID to b.id))
            Box(modifier = GlanceModifier.padding(end = 8.dp)) {
                WidgetCover(
                    m.otherArt[b.id],
                    GlanceModifier.size(60.dp).cornerRadius(12.dp).clickable(play).toolSemantics(b.title),
                )
            }
        }
    }
}
