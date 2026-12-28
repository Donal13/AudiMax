package com.donnydon.audimax.playback

import android.content.Intent
import android.media.audiofx.LoudnessEnhancer
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.donnydon.audimax.AudiMaxApp
import com.donnydon.audimax.R
import com.donnydon.audimax.audio.Engine
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.db.BookmarkKind
import com.donnydon.audimax.data.db.SessionEntity
import com.donnydon.audimax.data.settings.AppSettings
import com.donnydon.audimax.ui.MainActivity
import com.donnydon.audimax.widget.WidgetUpdater
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/**
 * Plays books in the background. Its media session drives the notification, the lock screen,
 * headset buttons, widgets and Android Auto. The UI runs in the same process and talks to
 * [BookPlayer] directly.
 */
@UnstableApi
class PlaybackService : MediaLibraryService() {
    private val container get() = (application as AudiMaxApp).container
    private val settings get() = container.settings.settings.value
    private val scope = MainScope()

    private lateinit var exo: ExoPlayer
    private lateinit var player: BookPlayer
    private var session: MediaLibrarySession? = null
    private var loudness: LoudnessEnhancer? = null
    private var appliedSettings: AppSettings? = null
    private var ticker: Job? = null
    private var chapterBefore = -1

    /** Books looked up by the session callback, waiting for the player to ask for them. */
    private val resolved = HashMap<Long, PlayableBook>()

    // The current stretch of listening.
    private var listenSession: SessionEntity? = null
    private val sessionLock = Mutex()

