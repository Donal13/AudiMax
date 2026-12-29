package com.donnydon.audimax

import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.data.library.Series
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeriesTest {
    private fun book(id: Long, index: Double?, series: String = "Saga", author: String = "Ann", finished: Long = 0, played: Long = 0) = BookEntity(
        id = id, key = "$id", fingerprint = "$id", title = "Book $id", author = author, series = series, seriesIndex = index,
        durationMs = 1000, fileCount = 1, sizeBytes = 1, formats = "MP3", addedAt = 1, finishedAt = finished, lastPlayedAt = played,
    )

    @Test fun offersTheNextUnfinishedBook() {
        val one = book(1, 1.0, finished = 10)
        val all = listOf(book(5, 10.0), one, book(3, 3.0), book(2, 2.0, finished = 5), book(4, 4.0), book(6, 2.0, series = "Other"))
        assertEquals(3L, Series.next(one, all)?.id)
        assertEquals(6L, Series.next(book(9, 1.5, series = "OTHER"), all)?.id)
        assertNull(Series.next(book(9, 10.0), all))
        assertNull(Series.next(book(9, null), all))
        assertNull(Series.next(book(9, 1.0, series = ""), all))
    }

    @Test fun skipsBooksThatArentThere() {
        val one = book(1, 1.0)
        assertEquals(4L, Series.next(one, listOf(book(2, 2.0).copy(missing = true), book(3, 3.0).copy(hidden = true), book(4, 4.0)))?.id)
    }

    @Test fun prefersTheSameAuthor() {
        assertEquals(3L, Series.next(book(1, 1.0), listOf(book(2, 2.0, author = "Bob"), book(3, 3.0)))?.id)
    }

    @Test fun offersNothingOnceTheListenerMovedOn() {
        val all = listOf(book(1, 1.0, finished = 10), book(2, 2.0), book(3, null, series = "", played = 9))
        assertEquals(2L, Series.upNext(all)?.id)
        assertNull(Series.upNext(all + book(4, null, series = "", played = 11)))
        assertNull(Series.upNext(listOf(book(2, 2.0))))
    }
}
