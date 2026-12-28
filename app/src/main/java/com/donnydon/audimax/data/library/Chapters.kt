package com.donnydon.audimax.data.library

import com.donnydon.audimax.audio.RawChapter

data class ChapterSource(
    val stem: String,
    val durationMs: Long,
    val tags: Map<String, String>,
    val chapters: List<RawChapter>,
)

data class BookChapter(val title: String, val startMs: Long, val endMs: Long)

/** Builds one list of chapters for a whole book from its files. */
object Chapters {
    private const val MIN_CHAPTER_MS = 1_000L

    fun build(files: List<ChapterSource>): List<BookChapter> {
        val titles = fileTitles(files)
        val out = ArrayList<BookChapter>()
        var offset = 0L
        files.forEachIndexed { i, f ->
            val inside = f.chapters.ifEmpty { overdrive(f.tags) }
            val clean = tidy(inside, f.durationMs)
            if (clean.size >= 2 || (clean.size == 1 && files.size == 1)) {
                clean.forEach { out += it.copy(startMs = it.startMs + offset, endMs = it.endMs + offset) }
            } else {
                val title = clean.firstOrNull()?.title?.takeIf { it.isNotBlank() && files.size > 1 && !isGeneric(it) }
                out += BookChapter(title ?: titles[i], offset, offset + f.durationMs)
            }
            offset += f.durationMs
        }
        return out.mapIndexed { i, c -> if (c.title.isBlank()) c.copy(title = "Chapter ${i + 1}") else c }
    }

    /** Orders chapters, closes gaps, and drops empty or out-of-range ones. */
    private fun tidy(raw: List<RawChapter>, durationMs: Long): List<BookChapter> {
        val starts = raw.filter { it.startMs in 0 until maxOf(durationMs, 1) }
            .sortedBy { it.startMs }
            .fold(ArrayList<RawChapter>()) { acc, c ->
                if (acc.isEmpty() || c.startMs - acc.last().startMs >= MIN_CHAPTER_MS) acc += c
                acc
            }
        return starts.mapIndexed { i, c ->
            BookChapter(
                title = c.title,
                startMs = if (i == 0) 0 else c.startMs,
                endMs = starts.getOrNull(i + 1)?.startMs ?: durationMs,
            )
        }
    }

    /** Chapter names for files without chapters inside: their titles, or tidied file names. */
    private fun fileTitles(files: List<ChapterSource>): List<String> {
        val tagged = files.map { it.tags["title"].orEmpty().trim() }
        if (tagged.none { it.isEmpty() } && tagged.distinct().size == files.size) return tagged
        if (files.size == 1) return listOf(tagged.first().ifEmpty { Tags.pretty(files.first().stem) })

        // Whole books combined into one: each goes by its own title.
        val albums = files.map { it.tags["album"].orEmpty().trim() }
        if (albums.none { it.isEmpty() } && albums.distinct().size == files.size) return albums

        val names = files.map { Tags.pretty(it.stem) }
        // Drop what every name starts with (usually the book's title), but not half a number.
        var prefix = names.reduce { a, b -> a.commonPrefixWith(b, ignoreCase = true) }
        prefix = prefix.trimEnd { it.isDigit() }
        val shortened = names.map { it.drop(prefix.length).trim(' ', '-', '_', '.') }
        // "Track 1" on every CD: count through instead of starting again.
        if (shortened.distinct().size < shortened.size && shortened.all { it.isNotEmpty() && isGeneric(it) }) {
            return shortened.indices.map { "Part ${it + 1}" }
        }
        return shortened.map { s ->
            val number = s.toIntOrNull()
            when {
                s.isEmpty() -> ""
                number != null -> "Part $number"
                else -> s
            }
        }
    }

    private fun isGeneric(title: String) = title.all { it.isDigit() }

    private val marker = Regex("""<Marker>\s*<Name>(.*?)</Name>\s*<Time>([\d:.]+)</Time>""", RegexOption.DOT_MATCHES_ALL)

    /** Library loans from OverDrive keep chapters in a tag of their own. */
    internal fun overdrive(tags: Map<String, String>): List<RawChapter> {
        val xml = tags["overdrive mediamarkers"] ?: return emptyList()
        return marker.findAll(xml).mapNotNull { m ->
            val start = parseTime(m.groupValues[2]) ?: return@mapNotNull null
            RawChapter(start, 0, unescape(m.groupValues[1].trim()))
        }.toList()
    }

    /** Chapters from a cue sheet; times are mm:ss:ff with 75 frames to a second. */
    fun parseCue(text: String): List<RawChapter> {
        val out = ArrayList<RawChapter>()
        var title = ""
        var inTrack = false
        for (line in text.lineSequence().map { it.trim() }) {
            when {
                line.startsWith("TRACK", ignoreCase = true) -> {
                    inTrack = true
                    title = ""
                }
                inTrack && line.startsWith("TITLE", ignoreCase = true) ->
                    title = line.substring(5).trim().trim('"')
                inTrack && line.startsWith("INDEX 01", ignoreCase = true) -> {
                    val parts = line.substring(8).trim().split(':').mapNotNull { it.trim().toLongOrNull() }
                    if (parts.size == 3) {
                        out += RawChapter((parts[0] * 60 + parts[1]) * 1000 + parts[2] * 1000 / 75, 0, title)
                    }
                }
            }
        }
        return out
    }

    internal fun parseTime(text: String): Long? {
        val parts = text.split(':')
        if (parts.size > 3) return null
        var seconds = 0.0
        for (p in parts) seconds = seconds * 60 + (p.toDoubleOrNull() ?: return null)
        return (seconds * 1000).toLong()
    }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
