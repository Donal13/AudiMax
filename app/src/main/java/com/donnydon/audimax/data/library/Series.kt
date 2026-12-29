package com.donnydon.audimax.data.library

import com.donnydon.audimax.data.db.BookEntity

object Series {
    /** The next unfinished book after this one in its series, if the library has it. */
    fun next(book: BookEntity, library: List<BookEntity>): BookEntity? {
        val index = book.seriesIndex ?: return null
        if (book.series.isEmpty()) return null
        return library
            .filter { b ->
                b.id != book.id && !b.missing && !b.hidden && !b.isFinished &&
                    b.series.equals(book.series, ignoreCase = true) && (b.seriesIndex ?: return@filter false) > index
            }
            // Two series can share a name; the same author's comes first.
            .minWithOrNull(compareBy<BookEntity> { !it.author.equals(book.author, ignoreCase = true) }.thenBy { it.seriesIndex })
    }

    /** The book to offer after the one the listener finished last, unless they moved on to another. */
    fun upNext(library: List<BookEntity>): BookEntity? {
        val last = library.filter { it.isFinished }.maxByOrNull { it.finishedAt } ?: return null
        if (library.any { !it.isFinished && it.lastPlayedAt >= last.finishedAt }) return null
        return next(last, library)
    }
}
