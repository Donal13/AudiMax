package com.donnydon.audimax.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.data.settings.AppSettings
import com.donnydon.audimax.playback.PlayableBook
import com.donnydon.audimax.playback.SleepState
import com.donnydon.audimax.playback.indexAt
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.components.BookmarkRow
import com.donnydon.audimax.ui.components.ChapterRow
import com.donnydon.audimax.ui.components.SwitchRow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@UnstableApi
@Composable
fun ChaptersSheet(book: PlayableBook, onDismiss: () -> Unit) {
    val container = LocalContainer.current
    val bookmarks by remember(book.id) { container.db.bookmarks().observeForBook(book.id) }.collectAsStateWithLifecycle(emptyList())
    val current = remember { book.chapterAt(container.nowPlaying.player?.bookPositionMs ?: 0) }
    var tab by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 3).coerceAtLeast(0))
    fun go(ms: Long) {
        container.player.play(book.id, ms)
        onDismiss()
    }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        PrimaryTabRow(tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text("Chapters") }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
            Tab(tab == 1, { tab = 1 }, text = { Text("Bookmarks (${bookmarks.size})") }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(min = 320.dp, max = 560.dp).navigationBarsPadding(), if (tab == 0) list else rememberLazyListState()) {
            if (tab == 0) {
                itemsIndexed(book.chapters) { i, c -> ChapterRow(i, c, i == current, i < current) { go(c.startMs) } }
            } else {
                if (bookmarks.isEmpty()) item { Text("No bookmarks in this book yet.", Modifier.padding(32.dp)) }
                itemsIndexed(bookmarks, key = { _, b -> b.id }) { _, b ->
                    BookmarkRow(b, book.chapters.getOrNull(book.chapters.indexAt(b.positionMs))?.title) { go(b.positionMs) }
                }
            }
        }
    }
}

@UnstableApi
@Composable
fun SpeedSheet(speed: Float, settings: AppSettings, onDismiss: () -> Unit) {
    val container = LocalContainer.current
    // Steps of 0.05, so the numbers stay tidy.
    fun set(v: Float) = container.player.setSpeed(((v * 20).roundToInt() / 20f).coerceIn(MIN_SPEED, MAX_SPEED))
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding(), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                IconButton({ set(speed - 0.05f) }) { Icon(Icons.Filled.Remove, "Slower") }
                Text(Format.speed(speed), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                IconButton({ set(speed + 0.05f) }) { Icon(Icons.Filled.Add, "Faster") }
            }
            Slider(speed.coerceIn(MIN_SPEED, MAX_SPEED), ::set, valueRange = MIN_SPEED..MAX_SPEED)
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                listOf(0.8f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f).forEach { v ->
                    FilterChip(kotlin.math.abs(v - speed) < 0.01f, { set(v) }, { Text(Format.speed(v)) })
                }
            }
            Text(
                "Each book remembers its own speed. New books start at ${Format.speed(settings.defaultSpeed)}.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (speed != settings.defaultSpeed) {
                TextButton({ container.scope.launch { container.settings.setDefaultSpeed(speed) } }) {
                    Text("Start new books at ${Format.speed(speed)}")
                }
            }
            SwitchRow("Skip silence", "Shortens long pauses", settings.skipSilence, padded = false) {
                container.scope.launch { container.settings.setSkipSilence(it) }
            }
            SwitchRow("Volume boost", "For quiet recordings", settings.volumeBoost, padded = false) {
                container.scope.launch { container.settings.setVolumeBoost(it) }
            }
        }
    }
}

@UnstableApi
@Composable
fun SleepSheet(settings: AppSettings, hasChapters: Boolean, onDismiss: () -> Unit) {
    val container = LocalContainer.current
    val timer = container.sleepTimer
    val state by timer.state.collectAsStateWithLifecycle()
    var custom by remember { mutableIntStateOf(settings.sleepMinutes) }
    fun start(minutes: Int) {
        timer.start(minutes)
        container.scope.launch { container.settings.setSleepMinutes(minutes) }
        onDismiss()
    }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding(), Arrangement.spacedBy(10.dp)) {
            Text("Sleep timer", style = MaterialTheme.typography.titleLarge)
            when (val s = state) {
                SleepState.Off -> Unit
                is SleepState.Countdown -> {
                    Text(Format.clock(s.remainingMs), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ timer.extend(5) }) { Text("+5 min") }
                        OutlinedButton({ timer.extend(15) }) { Text("+15 min") }
                        Button({ timer.cancel(); onDismiss() }) { Text("Turn off") }
                    }
                }
                is SleepState.Chapters -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (s.left == 1) "Stops at the end of this chapter" else "Stops after ${s.left} chapters", Modifier.weight(1f))
                    Button({ timer.cancel(); onDismiss() }) { Text("Turn off") }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 15, 20, 30, 45, 60, 90).forEach { m -> FilterChip(false, { start(m) }, { Text("$m min") }) }
            }
            if (hasChapters) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "End of chapter", 2 to "2 chapters", 3 to "3 chapters").forEach { (n, text) ->
                        FilterChip(false, { timer.startChapters(n); onDismiss() }, { Text(text) })
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ custom = (custom - 1).coerceAtLeast(1) }) { Icon(Icons.Filled.Remove, "One minute less") }
                Text("$custom min", style = MaterialTheme.typography.titleMedium)
                IconButton({ custom = (custom + 1).coerceAtMost(600) }) { Icon(Icons.Filled.Add, "One minute more") }
                Button({ start(custom) }, Modifier.padding(start = 12.dp)) { Text("Start") }
            }
            SwitchRow(
                "Shake to snooze", "Shaking the phone restarts the timer, even up to two minutes after it stopped the book",
                settings.sleepShake, padded = false,
            ) { container.scope.launch { container.settings.setSleepShake(it) } }
        }
    }
}

private const val MIN_SPEED = 0.5f
private const val MAX_SPEED = 3.5f
