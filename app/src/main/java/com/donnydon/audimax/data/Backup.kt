package com.donnydon.audimax.data

import com.donnydon.audimax.data.db.AudiDatabase
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.db.BookmarkEntity
import com.donnydon.audimax.data.db.BookmarkKind
import com.donnydon.audimax.data.db.ShelfBook
import com.donnydon.audimax.data.db.ShelfEntity
import com.donnydon.audimax.data.library.LibraryScanner
import org.json.JSONArray
import org.json.JSONObject

/**
 * Saves progress, bookmarks, shelves and edited details to a file, and merges them back in.
 * Books are matched by their files, so a backup works on a new phone and with moved folders.
 */
class Backup(private val db: AudiDatabase) {

    data class RestoreResult(val books: Int, val bookmarks: Int, val unmatched: Int)

    suspend fun export(): String {
        val entries = db.shelves().allEntries().groupBy({ it.bookId }, { it.shelfId })
        val shelves = db.shelves().all().associateBy { it.id }
        val books = JSONArray()
        for (b in db.books().all()) {
            val marks = JSONArray()
            for (m in db.bookmarks().forBook(b.id)) {
                marks.put(
                    JSONObject().put("position", m.positionMs).put("note", m.note)
                        .put("kind", m.kind.name).put("created", m.createdAt)
                )
            }
            books.put(
                JSONObject()
                    .put("fingerprint", b.fingerprint)
                    .put("title", b.title).put("author", b.author).put("narrator", b.narrator)
                    .put("series", b.series).put("seriesIndex", b.seriesIndex ?: JSONObject.NULL)
                    .put("year", b.year).put("description", b.description).put("edited", b.edited)
                    .put("duration", b.durationMs).put("position", b.positionMs)
                    .put("lastPlayed", b.lastPlayedAt).put("finished", b.finishedAt)
                    .put("speed", b.speed?.toDouble() ?: JSONObject.NULL).put("hidden", b.hidden)
                    .put("shelves", JSONArray(entries[b.id].orEmpty().mapNotNull { shelves[it]?.name }))
                    .put("bookmarks", marks)
            )
        }
        return JSONObject()
            .put("app", "AudiMax").put("version", 1).put("created", System.currentTimeMillis())
            .put("shelves", JSONArray(shelves.values.map { it.name }))
            .put("books", books)
            .toString(2)
    }

    /** Merges a backup into the library. Newer progress on the phone is kept. */
    suspend fun restore(text: String): RestoreResult {
        val root = JSONObject(text)
        require(root.optString("app") == "AudiMax") { "Not an AudiMax backup" }
        val shelfIds = HashMap<String, Long>()
        db.shelves().all().forEach { shelfIds[it.name] = it.id }
        suspend fun shelf(name: String) = shelfIds[name]
            ?: db.shelves().insert(ShelfEntity(name = name, createdAt = System.currentTimeMillis())).also { shelfIds[name] = it }

        root.optJSONArray("shelves")?.let { a -> for (i in 0 until a.length()) shelf(a.getString(i)) }

        val library = db.books().all()
        val byName = library.associate { it.id to LibraryScanner.fingerprintByName(db.files().forBook(it.id)) }
        var matched = 0
        var marksAdded = 0
        var unmatched = 0
        val saved = root.getJSONArray("books")
        for (i in 0 until saved.length()) {
            val o = saved.getJSONObject(i)
            val book = match(o, library, byName)
            if (book == null) {
                unmatched++
                continue
            }
            matched++
            db.books().update(merge(book, o))

            val existing = db.bookmarks().forBook(book.id).map { it.positionMs to it.note }.toSet()
            val marks = o.optJSONArray("bookmarks") ?: JSONArray()
            for (j in 0 until marks.length()) {
                val m = marks.getJSONObject(j)
                val mark = BookmarkEntity(
                    bookId = book.id, positionMs = m.getLong("position"), note = m.optString("note"),
                    kind = BookmarkKind.entries.firstOrNull { it.name == m.optString("kind") } ?: BookmarkKind.MANUAL,
                    createdAt = m.optLong("created"),
                )
                if (mark.positionMs to mark.note in existing) continue
                db.bookmarks().insert(mark)
                marksAdded++
            }
            val on = o.optJSONArray("shelves") ?: JSONArray()
            for (j in 0 until on.length()) db.shelves().add(ShelfBook(shelf(on.getString(j)), book.id))
        }
        return RestoreResult(matched, marksAdded, unmatched)
    }

    companion object {
        /** The same files, or failing that the same title, author and length. */
        internal fun match(o: JSONObject, library: List<BookEntity>, byName: Map<Long, String> = emptyMap()): BookEntity? =
            library.firstOrNull { it.fingerprint == o.optString("fingerprint") }
                ?: library.firstOrNull { byName[it.id] == o.optString("fingerprint") }
                ?: library.firstOrNull {
                    it.title.equals(o.optString("title"), true) && it.author.equals(o.optString("author"), true) &&
                        kotlin.math.abs(it.durationMs - o.optLong("duration")) < 60_000
                }

        internal fun merge(book: BookEntity, o: JSONObject): BookEntity {
            var b = book
            if (o.optLong("lastPlayed") > book.lastPlayedAt || (book.lastPlayedAt == 0L && book.finishedAt == 0L)) {
                b = b.copy(
                    positionMs = o.optLong("position").coerceIn(0, book.durationMs),
                    lastPlayedAt = o.optLong("lastPlayed"),
                    finishedAt = o.optLong("finished"),
                )
            }
            if (b.speed == null && !o.isNull("speed")) b = b.copy(speed = o.optDouble("speed").toFloat())
            if (o.optBoolean("hidden")) b = b.copy(hidden = true)
            if (o.optBoolean("edited") && !book.edited) {
                b = b.copy(
                    title = o.optString("title"), author = o.optString("author"), narrator = o.optString("narrator"),
                    series = o.optString("series"),
                    seriesIndex = if (o.isNull("seriesIndex")) null else o.optDouble("seriesIndex"),
                    year = o.optString("year"), description = o.optString("description"), edited = true,
                )
            }
            return b
        }
    }
}