    override fun onCreate() {
        super.onCreate()
        exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(BookMediaSourceFactory(this))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    // Speech pauses for navigation prompts and the like instead of ducking.
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        // Some audiobook files carry a video track, usually a still picture.
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()

        player = BookPlayer(exo, { settings }) { id -> MediaIds.bookId(id)?.let { resolved.remove(it) } }
        player.onSeek = ::onSeek
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(MainActivity.playerIntent(this))
            .setMediaButtonPreferences(mediaButtons())
            .build()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_stat_audimax) }
        )
        exo.addListener(listener)
        container.nowPlaying.player = player
        container.sleepTimer.attach(player, ::onAsleep)
        scope.launch { container.settings.settings.collect { applySettings(it) } }
        scope.launch {
            container.sleepTimer.state.collect {
                session?.setMediaButtonPreferences(mediaButtons())
                WidgetUpdater.update(this@PlaybackService)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onDestroy() {
        save()
        ticker?.cancel()
        container.sleepTimer.detach()
        container.nowPlaying.state.value = container.nowPlaying.state.value.copy(
            isPlaying = false, positionMs = player.bookPositionMs,
        )
        container.nowPlaying.player = null
        WidgetUpdater.update(this)
        loudness?.release()
        loudness = null
        session?.release()
        session = null
        exo.removeListener(listener)
        player.release()
        scope.cancel()
        super.onDestroy()
    }

    // ---- Settings & buttons ------------------------------------------------------------------

    private fun applySettings(s: AppSettings) {
        val old = appliedSettings
        appliedSettings = s
        if (old?.skipSilence != s.skipSilence) exo.skipSilenceEnabled = s.skipSilence
        if (old?.volumeBoost != s.volumeBoost) updateLoudness()
        if (old == null || old.skipBackSec != s.skipBackSec || old.skipForwardSec != s.skipForwardSec) {
            session?.setMediaButtonPreferences(mediaButtons())
        }
    }

    private fun mediaButtons(): List<CommandButton> {
        val s = settings
        val sleeping = container.sleepTimer.state.value != SleepState.Off
        return listOf(
            CommandButton.Builder(backIcon(s.skipBackSec))
                .setPlayerCommand(Player.COMMAND_SEEK_BACK)
                .setDisplayName(getString(R.string.skip_back_seconds, s.skipBackSec))
                .setSlots(CommandButton.SLOT_BACK)
                .build(),
            CommandButton.Builder(forwardIcon(s.skipForwardSec))
                .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                .setDisplayName(getString(R.string.skip_forward_seconds, s.skipForwardSec))
                .setSlots(CommandButton.SLOT_FORWARD)
                .build(),
            CommandButton.Builder(CommandButton.ICON_BOOKMARK_UNFILLED)
                .setSessionCommand(BOOKMARK_COMMAND)
                .setDisplayName(getString(R.string.add_bookmark))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build(),
            CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(if (sleeping) R.drawable.ic_sleep_on else R.drawable.ic_sleep)
                .setSessionCommand(SLEEP_COMMAND)
                .setDisplayName(getString(if (sleeping) R.string.sleep_timer_off else R.string.sleep_timer))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build(),
        )
    }

    private fun backIcon(sec: Int) = when (sec) {
        5 -> CommandButton.ICON_SKIP_BACK_5
        10 -> CommandButton.ICON_SKIP_BACK_10
        15 -> CommandButton.ICON_SKIP_BACK_15
        30 -> CommandButton.ICON_SKIP_BACK_30
        else -> CommandButton.ICON_SKIP_BACK
    }

    private fun forwardIcon(sec: Int) = when (sec) {
        5 -> CommandButton.ICON_SKIP_FORWARD_5
        10 -> CommandButton.ICON_SKIP_FORWARD_10
        15 -> CommandButton.ICON_SKIP_FORWARD_15
        30 -> CommandButton.ICON_SKIP_FORWARD_30
        else -> CommandButton.ICON_SKIP_FORWARD
    }

    private fun updateLoudness() {
        loudness?.release()
        loudness = null
        val sessionId = exo.audioSessionId
        if (settings.volumeBoost && sessionId != C.AUDIO_SESSION_ID_UNSET) {
            loudness = runCatching {
                LoudnessEnhancer(sessionId).apply {
                    setTargetGain(BOOST_MILLIBELS)
                    enabled = true
                }
            }.getOrNull()
        }
    }

    // ---- Playback events ---------------------------------------------------------------------

    private val listener = object : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) onBookChanged()
            publish()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                container.sleepTimer.onPlaybackStarted()
                startTicker()
            } else {
                ticker?.cancel()
                save()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) onBookEnded()
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            // Remember the speed for this book wherever it was changed: app, car or watch.
            val b = player.book ?: return
            val speed = playbackParameters.speed
            if (speed == appliedSpeed) return
            appliedSpeed = speed
            container.scope.launch { container.db.books().setSpeed(b.id, speed) }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) = updateLoudness()

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "Playback failed", error)
            val b = player.book ?: return
            val index = b.fileAt(player.bookPositionMs)
            val file = b.files[index]
            val opened = error.errorCode != PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND &&
                error.errorCode != PlaybackException.ERROR_CODE_IO_NO_PERMISSION
            if (file.engine == Engine.NATIVE && opened) {
                // Android gave up on this file; FFmpeg is more forgiving. Remember that it needs it.
                val position = player.bookPositionMs
                scope.launch {
                    container.db.files().setEngine(file.uri.toString(), Engine.FFMPEG)
                    val again = container.library.playable(b.id) ?: return@launch
                    if (player.book?.id != b.id) return@launch
                    player.open(again, position)
                    player.prepare()
                }
                return
            }
            container.nowPlaying.state.value = container.nowPlaying.state.value.copy(error = BookPlayer.describe(error))
        }
    }

    private var openBookId = -1L

    /** The speed last set or saved, to tell the listener's changes from our own. */
    private var appliedSpeed = 1f

    private fun onBookChanged() {
        val b = player.book
        if (b?.id == openBookId) return
        endSession()
        openBookId = b?.id ?: -1
        chapterBefore = player.chapterIndex
        container.nowPlaying.state.value = NowPlayingState()
        if (b == null) return
        appliedSpeed = b.book.speed ?: settings.defaultSpeed
        player.setPlaybackSpeed(appliedSpeed)
        container.scope.launch {
            container.settings.setLastBookId(b.id)
            if (b.book.isFinished) container.db.books().clearFinished(b.id)
        }
    }

    private fun onBookEnded() {
        val b = player.book ?: return
        save()
        endSession()
        openBookId = -1
        container.sleepTimer.cancel()
        player.close()
        container.scope.launch {
            container.library.setFinished(b.id, true)
            // What's played next is up to the listener; just don't resume a finished book.
            container.settings.setLastBookId(-1)
            WidgetUpdater.update(this@PlaybackService)
        }
    }

    private fun onSeek(fromMs: Long, toMs: Long) {
        chapterBefore = player.chapterIndex
        val big = maxOf(60_000L, settings.skipForwardSec * 2500L, settings.skipBackSec * 2500L)
        val s = container.nowPlaying.state
        if (abs(toMs - fromMs) > big) {
            // The listening so far belongs to the place it happened.
            endSession()
            val back = s.value.jumpedFromMs
            // Going back to where the jump started undoes it.
            s.value = s.value.copy(jumpedFromMs = if (back != null && abs(toMs - back) < 1_000) null else fromMs)
        }
        save()
        publish()
    }

    private fun onAsleep(positionMs: Long) {
        val id = player.book?.id ?: return
        container.scope.launch {
            container.library.addBookmark(id, positionMs, kind = BookmarkKind.SLEEP)
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            var ticks = 0
            var last = System.nanoTime()
            while (isActive) {
                delay(TICK_MS)
                val now = System.nanoTime()
                if (exo.isPlaying) countListening((now - last) / 1_000_000)
                last = now
                val chapter = player.chapterIndex
                if (chapter != chapterBefore) {
                    if (chapter == chapterBefore + 1) {
                        player.book?.chapters?.getOrNull(chapter)?.let { container.sleepTimer.onChapterEnded(it.startMs) }
                    }
                    chapterBefore = player.chapterIndex
                    player.checkChapter()
                    publish()
                    WidgetUpdater.update(this@PlaybackService)
                }
                ticks++
                if (ticks % (5_000 / TICK_MS).toInt() == 0) {
                    save()
                    publish()
                }
                if (ticks % (30_000 / TICK_MS).toInt() == 0) WidgetUpdater.update(this@PlaybackService)
            }
        }
    }

    /** Stores the position and the listening session. */
    private fun save() {
        val b = player.book ?: return
        if (exo.playbackState == Player.STATE_ENDED) return
        val position = player.bookPositionMs
        val now = System.currentTimeMillis()
        val s = listenSession
        container.scope.launch {
            // Only listening makes a book "recently played"; loading one doesn't.
            val lastPlayed = if (s != null) now else container.db.books().get(b.id)?.lastPlayedAt ?: 0
            container.db.books().savePosition(b.id, position, lastPlayed)
            if (s != null) saveSession(s)
        }
    }

    private fun publish() {
        val before = container.nowPlaying.state.value
        val b = player.book
        val playing = b != null && exo.playWhenReady &&
            exo.playbackState != Player.STATE_ENDED && exo.playbackState != Player.STATE_IDLE
        val after = before.copy(
            book = b,
            isPlaying = playing,
            positionMs = player.bookPositionMs,
            speed = exo.playbackParameters.speed,
            error = if (exo.playerError == null) null else before.error,
        )
        if (after == before) return
        container.nowPlaying.state.value = after
        if (before.isPlaying != after.isPlaying || before.bookId != after.bookId || before.speed != after.speed ||
            abs(before.positionMs - after.positionMs) > 20_000
        ) {
            WidgetUpdater.update(this)
        }
    }

    // ---- Listening history -------------------------------------------------------------------

    private fun countListening(ms: Long) {
        val b = player.book ?: return
        val now = System.currentTimeMillis()
        val position = player.bookPositionMs
        val s = listenSession?.takeIf { now - it.endedAt < SESSION_GAP_MS }
        listenSession = if (s == null) {
            SessionEntity(
                bookId = b.id, startedAt = now - ms, endedAt = now,
                fromMs = position, toMs = position, listenedMs = ms,
            )
        } else {
            s.copy(endedAt = now, toMs = position, listenedMs = s.listenedMs + ms)
        }
    }

    private suspend fun saveSession(s: SessionEntity) = sessionLock.withLock {
        // The row is found by its start time, as the id is only known after inserting.
        val id = sessionIds[s.startedAt]
        if (id == null) sessionIds[s.startedAt] = container.db.sessions().insert(s)
        else container.db.sessions().extend(id, s.endedAt, s.toMs, s.listenedMs)
    }

    private val sessionIds = HashMap<Long, Long>()

    private fun endSession() {
        val s = listenSession ?: return
        listenSession = null
        container.scope.launch { saveSession(s) }
    }

    // ---- Session callback --------------------------------------------------------------------

    private suspend fun prepare(bookId: Long): PlayableBook? =
        container.library.playable(bookId)?.also { resolved[bookId] = it }

    private fun <T> future(block: suspend () -> T): ListenableFuture<T> {
        val result = SettableFuture.create<T>()
        scope.launch {
            try {
                result.set(block())
            } catch (e: CancellationException) {
                result.cancel(false)
                throw e
            } catch (e: Exception) {
                result.setException(e)
            }
        }
        return result
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            // Without next/previous, system controls show the skip buttons in their place.
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .removeAll(
                    Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                )
                .build()
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(BOOKMARK_COMMAND)
                .add(SLEEP_COMMAND)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailablePlayerCommands(playerCommands)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                BOOKMARK_COMMAND.customAction -> addBookmark()
                SLEEP_COMMAND.customAction -> container.sleepTimer.toggle()
                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        private fun addBookmark() {
            val id = player.book?.id ?: return
            val position = player.bookPositionMs
            container.scope.launch { container.library.addBookmark(id, position) }
            android.widget.Toast.makeText(this@PlaybackService, R.string.bookmark_added, android.widget.Toast.LENGTH_SHORT).show()
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
            if (player.book == null) return false
            val chapters = settings.headsetChapters
            val action: () -> Unit = when (key.keyCode) {
                KeyEvent.KEYCODE_MEDIA_NEXT -> if (chapters) player::nextChapter else player::skipForward
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (chapters) player::previousChapter else player::skipBack
                KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> player::skipForward
                KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD, KeyEvent.KEYCODE_MEDIA_REWIND -> player::skipBack
                else -> return false
            }
            if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) action()
            return true
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = future {
            mediaItems.filter { item -> MediaIds.bookId(item.mediaId)?.let { prepare(it) } != null }.take(1)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
            save()
            val requested = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: mediaItems.first()
            val query = requested.requestMetadata.searchQuery
            val id = MediaIds.bookId(requested.mediaId)
                ?: query?.let { search(it).firstOrNull()?.id }
                ?: container.db.books().recent(1).firstOrNull()?.id
                ?: throw IllegalArgumentException("Unknown item ${requested.mediaId}")
            start(id, MediaIds.chapterIndex(requested.mediaId))
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = future {
            val last = container.settings.current().lastBookId
            val id = last.takeIf { container.db.books().get(it)?.missing == false }
                ?: container.db.books().recent(1).firstOrNull()?.id
                ?: throw IllegalStateException("Nothing to resume")
            start(id, null)
        }

        private suspend fun start(bookId: Long, chapter: Int?): MediaSession.MediaItemsWithStartPosition {
            val b = prepare(bookId) ?: throw IllegalArgumentException("Book $bookId not found")
            val position = chapter?.let { b.chapters.getOrNull(it)?.startMs } ?: b.book.positionMs
            return MediaSession.MediaItemsWithStartPosition(listOf(MediaItems.book(b.book)), 0, position)
        }

        // ---- Android Auto and other browsers -------------------------------------------------

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(
            LibraryResult.ofItem(MediaItems.folder(MediaIds.ROOT, getString(R.string.app_name)), params)
        )

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = future {
            val item = MediaIds.bookId(mediaId)?.let { container.db.books().get(it) }?.let { MediaItems.book(it) }
                ?: roots().firstOrNull { it.mediaId == mediaId }
            if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            val books = container.db.books()
            val items = when (parentId) {
                MediaIds.ROOT -> roots()
                MediaIds.RECENT -> present(browser, books.recent(20))
                MediaIds.BOOKS -> present(browser, books.available())
                MediaIds.AUTHORS -> books.available().map { it.author }.filter { it.isNotEmpty() }.distinct()
                    .sortedBy { it.lowercase() }.map { MediaItems.folder(MediaIds.author(it), it) }
                else -> MediaIds.authorName(parentId)
                    ?.let { name -> present(browser, books.available().filter { it.author == name }) }.orEmpty()
            }
            LibraryResult.ofItemList(page(items, page, pageSize), params)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = future {
            session.notifySearchResultChanged(browser, query, search(query).size, params)
            LibraryResult.ofVoid(params)
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
            LibraryResult.ofItemList(page(present(browser, search(query)), page, pageSize), params)
        }

        private fun roots() = listOf(
            MediaItems.folder(MediaIds.RECENT, getString(R.string.continue_listening)),
            MediaItems.folder(MediaIds.BOOKS, getString(R.string.books)),
            MediaItems.folder(MediaIds.AUTHORS, getString(R.string.authors)),
        )

        private suspend fun search(query: String): List<BookEntity> =
            container.db.books().available().filter { it.matches(query) }

        /** Covers are private to the app, so each browser is given access to those it is shown. */
        private fun present(browser: MediaSession.ControllerInfo, books: List<BookEntity>): List<MediaItem> =
            books.map { b ->
                MediaItems.coverUri(b)?.let { uri ->
                    runCatching { grantUriPermission(browser.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                }
                MediaItems.book(b)
            }

        private fun page(items: List<MediaItem>, page: Int, size: Int): List<MediaItem> {
            val from = (page.toLong() * size).coerceAtMost(items.size.toLong()).toInt()
            return items.subList(from, (from.toLong() + size).coerceAtMost(items.size.toLong()).toInt())
        }
    }

    companion object {
        private const val TAG = "PlaybackService"
        val BOOKMARK_COMMAND = SessionCommand("audimax.BOOKMARK", Bundle.EMPTY)
        val SLEEP_COMMAND = SessionCommand("audimax.SLEEP", Bundle.EMPTY)
        private const val TICK_MS = 250L
        private const val SESSION_GAP_MS = 2 * 60_000L
        private const val BOOST_MILLIBELS = 900
    }
}

/** Whether every word of the query appears in the title, author, narrator or series. */
fun BookEntity.matches(query: String): Boolean {
    val text = "$title $author $narrator $series".lowercase()
    return query.lowercase().split(' ').filter { it.isNotBlank() }.all { it in text }
}
