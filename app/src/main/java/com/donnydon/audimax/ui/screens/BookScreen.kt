package com.donnydon.audimax.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.library.Series
import com.donnydon.audimax.playback.indexAt
import com.donnydon.audimax.playback.titledBy
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.GroupKind
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.LocalNav
import com.donnydon.audimax.ui.Routes
import com.donnydon.audimax.ui.components.BackButton
import com.donnydon.audimax.ui.components.BookmarkRow
import com.donnydon.audimax.ui.components.ChapterRow
import com.donnydon.audimax.ui.components.ConfirmDialog
import com.donnydon.audimax.ui.components.Cover
import kotlinx.coroutines.launch

@UnstableApi
@Composable
fun BookScreen(id: Long) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val stored by remember(id) { container.db.books().observe(id) }.collectAsStateWithLifecycle(null)
    val chapters by remember(id) { container.db.books().observeChapters(id) }.collectAsStateWithLifecycle(emptyList())
    val bookmarks by remember(id) { container.db.bookmarks().observeForBook(id) }.collectAsStateWithLifecycle(emptyList())
    val files by remember(id) { container.db.files().observeForBook(id) }.collectAsStateWithLifecycle(emptyList())
    val now by container.nowPlaying.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val book = stored ?: return
    val loaded = now.bookId == id
    val position = if (loaded) now.positionMs else book.positionMs
    val current = if (book.isFinished || position == 0L && !loaded) -1 else chapters.indexAt(position)

    fun playAt(ms: Long) {
        container.player.play(id, ms)
        nav.navigate(Routes.PLAYER) { launchSingleTop = true }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            navigationIcon = { BackButton() },
            title = {},
            actions = {
                IconButton({ nav.navigate(Routes.edit(id)) }) { Icon(Icons.Filled.Edit, "Edit details") }
                BookMenu(book)
            },
        )
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Header(book, position, loaded && now.isPlaying) {
                    if (loaded && now.isPlaying) container.player.toggle(id) else {
                        container.player.play(id)
                        nav.navigate(Routes.PLAYER) { launchSingleTop = true }
                    }
                }
            }
            item {
                if (book.isFinished) NextInSeries(book)
                PrimaryTabRow(tab) {
                    Tab(tab == 0, { tab = 0 }, text = { Text("Chapters") }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    Tab(tab == 1, { tab = 1 }, text = { Text(if (bookmarks.isEmpty()) "Bookmarks" else "Bookmarks (${bookmarks.size})") }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    Tab(tab == 2, { tab = 2 }, text = { Text("About") }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            when (tab) {
                0 -> itemsIndexed(chapters.titledBy(book), key = { _, c -> c.id }) { i, c ->
                    ChapterRow(i, c, i == current, i < current || book.isFinished) { playAt(c.startMs) }
                }
                1 -> {
                    if (bookmarks.isEmpty()) item {
                        Text(
                            "No bookmarks yet. Tap the bookmark button while listening to keep your place, and add a note if you like.",
                            Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    itemsIndexed(bookmarks, key = { _, b -> b.id }) { _, b ->
                        BookmarkRow(b, chapters.getOrNull(chapters.indexAt(b.positionMs))?.title) { playAt(b.positionMs) }
                    }
                }
                else -> item {
                    Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp)) {
                        if (book.description.isNotEmpty()) Text(book.description, style = MaterialTheme.typography.bodyMedium)
                        Fact("Length", Format.length(book.durationMs))
                        if (book.year.isNotEmpty()) Fact("Year", book.year)
                        Fact("Format", "${book.formats}, ${Format.count(book.fileCount, "file")}, ${Format.size(book.sizeBytes)}")
                        Fact("Added", Format.date(book.addedAt))
                        if (book.finishedAt > 0) Fact("Finished", Format.date(book.finishedAt))
                        files.firstOrNull()?.let { f -> Fact("Location", f.path.substringBeforeLast('/', "").ifEmpty { f.path }) }
                    }
                }
            }
        }
    }
}

@UnstableApi
@Composable
private fun NextInSeries(book: BookEntity) {
    val container = LocalContainer.current
    val all by remember { container.db.books().observeAll() }.collectAsStateWithLifecycle(emptyList())
    val next = remember(all, book) { Series.next(book, all) } ?: return
    Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 6.dp)) { BookCard(next, "Next in ${next.series}") }
}

