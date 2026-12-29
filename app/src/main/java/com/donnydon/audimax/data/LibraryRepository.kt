package com.donnydon.audimax.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.donnydon.audimax.data.db.AudiDatabase
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.db.BookmarkEntity
import com.donnydon.audimax.data.db.BookmarkKind
import com.donnydon.audimax.data.db.FileEntity
import com.donnydon.audimax.data.db.FolderEntity
import com.donnydon.audimax.data.library.BookPlace
import com.donnydon.audimax.data.library.LibraryScanner
import com.donnydon.audimax.data.library.SavedPlaces
import com.donnydon.audimax.playback.PlayFile
import com.donnydon.audimax.playback.PlayableBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Everything the app does to the library, in terms of books rather than files. */
class LibraryRepository(
    private val context: Context,
    private val db: AudiDatabase,
    val scanner: LibraryScanner,
    private val scope: CoroutineScope,
) {
    private var scanJob: Job? = null

    private val _savedPlaces = MutableStateFlow<List<BookPlace>>(emptyList())

    /** Places from another audiobook app that are further on than the listener is here. */
    val savedPlaces: StateFlow<List<BookPlace>> = _savedPlaces.asStateFlow()

    /** Starts a scan unless one is running. */
    fun rescan() {
        if (scanJob?.isActive == true) return
        scanJob = scope.launch {
            scanner.scan()
            _savedPlaces.value = findSavedPlaces()
        }
    }

    // ---- Folders -----------------------------------------------------------------------------

    suspend fun addFolder(tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val docId = DocumentsContract.getTreeDocumentId(tree)
        // "primary:Books/Audio" is easier to recognise as "Books/Audio".
        val name = docId.substringAfter(':').ifEmpty { docId.substringBefore(':') }
        db.folders().insert(FolderEntity(treeUri = tree.toString(), name = name, addedAt = System.currentTimeMillis()))
        scanJob?.join()
        rescan()
    }

    suspend fun removeFolder(folder: FolderEntity) {
        scanJob?.cancel()
        scanJob?.join()
        scanner.removeFolder(folder)
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(folder.treeUri), Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    // ---- Playing -----------------------------------------------------------------------------

    suspend fun playable(bookId: Long): PlayableBook? {
        val book = db.books().get(bookId) ?: return null
        var start = 0L
        val files = db.files().forBook(bookId).map { f ->
            PlayFile(Uri.parse(f.uri), start, f.durationMs, f.engine, f.vbr).also { start += f.durationMs }
        }
        if (files.isEmpty()) return null
        return PlayableBook(book, files, db.books().chapters(bookId))
    }

    // ---- Progress ----------------------------------------------------------------------------

    suspend fun setFinished(bookId: Long, finished: Boolean) {
        if (finished) db.books().setFinished(bookId, System.currentTimeMillis()) else db.books().clearFinished(bookId)
    }

    suspend fun resetProgress(bookId: Long) = db.books().resetProgress(bookId)

    private suspend fun findSavedPlaces(): List<BookPlace> = withContext(Dispatchers.IO) {
        val found = scanner.placeFiles
        if (found.isEmpty()) return@withContext emptyList()
        val books = db.books().all().filter { !it.hidden && !it.missing }.associateBy { it.id }
        val byFolder = found.map { it.folderId }.distinct().associateWith { id ->
            db.files().inFolder(id).filter { it.bookId in books }.sortedBy { it.position }
                .map { SavedPlaces.PlacedFile(it.bookId!!, it.path, it.durationMs) }
        }
        found.flatMap { saved ->
            val files = byFolder.getValue(saved.folderId)
            if (files.none { it.isIn(saved.dir) && canTakePlace(books.getValue(it.bookId)) }) return@flatMap emptyList()
            val place = runCatching {
                context.contentResolver.openInputStream(saved.uri)?.use { it.readNBytesCompat(MAX_PLACE_FILE) }
            }.getOrNull()?.let(SavedPlaces::parse) ?: return@flatMap emptyList()
            SavedPlaces.locate(place, saved.dir, files).filter { p ->
                val book = books.getValue(p.bookId)
                canTakePlace(book) && (p.finished || p.positionMs > book.positionMs)
            }
            // A book on several discs has a place for each. The latest one counts.
        }.sortedByDescending { it.lastPlayedAt }.distinctBy { it.bookId }
    }

    /** A few minutes of trying a book out here don't count as listening to it. */
    private fun canTakePlace(b: BookEntity) = !b.isFinished && b.positionMs < TRIED_OUT_MS

    /** Carries on where the listener was in the other app. Returns how many books that was. */
    suspend fun takeSavedPlaces(): Int {
        val places = findSavedPlaces()
        for (p in places) {
            val book = db.books().get(p.bookId) ?: continue
            val last = p.lastPlayedAt.takeIf { it > 0 } ?: System.currentTimeMillis()
            db.books().setPlace(
                book.id, p.positionMs.coerceIn(0, book.durationMs), if (p.finished) last else 0,
                maxOf(last, book.lastPlayedAt), book.speed ?: p.speed,
            )
        }
        _savedPlaces.value = findSavedPlaces()
        return places.size
    }

    // ---- Bookmarks ---------------------------------------------------------------------------

    suspend fun addBookmark(
        bookId: Long,
        positionMs: Long,
        note: String = "",
        kind: BookmarkKind = BookmarkKind.MANUAL,
    ): BookmarkEntity {
        // Only the latest "fell asleep here" is of any use.
        if (kind == BookmarkKind.SLEEP) db.bookmarks().deleteSleepMarks(bookId)
        val bookmark = BookmarkEntity(
            bookId = bookId, positionMs = positionMs, note = note, kind = kind, createdAt = System.currentTimeMillis(),
        )
        return bookmark.copy(id = db.bookmarks().insert(bookmark))
    }

    // ---- Organising --------------------------------------------------------------------------

    suspend fun saveDetails(book: BookEntity, newCover: Uri?) {
        val cover = newCover?.let { scanner.importCover(book.id, it) }
        // Take progress from the database: playback may have moved on while editing.
        val current = db.books().get(book.id) ?: return
        db.books().update(
            current.copy(
                title = book.title, author = book.author, narrator = book.narrator,
                series = book.series, seriesIndex = book.seriesIndex, year = book.year,
                description = book.description, edited = true,
                coverPath = cover ?: current.coverPath,
                customCover = current.customCover || cover != null,
            )
        )
    }

    /** Goes back to the details in the files' tags. */
    suspend fun resetDetails(bookId: Long) {
        val book = db.books().get(bookId) ?: return
        // An empty fingerprint makes the scanner read the book's details afresh.
        db.books().update(book.copy(edited = false, customCover = false, fingerprint = ""))
        scanner.regroup(db.files().forBook(bookId).map { it.folderId }.toSet())
    }

    /**
     * Joins books into the first one, in the given order. Bookmarks move along; the combined
     * book keeps the first book's details, and its progress if it was started.
     */
    suspend fun combine(bookIds: List<Long>) {
        val target = bookIds.firstOrNull() ?: return
        val sources = bookIds.map { db.files().forBook(it) }
        val folders = sources.flatten().map { it.folderId }.toSet()
        if (folders.size != 1) return
        val key = "combined:${sources.first().first().path}"
        db.books().get(target)?.let { db.books().update(it.copy(key = "${folders.first()}:$key")) }

        val places = remember(bookIds)
        db.files().setGroup(sources.flatten().map { it.uri }, key)
        scanner.regroup(folders)
        restore(places)
        db.books().delete(bookIds.drop(1))
    }

    /** Makes every file of a book a book of its own. Bookmarks go to the file they point into. */
    suspend fun split(bookId: Long) {
        val files = db.files().forBook(bookId)
        if (files.size < 2) return
        val places = remember(listOf(bookId))
        files.forEach { db.files().setGroup(listOf(it.uri), "single:${it.path}") }
        val book = db.books().get(bookId) ?: return
        // The first file inherits the book itself, minus details that described the whole.
        db.books().update(book.copy(key = "${files.first().folderId}:single:${files.first().path}", edited = false))
        scanner.regroup(files.map { it.folderId }.toSet())
        restore(places)
    }

    private class Place(val file: FileEntity, val offsetMs: Long, val bookmark: BookmarkEntity?)

    /** Notes bookmarks and the current position as places in files, which survive regrouping. */
    private suspend fun remember(bookIds: List<Long>): List<Place> = bookIds.flatMapIndexed { i, id ->
        val files = db.files().forBook(id)
        val book = db.books().get(id)
        val places = db.bookmarks().forBook(id).mapNotNull { m ->
            locate(files, m.positionMs)?.let { (f, offset) -> Place(f, offset, m) }
        }
        val current = book?.takeIf { i == 0 && it.positionMs > 0 }
            ?.let { locate(files, it.positionMs) }?.let { (f, offset) -> Place(f, offset, null) }
        places + listOfNotNull(current)
    }

    private suspend fun restore(places: List<Place>) {
        for (p in places) {
            val file = db.files().inFolder(p.file.folderId).firstOrNull { it.uri == p.file.uri } ?: continue
            val bookId = file.bookId ?: continue
            val before = db.files().forBook(bookId).takeWhile { it.uri != file.uri }.sumOf { it.durationMs }
            val position = before + p.offsetMs
            if (p.bookmark != null) {
                db.bookmarks().update(p.bookmark.copy(bookId = bookId, positionMs = position))
            } else {
                val lastPlayed = db.books().get(bookId)?.lastPlayedAt ?: 0
                db.books().savePosition(bookId, position, lastPlayed)
            }
        }
    }

    private fun locate(files: List<FileEntity>, positionMs: Long): Pair<FileEntity, Long>? {
        var start = 0L
        for (f in files) {
            if (positionMs < start + f.durationMs || f === files.last()) return f to (positionMs - start)
            start += f.durationMs
        }
        return null
    }

    private fun InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < max) {
            val n = read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        const val TRIED_OUT_MS = 5 * 60_000L

        /** They are about a kilobyte; anything much bigger is something else. */
        const val MAX_PLACE_FILE = 64 * 1024
    }
}
