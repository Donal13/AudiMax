package com.donnydon.audimax.ui.screens

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.data.db.BookmarkItem
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.LocalNav
import com.donnydon.audimax.ui.Routes
import com.donnydon.audimax.ui.components.BookmarkRow
import com.donnydon.audimax.ui.components.Cover
import com.donnydon.audimax.ui.components.EmptyState

/** Every bookmark in the library, by book. */
@UnstableApi
@Composable
fun BookmarksScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val all by remember { container.db.bookmarks().observeAll() }.collectAsStateWithLifecycle(null)
    val items = all ?: return
    Column(Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("Bookmarks") })
        if (items.isEmpty()) {
            EmptyState(Icons.Filled.Bookmarks, "No bookmarks yet", "Tap the bookmark button while listening. You can add a note to each one, and find them all here.")
            return
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items.groupBy { it.bookmark.bookId }.forEach { (bookId, marks) ->
                val first = marks.first()
                item(key = "book$bookId") {
                    Row(
                        Modifier.fillMaxWidth().clickable { nav.navigate(Routes.book(bookId)) }.padding(start = 16.dp, top = 14.dp, end = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Cover(first.coverPath, first.bookTitle, Modifier.size(40.dp), 8.dp)
                        Text(
                            first.bookTitle, Modifier.weight(1f).padding(horizontal = 12.dp),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        )
                        IconButton({
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, asText(first.bookTitle, marks))
                            context.startActivity(Intent.createChooser(send, "Share bookmarks"))
                        }) { Icon(Icons.Filled.Share, "Share this book's bookmarks") }
                    }
                }
                items(marks, key = { it.bookmark.id }) { m ->
                    BookmarkRow(m.bookmark, m.chapterTitle) {
                        container.player.play(bookId, m.bookmark.positionMs)
                        nav.navigate(Routes.PLAYER) { launchSingleTop = true }
                    }
                }
            }
        }
    }
}

private fun asText(title: String, marks: List<BookmarkItem>) = title + "\n\n" + marks.joinToString("\n") { m ->
    listOf(Format.clock(m.bookmark.positionMs), m.chapterTitle.orEmpty(), m.bookmark.note).filter { it.isNotEmpty() }.joinToString("  ")
}
