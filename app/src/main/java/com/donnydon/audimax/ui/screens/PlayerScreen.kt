package com.donnydon.audimax.ui.screens

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.palette.graphics.Palette
import com.donnydon.audimax.data.db.BookmarkEntity
import com.donnydon.audimax.playback.NowPlayingState
import com.donnydon.audimax.playback.PlayableBook
import com.donnydon.audimax.playback.SleepState
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.LocalNav
import com.donnydon.audimax.ui.LocalSnackbar
import com.donnydon.audimax.ui.Routes
import com.donnydon.audimax.ui.components.Cover
import com.donnydon.audimax.ui.components.NoteDialog
import com.donnydon.audimax.ui.components.SkipButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Sheet { NONE, CHAPTERS, SPEED, SLEEP }

@UnstableApi
@Composable
fun PlayerScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val now by container.nowPlaying.state.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle()

    // Opened from a widget or notification with nothing loaded: bring back the last book.
    LaunchedEffect(settings.loaded) {
        if (!settings.loaded || now.book != null) return@LaunchedEffect
        delay(400)
        if (container.nowPlaying.state.value.book != null) return@LaunchedEffect
        val last = settings.lastBookId.takeIf { it > 0 && container.db.books().get(it)?.missing == false }
        if (last == null) nav.popBackStack(Routes.LIBRARY, inclusive = false) else container.player.load(last)
    }
    // The book ended, or was closed.
    var hadBook by remember { mutableStateOf(false) }
    LaunchedEffect(now.book == null) {
        if (now.book != null) hadBook = true else if (hadBook) nav.popBackStack()
    }
    val book = now.book
    if (book == null) {
        Box(Modifier.fillMaxSize())
        return
    }

    var sheet by rememberSaveable { mutableStateOf(Sheet.NONE) }
    var noteFor by remember { mutableStateOf<BookmarkEntity?>(null) }
    val tint = coverColor(book.book.coverPath)
    val background by animateColorAsState(tint ?: MaterialTheme.colorScheme.primaryContainer, label = "cover colour")
    val surface = MaterialTheme.colorScheme.surface

    Box(Modifier.fillMaxSize().background(surface).background(Brush.verticalGradient(0f to background.copy(alpha = 0.55f), 0.65f to Color.Transparent))) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                IconButton({ nav.popBackStack() }) { Icon(Icons.Filled.KeyboardArrowDown, "Close player", Modifier.size(32.dp)) }
                Text(
                    "Speed ${Format.speed(now.speed)}".takeIf { now.speed != 1f }.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                )
                IconButton({ sheet = Sheet.CHAPTERS }) { Icon(Icons.AutoMirrored.Filled.List, "Chapters and bookmarks") }
            }
            val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            val controls: @Composable (Modifier) -> Unit = { m ->
                Controls(now, book, settings.skipBackSec, settings.skipForwardSec, m, { sheet = it }) { noteFor = it }
            }
            if (landscape) {
                Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    BigCover(book, Modifier.weight(0.8f).fillMaxHeight().padding(bottom = 16.dp))
                    controls(Modifier.weight(1.2f).padding(start = 24.dp))
                }
            } else {
                BigCover(book, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp, vertical = 8.dp))
                controls(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp))
            }
        }
    }
    when (sheet) {
        Sheet.CHAPTERS -> ChaptersSheet(book) { sheet = Sheet.NONE }
        Sheet.SPEED -> SpeedSheet(now.speed, settings) { sheet = Sheet.NONE }
        Sheet.SLEEP -> SleepSheet(settings, book.chapters.size > 1) { sheet = Sheet.NONE }
        Sheet.NONE -> Unit
    }
    noteFor?.let { NoteDialog(it) { noteFor = null } }
}

@Composable
private fun BigCover(book: PlayableBook, modifier: Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        Cover(book.book.coverPath, book.book.title, Modifier.size(minOf(maxWidth, maxHeight)), 20.dp)
    }
}

/** A dominant colour of the cover, for the background. */
@Composable
private fun coverColor(path: String?): Color? {
    val color by produceState<Color?>(null, path) {
        value = path?.let {
            withContext(Dispatchers.IO) {
                val bitmap = BitmapFactory.decodeFile(it, BitmapFactory.Options().apply { inSampleSize = 8 }) ?: return@withContext null
                val palette = Palette.from(bitmap).generate()
                (palette.vibrantSwatch ?: palette.dominantSwatch)?.rgb?.let(::Color)
            }
        }
    }
    return color
}

