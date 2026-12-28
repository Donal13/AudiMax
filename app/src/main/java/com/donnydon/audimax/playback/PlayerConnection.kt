package com.donnydon.audimax.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.donnydon.audimax.data.LibraryRepository
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The UI's hold on the playback service. The connection keeps the service alive while the UI is
 * visible; commands then go straight to the player, which lives in the same process.
 */
@UnstableApi
class PlayerConnection(
    private val context: Context,
    private val scope: CoroutineScope,
    private val nowPlaying: NowPlaying,
    private val library: LibraryRepository,
) {
    private var future: ListenableFuture<MediaController>? = null
    private val pending = ArrayList<(BookPlayer) -> Unit>()

    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token).buildAsync()
        future = f
        f.addListener({
            if (future !== f) return@addListener
            val player = nowPlaying.player
            if (runCatching { f.get() }.isFailure || player == null) {
                future = null
                pending.clear()
                return@addListener
            }
            val waiting = pending.toList()
            pending.clear()
            waiting.forEach { it(player) }
        }, ContextCompat.getMainExecutor(context))
    }

    fun release() {
        future?.let { MediaController.releaseFuture(it) }
        future = null
        pending.clear()
    }

    private fun withPlayer(block: (BookPlayer) -> Unit) {
        val player = nowPlaying.player
        if (player != null && future?.isDone == true) block(player) else {
            pending += block
            connect()
        }
    }

    /** Plays a book, from where the listener left off unless [atMs] is given. */
    fun play(bookId: Long, atMs: Long? = null) = withPlayer { p ->
        if (p.book?.id == bookId) {
            atMs?.let { p.seekBook(it) }
            resume(p)
            return@withPlayer
        }
        scope.launch {
            val book = library.playable(bookId) ?: return@launch
            p.open(book, atMs ?: book.book.positionMs)
            p.prepare()
            p.play()
        }
    }

    /** Loads a book without playing it. */
    fun load(bookId: Long) = withPlayer { p ->
        if (p.book != null) return@withPlayer
        scope.launch {
            val book = library.playable(bookId) ?: return@launch
            p.open(book, book.book.positionMs)
            p.prepare()
        }
    }

    /** Play or pause this book. */
    fun toggle(bookId: Long) = withPlayer { p ->
        if (p.book?.id == bookId) toggle(p) else play(bookId)
    }

    fun seekTo(positionMs: Long) = withPlayer { it.seekBook(positionMs) }
    fun skipBack() = withPlayer { it.skipBack() }
    fun skipForward() = withPlayer { it.skipForward() }
    fun nextChapter() = withPlayer { it.nextChapter() }
    fun previousChapter() = withPlayer { it.previousChapter() }
    fun setSpeed(speed: Float) = withPlayer { it.setPlaybackSpeed(speed) }

    /** Unloads a book that is about to be changed or removed. */
    fun closeBook(bookId: Long) {
        nowPlaying.player?.let { if (it.book?.id == bookId) it.close() }
    }

    /** The position in the whole book, a few times a second while anyone is watching. */
    fun positions(): Flow<Long> = flow {
        while (true) {
            emit(nowPlaying.player?.takeIf { it.book != null }?.bookPositionMs ?: nowPlaying.state.value.positionMs)
            delay(250)
        }
    }

    companion object {
        fun toggle(p: BookPlayer) {
            if (p.playWhenReady && p.playbackState != Player.STATE_IDLE) p.pause() else resume(p)
        }

        fun resume(p: BookPlayer) {
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.play()
        }
    }
}

/** Awaits a Guava future without blocking. */
suspend fun <T> ListenableFuture<T>.await(context: Context): T = suspendCancellableCoroutine { cont ->
    addListener({
        try {
            cont.resume(get())
        } catch (e: Exception) {
            cont.resumeWithException(e.cause ?: e)
        }
    }, ContextCompat.getMainExecutor(context))
    cont.invokeOnCancellation { cancel(false) }
}
