package com.donnydon.audimax.widget

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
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
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.TextAlign
import androidx.glance.unit.ColorProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.R as SessionR
import com.donnydon.audimax.AppContainer
import com.donnydon.audimax.R
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.db.ChapterEntity
import com.donnydon.audimax.playback.SleepState
import com.donnydon.audimax.playback.indexAt
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.MainActivity
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull

@UnstableApi
class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = PlayerWidget()
}

private class WidgetModel(
    val book: BookEntity?,
    val cover: WidgetBackdrop?,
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
    val chapter = chapters.getOrNull(chapters.indexAt(positionMs))
    val duration = book?.durationMs ?: 0
    /** Books without chapters show progress through the whole book instead. */
    val showsChapter = chapter != null && chapters.size > 1
    val playedMs = if (showsChapter) positionMs - chapter!!.startMs else positionMs
    val leftMs = (if (showsChapter) chapter!!.endMs else duration) - positionMs
    val progress = (playedMs.toFloat() / (playedMs + leftMs).coerceAtLeast(1)).coerceIn(0f, 1f)
    /** For icons on white. */
    val shade = Color(cover?.shade ?: WidgetBackdrop.OWN_SHADE)
}

/**
 * The player on the home screen: the text on the book's cover, the buttons on its main colour. It grows from a play button to a full
 * player with chapter controls, bookmark, sleep timer and speed, and at its tallest your other
 * open books.
 */
