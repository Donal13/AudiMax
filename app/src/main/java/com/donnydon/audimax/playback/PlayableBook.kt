package com.donnydon.audimax.playback

import android.net.Uri
import com.donnydon.audimax.audio.Engine
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.db.ChapterEntity

data class PlayFile(
    val uri: Uri,
    /** Where the file starts in the whole book. */
    val startMs: Long,
    val durationMs: Long,
    val engine: Engine,
    val vbr: Boolean,
)

/** A book with everything needed to play it. Times are positions in the whole book. */
class PlayableBook(
    val book: BookEntity,
    val files: List<PlayFile>,
    chapters: List<ChapterEntity>,
) {
    val id get() = book.id
    val durationMs = files.sumOf { it.durationMs }
    val chapters: List<ChapterEntity> = chapters.ifEmpty {
        listOf(ChapterEntity(bookId = book.id, position = 0, title = book.title, startMs = 0, endMs = durationMs))
    }.titledBy(book)

    fun chapterAt(positionMs: Long): Int = chapters.indexAt(positionMs)

    fun fileAt(positionMs: Long): Int {
        val i = files.binarySearchBy(positionMs) { it.startMs }
        return (if (i >= 0) i else -i - 2).coerceIn(0, files.lastIndex)
    }
}

/** Keeps a lone chapter's name in step with the book's, which can be edited. */
fun List<ChapterEntity>.titledBy(book: BookEntity): List<ChapterEntity> =
    if (size == 1) listOf(first().copy(title = book.title)) else this

/** Index of the chapter playing at a position. */
fun List<ChapterEntity>.indexAt(positionMs: Long): Int {
    if (isEmpty()) return -1
    val i = binarySearchBy(positionMs) { it.startMs }
    return (if (i >= 0) i else -i - 2).coerceIn(0, lastIndex)
}
