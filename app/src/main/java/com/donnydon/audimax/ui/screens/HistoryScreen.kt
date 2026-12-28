package com.donnydon.audimax.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.data.db.SessionItem
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.LocalContainer
import com.donnydon.audimax.ui.LocalNav
import com.donnydon.audimax.ui.Routes
import com.donnydon.audimax.ui.components.ConfirmDialog
import com.donnydon.audimax.ui.components.Cover
import com.donnydon.audimax.ui.components.EmptyState
import com.donnydon.audimax.ui.components.SectionTitle
import kotlinx.coroutines.launch
import java.util.Calendar

/** When the listener listened to what: a way back after losing the place, and a tally. */
@UnstableApi
@Composable
fun HistoryScreen() {
    val container = LocalContainer.current
    val nav = LocalNav.current
    val sessions by remember { container.db.sessions().observeRecent() }.collectAsStateWithLifecycle(null)
    val today = remember { startOfDay(0) }
    val listenedToday by remember { container.db.sessions().observeListenedSince(today) }.collectAsStateWithLifecycle(0)
    val listenedWeek by remember { container.db.sessions().observeListenedSince(startOfDay(6)) }.collectAsStateWithLifecycle(0)
    val listenedTotal by remember { container.db.sessions().observeListenedSince(0) }.collectAsStateWithLifecycle(0)
    var clearing by remember { mutableStateOf(false) }
    val items = sessions ?: return

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("History") },
            actions = { if (items.isNotEmpty()) IconButton({ clearing = true }) { Icon(Icons.Filled.DeleteSweep, "Clear history") } },
        )
        if (items.isEmpty()) {
            EmptyState(Icons.Filled.History, "Nothing yet", "Each time you listen is noted here, so you can always go back to where you were.")
            return
        }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(10.dp)) {
                    Stat("Today", listenedToday, Modifier.weight(1f))
                    Stat("Last 7 days", listenedWeek, Modifier.weight(1f))
                    Stat("In total", listenedTotal, Modifier.weight(1f))
                }
            }
            items.groupBy { Format.day(it.session.startedAt) }.forEach { (day, list) ->
                item(key = day) { SectionTitle(day) }
                items(list, key = { it.session.id }) { s ->
                    SessionRow(s) {
                        container.player.play(s.session.bookId, s.session.fromMs)
                        nav.navigate(Routes.PLAYER) { launchSingleTop = true }
                    }
                }
            }
        }
    }
    if (clearing) ConfirmDialog(
        "Clear history?", "This also resets your listening times. Your place in each book is kept.", "Clear", { clearing = false },
    ) { container.scope.launch { container.db.sessions().clear() } }
}

private fun startOfDay(daysAgo: Int): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, -daysAgo)
}.timeInMillis

@Composable
private fun Stat(label: String, ms: Long, modifier: Modifier) {
    Card(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(Format.length(ms), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun SessionRow(item: SessionItem, onClick: () -> Unit) {
    val s = item.session
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Go back to the start of this", onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(item.coverPath, item.bookTitle, Modifier.size(48.dp), 8.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(item.bookTitle, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            Text(
                listOfNotNull(Format.clock(s.fromMs) + " to " + Format.clock(s.toMs), item.chapterTitle).joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Format.time(s.startedAt), style = MaterialTheme.typography.bodySmall)
            Text(Format.length(s.listenedMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