@UnstableApi
class PlayerWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val c = context.container
        val books = c.db.books()
        // Read before drawing anything, or the widget would flash empty at every update.
        val firstSettings = c.settings.current()
        val firstRecent = books.recent(RECENT)
        val firstId = c.nowPlaying.state.value.bookId.takeIf { it > 0 }
            ?: firstSettings.lastBookId.takeIf { it > 0 } ?: firstRecent.firstOrNull()?.id
        val firstBook = firstId?.let { books.get(it) }
        val firstChapters = firstId?.let { books.chapters(it) }.orEmpty()
        val firstCover = c.within(COVER_WAIT_MS) { WidgetBackdrop.load(firstBook?.coverPath) }
        val firstArt = c.within(COVER_WAIT_MS) { artOf(firstRecent.othersThan(firstId)) }.orEmpty()

        provideContent {
            val now by c.nowPlaying.state.collectAsState()
            val settings by c.settings.settings.collectAsState()
            val sleep by c.sleepTimer.state.collectAsState()
            val recent by remember { books.observeRecent(RECENT) }.collectAsState(firstRecent)

            val liveId = now.bookId.takeIf { it > 0 }
            val bookId = liveId ?: settings.lastBookId.takeIf { it > 0 } ?: recent.firstOrNull()?.id
            val book by remember(bookId) { bookId?.let { books.observe(it) } ?: flowOf(null) }.collectAsState(firstBook)
            val chapters by remember(bookId) {
                bookId?.let { books.observeChapters(it) } ?: flowOf(emptyList())
            }.collectAsState(firstChapters)
            val shown = book?.takeIf { !it.hidden && !it.missing }
            val cover by produceState(firstCover, shown?.coverPath) {
                if (value?.path != shown?.coverPath) value = WidgetBackdrop.load(shown?.coverPath)
            }
            val others = recent.othersThan(bookId)
            val otherArt by produceState(firstArt, others.map { it.coverPath }) { value = artOf(others) }

            Content(
                WidgetModel(
                    book = shown,
                    cover = cover.takeIf { shown != null },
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

    private fun List<BookEntity>.othersThan(bookId: Long?) = filter { it.id != bookId }.take(RECENT - 1)

    private suspend fun artOf(books: List<BookEntity>): Map<Long, Bitmap> =
        books.mapNotNull { b -> WidgetArt.load(b.coverPath, 140)?.let { b.id to it } }.toMap()

    /** Null when it takes longer. It then carries on, as reading a picture can't be interrupted, and shows up later. */
    private suspend fun <T> AppContainer.within(ms: Long, load: suspend () -> T): T? {
        val loading = scope.async { load() }
        return withTimeoutOrNull(ms) { loading.await() }
    }

    private companion object {
        const val RECENT = 6
        const val COVER_WAIT_MS = 2_000L
    }
}

@UnstableApi
@Composable
private fun Content(m: WidgetModel) {
    val context = LocalContext.current
    val size = LocalSize.current
    val fontScale = context.resources.configuration.fontScale
    val width = size.width.value
    val height = size.height.value
    val plan = m.book?.let { PlayerWidgetPlan(width, height, fontScale, it.title, m.showsChapter, m.others.isNotEmpty()) }
    val open = actionStartActivity(
        if (m.book != null) MainActivity.playerIntentFor(context) else MainActivity.libraryIntent(context)
    )
    Box(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(WidgetBackdrop.CORNER_DP.dp).clickable(open),
        contentAlignment = Alignment.Center,
    ) {
        if (m.opacity > 0) {
            val picture = remember(m.cover, size, plan?.pictureWidth, plan?.pictureHeight, plan?.textTop) {
                WidgetBackdrop.draw(context, m.cover, plan, width, height)
            }
            Image(
                ImageProvider(picture), contentDescription = null, alpha = m.opacity / 100f,
                contentScale = ContentScale.FillBounds, modifier = GlanceModifier.fillMaxSize(),
            )
        }
        when (plan?.layout) {
            null -> NoBook(PlayerWidgetLayout.of(width, height))
            PlayerWidgetLayout.BUTTON -> PlayButton(m, plan.play.dp)
            PlayerWidgetLayout.TOWER -> Tower(m, plan)
            PlayerWidgetLayout.ROW -> OneRow(m, plan)
            PlayerWidgetLayout.STACK -> Stack(m, plan)
            PlayerWidgetLayout.CARD -> Card(m, plan)
        }
    }
}

@Composable
private fun NoBook(layout: PlayerWidgetLayout) {
    val context = LocalContext.current
    val narrow = layout == PlayerWidgetLayout.BUTTON || layout == PlayerWidgetLayout.TOWER
    Column(modifier = GlanceModifier.padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (narrow || layout == PlayerWidgetLayout.CARD) {
            Image(
                ImageProvider(R.drawable.ic_widget_book), contentDescription = context.getString(R.string.widget_no_book),
                colorFilter = ColorFilter.tint(WHITE), modifier = GlanceModifier.size(32.dp),
            )
        }
        if (!narrow) {
            Label(context.getString(R.string.widget_no_book), 15, bold = true, color = WHITE)
            Label(context.getString(R.string.widget_no_book_hint), color = SOFT_WHITE)
        }
    }
}

@UnstableApi
@Composable
private fun Tower(m: WidgetModel, plan: PlayerWidgetPlan) = Column(
    modifier = GlanceModifier.fillMaxSize().padding(bottom = 3.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.Bottom,
) {
    BackButton(m, plan.button.dp)
    PlayButton(m, plan.play.dp)
    ForwardButton(m, plan.button.dp)
}

/** The text with the buttons next to it. */
@UnstableApi
@Composable
private fun OneRow(m: WidgetModel, plan: PlayerWidgetPlan) {
    val wide = LocalSize.current.width >= 300.dp
    Row(modifier = GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Column(GlanceModifier.defaultWeight().padding(start = 14.dp, end = 4.dp)) {
            Title(m, plan)
            if (plan.showDetails) Label(details(m, withTimeLeft = wide), color = SOFT_WHITE)
        }
        Box(
            modifier = GlanceModifier.fillMaxHeight().padding(horizontal = PlayerWidgetPlan.PANEL_SIDE.dp)
                .padding(bottom = if (plan.chaptersBelow) (PlayerWidgetPlan.LINE - 3).dp else 0.dp),
            contentAlignment = Alignment.Center,
        ) { Controls(m, plan) }
    }
    ProgressLine(m)
}

/** The text with the buttons below it. */
@UnstableApi
@Composable
private fun Stack(m: WidgetModel, plan: PlayerWidgetPlan) {
    Column(modifier = GlanceModifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            modifier = GlanceModifier.fillMaxWidth().height(plan.pictureHeight.dp).padding(horizontal = PlayerWidgetPlan.SIDE.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
        ) {
            Title(m, plan, TextAlign.Center)
            if (plan.showDetails) Label(details(m, withTimeLeft = false), color = SOFT_WHITE, align = TextAlign.Center)
        }
        Spacer(GlanceModifier.height(2.dp))
        Controls(m, plan)
    }
    ProgressLine(m)
}

/** The text at the bottom of the cover, with everything else below it. */
@UnstableApi
@Composable
private fun Card(m: WidgetModel, plan: PlayerWidgetPlan) {
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Column(
            modifier = GlanceModifier.fillMaxWidth().height(plan.pictureHeight.dp)
                .padding(horizontal = PlayerWidgetPlan.SIDE.dp).padding(bottom = PlayerWidgetPlan.TEXT_BOTTOM.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Title(m, plan)
            if (plan.showAuthor && m.book!!.author.isNotEmpty()) Label(m.book.author, color = SOFT_WHITE)
            if (plan.showDetails) Label(details(m, withTimeLeft = true), color = SOFT_WHITE)
        }
        Column(modifier = GlanceModifier.fillMaxWidth().padding(horizontal = PlayerWidgetPlan.SIDE.dp)) {
            Box(modifier = GlanceModifier.fillMaxWidth().height(PlayerWidgetPlan.BAR.dp).padding(top = 6.dp)) { Progress(m, 4.dp) }
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
            ) {
                if (plan.showTimes) Label(Format.clock(m.playedMs), color = SOFT_WHITE, modifier = GlanceModifier.defaultWeight())
                Controls(m, plan)
                if (plan.showTimes) {
                    Label("-" + Format.clock(m.leftMs), color = SOFT_WHITE, align = TextAlign.End, modifier = GlanceModifier.defaultWeight())
                }
            }
            if (plan.showTools) Tools(m)
            if (plan.showOthers) Others(m)
        }
    }
}

@Composable
private fun Title(m: WidgetModel, plan: PlayerWidgetPlan, align: TextAlign = TextAlign.Start) =
    Label(m.book!!.title, plan.titleSize, bold = true, maxLines = plan.titleLines, color = WHITE, align = align)

private fun timeLeft(context: Context, m: WidgetModel): String =
    context.getString(R.string.time_left, Format.length(((m.duration - m.positionMs) / m.speed).toLong()))

/** The chapter, or how much is left in the book; both if there's room. */
@Composable
private fun details(m: WidgetModel, withTimeLeft: Boolean): String {
    val left = timeLeft(LocalContext.current, m)
    val chapter = m.chapter?.title.takeIf { m.showsChapter } ?: return left
    return if (withTimeLeft) "$left · $chapter" else chapter
}

@Composable
private fun Progress(m: WidgetModel, height: Dp) = LinearProgressIndicator(
    progress = m.progress, modifier = GlanceModifier.fillMaxWidth().height(height),
    color = WHITE, backgroundColor = TRACK,
)

/** Progress along the bottom edge, for layouts without room for more. */
@Composable
private fun ProgressLine(m: WidgetModel) {
    val low = LocalSize.current.height < 88.dp
    Box(
        modifier = GlanceModifier.fillMaxSize().padding(horizontal = 22.dp).padding(bottom = if (low) 3.dp else 6.dp),
        contentAlignment = Alignment.BottomCenter,
    ) { Progress(m, 3.dp) }
}

/** Skip back, play and skip forward, with the chapter buttons below the skip buttons or around them. */
@UnstableApi
@Composable
private fun Controls(m: WidgetModel, plan: PlayerWidgetPlan) {
    val button = plan.button.dp
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (plan.chaptersBeside) {
            PreviousButton(button)
            Spacer(GlanceModifier.width(plan.gap.dp))
        }
        Column {
            BackButton(m, button)
            if (plan.chaptersBelow) PreviousButton(button)
        }
        Spacer(GlanceModifier.width(plan.gap.dp))
        PlayButton(m, plan.play.dp)
        Spacer(GlanceModifier.width(plan.gap.dp))
        Column {
            ForwardButton(m, button)
            if (plan.chaptersBelow) NextButton(button)
        }
        if (plan.chaptersBeside) {
            Spacer(GlanceModifier.width(plan.gap.dp))
            NextButton(button)
        }
    }
}

@UnstableApi
@Composable
private fun PreviousButton(size: Dp) = IconButton(
    R.drawable.ic_widget_previous, LocalContext.current.getString(R.string.previous_chapter), command(WidgetCommand.PREVIOUS), size, tint = WHITE,
)

@UnstableApi
@Composable
private fun NextButton(size: Dp) = IconButton(
    R.drawable.ic_widget_next, LocalContext.current.getString(R.string.next_chapter), command(WidgetCommand.NEXT), size, tint = WHITE,
)

@UnstableApi
@Composable
private fun PlayButton(m: WidgetModel, size: Dp) = IconButton(
    icon = if (m.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
    label = LocalContext.current.getString(if (m.isPlaying) R.string.pause else R.string.play),
    action = command(WidgetCommand.PLAY_PAUSE),
    size = size, iconSize = size * 0.58f, background = WHITE, tint = ColorProvider(m.shade),
)

@UnstableApi
@Composable
private fun BackButton(m: WidgetModel, size: Dp) {
    val icon = when (m.skipBack) {
        5 -> SessionR.drawable.media3_icon_skip_back_5
        10 -> SessionR.drawable.media3_icon_skip_back_10
        15 -> SessionR.drawable.media3_icon_skip_back_15
        30 -> SessionR.drawable.media3_icon_skip_back_30
        else -> null
    }
    val label = LocalContext.current.getString(R.string.skip_back_seconds, m.skipBack)
    SkipButton(icon, R.drawable.ic_widget_back, m.skipBack, label, command(WidgetCommand.BACK), size)
}

@UnstableApi
@Composable
private fun ForwardButton(m: WidgetModel, size: Dp) {
    val icon = when (m.skipForward) {
        5 -> SessionR.drawable.media3_icon_skip_forward_5
        10 -> SessionR.drawable.media3_icon_skip_forward_10
        15 -> SessionR.drawable.media3_icon_skip_forward_15
        30 -> SessionR.drawable.media3_icon_skip_forward_30
        else -> null
    }
    val label = LocalContext.current.getString(R.string.skip_forward_seconds, m.skipForward)
    SkipButton(icon, R.drawable.ic_widget_forward, m.skipForward, label, command(WidgetCommand.FORWARD), size)
}

/** With the notification's [icon] for this number of seconds, or [plain] with the number written on it if it has none. */
@Composable
private fun SkipButton(icon: Int?, plain: Int, seconds: Int, label: String, action: Action, size: Dp) = IconButton(
    icon ?: plain, label, action, size, minOf(size, 28.dp), tint = WHITE, text = if (icon == null) "$seconds" else null,
)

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
        Tool(m, GlanceModifier.defaultWeight(), context.getString(R.string.add_bookmark), WidgetCommand.BOOKMARK, R.drawable.ic_widget_bookmark)
        Spacer(GlanceModifier.width(8.dp))
        Tool(
            m, GlanceModifier.defaultWeight(),
            context.getString(if (sleepText != null) R.string.sleep_timer_off else R.string.sleep_timer),
            WidgetCommand.SLEEP,
            if (sleepText != null) R.drawable.ic_sleep_on else R.drawable.ic_sleep,
            text = sleepText, active = sleepText != null,
        )
        Spacer(GlanceModifier.width(8.dp))
        Tool(m, GlanceModifier.defaultWeight(), context.getString(R.string.playback_speed), WidgetCommand.SPEED, null, Format.speed(m.speed))
    }
}

