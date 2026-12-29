package com.donnydon.audimax.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE")
    fun observe(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders")
    suspend fun all(): List<FolderEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(folder: FolderEntity): Long

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface FileDao {
    @Query("SELECT * FROM files WHERE folderId = :folderId")
    suspend fun inFolder(folderId: Long): List<FileEntity>

    @Query("SELECT * FROM files WHERE bookId = :bookId ORDER BY position")
    suspend fun forBook(bookId: Long): List<FileEntity>

    @Query("SELECT * FROM files WHERE bookId = :bookId ORDER BY position")
    fun observeForBook(bookId: Long): Flow<List<FileEntity>>

    @Query("SELECT COUNT(*) FROM files WHERE playable = 0")
    fun observeUnplayableCount(): Flow<Int>

    @Query("SELECT * FROM files WHERE playable = 0 ORDER BY path")
    fun observeUnplayable(): Flow<List<FileEntity>>

    @Upsert
    suspend fun upsert(files: List<FileEntity>)

    @Update
    suspend fun update(files: List<FileEntity>)

    @Query("UPDATE files SET engine = :engine WHERE uri = :uri")
    suspend fun setEngine(uri: String, engine: com.donnydon.audimax.audio.Engine)

    @Query("UPDATE files SET groupOverride = :group WHERE uri IN (:uris)")
    suspend fun setGroup(uris: List<String>, group: String?)

    @Query("DELETE FROM files WHERE uri IN (:uris)")
    suspend fun delete(uris: List<String>)

    @Query("DELETE FROM files WHERE folderId = :folderId")
    suspend fun deleteFolder(folderId: Long)
}

@Dao
interface BookDao {
    @Query("SELECT * FROM books WHERE hidden = 0 ORDER BY title COLLATE NOCASE")
    fun observeAll(): Flow<List<BookEntity>>

    @Query("SELECT * FROM books WHERE id = :id")
    fun observe(id: Long): Flow<BookEntity?>

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun get(id: Long): BookEntity?

    @Query("SELECT * FROM books")
    suspend fun all(): List<BookEntity>

    @Query("SELECT * FROM books WHERE hidden = 0 AND missing = 0 ORDER BY title COLLATE NOCASE")
    suspend fun available(): List<BookEntity>

    @Query(
        """SELECT * FROM books WHERE hidden = 0 AND missing = 0 AND finishedAt = 0 AND lastPlayedAt > 0
           ORDER BY lastPlayedAt DESC LIMIT :limit"""
    )
    fun observeRecent(limit: Int): Flow<List<BookEntity>>

    @Query(
        """SELECT * FROM books WHERE hidden = 0 AND missing = 0 AND finishedAt = 0 AND lastPlayedAt > 0
           ORDER BY lastPlayedAt DESC LIMIT :limit"""
    )
    suspend fun recent(limit: Int): List<BookEntity>

    @Query("SELECT COUNT(*) FROM books WHERE hidden = 1")
    fun observeHiddenCount(): Flow<Int>

    @Insert
    suspend fun insert(book: BookEntity): Long

    @Update
    suspend fun update(book: BookEntity)

    @Query("DELETE FROM books WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("UPDATE books SET positionMs = :positionMs, lastPlayedAt = :now WHERE id = :id")
    suspend fun savePosition(id: Long, positionMs: Long, now: Long)

    @Query("UPDATE books SET finishedAt = :finishedAt, positionMs = 0 WHERE id = :id")
    suspend fun setFinished(id: Long, finishedAt: Long)

    @Query("UPDATE books SET finishedAt = 0 WHERE id = :id")
    suspend fun clearFinished(id: Long)

    @Query("UPDATE books SET finishedAt = 0, positionMs = 0, lastPlayedAt = 0 WHERE id = :id")
    suspend fun resetProgress(id: Long)

    @Query("UPDATE books SET positionMs = :positionMs, finishedAt = :finishedAt, lastPlayedAt = :lastPlayedAt, speed = :speed WHERE id = :id")
    suspend fun setPlace(id: Long, positionMs: Long, finishedAt: Long, lastPlayedAt: Long, speed: Float?)

    @Query("UPDATE books SET speed = :speed WHERE id = :id")
    suspend fun setSpeed(id: Long, speed: Float?)

    @Query("UPDATE books SET hidden = :hidden WHERE id = :id")
    suspend fun setHidden(id: Long, hidden: Boolean)

    @Query("UPDATE books SET hidden = 0")
    suspend fun unhideAll()

    @Query("UPDATE books SET missing = 1 WHERE id IN (:ids)")
    suspend fun markMissing(ids: List<Long>)

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY position")
    fun observeChapters(bookId: Long): Flow<List<ChapterEntity>>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY position")
    suspend fun chapters(bookId: Long): List<ChapterEntity>

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteChapters(bookId: Long)

    @Insert
    suspend fun insertChapters(chapters: List<ChapterEntity>)

    @Transaction
    suspend fun replaceChapters(bookId: Long, chapters: List<ChapterEntity>) {
        deleteChapters(bookId)
        insertChapters(chapters)
    }
}

data class BookmarkItem(
    @Embedded val bookmark: BookmarkEntity,
    val bookTitle: String,
    val coverPath: String?,
    val chapterTitle: String?,
)

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY positionMs")
    fun observeForBook(bookId: Long): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId ORDER BY positionMs")
    suspend fun forBook(bookId: Long): List<BookmarkEntity>

    @Query(
        """SELECT m.*, b.title AS bookTitle, b.coverPath AS coverPath,
             (SELECT c.title FROM chapters c WHERE c.bookId = m.bookId AND c.startMs <= m.positionMs
              ORDER BY c.startMs DESC LIMIT 1) AS chapterTitle
           FROM bookmarks m JOIN books b ON b.id = m.bookId
           WHERE b.hidden = 0
           ORDER BY b.title COLLATE NOCASE, m.bookId, m.positionMs"""
    )
    fun observeAll(): Flow<List<BookmarkItem>>

    @Insert
    suspend fun insert(bookmark: BookmarkEntity): Long

    @Update
    suspend fun update(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM bookmarks WHERE bookId = :bookId AND kind = 'SLEEP'")
    suspend fun deleteSleepMarks(bookId: Long)
}

data class ShelfWithCount(@Embedded val shelf: ShelfEntity, val bookCount: Int)

@Dao
interface ShelfDao {
    @Query(
        """SELECT s.*, (SELECT COUNT(*) FROM shelf_books sb JOIN books b ON b.id = sb.bookId
             WHERE sb.shelfId = s.id AND b.hidden = 0) AS bookCount
           FROM shelves s ORDER BY s.name COLLATE NOCASE"""
    )
    fun observe(): Flow<List<ShelfWithCount>>

    @Query("SELECT * FROM shelves")
    suspend fun all(): List<ShelfEntity>

    @Query("SELECT * FROM shelf_books")
    suspend fun allEntries(): List<ShelfBook>

    @Query("SELECT * FROM shelf_books")
    fun observeEntries(): Flow<List<ShelfBook>>

    @Insert
    suspend fun insert(shelf: ShelfEntity): Long

    @Query("UPDATE shelves SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM shelves WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(entry: ShelfBook)

    @Query("DELETE FROM shelf_books WHERE shelfId = :shelfId AND bookId = :bookId")
    suspend fun remove(shelfId: Long, bookId: Long)
}

data class SessionItem(
    @Embedded val session: SessionEntity,
    val bookTitle: String,
    val coverPath: String?,
    val chapterTitle: String?,
)

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionEntity): Long

    @Query("UPDATE sessions SET endedAt = :endedAt, toMs = :toMs, listenedMs = :listenedMs WHERE id = :id")
    suspend fun extend(id: Long, endedAt: Long, toMs: Long, listenedMs: Long)

    @Query(
        """SELECT s.*, b.title AS bookTitle, b.coverPath AS coverPath,
             (SELECT c.title FROM chapters c WHERE c.bookId = s.bookId AND c.startMs <= s.fromMs
              ORDER BY c.startMs DESC LIMIT 1) AS chapterTitle
           FROM sessions s JOIN books b ON b.id = s.bookId
           WHERE b.hidden = 0 AND s.listenedMs >= 10000
           ORDER BY s.startedAt DESC LIMIT 300"""
    )
    fun observeRecent(): Flow<List<SessionItem>>

    @Query("SELECT COALESCE(SUM(listenedMs), 0) FROM sessions WHERE startedAt >= :since")
    fun observeListenedSince(since: Long): Flow<Long>

    @Query("DELETE FROM sessions")
    suspend fun clear()
}
