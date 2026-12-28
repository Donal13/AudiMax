package com.donnydon.audimax.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.donnydon.audimax.audio.Engine

/** A folder the listener picked. AudiMax only ever reads from it. */
@Entity(tableName = "folders", indices = [Index("treeUri", unique = true)])
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val treeUri: String,
    val name: String,
    val addedAt: Long,
)

/** One audio file. Tags are kept so books can be regrouped without reading files again. */
@Entity(tableName = "files", indices = [Index("folderId"), Index("bookId")])
data class FileEntity(
    @PrimaryKey val uri: String,
    val folderId: Long,
    /** Path below the library folder, with "/" separators. */
    val path: String,
    val size: Long,
    val modified: Long,
    val durationMs: Long,
    val engine: Engine,
    val vbr: Boolean,
    val hasCover: Boolean,
    val drm: Boolean,
    /** False when no audio could be read from the file. */
    val playable: Boolean,
    /** JSON object of tag name to value. */
    val tags: String,
    /** JSON array of [startMs, endMs, title]. */
    val chapters: String,
    /** Set when the listener combined or split books; replaces the automatic grouping. */
    val groupOverride: String? = null,
    val bookId: Long? = null,
    /** Place in the book. */
    val position: Int = 0,
)

@Entity(tableName = "books", indices = [Index("key", unique = true)])
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Identifies the book across rescans: its folder, and path within it. */
    val key: String,
    /** Identifies the files themselves, so a moved or renamed book keeps its place. */
    val fingerprint: String,
    val title: String,
    val author: String,
    val narrator: String = "",
    val series: String = "",
    val seriesIndex: Double? = null,
    val year: String = "",
    val description: String = "",
    val coverPath: String? = null,
    /** The listener chose the cover; rescans leave it alone. */
    val customCover: Boolean = false,
    /** The listener edited the details; rescans leave them alone. */
    val edited: Boolean = false,
    val durationMs: Long,
    val fileCount: Int,
    val sizeBytes: Long,
    val formats: String,
    /** Place in the whole book, across all its files. */
    val positionMs: Long = 0,
    /** Speed for this book, or null for the default. */
    val speed: Float? = null,
    val addedAt: Long,
    val lastPlayedAt: Long = 0,
    val finishedAt: Long = 0,
    /** Files aren't reachable now (moved, deleted, or the card is out). Progress is kept. */
    val missing: Boolean = false,
    /** Removed from the library by the listener. */
    val hidden: Boolean = false,
) {
    val isFinished get() = finishedAt > 0
    val isStarted get() = !isFinished && positionMs > 0
    val progress get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val remainingMs get() = (durationMs - positionMs).coerceAtLeast(0)
}

@Entity(
    tableName = "chapters",
    indices = [Index("bookId")],
    foreignKeys = [ForeignKey(BookEntity::class, ["id"], ["bookId"], onDelete = ForeignKey.CASCADE)],
)
data class ChapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val position: Int,
    val title: String,
    /** Times in the whole book. */
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs get() = endMs - startMs
}

enum class BookmarkKind { MANUAL, SLEEP }

@Entity(
    tableName = "bookmarks",
    indices = [Index("bookId")],
    foreignKeys = [ForeignKey(BookEntity::class, ["id"], ["bookId"], onDelete = ForeignKey.CASCADE)],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val positionMs: Long,
    val note: String = "",
    val kind: BookmarkKind = BookmarkKind.MANUAL,
    val createdAt: Long,
)

@Entity(tableName = "shelves")
data class ShelfEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

@Entity(
    tableName = "shelf_books",
    primaryKeys = ["shelfId", "bookId"],
    indices = [Index("bookId")],
    foreignKeys = [
        ForeignKey(ShelfEntity::class, ["id"], ["shelfId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(BookEntity::class, ["id"], ["bookId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class ShelfBook(val shelfId: Long, val bookId: Long)

/** One stretch of listening, for history and statistics. */
@Entity(
    tableName = "sessions",
    indices = [Index("bookId"), Index("startedAt")],
    foreignKeys = [ForeignKey(BookEntity::class, ["id"], ["bookId"], onDelete = ForeignKey.CASCADE)],
)
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val startedAt: Long,
    val endedAt: Long,
    val fromMs: Long,
    val toMs: Long,
    /** Real time spent listening. */
    val listenedMs: Long,
)
