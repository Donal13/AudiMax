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
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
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
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.R
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.ui.Format
import com.donnydon.audimax.ui.MainActivity

@UnstableApi
class RecentWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = RecentWidget()
}

/** The books being read, most recent first; tap one to play it. */
@UnstableApi
class RecentWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val c = context.container
        c.settings.current()
        provideContent {
            val books by remember { c.db.books().observeRecent(12) }.collectAsState(emptyList())
            val now by c.nowPlaying.state.collectAsState()
            val settings by c.settings.settings.collectAsState()
            val art by produceState(emptyMap<Long, Bitmap>(), books.map { it.coverPath }) {
                value = books.mapNotNull { b -> WidgetArt.load(b.coverPath, 140)?.let { b.id to it } }.toMap()
            }
            WidgetTheme(settings) {
                RecentContent(books, art, if (now.isPlaying) now.bookId else -1, settings.widgetOpacity)
            }
        }
    }
}

@UnstableApi
@Composable
private fun RecentContent(books: List<BookEntity>, art: Map<Long, Bitmap>, playingId: Long, opacity: Int) {
    val context = LocalContext.current
    Column(
        modifier = GlanceModifier.fillMaxSize().appWidgetBackground().cornerRadius(24.dp)
            .background(widgetBackground(opacity)).padding(start = 14.dp, end = 10.dp, top = 12.dp),
    ) {
        Label(
            context.getString(R.string.continue_listening), 16, bold = true, color = GlanceTheme.colors.onSurface,
            modifier = GlanceModifier.fillMaxWidth().clickable(actionStartActivity(MainActivity.libraryIntent(context))),
        )
        Spacer(GlanceModifier.height(6.dp))
        if (books.isEmpty()) {
            Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Label(context.getString(R.string.widget_no_recent), 13, maxLines = 3)
            }
            return@Column
        }
        LazyColumn(GlanceModifier.fillMaxSize()) {
            items(books, itemId = { it.id }) { b ->
                val play = actionRunCallback<PlayBookAction>(actionParametersOf(PlayBookAction.BOOK_ID to b.id))
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(vertical = 5.dp).clickable(play),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WidgetCover(art[b.id], GlanceModifier.size(48.dp).cornerRadius(10.dp), 22.dp)
                    Column(GlanceModifier.defaultWeight().padding(horizontal = 10.dp)) {
                        Label(b.title, 14, bold = true, color = GlanceTheme.colors.onSurface)
                        Label(context.getString(R.string.time_left, Format.length(b.remainingMs)))
                        Spacer(GlanceModifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = b.progress, modifier = GlanceModifier.fillMaxWidth().height(3.dp),
                            color = GlanceTheme.colors.primary, backgroundColor = GlanceTheme.colors.surfaceVariant,
                        )
                    }
                    val playing = b.id == playingId
                    IconButton(
                        if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
                        context.getString(if (playing) R.string.pause else R.string.play), play, 40.dp, 22.dp,
                        background = GlanceTheme.colors.secondaryContainer, tint = GlanceTheme.colors.onSecondaryContainer,
                    )
                }
            }
        }
    }
}

internal fun GlanceModifier.toolSemantics(label: String) = semantics { contentDescription = label }
