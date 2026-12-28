package com.donnydon.audimax

import android.content.ComponentName
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.donnydon.audimax.data.db.BookEntity
import com.donnydon.audimax.playback.MediaIds
import com.donnydon.audimax.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/** Browses the library the way a car does. Works next to whatever books the device already has. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class BrowseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val books = (app.applicationContext as AudiMaxApp).container.db.books()
    private lateinit var browser: MediaBrowser
    private var bookId = 0L

    private fun <T> onMain(block: () -> ListenableFuture<T>): T {
        lateinit var future: ListenableFuture<T>
        instrumentation.runOnMainSync { future = block() }
        return future.get(10, TimeUnit.SECONDS)
    }

    private fun children(id: String): List<String> {
        val result = onMain { browser.getChildren(id, 0, 500, null) }
        assertEquals("children of $id", LibraryResult.RESULT_SUCCESS, result.resultCode)
        return result.value!!.map { it.mediaId }
    }

    @Before fun connect() {
        bookId = runBlocking {
            books.insert(
                BookEntity(
                    key = "test:browse", fingerprint = "test", title = "Browse Test Book", author = "Browse Test Author",
                    durationMs = 60_000, fileCount = 1, sizeBytes = 1, formats = "MP3", addedAt = 1, lastPlayedAt = 1, positionMs = 1_000,
                )
            )
        }
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        browser = onMain { MediaBrowser.Builder(app, token).buildAsync() }
    }

    @After fun release() {
        instrumentation.runOnMainSync { browser.release() }
        runBlocking { books.delete(listOf(bookId)) }
    }

    @Test fun aCarCanFindABook() {
        val root = onMain { browser.getLibraryRoot(null) }.value!!.mediaId
        assertEquals(listOf(MediaIds.RECENT, MediaIds.BOOKS, MediaIds.AUTHORS), children(root))
        assertTrue(MediaIds.book(bookId) in children(MediaIds.BOOKS))
        assertTrue(MediaIds.book(bookId) in children(MediaIds.RECENT))
        val author = MediaIds.author("Browse Test Author")
        assertTrue(author in children(MediaIds.AUTHORS))
        assertEquals(listOf(MediaIds.book(bookId)), children(author))
    }
}
