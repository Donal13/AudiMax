package com.donnydon.audimax.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.donnydon.audimax.data.db.BookmarkEntity
import com.donnydon.audimax.data.db.BookmarkKind
import com.donnydon.audimax.data.db.ChapterEntity
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.LocalSnackbar
import kotlinx.coroutines.launch

@Composable
fun ChapterRow(index: Int, chapter: ChapterEntity, current: Boolean, done: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val text = when {
        current -> colors.onSecondaryContainer
        done -> colors.onSurfaceVariant.copy(alpha = 0.7f)
        else -> colors.onSurface
    }
    Row(
        Modifier.fillMaxWidth().background(if (current) colors.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${index + 1}", Modifier.widthIn(min = 32.dp), color = text, style = MaterialTheme.typography.bodyMedium)
        Text(
            chapter.title, Modifier.weight(1f).padding(end = 12.dp), color = text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyLarge, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
        )
        Text(Format.clock(chapter.durationMs), color = text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun BookmarkRow(bookmark: BookmarkEntity, chapter: String?, onClick: () -> Unit) {
    val container = LocalContainer.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val asleep = bookmark.kind == BookmarkKind.SLEEP
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (asleep) Icons.Filled.Bedtime else Icons.Filled.Bookmark, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            val heading = bookmark.note.ifEmpty { if (asleep) "Sleep timer stopped here" else chapter ?: "Bookmark" }
            Text(heading, style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis)
            val details = listOfNotNull(
                Format.clock(bookmark.positionMs),
                chapter?.takeIf { it != heading },
                Format.date(bookmark.createdAt),
            )
            Text(
                details.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Bookmark actions") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(if (bookmark.note.isEmpty()) "Add note" else "Edit note") }, {
                    menu = false
                    editing = true
                })
                DropdownMenuItem({ Text("Delete") }, {
                    menu = false
                    scope.launch {
                        container.db.bookmarks().delete(bookmark.id)
                        if (snackbar.showSnackbar("Bookmark deleted", "Undo") == SnackbarResult.ActionPerformed) {
                            container.db.bookmarks().insert(bookmark)
                        }
                    }
                })
            }
        }
    }
    if (editing) NoteDialog(bookmark) { editing = false }
}

@Composable
fun NoteDialog(bookmark: BookmarkEntity, onDone: () -> Unit) {
    val container = LocalContainer.current
    TextDialog("Note", bookmark.note, "What happens here?", allowEmpty = true, singleLine = false, onDismiss = onDone) { note ->
        container.scope.launch { container.db.bookmarks().update(bookmark.copy(note = note)) }
        onDone()
    }
}
