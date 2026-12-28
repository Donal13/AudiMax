package com.donnydon.audimax.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.ui.Format

private fun BookEntity.status(): String = when {
    missing -> "Files not found"
    isFinished -> "Finished"
    isStarted -> Format.length(remainingMs) + " left"
    else -> Format.length(durationMs)
}

@Composable
fun BookTile(book: BookEntity, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")
            .semantics { this.selected = selected }
            .padding(6.dp)
    ) {
        Box {
            Cover(book.coverPath, book.title, Modifier.fillMaxWidth().aspectRatio(1f).alpha(if (book.missing) 0.45f else 1f))
            if (selected || book.isFinished) Check(selected, Modifier.align(Alignment.TopEnd).padding(6.dp))
            if (book.isStarted) {
                LinearProgressIndicator(
                    progress = { book.progress }, drawStopIndicator = {}, gapSize = 0.dp,
                    trackColor = Color.Black.copy(alpha = 0.5f),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp).fillMaxWidth().height(5.dp).clip(CircleShape),
                )
            }
        }
        Text(
            book.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp),
        )
        if (book.author.isNotEmpty()) Small(book.author)
        Small(book.status())
    }
}

@Composable
fun BookRow(
    book: BookEntity,
    selected: Boolean = false,
    /** Shown before the title, such as the place in a series. */
    prefix: String = "",
    onLongClick: () -> Unit = {},
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Cover(book.coverPath, book.title, Modifier.size(64.dp).alpha(if (book.missing) 0.45f else 1f), 10.dp)
            if (selected || book.isFinished) Check(selected, Modifier.align(Alignment.TopEnd).padding(3.dp))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(
                prefix + book.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (book.author.isNotEmpty()) Small(book.author)
            Small(book.status())
            if (book.isStarted) {
                LinearProgressIndicator(
                    progress = { book.progress }, drawStopIndicator = {}, gapSize = 0.dp,
                    modifier = Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(CircleShape),
                )
            }
        }
    }
}

@Composable
private fun Check(selected: Boolean, modifier: Modifier) {
    Icon(
        Icons.Filled.CheckCircle, if (selected) "Selected" else "Finished",
        modifier.size(24.dp).background(MaterialTheme.colorScheme.surface, CircleShape),
        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
    )
}

@Composable
private fun Small(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}
