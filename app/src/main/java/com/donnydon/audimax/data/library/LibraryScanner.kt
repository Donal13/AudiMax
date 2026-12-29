package com.donnydon.audimax.data.library

import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.Log
import androidx.core.graphics.scale
import androidx.room.withTransaction
import com.donnydon.audimax.audio.Engine
import com.donnydon.audimax.audio.Formats
import com.donnydon.audimax.audio.NativeAudio
import com.donnydon.audimax.audio.RawChapter
import com.donnydon.audimax.data.db.AudiDatabase
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.db.ChapterEntity
import com.donnydon.audimax.data.db.FileEntity
import com.donnydon.audimax.data.db.FolderEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class ScanState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    /** Folders that couldn't be read in the last scan, such as on a removed card. */
    val unreachable: List<String> = emptyList(),
)

/**
 * Finds audio in the listener's folders and turns it into books. Files are only read, never
 * changed. Files seen before are not opened again unless their size or date changed.
 */
class LibraryScanner(private val context: Context, private val db: AudiDatabase) {
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()
    private val lock = Mutex()
    private val coversDir = File(context.filesDir, "covers").apply { mkdirs() }

    private class Doc(val uri: Uri, val path: String, val size: Long, val modified: Long) {
        val name get() = path.substringAfterLast('/')
        val dir get() = path.substringBeforeLast('/', "")
        val stem get() = name.substringBeforeLast('.')
    }

    private class Listing(val audio: List<Doc>, val images: List<Doc>, val cues: List<Doc>, val places: List<Doc>)

    /** A place another app saved next to the files in [dir] of a library folder. */
    class PlaceFile(val folderId: Long, val dir: String, val uri: Uri)

    /** What the last scan found of those. */
    @Volatile
    var placeFiles: List<PlaceFile> = emptyList()
        private set

    suspend fun scan() = lock.withLock {
        withContext(Dispatchers.IO) {
            val unreachable = ArrayList<String>()
            val places = ArrayList<PlaceFile>()
            _state.value = ScanState(running = true)
            try {
                for (folder in db.folders().all()) {
                    val listing = try {
                        list(folder)
                    } catch (e: Exception) {
                        ensureActive()
                        Log.w(TAG, "Can't read ${folder.name}", e)
                        unreachable += folder.name
                        db.books().markMissing(booksIn(folder).map { it.id })
                        continue
                    }
                    readNewFiles(folder, listing)
                    rebuild(folder, listing)
                    listing.places.mapTo(places) { PlaceFile(folder.id, it.dir, it.uri) }
                }
            } finally {
                placeFiles = places
                _state.value = ScanState(running = false, unreachable = unreachable)
            }
        }
    }

    /** Applies changed groupings (after combining or splitting) without looking for new files. */
    suspend fun regroup(folderIds: Collection<Long>) = lock.withLock {
        withContext(Dispatchers.IO) {
            db.folders().all().filter { it.id in folderIds }.forEach { folder ->
                val listing = runCatching { list(folder) }.getOrDefault(Listing(emptyList(), emptyList(), emptyList(), emptyList()))
                rebuild(folder, listing)
            }
        }
    }

    suspend fun removeFolder(folder: FolderEntity) = lock.withLock {
        withContext(Dispatchers.IO) {
            val books = booksIn(folder)
            db.withTransaction {
                db.files().deleteFolder(folder.id)
                db.books().delete(books.map { it.id })
                db.folders().delete(folder.id)
            }
            books.forEach { b -> b.coverPath?.let { File(it).delete() } }
        }
    }

    private suspend fun booksIn(folder: FolderEntity) =
        db.books().all().filter { it.key.startsWith("${folder.id}:") }

    // ---- Finding files -----------------------------------------------------------------------

