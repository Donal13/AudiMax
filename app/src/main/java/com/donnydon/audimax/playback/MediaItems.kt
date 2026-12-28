package com.donnydon.audimax.playback

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import com.donnydon.audimax.BuildConfig
import com.donnydon.audimax.audio.Engine
import com.donnydon.audimax.audio.FfmpegDataSource
import com.donnydon.audimax.data.db.BookEntity
import java.io.File

object MediaIds {
    const val ROOT = "root"
    const val RECENT = "recent"
    const val BOOKS = "books"
    const val AUTHORS = "authors"
    private const val BOOK = "book:"
    private const val AUTHOR = "author:"

    fun book(id: Long) = "$BOOK$id"
    fun author(name: String) = "$AUTHOR$name"

    /** Understands "book:12" and the "book:12/3" of a chapter. */
    fun bookId(mediaId: String?): Long? =
        mediaId?.takeIf { it.startsWith(BOOK) }?.removePrefix(BOOK)?.substringBefore('/')?.toLongOrNull()

    fun chapterIndex(mediaId: String?): Int? =
        mediaId?.takeIf { it.startsWith(BOOK) && '/' in it }?.substringAfter('/')?.toIntOrNull()

    fun authorName(mediaId: String?): String? =
        mediaId?.takeIf { it.startsWith(AUTHOR) }?.removePrefix(AUTHOR)
}

@UnstableApi
object MediaItems {
    lateinit var appContext: Context

    /** One file of a book, for ExoPlayer. */
    fun file(f: PlayFile): MediaItem = MediaItem.Builder()
        .setUri(if (f.engine == Engine.FFMPEG) FfmpegDataSource.wrap(f.uri, f.durationMs) else f.uri)
        .setTag(f)
        .build()

    /** One chapter, as system controls show it. */
    fun chapter(b: PlayableBook, index: Int): MediaItem {
        val single = b.chapters.size == 1
        return MediaItem.Builder()
            .setMediaId("${MediaIds.book(b.id)}/$index")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(if (single) b.book.title else b.chapters[index].title)
                    .setArtist(if (single) b.book.author else b.book.title)
                    .setAlbumTitle(b.book.title)
                    .setAlbumArtist(b.book.author)
                    .setArtworkUri(coverUri(b.book))
                    .setTrackNumber(index + 1)
                    .setTotalTrackCount(b.chapters.size)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .build()
            )
            .build()
    }

    /** A whole book, for browsing in a car. */
    fun book(b: BookEntity): MediaItem = MediaItem.Builder()
        .setMediaId(MediaIds.book(b.id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(b.title)
                .setArtist(b.author)
                .setSubtitle(b.author)
                .setArtworkUri(coverUri(b))
                .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .build()
        )
        .build()

    fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS)
                .setIsPlayable(false)
                .setIsBrowsable(true)
                .build()
        )
        .build()

    fun coverUri(b: BookEntity): Uri? = b.coverPath?.let { File(it) }?.takeIf { it.exists() }
        ?.let { FileProvider.getUriForFile(appContext, "${BuildConfig.APPLICATION_ID}.covers", it) }
}
