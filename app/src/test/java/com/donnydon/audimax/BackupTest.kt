package com.donnydon.audimax

import com.donnydon.audimax.audio.Engine
import com.donnydon.audimax.data.Backup
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.db.FileEntity
import com.donnydon.audimax.data.library.LibraryScanner
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupTest {
    private fun file(path: String, size: Long, durationMs: Long) = FileEntity(
        uri = path, folderId = 1, path = path, size = size, modified = 1, durationMs = durationMs, engine = Engine.NATIVE,
        vbr = false, hasCover = false, drm = false, playable = true, tags = "{}", chapters = "[]",
    )

    private fun book(id: Long, title: String, files: List<FileEntity>) = BookEntity(
        id = id, key = "$id", fingerprint = LibraryScanner.fingerprint(files), title = title, author = "Ann",
        durationMs = files.sumOf { it.durationMs }, fileCount = files.size, sizeBytes = 1, formats = "MP3", addedAt = 1,
    )

    private fun saved(fingerprint: String, title: String = "x", length: Long = 0) =
        JSONObject().put("fingerprint", fingerprint).put("title", title).put("author", "ann").put("duration", length)

    @Test fun renamingKeepsTheFingerprint() {
        val files = listOf(file("a/1.mp3", 10, 100), file("a/2.mp3", 20, 200))
        val renamed = listOf(file("b/Two.mp3", 20, 200), file("b/One.mp3", 10, 100))
        assertEquals(LibraryScanner.fingerprint(files), LibraryScanner.fingerprint(renamed))
        assertNotEquals(LibraryScanner.fingerprint(files), LibraryScanner.fingerprint(files.take(1)))
        assertNotEquals(LibraryScanner.fingerprint(files), LibraryScanner.fingerprint(listOf(files[0], file("a/2.mp3", 20, 201))))
    }

    @Test fun findsBooksInNewAndOldBackups() {
        val files = listOf(listOf(file("a/1.mp3", 10, 100_000)), listOf(file("b/1.mp3", 20, 200_000)))
        val library = files.mapIndexed { i, f -> book(i + 1L, "Book ${i + 1}", f) }
        val byName = library.zip(files).associate { (b, f) -> b.id to LibraryScanner.fingerprintByName(f) }
        assertEquals(2L, Backup.match(saved(LibraryScanner.fingerprint(files[1])), library, byName)?.id)
        // As version 1.0 wrote it.
        assertEquals(2L, Backup.match(saved(LibraryScanner.fingerprintByName(files[1])), library, byName)?.id)
        assertEquals(1L, Backup.match(saved("?", "book 1", 120_000), library, byName)?.id)
        assertNull(Backup.match(saved("?", "book 1", 900_000), library, byName))
    }
}
