package com.donnydon.audimax.data.library

import com.donnydon.audimax.audio.Formats

/** What grouping needs to know about a file. */
data class ScannedFile(
    val uri: String,
    /** Path below the library folder, such as "Author/Title/CD1/01.mp3". */
    val path: String,
    val size: Long,
    val durationMs: Long,
    val tags: Map<String, String> = emptyMap(),
    val groupOverride: String? = null,
) {
    val name get() = path.substringAfterLast('/')
    val stem get() = name.substringBeforeLast('.')
    val dir get() = path.substringBeforeLast('/', "")
    val album get() = tags["album"].orEmpty()
}

data class BookGroup(
    /** Stable name for the group within its library folder. */
    val key: String,
    /** Folder the book lives in ("" for the library folder itself). */
    val dir: String,
    /** Whether the book is the only thing in that folder, so the folder's name describes it. */
    val ownsDir: Boolean,
    val files: List<ScannedFile>,
)

/**
 * Works out which files belong to the same book.
 *
 * A folder of audio files is one book, "CD 1"/"Disc 2" folders included. Files lying loose next
 * to each other are separate books when they look complete (M4B, or an album of their own), and
 * one book when their names or tags say they are parts of the same thing.
 */
object Grouping {
    private val discFolder = Regex(
        """^(?:cd|dis[ck]|disque|tape|cassette|side|part|pt|teil|parte|partie)[\s._-]*(?:\d{1,3}|[ivx]{1,5}|[ab])(?:\s*(?:of|von|/)\s*\d+)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val discSuffix = Regex(
        """[\s._-]*[(\[]?\b(?:cd|dis[ck]|disque|tape|cassette|part|pt|teil|parte|partie)[\s._-]*\d{1,3}(?:\s*(?:of|von|/)\s*\d+)?[)\]]?\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val numberAtEnd = Regex("""[\s._-]*[(\[]?\d{1,4}(?:\s*(?:of|von|-|/)\s*\d{1,4})?[)\]]?\s*$""")
    private val numberAtStart = Regex("""^\s*[(\[]?\d{1,4}(?:\s*(?:of|von|-|/)\s*\d{1,4})?[)\]]?[\s._-]+""")

    /** Formats people use for a whole book in one file. */
    private val wholeBookTypes = setOf("m4b", "aax", "aaxc", "aa")
    private const val HOUR_MS = 3_600_000L

    fun group(files: List<ScannedFile>): List<BookGroup> {
        val (forced, free) = files.partition { it.groupOverride != null }
        val groups = ArrayList<BookGroup>()

        for ((key, members) in forced.groupBy { it.groupOverride!! }) {
            val dir = commonDir(members)
            // A book split off again is alone in its folder, so the folder's name still describes it.
            val alone = members.size == 1 && dir.isNotEmpty() && files.count { it.dir == dir || it.dir.startsWith("$dir/") } == 1
            groups += BookGroup(key, dir, alone, order(members))
        }
        for ((dir, members) in free.groupBy { bookDir(it.dir) }) {
            groups += splitDir(dir, members)
        }
        return groups.sortedBy { it.key }
    }

    /** The folder a file's book lives in: disc folders count as part of the folder above. */
    internal fun bookDir(dir: String): String {
        var d = dir
        while (d.isNotEmpty()) {
            val name = d.substringAfterLast('/')
            val parent = d.substringBeforeLast('/', "")
            if (discFolder.matches(name)) {
                // A disc folder right in the library folder has no book folder to belong to.
                if (parent.isEmpty()) return d
                d = parent
                continue
            }
            // "Title CD1" and "Title CD2" side by side.
            val trimmed = name.replace(discSuffix, "")
            if (trimmed != name && trimmed.length >= 2) return if (parent.isEmpty()) trimmed else "$parent/$trimmed"
            return d
        }
        return d
    }

    private fun splitDir(dir: String, files: List<ScannedFile>): List<BookGroup> {
        fun single(f: ScannedFile) = BookGroup("file:${f.path}", dir, files.size == 1 && dir.isNotEmpty(), listOf(f))
        if (files.size == 1) return listOf(single(files.first()))

        val hasDiscs = files.any { it.dir != dir }
        if (dir.isNotEmpty() && !hasDiscs && !looksLikeSeparateBooks(files) || hasDiscs) {
            return listOf(BookGroup("dir:$dir", dir, dir.isNotEmpty(), order(files)))
        }

        // Loose files: gather the parts that belong together, and leave the rest on their own.
        val groups = ArrayList<BookGroup>()
        for ((key, members) in files.groupBy { looseKey(it) }) {
            groups += if (members.size == 1) single(members.first())
            else BookGroup("set:$dir/$key", dir, false, order(members))
        }
        return groups
    }

    /** In a folder of its own, a pile of files is one book unless each looks like a whole one. */
    private fun looksLikeSeparateBooks(files: List<ScannedFile>): Boolean {
        val keys = files.map { looseKey(it) }.distinct()
        if (keys.size == 1) return false
        if (files.all { Formats.extension(it.name) in wholeBookTypes }) return true
        // Several albums, each hours long, is an author's folder rather than one book's chapters.
        val albums = files.groupBy { albumKey(it) }
        return "" !in albums && albums.size > 1 &&
            albums.values.all { members -> members.sumOf { it.durationMs } >= HOUR_MS }
    }

    /** Files with the same key are parts of one book. */
    private fun looseKey(f: ScannedFile): String {
        val album = albumKey(f)
        if (album.isNotEmpty()) return "album:$album"
        val wholeBook = Formats.extension(f.name) in wholeBookTypes
        val stem = if (wholeBook) f.stem.replace(discSuffix, "") else stripNumbers(f.stem)
        val simple = simplify(stem)
        return if (simple.isEmpty()) "loose" else "name:$simple"
    }

    private fun albumKey(f: ScannedFile) = simplify(f.album.replace(discSuffix, ""))

    /** "03 - Title" and "Title (part 3 of 9)" both become "Title". */
    internal fun stripNumbers(stem: String): String {
        val withoutDisc = stem.replace(discSuffix, "")
        val s = withoutDisc.replace(numberAtEnd, "").replace(numberAtStart, "")
        return s.ifBlank { "" }
    }

    fun withoutDiscSuffix(name: String): String = name.replace(discSuffix, "").trim().ifEmpty { name.trim() }

    private fun simplify(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun commonDir(files: List<ScannedFile>): String {
        val dirs = files.map { it.dir.split('/').filter(String::isNotEmpty) }
        var common = dirs.first()
        for (d in dirs.drop(1)) common = common.zip(d).takeWhile { (a, b) -> a == b }.map { it.first }
        return common.joinToString("/")
    }

    /**
     * Playing order. File names decide when they carry numbers, since that is how people number
     * parts; otherwise disc and track tags do if they are complete and unique.
     */
    internal fun order(files: List<ScannedFile>): List<ScannedFile> {
        val byName = files.sortedWith { a, b -> NaturalOrder.compare(a.path, b.path) }
        val named = files.groupBy { it.dir }.values.all { inDir ->
            inDir.size == 1 || inDir.count { f -> f.stem.any(Char::isDigit) } >= inDir.size - 1
        }
        if (named) return byName
        val numbers = files.map { f ->
            val track = Tags.number(f.tags["track"]) ?: return byName
            (Tags.number(f.tags["disc"]) ?: 0) * 10_000L + track
        }
        if (numbers.distinct().size != files.size) return byName
        return files.zip(numbers).sortedBy { it.second }.map { it.first }
    }
}

/** Compares text the way people do: "Part 2" before "Part 10". */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isAsciiDigit() && cb.isAsciiDigit()) {
                val startA = i
                val startB = j
                while (i < a.length && a[i].isAsciiDigit()) i++
                while (j < b.length && b[j].isAsciiDigit()) j++
                val na = a.substring(startA, i).trimStart('0')
                val nb = b.substring(startB, j).trimStart('0')
                val c = if (na.length != nb.length) na.length.compareTo(nb.length) else na.compareTo(nb)
                if (c != 0) return c
            } else {
                // Folder separators sort first, so a folder's files stay together.
                val x = if (ca == '/') '\u0000' else ca.lowercaseChar()
                val y = if (cb == '/') '\u0000' else cb.lowercaseChar()
                if (x != y) return x.compareTo(y)
                i++
                j++
            }
        }
        val rest = (a.length - i).compareTo(b.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }

    private fun Char.isAsciiDigit() = this in '0'..'9'
}
