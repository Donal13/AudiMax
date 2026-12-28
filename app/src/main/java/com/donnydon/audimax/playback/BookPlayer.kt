package com.donnydon.audimax.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.donnydon.audimax.data.settings.AppSettings
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Plays one book. The wrapped ExoPlayer has a playlist of the book's files; to the outside this
 * player has a playlist of its chapters instead. Lock screen, headset, car and watch controls
 * therefore show and scrub the current chapter, which beats a seek bar covering twenty hours.
 *
 * The app itself works with positions in the whole book: [bookPositionMs] and [seekBook].
 */
@UnstableApi
class BookPlayer(
    private val exo: ExoPlayer,
    private val settings: () -> AppSettings,
    /** Finds the book for a media id; prepared by the session callback beforehand. */
    private val resolve: (mediaId: String) -> PlayableBook?,
) : ForwardingSimpleBasePlayer(exo) {

    var book: PlayableBook? = null
        private set
    private var chapterItems: List<MediaItemData> = emptyList()
    private var lastChapter = -1
    private var seeking = false

    /** When playback paused, for the automatic step back on resuming. */
    private var pausedAt = 0L

    /** Called when the listener moves: from and to, in the whole book. */
    var onSeek: ((fromMs: Long, toMs: Long) -> Unit)? = null

    // ---- Whole-book view ---------------------------------------------------------------------

    val bookPositionMs: Long
        get() {
            val b = book ?: return 0
            if (exo.playbackState == Player.STATE_ENDED) return b.durationMs
            val file = b.files.getOrNull(exo.currentMediaItemIndex) ?: return 0
            return (file.startMs + exo.currentPosition.coerceIn(0, file.durationMs)).coerceIn(0, b.durationMs)
        }

    val chapterIndex: Int get() = book?.chapterAt(bookPositionMs) ?: -1

    /** Loads a book, ready to play from [positionMs]. */
    fun open(book: PlayableBook, positionMs: Long) {
        this.book = book
        chapterItems = book.chapters.mapIndexed { i, c ->
            val item = MediaItems.chapter(book, i)
            MediaItemData.Builder("${book.id}/$i")
                .setMediaItem(item)
                .setMediaMetadata(item.mediaMetadata)
                .setDurationUs(c.durationMs.coerceAtLeast(1) * 1000)
                .setIsSeekable(true)
                .build()
        }
        lastChapter = -1
        // Counts as paused since the book was last heard, so long breaks get their step back.
        pausedAt = book.book.lastPlayedAt.takeIf { it > 0 }
            ?.let { SystemClock.elapsedRealtime() - (System.currentTimeMillis() - it).coerceAtLeast(0) }
            ?: SystemClock.elapsedRealtime()
        val at = positionMs.coerceIn(0, (book.durationMs - 1).coerceAtLeast(0))
        val index = book.fileAt(at)
        exo.setMediaItems(book.files.map(MediaItems::file), index, at - book.files[index].startMs)
        invalidateState()
    }

    fun close() {
        exo.stop()
        exo.clearMediaItems()
        book = null
        chapterItems = emptyList()
        invalidateState()
    }

    fun seekBook(positionMs: Long) {
        val b = book ?: return
        val from = bookPositionMs
        val to = positionMs.coerceIn(0, (b.durationMs - END_MARGIN_MS).coerceAtLeast(0))
        moveTo(b, to)
        pausedAt = SystemClock.elapsedRealtime()
        onSeek?.invoke(from, to)
    }

    fun skipBack() = seekBook(bookPositionMs - settings().skipBackSec * 1000L)

    fun skipForward() = seekBook(bookPositionMs + settings().skipForwardSec * 1000L)

    fun nextChapter() {
        val b = book ?: return
        b.chapters.getOrNull(chapterIndex + 1)?.let { seekBook(it.startMs) }
    }

    /** To the start of this chapter, or of the one before when already near the start. */
    fun previousChapter() {
        val b = book ?: return
        val i = chapterIndex
        val start = b.chapters.getOrNull(i)?.startMs ?: return
        seekBook(if (bookPositionMs - start > RESTART_MS || i == 0) start else b.chapters[i - 1].startMs)
    }

    /** Reports a chapter change during playback; ExoPlayer knows nothing about chapters. */
    fun checkChapter() {
        if (book != null && chapterIndex != lastChapter) invalidateState()
    }

    private fun moveTo(b: PlayableBook, positionMs: Long) {
        val index = b.fileAt(positionMs)
        seeking = true
        exo.seekTo(index, positionMs - b.files[index].startMs)
        invalidateState()
    }

    // ---- Chapter view for the outside --------------------------------------------------------

    override fun getState(): State {
        val base = super.getState()
        val b = book
        if (b == null || chapterItems.isEmpty()) return base
        val position = bookPositionMs
        val index = b.chapterAt(position)
        val chapter = b.chapters[index]
        val inChapter = { (bookPositionMs - chapter.startMs).coerceIn(0, chapter.durationMs) }
        val state = base.buildUpon()
            .setAvailableCommands(
                base.availableCommands.buildUpon()
                    .addAll(
                        Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
                        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
                    )
                    .build()
            )
            .setPlaylist(chapterItems)
            .setCurrentMediaItemIndex(index)
            .setCurrentAd(C.INDEX_UNSET, C.INDEX_UNSET)
            .setContentPositionMs { inChapter() }
            .setContentBufferedPositionMs {
                (inChapter() + exo.totalBufferedDuration).coerceAtMost(chapter.durationMs)
            }
            .setTotalBufferedDurationMs { exo.totalBufferedDuration }
            .setSeekBackIncrementMs(settings().skipBackSec * 1000L)
            .setSeekForwardIncrementMs(settings().skipForwardSec * 1000L)
            .setMaxSeekToPreviousPositionMs(RESTART_MS)
        when {
            seeking -> state.setPositionDiscontinuity(Player.DISCONTINUITY_REASON_SEEK, inChapter())
            lastChapter != -1 && index != lastChapter ->
                state.setPositionDiscontinuity(Player.DISCONTINUITY_REASON_AUTO_TRANSITION, inChapter())
            else -> state.clearPositionDiscontinuity()
        }
        seeking = false
        lastChapter = index
        return state.build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_BACK -> skipBack()
            Player.COMMAND_SEEK_FORWARD -> skipForward()
            else -> {
                val chapter = book?.chapters?.getOrNull(mediaItemIndex)
                if (chapter != null) seekBook(chapter.startMs + if (positionMs == C.TIME_UNSET) 0 else positionMs)
            }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        val now = SystemClock.elapsedRealtime()
        if (playWhenReady && !exo.playWhenReady) {
            val b = book
            if (b != null && settings().autoRewind) {
                val back = rewindAfter(now - pausedAt)
                // Seeking directly: this isn't the listener jumping around.
                if (back > 0) moveTo(b, (bookPositionMs - back).coerceAtLeast(0))
            }
        } else if (!playWhenReady && exo.playWhenReady) {
            pausedAt = now
        }
        return super.handleSetPlayWhenReady(playWhenReady)
    }

    /** The session callback turns every request into one "book:ID" item and a book position. */
    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        val b = mediaItems.firstOrNull()?.let { resolve(it.mediaId) }
        if (b != null) open(b, if (startPositionMs == C.TIME_UNSET) b.book.positionMs else startPositionMs)
        return Futures.immediateVoidFuture()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        close()
        return Futures.immediateVoidFuture()
    }

    // The playlist is the book; it can't be rearranged.
    override fun handleAddMediaItems(index: Int, mediaItems: List<MediaItem>): ListenableFuture<*> =
        Futures.immediateVoidFuture()

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> =
        Futures.immediateVoidFuture()

    override fun handleReplaceMediaItems(
        fromIndex: Int,
        toIndex: Int,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<*> = Futures.immediateVoidFuture()

    companion object {
        private const val RESTART_MS = 3_000L
        private const val END_MARGIN_MS = 500L

        /** The longer the break, the further back it helps to start. */
        fun rewindAfter(pausedMs: Long): Long = when {
            pausedMs < 10_000 -> 0
            pausedMs < 60_000 -> 2_000
            pausedMs < 5 * 60_000 -> 5_000
            pausedMs < 60 * 60_000 -> 10_000
            pausedMs < 24 * 3_600_000 -> 20_000
            else -> 30_000
        }

        fun describe(error: PlaybackException): String = when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "The audio file can't be opened. It may have been moved or deleted."
            else -> "This file can't be played. It may be damaged."
        }
    }
}
