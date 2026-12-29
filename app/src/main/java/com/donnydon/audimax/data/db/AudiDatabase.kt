package com.donnydon.audimax.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.donnydon.audimax.data.library.LibraryScanner

@Database(
    entities = [
        FolderEntity::class, FileEntity::class, BookEntity::class, ChapterEntity::class,
        BookmarkEntity::class, ShelfEntity::class, ShelfBook::class, SessionEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class AudiDatabase : RoomDatabase() {
    abstract fun folders(): FolderDao
    abstract fun files(): FileDao
    abstract fun books(): BookDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun shelves(): ShelfDao
    abstract fun sessions(): SessionDao

    companion object {
        fun create(context: Context): AudiDatabase =
            Room.databaseBuilder(context, AudiDatabase::class.java, "audimax.db").addMigrations(FINGERPRINTS).build()

        /** Same tables, but fingerprints no longer depend on file names. */
        internal val FINGERPRINTS = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val files = HashMap<Long, ArrayList<String>>()
                db.query("SELECT bookId, size, durationMs FROM files WHERE bookId IS NOT NULL AND playable = 1").use { c ->
                    while (c.moveToNext()) files.getOrPut(c.getLong(0)) { ArrayList() } += "${c.getLong(1)}|${c.getLong(2)}"
                }
                for ((book, parts) in files) {
                    db.execSQL("UPDATE books SET fingerprint = ? WHERE id = ?", arrayOf<Any>(LibraryScanner.digest(parts), book))
                }
                // Version 1.0 ran out of memory on very long books and gave them to FFmpeg for good.
                // Forgetting the date makes the next scan choose again.
                db.execSQL("UPDATE files SET modified = 0 WHERE engine = 'FFMPEG' AND durationMs > 21600000")
            }
        }
    }
}
