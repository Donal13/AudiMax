package com.donnydon.audimax

import com.donnydon.audimax.data.library.BookPlace
import com.donnydon.audimax.data.library.JavaStream
import com.donnydon.audimax.data.library.SavedPlace
import com.donnydon.audimax.data.library.SavedPlaces
import com.donnydon.audimax.data.library.SavedPlaces.PlacedFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.ObjectOutputStream
import java.io.Serializable
import java.util.Date

private enum class State { New, Started, Finished }

private open class Parent(@JvmField val mParent: Int = 7) : Serializable

/** The same fields as the object Smart AudioBook Player writes, and a few awkward ones. */
@Suppress("unused")
private class BookData(
    @JvmField val mFileName: String,
    @JvmField val mFilePosition: Int,
    @JvmField val mBookState: State,
    @JvmField val mLastPlaybackTime: Long = 1_700_000_000_000,
    @JvmField val mPlaybackSpeed: Float = 1f,
    @JvmField val mCurrentPlaybackTimeCache: Int = mFilePosition,
) : Parent() {
    @JvmField val mBookCreationTime = Date(5)
    @JvmField val mCoverName: String? = null
    @JvmField val mEqualizerLevels = shortArrayOf(1, 2, 3)
    @JvmField val mSameNameAgain = mFileName
    @JvmField val list = arrayListOf<Any>("a", 1, State.New, hashMapOf("k" to arrayOf("v", null)))
}

class SavedPlacesTest {
    private fun bytes(o: Any?) = ByteArrayOutputStream().also { ObjectOutputStream(it).writeObject(o) }.toByteArray()

    private fun place(file: String, seconds: Int, finished: Boolean = false) =
        SavedPlace(file, seconds * 1000L, finished, 99, 1f)

    private fun at(book: Long, seconds: Int, finished: Boolean = false) = BookPlace(book, seconds * 1000L, finished, 99, null)

    private fun file(book: Long, path: String, seconds: Int = 100) = PlacedFile(book, path, seconds * 1000L)

    @Test fun readsWhatJavaWrites() {
        val o = JavaStream.readObject(bytes(BookData("02 Two.mp3", 61, State.Started)))
        assertEquals("02 Two.mp3", o["mFileName"])
        assertEquals("02 Two.mp3", o["mSameNameAgain"])
        assertEquals("Started", o["mBookState"])
        assertEquals(7, o["mParent"])
        assertEquals(listOf<Short>(1, 2, 3), o["mEqualizerLevels"])
        assertNull(o["mCoverName"])
    }

    @Test fun refusesDamagedData() {
        val good = bytes(BookData("a.mp3", 61, State.Started))
        for (length in good.indices) assertThrows(IOException::class.java) { JavaStream.readObject(good.copyOf(length)) }
        assertThrows(IOException::class.java) { JavaStream.readObject("hello, hello".toByteArray()) }
        var nested: Any = "x"
        repeat(500) { nested = arrayOf(nested) }
        assertThrows(IOException::class.java) { JavaStream.readObject(bytes(nested)) }
        // Any byte may be wrong, and the answer is still a place, or none.
        for (i in good.indices) SavedPlaces.parse(good.clone().also { it[i] = (it[i] + 13).toByte() })
    }

    @Test fun understandsAPlace() {
        assertEquals(
            SavedPlace("02 Two.mp3", 61_000, false, 1_700_000_000_000, 1.25f),
            SavedPlaces.parse(bytes(BookData("02 Two.mp3", 61, State.Started, mPlaybackSpeed = 1.25f))),
        )
        assertEquals(true, SavedPlaces.parse(bytes(BookData("a.mp3", 0, State.Finished)))!!.finished)
        assertNull(SavedPlaces.parse(bytes(BookData("a.mp3", 0, State.New))))
        assertNull(SavedPlaces.parse(bytes(BookData("a.mp3", 0, State.Started))))
        assertNull(SavedPlaces.parse(bytes(Date())))
    }

    @Test fun countsTheFilesBefore() {
        val files = listOf(file(1, "Book/1.mp3"), file(1, "Book/2.mp3"), file(1, "Book/10.mp3"), file(2, "Other/2.mp3"))
        assertEquals(listOf(at(1, 230)), SavedPlaces.locate(place("10.mp3", 30), "Book", files))
        // Never past the end of the file.
        assertEquals(listOf(at(1, 200)), SavedPlaces.locate(place("2.mp3", 5_000), "Book", files))
        assertEquals(listOf(at(1, 0, finished = true)), SavedPlaces.locate(place("2.mp3", 5, finished = true), "Book", files))
        assertEquals(emptyList<BookPlace>(), SavedPlaces.locate(place("gone.mp3", 30), "Book", files))
    }

    @Test fun looseBooksBeforeTheCurrentOneAreFinished() {
        val files = listOf(file(1, "A.mp3"), file(2, "B.mp3"), file(3, "C.mp3"), file(4, "Folder/A.mp3"))
        assertEquals(listOf(at(1, 0, finished = true), at(2, 2)), SavedPlaces.locate(place("B.mp3", 2), "", files))
        assertEquals(
            listOf(1L, 2L, 3L), SavedPlaces.locate(place("C.mp3", 2, finished = true), "", files).map { it.bookId },
        )
    }

    @Test fun discsHaveTheirOwnPlaces() {
        val files = listOf(file(1, "Book/CD1/1.mp3"), file(1, "Book/CD1/2.mp3"), file(1, "Book/CD2/1.mp3"), file(1, "Book/CD2/2.mp3"))
        assertEquals(listOf(at(1, 210)), SavedPlaces.locate(place("1.mp3", 10), "Book/CD2", files))
        // A finished first disc isn't a finished book.
        assertEquals(listOf(at(1, 200)), SavedPlaces.locate(place("2.mp3", 9, finished = true), "Book/CD1", files))
        // One place for all discs.
        assertEquals(listOf(at(1, 310)), SavedPlaces.locate(place("CD2/2.mp3", 10), "Book", files))
        assertEquals(listOf(at(1, 0, finished = true)), SavedPlaces.locate(place("CD2/2.mp3", 10, finished = true), "Book", files))
    }
}
