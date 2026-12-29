package com.donnydon.audimax.data.library

import java.io.IOException

/** Where the listener was in one folder of audio, as another audiobook app saved it. */
data class SavedPlace(
    /** The file that was playing, seen from the folder. */
    val fileName: String,
    /** Position in that file. */
    val filePositionMs: Long,
    val finished: Boolean,
    val lastPlayedAt: Long,
    val speed: Float,
)

/** What a saved place means for one book here. */
data class BookPlace(
    val bookId: Long,
    val positionMs: Long,
    val finished: Boolean,
    val lastPlayedAt: Long,
    /** Null when it was the normal speed. */
    val speed: Float?,
)

/**
 * Smart AudioBook Player keeps one file per folder of audio, holding the place in it. AudiMax only
 * reads those files.
 */
object SavedPlaces {
    const val FILE_NAME = "position.sabp.dat"

    /** Returns null for a book that wasn't started. */
    fun parse(bytes: ByteArray): SavedPlace? {
        val fields = try {
            JavaStream.readObject(bytes)
        } catch (_: IOException) {
            return null
        }
        val file = fields["mFileName"] as? String ?: return null
        val seconds = fields["mFilePosition"] as? Int ?: return null
        val state = fields["mBookState"] as? String
        val finished = state == "Finished"
        if (!finished && (state == "New" || seconds <= 0 && fields["mCurrentPlaybackTimeCache"] as? Int == 0)) return null
        return SavedPlace(
            fileName = file.trimStart('/'),
            filePositionMs = seconds.coerceAtLeast(0) * 1000L,
            finished = finished,
            lastPlayedAt = (fields["mLastPlaybackTime"] as? Long ?: 0).coerceAtLeast(0),
            speed = (fields["mPlaybackSpeed"] as? Float)?.takeIf { it in 0.5f..3.5f } ?: 1f,
        )
    }

    class PlacedFile(val bookId: Long, val path: String, val durationMs: Long) {
        val dir get() = path.substringBeforeLast('/', "")

        /** In a folder, or in one below it such as "CD 1". */
        fun isIn(folder: String) = dir == folder || folder.isNotEmpty() && dir.startsWith("$folder/")
    }

    /**
     * Turns the place saved in the folder [dir] into places in its books. That app sees a folder as
     * one long book, so when the folder holds several here, those before the current file are done.
     *
     * @param files the files of the library folder, those of one book in its playing order
     */
    fun locate(place: SavedPlace, dir: String, files: List<PlacedFile>): List<BookPlace> {
        val books = files.groupBy { it.bookId }
        fun at(id: Long, positionMs: Long, finished: Boolean = false) =
            BookPlace(id, positionMs, finished, place.lastPlayedAt, place.speed.takeIf { it != 1f })

        fun startOf(file: PlacedFile) = books.getValue(file.bookId).takeWhile { it !== file }.sumOf { it.durationMs }

        // The books that are wholly in this folder. Books of folders below have a place of their own.
        val whole = books.filterValues { members -> members.all { it.isIn(dir) } }
        val covered = whole.filterValues { members -> members.any { it.dir == dir } }.ifEmpty { whole }

        if (place.finished) {
            if (covered.isNotEmpty()) return covered.keys.map { at(it, 0, finished = true) }
            // One disc of a longer book.
            val last = files.lastOrNull { it.dir == dir } ?: return emptyList()
            return listOf(at(last.bookId, startOf(last) + last.durationMs))
        }
        val path = if (dir.isEmpty()) place.fileName else "$dir/${place.fileName}"
        val current = files.firstOrNull { it.path == path }
            ?: files.singleOrNull { it.isIn(dir) && it.path.substringAfterLast('/') == place.fileName.substringAfterLast('/') }
            ?: return emptyList()
        val before = covered.filter { (id, members) ->
            id != current.bookId && members.all { NaturalOrder.compare(it.path, current.path) < 0 }
        }
        return before.keys.map { at(it, 0, finished = true) } +
            at(current.bookId, startOf(current) + place.filePositionMs.coerceAtMost(current.durationMs))
    }
}