@Composable
private fun Fact(label: String, value: String) {
    Row {
        Text(label, Modifier.width(96.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@UnstableApi
@Composable
private fun Header(book: BookEntity, position: Long, playing: Boolean, onPlay: () -> Unit) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Cover(book.coverPath, book.title, Modifier.size(190.dp), 16.dp)
        Text(
            book.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 16.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            fun open(kind: GroupKind, name: String) = nav.navigate(Routes.group(kind, name))
            if (book.author.isNotEmpty()) SuggestionChip({ open(GroupKind.AUTHOR, book.author) }, { Text(book.author) })
            if (book.narrator.isNotEmpty()) SuggestionChip({ open(GroupKind.NARRATOR, book.narrator) }, { Text("Read by ${book.narrator}") })
            if (book.series.isNotEmpty()) SuggestionChip(
                { open(GroupKind.SERIES, book.series) },
                { Text(book.series + book.seriesIndex?.let { " #" + Format.number(it) }.orEmpty()) },
            )
        }
        val started = position > 0 && !book.isFinished
        if (started) {
            LinearProgressIndicator(
                progress = { position.toFloat() / book.durationMs.coerceAtLeast(1) }, drawStopIndicator = {}, gapSize = 0.dp,
                modifier = Modifier.padding(top = 8.dp).fillMaxWidth().height(6.dp).clip(CircleShape),
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                Text(Format.percent(position.toFloat() / book.durationMs.coerceAtLeast(1)), style = MaterialTheme.typography.bodySmall)
                Text(Format.length(book.durationMs - position) + " left", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (book.missing) {
            Text(
                "AudiMax can't find this book's files. Your place and bookmarks are kept, and work again when the files are back.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp),
            )
        }
        Button(onPlay, Modifier.fillMaxWidth().padding(vertical = 14.dp).height(52.dp), enabled = !book.missing) {
            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null)
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    playing -> "Pause"
                    book.isFinished -> "Listen again"
                    started -> "Continue"
                    else -> "Play"
                }
            )
        }
    }
}

@UnstableApi
@Composable
private fun BookMenu(book: BookEntity) {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val shelves by remember { container.db.shelves().observe() }.collectAsStateWithLifecycle(emptyList())
    var open by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }

    @Composable
    fun item(text: String, action: () -> Unit) = DropdownMenuItem({ Text(text) }, {
        open = false
        action()
    })
    IconButton({ open = true }) { Icon(Icons.Filled.MoreVert, "More") }
    DropdownMenu(open, { open = false }) {
        item("Shelves") { dialog = "shelves" }
        if (book.isFinished) item("Mark as not finished") { container.scope.launch { container.library.setFinished(book.id, false) } }
        else item("Mark as finished") {
            container.player.closeBook(book.id)
            container.scope.launch { container.library.setFinished(book.id, true) }
        }
        if (book.isStarted) item("Start over") { dialog = "reset" }
        if (book.fileCount > 1) item("Split into separate books") { dialog = "split" }
        item("Remove from library") { dialog = "remove" }
    }
    when (dialog) {
        "shelves" -> ShelfPicker(listOf(book.id), shelves.map { it.shelf }, { dialog = "" }) { dialog = "" }
        "reset" -> ConfirmDialog("Start over?", "Your place in this book is forgotten. Bookmarks are kept.", "Start over", { dialog = "" }) {
            container.player.closeBook(book.id)
            container.scope.launch { container.library.resetProgress(book.id) }
        }
        "split" -> ConfirmDialog(
            "Split this book?", "Each of its ${book.fileCount} files becomes a book of its own. Your files aren't changed.",
            "Split", { dialog = "" },
        ) {
            container.player.closeBook(book.id)
            nav.popBackStack()
            container.scope.launch { container.library.split(book.id) }
        }
        "remove" -> ConfirmDialog(
            "Remove from library?", "Your files stay on the phone. You can bring removed books back from Settings.",
            "Remove", { dialog = "" },
        ) {
            container.player.closeBook(book.id)
            nav.popBackStack()
            container.scope.launch { container.db.books().setHidden(book.id, true) }
        }
    }
}
