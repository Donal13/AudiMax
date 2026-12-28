package com.donnydon.audimax.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        FolderEntity::class, FileEntity::class, BookEntity::class, ChapterEntity::class,
        BookmarkEntity::class, ShelfEntity::class, ShelfBook::class, SessionEntity::class,
    ],
    version = 1,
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
            Room.databaseBuilder(context, AudiDatabase::class.java, "audimax.db").build()
    }
}
