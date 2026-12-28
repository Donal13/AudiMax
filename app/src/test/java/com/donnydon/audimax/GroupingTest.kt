package com.donnydon.audimax

import com.donnydon.audimax.data.library.Grouping
import com.donnydon.audimax.data.library.NaturalOrder
import com.donnydon.audimax.data.library.ScannedFile
import com.donnydon.audimax.data.library.Tags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupingTest {
    private fun file(path: String, minutes: Int = 20, vararg tags: Pair<String, String>, override: String? = null) =
        ScannedFile("uri:$path", path, 1000, minutes * 60_000L, tags.toMap(), override)

    /** Books as lists of paths. */
    private fun books(vararg files: ScannedFile) = Grouping.group(files.toList()).map { g -> g.files.map { it.path } }

    @Test fun `a folder of files is one book in natural order`() {
        assertEquals(
            listOf(listOf("Book/Part 1.mp3", "Book/Part 2.mp3", "Book/Part 10.mp3")),
            books(file("Book/Part 10.mp3"), file("Book/Part 2.mp3"), file("Book/Part 1.mp3")),
        )
    }

    @Test fun `disc folders belong to the book above`() {
        assertEquals(
            listOf(listOf("A/Emma/CD1/1.wma", "A/Emma/CD1/2.wma", "A/Emma/CD2/1.wma", "A/Emma/CD10/1.wma")),
            books(file("A/Emma/CD10/1.wma"), file("A/Emma/CD2/1.wma"), file("A/Emma/CD1/2.wma"), file("A/Emma/CD1/1.wma")),
        )
    }

    @Test fun `disc folders next to each other are one book`() {
        assertEquals(1, books(file("A/Emma (Disc 1)/1.mp3"), file("A/Emma (Disc 1)/2.mp3"), file("A/Emma (Disc 2)/1.mp3")).size)
    }

    @Test fun `loose whole books stay separate`() {
        assertEquals(3, books(file("Harry 1.m4b", 500), file("Harry 2.m4b", 500), file("Emma.mp3", 600)).size)
    }

    @Test fun `loose numbered parts are one book`() {
        assertEquals(
            listOf(listOf("Dracula 01.mp3", "Dracula 02.mp3"), listOf("Emma.mp3")),
            books(file("Emma.mp3"), file("Dracula 02.mp3"), file("Dracula 01.mp3")).sortedBy { it.first() },
        )
    }

    @Test fun `loose files of one album are one book`() {
        val album = "album" to "Dracula"
        assertEquals(1, books(file("Jonathan's Journal.mp3", 20, album), file("Mina's Letter.mp3", 20, album)).size)
    }

    @Test fun `an m4b in parts is one book`() {
        assertEquals(1, books(file("A/Dune Part 1.m4b", 300), file("A/Dune Part 2.m4b", 300)).size)
    }

    @Test fun `an author's folder of m4b files holds several books`() {
        assertEquals(2, books(file("Herbert/Dune.m4b", 1200), file("Herbert/Dune Messiah.m4b", 500)).size)
    }

    @Test fun `an author's folder of long albums holds several books`() {
        assertEquals(
            2,
            books(
                file("Wells/Time Machine.mp3", 200, "album" to "The Time Machine"),
                file("Wells/Moreau 1.mp3", 90, "album" to "Doctor Moreau"),
                file("Wells/Moreau 2.mp3", 90, "album" to "Doctor Moreau"),
            ).size,
        )
    }

    @Test fun `short files with an album each are chapters of one book`() {
        assertEquals(1, books(file("B/1 One.mp3", 20, "album" to "One"), file("B/2 Two.mp3", 20, "album" to "Two")).size)
    }

    @Test fun `the listener's own grouping wins`() {
        val f = arrayOf(file("B/1.mp3", override = "single:a"), file("B/2.mp3", override = "single:b"), file("C.mp3", override = "single:b"))
        assertEquals(2, books(*f).size)
    }

    @Test fun `tracks order files whose names say nothing`() {
        val f = listOf(file("B/Alpha.mp3", 20, "track" to "2/2"), file("B/Beta.mp3", 20, "track" to "1/2"))
        assertEquals(listOf("B/Beta.mp3", "B/Alpha.mp3"), Grouping.group(f).single().files.map { it.path })
    }

    @Test fun `natural order handles zeros and long numbers`() {
        assertTrue(NaturalOrder.compare("Part 009", "Part 10") < 0)
        assertTrue(NaturalOrder.compare("a/2", "a b/1") < 0)
        assertTrue(NaturalOrder.compare("20260101123456789012", "20260101123456789013") < 0)
    }

    // ---- Details -----------------------------------------------------------------------------

    private fun describe(vararg files: ScannedFile) = Tags.describe(Grouping.group(files.toList()).single())

    @Test fun `folders give author, series and place`() {
        val d = describe(file("Arthur Conan Doyle/Sherlock Holmes/02 - The Sign of the Four/book.opus"))
        assertEquals("The Sign of the Four", d.title)
        assertEquals("Arthur Conan Doyle", d.author)
        assertEquals("Sherlock Holmes", d.series)
        assertEquals(2.0, d.seriesIndex!!, 0.0)
    }

    @Test fun `tags win over folders`() {
        val d = describe(
            file(
                "Stuff/x/1.mp3", 20, "album" to "Dune (Unabridged)", "album_artist" to "Frank Herbert",
                "composer" to "Scott Brick", "date" to "2007-01-02",
            )
        )
        assertEquals("Dune", d.title)
        assertEquals("Frank Herbert", d.author)
        assertEquals("Scott Brick", d.narrator)
        assertEquals("2007", d.year)
        assertEquals("", d.series)
    }

    @Test fun `series in brackets is taken out of the title`() {
        val d = describe(file("a.m4b", 20, "album" to "The Way of Kings (The Stormlight Archive, Book 1)", "artist" to "B. S."))
        assertEquals("The Way of Kings", d.title)
        assertEquals("The Stormlight Archive", d.series)
        assertEquals(1.0, d.seriesIndex!!, 0.0)
    }

    @Test fun `a loose file named author dash title`() {
        val d = describe(file("Mary Shelley - Frankenstein.flac"))
        assertEquals("Frankenstein", d.title)
        assertEquals("Mary Shelley", d.author)
    }

    @Test fun `useless tags are ignored`() {
        val d = describe(file("Jane Austen/Emma/Track 1.mp3", 20, "album" to "Unknown Album", "artist" to "Unknown Artist", "title" to "Track 1"))
        assertEquals("Emma", d.title)
        assertEquals("Jane Austen", d.author)
    }

    @Test fun `titles with numbers survive`() {
        assertEquals("1984", describe(file("George Orwell/1984/1.mp3"), file("George Orwell/1984/2.mp3")).title)
        assertEquals("Catch-22", describe(file("Joseph Heller/Catch-22/1.mp3"), file("Joseph Heller/Catch-22/2.mp3")).title)
        assertEquals("1984", describe(file("1984.mp3")).title)
    }

    @Test fun aBookSplitOffAgainKeepsItsFolderDetails() {
        val path = "Arthur Conan Doyle/Sherlock Holmes/01 - A Study in Scarlet/book.opus"
        assertEquals(describe(file(path)), describe(file(path, override = "single:$path")))
        assertEquals("Sherlock Holmes", describe(file(path, override = "single:$path")).series)
    }
}