@UnstableApi
@Composable
private fun Tool(
    m: WidgetModel,
    modifier: GlanceModifier,
    label: String,
    command: WidgetCommand,
    icon: Int?,
    text: String? = null,
    active: Boolean = false,
) {
    val tint = if (active) ColorProvider(m.shade) else WHITE
    Row(
        modifier = modifier.height(40.dp).cornerRadius(20.dp)
            .background(ImageProvider(R.drawable.widget_pill), alpha = if (active) 1f else 0.2f)
            .clickable(command(command))
            .toolSemantics(label),
        horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Image(ImageProvider(icon), null, colorFilter = ColorFilter.tint(tint), modifier = GlanceModifier.size(20.dp))
        }
        if (icon != null && text != null) Spacer(GlanceModifier.width(4.dp))
        if (text != null) Label(text, 13, bold = true, color = tint)
    }
}

/** The other books being read, one tap away. */
@UnstableApi
@Composable
private fun Others(m: WidgetModel) {
    val fits = ((LocalSize.current.width - (2 * PlayerWidgetPlan.SIDE).dp + 8.dp) / 66.dp).toInt().coerceIn(1, 5)
    Row(modifier = GlanceModifier.fillMaxWidth().padding(top = 10.dp)) {
        m.others.take(fits).forEach { b ->
            val play = actionRunCallback<PlayBookAction>(actionParametersOf(PlayBookAction.BOOK_ID to b.id))
            Box(modifier = GlanceModifier.padding(end = 8.dp)) {
                WidgetCover(
                    m.otherArt[b.id],
                    GlanceModifier.size(58.dp).cornerRadius(12.dp).clickable(play).toolSemantics(b.title),
                    background = TRACK, tint = WHITE,
                )
            }
        }
    }
}

private val WHITE = ColorProvider(Color.White)
private val SOFT_WHITE = ColorProvider(Color.White.copy(alpha = 0.85f))
private val TRACK = ColorProvider(Color.White.copy(alpha = 0.3f))