    private fun list(folder: FolderEntity): Listing {
        val tree = Uri.parse(folder.treeUri)
        val audio = ArrayList<Doc>()
        val images = ArrayList<Doc>()
        val cues = ArrayList<Doc>()
        val places = ArrayList<Doc>()
        val pending = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree) to ""))
        while (pending.isNotEmpty()) {
            val (docId, path) = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val cursor = context.contentResolver.query(children, COLUMNS, null, null, null)
                ?: throw IllegalStateException("No answer for $path")
            cursor.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    if (name.startsWith(".")) continue
                    val childPath = if (path.isEmpty()) name else "$path/$name"
                    if (c.getString(2) == Document.MIME_TYPE_DIR) {
                        pending += c.getString(0) to childPath
                        continue
                    }
                    val doc = Doc(
                        DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                        childPath, c.longOrZero(3), c.longOrZero(4),
                    )
                    if (name == SavedPlaces.FILE_NAME) places += doc
                    else when (Formats.extension(name)) {
                        in Formats.AUDIO_EXTENSIONS -> audio += doc
                        in Formats.IMAGE_EXTENSIONS -> images += doc
                        "cue" -> cues += doc
                    }
                }
            }
        }
        return Listing(audio, images, cues, places)
    }

    private fun Cursor.longOrZero(column: Int) = if (isNull(column)) 0L else getLong(column)

    // ---- Reading files -----------------------------------------------------------------------

    private suspend fun readNewFiles(folder: FolderEntity, listing: Listing) = coroutineScope {
        val known = db.files().inFolder(folder.id).associateBy { it.uri }
        val present = listing.audio.map { it.uri.toString() }.toSet()
        val gone = known.values.filter { it.uri !in present }
        // A file that was combined or split by hand and has since been renamed or moved.
        val regrouped = gone.filter { it.groupOverride != null }.groupBy { it.size to it.modified }
            .mapNotNull { (what, files) -> files.singleOrNull()?.let { what to it } }.toMap()
        gone.map { it.uri }.chunked(500).forEach { db.files().delete(it) }

        val fresh = listing.audio.filter { doc ->
            val old = known[doc.uri.toString()]
            old == null || old.size != doc.size || old.modified != doc.modified
        }
        if (fresh.isEmpty()) return@coroutineScope
        val base = _state.value
        _state.value = base.copy(total = base.total + fresh.size)
        val cues = listing.cues.associateBy { it.dir to it.stem.lowercase() }
        // A few at a time: storage is the limit, not the processor. Saving as we go means an
        // interrupted scan picks up where it stopped.
        for (batch in fresh.chunked(PARALLEL)) {
            ensureActive()
            val read = batch.map { doc ->
                val old = known[doc.uri.toString()] ?: regrouped[doc.size to doc.modified]
                async { read(folder, doc, old, cues[doc.dir to doc.stem.lowercase()]) }
            }.awaitAll()
            db.files().upsert(read)
            _state.value = _state.value.let { it.copy(done = it.done + batch.size) }
        }
    }

    private fun read(folder: FolderEntity, doc: Doc, old: FileEntity?, cue: Doc?): FileEntity {
        val probe = runCatching { NativeAudio.probe(context, doc.uri) }
            .onFailure { Log.w(TAG, "Can't read ${doc.name}", it) }.getOrNull()
        var chapters = probe?.chapters.orEmpty()
        if (chapters.size < 2 && cue != null) {
            val text = runCatching { context.contentResolver.openInputStream(cue.uri)?.use { it.readBytes() } }.getOrNull()
            if (text != null && text.size < 1_000_000) {
                chapters = Chapters.parseCue(String(text, Charsets.UTF_8)).ifEmpty { chapters }
            }
        }
        return FileEntity(
            uri = doc.uri.toString(),
            folderId = folder.id,
            path = doc.path,
            size = doc.size,
            modified = doc.modified,
            durationMs = probe?.durationMs ?: 0,
            engine = probe?.let(Formats::engineFor) ?: Engine.NATIVE,
            vbr = probe?.variableBitrate ?: false,
            hasCover = probe?.hasCover ?: false,
            drm = probe?.drmProtected ?: false,
            playable = probe != null && !probe.drmProtected && probe.decodable && probe.durationMs > 0,
            tags = JSONObject(probe?.tags.orEmpty().mapValues { it.value.take(MAX_TAG) }).toString(),
            chapters = chaptersToJson(chapters),
            groupOverride = old?.groupOverride,
            bookId = old?.bookId,
            position = old?.position ?: 0,
        )
    }

    // ---- Building books ----------------------------------------------------------------------

    private suspend fun rebuild(folder: FolderEntity, listing: Listing) {
        val files = db.files().inFolder(folder.id).filter { it.playable }
        val byUri = files.associateBy { it.uri }
        val groups = Grouping.group(files.map { it.toScanned() })
        val before = booksIn(folder)
        val byKey = before.associateBy { it.key }
        val newKeys = groups.map { "${folder.id}:${it.key}" }.toSet()
        // Books whose place is now empty may simply have been moved or renamed.
        val adrift = db.books().all().filter { b -> b.key !in newKeys && (b.missing || b.key.startsWith("${folder.id}:")) }
            // Of two copies, the one that was listened to comes first.
            .sortedByDescending { it.lastPlayedAt }.groupByTo(HashMap()) { it.fingerprint }
        val kept = HashSet<Long>()

        for (group in groups) {
            val members = group.files.map { byUri.getValue(it.uri) }
            val key = "${folder.id}:${group.key}"
            val fingerprint = fingerprint(members)
            val old = byKey[key] ?: adrift[fingerprint]?.removeFirstOrNull()
            val book = save(group, members, key, fingerprint, old, listing)
            kept += book
        }
        db.books().markMissing(before.map { it.id }.filter { it !in kept })
    }

    private suspend fun save(
        group: BookGroup,
        members: List<FileEntity>,
        key: String,
        fingerprint: String,
        old: BookEntity?,
        listing: Listing,
    ): Long {
        val unchanged = old != null && old.fingerprint == fingerprint && old.key == key && !old.missing &&
            members.withIndex().all { (i, f) -> f.bookId == old.id && f.position == i } &&
            (old.coverPath == null || File(old.coverPath).exists())
        if (unchanged) return old.id

        val details = Tags.describe(group)
        val duration = members.sumOf { it.durationMs }
        val formats = members.map { Formats.label(it.path) }.distinct().joinToString(", ")
        val base = old ?: BookEntity(
            key = key, fingerprint = fingerprint, title = "", author = "",
            durationMs = 0, fileCount = 0, sizeBytes = 0, formats = "", addedAt = System.currentTimeMillis(),
        )
        var book = base.copy(
            key = key,
            fingerprint = fingerprint,
            durationMs = duration,
            fileCount = members.size,
            sizeBytes = members.sumOf { it.size },
            formats = formats,
            positionMs = base.positionMs.coerceAtMost(duration),
            missing = false,
        )
        if (!base.edited) {
            book = book.copy(
                title = details.title, author = details.author, narrator = details.narrator,
                series = details.series, seriesIndex = details.seriesIndex,
                year = details.year, description = details.description,
            )
        }
        // A lone chapter is the book itself, so it goes by the book's title and not a file name.
        val chapters = Chapters.build(members.map { it.toChapterSource() })
            .let { if (it.size == 1) listOf(it[0].copy(title = book.title)) else it }
        val id = db.withTransaction {
            val id = if (old == null) db.books().insert(book) else {
                db.books().update(book)
                book.id
            }
            db.files().update(members.mapIndexed { i, f -> f.copy(bookId = id, position = i) })
            db.books().replaceChapters(id, chapters.mapIndexed { i, c ->
                ChapterEntity(bookId = id, position = i, title = c.title, startMs = c.startMs, endMs = c.endMs)
            })
            id
        }
        val coverMissing = book.coverPath == null || !File(book.coverPath!!).exists()
        if (!book.customCover && (coverMissing || base.fingerprint != fingerprint)) {
            findCover(group, members, listing)?.let { bitmap ->
                val path = storeCover(id, bitmap)
                db.books().get(id)?.let { db.books().update(it.copy(coverPath = path)) }
                base.coverPath?.takeIf { it != path }?.let { File(it).delete() }
            }
        }
        return id
    }

    // ---- Covers ------------------------------------------------------------------------------

    private fun findCover(group: BookGroup, members: List<FileEntity>, listing: Listing): Bitmap? {
        val stems = members.map { it.path.substringBeforeLast('.') }.toSet()
        val sameName = listing.images.firstOrNull { it.path.substringBeforeLast('.') in stems }
        val inDir = if (group.ownsDir) listing.images.filter { it.dir == group.dir } else emptyList()
        val named = inDir.filter { it.stem.lowercase() in COVER_NAMES }.maxByOrNull { it.size }
        val embedded = members.firstOrNull { it.hasCover }

        fun load(doc: Doc?) = doc?.let { d ->
            runCatching { context.contentResolver.openInputStream(d.uri)?.use { it.readBytes() } }.getOrNull()?.let(::decode)
        }
        return load(sameName) ?: load(named)
            ?: embedded?.let { runCatching { NativeAudio.cover(context, Uri.parse(it.uri)) }.getOrNull() }?.let(::decode)
            ?: load(inDir.maxByOrNull { it.size })
    }

    /** Copies a picture the listener chose into the app's own storage. */
    suspend fun importCover(bookId: Long, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            ?.let(::decode)?.let { storeCover(bookId, it) }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        if (largest <= 0) return null
        var sample = 1
        while (largest / (sample * 2) >= COVER_SIZE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val scale = COVER_SIZE.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (scale >= 1f) return bitmap
        return bitmap.scale((bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1))
    }

    private fun storeCover(bookId: Long, bitmap: Bitmap): String {
        // A new name each time, so image caches never show the old cover.
        val file = File(coversDir, "$bookId-${System.currentTimeMillis()}.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return file.absolutePath
    }

    companion object {
        private const val TAG = "LibraryScanner"
        private const val PARALLEL = 4
        private const val COVER_SIZE = 1000
        private const val MAX_TAG = 8_000
        private val COVER_NAMES = setOf("cover", "folder", "front", "poster", "albumart", "album", "art")
        private val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )

        /** Same files, same fingerprint, wherever they are and whatever they are called. */
        fun fingerprint(files: List<FileEntity>): String = digest(files.map { "${it.size}|${it.durationMs}" })

        /** The fingerprint of version 1.0, which is in backups made with it. It used the file names. */
        fun fingerprintByName(files: List<FileEntity>): String =
            digest(files.map { "${it.path.substringAfterLast('/')}|${it.size}" })

        internal fun digest(parts: List<String>): String {
            val text = parts.sorted().joinToString("\n")
            return MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
                .take(16).joinToString("") { "%02x".format(it) }
        }

        fun FileEntity.tagMap(): Map<String, String> {
            val json = JSONObject(tags)
            return json.keys().asSequence().associateWith { json.getString(it) }
        }

        fun FileEntity.toScanned() = ScannedFile(uri, path, size, durationMs, tagMap(), groupOverride)

        fun FileEntity.toChapterSource() = ChapterSource(
            path.substringAfterLast('/').substringBeforeLast('.'), durationMs, tagMap(), chaptersFromJson(chapters),
        )

        private fun chaptersToJson(chapters: List<RawChapter>): String = JSONArray().apply {
            chapters.forEach { put(JSONArray().put(it.startMs).put(it.endMs).put(it.title)) }
        }.toString()

        private fun chaptersFromJson(text: String): List<RawChapter> {
            val array = JSONArray(text)
            return (0 until array.length()).map { i ->
                val c = array.getJSONArray(i)
                RawChapter(c.getLong(0), c.getLong(1), c.getString(2))
            }
        }
    }
}
