package com.donnydon.audimax.data.library

data class BookDetails(
    val title: String,
    val author: String,
    val narrator: String,
    val series: String,
    val seriesIndex: Double?,
    val year: String,
    val description: String,
)

/** Turns tags and folder names into a book's title, author, narrator and series. */
object Tags {
    private val junk = Regex(
        """^(?:unknown(?: artist| album| author)?|untitled|various(?: artists)?|audiobooks?|track\s*\d+|n/?a|\d+)$""",
        RegexOption.IGNORE_CASE,
    )
    private val unabridged = Regex("""\s*[(\[](?:un)?abridged[)\]]\s*""", RegexOption.IGNORE_CASE)
    private val leadingIndex = Regex(
        """^(?:(?:book|vol(?:ume)?|bk|band|#)\.?\s*)?(\d{1,3}(?:\.\d{1,2})?)\s*(?:[-–—._:)]+\s*|\s+-\s+)(\S.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val seriesInBrackets = Regex(
        """^(.+?)\s*[(\[]\s*(.+?),?\s+(?:book|bk\.?|vol(?:ume)?\.?|#|no\.?)\s*#?(\d{1,3}(?:\.\d{1,2})?)\s*[)\]]\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val seriesText = Regex(
        """^(.+?),?\s*(?:book|bk\.?|vol(?:ume)?\.?|#|no\.?)\s*#?(\d{1,3}(?:\.\d{1,2})?)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val year = Regex("""\b(1[5-9]\d\d|20\d\d)\b""")
    private val html = Regex("""<[^>]+>""")

    /** The leading number of "3", "03/12" or "3 of 12". */
    fun number(value: String?): Int? =
        value?.trim()?.takeWhile { it.isDigit() }?.toIntOrNull()

    fun describe(group: BookGroup): BookDetails {
        val files = group.files
        // The value most of the files agree on.
        fun common(vararg names: String): String {
            for (name in names) {
                val values = files.mapNotNull { f -> f.tags[name]?.trim()?.takeIf { !junk.matches(it) } }
                val best = values.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: continue
                if (best.value * 2 >= files.size) return best.key
            }
            return ""
        }

        val dirs = group.dir.split('/').filter { it.isNotEmpty() }
        // Author/Title or Author/Series/Title, as far as the folders go that deep.
        val titleDir = if (group.ownsDir) dirs.lastOrNull() else null
        val parents = if (group.ownsDir) dirs.dropLast(1) else dirs

        val album = Grouping.withoutDiscSuffix(common("album"))
        var title = when {
            album.isNotEmpty() -> album
            files.size == 1 -> common("title").ifEmpty { titleDir ?: pretty(files.first().stem) }
            titleDir != null -> pretty(titleDir)
            else -> pretty(Grouping.stripNumbers(files.first().stem)).ifEmpty { pretty(files.first().stem) }
        }.replace(unabridged, " ").trim()

        var author = common("album_artist", "albumartist", "author", "artist", "performer")
        var narrator = common("narrator", "narratedby", "©nrt", "nrt", "composer")
        if (narrator.equals(author, ignoreCase = true) && files.none { it.tags.containsKey("narrator") }) narrator = ""

        var series = common("series", "mvnm", "movementname", "show")
        var index = common("series-part", "series_part", "seriespart", "mvin", "movement", "part")
            .replace(',', '.').toDoubleOrNull()

        // "Artist - Title" as a loose file's name.
        if (author.isEmpty() && album.isEmpty() && titleDir == null && " - " in title) {
            val (left, right) = title.split(" - ", limit = 2)
            if (left.none { it.isDigit() } && right.isNotBlank()) {
                author = left.trim()
                title = right.trim()
            }
        }
        if (author.isEmpty()) author = parents.firstOrNull()?.let(::pretty).orEmpty()
        if (series.isEmpty() && parents.size >= 2) series = pretty(parents.last())

        seriesInBrackets.find(title)?.let { m ->
            title = m.groupValues[1].trim()
            if (series.isEmpty()) series = m.groupValues[2].trim()
            if (index == null) index = m.groupValues[3].toDoubleOrNull()
        }
        if (series.isEmpty()) {
            seriesText.find(common("grouping", "content group", "tit1"))?.let { m ->
                series = m.groupValues[1].trim()
                index = index ?: m.groupValues[2].toDoubleOrNull()
            }
        } else {
            seriesText.find(series)?.let { m ->
                series = m.groupValues[1].trim()
                index = index ?: m.groupValues[2].toDoubleOrNull()
            }
        }
        // "02 - Title" as a folder name gives the place in the series.
        leadingIndex.find(titleDir.orEmpty())?.let { m ->
            if (series.isNotEmpty() && index == null) index = m.groupValues[1].toDoubleOrNull()
            if (title == pretty(titleDir.orEmpty())) title = m.groupValues[2].trim()
        }

        return BookDetails(
            title = title.ifEmpty { files.first().stem },
            author = author,
            narrator = narrator,
            series = series,
            seriesIndex = index.takeIf { series.isNotEmpty() },
            year = year.find(common("originaldate", "date", "year", "tdrc", "tyer"))?.value.orEmpty(),
            description = listOf("description", "synopsis", "desc", "ldes", "comment")
                .map { common(it) }.firstOrNull { it.length > 20 }
                .orEmpty().replace(html, " ").replace(Regex("[ \\t]+"), " ").trim(),
        )
    }

    /** Makes a file or folder name presentable. */
    fun pretty(name: String): String {
        val spaced = if (' ' in name) name else name.replace('_', ' ').replace('.', ' ')
        return spaced.replace('_', ' ').replace(Regex("\\s+"), " ").trim()
    }
}
