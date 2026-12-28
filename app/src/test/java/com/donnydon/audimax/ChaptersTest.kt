package com.donnydon.audimax

import com.donnydon.audimax.audio.ProbeResult
import com.donnydon.audimax.audio.RawChapter
import com.donnydon.audimax.data.library.BookChapter
import com.donnydon.audimax.data.library.ChapterSource
import com.donnydon.audimax.data.library.Chapters
import com.donnydon.audimax.playback.BookPlayer
import com.donnydon.audimax.playback.SleepTimer
import com.donnydon.audimax.ui.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaptersTest {
    private fun source(stem: String, ms: Long, title: String? = null, vararg chapters: RawChapter) =
        ChapterSource(stem, ms, title?.let { mapOf("title" to it) }.orEmpty(), chapters.toList())

    @Test fun `chapters inside a file are kept and gaps closed`() {
        val built = Chapters.build(
            listOf(source("b", 100_000, null, RawChapter(500, 20_000, "One"), RawChapter(30_000, 60_000, "Two"), RawChapter(200_000, 1, "Beyond")))
        )
        assertEquals(listOf(BookChapter("One", 0, 30_000), BookChapter("Two", 30_000, 100_000)), built)
    }

    @Test fun `files become chapters across the book`() {
        val built = Chapters.build(listOf(source("Emma 01", 10_000), source("Emma 02", 20_000), source("Emma 10 The End", 5_000)))
        assertEquals(listOf("Part 1", "Part 2", "10 The End"), built.map { it.title })
        assertEquals(listOf(0L, 10_000L, 30_000L), built.map { it.startMs })
        assertEquals(35_000L, built.last().endMs)
    }

    @Test fun `distinct titles name the files`() {
        assertEquals(listOf("Loomings", "The Carpet-Bag"), Chapters.build(listOf(source("1", 1000, "Loomings"), source("2", 1000, "The Carpet-Bag"))).map { it.title })
        assertEquals(listOf("Part 1", "Part 2"), Chapters.build(listOf(source("1", 1000, "Moby Dick"), source("2", 1000, "Moby Dick"))).map { it.title })
    }

    @Test fun `mixed files with and without chapters line up`() {
        val built = Chapters.build(
            listOf(source("a1", 10_000), source("a2", 20_000, null, RawChapter(0, 1, "X"), RawChapter(8_000, 1, "Y")))
        )
        assertEquals(listOf(0L, 10_000L, 18_000L), built.map { it.startMs })
    }

    @Test fun `library loan markers`() {
        val xml = "<Markers><Marker><Name>Chapter 1 &amp; Intro</Name><Time>0:00.000</Time></Marker>" +
            "<Marker><Name>Chapter 2</Name><Time>1:02:03.500</Time></Marker></Markers>"
        assertEquals(listOf(0L, 3_723_500L), Chapters.overdrive(mapOf("overdrive mediamarkers" to xml)).map { it.startMs })
        assertEquals("Chapter 1 & Intro", Chapters.overdrive(mapOf("overdrive mediamarkers" to xml)).first().title)
    }

    @Test fun `cue sheets`() {
        val cue = "TITLE \"Book\"\nFILE \"b.mp3\" MP3\n  TRACK 01 AUDIO\n    TITLE \"One\"\n    INDEX 01 00:00:00\n  TRACK 02 AUDIO\n    TITLE \"Two\"\n    INDEX 00 75:00:00\n    INDEX 01 75:10:30\n"
        assertEquals(listOf(RawChapter(0, 0, "One"), RawChapter(4_510_400, 0, "Two")), Chapters.parseCue(cue))
    }

    @Test fun `old code pages are readable`() {
        assertEquals("Café", ProbeResult.decodeText(byteArrayOf(0x43, 0x61, 0x66, 0xE9.toByte())))
        assertEquals("Café 📖", ProbeResult.decodeText("Café 📖".toByteArray()))
    }

    @Test fun `resuming steps back further after longer breaks`() {
        assertEquals(0, BookPlayer.rewindAfter(5_000))
        assertTrue(BookPlayer.rewindAfter(3_600_000) > BookPlayer.rewindAfter(30_000))
        assertEquals(30_000, BookPlayer.rewindAfter(Long.MAX_VALUE))
    }

    @Test fun `night hours can pass midnight`() {
        assertTrue(SleepTimer.inWindow(23 * 60, 22 * 60, 5 * 60))
        assertTrue(SleepTimer.inWindow(60, 22 * 60, 5 * 60))
        assertFalse(SleepTimer.inWindow(12 * 60, 22 * 60, 5 * 60))
        assertTrue(SleepTimer.inWindow(13 * 60, 12 * 60, 14 * 60))
    }

    @Test fun `times read naturally`() {
        assertEquals("1:02:03", Format.clock(3_723_000))
        assertEquals("0:05", Format.clock(5_999))
        assertEquals("2h", Format.length(7_200_000))
        assertEquals("1.25×", Format.speed(1.25f))
        assertEquals("1×", Format.speed(1f))
    }

    @Test fun tracksThatRestartOnEveryDiscAreNumberedThrough() {
        val files = listOf("Track 1", "Track 2", "Track 1", "Track 2").map { source(it, 1000) }
        assertEquals(listOf("Part 1", "Part 2", "Part 3", "Part 4"), Chapters.build(files).map { it.title })
    }

    @Test fun combinedBooksKeepTheirTitlesAsChapters() {
        val files = listOf("A Study in Scarlet", "The Sign of the Four")
            .map { ChapterSource("book", 1000, mapOf("album" to it), emptyList()) }
        assertEquals(listOf("A Study in Scarlet", "The Sign of the Four"), Chapters.build(files).map { it.title })
    }
}