@UnstableApi
@Composable
private fun Controls(
    now: NowPlayingState,
    book: PlayableBook,
    skipBack: Int,
    skipForward: Int,
    modifier: Modifier,
    openSheet: (Sheet) -> Unit,
    addNote: (BookmarkEntity) -> Unit,
) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val player = container.player
    val live by remember { player.positions() }.collectAsStateWithLifecycle(now.positionMs)
    var dragged by remember { mutableStateOf<Float?>(null) }
    val index = book.chapterAt(live)
    val chapter = book.chapters[index]
    val length = chapter.durationMs.coerceAtLeast(1)
    val inChapter = dragged?.let { (it * length).toLong() } ?: (live - chapter.startMs).coerceIn(0, length)
    val position = chapter.startMs + inChapter

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            book.book.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { nav.navigate(Routes.book(book.id)) },
        )
        if (book.book.author.isNotEmpty()) {
            Text(book.book.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        now.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        }
        JumpBack(now.jumpedFromMs)

        if (book.chapters.size > 1) {
            Text(
                chapter.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = "Show chapters") { openSheet(Sheet.CHAPTERS) }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        Slider(
            value = inChapter.toFloat() / length,
            onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let { player.seekTo(chapter.startMs + (it * length).toLong()) }
                dragged = null
            },
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = "Position in chapter"
                stateDescription = "${Format.clock(inChapter)} of ${Format.clock(length)}"
            },
        )
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            val small = MaterialTheme.typography.bodySmall
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            Text(Format.clock(inChapter), style = small, color = muted)
            val left = Format.length(((book.durationMs - position) / now.speed).toLong())
            Text("${Format.percent(position.toFloat() / book.durationMs.coerceAtLeast(1))} of book · $left left", style = small, color = muted)
            Text("-" + Format.clock(length - inChapter), style = small, color = muted)
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            IconButton(player::previousChapter, Modifier.size(48.dp)) { Icon(Icons.Filled.SkipPrevious, "Previous chapter", Modifier.size(32.dp)) }
            SkipButton(skipBack, forward = false, onClick = player::skipBack)
            FilledIconButton({ player.toggle(book.id) }, Modifier.size(76.dp)) {
                Icon(if (now.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (now.isPlaying) "Pause" else "Play", Modifier.size(42.dp))
            }
            SkipButton(skipForward, forward = true, onClick = player::skipForward)
            IconButton(player::nextChapter, Modifier.size(48.dp)) { Icon(Icons.Filled.SkipNext, "Next chapter", Modifier.size(32.dp)) }
        }
        Tools(now, book, openSheet, addNote)
    }
}

/** Offers the way back after a big jump, in case it was a slip of the finger. */
@UnstableApi
@Composable
private fun JumpBack(from: Long?) {
    val container = LocalContainer.current
    LaunchedEffect(from) {
        if (from != null) {
            delay(20_000)
            container.nowPlaying.state.value = container.nowPlaying.state.value.copy(jumpedFromMs = null)
        }
    }
    AnimatedVisibility(from != null) {
        // Keep the text while the chip animates away.
        val shown = remember { from } ?: return@AnimatedVisibility
        AssistChip(
            onClick = { container.player.seekTo(from ?: shown) },
            label = { Text("Back to ${Format.clock(from ?: shown)}") },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Undo, null, Modifier.size(18.dp)) },
        )
    }
}

@UnstableApi
@Composable
private fun Tools(now: NowPlayingState, book: PlayableBook, openSheet: (Sheet) -> Unit, addNote: (BookmarkEntity) -> Unit) {
    val container = LocalContainer.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val sleep by container.sleepTimer.state.collectAsStateWithLifecycle()
    val canSnooze by container.sleepTimer.canSnooze.collectAsStateWithLifecycle()

    if (canSnooze) {
        AssistChip(
            onClick = container.sleepTimer::snooze,
            label = { Text("Still awake? Keep listening") },
            leadingIcon = { Icon(Icons.Filled.Bedtime, null, Modifier.size(18.dp)) },
        )
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
        Tool(Icons.Filled.Speed, Format.speed(now.speed), "Playback speed") { openSheet(Sheet.SPEED) }
        val sleepLabel = when (val s = sleep) {
            SleepState.Off -> "Sleep"
            is SleepState.Countdown -> Format.clock(s.remainingMs)
            is SleepState.Chapters -> if (s.left == 1) "Chapter end" else "${s.left} chapters"
        }
        Tool(if (sleep == SleepState.Off) Icons.Outlined.Bedtime else Icons.Filled.Bedtime, sleepLabel, "Sleep timer", sleep != SleepState.Off) {
            openSheet(Sheet.SLEEP)
        }
        Tool(Icons.Filled.BookmarkAdd, "Bookmark", "Add bookmark") {
            scope.launch {
                val position = container.nowPlaying.player?.bookPositionMs ?: now.positionMs
                val mark = container.library.addBookmark(book.id, position)
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar("Bookmarked at ${Format.clock(position)}", "Add note", duration = SnackbarDuration.Short)
                if (result == SnackbarResult.ActionPerformed) addNote(mark)
            }
        }
    }
}

@Composable
private fun Tool(icon: ImageVector, text: String, label: String, active: Boolean = false, onClick: () -> Unit) {
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = label, onClick = onClick).padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, Modifier.size(26.dp), tint = color)
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, modifier = Modifier.padding(top = 4.dp))
    }
}
